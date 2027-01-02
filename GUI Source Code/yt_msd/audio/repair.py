# Open Source Software under the Apache License, Version 2.0
# Part of the yt_msd package (yt_msd.audio.repair).
"""The repair pass: making a folder of files match what MusicBee already says about them.
A library that has been through MusicBee's own editing accumulates three kinds of drift, and each of
them is invisible from the other two.
"""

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

# How many files make a repair pass worth warning about before it starts.
LONG_RUN_NOTICE_FILES = 100

# Every character a Windows file name cannot hold. They become spaces rather than vanishing, because
# `AC/DC - Highway` that loses its slash becomes `ACDC - Highway`, which is a different artist's file.
_ILLEGAL_FILENAME_CHARS = re.compile(r'[<>:"/\\|?*\x00-\x1f]')

# The kinds of answer `rename_target` gives, so a caller can count them without reading prose.
RENAME_MOVE = "move"
RENAME_SAME = "same"
RENAME_NO_TAGS = "no-tags"
RENAME_CLASH = "clash"


def sanitize_filename(text):
    """A tag value made into something a folder can actually hold a name made of."""
    words = _ILLEGAL_FILENAME_CHARS.sub(" ", str(text or ""))
    words = re.sub(r"\s+", " ", words)
    return words.strip().strip(". ")


def tag_filename(artist, title):
    """The name a file's own tags say it should have, or `""` when the tags do not say.
    Both halves are required.
    """
    artist = sanitize_filename(artist or "")
    title = sanitize_filename(title or "")
    if not artist or not title:
        return ""
    return RENAME_JOINER.join((artist, title))


def rename_target(path, artist=None, title=None, exists=None):
    """Where this file should live given the tags it carries: `(target, kind, detail)`.
    `kind` is one of `RENAME_MOVE` (there is a name to move to), `RENAME_SAME` (it already has it),
    `RENAME_NO_TAGS` (the tags do not name it) or `RENAME_CLASH` (something else already does).
    """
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
    """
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
    """One step's heading.
    Numbered out of five so a person who walks back to a two-hour run can tell where it got to
    without scrolling for the last thing it printed.
    """
    _safe_print(f"\n{Colors.CYAN}{Colors.BOLD}[{number}/5] {title}{Colors.END}"
                f"{'  ' + Colors.DIM + detail + Colors.END if detail else ''}\n")


def remap_report_entries(entries, moves):
    """The report's rows, with every path followed to wherever the rename pass put the file.
    Returns `(entries, followed)`.
    """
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
    """The report's rows that name a file inside the folder this run was pointed at, and the count of
    the rows that name one somewhere else.
    `--sub` decides this exactly as it decides every other pass's file list, because MusicBee
    answers about the whole library while a repair run is about a folder.
    """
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
    reading — in which case the reason has been printed and the caller skips the cut step.
    """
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
    swallowed.
    """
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
    """Everything a MusicBee-edited folder has drifted out of, put back in one run.
    Returns the counts the session summary is built out of.
    """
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
    # already left.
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
    # `files` is the list counted before step one, which is the same walk over the same folder - nothing
    # between the two steps can add a file, since every step so far only read.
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
        # Before the clear, and only because the clear matches files by path: MusicBee has to have met
        # these files under the names it is about to be asked to clear them by.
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
    A step that was skipped gets a line of its own rather than silence.
    """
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
