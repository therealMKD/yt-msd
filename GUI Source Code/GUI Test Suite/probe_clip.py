r"""A MusicBee start time that becomes a real cut, and every way it can refuse to.

MusicBee's "start here" and "stop here" live in its library and not in the file, so the only
way they ever reach a phone is by cutting the file. That is the most destructive thing this
program does — it re-encodes a recording and takes part of it off — so what is held here is
mostly the **refusal** half: the values that must not be cut on, and the report that must not
be believed. The cut itself is run by this machine's real ffmpeg over real fixtures, so the
durations below are measured out of the files that came back, not asserted about a command
line.

Nothing here needs MusicBee. The plugin's report is written by hand, in the shape the plugin
writes it, and `yt_msd.audio.clip` is handed that file — which is the whole contract between
the two halves, and the reason they can be built and tested apart.

    python "GUI Source Code\GUI Test Suite\probe_clip.py"
"""
import contextlib
import io
import json
import os
import shutil
import subprocess
import sys
import time
from pathlib import Path
from random import Random

HERE = os.path.dirname(os.path.abspath(__file__))               # .../GUI Source Code/GUI Test Suite
SRC_DIR = os.path.dirname(HERE)                                 # GUI Source Code, which holds yt_msd
if SRC_DIR not in sys.path:
    sys.path.insert(0, SRC_DIR)
COPY_DIR = os.path.join(HERE, "copy")
FIX = Path(COPY_DIR) / "clip_fixtures"
shutil.rmtree(FIX, ignore_errors=True)
FIX.mkdir(parents=True, exist_ok=True)

from mutagen.id3 import APIC, ID3                               # noqa: E402
from mutagen.mp4 import MP4, MP4Cover                           # noqa: E402
from PIL import Image                                           # noqa: E402

from yt_msd.audio import clip as clip_mod                       # noqa: E402
from yt_msd.audio import normalize as norm_mod                  # noqa: E402  (same TUNING both passes read)
from yt_msd.audio.artwork import read_art                       # noqa: E402
from yt_msd.audio.probe import _ffmpeg_binary, _get_audio_duration  # noqa: E402
from yt_msd.audio.tags import read_metadata_tags, write_metadata_tags  # noqa: E402

FFMPEG = _ffmpeg_binary()
CHECKS = 0
FAILS = []


def jpeg_bytes(seed, size=48):
    """A real JPEG, noisy enough that nothing can pass it off by decoding a header. Written
    here rather than borrowed, because this probe's point is a picture that comes back out of
    an ffmpeg re-encode byte for byte."""
    random = Random(seed)
    image = Image.new("RGB", (size, size))
    pixels = image.load()
    for y in range(size):
        for x in range(size):
            pixels[x, y] = (random.randrange(256), (x * 5) % 256, (y * 7 + seed) % 256)
    buffer = io.BytesIO()
    image.save(buffer, "JPEG", quality=90)
    return buffer.getvalue()


JPEG = jpeg_bytes(7)


def check(label, cond, detail=""):
    global CHECKS
    CHECKS += 1
    print(f"{'ok  ' if cond else 'FAIL'} {label}" + ("" if cond else f"   [{detail}]"))
    if not cond:
        FAILS.append(label)


def tone(name, suffix, seconds=6):
    """A real encoded file of a known length, made by the ffmpeg this program would use."""
    path = FIX / name
    if suffix == ".mp4":
        command = [FFMPEG, "-v", "error", "-nostdin", "-y",
                   "-f", "lavfi", "-i", "testsrc=size=128x96:rate=10:duration=%d" % seconds,
                   "-f", "lavfi", "-i", "sine=frequency=440:duration=%d" % seconds,
                   "-pix_fmt", "yuv420p", "-c:v", "mpeg4", "-c:a", "aac", "-b:a", "128k"]
    else:
        command = [FFMPEG, "-v", "error", "-nostdin", "-y", "-f", "lavfi",
                   "-i", "sine=frequency=440:duration=%d" % seconds]
        command += (["-c:a", "libmp3lame", "-b:a", "192k"] if suffix == ".mp3"
                    else ["-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart"])
    subprocess.run(command + [str(path)], check=True)
    return path


def put_cover(path, data):
    """A cover written by mutagen directly, so a cut that keeps a picture is not being
    checked against the same writer that reads it back."""
    if path.suffix.lower() == ".mp3":
        tags = ID3(str(path))
        tags["APIC:"] = APIC(encoding=0, mime="image/jpeg", type=3, data=data)
        tags.save(str(path), v2_version=4)
    else:
        mp4 = MP4(str(path))
        mp4.tags["covr"] = [MP4Cover(data, imageformat=MP4Cover.FORMAT_JPEG)]
        mp4.save()
    return path


def report(rows, start_field=70, end_field=71, start_label="PlaybackStartTime",
           end_label="PlaybackEndTime", name="mb_YtMsd.clip.json"):
    """A report in exactly the shape the plugin writes it."""
    path = FIX / name
    path.write_text(json.dumps({
        "plugin": "1.1",
        "startField": start_field,
        "endField": end_field,
        "startFieldLabel": start_label,
        "endFieldLabel": end_label,
        "startFieldKind": "Time",
        "endFieldKind": "Time",
        "untouchedSample": [],
        "files": rows,
    }, indent=2), encoding="utf-8")
    return path


def row(path, start="", end="", duration="00:06"):
    return {"file": str(path), "start": start, "end": end, "duration": duration}


def raises(path):
    """Read a report expecting it to be refused, and hand back the message it refused with."""
    try:
        clip_mod.read_clip_report(path)
    except clip_mod.ClipReportError as exc:
        return str(exc)
    return ""


mp3 = tone("alpha.mp3", ".mp3")
m4a = tone("beta.m4a", ".m4a")
mp4 = tone("gamma.mp4", ".mp4")
put_cover(mp3, JPEG)
put_cover(m4a, JPEG)
write_metadata_tags(mp3, "The Album Lift", "Cut Me Exactly")

print()
print("=== the report: what may be cut from, and what may not ===")

good = report([row(mp3, start="2"), row(m4a, start="0:01", end="4")])
entries, used, notes = clip_mod.read_clip_report(good)

check("CP-1 a report the plugin wrote loads", len(entries) == 2, repr(len(entries)))
check("CP-2 and the path it loaded from is named, so the console can say what it read",
      Path(used) == good, repr(used))
check("CP-3 a report with nothing wrong in it carries no warnings", notes == [], repr(notes))
check("CP-4 the rows keep MusicBee's own spelling and are not quietly turned into numbers here",
      [e["start"] for e in entries] == ["2", "0:01"] and entries[1]["end"] == "4", repr(entries))
check("CP-5 and the file names come back as paths", entries[0]["path"] == mp3, repr(entries[0]["path"]))
check("CP-6 a report whose start field is not 70 is refused",
      "startField" in raises(report([], start_field=46, name="wrong_start.json")), "loaded instead")
check("CP-7 a report whose end field is not 71 is refused",
      "endField" in raises(report([], end_field=47, name="wrong_end.json")), "loaded instead")
check("CP-8 and every refusal says nothing was cut, because a person must know the files are alone",
      "Nothing was cut" in raises(report([], end_field=47, name="wrong_end2.json")))
check("CP-9 a report where MusicBee calls field 70 something else is refused outright",
      "moved its fields" in raises(report([], start_label="Custom1", name="moved.json")),
      "loaded instead")
check("CP-10 same for 71 — the label is the proof, not a comment",
      "moved its fields" in raises(report([], end_label="Publisher", name="moved2.json")))
check("CP-11 a label that differs from the expected one only in spacing is still that field",
      not raises(report([], start_label="Playback Start Time", name="spaced.json")),
      "refused a label that differs only by spaces")
check("CP-12 a report with no labels still loads, but says it is trusting the number alone",
      "trusting the number" in " ".join(
          clip_mod.read_clip_report(report([], start_label="", end_label="", name="bare.json"))[2]),
      "loaded silently")
check("CP-12b the words MusicBee actually answers with for 70 and 71 are believed - measured off this "
      "machine on 1 Jan 2027, they are Start and End, not the enum's own names",
      not raises(report([], start_label="Start", end_label="End", name="real_labels.json")),
      "refused the labels MusicBee really uses")
check("CP-12c and so are the names off MusicBee.Media.TagCode, in case a build reports those instead",
      not raises(report([], start_label="PlaybackStartTime", end_label="PlaybackEndTime",
                        name="enum_labels.json")),
      "refused the TagCode names")
check("CP-13 an empty report loads as empty rather than as an error",
      clip_mod.read_clip_report(report([], name="empty.json"))[0] == [])
check("CP-14 a row with no file in it is dropped rather than becoming a path",
      len(clip_mod.read_clip_report(report([row(mp3), {"file": "  "}], name="blank.json"))[0]) == 1)

missing = raises(FIX / "no_such_report.json")
check("CP-15 no report at all is an answer and not a crash", "no clip report" in missing,
      repr(missing[:60]))
check("CP-16 and it names the one thing that can make one: the plugin's own menu item",
      "Tools > yt-msd clip" in missing, repr(missing))
(FIX / "not_json.clip.json").write_text("this is not json", encoding="utf-8")
check("CP-17 a file that is not a report says so",
      "can read" in raises(FIX / "not_json.clip.json"))
(FIX / "list.clip.json").write_text("[1, 2, 3]", encoding="utf-8")
check("CP-18 and so does a report of the wrong shape",
      "not a clip report" in raises(FIX / "list.clip.json"))

older = FIX / "plugins_old" / "mb_YtMsd.clip.json"
newer = FIX / "plugins_new" / "mb_YtMsd.clip.json"
for folder in (older.parent, newer.parent):
    folder.mkdir(parents=True, exist_ok=True)
older.write_text("{}", encoding="utf-8")
time.sleep(0.02)
newer.write_text("{}", encoding="utf-8")
real_dirs = clip_mod.musicbee_plugin_dirs
clip_mod.musicbee_plugin_dirs = lambda: [str(older.parent), str(newer.parent)]
check("CP-19 with a report in two plugin folders, the one MusicBee wrote last is the one read",
      clip_mod.clip_report_path() == newer, repr(clip_mod.clip_report_path()))
clip_mod.musicbee_plugin_dirs = real_dirs
check("CP-20 and with no report anywhere it is pointed at a plugin folder, not at a guess",
      clip_mod.clip_report_path().name == "mb_YtMsd.clip.json"
      and "MusicBee" in str(clip_mod.clip_report_path()), repr(clip_mod.clip_report_path()))

print()
print("=== the values: what is a time, and what is only a number ===")

check("CP-21 plain seconds, with and without a fraction",
      clip_mod.parse_clip_time("72") == 72.0 and clip_mod.parse_clip_time("72.5") == 72.5)
check("CP-22 minutes and seconds", clip_mod.parse_clip_time("1:12.5") == 72.5)
check("CP-23 hours, minutes and seconds", clip_mod.parse_clip_time("1:02:03") == 3723.0)
check("CP-24 a comma is the decimal point of every locale that is not this one",
      clip_mod.parse_clip_time("1,5") == 1.5)
check("CP-25 spaces around a value are not part of the value",
      clip_mod.parse_clip_time("  4:00  ") == 240.0)
check("CP-26 an empty value is no time, which is not the same thing as a bad one",
      clip_mod.parse_clip_time("") is None and clip_mod.parse_clip_time(None) is None)
check("CP-27 text is not a time and is never guessed into one",
      clip_mod.parse_clip_time("abc") is None and clip_mod.parse_clip_time("4 o'clock") is None)
check("CP-28 a negative time is not a time", clip_mod.parse_clip_time("-3") is None)
check("CP-29 four colon-separated parts is not a time either",
      clip_mod.parse_clip_time("1:2:3:4") is None)
check("CP-30 the refusal quotes the value that could not be read",
      "not a start time" in clip_mod.plan_clip(
          {"path": mp3, "start": "quarter past", "end": ""}, duration=6.0)["reason"],
      repr(clip_mod.plan_clip({"path": mp3, "start": "quarter past", "end": ""}, duration=6.0)))

print()
print("=== the plan: what gets cut, and what is left alone ===")


def plan(path, start="", end="", duration=6.0):
    """One row, planned with the duration supplied — so the boundary rules below are being
    tested against a length, not against whatever ffprobe happens to say about a file."""
    return clip_mod.plan_clip({"path": path, "start": start, "end": end}, duration=duration)


front = plan(mp3, start="2")
check("CP-31 a start alone cuts from there to the end of the file",
      abs(front["start"] - 2.0) < 1e-6 and abs(front["length"] - 4.0) < 1e-6, repr(front))
check("CP-32 and the end stays open, which is what the printed plan has to be able to say",
      front["end"] is None, repr(front["end"]))
window = plan(mp3, start="0:01", end="4")
check("CP-33 a start and an end together cut that window and nothing else",
      abs(window["start"] - 1.0) < 1e-6 and abs(window["length"] - 3.0) < 1e-6, repr(window))
past_end = plan(mp3, start="1", end="99")
check("CP-34 an end past the end of the file is the end of the file, not a reason to skip it",
      abs(past_end["length"] - 5.0) < 1e-6, repr(past_end))
past_start = plan(mp3, start="400")
check("CP-35 a start that is not inside the file is refused — the net under a wrong unit",
      "past the end" in past_start.get("reason", ""), repr(past_start))
sliver = plan(mp3, start="5.6", end="6")
check("CP-36 a cut that would leave under a second of audio is refused",
      "leave" in sliver.get("reason", ""), repr(sliver))
open_sliver = plan(mp3, start="5.9")
check("CP-36b and so is an open-ended cut that would leave under a second at the end",
      "leave" in open_sliver.get("reason", ""), repr(open_sliver))
whole = plan(mp3, end="99")
check("CP-37 a row that asks for the whole file is refused: there is nothing to cut",
      "nothing to cut" in whole.get("reason", ""), repr(whole))
gone = plan(FIX / "not_here.mp3", start="1")
check("CP-38 a file the library names and the disk does not have is refused, not created",
      "not there" in gone.get("reason", ""), repr(gone))
(FIX / "notes.txt").write_text("lyrics", encoding="utf-8")
wrong_kind = plan(FIX / "notes.txt", start="1")
check("CP-39 a suffix this program has no codec for is refused",
      "not a file yt-msd cuts" in wrong_kind.get("reason", ""), repr(wrong_kind))
video = plan(mp4, start="1")
check("CP-40 a video file plans as video, which is the difference between copying and re-encoding it",
      video.get("video") is True, repr(video))
check("CP-41 and an audio file does not", front.get("video") is False, repr(front))
check("CP-42 the plan keeps MusicBee's own spelling beside the seconds, for the printed plan",
      window["start_text"] == "0:01" and window["end_text"] == "4", repr(window))
probed = clip_mod.plan_clip({"path": mp3, "start": "1", "end": ""})
check("CP-43 with no duration supplied it measures the file itself rather than trusting the report",
      probed["length"] is not None and abs(probed["length"] - 5.0) < 0.4, repr(probed))

print()
print("=== the command: why it is shaped like this ===")

audio_plan = plan(mp3, start="1.5", end="4.25")
command = clip_mod._clip_command(mp3, str(FIX / "out.mp3"), audio_plan)
seek_at, length_at, input_at = command.index("-ss"), command.index("-t"), command.index("-i")
check("CP-44 -ss and -t sit before -i, so both are measured from the start of the cut",
      seek_at < input_at and length_at < input_at, repr(command))
check("CP-45 and they carry the numbers the plan worked out",
      command[seek_at + 1] == "1.500" and command[length_at + 1] == "2.750", repr(command))
check("CP-46 the audio is re-encoded and never copied — a copied MP3 can only cut on a frame",
      "-codec:a" in command and "copy" not in command, repr(command))
check("CP-47 -vn stops ffmpeg choosing the cover as a video stream and mangling it",
      "-vn" in command, repr(command))
check("CP-48 the tags ride over with -map_metadata 0",
      "-map_metadata" in command, repr(command))
m4a_command = clip_mod._clip_command(m4a, str(FIX / "out.m4a"), plan(m4a, start="1"))
check("CP-49 an m4a asks for +faststart, as every pass here that writes one does",
      "-movflags" in m4a_command and "+faststart" in m4a_command, repr(m4a_command))
video_command = clip_mod._clip_command(mp4, str(FIX / "out.mp4"), video)
check("CP-50 a video file copies its picture stream and re-encodes only what is heard",
      "-c:v" in video_command and "copy" in video_command and "-vn" not in video_command,
      repr(video_command))

print()
print("=== the cut: what real ffmpeg does to real files ===")

before_mp3 = _get_audio_duration(mp3)
ok, name, note = clip_mod.clip_file(front)
after_mp3 = _get_audio_duration(mp3)
check("CP-51 the front of an mp3 is really gone: 6s became 4s",
      ok and abs(after_mp3 - 4.0) < 0.4, "ok=%s %.2f→%.2f %s" % (ok, before_mp3, after_mp3, note))
check("CP-52 and its tags came back where they were",
      read_metadata_tags(mp3) == ("The Album Lift", "Cut Me Exactly"),
      repr(read_metadata_tags(mp3)))
carried = read_art(mp3)
check("CP-53 and its cover is the same picture, byte for byte — not a re-encode of it",
      carried is not None and carried.data == JPEG,
      "None" if carried is None else "%d bytes" % len(carried.data))
ok, name, note = clip_mod.clip_file(clip_mod.plan_clip(
    {"path": m4a, "start": "0:01", "end": "4"}))
check("CP-54 an m4a cut to a window comes out the length of that window",
      ok and abs(_get_audio_duration(m4a) - 3.0) < 0.4,
      "ok=%s %.2f %s" % (ok, _get_audio_duration(m4a), note))
m4a_art = read_art(m4a)
check("CP-55 and a cover in an m4a survives the cut, which is the file shape that used to fail outright",
      m4a_art is not None and m4a_art.data == JPEG,
      "None" if m4a_art is None else "%d bytes" % len(m4a_art.data))
ok, name, note = clip_mod.clip_file(video)
check("CP-56 a video file is cut too — audio re-encoded, picture copied",
      ok and abs(_get_audio_duration(mp4) - 5.0) < 0.6,
      "ok=%s %.2f %s" % (ok, _get_audio_duration(mp4), note))

untouched = tone("delta.mp3", ".mp3")
untouched_bytes = untouched.read_bytes()
real_binary = clip_mod._ffmpeg_binary
clip_mod._ffmpeg_binary = lambda: str(FIX / "no_such_ffmpeg.exe")
failed_ok, failed_name, failed_note = clip_mod.clip_file(
    clip_mod.plan_clip({"path": untouched, "start": "1", "end": ""}))
clip_mod._ffmpeg_binary = real_binary
check("CP-57 when ffmpeg cannot be run the file is left exactly as it was, byte for byte",
      not failed_ok and untouched.read_bytes() == untouched_bytes, repr(failed_note))
check("CP-58 and the reason comes back with the failure rather than being printed and lost",
      bool(failed_note), repr(failed_note))
check("CP-59 no temp file is left beside the library by a cut that failed",
      not [p for p in FIX.glob("tmp*")], repr([p.name for p in FIX.glob("tmp*")]))

print()
print("=== the pass: what a person is shown, and what a person is asked ===")

plans = [clip_mod.plan_clip({"path": mp3, "start": "2", "end": ""}, duration=6.0),
         clip_mod.plan_clip({"path": FIX / "gone.mp3", "start": "1", "end": ""}, duration=6.0)]
lines = dict((name, (kind, detail)) for kind, name, detail in clip_mod.clip_plan_lines(plans))
check("CP-60 a file to be cut is announced as a cut, with the seconds beside it",
      lines[mp3.name][0] == "cut" and "0:02.000" in lines[mp3.name][1], repr(lines[mp3.name]))
check("CP-61 and a file that is refused is announced as left alone, with its reason",
      lines["gone.mp3"][0] == "refused" and "not there" in lines["gone.mp3"][1],
      repr(lines["gone.mp3"]))

pass_mp3 = tone("pass_a.mp3", ".mp3")
pass_report = report([row(pass_mp3, start="2"),
                      row(pass_mp3.parent / "gone.mp3", start="1"),
                      row(pass_mp3, start="400")], name="pass.json")
never_asked = []
cut, failed, refused = clip_mod.run_clip_pass(
    pass_report, auto_confirm=True, ask=lambda prompt: never_asked.append(prompt) or "n")
check("CP-62 the pass cuts what can be cut and reports the rest as left alone, in one line",
      (cut, failed, refused) == (1, 0, 2), repr((cut, failed, refused)))
check("CP-63 and the file it says it cut is really the shorter file",
      abs(_get_audio_duration(pass_mp3) - 4.0) < 0.4, "%.2f" % _get_audio_duration(pass_mp3))
check("CP-64 and a run that was told to go ahead is not asked again",
      never_asked == [], repr(never_asked))

held = tone("pass_b.mp3", ".mp3")
held_bytes = held.read_bytes()
held_report = report([row(held, start="2")], name="held.json")
cut, failed, refused = clip_mod.run_clip_pass(held_report, ask=lambda prompt: "n")
check("CP-65 asked no, nothing on disk changes at all",
      held.read_bytes() == held_bytes and cut == 0, repr((cut, failed, refused)))
def transcript_of(records):
    """What had already been printed when the pass stopped to ask."""
    return records[-1] if records else ""


asked, at_the_question = [], []
spoken = io.StringIO()


def answer_no(prompt):
    """Answers the way a person who changed his mind does — and records what had already
    been said at the moment the question was put, which is the only way to check that the
    warning is read before the answer is given rather than after it."""
    asked.append(prompt)
    at_the_question.append(spoken.getvalue())
    return "n"


with contextlib.redirect_stdout(spoken):
    clip_mod.run_clip_pass(held_report, ask=answer_no)
check("CP-66 the plan is spoken before the question, naming the file and the seconds it will cut at",
      asked and "pass_b.mp3" in transcript_of(at_the_question)
      and "0:02.000" in transcript_of(at_the_question), repr(at_the_question)[:200])
check("CP-66b and the warning that this cannot be undone is read before the answer is given",
      asked and "no undo" in transcript_of(at_the_question), repr(at_the_question)[:200])
check("CP-67 an empty report is answered without touching a file and without an error",
      clip_mod.run_clip_pass(report([], name="empty_pass.json"), auto_confirm=True) == (0, 0, 0))

whole_empty = io.StringIO()
with contextlib.redirect_stdout(whole_empty):
    clip_mod.run_clip_pass(report([], name="empty_pass.json"), auto_confirm=True)
check("CP-67b a whole library with no cut points is described as the library",
      "no file with a start or end time" in whole_empty.getvalue()
      and "this folder" not in whole_empty.getvalue(), repr(whole_empty.getvalue())[:200])

narrow_empty = io.StringIO()
with contextlib.redirect_stdout(narrow_empty):
    clip_mod.run_clip_pass(entries=[], auto_confirm=True)
check("CP-67c a folder narrowed down to nothing says the folder, and not the library - the report "
      "may name hundreds of cut files this folder is none of",
      "this folder" in narrow_empty.getvalue()
      and "no file with a start or end time" not in narrow_empty.getvalue()
      and clip_mod.run_clip_pass(entries=[], auto_confirm=True) == (0, 0, 0),
      repr(narrow_empty.getvalue())[:200])

check("CP-68 the summary line counts what the pass counted",
      "2 file(s) cut" in clip_mod.clip_summary_line(2, 1, 3)
      and "3 left alone" in clip_mod.clip_summary_line(2, 1, 3)
      and "1 could not be cut" in clip_mod.clip_summary_line(2, 1, 3),
      repr(clip_mod.clip_summary_line(2, 1, 3)))
check("CP-69 and says so plainly when there was nothing to do",
      clip_mod.clip_summary_line(0, 0, 0) == "nothing to cut",
      repr(clip_mod.clip_summary_line(0, 0, 0)))

print()
print("=== the queue handed back to MusicBee ===")

queue = FIX / clip_mod.CLEAR_REQUEST_NAME
queued = queue.read_text(encoding="utf-8") if queue.is_file() else ""
lines_queued = [line for line in queued.splitlines() if line.strip() and not line.startswith("#")]
parts = lines_queued[0].split("|") if lines_queued else []
check("CP-70 a file that was really cut is queued to have its MusicBee times cleared, beside the report it came from",
      queue.is_file() and len(lines_queued) == 1 and len(parts) == 3 and parts[0] == str(pass_mp3),
      repr(lines_queued))
check("CP-70b the line starts by asking MusicBee for no cut at the front, which is what a file with no front cut holds",
      parts[1:2] == ["0:00"], repr(parts))
check("CP-70c and it asks MusicBee to hold an end equal to the length the file actually came out at, because "
      "MusicBee's own Duration column reports end minus start and cannot be asked",
      len(parts) == 3 and abs((clip_mod.parse_clip_time(parts[2]) or 0.0)
                              - _get_audio_duration(pass_mp3)) < 0.3, repr(parts))
check("CP-70d a whole number of seconds is written the way MusicBee writes it, and a minute that rounds up "
      "carries instead of asking for 60 seconds",
      clip_mod._musicbee_time(238.0) == "3:58" and clip_mod._musicbee_time(59.99) == "1:00"
      and clip_mod._musicbee_time(2.5) == "0:02.50" and clip_mod._musicbee_time(None) == "",
      repr([clip_mod._musicbee_time(238.0), clip_mod._musicbee_time(59.99),
            clip_mod._musicbee_time(2.5), clip_mod._musicbee_time(None)]))
check("CP-71 a file that was never cut is not queued, because its MusicBee clip is still the only copy of the cut",
      str(pass_mp3.parent / "gone.mp3") not in queued, repr(queued[:120]))
check("CP-72 the queue says out loud what to click, in a file a person can open and edit first",
      "yt-msd clear cuts" in queued and queued.startswith("#"), repr(queued[:80]))
check("CP-73 and a run that cut nothing queues nothing at all",
      clip_mod.write_clear_request([]) is None)
check("CP-74 asked where to put the queue with no report to go by, it names the per-user plugin folder",
      clip_mod.clear_request_path().name == clip_mod.CLEAR_REQUEST_NAME
      and "MusicBee" in str(clip_mod.clear_request_path()), repr(clip_mod.clear_request_path()))

print()
print("=== the cut, on more than one thread ===")

# Every cut in this section is a real ffmpeg over a real file, run by the pass itself. What is under
# test is not that ffmpeg can work twice at once - it can - but that the pass still plans once, asks
# once, counts every file it was given and queues what it cut in the order it promised, when the
# answers come back in no particular order at all.
thread_files = [tone("thread_%d.mp3" % n, ".mp3") for n in (1, 2, 3)]
thread_report = report([row(path, start=str(n + 1)) for n, path in enumerate(thread_files)],
                       name="threads.json")
spoken_threads = io.StringIO()
with contextlib.redirect_stdout(spoken_threads):
    t_cut, t_failed, t_refused = clip_mod.run_clip_pass(thread_report, auto_confirm=True, workers=4)
check("CP-75 four threads cut three files, and every one came out at the length the plan asked for",
      (t_cut, t_failed, t_refused) == (3, 0, 0)
      and all(f"[{d}/3]" in spoken_threads.getvalue() for d in (1, 2, 3))
      and all(abs(_get_audio_duration(path) - (6.0 - n - 1)) < 0.4
              for n, path in enumerate(thread_files)),
      repr([(t_cut, t_failed, t_refused)]
           + ["%.2f" % _get_audio_duration(path) for path in thread_files]))
check("CP-76 the pass says out loud how many threads it is cutting to, and the number it was given",
      "3 file(s) with 4 worker thread(s)" in spoken_threads.getvalue(),
      repr(spoken_threads.getvalue()[:250]))

alone = tone("thread_alone.mp3", ".mp3")
spoken_alone = io.StringIO()
with contextlib.redirect_stdout(spoken_alone):
    clip_mod.run_clip_pass(report([row(alone, start="2")], name="alone.json"), auto_confirm=True)
check("CP-76b and left to itself it cuts to the same thread setting the loudness pass reads - one setting, both passes",
      ("1 file(s) with %d worker thread(s)" % clip_mod.TUNING.max_workers) in spoken_alone.getvalue()
      and clip_mod.TUNING is norm_mod.TUNING,
      repr(spoken_alone.getvalue()[:250]))

flaky_files = [tone("flaky_%d.mp3" % n, ".mp3") for n in (1, 2, 3)]
flaky_report = report([row(path, start="2") for path in flaky_files], name="flaky.json")
real_clip_file = clip_mod.clip_file


def flaky_cut(plan):
    """Stands in for the encoder so the awkward outcomes can be arranged on purpose: the second file
    fails, the first takes three times as long as the others, and the rest report the success the
    real cut would have. Real failures take a broken library to arrange; this one takes a folder."""
    name = plan["path"].name
    if name == "flaky_2.mp3":
        return False, name, "ffmpeg said no"
    time.sleep(0.30 if name == "flaky_1.mp3" else 0.02)
    plan["cut_duration"] = 4.0
    return True, name, None


clip_mod.clip_file = flaky_cut
try:
    spoken_flaky = io.StringIO()
    with contextlib.redirect_stdout(spoken_flaky):
        f_cut, f_failed, f_refused = clip_mod.run_clip_pass(flaky_report, auto_confirm=True,
                                                            workers=3)
    flaky_queue = [line for line
                   in (FIX / clip_mod.CLEAR_REQUEST_NAME).read_text(encoding="utf-8").splitlines()
                   if line.strip() and not line.startswith("#")]
finally:
    clip_mod.clip_file = real_clip_file

check("CP-77 a file that could not be cut is still counted as one failure among the others, threads and all",
      (f_cut, f_failed, f_refused) == (2, 1, 0)
      and "not cut: ffmpeg said no" in spoken_flaky.getvalue(),
      repr([(f_cut, f_failed, f_refused), spoken_flaky.getvalue()[-200:]]))
check("CP-78 and the queue handed back to MusicBee is in the order the files were planned and agreed to, not the "
      "order the threads finished them in - a queue that shuffles between runs cannot be compared with the last one",
      [Path(line.split("|")[0]).name for line in flaky_queue] == ["flaky_1.mp3", "flaky_3.mp3"],
      repr(flaky_queue))


def raising_cut(plan):
    """The one outcome a pool of threads must never be allowed to produce: a file that raises on the
    way out, and so never comes back as either cut or failed."""
    if plan["path"].name == "flaky_1.mp3":
        raise RuntimeError("the encoder fell over")
    plan["cut_duration"] = 4.0
    return True, plan["path"].name, None


clip_mod.clip_file = raising_cut
try:
    spoken_raise = io.StringIO()
    with contextlib.redirect_stdout(spoken_raise):
        r_cut, r_failed, r_refused = clip_mod.run_clip_pass(flaky_report, auto_confirm=True,
                                                            workers=3)
finally:
    clip_mod.clip_file = real_clip_file
check("CP-79 a cut that throws inside its thread comes back as a counted failure, said out loud, not a file nobody counted",
      (r_cut, r_failed, r_refused) == (2, 1, 0)
      and "raised RuntimeError" in spoken_raise.getvalue()
      and "[1/3]" in spoken_raise.getvalue(),
      repr([(r_cut, r_failed, r_refused), spoken_raise.getvalue()[-200:]]))

print()
print("%d/%d checks passed" % (CHECKS - len(FAILS), CHECKS))
if FAILS:
    print("FAILED:")
    for label in FAILS:
        print("  " + label)
    sys.exit(1)
sys.exit(0)



