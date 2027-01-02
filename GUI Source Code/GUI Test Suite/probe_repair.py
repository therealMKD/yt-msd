r"""A folder brought back in line with MusicBee: names built from tags, and a loudness check that knows when to keep out.

`--repair` is four desktop passes and two library jobs glued together, and the two things most
likely to go wrong in it are not the ffmpeg. One is a **rename that overwrites a recording** because
two files wanted the same name. The other is a **loudness check that re-encodes a finished
library** - and would happily do it again next week, because a file whose true peak already sits at
the ceiling can never be brought to target by gain, so a check that reads the LUFS number alone
finds it "off target" forever and spends a generation of audio every time to say so.

Both halves are checked against real files in a real temp folder, with no MusicBee and no network:
the plugin's protocol is walked with the plugin played by a thread that writes the same three files
beside the plugin that the real plugin writes. The measurements the loudness check works from are
handed to it directly, which is the only way to hold up a file 3.5 LU from target beside one that
is a hundredth of a dB from what any gain could do about it.

    python "GUI Source Code\GUI Test Suite\probe_repair.py"
"""
import contextlib
import io
import os
import shutil
import sys
import threading
from pathlib import Path

HERE = os.path.dirname(os.path.abspath(__file__))               # .../GUI Source Code/GUI Test Suite
SRC_DIR = os.path.dirname(HERE)                                 # GUI Source Code, which holds yt_msd
if SRC_DIR not in sys.path:
    sys.path.insert(0, SRC_DIR)
COPY_DIR = os.path.join(HERE, "copy")
FIX = Path(COPY_DIR) / "repair_fixtures"
shutil.rmtree(FIX, ignore_errors=True)
FIX.mkdir(parents=True, exist_ok=True)

from yt_msd.audio import clip as clip_mod                       # noqa: E402
from yt_msd.audio import normalize as norm_mod                  # noqa: E402
from yt_msd.audio import repair as repair_mod                   # noqa: E402
from yt_msd.audio.tags import read_metadata_tags, write_metadata_tags  # noqa: E402
from yt_msd.cli_help import cli_help_text                       # noqa: E402

CHECKS = 0
FAILS = []


def check(label, cond, detail=""):
    global CHECKS
    CHECKS += 1
    print(f"{'ok  ' if cond else 'FAIL'} {label}" + ("" if cond else f"   [{detail}]"))
    if not cond:
        FAILS.append(label)


def mp3(folder, name, artist=None, title=None):
    """A tagged file, or an untagged one. Nothing in these checks needs audible audio: the rename
    pass reads tags and moves bytes, and the loudness check is handed its measurement."""
    path = folder / name
    path.write_bytes(b"")
    if artist or title:
        write_metadata_tags(path, artist, title)
    return path


P = Path(r"D:\Test Music\t.mp3")     # one file, named the way MusicBee's report names it

# One row of MusicBee's clip report, in the shape `read_clip_report` answers with.
CLIPPED = {"path": str(P), "start": "0:03.5", "end": "3:58", "reported_duration": "4:05"}

# Where a report lives is itself an answer the passes are asked about, so the fixture has one.
OUT = FIX / "report"
shutil.rmtree(OUT, ignore_errors=True)
OUT.mkdir(parents=True)
REPORT = OUT / "mb_YtMsd.clip_report.txt"


def swallow(*_args, **_kwargs):
    """A `say` that keeps a pass's printing out of the probe's own output."""


def captured(call, *args, **kwargs):
    """What a pass printed, without the probe's output being drowned by it."""
    buffer = io.StringIO()
    with contextlib.redirect_stdout(buffer):
        result = call(*args, **kwargs)
    return result, buffer.getvalue()


# ---------------------------------------------------------------------------------------
# RR-A: the name a file's tags say it should have
# ---------------------------------------------------------------------------------------

check("RR-A1 artist and title become the name every other pass in this program already predicts, spaces and all",
      repair_mod.tag_filename("a-ha", "  Take On Me ") == "a-ha - Take On Me"
      == repair_mod.tag_filename(" a-ha ", "Take On Me"),
      repair_mod.tag_filename("a-ha", "  Take On Me "))
check("RR-A2 a file missing either half is not named: a title with no artist would sort the whole library into one heap",
      repair_mod.tag_filename(None, "Take On Me") == ""
      == repair_mod.tag_filename("a-ha", None) == repair_mod.tag_filename("   ", "T")
      == repair_mod.tag_filename(None, None))
check("RR-A3 a character Windows refuses becomes a space rather than vanishing, because AC/DC without the slash is a different artist",
      repair_mod.sanitize_filename('AC/DC: The "Best"') == "AC DC The Best"
      and "?" not in repair_mod.sanitize_filename("What?")
      and "<>" not in repair_mod.sanitize_filename("a<b>c")
      and "|" not in repair_mod.sanitize_filename("a|b"),
      repr(repair_mod.sanitize_filename('AC/DC: The "Best"')))
check("RR-A4 a name is trimmed of the trailing dot and space Windows will not accept, and of the doubled spaces the substitutions leave behind",
      repair_mod.sanitize_filename("  Track One.   ") == "Track One"
      and repair_mod.sanitize_filename("a  <b>  c") == "a b c",
      repr([repair_mod.sanitize_filename("  Track One.   "),
           repair_mod.sanitize_filename("a  <b>  c")]))
check("RR-A5 both halves are sanitized before they are joined, so a colon inside a tag cannot build a name that cannot be written",
      repair_mod.tag_filename("Beyoncé: Feature", "Halo / Remix")
      == "Beyoncé Feature - Halo Remix",
      repr(repair_mod.tag_filename("Beyoncé: Feature", "Halo / Remix")))

target = Path("D") / "Music" / "Old Name.mp3"
check("RR-A6 a file whose tags name a different name gets that name, in its own folder, keeping its own suffix",
      repair_mod.rename_target(target, "a-ha", "Take On Me")
      == (Path("D") / "Music" / "a-ha - Take On Me.mp3", repair_mod.RENAME_MOVE, "a-ha - Take On Me"),
      repr(repair_mod.rename_target(target, "a-ha", "Take On Me")))
check("RR-A7 a file its tags already match is the one answer that means nothing whatever is done to it",
      repair_mod.rename_target(Path("D") / "Music" / "a-ha - Take On Me.mp3", "a-ha", "Take On Me")[1]
      == repair_mod.RENAME_SAME)
check("RR-A8 tags that do not name a file are a reason and not a guess",
      repair_mod.rename_target(target, "a-ha", None)[:2] == (None, repair_mod.RENAME_NO_TAGS))
check("RR-A9 a name already held is refused, and the refusal names the file holding it - nothing here overwrites a recording",
      repair_mod.rename_target(target, "a-ha", "Take On Me", exists=lambda p: True)[:2]
      == (None, repair_mod.RENAME_CLASH)
      and "Take On Me.mp3" in repair_mod.rename_target(
          target, "a-ha", "Take On Me", exists=lambda p: True)[2],
      repair_mod.rename_target(target, "a-ha", "Take On Me", exists=lambda p: True))

# ---------------------------------------------------------------------------------------
# RR-B: the rename, over real files with real tags
# ---------------------------------------------------------------------------------------

B = FIX / "rename"
B.mkdir()
moved = mp3(B, "Whatever it was called.mp3", artist="a-ha", title="Take On Me")
kept = mp3(B, "Talk Talk - It's My Life.mp3", artist="Talk Talk", title="It's My Life")
blank = mp3(B, "download (7).mp3")
twin_one = mp3(B, "First.mp3", artist="Twin", title="Same")
twin_two = mp3(B, "Second.mp3", artist="Twin", title="Same")

announced = []
listing, text = captured(repair_mod.run_rename_to_tags, [moved, kept, blank, twin_one, twin_two],
                         say=announced.append)
renamed, same, no_tags, clashes, moves = listing
said = "\n".join(announced)

check("RR-B1 a file is renamed to the artist and title it carries, and the bytes are the same file at the new name",
      renamed == 2 and not moved.exists() and (B / "a-ha - Take On Me.mp3").is_file(),
      (renamed, moved.exists(), sorted(p.name for p in B.iterdir())))
check("RR-B2 the moves map records the name MusicBee's report still calls the file by, which is what the clip pass follows it by",
      moves == {moved: B / "a-ha - Take On Me.mp3", twin_one: B / "Twin - Same.mp3"}, repr(moves))
check("RR-B3 a file whose name its tags already spell is counted and left alone",
      same == 1 and kept.is_file(), (same, kept.exists()))
check("RR-B4 a file with no tags is left where it is, said about, and not renamed to something invented for it",
      no_tags == 1 and blank.is_file() and "download (7).mp3" in said,
      (no_tags, blank.exists(), said[:120]))
check("RR-B5 two files that want one name: the first takes it, the second keeps its own, and nothing is written over anything",
      clashes == 1 and twin_two.is_file() and not twin_one.exists()
      and (B / "Twin - Same.mp3").is_file()
      and read_metadata_tags(B / "Twin - Same.mp3") == ("Twin", "Same")
      and sum(1 for p in B.iterdir() if p.name.startswith("Twin")) == 1
      and "Second.mp3" in said,
      (clashes, twin_two.exists(), twin_one.exists(),
       sorted(p.name for p in B.iterdir() if p.name.startswith("Twin"))))
check("RR-B6 every file the pass touched is named in the output by what happened to it, so a rename over nine hundred files can be read",
      "renamed:" in said and "left alone:" in said and "not renamed:" in said
      and "→" in said, said[:200])
check("RR-B7 renaming writes no tags: the tags are the source of the name, so a rename cannot be the thing that changes them",
      read_metadata_tags(B / "a-ha - Take On Me.mp3") == ("a-ha", "Take On Me")
      and read_metadata_tags(blank) == (None, None))

# ---------------------------------------------------------------------------------------
# RR-C: following the renames through MusicBee's report, and narrowing it to this folder
# ---------------------------------------------------------------------------------------

C = FIX / "scope"
(C / "Album").mkdir(parents=True)
own = C / "Album" / "Old Song.mp3"
deep = C / "Album" / "Below" / "Deep Song.mp3"
deep.parent.mkdir()
own.write_bytes(b"")
deep.write_bytes(b"")
rows = [{"path": str(own), "start": "0:03", "end": "", "reported_duration": ""},
        {"path": str(deep), "start": "", "end": "3:00", "reported_duration": ""}]

remapped, followed = repair_mod.remap_report_entries(rows,
                                                     {own: C / "Album" / "Artist - Song.mp3"})
check("RR-C1 a renamed file is followed to its new name, and the row remembers the name MusicBee still calls it by",
      remapped[0]["path"] == C / "Album" / "Artist - Song.mp3"
      and remapped[0]["original_path"] == str(own) and followed == 1,
      repr(remapped[0]))
check("RR-C1b the name the file had rides along for the clear queue, because that entry still holds the cut",
      remapped[0]["clear_extra_paths"] == [str(own)] and remapped[0]["path"] != own,
      repr(remapped[0]))
check("RR-C2 a row whose file was not moved passes through untouched - this program does not guess at where a file went",
      remapped[1]["path"] == str(deep) and "original_path" not in remapped[1],
      repr(remapped[1]))
check("RR-C3 with no moves to make, remapping is the same rows it was handed and says so with a zero",
      repair_mod.remap_report_entries(rows, {})[1] == 0
      and repair_mod.remap_report_entries(rows, {})[0] == rows)

check("RR-C4 pointed at one folder, the report is narrowed to that folder - and the rows left out are counted, not dropped",
      repair_mod.folder_report_entries(rows, C / "Album")
      == ([rows[0]], 1),
      repair_mod.folder_report_entries(rows, C / "Album"))
check("RR-C5 -sub widens the report exactly as it widens every other pass in the run",
      len(repair_mod.folder_report_entries(rows, C / "Album", include_subfolders=True)[0]) == 2
      and repair_mod.folder_report_entries(rows, C / "Album", include_subfolders=True)[1] == 0,
      repair_mod.folder_report_entries(rows, C / "Album", include_subfolders=True))
check("RR-C6 a folder that is not the parent of a row's file keeps that row out, however similar the paths look",
      repair_mod.folder_report_entries(rows, C / "Album" / "Below") == ([rows[1]], 1),
      repair_mod.folder_report_entries(rows, C / "Album" / "Below"))

read_back = []


def fake_read_report():
    """The plugin's answer, as this probe writes it: rows, the path it was found at, and the notes."""
    return [dict(row) for row in rows], C / "mb_YtMsd.clip.json", []


repair_mod.read_clip_report, real_read_report = fake_read_report, repair_mod.read_clip_report
(inside, report_path, outside), printed = captured(
    repair_mod.repair_clip_entries, C / "Album", False,
    {own: C / "Album" / "Artist - Song.mp3"}, say=announced.append)
check("RR-C7 the report, the renames and the folder are settled in one call, and the narrowed rows are the new names",
      [str(entry["path"]) for entry in inside] == [str(C / "Album" / "Artist - Song.mp3")]
      and outside == 1 and report_path == C / "mb_YtMsd.clip.json",
      (inside, outside, report_path))
check("RR-C8 a person is told when rows he could have expected are not in this folder",
      "followed to their new names" in announced[-1] and len(inside) == 1, announced[-1:])
repair_mod.read_clip_report = real_read_report

# ---------------------------------------------------------------------------------------
# RR-D: the clear queue, which has to name every name MusicBee may still be holding a file by
# ---------------------------------------------------------------------------------------

D = FIX / "queue"
D.mkdir()
old_name, new_name = D / "Old Song.mp3", D / "Artist - Song.mp3"
old_name.write_bytes(b"")
new_name.write_bytes(b"")
queue_path = clip_mod.write_clear_request(
    [{"path": new_name, "length": 238.0, "clear_extra_paths": [old_name]}],
    report_path=D / "mb_YtMsd.clip.json")
queued = queue_path.read_text(encoding="utf-8")
asked = [line for line in queued.splitlines() if line and not line.startswith("#")]

check("RR-D1 a renamed file is queued under both its names, because the old entry is the one still holding the times",
      len(asked) == 2 and any(str(old_name) in line for line in asked)
      and any(str(new_name) in line for line in asked), asked)
check("RR-D2 both names are asked to be left with the same values: no start, and the file's new length as its end",
      all("|0:00|3:58" in line for line in asked), asked)
check("RR-D3 the queue lands beside the report that was read, since that is the plugin folder MusicBee actually loaded",
      queue_path.parent == D and queue_path.name == clip_mod.CLEAR_REQUEST_NAME, str(queue_path))
check("RR-D4 a file nobody renamed is queued once, exactly as it has always been",
      len([line for line in clip_mod.write_clear_request(
          [{"path": new_name, "length": 238.0}], report_path=D / "r.json")
          .read_text(encoding="utf-8").splitlines()
          if line and not line.startswith("#")]) == 1)

# ---------------------------------------------------------------------------------------
# RR-E: a cut, reported in the shape the silence trim already reports itself in
# ---------------------------------------------------------------------------------------

pilot_text = "\n".join(clip_mod.clip_result_lines(
    {"path": Path("a-ha - Take On Me.m4a"), "duration": 241.28, "cut_duration": 238.0,
     "start": 3.28, "end": 241.28, "length": 238.0}))
check("RR-E1 the line a clip is reported with carries the before and after length, as the silence trim's does",
      "Original duration: 241.28s  →  New: 238.00s" in pilot_text, pilot_text)
check("RR-E2 and it names how much came off each end - which a clip knows exactly, so it does not have to say approximately",
      "Clip removed: 3.28s front, 0.00s back (total: 3.28s)" in pilot_text, pilot_text)
check("RR-E3 a cut away from both ends says so with both numbers",
      "Clip removed: 4.00s front, 4.00s back" in "\n".join(clip_mod.clip_result_lines(
          {"duration": 240.0, "cut_duration": 232.0, "start": 4.0, "end": 236.0, "length": 232.0})),
      clip_mod.clip_result_lines(
          {"duration": 240.0, "cut_duration": 232.0, "start": 4.0, "end": 236.0, "length": 232.0}))
check("RR-E4 an end left at the file's own end takes nothing off the back, and says zero rather than guessing",
      "0.00s back" in "\n".join(clip_mod.clip_result_lines(
          {"duration": 100.0, "cut_duration": 96.0, "start": 4.0, "end": None, "length": 96.0})))
check("RR-E5 the total comes off the file rather than being added up from what was asked for, so a cut that came out short is visible",
      "total: 10.00s)" in "\n".join(clip_mod.clip_result_lines(
          {"duration": 240.0, "cut_duration": 230.0, "start": 4.0, "end": None, "length": 236.0})),
      clip_mod.clip_result_lines(
          {"duration": 240.0, "cut_duration": 230.0, "start": 4.0, "end": None, "length": 236.0}))
check("RR-E6 the two branches of this report share their drawing: same box corners, same wording around the durations",
      all(frag in pilot_text for frag in ("├─ Original duration:", "└─ Clip removed:"))
      and "├─ Original duration:" in Path(SRC_DIR, "yt_msd", "audio", "normalize.py").read_text(
          encoding="utf-8"),
      pilot_text)
check("RR-E7 a cut that was never measured says nothing, but a planned length is enough to report the ask",
      clip_mod.clip_result_lines({"path": Path("x.mp3"), "start": 1.0}) == []
      and len(clip_mod.clip_result_lines({"duration": 10.0, "length": 6.0, "start": 1.0})) == 2,
      clip_mod.clip_result_lines({"duration": 10.0, "length": 6.0, "start": 1.0}))

# ---------------------------------------------------------------------------------------
# RR-F: the loudness gate - when a file is finished, and when it never started
# ---------------------------------------------------------------------------------------

TARGET, CEILING = float(norm_mod.TARGET_LUFS), float(norm_mod.TRUE_PEAK)

done, done_gain, done_reason = norm_mod.normalization_needed(-16.01, -1.7)
check("RR-F1 a file this program already normalized is left alone, down to its hundredth of a dB",
      done is False and abs(done_gain - 0.01) < 1e-9, (done, done_gain, done_reason))
check("RR-F2 the reason a file is skipped says what was offered and where the line is, so a skip is not a silence",
      "+0.01 dB to offer" in done_reason and "0.10 dB" in done_reason, done_reason)

hot_peak, hot_gain, hot_reason = norm_mod.normalization_needed(-19.5, -1.6)
check("RR-F3 a file 3.5 LU from target is judged on the 0.6 dB its own true peak still allows, not on the loudness column",
      hot_peak is True and abs(hot_gain - (CEILING - -1.6)) < 1e-9, (hot_peak, hot_gain, hot_reason))
check("RR-F4 and it is offered on the gain rather than the loudness, which is the whole reason the check is written this way",
      TARGET - -19.5 > norm_mod.REPAIR_NORM_TOLERANCE_DB
      and abs(hot_gain) < TARGET - -19.5 and hot_peak is True,
      (TARGET - -19.5, hot_gain))
peak_done, peak_gain, peak_reason = norm_mod.normalization_needed(-18.9, CEILING)
check("RR-F4b and that is the one and only re-encode it ever gets: measured after it, the same file offers nothing",
      peak_done is False and abs(peak_gain) < 1e-9 and "already normalized" in peak_reason,
      (peak_done, peak_gain, peak_reason))

quiet, quiet_gain, quiet_reason = norm_mod.normalization_needed(-11.0, -8.0)
check("RR-F5 a recording that never went through anything is found: five dB of gain sitting there unused",
      quiet is True and abs(quiet_gain + 5.0) < 1e-9 and "never normalized" in quiet_reason,
      (quiet, quiet_gain, quiet_reason))
check("RR-F6 the reason names which half of the file is the reason, because a loud one and a quiet one are not the same job",
      "from its loudness" in quiet_reason, quiet_reason)

loud, loud_gain, loud_reason = norm_mod.normalization_needed(-13.0, -0.2)
check("RR-F7 a file that came out too hot is re-encoded too - the gate is loose, not deaf, and pulls down as well as up",
      loud is True and loud_gain < 0.0, (loud, loud_gain, loud_reason))
check("RR-F8 when the true peak is what the gain would run into, that is what the reason says",
      "from its true peak" in norm_mod.normalization_needed(-26.0, -7.5)[2]
      and norm_mod.normalization_needed(-26.0, -7.5)[0] is True,
      norm_mod.normalization_needed(-26.0, -7.5))

inside_line = norm_mod.normalization_needed(TARGET - (norm_mod.REPAIR_NORM_TOLERANCE_DB - 0.01), -6.0)
outside_line = norm_mod.normalization_needed(TARGET - (norm_mod.REPAIR_NORM_TOLERANCE_DB + 0.01), -6.0)
check("RR-F9 the line is a line: a hundredth inside it is skipped, a hundredth outside it is re-encoded",
      inside_line[0] is False and outside_line[0] is True, (inside_line, outside_line))
check("RR-F10 a file that could not be measured is left alone and said about, rather than re-encoded on a guess",
      norm_mod.normalization_needed(None, None)
      == (False, 0.0, "could not be measured, so it is being left alone"),
      norm_mod.normalization_needed(None, None))
check("RR-F11 the tolerance is the number --help promises, so the flag list cannot drift from the pass it describes",
      norm_mod.REPAIR_NORM_TOLERANCE_DB == 0.1 and "0.1 dB of gain is still" in cli_help_text(),
      (norm_mod.REPAIR_NORM_TOLERANCE_DB, "0.1 dB of gain is still" in cli_help_text()))
at_the_worst, worst_gain, worst_reason = norm_mod.normalization_needed(TARGET - 0.05, -1.7)
half_a_dB, half_gain, half_reason = norm_mod.normalization_needed(TARGET - 0.15, -1.7)
check("RR-F12 the line sits above the 0.05 dB that was the worst a finished library ever offered, "
      "and below the half-dB files that really are half a dB quiet",
      at_the_worst is False and half_a_dB is True, (at_the_worst, worst_gain, half_a_dB, half_gain))

# ---------------------------------------------------------------------------------------
# RR-G: the loudness check over a folder, with the measuring and the encoding stood in for
# ---------------------------------------------------------------------------------------

import time                                                  # noqa: E402

G = FIX / "loud"
G.mkdir()
FILES = {"good-one.mp3": (-16.01, -1.7), "good-two.mp3": (-15.90, -2.0),
         "limited.mp3": (-19.50, -1.6), "never-done.mp3": (-11.0, -8.0),
         "too-hot.mp3": (-13.0, -0.2), "unreadable.mp3": (None, None)}
for _name in FILES:
    mp3(G, _name)

real_measure, real_encode = norm_mod.measure_loudness, norm_mod.normalize_file
encoded = []


def fake_measure(path):
    input_i, input_tp = FILES[path.name]
    if input_i is None:
        return None, None, "ffmpeg died on this one"
    return input_i, input_tp, None


def fake_encode(index, total, path, custom_norm_cmd=None):
    encoded.append(path.name)
    return True, path.name, None


norm_mod.measure_loudness, norm_mod.normalize_file = fake_measure, fake_encode
loud_counts, loud_text = captured(norm_mod.run_normalization_check, G, False, 2.0, 1)
already, fixed, failed, unreadable, offers = loud_counts
norm_mod.measure_loudness, norm_mod.normalize_file = real_measure, real_encode

check("RR-G1 the files that were already normalized are never handed to the encoder - not once, not one generation",
      "good-one.mp3" not in encoded and "good-two.mp3" not in encoded
      and "limited.mp3" not in encoded, encoded)
check("RR-G2 the files that were never normalized are, and each exactly once",
      sorted(encoded) == ["never-done.mp3", "too-hot.mp3"], encoded)
check("RR-G3 the counts say what happened to every file, and add up to the folder",
      (already, fixed, failed, unreadable, len(offers)) == (3, 2, 0, 1, 5),
      (already, fixed, failed, unreadable, len(offers)))
check("RR-G4 a file that could not be measured is counted apart and kept out of the encoder",
      unreadable == 1 and "unreadable.mp3" not in encoded
      and "could not be measured" in loud_text, (unreadable, encoded))
check("RR-G5 every file is named with its measurement and the verdict on it, so 400 skips can be read instead of trusted",
      "Measured: -16.01 LUFS" in loud_text and "Measured: -11.00 LUFS" in loud_text
      and "never normalized" in loud_text, loud_text[:200])
check("RR-G6 the settings line names the target, the ceiling and the line, before the walk rather than after it",
      "Target Loudness=-16 LUFS" in loud_text and "2.00 dB of gain is available" in loud_text,
      loud_text[:400])
check("RR-G7 the summary line is one line about the four counts, whatever it ends up carrying after them",
      "4 already at target" in norm_mod.normalization_check_summary_line(4, 2, 1, 3)
      and norm_mod.normalization_check_summary_line(4, 2, 1, 3).count("could not") == 2,
      norm_mod.normalization_check_summary_line(4, 2, 1, 3))
check("RR-G7b the check hands back what every measurable file was owed, so the folder's numbers outlive its scrollback",
      len(offers) == 5 and sorted(round(abs(g), 2) for g in offers) == [0.01, 0.1, 0.1, 3.0, 5.0],
      sorted(round(abs(g), 2) for g in offers))
check("RR-G8 the pass ends by saying what the folder was owed on average and at its most, out of what it measured",
      "offers avg 1.64 dB, highest 5.00 dB" in loud_text, loud_text[-300:])
check("RR-G9 and the summary line about the whole pass carries those same two numbers, so a finished library reads as finished",
      "offers avg 0.03 dB, highest 0.05 dB"
      in norm_mod.normalization_check_summary_line(3, 0, 0, 0, [0.01, 0.05, 0.02]),
      norm_mod.normalization_check_summary_line(3, 0, 0, 0, [0.01, 0.05, 0.02]))
check("RR-G9b a folder where nothing could be measured offers no zero to read as a quiet library",
      "nothing measurable" in norm_mod.normalization_check_summary_line(0, 0, 0, 1, []),
      norm_mod.normalization_check_summary_line(0, 0, 0, 1, []))

# ---------------------------------------------------------------------------------------
# RR-H: the plugin's protocol - three files beside the plugin, and the questions asked first
# ---------------------------------------------------------------------------------------

H = FIX / "plugin"
H.mkdir()


def alive(folder):
    """The plugin's own proof that it is loaded and listening, as `musicbee_answered` answers it."""
    return {"pid": 4242, "started": "2027-01-01 09:00:00", "version": "1.0"}


class FakePlugin:
    """MusicBee's side of the protocol, played by a thread: it watches for the request file this
    program writes beside the plugin and answers with the receipt the real plugin writes. Nothing
    in these checks needs MusicBee, which is what the protocol is for."""

    def __init__(self, folder, reply="ok\tfound=7", answer=True):
        self.folder, self.reply, self.answer = folder, reply, answer
        self.taken = []
        self.stop = threading.Event()
        self.thread = threading.Thread(target=self.run, daemon=True)
        self.thread.start()

    def run(self):
        request = self.folder / clip_mod.TASK_REQUEST_NAME
        while not self.stop.is_set():
            if self.answer and request.exists():
                try:
                    text = request.read_text(encoding="utf-8")
                    request.unlink()
                except OSError:
                    time.sleep(0.02)
                    continue
                task = [line.strip() for line in text.splitlines()
                        if line.strip() and not line.strip().startswith("#")][0].split()[0]
                self.taken.append(task)
                time.sleep(0.05)
                (self.folder / clip_mod.TASK_RESULT_NAME).write_text(
                    task + "\t" + self.reply, encoding="utf-8")
            time.sleep(0.02)

    def close(self):
        self.stop.set()
        self.thread.join(timeout=2)


listener = FakePlugin(H)
receipt = clip_mod.run_plugin_task("scan", folder=H, answered=alive, poll=0.02, timeout=10.0)
check("RR-H1 a job asked for is a job answered: the request goes out and the receipt comes back with its numbers",
      receipt["task"] == "scan" and receipt["outcome"] == "ok"
      and receipt["values"] == {"found": 7} and listener.taken == ["scan"],
      (receipt, listener.taken))
check("RR-H2 the request is written whole - the temp name is moved into place, so nothing is left beside the plugin",
      (H / clip_mod.TASK_REQUEST_NAME).exists() is False
      and any(name.endswith(".writing") for name in os.listdir(H)) is False,
      sorted(os.listdir(H)))

(H / clip_mod.TASK_RESULT_NAME).write_text("clear\tok\tcleared=99\tstale\n", encoding="utf-8")
stale = clip_mod.run_plugin_task("scan", folder=H, answered=alive, poll=0.02, timeout=10.0)
check("RR-H3 yesterday's answer is deleted before the question is asked, so a run cannot be handed last week's number",
      stale["values"] == {"found": 7} and "cleared" not in str(stale["values"]), stale)
listener.close()

try:
    captured(clip_mod.run_plugin_task, "clear", folder=H, answered=alive, poll=0.02, timeout=0.4)
    silence = None
except clip_mod.MusicBeeUnavailable as exc:
    silence = str(exc)
check("RR-H4 a plugin that never answers is said about by name, with the menu item a person would click instead",
      silence and "clear" in silence and "yt-msd clear cuts" in silence, silence)

try:
    captured(clip_mod.run_plugin_task, "scan", folder=H,
             answered=lambda folder: None, poll=0.02, timeout=30.0)
    vanished = None
except clip_mod.MusicBeeUnavailable as exc:
    vanished = str(exc)
check("RR-H5 a MusicBee that goes away part-way through is reported as that, not waited on until the timeout",
      vanished and "stopped answering" in vanished, vanished)

check("RR-H6 a receipt's numbers come back as numbers, in the tab shape the plugin writes them",
      clip_mod.parse_task_receipt("scan\tok\tfound=242")["values"] == {"found": 242},
      clip_mod.parse_task_receipt("scan\tok\tfound=242"))
check("RR-H7 an error receipt keeps its whole sentence, because a reason cut at the first space is not a reason",
      clip_mod.parse_task_receipt("clear\terror\terror=probe file is present - run Tools once")["error"]
      == "probe file is present - run Tools once",
      clip_mod.parse_task_receipt("clear\terror\terror=probe file is present - run Tools once"))
check("RR-H8 a clear's tally comes back whole, which is what the repair pass reports from",
      clip_mod.parse_task_receipt("clear\tok\tqueued=3 cleared=3 missing=0 stuck=0")["values"]
      == {"queued": 3, "cleared": 3, "missing": 0, "stuck": 0})
check("RR-H9 every job that can be asked for has a timeout and a name, so no request is un-timed or undescribed",
      set(clip_mod.TASK_TIMEOUT_SECONDS) == set(clip_mod.TASK_MENU_NAMES) == {"scan", "clear", "rescan"},
      (sorted(clip_mod.TASK_TIMEOUT_SECONDS), sorted(clip_mod.TASK_MENU_NAMES)))

(H / clip_mod.READY_NAME).write_text("4242\t2027-01-01 09:00:00\t1.0\n", encoding="utf-8")
check("RR-H10 the ready file is read for the pid and the plugin version, the only proof a plugin is loaded",
      clip_mod.musicbee_ready(H) == {"pid": 4242, "started": "2027-01-01 09:00:00", "version": "1.0"},
      clip_mod.musicbee_ready(H))
check("RR-H11 a ready file whose pid is gone proves nothing, which is why the pid is checked and not just the file",
      clip_mod.musicbee_answered(H, pid_alive=lambda pid: False) is None
      and clip_mod.musicbee_ready(H)["pid"] == 4242,
      clip_mod.musicbee_answered(H, pid_alive=lambda pid: False))
(H / clip_mod.READY_NAME).write_text("MusicBee\n", encoding="utf-8")
check("RR-H12 a ready file that is not a ready file answers as none, rather than as a process that never was",
      clip_mod.musicbee_ready(H) is None and clip_mod.musicbee_answered(H) is None,
      clip_mod.musicbee_ready(H))
(H / clip_mod.READY_NAME).unlink()
check("RR-H13 no ready file at all means the plugin never loaded, which is a different answer from a dead one",
      clip_mod.musicbee_ready(H) is None and clip_mod.musicbee_answered(H) is None)


def status(**over):
    """One `musicbee_status` with every real-world question answered by hand, so these checks ask
    about a machine that is not this one and cannot be made untrue by what is installed here."""
    answers = {"answered": lambda folder: None, "pids": lambda image: [],
               "executables": lambda: [], "data_dir": lambda: None,
               "launch": lambda exe: None, "sleep": lambda seconds: None,
               "clock": time.monotonic, "timeout": 0.05, "poll": 0.0}
    answers.update(over)
    return clip_mod.musicbee_status(folder=H, **answers)


state, message = status(answered=alive)
check("RR-H14 a plugin that answers says so, with the pid and version that proved it",
      state == "ready" and "4242" in message and "1.0" in message, (state, message))
state, message = status(pids=lambda image: [1234])
check("RR-H15 MusicBee running with nothing listening is the one case that needs a restart said out loud",
      state == "not-ready" and "1234" in message and "Options > Plugins" in message, (state, message))
state, message = status()
check("RR-H16 no MusicBee on the computer is its own answer, and it is the one that skips the clips",
      state == "absent" and "not found on this computer" in message, (state, message))
seen = []


def third_time(folder):
    seen.append(1)
    return alive(folder) if len(seen) > 3 else None


state, message = status(answered=third_time, executables=lambda: [r"C:\MusicBee\MusicBee.exe"],
                        launch=seen.append)
check("RR-H17 MusicBee installed and shut is started rather than suggested, and waited for",
      state == "ready" and r"C:\MusicBee\MusicBee.exe" in seen, (state, message, seen))
state, message = status(executables=lambda: [r"C:\MusicBee\MusicBee.exe"], launch=seen.append)
check("RR-H18 a MusicBee that was started but never loaded the plugin says what to enable, rather than timing out",
      state == "not-ready" and "Options > Plugins" in message, (state, message))
state, message = status(data_dir=lambda: r"C:\Users\mason\AppData\Roaming\MusicBee")
check("RR-H19 a portable MusicBee that wrote nothing to the registry is found by its settings folder, and asked for",
      state == "not-ready" and "yourself" in message, (state, message))
asked_before = len(seen)
state, message = status(executables=lambda: [r"C:\MusicBee\MusicBee.exe"], start=False,
                        launch=seen.append)
check("RR-H20 asked not to start anything, it names the program and stops - nothing is launched that was not wanted",
      state == "not-ready" and len(seen) == asked_before and r"C:\MusicBee\MusicBee.exe" in message,
      (state, message, seen))

registry = [{"DisplayName": "MusicBee", "InstallLocation": r"D:\Bee"},
            {"DisplayName": "MusicBee", "DisplayIcon": '"D:\\Other\\MusicBee.exe"'},
            {"DisplayName": "VLC media player", "InstallLocation": r"D:\VLC"},
            {"DisplayName": "MusicBee Beta"}]
found = clip_mod.musicbee_executables(
    isfile=lambda path: path in {r"D:\Bee\MusicBee.exe", r"D:\Other\MusicBee.exe"},
    environ={}, entries=registry)
check("RR-H21 the uninstall registry answers where MusicBee lives, either way an installer records it",
      found == [r"D:\Bee\MusicBee.exe", r"D:\Other\MusicBee.exe"], found)
check("RR-H22 a program that is not MusicBee is not MusicBee, and a path that is not there is not a program",
      all("VLC" not in path for path in found)
      and clip_mod.musicbee_executables(isfile=lambda path: False, environ={}, entries=registry) == [],
      found)


class Listing:
    def __init__(self, stdout):
        self.stdout = stdout


def listing(command, **kwargs):
    return Listing("Image Name          PID  Session Name\n"
                   "MusicBee.exe       4242  Console\n")


check("RR-H23 the process list is read for the pid, and a listing that says nothing runs answers as nobody does",
      clip_mod._process_pids("MusicBee.exe", run=listing) == [4242]
      and clip_mod._process_pids("MusicBee.exe",
                                 run=lambda c, **k: Listing("INFO: No tasks are running")) == [],
      clip_mod._process_pids("MusicBee.exe", run=listing))
check("RR-H24 a pid is alive when the process list says so, and one it cannot find is not - including pid zero",
      clip_mod._pid_alive(4242, run=listing) is True
      and clip_mod._pid_alive(9999, run=listing) is False
      and clip_mod._pid_alive(0) is False)

# ---------------------------------------------------------------------------------------
# RR-I: the pass itself, with every slow thing it does answered by hand
# ---------------------------------------------------------------------------------------

I = FIX / "pass"
(I / "copy").mkdir(parents=True)
mp3(I / "copy", "a.mp3", "Beatles", "Let It Be")
mp3(I / "copy", "b.mp3", "Beatles", "Across The Universe")
mp3(I / "copy", "c.mp3")


class Stub:
    """The five steps answered by hand, in the order they went off - which is what the pass is.

    Every method here has the real signature, so a pass that started calling one of its steps
    differently fails here rather than on a folder of nine hundred files."""

    def __init__(self, ready=True):
        self.order = []
        self.status = ("ready", "MusicBee is running (pid 4242), yt-msd plugin 1.0.") if ready \
            else ("absent", "MusicBee was not found on this computer.")
        self.broken = ()
        self.moves = {P: Path(r"D:\Test Music\Beatles - Let It Be.mp3")}
        self.entries = [dict(CLIPPED)]
        self.outside = 4
        self.no_report = False
        self.cut = (2, 0, 1)
        self.moves_seen = None
        self.entries_seen = None
        self.report_seen = None

    def musicbee_status(self, say=None):
        self.order.append("status")
        return self.status

    def plugin_step(self, task, say=None):
        self.order.append(task)
        if task in self.broken:
            return None
        return {"task": task, "outcome": "ok", "error": None, "values": {"found": 2}}

    def run_rename_to_tags(self, files, say=None):
        self.order.append("rename")
        self.files_seen = list(files)
        return (1, 1, 0, 0, dict(self.moves))

    def run_art_pass(self, folder, source_mode=None, redo=False, album_names=True,
                     include_subfolders=False):
        self.order.append("art")
        return {"found": 3, "written": 2, "missing": 1, "names": 1, "errors": 0, "redo": False,
                "names_requested": 1, "names_written": 1, "names_missing": 0}

    def repair_clip_entries(self, folder, include_subfolders=False, moves=None, say=None):
        self.order.append("entries")
        self.moves_seen = moves
        if self.no_report:
            return None, None, 0
        return list(self.entries), REPORT, self.outside

    def run_clip_pass(self, report_path=None, auto_confirm=False, ask=input, entries=None,
                      warning=None, workers=None):
        self.order.append("clip")
        self.report_seen = report_path
        self.entries_seen = entries
        return self.cut

    def run_normalization_check(self, folder, include_subfolders=False, say=None):
        self.order.append("loudness")
        return (5, 1, 0, 0, [0.02, 0.01])


STOOD_IN = ("musicbee_status", "plugin_step", "run_rename_to_tags", "run_art_pass",
            "repair_clip_entries", "run_clip_pass", "run_normalization_check")


def repair_pass(folder=I, stub=None, **kwargs):
    """One `--repair` pass with every outside thing stood in for: MusicBee itself, the plugin's
    three jobs, the renamer, the art pass, the cut and the loudness check."""
    stub = stub or Stub()
    saved = {name: getattr(repair_mod, name) for name in STOOD_IN}
    for name in STOOD_IN:
        setattr(repair_mod, name, getattr(stub, name))
    try:
        counts, text = captured(repair_mod.run_repair_pass, folder, **kwargs)
    finally:
        for name in STOOD_IN:
            setattr(repair_mod, name, saved[name])
    return counts, text, stub


counts, text, stub = repair_pass()
check("RR-I1 the five steps go in the order the folder's state demands, with the scan before any rename",
      stub.order == ["status", "scan", "rename", "rescan", "art", "entries", "clip", "clear",
                     "loudness"], (stub.order, text[:300]))
check("RR-I2 the pass keeps an answer for all five steps, which is what the session summary is built from",
      counts["musicbee"] == "ready" and counts["rename"] == (1, 1, 0, 0)
      and counts["clip"] == (2, 0, 1) and counts["norm"] == (5, 1, 0, 0, [0.02, 0.01])
      and counts["clip_note"] is None, counts)
check("RR-I3 the report is followed through the renames, because each row names a file as it was called an hour ago",
      stub.moves_seen is not None, stub.moves_seen)
check("RR-I4 the cut is handed the rows narrowed to this folder, and the report they were read from",
      stub.entries_seen == stub.entries and stub.report_seen == REPORT,
      (stub.entries_seen, stub.report_seen))
check("RR-I5 a person is told how many cut files live outside the folder he pointed at, and what the word for them is",
      "4 file(s) with a cut point live outside this folder" in text and "--clip" in text,
      text[-600:])
check("RR-I6 every step prints its own number, so a two-hour run can be read to find where it got to",
      "[1/5]" in text and "[5/5]" in text and text.count("/5]") == 5, text.count("/5]"))

notube = Stub(ready=False)
counts, text, notube = repair_pass(stub=notube)
check("RR-I7 with no MusicBee on the computer the names, the covers and the loudness all go ahead",
      [step for step in notube.order if step in ("rename", "art", "loudness")]
      == ["rename", "art", "loudness"], notube.order)
check("RR-I8 and only the steps that need MusicBee are skipped, with the reason kept for the summary",
      not any(step in notube.order for step in ("scan", "entries", "clip", "clear"))
      and counts["clip"] is None and "not found on this computer" in counts["clip_note"]
      and "Skipped" in text, (notube.order, counts["clip_note"]))
check("RR-I9 the summary says the cuts were skipped, in the same words whatever the reason was",
      any("skipped" in line and "not found on this computer" in line
          for line in repair_mod.repair_summary_lines(counts)),
      repair_mod.repair_summary_lines(counts))

refused = Stub()
refused.broken = ("scan",)
counts, text, refused = repair_pass(stub=refused)
check("RR-I10 a scan the plugin refuses is not read as a folder with nothing to cut: it is said about, and the cuts are skipped",
      "entries" not in refused.order and counts["clip"] is None
      and "clip steps are skipped" in text
      and "did not answer" in counts["clip_note"], (refused.order, counts["clip_note"]))

quiet = Stub()
quiet.moves = {}
counts, text, quiet = repair_pass(stub=quiet)
check("RR-I11 nothing renamed means no rescan, because there is nothing for MusicBee to have met",
      "rescan" not in quiet.order and "entries" in quiet.order, quiet.order)

broken = Stub()
broken.broken = ("clear",)
counts, text, broken = repair_pass(stub=broken)
check("RR-I12 files cut without MusicBee being told are the loudest thing in the run, because they get cut twice",
      "clear" in broken.order and "NOT told" in text and "clear cuts" in text, text[-500:])

no_report = Stub()
no_report.no_report = True
counts, text, no_report = repair_pass(stub=no_report)
check("RR-I13 a report that cannot be read stops the cuts and nothing else - names, covers and loudness still happen",
      "clip" not in no_report.order and counts["clip"] is None
      and counts["norm"] == (5, 1, 0, 0, [0.02, 0.01]) and "Nothing was cut" in text
      and "clip report could not be read" in counts["clip_note"],
      (no_report.order, counts["clip_note"]))

loud_off = Stub()
counts, text, loud_off = repair_pass(stub=loud_off, norm_mode="off")
check("RR-I14 --norm=off is honoured here as everywhere else, and says that it was",
      "loudness" not in loud_off.order and counts["norm"] is None and "--norm=off" in text,
      (loud_off.order, counts["norm"]))

redo = Stub()
counts, text, redo = repair_pass(stub=redo, redo_art=True)
check("RR-I15 --redo-art is refused inside a repair and said as refused: refetching a whole library is not a repair",
      "not honoured here" in text and "art" in redo.order and redo.order.count("art") == 1,
      (redo.order, text[-400:]))

empty = FIX / "empty"
empty.mkdir(exist_ok=True)
counts, text, empty_stub = repair_pass(folder=empty)
check("RR-I16 a folder with nothing in it is said so, and the pass does not go on to ask MusicBee about its files",
      "No MP3 or M4A files found" in text and empty_stub.files_seen == []
      and "subfolders are not included" in text, (text[:400], empty_stub.files_seen))

zero = " ".join(repair_mod.repair_summary_lines({"rename": (0, 12, 3, 0), "art": None,
                                                  "clip": (0, 0, 0), "norm": None,
                                                  "clip_note": None}))
check("RR-I17 a run that renamed nothing still says so with a zero, because silence would read as a step that never ran",
      "Renamed to tags" in zero and "12 already named" in zero and "3 without tags" in zero, zero)
check("RR-I17b a step that did not happen at all is the only one that gets no line of its own",
      not any("Renamed to tags" in line
              for line in repair_mod.repair_summary_lines({"clip_note": "MusicBee was absent"})),
      repair_mod.repair_summary_lines({"clip_note": "MusicBee was absent"}))
joined = " ".join(repair_mod.repair_summary_lines({"rename": (4, 10, 2, 1), "art": None,
                                                   "clip": (3, 0, 0), "norm": (9, 1, 0, 0),
                                                   "clip_note": None}))
check("RR-I18 the rename line counts what it left alone too, because 4 renamed out of 913 is a different sentence",
      "4" in joined and "10 already named" in joined and "2 without tags" in joined
      and "1 refused" in joined, joined)
check("RR-I19 and every step of a full run gets its own line, in the order the run did them",
      all(phrase in joined for phrase in ("Renamed to tags", "MusicBee cuts", "Loudness"))
      and joined.index("Renamed to tags") < joined.index("MusicBee cuts") < joined.index("Loudness"),
      joined)

timed = repair_mod.repair_summary_lines({"rename": (4, 10, 2, 1), "art": None, "clip": (3, 0, 0),
                                         "norm": (900, 1, 0, 12, [0.02, 0.0]), "clip_note": None,
                                         "elapsed": 65.0})
check("RR-I20 the summary says how long the run took, in the minutes and seconds a person was sitting through",
      any("Time taken" in line and "1:05" in line for line in timed), timed)
check("RR-I20b and the loudness line of that same summary carries what the folder was owed on average and at its most",
      any("offers avg 0.01 dB, highest 0.02 dB" in line for line in timed), timed)
check("RR-I20c an hour-long run says the hour, because 1:04:09 must not read as four minutes and nine",
      any("1:04:09" in line for line in repair_mod.repair_summary_lines({"elapsed": 3849.0})),
      repair_mod.repair_summary_lines({"elapsed": 3849.0}))
check("RR-I20d a summary with no clock in it - counts assembled by hand, a pass that never finished - says nothing about time",
      not any("Time taken" in line for line in repair_mod.repair_summary_lines(
          {"rename": (1, 0, 0, 0), "clip": (0, 0, 0), "norm": None, "clip_note": None})),
      repair_mod.repair_summary_lines({"rename": (1, 0, 0, 0), "clip": (0, 0, 0),
                                       "norm": None, "clip_note": None}))

wide = Stub()
saved_walk = repair_mod.audio_files
repair_mod.audio_files = lambda folder, sub, exts: [Path("wide%03d.mp3" % n) for n in range(101)]
try:
    counts, text, wide = repair_pass(stub=wide)
finally:
    repair_mod.audio_files = saved_walk
check("RR-I21 a folder of more than a hundred files is warned about before the first one is touched, in minutes",
      "101 files here" in text and "ten minutes or longer" in text, text[:500])
check("RR-I21b and a run that big timed itself, from before the scan to after the loudness",
      counts["elapsed"] > 0, counts["elapsed"])
counts, text, small = repair_pass()
check("RR-I21c three files are not warned about: the notice is about a wait, not about a pass having run",
      "ten minutes or longer" not in text, text[:300])

print()
if FAILS:
    print("repair checks FAILED: %d of %d" % (len(FAILS), CHECKS))
    print("PROBE REPAIR DID NOT PASS")
    sys.exit(1)
print("%d / %d repair checks passed" % (CHECKS, CHECKS))
