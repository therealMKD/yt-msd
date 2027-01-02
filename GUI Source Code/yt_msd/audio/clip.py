# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.audio.clip).
"""Making a MusicBee start/end time real by cutting the file it points at.

MusicBee's "start playing here" and "stop playing here" are library values. Nothing about
them is written into the file — the tags on a track MusicBee starts at 0:12 are the tags of
an untouched track — so the cut exists inside one MusicBee's library and nowhere else: the
phone, the car and a friend's copy all play the whole file. Two things stand between that
and a file that is really cut. One is the yt-msd plugin, which is the only thing in this
project standing inside MusicBee's process and so the only thing that can read the two
numbers. The other is this module, which is the only thing standing next to ffmpeg.

The report between them is the whole interface: the plugin writes `mb_YtMsd.clip.json` next
to itself and nothing else, and this reads it, cuts the files in it, and says what it did.

Two rules hold the destructive half down. **Nothing is cut on a number this program cannot
read.** A start that does not parse as a time, that is not inside the file, or that would
leave under a second of audio is refused by name and by reason — because a library that
turns out to hold milliseconds where this expected seconds has to come back as a list of
refusals, and not as forty files with forty seconds bitten off the front of them. And
**the whole plan is printed before any of it is applied**, because the pass re-encodes and
there is no undo.
"""

import json
import os
import subprocess
import tempfile
import time
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path

from yt_msd.audio.artwork import read_art, write_art
from yt_msd.audio.probe import _ffmpeg_binary, _get_audio_duration, check_ffmpeg_available
from yt_msd.audio.tags import read_metadata_tags, write_metadata_tags
from yt_msd.audio.tuning import BITRATE, TUNING
from yt_msd.constants import AUDIO_EXTENSIONS, TAGGABLE_EXTENSIONS
from yt_msd.subproc import _hidden_window_kwargs
from yt_msd.util import trace
from yt_msd.util.console import Colors, _safe_print


# The file the plugin writes beside itself, and the two field numbers whose values are in it.
CLIP_REPORT_NAME = "mb_YtMsd.clip.json"

# MusicBee.Media.TagCode.PlaybackStartTime and .PlaybackEndTime. The report carries the
# numbers *and* the label MusicBee gave each one, and a report whose labels name something
# else is refused outright: cut on a renumbered field and this pass takes the album name off
# the front of a file instead of the intro.
START_FIELD = 70
END_FIELD = 71

# What MusicBee calls these two numbers, as measured on 1 Jan 2027 against 3.7.9796 with
# Setting_GetFieldName: **"Start" and "End"**, both of DataType DateTime — the two words it
# prints in its own columns. `PlaybackStartTime` / `PlaybackEndTime` are the names on
# MusicBee.Media.TagCode, which is where the numbers came from in the first place, so a build
# that answers with the enum's name is still the same pair of fields and is believed too.
# Anything else — `Custom1`, `Playlist`, nothing at all — is a field that is not this one.
START_FIELD_NAMES = ("start", "playbackstarttime")
END_FIELD_NAMES = ("end", "playbackendtime")

# The shortest piece of audio worth writing out. It is also the net under the one mistake
# this pass could make quietly: a number held in the wrong unit is a start past the end of
# the file, and a start past the end of the file is refused — but only because there is
# something to refuse. A cut that asks for a tenth of a second is the same mistake wearing
# a smaller number.
CLIP_MIN_KEEP_SECONDS = 1.0

# How far past the end of a file an end time is allowed to sit. MusicBee rounds, and an end
# time of 3:47.02 on a file ffprobe calls 226.99 seconds is the end of the file, not a file
# to skip — the tolerance is only wide enough to cover that, and nothing wider.
CLIP_EDGE_TOLERANCE_SECONDS = 0.25

# Containers whose picture and stream rules are not the audio rules. A video file is cut by
# copying its video stream and re-encoding only the audio, which is what makes the audio cut
# land where it was asked for without re-encoding a whole film.
VIDEO_EXTENSIONS = {".mp4", ".m4v", ".mov", ".mkv", ".webm", ".wmv", ".avi"}

# One entry per suffix: the encode that replaces the audio, at the bitrate every other pass
# in this program writes. Lossless suffixes get their own codec and no bitrate at all,
# because a 320k FLAC is a FLAC with a warning attached and nothing more.
_AUDIO_CODECS = {
    ".mp3": ["-codec:a", "libmp3lame", "-b:a", BITRATE],
    ".m4a": ["-codec:a", "aac", "-b:a", BITRATE],
    ".aac": ["-codec:a", "aac", "-b:a", BITRATE],
    ".alac": ["-codec:a", "alac"],
    ".aiff": ["-codec:a", "pcm_s16le"],
    ".flac": ["-codec:a", "flac"],
    ".mka": ["-codec:a", "aac", "-b:a", BITRATE],
    ".ogg": ["-codec:a", "libvorbis"],
    ".opus": ["-codec:a", "libopus", "-b:a", BITRATE],
    ".wav": ["-codec:a", "pcm_s16le"],
    ".wma": ["-codec:a", "wmav2", "-b:a", BITRATE],
    ".wv": ["-codec:a", "wavpack"],
}
_DEFAULT_AUDIO_CODEC = ["-b:a", BITRATE]

# The same split for a video container's audio: the stream that gets re-encoded is the one
# whose start point has to be exact.
_VIDEO_AUDIO_CODECS = {
    ".mp4": ["-codec:a", "aac", "-b:a", BITRATE],
    ".m4v": ["-codec:a", "aac", "-b:a", BITRATE],
    ".mov": ["-codec:a", "aac", "-b:a", BITRATE],
    ".mkv": ["-codec:a", "aac", "-b:a", BITRATE],
    ".webm": ["-codec:a", "libopus", "-b:a", BITRATE],
    ".wmv": ["-codec:a", "wmav2", "-b:a", BITRATE],
    ".avi": _DEFAULT_AUDIO_CODEC,
}


class ClipReportError(Exception):
    """A clip report this pass will not cut from, with the reason in the message.

    Raised rather than printed, because every caller of this is about to re-encode files,
    and the answer to a report that cannot be trusted is to stop and say so — not to go on
    with the rows that did load.
    """


def musicbee_plugin_dirs():
    """Every folder MusicBee will load a plugin from, and so every folder a clip report can
    be lying in. `--install` writes into the per-user one; the program-files pair is the
    other half of MusicBee's search path, and a plugin installed by hand often lands there."""
    dirs = []
    for base in (os.environ.get("APPDATA", ""),
                 os.environ.get("ProgramFiles(x86)", r"C:\Program Files (x86)"),
                 os.environ.get("ProgramFiles", r"C:\Program Files")):
        if base:
            folder = os.path.join(base, "MusicBee", "Plugins")
            if folder not in dirs:
                dirs.append(folder)
    return dirs


def clip_report_paths():
    """Every clip report on this machine, newest first."""
    found = []
    for folder in musicbee_plugin_dirs():
        candidate = Path(folder) / CLIP_REPORT_NAME
        try:
            if candidate.is_file():
                found.append(candidate)
        except OSError:
            continue
    return sorted(found, key=lambda path: path.stat().st_mtime, reverse=True)


def clip_report_path():
    """The report to read: the newest of the ones that exist. Where there is none, the
    per-user path — because the only useful thing to do with a missing report is name the
    one place a person can go and make one."""
    found = clip_report_paths()
    if found:
        return found[0]
    return Path(musicbee_plugin_dirs()[0]) / CLIP_REPORT_NAME


def parse_clip_time(text):
    """One of MusicBee's start/end values, in seconds, or None when the text is not a time.

    Both spellings a music program reaches for are answered, because which one MusicBee uses
    is precisely the thing that had to be looked up rather than guessed: `72.5` is seventy
    two and a half seconds, and `1:12.5` — or `1:12:33` with hours — counts the ordinary way,
    the part after the last colon being the seconds. A comma answers as a decimal point,
    because MusicBee writes what the machine's locale tells it to.

    Nothing else is a time, and a None here is not "no cut": it is a value this program
    cannot read, which the pass reports by file name rather than cutting at a number it
    invented instead.
    """
    if text is None:
        return None

    value = str(text).strip().replace(",", ".")
    if not value:
        return None

    parts = value.split(":")
    if len(parts) > 3:
        return None

    seconds = 0.0
    for part in parts:
        try:
            number = float(part.strip())
        except ValueError:
            return None
        if number < 0:
            return None
        seconds = seconds * 60.0 + number
    return seconds


def read_clip_report(path=None):
    """The rows of a clip report, after the checks that say they may be cut from.

    Returns `(entries, report_path, notes)`. `entries` is one dict per row the plugin wrote,
    still holding the two values as MusicBee spelled them — turning them into seconds is
    `plan_clip()`'s job, and keeping the two apart is what lets the printed plan show both
    what MusicBee said and what this program understood by it.
    """
    path = Path(path) if path else clip_report_path()
    if not path.is_file():
        raise ClipReportError(
            "There is no clip report at\n  %s\n\nRun Tools > yt-msd clip inside MusicBee to "
            "write one. It reads the library and changes nothing." % path)

    try:
        report = json.loads(path.read_text(encoding="utf-8-sig"))
    except (OSError, ValueError) as exc:
        raise ClipReportError("%s is not a clip report this program can read: %s" % (path, exc))

    if not isinstance(report, dict):
        raise ClipReportError("%s is not a clip report: it is a %s"
                              % (path, type(report).__name__))

    # The numbers first: a report written by a plugin of another vintage is not a report this
    # version's meaning applies to, whatever its labels happen to say.
    for key, number, name in (("startField", START_FIELD, "PlaybackStartTime"),
                              ("endField", END_FIELD, "PlaybackEndTime")):
        if report.get(key) != number:
            raise ClipReportError(
                "%s says its %s is %r, and this version of yt-msd cuts on %s (%d). Nothing was "
                "cut." % (path, key, report.get(key), name, number))

    notes = []
    for key, number, names in (("startFieldLabel", START_FIELD, START_FIELD_NAMES),
                               ("endFieldLabel", END_FIELD, END_FIELD_NAMES)):
        label = str(report.get(key) or "").strip()
        if not label:
            notes.append("MusicBee would not name field %d, so this pass is trusting the number "
                         "alone." % number)
        elif label.lower().replace(" ", "").replace("_", "") not in names:
            raise ClipReportError(
                "%s says field %d is %r, not %s. MusicBee has moved its fields, and cutting on "
                "them now would cut the wrong thing out of every file. Nothing was cut."
                % (path, number, label, " or ".join(sorted(names))))

    rows = report.get("files")
    if not isinstance(rows, list):
        raise ClipReportError("%s holds no file list." % path)

    entries = []
    for row in rows:
        if not isinstance(row, dict) or not str(row.get("file") or "").strip():
            continue
        entries.append({
            "path": Path(str(row["file"]).strip()),
            "start": str(row.get("start") or "").strip(),
            "end": str(row.get("end") or "").strip(),
            "reported_duration": str(row.get("duration") or "").strip(),
        })
    return entries, path, notes


def plan_clip(entry, duration=None):
    """One report row, worked out: the cut it asks for, or the reason there is not one.

    Returns a dict with `"path"` and either `"start"` and `"length"` in seconds — what
    ffmpeg will be told — or `"reason"`, which is why that file is going to be left exactly
    as it is. Every refusal is written to be read out loud next to the file name, because a
    pass that quietly skipped forty files would be indistinguishable from a pass that
    correctly found nothing to do.

    `duration` is there to be supplied by a caller that already probed the file; left out,
    this probes it. The probed duration, never the one MusicBee reported, is what every
    boundary below is measured against: ffprobe reads the file in front of this program, and
    MusicBee's number is a claim about a file it last looked at some time ago.
    """
    path = entry["path"]
    suffix = path.suffix.lower()

    def refusal(reason):
        return {"path": path, "reason": reason}

    if not path.is_file():
        return refusal("the file is not there any more")

    if suffix not in TAGGABLE_EXTENSIONS | AUDIO_EXTENSIONS | VIDEO_EXTENSIONS:
        return refusal("%s is not a file yt-msd cuts" % suffix)

    if duration is None:
        duration = _get_audio_duration(path)
    if not duration or duration <= 0:
        return refusal("ffprobe could not read its length, so nothing here can be trusted")

    start = parse_clip_time(entry.get("start"))
    if entry.get("start") and start is None:
        return refusal("%r is not a start time this program can read" % entry["start"])
    start = start or 0.0

    end = None
    if entry.get("end"):
        end = parse_clip_time(entry.get("end"))
        if end is None:
            return refusal("%r is not an end time this program can read" % entry["end"])
        if end > duration + CLIP_EDGE_TOLERANCE_SECONDS:
            # MusicBee rounding up, or an end time set on a file that has since been trimmed
            # by something else. Either way the asked-for end is the end of the file, and the
            # file is still cut — just not past its own last sample.
            end = duration

    # The guard the whole design rests on. A start that is not inside the file is a value
    # read in the wrong unit or from the wrong field, and the only safe thing to do with it
    # is to say so and leave the file alone.
    if start >= duration:
        return refusal("a start of %.2fs is past the end of a %.2fs file" % (start, duration))

    length = (end if end is not None else duration) - start
    if length < CLIP_MIN_KEEP_SECONDS:
        return refusal("the cut would leave %.2fs of a %.2fs file" % (length, duration))
    if start <= 0.0 and (end is None or end >= duration - CLIP_EDGE_TOLERANCE_SECONDS):
        return refusal("the whole file — there is nothing to cut")

    return {
        "path": path,
        "start": start,
        "end": end,
        "length": length,
        "duration": duration,
        "video": suffix in VIDEO_EXTENSIONS,
        "start_text": str(entry.get("start") or "").strip(),
        "end_text": str(entry.get("end") or "").strip(),
    }


def _clip_command(path, temp_path, plan):
    """The ffmpeg line for one planned cut, and the reason it is shaped like this.

    `-ss` and `-t` go **before** `-i`. As input options they are measured from the point the
    cut starts, which is what the plan's length means; as output options they would be
    measured from the top of a file that had already been seeked, and only one of the two
    placements re-encodes from the exact frame. Asking for that exact frame is the whole
    reason this pass re-encodes audio instead of copying it: an MP3 frame is 26 ms of audio,
    and `-c:a copy` can only land on a frame boundary.

    Video is the exception, and deliberately: `-c:v copy` copies the encoded frames, so the
    picture can only start on a keyframe and may land a fraction early or late, while the
    audio under it goes exactly where it was asked for. An exactly-cut picture would mean
    re-encoding the whole film.
    """
    suffix = path.suffix.lower()
    command = [_ffmpeg_binary(), "-nostdin", "-y", "-ss", "%.3f" % plan["start"]]
    if plan["length"] is not None:
        command += ["-t", "%.3f" % plan["length"]]
    command += ["-i", str(path)]

    if plan["video"]:
        command += ["-map", "0", "-c:v", "copy"]
        command += _VIDEO_AUDIO_CODECS.get(suffix, _DEFAULT_AUDIO_CODEC)
    else:
        command += _AUDIO_CODECS.get(suffix, _DEFAULT_AUDIO_CODEC)
        # Without -vn ffmpeg chooses the stream selection itself, and a cover it can decode
        # arrives as a video stream: an m4a then fails the run outright, and an mp3 comes back
        # with its JPEG replaced by ffmpeg's own PNG. Measured 8 Dec 2026, and the reason
        # normalize_file() carries the same switch.
        command += ["-vn"]

    command += ["-map_metadata", "0"]
    if suffix == ".m4a":
        command += ["-movflags", "+faststart"]
    command.append(temp_path)
    return command


def _discard(temp_path):
    """Delete a temp file and say nothing when it is already gone. A temp file left behind is
    never a reason to fail a pass that has already failed for a reason worth printing."""
    try:
        os.remove(temp_path)
    except OSError:
        pass


def _last_line(text):
    """The last non-empty line of ffmpeg's complaint. Everything before it is a stream dump
    that means nothing at a console, and the exit code is already in the trace."""
    lines = [line.strip() for line in (text or "").splitlines() if line.strip()]
    return lines[-1] if lines else "ffmpeg failed"


def clip_file(plan):
    """Cut one file with ffmpeg and put the result where the original was. `(ok, name, note)`.

    Nothing replaces the original unless ffmpeg exits clean, and the temp file from a failed
    run is deleted rather than left beside the library — the same contract `normalize_file()`
    keeps, because the original disappears under `os.replace()` and a person has to be able
    to trust that a pass which failed left them the file they had.
    """
    path = plan["path"]
    suffix = path.suffix.lower()

    artist, title = read_metadata_tags(path)

    # Read while the file still has a picture: everything after this point is a file ffmpeg
    # has just rebuilt without one. Video is left out of the lift — a video file's picture
    # travels inside the stream that gets copied, and the picture writers here only know
    # .mp3 and .m4a.
    carried_art = None if plan["video"] else read_art(path)

    try:
        temp_fd, temp_path = tempfile.mkstemp(suffix=suffix)
        os.close(temp_fd)
    except Exception as exc:
        return False, path.name, "could not create a temp file: %s" % exc

    command = _clip_command(path, temp_path, plan)
    trace.command("ffmpeg", command)

    try:
        result = subprocess.run(command, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                                stderr=subprocess.PIPE, text=True, **_hidden_window_kwargs())
    except Exception as exc:
        _discard(temp_path)
        trace.result("could not run ffmpeg: %s" % exc)
        return False, path.name, "ffmpeg could not be run: %s" % exc

    if result.returncode != 0:
        _discard(temp_path)
        trace.result("ffmpeg exited with code %d: %s"
                     % (result.returncode, trace.tail(result.stderr)))
        return False, path.name, _last_line(result.stderr)

    try:
        os.replace(temp_path, str(path))
    except Exception as exc:
        _discard(temp_path)
        return False, path.name, "the cut could not be written over the original: %s" % exc

    if artist or title:
        write_metadata_tags(path, artist, title)

    if carried_art is not None:
        kept, reason = write_art(path, carried_art)
        if not kept:
            trace.result("could not put the cover back into %s: %s" % (path.name, reason))
            return True, path.name, "cut, but its cover could not be put back: %s" % reason

    # The plan asked for a length; this says what the file came out at. A cut more than three
    # quarters of a second off is reported rather than swallowed, because a pass that is
    # systematically off by half a second is the same bug at every file in the library.
    cut_duration = _get_audio_duration(path)
    if cut_duration is not None:
        # Kept on the plan so the caller can report the cut in the same shape the silence trim
        # reports itself in: this is the only moment the new length is known without asking
        # ffprobe a second time.
        plan["cut_duration"] = cut_duration
    if cut_duration is not None and abs(cut_duration - plan["length"]) > 0.75:
        return True, path.name, "cut to %.2fs when %.2fs was asked for" % (cut_duration, plan["length"])
    return True, path.name, None


def _clock_text(seconds):
    """Seconds written the way a person reads a running time — `4:03.20` — because a plan
    printed in seconds asks the reader to do arithmetic about a file that cannot be undone."""
    if seconds is None:
        return "end of file"
    minutes, seconds = divmod(float(seconds), 60.0)
    return "%d:%06.3f" % (int(minutes), seconds)


def clip_plan_lines(plans):
    """The printed plan: one line per file, MusicBee's own value beside what this program
    understood by it. Kept apart from the pass that applies it so the same words can be
    printed by a probe, a dry run and the console without a ffmpeg in front of them."""
    lines = []
    for plan in plans:
        if "reason" in plan:
            lines.append(("refused", plan["path"].name, plan["reason"]))
        elif plan["end"] is None:
            lines.append(("cut", plan["path"].name,
                          "from %s (%s) to the end of %s"
                          % (_clock_text(plan["start"]), plan["start_text"],
                             _clock_text(plan["duration"]))))
        else:
            lines.append(("cut", plan["path"].name,
                          "from %s (%s) to %s (%s) — %s of %s"
                          % (_clock_text(plan["start"]), plan["start_text"],
                             _clock_text(plan["end"]), plan["end_text"],
                             _clock_text(plan["length"]), _clock_text(plan["duration"]))))
    return lines


def clip_result_lines(plan):
    """What one finished cut is reported with, in the same shape the silence trim reports
    itself in - `Original duration ... → New ...`, then how much came off each end.

    The trim has to estimate its two halves, because a filter that removes silence from both
    ends leaves no record of which end it took from. A clip does not: MusicBee named both
    points, so `front` is its start time and `back` is what hung past the end. `total` is
    measured off the file rather than added up from those two, which is what makes a cut that
    came out short for a reason nobody planned for show up here instead of passing unnoticed.
    """
    before, after = plan.get("duration"), plan.get("cut_duration")
    if after is None:
        after = plan.get("length")
    if before is None or after is None:
        return []

    front = float(plan.get("start") or 0.0)
    back = 0.0 if plan.get("end") is None else max(0.0, float(before) - float(plan["end"]))
    total = max(0.0, float(before) - float(after))
    return [
        f"  {Colors.DIM}├─ Original duration: {float(before):.2f}s  →  New: {float(after):.2f}s{Colors.END}",
        f"  {Colors.DIM}└─ Clip removed: {front:.2f}s front, {back:.2f}s back (total: {total:.2f}s){Colors.END}",
    ]


def _clip_worker(index, total, plan):
    """Cut one file, and say what came of it - the job `run_clip_pass()` hands to a worker thread.

    Both halves of what it says go out in one `_safe_print`, the `[i/total]` header together with the
    result, because four threads finishing four different moments apart would otherwise weave half of
    one file's report into another's. The index rides back with the answer so the pass can hand the
    clear queue to MusicBee in the order the files were planned and agreed to rather than the order
    they happened to finish in - a queue whose lines shuffle between runs is a queue nobody can diff.

    Nothing may leave here. A cut that threw would otherwise take its answer with it, and the pass
    would count that file as neither cut nor failed, which is the one way a file can vanish from a
    report about itself - so a raised cut comes back as the same kind of answer a refused one does,
    and says so in the same words."""
    try:
        ok, name, note = clip_file(plan)
    except Exception as exc:                                    # one file cannot end the whole pass
        ok, name, note = False, plan["path"].name, "cutting raised %s: %s" % (
            type(exc).__name__, exc)

    if ok:
        block = ["[%d/%d] %sCut:%s %s" % (index, total, Colors.CYAN, Colors.END, name)]
        block += clip_result_lines(plan)
        if note:
            block.append("  %s! %s%s" % (Colors.YELLOW, note, Colors.END))
        _safe_print("\n".join(block) + "\n")
    else:
        trace.result("could not cut %s: %s" % (name, note))
        _safe_print("[%d/%d] %sCut:%s %s\n  %s! not cut: %s%s\n"
                    % (index, total, Colors.CYAN, Colors.END, name, Colors.RED, note, Colors.END))
    return index, ok, name, note


def run_clip_pass(report_path=None, auto_confirm=False, ask=input, entries=None, warning=None,
                  workers=None):
    """The whole pass: read the plugin's report, plan every row, print the plan, then cut.

    Returns `(cut, failed, refused)`. The plan goes to the console **before** anything is
    applied and the person is asked to agree to it, because this is the one pass in the
    program whose result cannot be undone: renaming has a manual override and normalization
    works on a copy, and neither of them can take a minute off the front of a recording.
    `auto_confirm` answers that question for a scripted run — the same word the renamer's
    `--auto` already means elsewhere, and the reason it is a parameter rather than a default.

    The cutting itself runs on `TUNING.max_workers` threads, the same setting the loudness pass
    works to and the same `--norm-threads` switch moves, because every minute spent waiting for one
    ffmpeg at a time is a minute the whole folder is not being fixed; `workers` overrides it for a
    caller that wants to say so out loud. Nothing about the agreement changes with the thread count:
    the plan is printed whole, one question is asked, and the queue handed back to MusicBee is in
    the order the plan was.

    `entries` is a report the caller has already read and narrowed, for a pass that only wants
    part of the library cut: the repair pass is pointed at a folder, while MusicBee's answer is
    about every folder it knows. Rows carrying `clear_extra_paths` pass them through to the plan,
    which is how a file renamed on the way here is still cleared under the name MusicBee may be
    holding it by."""
    narrowed = False
    if entries is None:
        try:
            entries, path, notes = read_clip_report(report_path)
        except ClipReportError as exc:
            _safe_print(f"{Colors.RED}{Colors.BOLD}No files were cut.{Colors.END}\n{exc}\n")
            return 0, 0, 0
    else:
        narrowed = True
        path = Path(report_path) if report_path else None
        notes = [warning] if warning else []

    if path:
        _safe_print(f"{Colors.DIM}Clip report: {path}{Colors.END}\n")
    for note in notes:
        _safe_print(f"{Colors.YELLOW}! {note}{Colors.END}\n")

    if not entries:
        # Two different empties, and the wrong one of the two sentences sends a person looking in
        # the wrong place. A whole library with no cut points is one fact; a folder with none, in
        # a library that has hundreds of them, is another - and the repair pass is always the
        # second, because it is pointed at a folder while MusicBee answered about every folder it
        # knows. Say which emptiness this is.
        if narrowed:
            print("Nothing in this folder is on MusicBee's list of cut points, so there is "
                  "nothing to cut here.")
        else:
            print("MusicBee reported no file with a start or end time, so there is nothing to cut.")
        return 0, 0, 0

    if not check_ffmpeg_available():
        print(f"{Colors.RED}FFmpeg was not found in your system's PATH, so nothing was cut.{Colors.END}")
        return 0, 0, 0

    plans = []
    for entry in entries:
        plan = plan_clip(entry)
        # A caller that renamed files on the way here knows names this report has never heard of.
        # They ride along on the plan so the clear queue can be written against every name MusicBee
        # may still be holding the file by.
        for key in ("clear_extra_paths", "original_path"):
            if entry.get(key):
                plan[key] = entry[key]
        plans.append(plan)
    to_cut = [plan for plan in plans if "reason" not in plan]
    refused = len(plans) - len(to_cut)

    print(f"{Colors.BOLD}The plan{Colors.END}  {Colors.DIM}(%d to cut, %d left alone){Colors.END}"
          % (len(to_cut), refused))
    for kind, name, detail in clip_plan_lines(plans):
        if kind == "cut":
            _safe_print(f"  {Colors.CYAN}cut{Colors.END}      {name}\n"
                        f"           {Colors.DIM}{detail}{Colors.END}\n")
        else:
            _safe_print(f"  {Colors.YELLOW}leave{Colors.END}    {name}\n"
                        f"           {Colors.DIM}{detail}{Colors.END}\n")

    if not to_cut:
        print("\nNothing to cut. Every file is staying exactly as it is.")
        return 0, 0, refused

    if not auto_confirm:
        print(f"\n{Colors.BOLD}Cutting re-encodes the audio of these {len(to_cut)} file(s) and there is no undo.{Colors.END}")
        try:
            answer = ask("Cut them now? (%sy%s/%sn%s): "
                         % (Colors.GREEN, Colors.END, Colors.RED, Colors.END))
        except (KeyboardInterrupt, EOFError):
            answer = "n"
        if answer.strip().lower() not in ("y", "yes"):
            print(f"\n{Colors.YELLOW}Stopped. Nothing was changed.{Colors.END}")
            return 0, 0, refused

    cut = failed = 0
    total = len(to_cut)
    threads = max(1, int(workers or TUNING.max_workers))
    print(f"\n{Colors.GREEN}Cutting {total} file(s) with {threads} worker thread(s)"
          f"{Colors.DIM} - the same thread count the loudness pass works to{Colors.END}"
          f"{Colors.END}")
    cut_indexes = []
    with ThreadPoolExecutor(max_workers=threads) as executor:
        futures = [executor.submit(_clip_worker, index, total, plan)
                   for index, plan in enumerate(to_cut, start=1)]
        for future in as_completed(futures):
            index, ok, name, note = future.result()
            if ok:
                cut += 1
                cut_indexes.append(index)
            else:
                failed += 1

    # In the order they were planned, printed and agreed to - not the order the threads happened to
    # finish them in. The file this queue becomes is read by a person, and a queue that reshuffles
    # itself between two runs of the same folder cannot be compared with the run before it.
    done = [to_cut[index - 1] for index in sorted(cut_indexes)]

    if done:
        # The second half of the job, and the half this program cannot do: MusicBee's own two
        # fields still say what the file used to be, so MusicBee clips the file it has just been
        # handed again, and the listener loses the same seconds twice. They are queued here, in a
        # file only MusicBee's plugin reads, and the person runs that when ready — a person who
        # has just watched twenty files go past deserves to decide when the library changes too.
        queue = write_clear_request(done, report_path=path)
        if queue:
            _safe_print(
                f"\n{Colors.BOLD}One more step, in MusicBee:{Colors.END} "
                f"{Colors.CYAN}Tools > yt-msd clear cuts{Colors.END}\n"
                f"  {Colors.DIM}MusicBee still holds the old start and end times for the {len(done)}"
                f" file(s) just cut, so it will clip them a second time until they are"
                f" cleared.{Colors.END}\n"
                f"  {Colors.DIM}Queued in {queue} - edit that file to leave any of them"
                f" alone.{Colors.END}\n")

    return cut, failed, refused


def clip_summary_line(cut, failed, refused):
    """The SESSION SUMMARY's one line about this pass."""
    parts = []
    if cut:
        parts.append(f"{Colors.GREEN}{cut} file(s) cut{Colors.END}")
    if refused:
        parts.append(f"{Colors.YELLOW}{refused} left alone{Colors.END}")
    if failed:
        parts.append(f"{Colors.RED}{failed} could not be cut{Colors.END}")
    if not parts:
        parts.append("nothing to cut")
    return ", ".join(parts)


# What this pass hands back to MusicBee once a cut is on disk: a queue of files whose two
# library fields have become lies. The plugin reads it when the person chooses
# Tools > yt-msd clear cuts, which is the moment a person decides that MusicBee should stop
# clipping a file yt-msd has already cut.
CLEAR_REQUEST_NAME = "mb_YtMsd.clear.txt"


def clear_request_path(report_path=None):
    """Where to leave the clear queue: beside the report that was read, because that is the
    plugin folder MusicBee actually loaded — the two plugin folders are not both read by every
    install, and a queue beside a report nobody loaded would never be seen."""
    if report_path:
        return Path(report_path).parent / CLEAR_REQUEST_NAME
    return Path(musicbee_plugin_dirs()[0]) / CLEAR_REQUEST_NAME


def _musicbee_time(seconds):
    """Seconds written the way MusicBee writes them — `3:58`, and `3:58.5` when there are
    fractions worth keeping. Whole seconds go without a fraction because that is the spelling
    MusicBee uses in its own columns, and a value it can read is the whole of this job."""
    if seconds is None:
        return ""
    value = float(seconds)
    if abs(value - round(value)) < 0.05:
        minutes, rest = divmod(int(round(value)), 60)
        return "%d:%02d" % (minutes, rest)
    minutes, rest = divmod(value, 60.0)
    return "%d:%05.2f" % (int(minutes), rest)


def write_clear_request(plans, report_path=None):
    """Queue the cut files for clearing, and return the path written (or None if it could not be).

    One file per line, and every line carries the two values that mean *no cut* in MusicBee —
    `0:00` for the start, and the file's new length for the end. MusicBee will not take the empty
    string here, and neither will it take anything at all until the plugin calls
    `Library_CommitTagsToFile`: measured 1 Jan 2027, twenty `Library_SetFileTag` calls in a row were
    each "accepted" and each read back unchanged, and only the commit moved them. The value that
    actually means "no cut" for the end has to be the file's new length, which only yt-msd knows —
    MusicBee's own Duration column reports `End − Start` rather than the file, so it cannot be asked.

    Plain text with a pipe between the parts, so a person can open the file, change a value or
    delete a line before anyone clicks anything in MusicBee. Only files whose cut actually
    succeeded are written here: a file that was not cut still needs MusicBee's clip, and clearing
    it would take time off a track for no reason.

    A plan may also carry `clear_extra_paths` - other paths this same file is known by. The repair
    pass uses that for the name a file had before it was renamed to its tags: MusicBee's library
    holds the old entry, the rescan adds the new one, and only the old one still carries the
    start and end times that have to go. Both are queued, so both come out clean, and the ghost of
    a renamed file stops arriving in every later scan as a cut that cannot be found.
    """
    if not plans:
        return None

    path = clear_request_path(report_path)
    lines = ["# Files yt-msd has cut. In MusicBee, run Tools > yt-msd clear cuts to stop",
             "# MusicBee clipping them a second time. Delete a line to leave that file alone.",
             "# Each line is: file|start|end — the values MusicBee should be left holding.",
             "# Written %s by yt-msd." % time.strftime("%Y-%m-%d %H:%M:%S")]
    for planned in plans:
        queued = _musicbee_time(planned["length"])
        for known in [planned["path"]] + list(planned.get("clear_extra_paths") or ()):
            lines.append("%s|0:00|%s" % (known, queued))

    try:
        path.write_text("\r\n".join(lines) + "\r\n", encoding="utf-8")
    except OSError as exc:
        trace.result("the clear queue could not be written to %s: %s" % (path, exc))
        return None
    return path


# ---------------------------------------------------------------------------------------
# Asking MusicBee to do its half — is it here, is it up, and how to reach it from a console
# ---------------------------------------------------------------------------------------
#
# Two of this pass's steps can only happen inside MusicBee's process, and the repair pass is a
# console program. `Task.cs` is the door: the plugin looks once a second for a request file
# beside itself and answers with a receipt. This half is the asking, and the three questions
# that have to be answered before asking anything:
#
#   Is MusicBee on this computer at all?   → if not, the clip steps are skipped and said about.
#   Is it running?                          → if not, it is started, and waited for.
#   Is the plugin loaded in the copy that is running? → the only question a message box cannot
#     answer, and the one a stale `mb_YtMsd.ready.txt` answers badly if it is not checked
#     against a live process id.
#
# The registry is where "installed" is answered, because that is where an installer leaves its
# name — both the 64 and 32 bit views of the uninstall list, since MusicBee has shipped both,
# plus the folders a person who accepted the default would have ended up with.

MUSICBEE_EXE = "MusicBee.exe"
PLUGIN_DLL_NAME = "mb_YtMsd.dll"

# The three files this half writes and reads, all beside the plugin: see Task.cs for the same
# three from the other side.
TASK_REQUEST_NAME = "mb_YtMsd.task.txt"
TASK_RESULT_NAME = "mb_YtMsd.task.done.txt"
READY_NAME = "mb_YtMsd.ready.txt"

# How long to wait for each job. A scan is a library query and is seconds. A clear writes,
# commits and reads back every file it was given — on MusicBee's own thread — so an hour on a
# big library is honest work, not a hang, and a timeout that fires early would tell a person to
# go and click something that is already being done.
TASK_TIMEOUT_SECONDS = {"scan": 300.0, "clear": 3600.0, "rescan": 1800.0}

# MusicBee's own start-up: a splash, a library load, and a plugin that only writes its ready
# file once all of that is through.
PLUGIN_START_TIMEOUT_SECONDS = 150.0

# What the person is told to click when the plugin cannot be reached, so the advice names the
# thing he would have clicked had he been doing this by hand.
TASK_MENU_NAMES = {"scan": "Tools > yt-msd clip", "clear": "Tools > yt-msd clear cuts",
                   "rescan": "Tools > yt-msd (the library refresh it does on its own)"}


class MusicBeeUnavailable(Exception):
    """A library job this program asked for and did not get, with what to do about it.

    Raised rather than answered with a False, because every caller is in the middle of a pass
    that is about to change files, and the state it must not reach is one where MusicBee still
    holds a start time for a file that has just been cut.
    """


def plugin_folder():
    """The plugin folder to talk through: the one that actually holds the yt-msd plugin.

    MusicBee reads two folders and only ever one of them is written by `--install`. Picking the
    one with the DLL in it is the difference between asking the plugin that is loaded and writing
    a request into a folder nothing is watching - which would look exactly like a slow answer."""
    for folder in musicbee_plugin_dirs():
        try:
            if Path(folder, PLUGIN_DLL_NAME).is_file():
                return Path(folder)
        except OSError:
            continue
    found = clip_report_paths()
    if found:
        return found[0].parent
    return Path(musicbee_plugin_dirs()[0])


def _tasklist_fields(image, text):
    """The rows of a `tasklist` answer that name `image`, split into columns.

    The lister is asked without a format sometimes and with CSV other times, and a filter that
    matches nothing answers with a sentence rather than rows - so both shapes are read here, and a
    listing that names nothing answers empty rather than as a parse failure.
    """
    listing = (text or "").lower()
    if image.lower() not in listing:
        return []
    if ",pid," in listing:                          # tasklist's own /FO CSV header
        for fields in csv.reader((text or "").splitlines()):
            if len(fields) >= 2 and fields[0].strip().lower() == image.lower():
                try:
                    yield [fields[0].strip(), int(fields[1])]
                except ValueError:
                    continue
        return
    for line in (text or "").splitlines():
        fields = line.split()
        if not fields or fields[0].lower() != image.lower():
            continue
        numeric = [field for field in fields if field.isdigit()]
        if numeric:                                  # the pid column, whatever columns came before
            yield [fields[0], int(numeric[-1])]


def _process_pids(image, run=subprocess.run):
    """The process ids of every running `image`.

    `tasklist` is what this asks, because it is in every Windows this program runs on and a
    third-party process library is not. A lister that would not start answers as nobody running,
    which is the safe answer: the worst it can do is start a second MusicBee.
    """
    try:
        result = run(["tasklist", "/FI", "IMAGENAME eq %s" % image, "/NH"],
                     capture_output=True, text=True, errors="ignore")
    except Exception as exc:
        trace.result("could not ask the process list: %s" % exc)
        return []
    listing = result.stdout or ""
    if image.lower() not in listing.lower():
        return []
    pids = []
    for fields in _tasklist_fields(image, listing):
        pids.append(fields[-1])
    return sorted(set(pids))


def _pid_alive(pid, run=subprocess.run):
    """Whether a process id is still running.

    Answers True when the question cannot be asked: a process list that would not start is not
    evidence that MusicBee died, and the timeout waiting for its answer is the thing that should
    decide that.
    """
    if not pid:
        return False
    try:
        result = run(["tasklist", "/FI", "PID eq %d" % int(pid), "/NH"],
                     capture_output=True, text=True, errors="ignore")
    except Exception:
        return True
    listing = result.stdout or ""
    return (" %d " % int(pid)) in listing or listing.strip().lower().endswith(str(int(pid)))


_UNINSTALL_KEY = r"Software\Microsoft\Windows\CurrentVersion\Uninstall"


def _uninstall_registry_entries():
    """Every name and folder the uninstall registry lists, both hives and both bit widths.

    This is where an installer says what it installed and where, which makes it the honest answer
    to "is MusicBee on this computer" for the many installs that live outside Program Files. A
    portable MusicBee writes nothing here, and that case is answered separately by its own data
    folder rather than guessed at from a missing registry key."""
    try:
        import winreg
    except ImportError:
        return []

    found = []
    hives = [(winreg.HKEY_LOCAL_MACHINE, getattr(winreg, "KEY_WOW64_64KEY", 0)),
             (winreg.HKEY_LOCAL_MACHINE, getattr(winreg, "KEY_WOW64_32KEY", 0)),
             (winreg.HKEY_CURRENT_USER, 0)]
    for hive, flag in hives:
        try:
            with winreg.OpenKey(hive, _UNINSTALL_KEY, 0, winreg.KEY_READ | flag) as key:
                for index in range(winreg.QueryInfoKey(key)[0]):
                    try:
                        with winreg.OpenKey(key, winreg.EnumKey(key, index)) as subkey:
                            entry = {}
                            for field in ("DisplayName", "InstallLocation", "DisplayIcon"):
                                try:
                                    entry[field] = winreg.QueryValueEx(subkey, field)[0]
                                except OSError:
                                    pass
                            if entry:
                                found.append(entry)
                    except OSError:
                        continue
        except OSError:
            continue
    return found


def musicbee_executables(isfile=os.path.isfile, environ=None, entries=None):
    """Every path on this machine that could be the MusicBee program, existing files only.

    The uninstall list first, because it is the only source that knows where a person who chose
    his own folder put it: `DisplayIcon` is the exe itself when the installer recorded one, and
    `InstallLocation` is the folder when it did not. The default folders come after, for the copy
    that installed cleanly and registered nothing useful."""
    environ = os.environ if environ is None else environ
    found = []

    for entry in (entries if entries is not None else _uninstall_registry_entries()):
        name = str(entry.get("DisplayName") or "").lower().replace(" ", "")
        if "musicbee" not in name:
            continue
        for field in ("DisplayIcon", "InstallLocation"):
            value = str(entry.get(field) or "").strip().strip('"')
            if not value:
                continue
            candidate = value if value.lower().endswith(".exe") else os.path.join(value, MUSICBEE_EXE)
            if candidate not in found:
                found.append(candidate)

    for variable in ("ProgramFiles", "ProgramFiles(x86)", "LOCALAPPDATA"):
        base = environ.get(variable) or ""
        if not base:
            continue
        for extra in ((), ("Programs",)):
            candidate = os.path.join(base, *extra, "MusicBee", MUSICBEE_EXE)
            if candidate not in found:
                found.append(candidate)

    return [path for path in found if isfile(path)]


def musicbee_data_dir(environ=None, isdir=os.path.isdir):
    """MusicBee's settings folder, or None when MusicBee has never been run here. The folder
    MusicBee loads its plugins out of, which is why a repair pass that cannot find the program
    but can find this folder knows to ask the person to start it rather than to install it."""
    environ = os.environ if environ is None else environ
    appdata = environ.get("APPDATA") or ""
    if not appdata:
        return None
    folder = os.path.join(appdata, "MusicBee")
    return folder if isdir(folder) else None


def musicbee_ready(plugin_dir=None):
    """What `mb_YtMsd.ready.txt` says: `{"pid": int, "started": str, "version": str}`, or None.

    The pid inside it may belong to a MusicBee that was killed rather than closed, which is why
    nobody asks this question directly - `musicbee_answered` is the one with an opinion about
    whether that pid is still there."""
    path = Path(plugin_dir or plugin_folder()) / READY_NAME
    try:
        fields = path.read_text(encoding="utf-8", errors="ignore").split("\t")
    except OSError:
        return None
    if not fields or not fields[0].strip().isdigit():
        return None
    return {"pid": int(fields[0].strip()),
            "started": fields[1].strip() if len(fields) > 1 else "",
            "version": fields[2].strip() if len(fields) > 2 else ""}


def musicbee_answered(plugin_dir=None, pid_alive=_pid_alive):
    """The plugin's own proof that it is loaded and listening, or None when there is no such proof.

    A ready file whose pid is gone is not proof of anything: MusicBee deletes it when it closes
    politely, and a crash, a killed process or a machine that lost power leaves the file behind
    holding a pid the operating system handed to something else a week later. Treating that as
    "MusicBee is up" is how a repair run comes to wait an hour on a program that is not there."""
    info = musicbee_ready(plugin_dir)
    if not info or not pid_alive(info["pid"]):
        return None
    return info


def musicbee_status(say=None, folder=None, start=True, answered=musicbee_answered,
                    pids=_process_pids, executables=musicbee_executables,
                    data_dir=musicbee_data_dir, launch=subprocess.Popen,
                    sleep=time.sleep, clock=time.monotonic,
                    timeout=PLUGIN_START_TIMEOUT_SECONDS, poll=1.0):
    """`(kind, message)`: whether MusicBee can be asked for a library job, and what to say if not.

      `ready`      the plugin is loaded and listening. Ask it whatever the pass needs.
      `absent`     there is no MusicBee on this computer at all. The clip steps are skipped, and
                   that is the right answer rather than a failure - a folder nobody has ever
                   clipped in MusicBee has nothing for those steps to make real.
      `not-ready`  MusicBee is here, or was started just now, but nothing in it answered. The
                   renames, the covers and the loudness go ahead anyway; the clips wait for a
                   MusicBee that is actually running, and the person is told which one to start.

    Starting MusicBee is done rather than suggested, because the pass is otherwise unattended and
    a person who left this running overnight should not be woken by a request to click an icon.
    What it will not do is carry on as though a silent plugin were an answer: every path that
    cannot reach the library says so in roughly the same number of words."""
    folder = Path(folder) if folder else plugin_folder()
    note = say or (lambda text: None)

    info = answered(folder)
    if info:
        return "ready", "MusicBee is running (pid %d), yt-msd plugin %s." % (
            info["pid"], info["version"] or "unknown version")

    running = pids(MUSICBEE_EXE)
    if running:
        return "not-ready", (
            "MusicBee is running (pid %s) but the yt-msd plugin did not answer. Restart MusicBee "
            "and check Options > Plugins that 'yt-msd' is enabled - a plugin is only loaded when "
            "MusicBee starts, so one rebuilt since it opened is not the one it is using."
            % ", ".join(str(pid) for pid in running))

    found = executables()
    if found:
        if not start:
            return "not-ready", ("MusicBee is not running. Start it (%s) and run this again."
                                  % found[0])
        note("MusicBee is not running - starting it, and waiting for the plugin to load...")
        try:
            launch(found[0])
        except OSError as exc:
            trace.result("MusicBee could not be started: %s" % exc)
            return "not-ready", ("MusicBee could not be started (%s). Start it yourself and run "
                                  "this again." % exc)

        deadline = clock() + timeout
        while clock() < deadline:
            info = answered(folder)
            if info:
                return "ready", ("MusicBee was started (pid %d) and the yt-msd plugin answered."
                                  % info["pid"])
            sleep(poll)
        return "not-ready", (
            "MusicBee was started but the yt-msd plugin never answered, so nothing was clipped. "
            "Open Options > Plugins, enable 'yt-msd', restart MusicBee, and run this again.")

    if data_dir():
        return "not-ready", (
            "MusicBee's settings are on this computer but its program was not found where an "
            "installer would have left it. Start MusicBee yourself and run this again.")
    return "absent", ("MusicBee was not found on this computer, so no file was clipped. Its start "
                      "and end times live only inside MusicBee, so only MusicBee can say which "
                      "files have them.")


def parse_task_receipt(text):
    """A plugin receipt - `scan<TAB>ok<TAB>found=242<TAB>2027-01-01 12:00:00` - taken apart.

    `error=` keeps the rest of the line, spaces and all. The reason a job failed is a sentence,
    and a whitespace split that keeps `could` and drops `not` is how a diagnostic arrives useless.
    """
    fields = str(text or "").strip().split("\t")
    receipt = {"task": fields[0].strip().lower() if fields else "",
               "outcome": fields[1].strip().lower() if len(fields) > 1 else "",
               "values": {}, "error": None, "text": text}
    parts = (fields[2].strip().split() if len(fields) > 2 else [])
    for index, token in enumerate(parts):
        key, equals, value = token.partition("=")
        if not equals:
            continue
        name = key.strip().lower()
        if name == "error":
            rest = " ".join(parts[index:])[len("error="):].strip()
            receipt["error"] = rest or "the plugin gave no reason"
            break
        try:
            receipt["values"][name] = int(value)
        except ValueError:
            receipt["values"][name] = value
    return receipt


def run_plugin_task(task, plugin_dir=None, say=None, timeout=None, poll=0.5,
                    sleep=time.sleep, clock=time.monotonic, answered=musicbee_answered,
                    folder=None):
    """Ask the loaded plugin for `scan`, `clear` or `rescan`, and bring back what it answers.

    The receipt is deleted **before** the question is asked, which is what lets a file that
    exists afterwards be an answer to *this* question rather than to last week's. The request is
    written beside itself and then moved into place, because a plugin that opened a half-written
    file would either wait forever or report that it had been asked for nothing.

    The waiting is not passive. Every few seconds the plugin's own proof of life is asked again,
    so a MusicBee closed part-way through an hour-long clear is reported as that rather than as a
    timeout an hour later - and the difference matters, because by then the files have been cut
    and the library has not been told."""
    folder = Path(folder) if folder else (Path(plugin_dir) if plugin_dir else plugin_folder())
    request, receipt = folder / TASK_REQUEST_NAME, folder / TASK_RESULT_NAME
    limit = timeout if timeout is not None else TASK_TIMEOUT_SECONDS.get(task, 600.0)

    try:
        if receipt.exists():
            receipt.unlink()
    except OSError as exc:
        raise MusicBeeUnavailable(
            "The plugin's answer file could not be cleared (%s), so this program cannot tell an "
            "answer to this run from an answer to the last one. Delete %s and run this again."
            % (exc, receipt))

    try:
        temp = folder / (TASK_REQUEST_NAME + ".writing")
        temp.write_text("# Asked for by yt-msd %s\r\n%s\r\n"
                        % (time.strftime("%Y-%m-%d %H:%M:%S"), task), encoding="utf-8")
        os.replace(str(temp), str(request))
    except OSError as exc:
        raise MusicBeeUnavailable(
            "MusicBee could not be asked for the %s (%s). Its plugin folder is %s."
            % (task, exc, folder))

    trace.note("asked the MusicBee plugin for: %s" % task)
    deadline = clock() + limit
    waited = 0
    while clock() < deadline:
        try:
            text = receipt.read_text(encoding="utf-8", errors="ignore")
        except OSError:
            text = ""
        parsed = parse_task_receipt(text) if text.strip() else None
        if parsed and parsed["task"] == task:
            trace.result("the MusicBee plugin answered %s: %s" % (task, text.strip()))
            return parsed

        waited += 1
        if waited % 20 == 0 and answered(folder) is None:
            raise MusicBeeUnavailable(
                "MusicBee stopped answering part-way through the %s. Start MusicBee again and run "
                "this again - files already changed stay as they are, and %s is the step that was "
                "left undone." % (task, TASK_MENU_NAMES.get(task, task)))
        sleep(poll)

    raise MusicBeeUnavailable(
        "MusicBee did not answer the %s request within %d seconds. That is the step it was asked "
        "to do (%s); if MusicBee is open, wait for its task message to finish and run this again."
        % (task, int(limit), TASK_MENU_NAMES.get(task, task)))


