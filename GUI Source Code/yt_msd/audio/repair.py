# Open Source Software under the Apache License, Version 2.0
# Part of the yt_msd package (yt_msd.audio.repair).
"""The repair pass: making a folder of files match what MusicBee already says about them.

A library that has been through MusicBee's own editing accumulates three kinds of drift, and each
of them is invisible from the other two. The **file names** fall behind the artist and title tags
that were typed into MusicBee's tag editor. The **covers and album names** are missing from the
files that were downloaded before this program could fetch them. And the **start and end times** —
the ones a person sets in MusicBee to skip an intro — live in MusicBee's library and never in the
file, so they are honoured on that one computer and nowhere else.

`--repair` walks one folder and puts all three right in one run:

  1. **Ask MusicBee which files it clips.** Only its process can read those two fields. If
     MusicBee is not installed the answer is that there is nothing to cut, and the rest of the
     run goes ahead without it. If it is installed and shut, it is started.
  2. **Rename every file to the artist and title it carries.** Tags win, filename loses, because
     the tags are the thing that was edited on purpose.
  3. **Fetch what is missing** — a cover for a file with none, and the album name that arrives
     with it. Never a redo: a person pointing this at his whole library is not asking to have four
     hundred covers chosen over again.
  4. **Cut the clipped files** with ffmpeg, exactly where MusicBee was told to cut them, then ask
     the plugin to clear the two fields so the same seconds are not lost a second time.
  5. **Check the loudness**, and re-encode only the files that were never normalized at all.

The order is not the order the steps were asked for, and two of the swaps are load-bearing. The
clip scan comes first because it reads MusicBee's library by file path, so it has to happen while
the paths on disk are still the paths MusicBee holds; the renames are followed through the report
by hand afterwards. The library refresh comes immediately after the renames for the same reason
in reverse: by the time the clear asks MusicBee to stop clipping a renamed file, MusicBee has to
have met that file under its new name, or it will answer that the file is not in its library."""

import os
import re
import time
from pathlib import Path

from yt_msd.audio.artwork import ART_SOURCE_AUTO, art_summary_line, run_art_pass
from yt_msd.audio.clip import (ClipReportError, MusicBeeUnavailable, clip_summary_line,
                               musicbee_status, read_clip_report, run_clip_pass, run_plugin_task)
from yt_msd.audio.folders import audio_files
from yt_msd.audio.normalize import normalization_check_summary_line, run_normalization_check
from yt_msd.audio.tags import read_metadata_tags
from yt_msd.constants import TAGGABLE_EXTENSIONS
from yt_msd.util import trace
from yt_msd.util.console import Colors, _safe_print
from yt_msd.util.timefmt import _format_audio_duration


# What goes between the artist and the title. The same two spaces every other pass in this program
# writes, reads and predicts, so a file renamed here is spelled the way the rename pass would have
# spelled it and the two never disagree about whether a file still needs renaming.
RENAME_JOINER = " - "

# How many files make a repair pass worth warning about before it starts. A hundred is where a run
# stops being something you watch and becomes something you leave: the pass prints every file it
# touches, so past this many the screen scrolls for minutes on end, and a folder that scrolls for
# ten minutes without a word about taking ten minutes is indistinguishable from one that hung.
LONG_RUN_NOTICE_FILES = 100

# Every character a Windows file name cannot hold. They become spaces rather than vanishing,
# because `AC/DC - Highway` that loses its slash becomes `ACDC - Highway`, which is a different
# artist's file. A name that turns out to be a reserved device name (`Nul`, `Com1`) is refused by
# the file system when the rename is attempted, and that refusal is reported with the reason the
# operating system gave rather than worked around by inventing a name here.
_ILLEGAL_FILENAME_CHARS = re.compile(r'[<>:"/\\|?*\x00-\x1f]')

# The kinds of answer `rename_target` gives, so a caller can count them without reading prose.
RENAME_MOVE = "move"
RENAME_SAME = "same"
RENAME_NO_TAGS = "no-tags"
RENAME_CLASH = "clash"


def sanitize_filename(text):
    """A tag value made into something a folder can actually hold a name made of.

    Characters the file system refuses become spaces, runs of whitespace come down to one, and a
    trailing dot or space goes — Windows will not accept a name ending in either, and a rename that
    failed for that reason would otherwise look like a bug in this pass rather than a rule about
    file systems."""
    words = _ILLEGAL_FILENAME_CHARS.sub(" ", str(text or ""))
    words = re.sub(r"\s+", " ", words)
    return words.strip().strip(". ")


def tag_filename(artist, title):
    """The name a file's own tags say it should have, or `""` when the tags do not say.

    Both halves are required. A file with a title and no artist is not renamed to ` - Title`,
    because that sorts every half-tagged recording in the library into one heap at the top of the
    folder listing, which is worse than the name it already has."""
    artist = sanitize_filename(artist or "")
    title = sanitize_filename(title or "")
    if not artist or not title:
        return ""
    return RENAME_JOINER.join((artist, title))


def rename_target(path, artist=None, title=None, exists=None):
    """Where this file should live given the tags it carries: `(target, kind, detail)`.

    `kind` is one of `RENAME_MOVE` (there is a name to move to), `RENAME_SAME` (it already has it),
    `RENAME_NO_TAGS` (the tags do not name it) or `RENAME_CLASH` (something else already does). A
    clash is refused rather than resolved: two files wanting one name is a decision about a
    person's library that this program is not in a position to make, and the one thing it must not
    do is overwrite a recording to settle it.

    Tags are passed in rather than read here so the caller opens each file once — the same single
    read the clip plan and the cover search both want."""
    exists = (lambda target: target.exists()) if exists is None else exists
    wanted = tag_filename(artist, title)
    if not wanted:
        return None, RENAME_NO_TAGS, "no artist and title tags to name it from"
    if wanted == path.stem:
        return None, RENAME_SAME, "already named for its own tags"
    target = path.with_name(wanted + path.suffix)
    if exists(target):
        return None, RENAME_CLASH, "another file already holds the name %s" % target.name
    return target, RENAME_MOVE, wanted


def run_rename_to_tags(files, say=None):
    """Rename every file in `files` to the artist and title it carries.

    Returns `(renamed, already_named, no_tags, clashes, moves)`, where `moves` is the old-path to
    new-path map the clip report is followed through afterwards.

    Nothing is renamed into an existing name and nothing is renamed on incomplete tags. That is the
    point of the shape: this pass is meant to be pointed at a whole library, and a library of nine
    hundred files contains recordings whose tags are wrong in ways no program can see. Those come
    out of the run exactly as they went in, counted, and named in the output."""
    say = say or (lambda text: None)
    renamed = same = no_tags = clashes = 0
    moves = {}

    for path in files:
        artist, title = read_metadata_tags(path)
        target, kind, detail = rename_target(path, artist, title)

        if kind == RENAME_SAME:
            same += 1
            continue
        if kind == RENAME_NO_TAGS:
            no_tags += 1
            say(f"  {Colors.DIM}left alone:{Colors.END} {path.name} — {detail}")
            continue
        if kind == RENAME_CLASH:
            clashes += 1
            say(f"  {Colors.YELLOW}not renamed:{Colors.END} {path.name} — {detail}")
            continue

        try:
            path.rename(target)
        except OSError as exc:
            clashes += 1
            say(f"  {Colors.YELLOW}not renamed:{Colors.END} {path.name} — {exc}")
            continue

        renamed += 1
        moves[path] = target
        say(f"  {Colors.GREEN}renamed:{Colors.END} {path.name}  →  "
            f"{Colors.BOLD}{target.name}{Colors.END}")

    return renamed, same, no_tags, clashes, moves


def step(number, title, detail=""):
    """One step's heading. Numbered out of five so a person who walks back to a two-hour run can
    tell where it got to without scrolling for the last thing it printed."""
    _safe_print(f"\n{Colors.CYAN}{Colors.BOLD}[{number}/5] {title}{Colors.END}"
                f"{'  ' + Colors.DIM + detail + Colors.END if detail else ''}\n")


def remap_report_entries(entries, moves):
    """The report's rows, with every path followed to wherever the rename pass put the file.

    Returns `(entries, followed)`. The row keeps the path it was reported under in
    `original_path`, which is what lets the clear queue be written against both names: MusicBee's
    library still holds the entry under the name it knew the file by, and that entry — not the
    fresh one the rescan adds — is the one still carrying the start and end times.

    A row whose path was not moved and is not on disk any more is passed through untouched. It is
    refused by name further down, with a reason, which is the honest answer: this program does not
    guess at where a file a person moved by hand has gone."""
    if not moves:
        return list(entries), 0
    remapped = []
    followed = 0
    for entry in entries:
        moved = moves.get(Path(entry["path"]))
        if moved is None:
            remapped.append(entry)
            continue
        updated = dict(entry)
        updated["original_path"] = str(entry["path"])
        updated["clear_extra_paths"] = [str(entry["path"])]
        updated["path"] = moved
        remapped.append(updated)
        followed += 1
    return remapped, followed


def folder_report_entries(entries, folder, include_subfolders=False):
    """The report's rows that name a file inside the folder this run was pointed at, and the count
    of the rows that name one somewhere else.

    `--sub` decides this exactly as it decides every other pass's file list, because MusicBee
    answers about the whole library while a repair run is about a folder. The rows left out are
    counted and said out loud rather than dropped: a person who is told `241 files cut` about a
    library of 462 clips deserves to know the other 221 are still clipped, and that `--clip` is the
    word for all of them."""
    root = os.path.normcase(str(Path(folder).resolve()))
    inside, outside = [], 0
    for entry in entries:
        path = Path(entry["path"])
        try:
            resolved = os.path.normcase(str(path.resolve()))
        except OSError:
            resolved = os.path.normcase(str(path))
        parent = os.path.normcase(str(path.parent.resolve())) if path.parent.exists() else resolved
        if not resolved.startswith(root + os.sep) or (
                not include_subfolders and parent != root):
            outside += 1
            continue
        inside.append(entry)
    return inside, outside


def repair_clip_entries(folder, include_subfolders=False, moves=None, say=None):
    """Read the plugin's report, follow the renames through it, narrow it to this folder.

    Returns `(entries, report_path, outside)`, or `(None, None, 0)` when there is no report worth
    reading — in which case the reason has been printed and the caller skips the cut step."""
    say = say or (lambda text: None)
    try:
        entries, path, notes = read_clip_report()
    except ClipReportError as exc:
        _safe_print(f"{Colors.RED}! {exc}{Colors.END}\n")
        trace.result("the clip report could not be read: %s" % exc)
        return None, None, 0

    for note in notes:
        say(f"  {Colors.YELLOW}! {note}{Colors.END}")

    entries, followed = remap_report_entries(entries, moves or {})
    if followed:
        say(f"  {Colors.DIM}{followed} of those files were renamed on the way here; the report was"
            f" followed to their new names.{Colors.END}")

    inside, outside = folder_report_entries(entries, folder, include_subfolders)
    return inside, path, outside


def plugin_step(task, say=None):
    """Ask MusicBee for one library job, print its answer, and hand back the receipt.

    `None` comes back when the job could not be done, and every caller here has a desktop-only half
    of the same step that is still worth doing — so a refusal is printed and carried on past, never
    swallowed. What MusicBee could not do is named in its own words from the receipt, because
    "the plugin said no" is not something a person can act on."""
    say = say or (lambda text: None)
    try:
        receipt = run_plugin_task(task, say=say)
    except MusicBeeUnavailable as exc:
        _safe_print(f"{Colors.RED}! {exc}{Colors.END}\n")
        trace.result("the %s job could not be done: %s" % (task, exc))
        return None

    if receipt.get("error"):
        _safe_print(f"{Colors.RED}! MusicBee could not do the {task}: {receipt['error']}{Colors.END}\n")
        return receipt

    detail = " ".join("%s=%s" % (key, value) for key, value in sorted(receipt["values"].items()))
    say(f"  {Colors.DIM}MusicBee: {detail or 'done'}{Colors.END}")
    return receipt


def run_repair_pass(folder, include_subfolders=False, art_source=ART_SOURCE_AUTO,
                    album_names=True, norm_mode="ask", auto_confirm=False, ask=input,
                    redo_art=False, say=None):
    """Everything a MusicBee-edited folder has drifted out of, put back in one run. Returns the
    counts the session summary is built out of.

    The five steps are deliberately in this order and not the order a person would list them in,
    and the reason is that MusicBee's library is keyed by file path:

      The **scan** has to come before the **renames**, or the report names a thousand files that no
      longer exist under the names written in it. The **refresh** has to come after them and before
      the **clear**, or MusicBee is asked to forget the start time of a file it has never met under
      its new name and answers that the file is not in its library. **Covers** come before the cuts
      because a cover written before a re-encode is a cover destroyed by it. And the **loudness**
      comes last because it is the only step that reads files the other four have just finished
      changing.

    Every step that needs MusicBee can be skipped on its own. A folder on a machine with no
    MusicBee still gets its names, its covers and its loudness; it simply does not get cut, and
    says so twice - once when it is skipped and once in the summary."""
    folder = Path(folder)
    say = say or print
    began = time.monotonic()
    counts = {"musicbee": None, "clip": None, "clip_note": None, "norm": None, "art": None,
              "elapsed": None}

    _safe_print(f"\n{Colors.CYAN}{Colors.BOLD}{'═' * 50}{Colors.END}")
    _safe_print(f"{Colors.CYAN}{Colors.BOLD}  REPAIR PASS{Colors.END}  {folder}")
    _safe_print(f"{Colors.CYAN}{Colors.BOLD}{'═' * 50}{Colors.END}")
    say(f"{Colors.DIM}     Files are named after the tags they carry; covers and album names are")
    say(f"     fetched for the files that have none; MusicBee's start and end times are cut into")
    say(f"     the files for real; and the loudness is checked without re-encoding anything that")
    say(f"     was already normalized.{Colors.END}")

    # Counted here, before any of it, for one reason: the count is the only honest thing that can be
    # said about how long the run will take, and it cannot be said after the fact to a person who
    # already left. Measured 1 Jan 2027 - 626 files with `-sub`, a fast desktop, about fifteen
    # minutes end to end, which is a second and a half a file once every file is decoded for its
    # loudness and the clipped ones are re-encoded. Same reason the file list is not walked again in
    # step two: the renames that pass does happen after this count, and the count is about the walk.
    files = audio_files(folder, include_subfolders, TAGGABLE_EXTENSIONS)
    if len(files) > LONG_RUN_NOTICE_FILES:
        say(f"{Colors.YELLOW}     {len(files)} files here: this could take ten minutes or longer.")
        say(f"     Every file is decoded once to measure its loudness, and the ones MusicBee clips")
        say(f"     are re-encoded - about a second and a half a file on a fast computer. It prints")
        say(f"     every file it touches, so a screen that is moving is a screen that is working.")
        say(f"{Colors.END}")

    step(1, "MusicBee: which files does it clip?",
         "only MusicBee's own process can read those two fields")
    state, message = musicbee_status(say=say)
    clipping = state == "ready"
    if clipping:
        say(message)
        receipt = plugin_step("scan", say=say)
        if receipt is None or receipt.get("error"):
            clipping = False
            counts["clip_note"] = ("MusicBee was asked which files it clips and did not answer, so "
                                   "nothing was cut.")
            say(f"{Colors.YELLOW}  The clip steps are skipped for this run.{Colors.END}")
    else:
        _safe_print(f"{Colors.YELLOW}! {message}{Colors.END}")
        counts["clip_note"] = message
    counts["musicbee"] = "ready" if clipping else state

    step(2, "Renaming files to their own tags",
         "tags win; a file already named for its tags is left alone")
    # `files` is the list counted before step one, which is the same walk over the same folder -
    # nothing between the two steps can add a file, since every step so far only read.
    if not files:
        say(f"{Colors.YELLOW}No MP3 or M4A files found in this folder"
            f"{'' if include_subfolders else ' (subfolders are not included - use -sub for that)'}."
            f"{Colors.END}")
    renamed, same, no_tags, clashes, moves = run_rename_to_tags(files, say=say)
    say(f"\n  {Colors.GREEN}{renamed} file(s) renamed{Colors.END}"
        f"{Colors.DIM}, {same} already named"
        f"{', %d without tags' % no_tags if no_tags else ''}"
        f"{', %d refused' % clashes if clashes else ''}{Colors.END}")
    counts["rename"] = (renamed, same, no_tags, clashes)

    if clipping and moves:
        # Before the clear, and only because the clear matches files by path: MusicBee has to have
        # met these files under the names it is about to be asked to clear them by.
        say(f"  {Colors.DIM}Telling MusicBee about the new names...{Colors.END}")
        plugin_step("rescan", say=say)

    step(3, "Covers and album names that are missing",
         "a file that already has a picture is not opened")
    if redo_art:
        say(f"{Colors.YELLOW}--redo-art is not honoured here: a repair fills gaps, and choosing every")
        say(f"cover in a library again is not a repair. --art --redo-art does that on purpose.{Colors.END}")
    counts["art"] = run_art_pass(folder, source_mode=art_source, redo=False,
                                 album_names=album_names, include_subfolders=include_subfolders)

    step(4, "Cutting the files MusicBee was told to start or stop early",
         "re-encodes the audio of each file it cuts, and cannot be undone")
    if not clipping:
        say(f"{Colors.DIM}Skipped - MusicBee did not answer, and only MusicBee knows which of these"
            f" files it clips.{Colors.END}")
    else:
        entries, report_path, outside = repair_clip_entries(folder, include_subfolders, moves,
                                                            say=say)
        if entries is None:
            counts["clip_note"] = "MusicBee's clip report could not be read, so nothing was cut."
            say(f"{Colors.YELLOW}  Nothing was cut.{Colors.END}")
        else:
            if outside:
                say(f"  {Colors.DIM}{outside} file(s) with a cut point live outside this folder -"
                    f" --clip works on the whole library.{Colors.END}")
            cut, failed, refused = run_clip_pass(report_path=report_path, entries=entries,
                                                 auto_confirm=auto_confirm, ask=ask)
            counts["clip"] = (cut, failed, refused)
            if cut:
                say(f"\n  {Colors.DIM}Asking MusicBee to stop clipping the {cut} file(s) it just"
                    f" had cut...{Colors.END}")
                receipt = plugin_step("clear", say=say)
                if receipt is None or receipt.get("error"):
                    _safe_print(
                        f"{Colors.RED}! MusicBee was NOT told. Until it is, it will clip these"
                        f" files a second time: Tools > yt-msd clear cuts.{Colors.END}")

    step(5, "Loudness: only the files that never got normalized",
         "loose by design - a finished file is not re-encoded")
    if norm_mode == "off":
        say(f"{Colors.YELLOW}Skipping the loudness check (--norm=off).{Colors.END}")
    else:
        counts["norm"] = run_normalization_check(folder, include_subfolders)

    counts["elapsed"] = time.monotonic() - began
    return counts


def repair_summary_lines(counts):
    """The SESSION SUMMARY's lines about a repair run, in the order the run did them.

    A step that was skipped gets a line of its own rather than silence. `MusicBee cuts: skipped` is
    the difference between a run that did three of five things and a run that quietly did nothing at
    all, and it is the line a person reads at the end of an hour he was not watching.

    The clock goes last and only when it is real: a summary of a run whose length was never timed -
    one stood in for a check, or one assembled from a partial `counts` - says nothing about time
    rather than saying nothing at all wrongly."""
    lines = []
    if counts.get("rename"):
        renamed, same, no_tags, clashes = counts["rename"]
        extra = ", %d already named" % same
        extra += ", %d without tags" % no_tags if no_tags else ""
        extra += ", %d refused" % clashes if clashes else ""
        lines.append(f"  {Colors.GREEN}Renamed to tags:           {Colors.END} {renamed}"
                     f"{Colors.DIM}{extra}{Colors.END}")
    if counts.get("art") is not None:
        lines.append(f"  {Colors.GREEN}{art_summary_line(counts['art'])}{Colors.END}")
    if counts.get("clip") is not None:
        lines.append(f"  {Colors.GREEN}MusicBee cuts:             {Colors.END} "
                     f"{clip_summary_line(*counts['clip'])}")
    else:
        lines.append(f"  {Colors.YELLOW}MusicBee cuts:             skipped - "
                     f"{counts.get('clip_note') or 'MusicBee did not answer'}{Colors.END}")
    if counts.get("norm") is not None:
        lines.append(f"  {Colors.GREEN}Loudness:                  {Colors.END} "
                     f"{normalization_check_summary_line(*counts['norm'])}")
    if counts.get("elapsed"):
        taken = _format_audio_duration(counts["elapsed"])
        if taken:
            lines.append(f"  {Colors.CYAN}Time taken:                {Colors.END} {taken}")
    return lines
