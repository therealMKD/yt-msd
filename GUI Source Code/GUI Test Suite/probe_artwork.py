r"""A cover that is already inside a file stays inside that file.

What this holds still is the half of album art that is not about fetching: a file the person already
has a picture in comes out of the loudness pass with the same picture, the same bytes, in the same
container, at the same tag version. It is checked because the pass used to do three different things
wrong, and every one of them was quiet:

  - an m4a with a cover **failed the run**. ffmpeg was handed `-af` and an audio codec and nothing
    about streams, so it selected the cover as a video stream, tried to encode it as h264, and the
    `ipod` muxer refused: `Could not find tag for codec h264 in stream #0`. The person saw a failed
    normalization for a file whose audio was never the problem.
  - an mp3 with a cover **came back with a different cover**: the muxer decoded the JPEG and wrote the
    picture out as a PNG, 18,380 bytes in and 119,614 out.
  - and `-vn`, which fixes both, fixes them by **leaving the picture out of the output entirely** - so
    a pass that only added the flag would have deleted covers instead of mangling them.

The audio here is really re-encoded by this machine's ffmpeg, so these are the shipped code path and
not a paraphrase of it. Nothing is downloaded and no window is shown.

    python "GUI Source Code\GUI Test Suite\probe_artwork.py"
"""
import io
import os
import shutil
import subprocess
import sys
from pathlib import Path
from random import Random

HERE = os.path.dirname(os.path.abspath(__file__))               # .../GUI Source Code/GUI Test Suite
SRC_DIR = os.path.dirname(HERE)                                 # GUI Source Code, which holds yt_msd
if SRC_DIR not in sys.path:
    sys.path.insert(0, SRC_DIR)
COPY_DIR = os.path.join(HERE, "copy")
FIX = Path(COPY_DIR) / "artwork_fixtures"
shutil.rmtree(FIX, ignore_errors=True)
FIX.mkdir(parents=True, exist_ok=True)

from mutagen.id3 import APIC, ID3                              # noqa: E402
from mutagen.mp4 import MP4, MP4Cover                          # noqa: E402
from PIL import Image                                          # noqa: E402

from yt_msd.audio import normalize as normalize_mod            # noqa: E402
from yt_msd.audio import probe as probe_mod                    # noqa: E402
from yt_msd.audio.artwork import Art, read_art, write_art      # noqa: E402
from yt_msd.audio.tags import write_metadata_tags              # noqa: E402
from yt_msd.audio.tuning import TUNING                         # noqa: E402

FFMPEG = probe_mod._ffmpeg_binary()
CHECKS = 0
FAILS = []


def check(label, cond, detail=""):
    global CHECKS
    CHECKS += 1
    print(f"{'ok  ' if cond else 'FAIL'} {label}" + ("" if cond else f"   [{detail}]"))
    if not cond:
        FAILS.append(label)


def picture_bytes(seed, size=64, fmt="JPEG"):
    """A small deterministic picture, with enough noise in it that JPEG cannot fake it."""
    random = Random(seed)
    image = Image.new("RGB", (size, size))
    pixels = image.load()
    for y in range(size):
        for x in range(size):
            pixels[x, y] = (random.randrange(256), (x * 4) % 256, (y * 4 + seed) % 256)
    buffer = io.BytesIO()
    image.save(buffer, fmt, quality=85)
    return buffer.getvalue()


JPEG_ONE, JPEG_TWO, PNG_ONE = picture_bytes(1), picture_bytes(2), picture_bytes(3, fmt="PNG")


def audio(name, suffix):
    """Two seconds of tone, made by the ffmpeg this program would use."""
    path = FIX / name
    command = [FFMPEG, "-v", "error", "-nostdin", "-y", "-f", "lavfi",
               "-i", "sine=frequency=440:duration=2"]
    command += (["-c:a", "libmp3lame", "-b:a", "192k"] if suffix == ".mp3"
                else ["-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart"])
    subprocess.run(command + [str(path)], check=True)
    return path


def embed_id3_cover(path, data, picture_type=3, version=4):
    """A cover put in by somebody else's tagger, so this probe does not test a write with its own write."""
    tags = ID3()
    tags.add(APIC(encoding=3, mime="image/jpeg", type=picture_type, desc="", data=data))
    tags.save(str(path), v2_version=version)
    return path


if not probe_mod.check_ffmpeg_available():
    print("FAIL this suite needs the ffmpeg the program uses; none was found, so nothing below ran")
    sys.exit(1)

# ---------------------------------------------------------------- the two containers, read and written
mp3 = audio("arted.mp3", ".mp3")
embed_id3_cover(mp3, JPEG_ONE)
read_mp3 = read_art(mp3)
check("AR-1 a cover written into an mp3 reads back byte for byte",
      read_mp3 is not None and read_mp3.data == JPEG_ONE and read_mp3.mime == "image/jpeg",
      repr(read_mp3)[:120])

# A tag version nobody asked to move. mutagen's default is v2.4, and the version a tag is written back
# at is the one every other reader in the field has to cope with, so this pass does not get to pick.
for v2_version, expected in ((3, (2, 3, 0)), (4, (2, 4, 0))):
    moved = audio("version%d.mp3" % v2_version, ".mp3")
    embed_id3_cover(moved, JPEG_ONE, version=v2_version)
    written, reason = write_art(moved, Art(data=JPEG_TWO, mime="image/jpeg"))
    after = ID3(str(moved)).version
    check("AR-2 writing a picture leaves a tag at the version it arrived (v2.%d)" % v2_version,
          written and tuple(after) == expected, "arrived v2.%d, left %r (%s)" % (v2_version, after, reason))

m4a = audio("arted.m4a", ".m4a")
tags = MP4(str(m4a))
tags.tags["covr"] = [MP4Cover(JPEG_ONE, MP4Cover.FORMAT_JPEG)]
tags.save()
read_m4a = read_art(m4a)
check("AR-3 a cover written into an m4a reads back byte for byte",
      read_m4a is not None and read_m4a.data == JPEG_ONE, repr(read_m4a)[:120])

# ---------------------------------------------------------------- the two passes that share one file
# The rename pass re-tags every file it touches, and the art pass reads the file afterwards. If the
# tagger dropped a picture, every file the renamer touched would arrive at the art pass looking bare -
# and the art pass would cheerfully go and fetch a different cover for it.
for label, re_tagged in (("mp3", mp3), ("m4a", m4a)):
    before = read_art(re_tagged)
    write_metadata_tags(re_tagged, "Artist One", "Title One")
    after = read_art(re_tagged)
    check("AR-4 the rename pass's own tagger leaves a cover where it is (%s)" % label,
          before is not None and after is not None and before.data == after.data,
          "before %s, after %s" % (repr(before)[:60], repr(after)[:60]))

# ---------------------------------------------------------------- what "it has a cover" means
bare = audio("bare.mp3", ".mp3")
check("AR-5 a file with no picture is answered with no picture",
      read_art(bare) is None and read_art(audio("bare.m4a", ".m4a")) is None)

empty = audio("emptyframe.mp3", ".mp3")
embed_id3_cover(empty, b"")
check("AR-6 a picture frame with nothing in it is no picture, not a zero-byte one",
      read_art(empty) is None, repr(read_art(empty))[:120])

wrong_mime = audio("wrongmime.mp3", ".mp3")
tags = ID3()
tags.add(APIC(encoding=3, mime="image/jpeg", type=3, desc="", data=PNG_ONE))
tags.save(str(wrong_mime), v2_version=3)
sniffed = read_art(wrong_mime)
check("AR-7 the bytes decide what a picture is, not the label on the frame",
      sniffed is not None and sniffed.mime == "image/png" and sniffed.data == PNG_ONE,
      repr(sniffed)[:120])

stacked = audio("stacked.mp3", ".mp3")
embed_id3_cover(stacked, JPEG_ONE)
write_art(stacked, Art(data=JPEG_TWO, mime="image/jpeg"))
write_art(stacked, Art(data=PNG_ONE, mime="image/png"))
frames = [frame for frame in ID3(str(stacked)).values() if frame.FrameID == "APIC"]
check("AR-8 writing a picture replaces it: three writes, one picture frame, the last one's bytes",
      len(frames) == 1 and frames[0].data == PNG_ONE, "%d frames" % len(frames))

several = audio("several.mp3", ".mp3")
tags = ID3()
tags.add(APIC(encoding=3, mime="image/jpeg", type=5, desc="icon", data=JPEG_TWO))
tags.add(APIC(encoding=3, mime="image/jpeg", type=3, desc="front", data=JPEG_ONE))
tags.save(str(several), v2_version=3)
front = read_art(several)
check("AR-9 the front cover is the picture taken when a file carries several",
      front is not None and front.data == JPEG_ONE, repr(front)[:120])

nowhere = FIX / "clip.wav"
subprocess.run([FFMPEG, "-v", "error", "-nostdin", "-y", "-f", "lavfi",
                "-i", "sine=frequency=300:duration=1", str(nowhere)], check=True)
refused, reason = write_art(nowhere, Art(data=JPEG_ONE, mime="image/jpeg"))
check("AR-10 a container with nowhere to put a picture says so instead of raising",
      refused is False and "nowhere" in reason, repr(reason))

garbage = FIX / "garbage.mp3"
garbage.write_bytes(b"not an audio file at all, not even close")
check("AR-11 a file mutagen cannot open has no cover, and does not raise", read_art(garbage) is None)

# --------------------------------------------- the loudness pass, where all three mistakes lived
# The flag first, because it is the sentence the pass had never said out loud: this command is about the
# audio. Then the two results the flag is only half of - without the re-embed, the flag alone would have
# turned a mangled cover into a missing one.
_normalize_source = open(os.path.join(SRC_DIR, "yt_msd", "audio", "normalize.py"),
                         encoding="utf-8").read()
check("AR-12 the loudness command tells ffmpeg the video streams are not its business",
      '"-vn"' in _normalize_source, "no -vn in the command normalize_file builds")


def normalized(path):
    """The real pass, on the real file: this re-encodes the audio and replaces the original."""
    duration_before = probe_mod._get_audio_duration(path)
    success, name, error = normalize_mod.normalize_file(1, 1, path)
    return success, error, duration_before, probe_mod._get_audio_duration(path)


pad = TUNING.silence_pad_dur
arted_m4a = audio("pass_arted.m4a", ".m4a")
tags = MP4(str(arted_m4a))
tags.tags["covr"] = [MP4Cover(JPEG_ONE, MP4Cover.FORMAT_JPEG)]
tags.save()
success, error, _, _ = normalized(arted_m4a)
kept_m4a = read_art(arted_m4a)
check("AR-13 an m4a that arrived with a cover normalizes instead of failing",
      success is True, repr(error)[:200])
check("AR-14 and the m4a still carries that same cover afterwards",
      kept_m4a is not None and kept_m4a.data == JPEG_ONE, repr(kept_m4a)[:120])

arted_pass_mp3 = audio("pass_arted.mp3", ".mp3")
embed_id3_cover(arted_pass_mp3, JPEG_ONE)
success, error, before, after = normalized(arted_pass_mp3)
kept_mp3 = read_art(arted_pass_mp3)
check("AR-15 an mp3 that arrived with a JPEG cover leaves with the same JPEG bytes, not a re-encode",
      success is True and kept_mp3 is not None and kept_mp3.data == JPEG_ONE
      and kept_mp3.mime == "image/jpeg",
      "success=%s art=%s" % (success, repr(kept_mp3)[:120]))
check("AR-16 and that mp3 really was re-encoded - the end pad the pass adds is on the file",
      before is not None and after is not None and after >= before + pad * 0.5,
      "%.2fs -> %.2fs, pad %.2fs" % (before or 0, after or 0, pad))

bare_pass = audio("pass_bare.mp3", ".mp3")
success, error, before, after = normalized(bare_pass)
check("AR-17 a file that arrived with no cover leaves with no cover: nothing is invented for it",
      success is True and read_art(bare_pass) is None, repr(read_art(bare_pass))[:120])

# The one thing the pass can still get wrong on its own: a picture it cannot put back. The audio is
# finished and correct at that point, so the only honest answer is a line about the cover - and it has
# to be a line the person sees, not a count in a summary nobody reads.
seen = []
_real_write_art = normalize_mod.write_art
normalize_mod.write_art = lambda path, art: (seen.append(path.name) or (False, "simulated refusal"))
try:
    doomed = audio("doomed.mp3", ".mp3")
    embed_id3_cover(doomed, JPEG_ONE)
    success, error, _, _ = normalized(doomed)
finally:
    normalize_mod.write_art = _real_write_art
check("AR-18 a cover that cannot be put back is named, and the file is still counted as normalized",
      success is True and seen == ["doomed.mp3"], "reported=%r success=%s" % (seen, success))

# ==========================================================================================
# THE OTHER HALF: where a cover comes from, what is remembered, and what the pass does
# ==========================================================================================
# None of what follows reaches the web. Every service is stood behind a table of answers - the same
# shape `CoverAnswer` is kept in on the phone, for the reason the phone wrote down the first time it
# asked a music service anything: a check that has to reach the network to know what a json shape means
# is a check that fails the day a service is having a problem, on a machine that has no business asking
# a music database anything.
# What stays real here is the gate, the chain, the cache, the image policy and the pass itself.

import json                                                     # noqa: E402  (answers kept in a table)

from yt_msd.constants import ART_SOURCES                        # noqa: E402
from yt_msd.audio import artwork as artwork_mod                  # noqa: E402
from yt_msd.audio.artwork import (ART_COUNT_KEYS, ArtworkCache, ArtworkHit, ArtworkQuery,   # noqa: E402
                                  ChainOfSources, CoverAnswer, OUTCOME_ERROR, OUTCOME_FOUND,
                                  OUTCOME_NONE, OUTCOME_RATE_LIMITED, AppleSource, DeezerSource,
                                  art_summary_line, cover_key, default_chain, is_cache_entry,
                                  prepare_image, run_art_pass, same_recording)
from yt_msd.util.console import Colors                        # noqa: E402  (the red a miss is said in)

FOUND = JPEG_ONE        # a real 64x64 JPEG, under ART_MAX_PIXELS, so it is written exactly as served


def tagged(name, suffix, artist, title):
    """A file the rename pass has already left its mark on: real audio, real artist and title."""
    path = audio(name, suffix)
    write_metadata_tags(path, artist, title)
    return path


class FakeChain:
    """The shape `run_art_pass` asks of: `cover_for(query)` giving bytes or nothing, with `outcome`,
    `limited` and `report` beside it. The pass cannot tell this from the two storefronts behind
    `default_chain`, which is the point of keeping the seam where the phone keeps it.

    `limited` is stood in two ways, because the pass accepts both: a title in `limited` is a real chain
    saying "the answer I gave you is only Deezer's, because Apple would not talk", and a title in
    `answers` marked `OUTCOME_RATE_LIMITED` is a chain that answers that with its outcome instead."""

    def __init__(self, answers=None, throws=(), limited=()):
        self.answers = dict(answers or {})
        self.throws = set(throws)
        self.limited_titles = set(limited)
        self.calls = []
        self.outcome = OUTCOME_NONE
        self.limited = False
        self.report = ""

    def cover_for(self, query):
        self.calls.append((query.artist, query.title))
        self.limited = False
        if query.title in self.throws:
            raise RuntimeError("the web is not answering")
        how = self.answers.get(query.title, OUTCOME_NONE)
        if query.title in self.limited_titles:
            how, self.limited = OUTCOME_NONE, True
        self.outcome = how
        self.report = "apple=%s deezer=%s" % (how, how)
        return FOUND if how == OUTCOME_FOUND else None


# ---------------------------------------------------------------- the gate, which is not optional
# Measured answers out of the phone's own log (Artwork.kt:44-51), which is where the shape of this
# problem was found: a storefront answers the words it was given, and those words are not the
# recording the file names.
GATE_ACCEPTS = [
    ("L'Arc~en~Ciel", "Honey", "L'Arc〜en〜Ciel", "Honey"),
    ("Jan A.P. Kaczmarek", "Goodbye My Love", "Jan A. P. Kaczmarek", "Goodbye My Love"),
    ("A2O", "Snowdrop", "A2O Lite", "snow drop (Ray Mix)"),
    ("Celine Dion", "Goodbye My Love [Live]", "Céline Dion!", "Goodbye My Love (Remastered 2021)"),
    ("Adele", "Someone Like You", "Adele & Somebody", "Someone Like You"),
    ("", "Yesterday", "The Beatles", "Yesterday"),
]
GATE_REJECTS = [
    ("Celine Dion", "Goodbye My Love", "Céline Dion", "The Power of Love"),
    ("L'Arc~en~Ciel", "Honey", "Arcane", "Honey"),
    ("Two Steps from Hell", "The Beginning", "Two Steps From Hell", "The Beginning of the Adventure"),
    ("Adele", "Someone Like You", "Van Morrison", "Someone Like You"),
]
accepted = [case for case in GATE_ACCEPTS
            if not same_recording(ArtworkQuery(case[0], case[1]), ArtworkHit(case[2], case[3], "u"))]
rejected = [case for case in GATE_REJECTS
            if same_recording(ArtworkQuery(case[0], case[1]), ArtworkHit(case[2], case[3], "u"))]
check("AR-19 the gate takes the answers that are about the recording - accents, asides, spacing and all",
      not accepted, "wrongly rejected: %r" % (accepted[:1],))
check("AR-20 and it turns away the ones that are not, which is the whole reason it exists",
      not rejected, "wrongly accepted: %r" % (rejected[:1],))

# ---------------------------------------------------------------- one folder, and what the pass does to it
pass_folder = FIX / "pass"
pass_folder.mkdir(parents=True, exist_ok=True)
first = tagged("pass/first.mp3", ".mp3", "Adele", "Rolling in the Deep")
twin = tagged("pass/first copy.mp3", ".mp3", "Adele", "Rolling in the Deep")
other = tagged("pass/other.m4a", ".m4a", "Someone Else", "Another Song")
arted_here = tagged("pass/arted.mp3", ".mp3", "Covered", "Arted Song")
embed_id3_cover(arted_here, JPEG_TWO)          # somebody else's cover, already in the file
scraps = audio("pass/scraps.mp3", ".mp3")
scraps.rename(pass_folder / "___.mp3")         # a name that names no recording

art_bytes_before = arted_here.read_bytes()
art_moment_before = arted_here.stat().st_mtime_ns
opened_for_writing = []
_real_write_art = artwork_mod.write_art
artwork_mod.write_art = (lambda path, art: opened_for_writing.append(path.name)
                         or _real_write_art(path, art))
try:
    pass_chain = FakeChain({"Rolling in the Deep": OUTCOME_FOUND})
    pass_counts = run_art_pass(pass_folder, chain=pass_chain,
                               cache=ArtworkCache(folder=FIX / "cache-pass"), say=lambda line: None)
finally:
    artwork_mod.write_art = _real_write_art

check("AR-21 a file that already carries a picture is counted, never opened for writing, and left alone",
      pass_counts["had_it"] == 1 and arted_here.name not in opened_for_writing
      and arted_here.read_bytes() == art_bytes_before
      and arted_here.stat().st_mtime_ns == art_moment_before,
      "had_it=%s opened=%r" % (pass_counts["had_it"], opened_for_writing))
check("AR-22 two files of one recording cost one lookup, and a third file is asked once too",
      pass_chain.calls == [("Adele", "Rolling in the Deep"), ("Someone Else", "Another Song")],
      repr(pass_chain.calls))
check("AR-23 and both copies come away with the same picture, byte for byte",
      read_art(first) is not None and read_art(twin) is not None
      and read_art(first).data == FOUND == read_art(twin).data,
      "first=%s twin=%s" % (repr(read_art(first))[:60], repr(read_art(twin))[:60]))
check("AR-24 a recording no service had a picture of is counted, and its file is left exactly as it was",
      pass_counts["not_found"] == 1 and read_art(other) is None,
      "not_found=%s art=%s" % (pass_counts["not_found"], repr(read_art(other))[:60]))
check("AR-25 a file whose name holds no recording is counted, and never asked about",
      pass_counts["no_title"] == 1 and all(title != "___" for _, title in pass_chain.calls),
      "no_title=%s calls=%r" % (pass_counts["no_title"], pass_chain.calls))
check("AR-26 the session's one line about this pass tells the whole story of it",
      art_summary_line(pass_counts) == "Album art: 2 added, 1 already had it, 1 not found, "
                                       "1 no title to search",
      art_summary_line(pass_counts))
second_counts = run_art_pass(pass_folder, chain=FakeChain(),
                             cache=ArtworkCache(folder=FIX / "cache-pass"), say=lambda line: None)
check("AR-27 a second run over a folder nobody changed asks nothing at all",
      second_counts["had_it"] == 3 and second_counts["added"] == 0,
      repr(second_counts))

# ---------------------------------------------------------------- what a bad afternoon must not do
# Two rules, and the cache is what they leave behind. A storefront at its limit is a reason to stop
# asking *that storefront*, and not a reason to stop asking about the recordings behind it: a folder of
# 450 files where Apple was having a bad afternoon used to end with one file skipped and 449 never looked
# at. And nothing a lookup settles is written down at all - neither the limit's refusal nor an honest `no`
# - because 450 index entries saying, permanently, that those recordings have no cover is the one mistake
# here a person could not undo without deleting the cache, and because a cover that is in no catalogue
# this month is in one next month. What follows holds both still.
rate_folder = FIX / "ratelimited"
rate_folder.mkdir(parents=True, exist_ok=True)
for take in range(4):
    tagged("ratelimited/take%d.mp3" % take, ".mp3", "Artist %d" % take, "Take %d" % take)
rate_cache = ArtworkCache(folder=FIX / "cache-rate")
rate_chain = FakeChain({"Take 0": OUTCOME_RATE_LIMITED})
rate_lines = []
rate_counts = run_art_pass(rate_folder, chain=rate_chain, cache=rate_cache, say=rate_lines.append)
check("AR-28 a service at its limit skips that one file, and the folder is walked to the end of it",
      [title for _, title in rate_chain.calls] == ["Take 0", "Take 1", "Take 2", "Take 3"]
      and rate_counts["rate_limited"] == 1 and rate_counts["not_found"] == 3
      and rate_counts["added"] == 0,
      "calls=%r counts=%r" % (rate_chain.calls, rate_counts))
check("AR-28b and the folder is told once about the limit - the one sentence that says what happens next - "
      "while all four files that came back bare are named in red, the one refused by a service apart from "
      "the three the storefronts really answered",
      sum(1 for line in rate_lines if "this file is left as it is" in line) == 1
      and sum(1 for line in rate_lines if "no cover -" in line) == 4
      and sum(1 for line in rate_lines
              if "no cover - a music service is at its limit" in line) == 1
      and sum(1 for line in rate_lines
              if "no cover - no music store has a picture of it" in line) == 3,
      repr(rate_lines))
check("AR-29 nothing at all is written down - neither about the recording a limit shortened, nor about "
      "the three that were really answered `no`",
      rate_cache.state(cover_key("Artist 0", "Take 0")) is None
      and rate_cache.state(cover_key("Artist 1", "Take 1")) is None,
      "index=%r" % (sorted(rate_cache._load()),))
after_rate = FakeChain({"Take 0": OUTCOME_FOUND})
after_counts = run_art_pass(rate_folder, chain=after_rate, cache=rate_cache, say=lambda line: None)
check("AR-30 so the next run asks about the skipped recording - and about the three it was told `no` "
      "about as well - and gives the refused one its cover",
      after_counts["added"] == 1
      and after_rate.calls == [("Artist %d" % take, "Take %d" % take) for take in range(4)],
      "added=%s calls=%r" % (after_counts["added"], after_rate.calls))

none_folder = FIX / "knownnone"
none_folder.mkdir(parents=True, exist_ok=True)
tagged("knownnone/never.mp3", ".mp3", "Never", "Nothing Found")
none_cache = ArtworkCache(folder=FIX / "cache-none")
none_one = run_art_pass(none_folder, chain=FakeChain(), cache=none_cache, say=lambda line: None)
none_two_chain = FakeChain()
none_two = run_art_pass(none_folder, chain=none_two_chain, cache=none_cache, say=lambda line: None)
check("AR-31 a recording that was really answered `no cover` is asked about again next run, and every "
      "run after that: the no is an answer about the day it was asked, and nothing is remembered of it",
      none_one["not_found"] == 1 and none_two["not_found"] == 1
      and none_two_chain.calls == [("Never", "Nothing Found")]
      and none_cache.state(cover_key("Never", "Nothing Found")) is None,
      "first=%r second asked=%r remembered=%r"
      % (none_one, none_two_chain.calls, none_cache.state(cover_key("Never", "Nothing Found"))))

throw_folder = FIX / "throwing"
throw_folder.mkdir(parents=True, exist_ok=True)
tagged("throwing/bad.mp3", ".mp3", "Bad", "Throws Here")
tagged("throwing/good.mp3", ".mp3", "Good", "Found Here")
throw_cache = ArtworkCache(folder=FIX / "cache-throw")
throw_counts = run_art_pass(throw_folder, chain=FakeChain({"Found Here": OUTCOME_FOUND},
                                                           throws=("Throws Here",)),
                           cache=throw_cache, say=lambda line: None)
check("AR-32 a lookup that throws is counted, and the folder still gets the covers it could get",
      throw_counts["failed"] == 1 and throw_counts["added"] == 1, repr(throw_counts))
check("AR-33 and the recording whose lookup threw is not remembered as having no cover",
      throw_cache.state(cover_key("Bad", "Throws Here")) is None,
      "remembered=%r" % (throw_cache.state(cover_key("Bad", "Throws Here")),))

# ---------------------------------------------------------------- what a picture becomes, and where it is kept
# Apple sends 600 px, Deezer 500 and the Archive 250, so a fetched cover almost always goes in exactly
# as it arrived. Resampling and the format decision only ever apply to what no CDN sized for us.
as_is, why = prepare_image(JPEG_ONE)
check("AR-34 a JPEG already the size it will be drawn at is kept exactly as it arrived, not re-encoded",
      as_is is not None and as_is.data == JPEG_ONE and as_is.mime == "image/jpeg",
      repr(why or as_is)[:100])
big_image = Image.frombytes("RGB", (1000, 1000), Random(11).randbytes(1000 * 1000 * 3))
big_buffer = io.BytesIO()
big_image.save(big_buffer, "PNG")
oversized, why = prepare_image(big_buffer.getvalue())
rescaled = Image.open(io.BytesIO(oversized.data)) if oversized else None
check("AR-35 a picture bigger than it is ever drawn is scaled down inside that number, and never up",
      oversized is not None and oversized.mime == "image/jpeg" and rescaled is not None
      and max(rescaled.size) <= artwork_mod.ART_MAX_PIXELS,
      repr(why or (rescaled.format, rescaled.size))[:120])
flat = Image.new("RGBA", (32, 32), (8, 16, 24, 0))
flat_buffer = io.BytesIO()
flat.save(flat_buffer, "PNG")
kept_png, _ = prepare_image(flat_buffer.getvalue())
kept_jpeg, _ = prepare_image(PNG_ONE)
check("AR-36 a PNG is kept only when it carries real transparency, and a photograph stays a JPEG",
      kept_png is not None and kept_png.mime == "image/png"
      and kept_jpeg is not None and kept_jpeg.mime == "image/jpeg",
      "with alpha=%r  without=%r" % (repr(kept_png)[:60], repr(kept_jpeg)[:60]))
refused, why = prepare_image(b"<html><body>503 Service Unavailable</body></html>")
check("AR-37 and an answer that is not a picture is refused with a reason, not written forty times",
      refused is None and bool(why), repr(refused)[:80])

key = cover_key("A2O Lite", "Snowdrop")
check("AR-38 the key a cover is kept under is the phone's key: 40 hex, one recording whatever the case",
      key == cover_key("a2o lite ", " SNOWDROP ") and len(key or "") == 40
      and all(ch in "0123456789abcdef" for ch in (key or ""))
      and cover_key("", "Yesterday") is None
      and is_cache_entry((key or "") + ".jpg") and not is_cache_entry("my notes.jpg"),
      repr(key))
gone_cache = ArtworkCache(folder=FIX / "cache-gone")
gone_cache.remember_found(key, Art(data=FOUND, mime="image/jpeg"),
                          ArtworkQuery("A2O Lite", "Snowdrop"))
(gone_cache.folder / (key + ".jpg")).unlink()          # a person clearing covers by hand
stranger = gone_cache.folder / "somebody else's file.txt"
stranger.write_text("not a cover", encoding="utf-8")
gone_folder = FIX / "cacheless"
gone_folder.mkdir(parents=True, exist_ok=True)
tagged("cacheless/snow.mp3", ".mp3", "A2O Lite", "Snowdrop")
gone_chain = FakeChain({"Snowdrop": OUTCOME_FOUND})
gone_counts = run_art_pass(gone_folder, chain=gone_chain, cache=gone_cache, say=lambda line: None)
check("AR-39 a cached cover whose file has gone is asked for again, and the folder's own files are left alone",
      gone_counts["added"] == 1 and gone_chain.calls == [("A2O Lite", "Snowdrop")]
      and stranger.read_text(encoding="utf-8") == "not a cover",
      "counts=%r calls=%r" % (gone_counts, gone_chain.calls))


class FakeWeb:
    """The web as a table of answers: what one address replies with, and a record of where this copy
    went to get the picture. The clock and the pause are fake for the same reason - the pacing a
    service states is behaviour worth checking, and nobody should have to wait for it to see it."""

    def __init__(self, answers):
        self.answers = list(answers)
        self.urls = []
        self.agents = set()
        self.slept = []
        self.now = [100.0]

    def clock(self):
        return self.now[0]

    def sleep(self, seconds):
        self.slept.append(seconds)
        self.now[0] += seconds

    def fetch(self, url, agent):
        self.urls.append(url)
        self.agents.add(agent)
        for needle, answer in self.answers:
            if needle in url:
                return answer
        return CoverAnswer(404)


APPLE_BODY = {"results": [{"artistName": "Adele", "trackName": "Rolling in the Deep",
                           "artworkUrl100": "https://is1-ssl.mzstatic.com/x/100x100bb.jpg"}]}
asked_apple = FakeWeb([("/search", CoverAnswer(200, json.dumps(APPLE_BODY).encode("utf-8"))),
                       ("600x600bb.jpg", CoverAnswer(200, JPEG_ONE))])
apple_source = AppleSource(fetch=asked_apple.fetch, sleep=asked_apple.sleep, clock=asked_apple.clock)
apple_cover = apple_source.cover_for(ArtworkQuery("Adele", "Rolling in the Deep"))
check("AR-40 Apple is asked for the two names as one phrase, and its 100 px address is rewritten to 600",
      apple_cover == JPEG_ONE and apple_source.outcome == OUTCOME_FOUND
      and any("itunes.apple.com/search" in url and "Adele%20-%20Rolling" in url
              for url in asked_apple.urls)
      and any(url.endswith("/600x600bb.jpg") for url in asked_apple.urls),
      repr(asked_apple.urls))
check("AR-41 every service arrives named, and the asks of one service are paced",
      asked_apple.agents == {artwork_mod.ART_USER_AGENT} and asked_apple.slept == [0.4],
      "agents=%r slept=%r" % (asked_apple.agents, asked_apple.slept))

full_apple = FakeWeb([("/search", CoverAnswer(429))])
rate_apple = AppleSource(fetch=full_apple.fetch, sleep=full_apple.sleep, clock=full_apple.clock)
check("AR-42 a 429 comes back as rate_limited and not as 'no cover', and is asked once and not twice",
      rate_apple.cover_for(ArtworkQuery("Adele", "Rolling in the Deep")) is None
      and rate_apple.outcome == OUTCOME_RATE_LIMITED and len(full_apple.urls) == 1,
      "outcome=%s urls=%r" % (rate_apple.outcome, full_apple.urls))

deezer_body = {"data": [{"title": "Rolling in the Deep", "artist": {"name": "Adele"},
                         "album": {"cover_medium": "https://e/medium.jpg",
                                   "cover_big": "https://e/big.jpg",
                                   "cover_xl": "https://e/xl.jpg"}}]}
deezer_hits = DeezerSource().hits_of(json.dumps(deezer_body))
check("AR-43 Deezer's three picture sizes are taken in the phone's order: big, then xl, then medium",
      len(deezer_hits) == 1 and deezer_hits[0].picture_url.endswith("/big.jpg")
      and deezer_hits[0].artist == "Adele",
      repr(deezer_hits)[:120])

# ---------------------------------------------------------------- the chain, which is two storefronts deep
# Apple first, Deezer second, and nothing behind them. What this holds is the shape of the ask rather
# than the answers themselves: which door is knocked on in which order, what happens when the first one
# has nothing, what happens when neither has anything, and what happens when the first one will not
# answer the door at all.
APPLE_MISS = {"results": []}
DEEZER_ONE = {"data": [{"title": "Rolling in the Deep", "artist": {"name": "Adele"},
                        "album": {"cover_big": "https://e/big.jpg"}}]}
DEEZER_THREE = {"data": [{"title": title, "artist": {"name": "Adele"},
                          "album": {"cover_big": "https://e/big.jpg"}}
                         for title in ("Song One", "Song Two", "Song Three")]}
DEEZER_COVERS = ("e/big.jpg", CoverAnswer(200, JPEG_ONE))

apple_said_no = FakeWeb([("itunes.apple.com/search",
                          CoverAnswer(200, json.dumps(APPLE_MISS).encode("utf-8"))),
                         ("api.deezer.com/search",
                          CoverAnswer(200, json.dumps(DEEZER_ONE).encode("utf-8"))),
                         DEEZER_COVERS])
two_deep = default_chain(fetch=apple_said_no.fetch, sleep=apple_said_no.sleep,
                         clock=apple_said_no.clock)
deezer_cover = two_deep.cover_for(ArtworkQuery("Adele", "Rolling in the Deep"))
check("AR-44 what Apple has nothing for is asked of Deezer, Apple first, and Deezer's cover is the one used",
      deezer_cover == JPEG_ONE and two_deep.outcome == OUTCOME_FOUND
      and two_deep.report.startswith("apple=none deezer=found")
      and "itunes.apple.com/search" in apple_said_no.urls[0]
      and any("api.deezer.com/search" in url for url in apple_said_no.urls)
      and any(url.endswith("/big.jpg") for url in apple_said_no.urls),
      "report=%r urls=%r" % (two_deep.report, apple_said_no.urls))

neither_has_it = FakeWeb([("itunes.apple.com/search",
                           CoverAnswer(200, json.dumps(APPLE_MISS).encode("utf-8"))),
                          ("api.deezer.com/search",
                           CoverAnswer(200, json.dumps({"data": []}).encode("utf-8")))])
asked_twice = default_chain(fetch=neither_has_it.fetch, sleep=neither_has_it.sleep,
                            clock=neither_has_it.clock)
check("AR-45 a track neither storefront has a picture of is answered 'none', after two asks and nothing more",
      asked_twice.cover_for(ArtworkQuery("Adele", "Rolling in the Deep")) is None
      and asked_twice.outcome == OUTCOME_NONE and asked_twice.limited is False
      and len(neither_has_it.urls) == 2
      and all("itunes.apple.com" in url or "api.deezer.com" in url
              for url in neither_has_it.urls),
      "outcome=%s urls=%r" % (asked_twice.outcome, neither_has_it.urls))

check("AR-46 the desktop asks the phone's two storefronts, in the phone's order, and no third service",
      [source.name for source in default_chain().sources] == list(ART_SOURCES) == ["apple", "deezer"],
      repr([source.name for source in default_chain().sources]))

apple_at_its_limit = FakeWeb([("itunes.apple.com/search", CoverAnswer(429)),
                              ("api.deezer.com/search",
                               CoverAnswer(200, json.dumps(DEEZER_THREE).encode("utf-8"))),
                              DEEZER_COVERS])
on_call = default_chain(fetch=apple_at_its_limit.fetch, sleep=apple_at_its_limit.sleep,
                        clock=apple_at_its_limit.clock)
covers, reports = [], []
for song in ("Song One", "Song Two", "Song Three"):
    covers.append(on_call.cover_for(ArtworkQuery("Adele", song)))
    reports.append(on_call.report)
apple_asks = [url for url in apple_at_its_limit.urls if "itunes.apple.com" in url]
deezer_asks = [url for url in apple_at_its_limit.urls if "api.deezer.com/search" in url]
check("AR-47 a storefront at its limit is asked once, and the tracks straight behind it are covered anyway",
      covers == [JPEG_ONE, JPEG_ONE, JPEG_ONE] and len(apple_asks) == 1
      and len(deezer_asks) == 3 and on_call.retired == ["apple"],
      "apple=%d deezer=%d retired=%r sizes=%r"
      % (len(apple_asks), len(deezer_asks), on_call.retired, [len(c or b"") for c in covers]))
check("AR-48 and every ask after it names the storefront it stopped asking, and says it was half answered",
      reports[0].startswith("apple=rate_limited")
      and all(report.startswith("apple=retired") for report in reports[1:])
      and on_call.limited is True,
      repr(reports))

no_signal = FakeWeb([("itunes.apple.com/search", None), ("api.deezer.com/search", None)])
never_answered = default_chain(fetch=no_signal.fetch, sleep=no_signal.sleep, clock=no_signal.clock)
check("AR-49 a lookup nothing answered at all is 'no answer from the web', never 'this has no cover'",
      never_answered.cover_for(ArtworkQuery("Adele", "Rolling in the Deep")) is None
      and never_answered.outcome == OUTCOME_ERROR
      and all(source.unanswered for source in never_answered.sources),
      "outcome=%s unanswered=%r" % (never_answered.outcome,
                                    [source.unanswered for source in never_answered.sources]))

short_folder = FIX / "shortened"
short_folder.mkdir(parents=True, exist_ok=True)
tagged("shortened/one.mp3", ".mp3", "Adele", "Rolling in the Deep")
tagged("shortened/two.mp3", ".mp3", "Someone Else", "Another Thing")
short_cache = ArtworkCache(folder=FIX / "cache-short")
short_chain = FakeChain(limited=("Rolling in the Deep",))
short_counts = run_art_pass(short_folder, chain=short_chain, cache=short_cache, say=lambda line: None)
check("AR-50 through the pass, a half answer skips the file and the folder goes on - and neither that "
      "recording nor the one really answered `no` leaves anything in the index",
      short_counts["rate_limited"] == 1 and short_counts["not_found"] == 1
      and short_chain.calls == [("Adele", "Rolling in the Deep"), ("Someone Else", "Another Thing")]
      and short_cache.state(cover_key("Adele", "Rolling in the Deep")) is None
      and short_cache.state(cover_key("Someone Else", "Another Thing")) is None,
      "counts=%r calls=%r" % (short_counts, short_chain.calls))
check("AR-51 and the session's line names what was skipped, and why, without counting one file twice",
      art_summary_line(rate_counts) == "Album art: 3 not found, "
                                       "1 skipped while a music service was at its limit",
      art_summary_line(rate_counts))

from yt_msd import constants as constants_mod                     # noqa: E402  (the shipped numbers)
artwork_source = open(os.path.join(SRC_DIR, "yt_msd", "audio", "artwork.py"), encoding="utf-8").read()
left_behind = [name for name in dir(artwork_mod)
               if "MUSICBRAINZ" in name.upper() or "COVER_ART" in name.upper()]
left_behind += [name for name in dir(constants_mod)
                if "MUSICBRAINZ" in name.upper()
                or name in ("ART_MAX_REDIRECTS", "ART_RECORDING_TRIES", "ART_RELEASE_TRIES")]
check("AR-52 MusicBrainz and its archive leave no name, no number and no address in the shipped art path",
      left_behind == [] and not hasattr(artwork_mod, "MusicBrainzSource")
      and not hasattr(artwork_mod, "front_thumb_of")
      and "musicbrainz.org" not in artwork_source.lower()
      and "coverartarchive.org" not in artwork_source.lower(),
      repr(left_behind))

# ------------------------------------- a set-aside storefront is asked again, ten tracks later
# "Not asked again while this run lives" was the first answer to a storefront at its limit, and the way it
# went wrong shows up on Deezer and not on Apple: Deezer is the flakier of the two, it is the last ask there
# is, and it is the one that carries the Japanese pressings, the soundtracks and the rest of what a US
# storefront never listed. One bad minute of Deezer's cost the rest of a folder its deepest catalogue, and
# the summary said nothing was wrong. So the chain now sets a refusing storefront aside, walks ten tracks,
# and asks it the one question that says whether it has come round - back in the chain the moment it
# answers, one wasted ask per interval while it does not, and every track in between still offered to
# whoever is standing. These six are that, held still.

class FakeWebOnce(FakeWeb):
    """`FakeWeb` with each row spent by the ask that used it, so one address can answer differently the
    second and tenth time. A fake web that answers the same way forever cannot be used to check polling at
    all: the first ask is a refusal and the tenth is not, and both of them go to the same address."""

    def fetch(self, url, agent):
        self.urls.append(url)
        self.agents.add(agent)
        for index, (needle, answer) in enumerate(self.answers):
            if needle in url:
                del self.answers[index]           # spent - the next ask of this address is answered below
                return answer
        return CoverAnswer(404)                   # a spent table is a storefront with nothing to say


def storefronts(web):
    """The two real storefronts, stood behind one fake web."""
    return [AppleSource(fetch=web.fetch, sleep=web.sleep, clock=web.clock),
            DeezerSource(fetch=web.fetch, sleep=web.sleep, clock=web.clock)]


def walked(chain, titles, artist="Adele"):
    """The chain walked over `titles`, keeping what it said about each lookup: the cover, the report,
    whether the answer came in shortened, and which storefronts were set aside when it finished."""
    looks = []
    for title in titles:
        looks.append({"cover": chain.cover_for(ArtworkQuery(artist, title)),
                      "report": chain.report, "limited": chain.limited,
                      "retired": list(chain.retired)})
    return looks


def asks_of(web, host):
    """How many times this fake web was asked something of one service."""
    return len([url for url in web.urls if host in url])


APPLE_NONE_ROW = ("itunes.apple.com/search", CoverAnswer(200, json.dumps(APPLE_MISS).encode("utf-8")))
DEEZER_NONE_ROW = ("api.deezer.com/search", CoverAnswer(200, json.dumps({"data": []}).encode("utf-8")))
DEEZER_FOUR = {"data": [{"title": title, "artist": {"name": "Adele"},
                         "album": {"cover_big": "https://e/big.jpg"}}
                        for title in ("Song One", "Song Two", "Song Three", "Song Four")]}

back_web = FakeWebOnce([("itunes.apple.com/search", CoverAnswer(429)),     # the track it was refused on
                        APPLE_NONE_ROW,                                    # the poll: it answers now
                        ("api.deezer.com/search",
                         CoverAnswer(200, json.dumps(DEEZER_FOUR).encode("utf-8"))),
                        DEEZER_COVERS])
back_chain = ChainOfSources(storefronts(back_web), retry_tracks=2)
back_looks = walked(back_chain, ("Song One", "Song Two", "Song Three", "Song Four"))
check("AR-53 a set-aside storefront is polled again behind the tracks it missed, and is back once it answers",
      asks_of(back_web, "itunes.apple.com") == 3
      and asks_of(back_web, "api.deezer.com/search") == 4 and back_chain.retired == []
      and back_looks[0]["report"].startswith("apple=rate_limited")
      and back_looks[1]["report"].startswith("apple=retired")
      and back_looks[2]["report"].startswith("apple=none")
      and back_looks[3]["report"].startswith("apple=none"),
      "apple=%d deezer=%d retired=%r reports=%r"
      % (asks_of(back_web, "itunes.apple.com"), asks_of(back_web, "api.deezer.com/search"),
         back_chain.retired, [look["report"] for look in back_looks]))
check("AR-54 the tracks behind it keep getting covers, and the answer stops being half one when the poll answers",
      back_looks[0]["cover"] == JPEG_ONE and [look["cover"] for look in back_looks[1:]] == [None] * 3
      and [look["limited"] for look in back_looks] == [True, True, False, False],
      "covers=%r limited=%r" % ([len(look["cover"] or b"") for look in back_looks],
                                [look["limited"] for look in back_looks]))

still_web = FakeWebOnce([("itunes.apple.com/search", CoverAnswer(429)),     # the refusal that set it aside
                         ("itunes.apple.com/search", CoverAnswer(503)),     # the first poll: still no
                         APPLE_NONE_ROW])                                   # the second poll: it has come
still_chain = ChainOfSources(storefronts(still_web), retry_tracks=2)
still_looks = walked(still_chain, ("Song One", "Song Two", "Song Three", "Song Four", "Song Five"))
check("AR-55 a poll that is refused again keeps it set aside, says so differently, and is tried again later",
      [look["report"].split()[0] for look in still_looks]
      == ["apple=rate_limited", "apple=retired", "apple=still_rate_limited", "apple=retired",
          "apple=none"]
      and asks_of(still_web, "itunes.apple.com") == 3
      and [look["retired"] for look in still_looks[:4]] == [["apple"]] * 4
      and still_chain.retired == [] and still_chain.limited is False,
      "reports=%r apple=%d retired=%r" % ([look["report"] for look in still_looks],
                                          asks_of(still_web, "itunes.apple.com"), still_chain.retired))

shipped_web = FakeWebOnce([("itunes.apple.com/search", CoverAnswer(429))])
shipped_chain = ChainOfSources(storefronts(shipped_web))
shipped_looks = walked(shipped_chain, ["Song %d" % song for song in range(1, 12)])
check("AR-56 the shipped interval is ten tracks, and a chain built with it asks on the first, the "
      "eleventh, and neither in between",
      constants_mod.ART_SOURCE_RETRY_TRACKS == 10
      and default_chain().retry_tracks == constants_mod.ART_SOURCE_RETRY_TRACKS
      and shipped_chain.retry_tracks == 10 and asks_of(shipped_web, "itunes.apple.com") == 2
      and all(look["report"].startswith("apple=retired") for look in shipped_looks[1:10])
      and shipped_looks[10]["report"].startswith("apple=none") and shipped_chain.retired == [],
      "apple=%d reports=%r" % (asks_of(shipped_web, "itunes.apple.com"),
                              [look["report"].split()[0] for look in shipped_looks]))

flaky_folder = FIX / "flaky"
flaky_folder.mkdir(parents=True, exist_ok=True)
for track in range(4):
    tagged("flaky/t%d.mp3" % track, ".mp3", "Flaky Set", "Track %d" % track)
flaky_web = FakeWebOnce([("api.deezer.com/search", CoverAnswer(429)),      # Deezer: the flakier of the two
                         DEEZER_NONE_ROW])                                 # the poll: it has come round
flaky_cache = ArtworkCache(folder=FIX / "cache-flaky")
flaky_spoken = []
flaky_chain = ChainOfSources(storefronts(flaky_web), retry_tracks=2)
flaky_counts = run_art_pass(flaky_folder, chain=flaky_chain, cache=flaky_cache,
                            say=flaky_spoken.append)
check("AR-57 Deezer at its limit costs the tracks it covers and not the folder, and the cache hears "
      "nothing at all - not about the two the limit shortened, and not about the two it was really "
      "answered `no`",
      flaky_counts["rate_limited"] == 2 and flaky_counts["not_found"] == 2
      and flaky_counts["added"] == 0
      and asks_of(flaky_web, "api.deezer.com/search") == 3
      and asks_of(flaky_web, "itunes.apple.com") == 4
      and flaky_cache.state(cover_key("Flaky Set", "Track 0")) is None
      and flaky_cache.state(cover_key("Flaky Set", "Track 1")) is None
      and flaky_cache.state(cover_key("Flaky Set", "Track 2")) is None,
      "counts=%r deezer=%d apple=%d remembered=%r"
      % (flaky_counts, asks_of(flaky_web, "api.deezer.com/search"),
         asks_of(flaky_web, "itunes.apple.com"),
         [flaky_cache.state(cover_key("Flaky Set", "Track %d" % track)) for track in range(3)]))
check("AR-58 and the folder is told once about it, in the words the chain then goes on to keep - which are "
      "that chain's interval and not the shipped one, because it is the chain that has to keep the promise - "
      "while every one of the four files it left bare is named in red",
      len([line for line in flaky_spoken if "this file is left as it is" in line]) == 1
      and len([line for line in flaky_spoken if "no cover -" in line]) == 4
      and "set aside and asked again in %d tracks" % flaky_chain.retry_tracks in "".join(flaky_spoken)
      and "%d tracks" % constants_mod.ART_SOURCE_RETRY_TRACKS not in "".join(flaky_spoken),
      repr(flaky_spoken))
# ---------------------------------------------------------------- one storefront, when a folder says so
# The Settings choice "Album art source" has three answers and only one of them is both doors. The other
# two are a promise with two halves, and each half is a thing a person learns by being burned: nothing is
# ever fetched from the storefront left out, so a track the chosen one has no picture of stays uncovered
# and is remembered as uncovered; and a limit on the chosen one has nobody to be handed to, so the pass
# waits in front of the file instead of walking past it. What follows holds both halves still - at the
# chain, at the pass, and at the two numbers the program ships with for the waiting.

APPLE_BODY_ROW = ("itunes.apple.com/search", CoverAnswer(200, json.dumps(APPLE_BODY).encode("utf-8")))
APPLE_MISS_ROW = ("itunes.apple.com/search", CoverAnswer(200, json.dumps(APPLE_MISS).encode("utf-8")))
DEEZER_ONE_ROW = ("api.deezer.com/search", CoverAnswer(200, json.dumps(DEEZER_ONE).encode("utf-8")))
APPLE_COVER_ROW = ("600x600bb.jpg", CoverAnswer(200, JPEG_ONE))


def mode_chain(mode, web):
    """The chain this program builds for one album-art source, stood behind the same fake web. Built
    through `default_chain` and not by hand, because which storefronts the setting names is exactly the
    part a hand-built chain would be checking nothing about."""
    return default_chain(mode, fetch=web.fetch, sleep=web.sleep, clock=web.clock)


single_web = FakeWeb([APPLE_MISS_ROW, APPLE_BODY_ROW, APPLE_COVER_ROW, DEEZER_ONE_ROW, DEEZER_COVERS])
apple_only = mode_chain(constants_mod.ART_SOURCE_APPLE, single_web)
apple_only_cover = apple_only.cover_for(ArtworkQuery("Adele", "Rolling in the Deep"))
check("AR-59 `apple` asks Apple alone: what Apple has no picture of stays uncovered, and Deezer is never asked at all",
      [s.name for s in apple_only.sources] == ["apple"] and apple_only.waits_for_limit is True
      and apple_only_cover is None and apple_only.outcome == OUTCOME_NONE
      and apple_only.limited is False and apple_only.report == "apple=none"
      and asks_of(single_web, "itunes.apple.com") == 1 and asks_of(single_web, "api.deezer.com") == 0,
      "sources=%r report=%r outcome=%s apple=%d deezer=%d"
      % ([s.name for s in apple_only.sources], apple_only.report, apple_only.outcome,
         asks_of(single_web, "itunes.apple.com"), asks_of(single_web, "api.deezer.com")))

deezer_web = FakeWeb([APPLE_BODY_ROW, APPLE_COVER_ROW, DEEZER_ONE_ROW, DEEZER_COVERS])
deezer_only = mode_chain(constants_mod.ART_SOURCE_DEEZER, deezer_web)
deezer_only_cover = deezer_only.cover_for(ArtworkQuery("Adele", "Rolling in the Deep"))
check("AR-60 `deezer` asks Deezer alone, takes the cover it does have, and Apple - which had one - is never asked",
      [s.name for s in deezer_only.sources] == ["deezer"] and deezer_only.waits_for_limit is True
      and deezer_only_cover == JPEG_ONE and deezer_only.report == "deezer=found"
      and asks_of(deezer_web, "itunes.apple.com") == 0 and asks_of(deezer_web, "api.deezer.com") == 1,
      "sources=%r report=%r cover=%s apple=%d deezer=%d"
      % ([s.name for s in deezer_only.sources], deezer_only.report,
         len(deezer_only_cover or b""), asks_of(deezer_web, "itunes.apple.com"),
         asks_of(deezer_web, "api.deezer.com")))

check("AR-61 `auto` - and a value this build has never heard of - is still both doors in the phone's order, and waits for nothing",
      [s.name for s in default_chain().sources] == list(ART_SOURCES)
      and [s.name for s in default_chain("musicbrainz").sources] == list(ART_SOURCES)
      and [s.name for s in default_chain(None).sources] == list(ART_SOURCES)
      and default_chain().waits_for_limit is False
      and default_chain(constants_mod.ART_SOURCE_APPLE).waits_for_limit is True,
      [name for name in ("auto", "musicbrainz", None, "deezer")
       for name in [[s.name for s in default_chain(name).sources]]])

lifted_web = FakeWebOnce([("itunes.apple.com/search", CoverAnswer(429)),   # the ask that opens the waiting
                          ("itunes.apple.com/search", CoverAnswer(429)),   # the re-ask: still not done
                          APPLE_BODY_ROW, APPLE_COVER_ROW])                # the second re-ask: it lifted
lifted_apple = mode_chain(constants_mod.ART_SOURCE_APPLE, lifted_web)
lifted_apple_cover = lifted_apple.cover_for(ArtworkQuery("Adele", "Rolling in the Deep"))
check("AR-62 a limit on the only storefront is waited out and the same recording asked again - and the second wait is the measured cool-off, not the first wait over again",
      lifted_apple_cover == JPEG_ONE and lifted_apple.outcome == OUTCOME_FOUND
      and lifted_apple.retired == [] and lifted_apple.limited is False
      and lifted_apple.waited == (constants_mod.ART_LIMIT_POLL_SECONDS
                                  + constants_mod.ART_LIMIT_COOL_OFF_SECONDS)
      and lifted_apple.reasks == 2
      and lifted_web.slept.count(constants_mod.ART_LIMIT_POLL_SECONDS) == 1
      and lifted_web.slept.count(constants_mod.ART_LIMIT_COOL_OFF_SECONDS) == 1
      and lifted_apple.report == "apple=rate_limited apple=found"
      and asks_of(lifted_web, "api.deezer.com") == 0,
      "slept=%r waited=%s reasks=%s report=%r" % (lifted_web.slept, lifted_apple.waited,
                                                  lifted_apple.reasks, lifted_apple.report))

deezer_lifted_web = FakeWebOnce([("api.deezer.com/search", CoverAnswer(429)),
                                 ("api.deezer.com/search", CoverAnswer(429)),
                                 DEEZER_ONE_ROW, DEEZER_COVERS])
deezer_lifted = mode_chain(constants_mod.ART_SOURCE_DEEZER, deezer_lifted_web)
deezer_lifted_cover = deezer_lifted.cover_for(ArtworkQuery("Adele", "Rolling in the Deep"))
check("AR-63 the same waiting happens in front of Deezer alone, and Apple is not the answer to a Deezer limit",
      deezer_lifted_cover == JPEG_ONE and deezer_lifted.outcome == OUTCOME_FOUND
      and deezer_lifted.waited == (constants_mod.ART_LIMIT_POLL_SECONDS
                                   + constants_mod.ART_LIMIT_COOL_OFF_SECONDS)
      and deezer_lifted.reasks == 2
      and deezer_lifted.report == "deezer=rate_limited deezer=found"
      and asks_of(deezer_lifted_web, "itunes.apple.com") == 0,
      "slept=%r report=%r apple=%d" % (deezer_lifted_web.slept, deezer_lifted.report,
                                       asks_of(deezer_lifted_web, "itunes.apple.com")))

def apple_row(artist, title):
    """An Apple search answer naming one recording, pointing at the picture `APPLE_COVER_ROW` serves. A
    fixture that waits a storefront out and expects a cover has to be asked about a record the storefront
    can be made to have: the shared `APPLE_BODY_ROW` names Adele, and a file tagged `Alone Set` is not
    Adele, so the answer the gate passes for one is a refusal for the other."""
    return ("itunes.apple.com/search",
            CoverAnswer(200, json.dumps({"results": [{
                "artistName": artist, "trackName": title,
                "artworkUrl100": "https://is1-ssl.mzstatic.com/x/100x100bb.jpg"}]}).encode("utf-8")))


alone_folder = FIX / "alone"
alone_folder.mkdir(parents=True, exist_ok=True)
for track in range(2):
    tagged("alone/t%d.mp3" % track, ".mp3", "Alone Set", "Track %d" % track)

# The shipped ladder spent out in full, and then spent out again. One round of it is `ART_LIMIT_WAIT_SECONDS`
# of patience - four asks and three waits - and what follows a round that came to nothing is not the file
# being let go: it is `ART_LIMIT_REST_SECONDS` of saying nothing, and the same file asked again from the top
# of the chain. The first file here needs three rounds and the second needs two, which is the whole of the
# point - a storefront having a bad five minutes has never once been a reason to leave a file bare.
alone_refused = [("itunes.apple.com/search", CoverAnswer(429))]
alone_round = [constants_mod.ART_LIMIT_POLL_SECONDS, constants_mod.ART_LIMIT_COOL_OFF_SECONDS,
               constants_mod.ART_LIMIT_COOL_OFF_SECONDS * constants_mod.ART_LIMIT_GROWTH]
alone_rest = constants_mod.ART_LIMIT_REST_SECONDS
alone_web = FakeWebOnce(alone_refused * 8 + [apple_row("Alone Set", "Track 0"), APPLE_COVER_ROW]
                        + alone_refused * 4 + [apple_row("Alone Set", "Track 1"), APPLE_COVER_ROW])
alone_cache = ArtworkCache(folder=FIX / "cache-alone")
alone_spoken = []
alone_counts = run_art_pass(alone_folder, cache=alone_cache, say=alone_spoken.append,
                            source_mode=constants_mod.ART_SOURCE_APPLE, fetch=alone_web.fetch,
                            sleep=alone_web.sleep, clock=alone_web.clock)
alone_slept = (alone_round + [alone_rest]) * 3      # three waited-out rounds across the two files
alone_round_cost = sum(alone_round) + alone_rest    # what one round of waiting and its rest comes to
check("AR-64 through the pass, a storefront at its limit is waited out, rested for and asked again - as many times as it takes, and the folder ends with both of its covers",
      alone_counts["added"] == 2 and alone_counts["rate_limited"] == 0
      and alone_counts["not_found"] == 0 and alone_counts["failed"] == 0
      and asks_of(alone_web, "itunes.apple.com/search") == 14
      and asks_of(alone_web, "api.deezer.com") == 0
      and [nap for nap in alone_web.slept if nap >= constants_mod.ART_LIMIT_MIN_SECONDS] == alone_slept
      and sum(1 for line in alone_spoken if " and asking it again (" in line) == 9
      and sum(1 for line in alone_spoken
              if "asking this file again (attempt " in line) == 3
      and any("keeping quiet %.0f s and asking this file again" % alone_rest in line
              for line in alone_spoken)
      and any("waited %.0f s in 3 tries" % (alone_round_cost * 2) in line for line in alone_spoken)
      and any("waited %.0f s in 2 tries" % alone_round_cost in line for line in alone_spoken)
      and alone_cache.state(cover_key("Alone Set", "Track 0")) == OUTCOME_FOUND
      and alone_cache.state(cover_key("Alone Set", "Track 1")) == OUTCOME_FOUND
      and art_summary_line(alone_counts) == "Album art: 2 added",
      "counts=%r apple=%d slept=%r spoken=%r"
      % (alone_counts, asks_of(alone_web, "itunes.apple.com/search"), alone_web.slept, alone_spoken))

modes_folder = FIX / "modes"
modes_folder.mkdir(parents=True, exist_ok=True)
modes_spoken = []
for _mode in ("auto", "apple", "deezer", "MusicBrainz"):
    run_art_pass(modes_folder, cache=ArtworkCache(folder=FIX / "cache-modes"),
                 say=modes_spoken.append, source_mode=_mode,
                 fetch=lambda url, agent: CoverAnswer(404))
check("AR-65 the pass says which storefronts it is about to ask, in Settings' own words, before it asks either of them - and a mode this build does not know says the default",
      modes_spoken == ["Album art: Apple, then Deezer", "Album art: Apple only",
                       "Album art: Deezer only", "Album art: Apple, then Deezer"],
      repr(modes_spoken))

check("AR-66 what the pass says next about a refused storefront is the promise that chain keeps, and the two shapes of that promise are different sentences - the one that waits promises the file is asked again",
      default_chain().retry_words == ("that service is set aside and asked again in %d tracks"
                                      % constants_mod.ART_SOURCE_RETRY_TRACKS)
      and default_chain("deezer").retry_words != default_chain().retry_words
      and "waited out" in default_chain("deezer").retry_words
      and ("%d s, then %d s" % (int(constants_mod.ART_LIMIT_POLL_SECONDS),
                                 int(constants_mod.ART_LIMIT_COOL_OFF_SECONDS))
           in default_chain("deezer").retry_words)
      and ("%d minutes more of quiet" % int(constants_mod.ART_LIMIT_REST_SECONDS // 60)
           in default_chain("deezer").retry_words)
      and ("up to %d goes at one file" % constants_mod.ART_LIMIT_MAX_ROUNDS
           in default_chain("deezer").retry_words)
      and any("asking this file again (attempt 2)" in line for line in alone_spoken),
      (default_chain().retry_words, default_chain("deezer").retry_words))

# ------------------------------------------------------------------- the waits a limit costs
# What these four pin is the shape of a wait - measured rather than guessed. Apple answers a folder that
# has asked too fast with a 429 naming a handful of seconds and a 403 naming nothing at all, and the only
# wait that reliably gets a folder moving again is a minute of saying nothing. Probed on the 31st of
# December 2026: sixty asks in a flood got twenty-five answers; the same folder then knocking every five
# seconds through the block that followed was still being refused two and a half minutes later, one answer
# slipping through every half minute; the same twelve asks after sixty seconds of quiet went through
# twelve out of twelve. `ART_LIMIT_COOL_OFF_SECONDS` is that minute, and these checks are its shape.

named_wait_web = FakeWebOnce([("itunes.apple.com/search", CoverAnswer(429, retry_after=6.0)),
                              ("itunes.apple.com/search", CoverAnswer(429)),
                              APPLE_BODY_ROW, APPLE_COVER_ROW])
named_wait_chain = mode_chain(constants_mod.ART_SOURCE_APPLE, named_wait_web)
named_wait_cover = named_wait_chain.cover_for(ArtworkQuery("Adele", "Rolling in the Deep"))
check("AR-91 a refusal that names the wait it wants is obeyed, and the wait after it is the measured cool-off and not the named one over again",
      named_wait_cover == JPEG_ONE and named_wait_chain.outcome == OUTCOME_FOUND
      and named_wait_chain.waited == (6.0 + constants_mod.ART_LIMIT_COOL_OFF_SECONDS)
      and named_wait_web.slept.count(6.0) == 1
      and named_wait_web.slept.count(constants_mod.ART_LIMIT_COOL_OFF_SECONDS) == 1
      and named_wait_chain.report == "apple=rate_limited apple=found",
      "slept=%r waited=%s report=%r" % (named_wait_web.slept, named_wait_chain.waited,
                                        named_wait_chain.report))

soon_web = FakeWebOnce([("itunes.apple.com/search", CoverAnswer(429, retry_after=1.0)),
                        APPLE_BODY_ROW, APPLE_COVER_ROW])
soon_chain = mode_chain(constants_mod.ART_SOURCE_APPLE, soon_web)
soon_cover = soon_chain.cover_for(ArtworkQuery("Adele", "Rolling in the Deep"))
far_web = FakeWebOnce([("itunes.apple.com/search", CoverAnswer(429, retry_after=600.0)),
                       ("itunes.apple.com/search", CoverAnswer(429, retry_after=600.0))])
# Built by hand and told not to rest, because this is the check that looks at one round of the ladder and
# nothing past it: a chain at the shipped `rest_seconds` would keep quiet for the rest and ask the same file
# again, which is `AR-95`'s subject and would have this one sitting through a second round to say the same
# sentence twice. `rest_seconds=0` is the seam that lets a caller give a file up instead.
far_chain = ChainOfSources([AppleSource(fetch=far_web.fetch, sleep=far_web.sleep,
                                        clock=far_web.clock)], rest_seconds=0.0,
                           sleep=far_web.sleep)
far_cover = far_chain.cover_for(ArtworkQuery("Adele", "Rolling in the Deep"))
check("AR-92 a wait under the floor is not spent and a wait over this file's patience is spent once and then the round ends - refused twice, said once, and one round exactly",
      soon_cover == JPEG_ONE and soon_chain.waited == constants_mod.ART_LIMIT_MIN_SECONDS
      and soon_web.slept.count(constants_mod.ART_LIMIT_MIN_SECONDS) == 1
      and far_cover is None and far_chain.limited is True
      and far_chain.waited == constants_mod.ART_LIMIT_WAIT_SECONDS
      and far_chain.reasks == 1 and asks_of(far_web, "itunes.apple.com") == 2
      and far_chain.report == "apple=rate_limited"
      and far_chain.attempts == 1 and far_chain.total_waited == far_chain.waited,
      "soon=%r far_waited=%s far_asks=%d far=%r"
      % (soon_web.slept, far_chain.waited, asks_of(far_web, "itunes.apple.com"), far_chain.report))


class _Headered:
    """An answer with headers on it, which is all that reading a stated wait ever looks at."""

    def __init__(self, values=None):
        self.status = 429
        self.headers = values


check("AR-93 the wait a service states is read off its answer in seconds - and a date, a zero, a negative, a number out of all reason, a number that is not a number and no header at all are none of them a wait",
      artwork_mod._retry_after_of(_Headered({"Retry-After": "7"})) == 7.0
      and artwork_mod._retry_after_of(_Headered({"Retry-After": " 2.5 "})) == 2.5
      and artwork_mod._retry_after_of(_Headered({})) is None
      and artwork_mod._retry_after_of(_Headered(None)) is None
      and artwork_mod._retry_after_of(_Headered()) is None
      and artwork_mod._retry_after_of(_Headered({"Retry-After": "Wed, 21 Oct 2026 07:28:00 GMT"})) is None
      and artwork_mod._retry_after_of(_Headered({"Retry-After": "0"})) is None
      and artwork_mod._retry_after_of(_Headered({"Retry-After": "-5"})) is None
      and artwork_mod._retry_after_of(_Headered({"Retry-After": "7200"})) is None
      and artwork_mod._retry_after_of(_Headered({"Retry-After": "soon"})) is None
      and artwork_mod._answer_of(_Headered({"Retry-After": "9"}), read_body=False).retry_after == 9.0
      and CoverAnswer(429).retry_after is None,
      repr([artwork_mod._retry_after_of(_Headered(seen)) for seen in
           ({"Retry-After": "7"}, {"Retry-After": "soon"}, None)]))

waited_folder = FIX / "waited"
waited_folder.mkdir(parents=True, exist_ok=True)
tagged("waited/w0.mp3", ".mp3", "Adele", "Rolling in the Deep")
waited_web = FakeWebOnce([("itunes.apple.com/search", CoverAnswer(429)),
                          ("itunes.apple.com/search", CoverAnswer(429)),
                          APPLE_BODY_ROW, APPLE_COVER_ROW])
waited_spoken = []
waited_counts = run_art_pass(waited_folder, cache=ArtworkCache(folder=FIX / "cache-waited"),
                             say=waited_spoken.append, source_mode=constants_mod.ART_SOURCE_APPLE,
                             fetch=waited_web.fetch, sleep=waited_web.sleep,
                             clock=waited_web.clock)
check("AR-94 a file that had to wait for a limit says how long it waited, and says the refusal once - the whole wait in one number rather than the same sentence twice with no number in it",
      waited_counts["added"] == 1
      and any("waited %.0f s" % (constants_mod.ART_LIMIT_POLL_SECONDS
                                 + constants_mod.ART_LIMIT_COOL_OFF_SECONDS) in line
              for line in waited_spoken)
      and "".join(waited_spoken).count("rate_limited") == 1
      and not any("still_rate_limited" in line for line in waited_spoken)
      and sum(1 for line in waited_spoken
              if " at its limit - keeping quiet " in line) == 2,
      "counts=%r spoken=%r" % (waited_counts, waited_spoken))

# ------------------------------------------------------------------ the rest that follows a spent round
# What the waiting was always missing: what happens when a whole round of it comes to nothing. The file is
# not let go. The pass says so out loud, keeps quiet for `ART_LIMIT_REST_SECONDS` - longer than any single
# wait in the ladder, and the shape of gap the probe found that Apple answers - and then asks the same
# recording again from the top of the chain, every storefront back in it and every ladder back at its first
# rung. `AR-64` is that rule through the pass over a whole folder; this is the chain's own half of it.

rested_web = FakeWebOnce([("itunes.apple.com/search", CoverAnswer(429)),
                          ("itunes.apple.com/search", CoverAnswer(429)),
                          ("itunes.apple.com/search", CoverAnswer(429)),
                          ("itunes.apple.com/search", CoverAnswer(429)),
                          APPLE_BODY_ROW, APPLE_COVER_ROW])
rested_spoken = []
rested_chain = default_chain(constants_mod.ART_SOURCE_APPLE_FIRST, fetch=rested_web.fetch,
                             sleep=rested_web.sleep, clock=rested_web.clock,
                             notice=rested_spoken.append)
rested_cover = rested_chain.cover_for(ArtworkQuery("Adele", "Rolling in the Deep"))
rested_round = (constants_mod.ART_LIMIT_POLL_SECONDS + constants_mod.ART_LIMIT_COOL_OFF_SECONDS
                + constants_mod.ART_LIMIT_COOL_OFF_SECONDS * constants_mod.ART_LIMIT_GROWTH)
check("AR-95 a refusal that outlasts a whole round of waiting costs the folder one rest and the file a second go from the top of the chain - ladder back at its first rung, every storefront back in the chain, and the cover in the file",
      rested_cover == JPEG_ONE and rested_chain.outcome == OUTCOME_FOUND
      and rested_chain.limited is False and rested_chain.attempts == 2
      and rested_chain.retired == [] and rested_chain.waiting == {}
      and rested_chain.cool_off == {} and rested_chain.waited == 0.0
      and rested_chain.total_waited == rested_round + constants_mod.ART_LIMIT_REST_SECONDS
      and asks_of(rested_web, "itunes.apple.com/search") == 5
      and asks_of(rested_web, "api.deezer.com") == 0
      and any("keeping quiet %.0f s and asking this file again (attempt 2)"
              % constants_mod.ART_LIMIT_REST_SECONDS in line for line in rested_spoken)
      and any(" still at its limit after %.0f s of waiting" % rested_round in line
              for line in rested_spoken),
      "attempts=%s waited=%s total=%s retired=%r slept=%r spoken=%r"
      % (rested_chain.attempts, rested_chain.waited, rested_chain.total_waited,
         rested_chain.retired, rested_web.slept, rested_spoken))

# And the one thing that keeps "until it answers" from being forever. A block that survives every ladder and
# every rest this program can keep is not a throttle any more, and the storefront that will not say anything
# about this recording will not say anything about the ones behind it either. So the run ends - said out
# loud, with the walled file counted and nothing written down about anything, which is the same shape as the
# person watching deciding it himself and pressing Ctrl-C.

wall_folder = FIX / "wall"
wall_folder.mkdir(parents=True, exist_ok=True)
for track in range(3):
    tagged("wall/w%d.mp3" % track, ".mp3", "Wall Set", "Track %d" % track)
wall_web = FakeWeb([("itunes.apple.com/search", CoverAnswer(429))])   # a block that is not going to lift
wall_cache = ArtworkCache(folder=FIX / "cache-wall")
wall_spoken = []
wall_counts = run_art_pass(wall_folder, cache=wall_cache, say=wall_spoken.append,
                           source_mode=constants_mod.ART_SOURCE_APPLE, fetch=wall_web.fetch,
                           sleep=wall_web.sleep, clock=wall_web.clock)
check("AR-96 a block that outlasts every go at one file ends the run rather than the file: that file is counted at a limit, nothing is remembered, the two files behind it are never asked about at all, and the console says the run stopped",
      wall_counts["rate_limited"] == 1 and wall_counts["added"] == 0
      and wall_counts["not_found"] == 0 and wall_counts["failed"] == 0
      and asks_of(wall_web, "itunes.apple.com/search") \
          == 4 * constants_mod.ART_LIMIT_MAX_ROUNDS
      and [nap for nap in wall_web.slept if nap >= constants_mod.ART_LIMIT_MIN_SECONDS] == \
          (alone_round + [alone_rest]) * (constants_mod.ART_LIMIT_MAX_ROUNDS - 1) + alone_round
      and any("%d goes at one file" % constants_mod.ART_LIMIT_MAX_ROUNDS in line
              for line in wall_spoken)
      and any("This run stops here" in line for line in wall_spoken)
      and not any("cover from" in line for line in wall_spoken)
      and all(wall_cache.state(cover_key("Wall Set", "Track %d" % track)) is None
              for track in range(3)),
      "counts=%r apple=%d slept=%r spoken=%r"
      % (wall_counts, asks_of(wall_web, "itunes.apple.com/search"), wall_web.slept, wall_spoken[-3:]))

# --------------------------------------------------------------------------------------
# Every miss is named. The counts and the summary line have always added up this pass's misses honestly,
# and both of them do it in one number - which is the right amount of noise for a folder and no help at
# all to the person who now has to find out which of his four hundred files are still bare. So a file that
# leaves the pass without a picture says so itself, in red, with the reason: nothing found, nothing in its
# name to search, a service at its limit, or no answer off the web at all. The next run names them again,
# and asks the whole set again as well - a miss is said, not filed.
# --------------------------------------------------------------------------------------
misses_folder = FIX / "misses"
misses_folder.mkdir(parents=True, exist_ok=True)
for track in range(3):
    tagged("misses/m%d.mp3" % track, ".mp3", "Miss Set", "Track %d" % track)
misses_web = FakeWeb([APPLE_NONE_ROW, DEEZER_NONE_ROW])
misses_cache = ArtworkCache(folder=FIX / "cache-misses")
misses_spoken = []
misses_one = run_art_pass(misses_folder, cache=misses_cache, say=misses_spoken.append,
                          fetch=misses_web.fetch, sleep=misses_web.sleep, clock=misses_web.clock)
again_spoken = []
misses_two = run_art_pass(misses_folder, cache=misses_cache, say=again_spoken.append,
                          fetch=misses_web.fetch, sleep=misses_web.sleep, clock=misses_web.clock)
check("AR-97 every file the pass leaves without a picture says so itself, in red and by name - and the next run asks about all three again, because a `no` from a storefront is not filed away",
      misses_one["not_found"] == 3 and misses_one["added"] == 0
      and misses_two["not_found"] == 3 and misses_two["added"] == 0
      and asks_of(misses_web, "itunes.apple.com/search") == 6
      and asks_of(misses_web, "api.deezer.com/search") == 6
      and all(any("m%d.mp3: no cover - no music store has a picture of it" % track in line
                  for line in misses_spoken) for track in range(3))
      and sum(1 for line in misses_spoken if "no cover -" in line) == 3
      and all(Colors.RED in line and Colors.END in line for line in misses_spoken
              if "no cover -" in line)
      and all(any("m%d.mp3: no cover - no music store has a picture of it" % track in line
                  for line in again_spoken) for track in range(3))
      and sum(1 for line in again_spoken if "no cover -" in line) == 3
      and art_summary_line(misses_one) == "Album art: 3 not found",
      "counts=%r second=%r apple=%d deezer=%d spoken=%r again=%r"
      % (misses_one, misses_two, asks_of(misses_web, "itunes.apple.com/search"),
         asks_of(misses_web, "api.deezer.com/search"), misses_spoken, again_spoken))

# --------------------------------------------------------------------------------------
# What the cache costs, and taking it back: the two halves of the row Settings shows. The
# number has to come off the folder rather than out of `index.json`, because that window is
# opened at any moment and not at the end of a pass - and taking the covers back has to leave
# a stranger's file in that folder alone, which is the rule every other read here obeys.
# --------------------------------------------------------------------------------------
SIZE_FOLDER = FIX / "cache-size"
check("AR-67 a folder that was never asked for a cover reads as nothing - in numbers and in words - and finding that out does not make the folder",
      artwork_mod.cache_report(SIZE_FOLDER) == (0, 0)
      and artwork_mod.cache_words(SIZE_FOLDER) == "no covers cached"
      and not SIZE_FOLDER.exists(),
      (artwork_mod.cache_report(SIZE_FOLDER), artwork_mod.cache_words(SIZE_FOLDER),
       SIZE_FOLDER.exists()))

size_cache = ArtworkCache(folder=SIZE_FOLDER)
for _who, _what in (("A2O Lite", "Snowdrop"), ("A2O Lite", "Pale Blue")):
    size_cache.remember_found(cover_key(_who, _what), Art(data=JPEG_TWO, mime="image/jpeg"),
                              ArtworkQuery(_who, _what))
STRANGER = SIZE_FOLDER / "somebody else's file.txt"
STRANGER.write_text("not a cover", encoding="utf-8")
(SIZE_FOLDER / "my notes.jpg").write_text("not a cover either", encoding="utf-8")
Covers, Used = artwork_mod.cache_report(SIZE_FOLDER)
check("AR-68 the number a person is shown is the covers this cache wrote and nothing else: two covers of known size, with a text file, a wrongly-shaped .jpg and index.json in the same folder costing nothing",
      Covers == 2 and Used == 2 * len(JPEG_TWO), (Covers, Used, len(JPEG_TWO)))
check("AR-69 and the same number in the words Settings prints, plural where the count is plural, sized where the bytes are sized",
      artwork_mod.cache_words(SIZE_FOLDER) == "2 covers, %s" % artwork_mod._words_for_bytes(Used),
      artwork_mod.cache_words(SIZE_FOLDER))

Removed, Freed, Problem = artwork_mod.clear_cache(SIZE_FOLDER)
check("AR-70 taking the covers back says what came off - two covers and their bytes, and nothing that went wrong",
      Removed == 2 and Freed == 2 * len(JPEG_TWO) and Problem == "",
      (Removed, Freed, Problem))
check("AR-71 and afterwards the folder reads as empty again, while the files this cache did not write sit exactly where they were",
      artwork_mod.cache_report(SIZE_FOLDER) == (0, 0)
      and artwork_mod.cache_words(SIZE_FOLDER) == "no covers cached"
      and STRANGER.read_text(encoding="utf-8") == "not a cover"
      and (SIZE_FOLDER / "my notes.jpg").read_text(encoding="utf-8") == "not a cover either",
      (artwork_mod.cache_report(SIZE_FOLDER), sorted(p.name for p in SIZE_FOLDER.iterdir())))
check("AR-72 the record of which recordings have covers goes with the pictures, so a cache cleared from Settings really fetches again - the cover forgotten, and the index it was named in gone with it",
      ArtworkCache(folder=SIZE_FOLDER).state(cover_key("A2O Lite", "Snowdrop")) is None
      and ArtworkCache(folder=SIZE_FOLDER).state(cover_key("A2O Lite", "Pale Blue")) is None,
      sorted(p.name for p in SIZE_FOLDER.iterdir()))
check("AR-73 a clear asked of a folder that was never made reports nothing removed, nothing freed and no problem - and still makes no folder to report it from",
      artwork_mod.clear_cache(FIX / "never-made") == (0, 0, "")
      and not (FIX / "never-made").exists())

# An index written by the version that used to remember a storefront's `no`. This one does not honour
# those answers - a recording it has no cover for is a recording it asks about - so the stale entry is
# unseen on the way in and written out of the file on the way out, which is how a library upgraded to
# this rule starts asking about its bare files again without anybody having to clear a thing by hand.
remembered_only = FIX / "cache-none-only"
remembered_only.mkdir(parents=True, exist_ok=True)
UNFINDABLE = cover_key("A2O Lite", "Unfindable")
(remembered_only / "index.json").write_text(
    json.dumps({UNFINDABLE: {"state": OUTCOME_NONE, "artist": "A2O Lite", "title": "Unfindable"}}),
    encoding="utf-8")
check("AR-74 an index left behind by the version that remembered `no cover` answers is not believed: the recording is one this machine has never heard of, the folder still reads as no covers cached, and clearing it removes no pictures while forgetting the stale answer all the same",
      ArtworkCache(folder=remembered_only).state(UNFINDABLE) is None
      and artwork_mod.cache_report(remembered_only) == (0, 0)
      and artwork_mod.clear_cache(remembered_only) == (0, 0, "")
      and ArtworkCache(folder=remembered_only).state(UNFINDABLE) is None
      and not (remembered_only / "index.json").exists(),
      (artwork_mod.cache_report(remembered_only),
       sorted(p.name for p in remembered_only.iterdir())))

purged = FIX / "cache-none-purged"
purged.mkdir(parents=True, exist_ok=True)
(purged / "index.json").write_text(json.dumps({UNFINDABLE: {"state": OUTCOME_NONE}}),
                                   encoding="utf-8")
purged_cache = ArtworkCache(folder=purged)
purged_cache.remember_found(cover_key("A2O Lite", "Snowdrop"),
                            Art(data=JPEG_TWO, mime="image/jpeg"),
                            ArtworkQuery("A2O Lite", "Snowdrop"))
written = json.loads((purged / "index.json").read_text(encoding="utf-8"))
snowdrop = cover_key("A2O Lite", "Snowdrop")
check("AR-74b and the stale `no` is written out of the file the moment a cover is kept, so the index on disk ends up holding covers and nothing else",
      list(written) == [snowdrop] and written[snowdrop]["state"] == OUTCOME_FOUND,
      sorted(written))

# ------------------------------------------------------------------------------------------
# The album name that arrives with the cover. A storefront answers a search with the record a recording
# sits on, and names that record in the same row it hands the cover address over in - `collectionName`
# from Apple, `album.title` from Deezer - so the name is already sitting in the bytes this program pays
# for. Two rules keep the use of it honest, and both are checked below against real files: the name is
# only ever taken from an answer that had to arrive anyway, never from an ask of its own; and a file
# that already names an album is not told what its album is called, because that name may be the
# person's own and this one is a storefront's guess about which record a recording was released on.
# ------------------------------------------------------------------------------------------
from mutagen.easyid3 import EasyID3                              # noqa: E402  (a tag of his own)
from yt_msd.audio.tags import read_album_tag, write_album_tag    # noqa: E402

APPLE_ALBUM_BODY = {"results": [{"artistName": "Adele", "trackName": "Rolling in the Deep",
                                 "collectionName": "21",
                                 "artworkUrl100": "https://is1-ssl.mzstatic.com/x/100x100bb.jpg"}]}
DEEZER_ALBUM_BODY = {"data": [{"title": "Rolling in the Deep", "artist": {"name": "Adele"},
                               "album": {"cover_big": "https://e/big.jpg", "title": "21"}}]}
check("AR-75 the album a storefront names beside its cover address is kept off both answers, and an answer that names none keeps nothing rather than making one up",
      [hit.album for hit in AppleSource().hits_of(json.dumps(APPLE_ALBUM_BODY))] == ["21"]
      and [hit.album for hit in AppleSource().hits_of(json.dumps(APPLE_BODY))] == [""]
      and [hit.album for hit in DeezerSource().hits_of(json.dumps(DEEZER_ALBUM_BODY))] == ["21"]
      and [hit.album for hit in DeezerSource().hits_of(json.dumps(DEEZER_ONE))] == [""],
      ([hit.album for hit in AppleSource().hits_of(json.dumps(APPLE_ALBUM_BODY))],
       [hit.album for hit in DeezerSource().hits_of(json.dumps(DEEZER_ALBUM_BODY))]))

# The two containers, and the one this program does not tag. The `.wav` is not really a wav: a name that
# cannot be tagged is refused before anything is opened, which is the whole of what that half checks.
pair_folder = FIX / "tagpair"
pair_folder.mkdir(parents=True, exist_ok=True)
pair_mp3 = tagged("tagpair/pair.mp3", ".mp3", "Adele", "Rolling in the Deep")
pair_m4a = tagged("tagpair/pair.m4a", ".m4a", "Adele", "Rolling in the Deep")
no_header = audio("tagpair/no header.mp3", ".mp3")     # a file with no tag block at all
(pair_folder / "notes.wav").write_bytes(b"not a tag container")
check("AR-75b an album name goes into the two containers this program can tag and comes back out of them - including the mp3 that had no tag block to put it in - and a kind of file that has nowhere for one is refused out loud",
      write_album_tag(pair_mp3, "21")[0] is True and read_album_tag(pair_mp3) == "21"
      and write_album_tag(pair_m4a, "21")[0] is True and read_album_tag(pair_m4a) == "21"
      and write_album_tag(no_header, "21")[0] is True and read_album_tag(no_header) == "21"
      and write_album_tag(pair_folder / "notes.wav", "21")[0] is False
      and read_album_tag(pair_folder / "notes.wav") == "",
      (write_album_tag(pair_mp3, "21"), write_album_tag(pair_m4a, "21"),
       write_album_tag(no_header, "21"), write_album_tag(pair_folder / "notes.wav", "21")))

albums_folder = FIX / "albums"
albums_folder.mkdir(parents=True, exist_ok=True)
wants_album = tagged("albums/wants.mp3", ".mp3", "Adele", "Rolling in the Deep")
his_album = tagged("albums/his.mp3", ".mp3", "Adele", "Rolling in the Deep")
write_album_tag(his_album, "25")      # a name of his own, put there before this pass ever ran
albums_web = FakeWeb([("itunes.apple.com/search",
                       CoverAnswer(200, json.dumps(APPLE_ALBUM_BODY).encode("utf-8"))),
                      ("600x600bb.jpg", CoverAnswer(200, JPEG_ONE))])
albums_cache = ArtworkCache(folder=FIX / "cache-albums")
albums_lines = []
albums_counts = run_art_pass(albums_folder, cache=albums_cache, say=albums_lines.append,
                             fetch=albums_web.fetch, sleep=albums_web.sleep,
                             clock=albums_web.clock)
check("AR-76 a file with no album of its own is given the name of the record its cover came off, and a file that names one keeps the name it says - while the cover goes into both",
      read_album_tag(wants_album) == "21" and read_album_tag(his_album) == "25"
      and read_art(wants_album) is not None and read_art(his_album) is not None
      and albums_counts["added"] == 2 and albums_counts["albums"] == 1
      and read_album_tag(wants_album) != read_album_tag(his_album),
      (read_album_tag(wants_album), read_album_tag(his_album), albums_counts))
check("AR-77 and the name cost nothing: one search and one picture, which is every ask a cover-only run would have made, and nothing behind them",
      asks_of(albums_web, "itunes.apple.com/search") == 1
      and asks_of(albums_web, "mzstatic.com") == 1
      and asks_of(albums_web, "api.deezer.com") == 0
      and albums_cache.album(cover_key("Adele", "Rolling in the Deep")) == "21",
      (albums_web.urls, asks_of(albums_web, "itunes.apple.com/search"),
       albums_cache.album(cover_key("Adele", "Rolling in the Deep"))))
check("AR-77b the summary counts the names as names rather than quietly folding them into the covers it wrote alongside them",
      art_summary_line(albums_counts) == "Album art: 2 added, 1 given an album name",
      art_summary_line(albums_counts))

# ------------------------------------------------------------------------ the box that leaves the names out
# A storefront names the record a cover came off in the same bytes it hands the cover address over in, and
# that name is a guess about a release rather than a fact about this person's library: deluxe editions,
# soundtracks, and singles tagged with the album they were promoted off. So the name is a Settings box
# (`album_art_names`, and `--art-names` at a terminal) and not a rule. Off, the pass writes pictures, opens
# no tag, and says so before it starts - while the name itself stays in the cache, because it cost nothing
# to keep and the box can come back on.
nonames_folder = FIX / "nonames"
nonames_folder.mkdir(parents=True, exist_ok=True)
blank_file = tagged("nonames/blank.mp3", ".mp3", "Adele", "Rolling in the Deep")
owns_file = tagged("nonames/owns.mp3", ".mp3", "Adele", "Rolling in the Deep")
write_album_tag(owns_file, "25")      # a name of his own, before this pass ever ran
nonames_web = FakeWeb([("itunes.apple.com/search",
                        CoverAnswer(200, json.dumps(APPLE_ALBUM_BODY).encode("utf-8"))),
                       ("600x600bb.jpg", CoverAnswer(200, JPEG_ONE))])
nonames_cache = ArtworkCache(folder=FIX / "cache-nonames")
nonames_lines = []
nonames_counts = run_art_pass(nonames_folder, cache=nonames_cache, say=nonames_lines.append,
                              album_names=False, fetch=nonames_web.fetch, sleep=nonames_web.sleep,
                              clock=nonames_web.clock)
check("AR-98 the box off gives both files their cover and opens neither of their tags: the file with no album of its own stays without one, the file that names one keeps it, the summary counts no names, and the run says out loud that it is writing pictures only",
      read_art(blank_file) is not None and read_art(owns_file).data == JPEG_ONE
      and read_album_tag(blank_file) == "" and read_album_tag(owns_file) == "25"
      and nonames_counts["added"] == 2 and nonames_counts["albums"] == 0
      and art_summary_line(nonames_counts) == "Album art: 2 added"
      and any("Album names: not written" in line for line in nonames_lines)
      and not any('album "' in line or "album not written" in line for line in nonames_lines)
      and read_art(blank_file).data == JPEG_ONE
      and asks_of(nonames_web, "itunes.apple.com/search") == 1
      and asks_of(nonames_web, "mzstatic.com") == 1,
      (read_album_tag(blank_file), read_album_tag(owns_file), nonames_counts, nonames_lines))
check("AR-98b and the name the storefront gave is kept anyway: nothing about this run was spent asking twice, and a box turned back on has the record's name waiting in the cache rather than lost",
      nonames_cache.album(cover_key("Adele", "Rolling in the Deep")) == "21"
      and nonames_cache.state(cover_key("Adele", "Rolling in the Deep")) == OUTCOME_FOUND
      and asks_of(nonames_web, "api.deezer.com") == 0,
      (nonames_cache.album(cover_key("Adele", "Rolling in the Deep")),
       nonames_cache.state(cover_key("Adele", "Rolling in the Deep"))))


class AlbumChain(FakeChain):
    """The pass's own seam, with the one thing `FakeChain` never had to carry: an answer that names the
    record its cover came off, which is what `chain.matched` holds once a real storefront has answered."""

    def cover_for(self, query):
        data = FakeChain.cover_for(self, query)
        self.matched = (ArtworkHit(query.artist, query.title, "https://e/big.jpg", "21")
                        if self.outcome == OUTCOME_FOUND else None)
        return data


# ------------------------------------------------------------------------------------------
# `-sub`: one decision about the folder, made once and carried through every pass, rather than one per
# pass. Two files a folder apart, both of them a recording this machine already has a cover for.
# ------------------------------------------------------------------------------------------
sub_folder = FIX / "subfolders"
(sub_folder / "Christian").mkdir(parents=True, exist_ok=True)
top_file = tagged("subfolders/top.mp3", ".mp3", "Adele", "Rolling in the Deep")
deep_file = tagged("subfolders/Christian/deep.mp3", ".mp3", "Adele", "Rolling in the Deep")
sub_cache = ArtworkCache(folder=FIX / "cache-subfolders")
shallow_chain = AlbumChain({"Rolling in the Deep": OUTCOME_FOUND})
shallow_lines = []
shallow_counts = run_art_pass(sub_folder, chain=shallow_chain, cache=sub_cache,
                              say=shallow_lines.append)
deep_was_alone = read_art(deep_file)      # taken now: the run below is the thing that changes it
deep_chain = AlbumChain()
deep_lines = []
deep_counts = run_art_pass(sub_folder, chain=deep_chain, cache=sub_cache, say=deep_lines.append,
                           include_subfolders=True)
check("AR-78 without -sub the pass sees the folder it was handed and nothing under it, and says so by naming only the file that is actually in it",
      shallow_counts["added"] == 1 and deep_was_alone is None
      and not any("deep.mp3" in line for line in shallow_lines),
      (shallow_counts, shallow_lines))
check("AR-79 with -sub the file in the folder below is found, covered from the cover this machine already keeps, named by the album that came with it, and reported by where it lives rather than by its name alone",
      deep_counts["from_cache"] == 1 and deep_counts["added"] == 1 and deep_counts["albums"] == 1
      and deep_chain.calls == [] and read_art(deep_file) is not None
      and read_album_tag(deep_file) == "21"
      and any("Christian" in line and "deep.mp3" in line for line in deep_lines),
      (deep_counts, deep_chain.calls, read_album_tag(deep_file), deep_lines))

# ------------------------------------------------------------------------------------------
# `-redoart`, which asks for two of this pass's own rules back at once: the rule about a file that
# already carries a picture, and the rule about a recording this machine already went and asked about.
# Both are checked breaking together, because a redo that quietly kept either one is a redo that did
# nothing - which is exactly the complaint this flag exists to answer.
# ------------------------------------------------------------------------------------------
redo_folder = FIX / "redo"
redo_folder.mkdir(parents=True, exist_ok=True)
redo_file = tagged("redo/one.mp3", ".mp3", "Adele", "Rolling in the Deep")
redo_cache = ArtworkCache(folder=FIX / "cache-redo")
first_web = FakeWeb([("itunes.apple.com/search",
                      CoverAnswer(200, json.dumps(APPLE_ALBUM_BODY).encode("utf-8"))),
                     ("600x600bb.jpg", CoverAnswer(200, JPEG_ONE))])
run_art_pass(redo_folder, cache=redo_cache, say=lambda line: None, fetch=first_web.fetch,
             sleep=first_web.sleep, clock=first_web.clock)
check("AR-79b a second run over a folder nobody has changed asks nothing, writes nothing and says the file already had it - which is the pair of rules -redoart exists to break",
      read_art(redo_file).data == JPEG_ONE and read_album_tag(redo_file) == "21"
      and run_art_pass(redo_folder, chain=AlbumChain(), cache=redo_cache,
                       say=lambda line: None) == dict({key: 0 for key in ART_COUNT_KEYS}, had_it=1),
      (repr(read_art(redo_file))[:60], read_album_tag(redo_file)))
second_web = FakeWeb([("itunes.apple.com/search",
                       CoverAnswer(200, json.dumps({"results": [{
                           "artistName": "Adele", "trackName": "Rolling in the Deep",
                           "collectionName": "30",
                           "artworkUrl100": "https://is1-ssl.mzstatic.com/x/100x100bb.jpg"}]}
                       ).encode("utf-8"))),
                      ("600x600bb.jpg", CoverAnswer(200, JPEG_TWO))])
redo_counts = run_art_pass(redo_folder, cache=redo_cache, say=lambda line: None, redo=True,
                           fetch=second_web.fetch, sleep=second_web.sleep, clock=second_web.clock)
check("AR-80 -redoart opens the file that already has a picture, asks the storefront again instead of reading the last run's answer, and puts the picture it is told about where the old one was",
      read_art(redo_file).data == JPEG_TWO and redo_counts["replaced"] == 1
      and redo_counts["added"] == 0 and redo_counts["had_it"] == 0
      and asks_of(second_web, "itunes.apple.com/search") == 1
      and asks_of(second_web, "mzstatic.com") == 1
      and art_summary_line(redo_counts) == "Album art: 1 replaced",
      (repr(read_art(redo_file))[:60], redo_counts, asks_of(second_web, "itunes.apple.com/search"),
       art_summary_line(redo_counts)))
check("AR-80b and a redo is the cover half of the answer only: the album name the first run gave the file is still the name the file carries, whatever the record behind this second cover was called",
      read_album_tag(redo_file) == "21" and redo_counts["albums"] == 0
      and redo_cache.album(cover_key("Adele", "Rolling in the Deep")) == "30",
      (read_album_tag(redo_file), redo_counts["albums"],
       redo_cache.album(cover_key("Adele", "Rolling in the Deep"))))
gone_web = FakeWeb([("itunes.apple.com/search", CoverAnswer(404)),
                    ("api.deezer.com/search", CoverAnswer(404))])
gone_counts = run_art_pass(redo_folder, cache=redo_cache, say=lambda line: None, redo=True,
                           fetch=gone_web.fetch, sleep=gone_web.sleep, clock=gone_web.clock)
check("AR-81 a redo that turns up with nothing leaves the picture that is in the file exactly where it was, and reports the file as looked for rather than as lost",
      read_art(redo_file).data == JPEG_TWO and gone_counts["replaced"] == 0
      and gone_counts["added"] == 0 and gone_counts["failed"] == 0
      and gone_counts["not_found"] == 1,
      (repr(read_art(redo_file))[:60], gone_counts))

# --------------------------------------------------------------------------------------
# The fourth album-art source, and the answer a storefront is allowed to be held to.
#
# `apple-first` is Settings' answer to a person who wants Apple's picture on his files and Deezer's
# only where Apple has genuinely looked and come up empty - and the whole of it rests on a difference
# the chain used to read as one number. "Apple has no picture of this" and "Apple is not answering me
# about this" both came back as nothing at all, and only one of them is a reason to go asking somebody
# else. Apple's CDN says it is throttling with a 403; a CDN in front of a storefront says it with a
# block page served at 200; a search address says it with a 500. All three now come back as
# `OUTCOME_ERROR` - nothing written into the cache, the file left exactly as it was, the next run asking
# again - and not one of them opens the door to the second storefront.
# --------------------------------------------------------------------------------------

check("AR-82 the album-art source has four settings in the order a person reads them, and a terminal's own spelling of each one is the setting he meant",
      list(constants_mod.ART_SOURCE_MODES) == ["auto", "apple-first", "apple", "deezer"]
      and [mode for mode, _label in constants_mod.ART_SOURCE_CHOICES] == list(constants_mod.ART_SOURCE_MODES)
      and all(mode in constants_mod.ART_SOURCE_PHRASES for mode in constants_mod.ART_SOURCE_MODES)
      and [constants_mod.normalize_art_source(spelling)
           for spelling in ("Apple First", "applefirst", "apple-first", "APPLE_FIRST")]
      == [constants_mod.ART_SOURCE_APPLE_FIRST] * 4
      and constants_mod.normalize_art_source("appleonly") == constants_mod.ART_SOURCE_APPLE
      and constants_mod.normalize_art_source("deezer only") == constants_mod.ART_SOURCE_DEEZER
      and constants_mod.normalize_art_source("musicbrainz") == constants_mod.ART_SOURCE_AUTO,
      repr([constants_mod.normalize_art_source(spelling)
            for spelling in ("Apple First", "appleonly", "deezer only", "musicbrainz")]))

first_web = FakeWeb([APPLE_MISS_ROW, DEEZER_ONE_ROW, DEEZER_COVERS])
first_chain = mode_chain(constants_mod.ART_SOURCE_APPLE_FIRST, first_web)
first_cover = first_chain.cover_for(ArtworkQuery("Adele", "Rolling in the Deep"))
check("AR-83 `apple-first` opens both doors and waits for Apple the way `apple` waits - and Deezer is asked about the one recording Apple really did say it has nothing for",
      [source.name for source in first_chain.sources] == list(ART_SOURCES)
      and first_chain.waits_for_limit is True and first_chain.miss_only == {"deezer"}
      and default_chain().miss_only == set()
      and default_chain(constants_mod.ART_SOURCE_APPLE).miss_only == set()
      and ChainOfSources([AppleSource()], miss_only={"apple"}).miss_only == set()
      and first_cover == JPEG_ONE and first_chain.outcome == OUTCOME_FOUND
      and first_chain.report == "apple=none deezer=found"
      and asks_of(first_web, "itunes.apple.com/search") == 1
      and asks_of(first_web, "api.deezer.com/search") == 1,
      "sources=%r waits=%s held=%r report=%r apple=%d deezer=%d"
      % ([source.name for source in first_chain.sources], first_chain.waits_for_limit,
         first_chain.miss_only, first_chain.report, asks_of(first_web, "itunes.apple.com/search"),
         asks_of(first_web, "api.deezer.com/search")))

held_lifted_web = FakeWebOnce([("itunes.apple.com/search", CoverAnswer(429)),   # the ask that opens the waiting
                               ("itunes.apple.com/search", CoverAnswer(429)),   # the re-ask: still not done
                               APPLE_BODY_ROW, APPLE_COVER_ROW])                # the second re-ask: it lifted
held_lifted = mode_chain(constants_mod.ART_SOURCE_APPLE_FIRST, held_lifted_web)
held_lifted_cover = held_lifted.cover_for(ArtworkQuery("Adele", "Rolling in the Deep"))
check("AR-84 a limit on Apple under `apple-first` is waited out in front of the file exactly as it is under `apple`, and the second door stays shut the whole time the waiting goes on",
      held_lifted_cover == JPEG_ONE and held_lifted.outcome == OUTCOME_FOUND
      and held_lifted.waited == (constants_mod.ART_LIMIT_POLL_SECONDS
                                 + constants_mod.ART_LIMIT_COOL_OFF_SECONDS)
      and held_lifted.reasks == 2
      and held_lifted.report == "apple=rate_limited apple=found"
      and asks_of(held_lifted_web, "api.deezer.com") == 0,
      "slept=%r waited=%s reasks=%s report=%r deezer=%d"
      % (held_lifted_web.slept, held_lifted.waited, held_lifted.reasks, held_lifted.report,
         asks_of(held_lifted_web, "api.deezer.com")))

held_folder = FIX / "held"
held_folder.mkdir(parents=True, exist_ok=True)
for track in range(2):
    tagged("held/h%d.mp3" % track, ".mp3", "Held Set", "Track %d" % track)
held_web = FakeWebOnce([("itunes.apple.com/search", CoverAnswer(403))] * 4
                       + [apple_row("Held Set", "Track 0"), APPLE_COVER_ROW]
                       + [("itunes.apple.com/search", CoverAnswer(403))] * 4
                       + [apple_row("Held Set", "Track 1"), APPLE_COVER_ROW])
held_cache = ArtworkCache(folder=FIX / "cache-held")
held_spoken = []
held_counts = run_art_pass(held_folder, cache=held_cache, say=held_spoken.append,
                           source_mode=constants_mod.ART_SOURCE_APPLE_FIRST,
                           fetch=held_web.fetch, sleep=held_web.sleep, clock=held_web.clock)
held_slept = (alone_round + [alone_rest]) * 2     # the same shipped ladder and rest, spent on a 403
check("AR-85 the 403 Apple's own CDN throttles with is waited out and rested for exactly like a 429, and is never read as a song Apple does not have: Deezer is not asked once through either round, and both files end up with Apple's picture",
      held_counts["added"] == 2 and held_counts["rate_limited"] == 0
      and held_counts["not_found"] == 0 and held_counts["failed"] == 0
      and asks_of(held_web, "itunes.apple.com/search") == 10
      and asks_of(held_web, "api.deezer.com/search") == 0
      and [nap for nap in held_web.slept if nap >= constants_mod.ART_LIMIT_MIN_SECONDS] == held_slept
      and all(held_cache.state(cover_key("Held Set", "Track %d" % track)) == OUTCOME_FOUND
              for track in range(2))
      and sum(1 for line in held_spoken
              if "asking this file again (attempt 2)" in line) == 2
      and "deezer is held back rather than asked in its place" in \
          default_chain(constants_mod.ART_SOURCE_APPLE_FIRST).retry_words
      and art_summary_line(held_counts) == "Album art: 2 added",
      "counts=%r apple=%d deezer=%d slept=%r spoken=%r"
      % (held_counts, asks_of(held_web, "itunes.apple.com/search"),
         asks_of(held_web, "api.deezer.com/search"), held_web.slept, held_spoken[-3:]))

BLOCK_PAGE = b"<!DOCTYPE html><html><head>Request Rate Threshold Exceeded</head></html>"
html_web = FakeWeb([("itunes.apple.com/search", CoverAnswer(200, BLOCK_PAGE)),
                    DEEZER_ONE_ROW, DEEZER_COVERS])
html_chain = mode_chain(constants_mod.ART_SOURCE_APPLE_FIRST, html_web)
check("AR-86 an Apple that answers 200 with a block page has said something about itself and nothing about the song: the lookup is 'no answer from the web', and the storefront behind it stays shut",
      html_chain.cover_for(ArtworkQuery("Adele", "Rolling in the Deep")) is None
      and html_chain.outcome == OUTCOME_ERROR
      and html_chain.report == "apple=error deezer=held"
      and asks_of(html_web, "api.deezer.com/search") == 0,
      "outcome=%s report=%r deezer=%d"
      % (html_chain.outcome, html_chain.report, asks_of(html_web, "api.deezer.com/search")))

page_folder = FIX / "blockpage"
page_folder.mkdir(parents=True, exist_ok=True)
tagged("blockpage/song.mp3", ".mp3", "Adele", "Rolling in the Deep")
page_web = FakeWeb([("itunes.apple.com/search", CoverAnswer(200, BLOCK_PAGE)),
                    DEEZER_ONE_ROW, DEEZER_COVERS])
page_cache = ArtworkCache(folder=FIX / "cache-blockpage")
page_counts = run_art_pass(page_folder, cache=page_cache, say=lambda line: None,
                           source_mode=constants_mod.ART_SOURCE_AUTO, fetch=page_web.fetch,
                           sleep=page_web.sleep, clock=page_web.clock)
check("AR-87 under `auto` that same page still walks on to Deezer - which is the whole difference between the two settings, told in one number - and a cover Deezer really has is remembered as it always was",
      page_counts["added"] == 1 and page_counts["failed"] == 0
      and asks_of(page_web, "api.deezer.com/search") == 1
      and page_cache.state(cover_key("Adele", "Rolling in the Deep")) == OUTCOME_FOUND,
      "counts=%r deezer=%d remembered=%r"
      % (page_counts, asks_of(page_web, "api.deezer.com/search"),
         page_cache.state(cover_key("Adele", "Rolling in the Deep"))))

error_folder = FIX / "servererror"
error_folder.mkdir(parents=True, exist_ok=True)
tagged("servererror/song.mp3", ".mp3", "Adele", "Rolling in the Deep")
error_web = FakeWeb([("itunes.apple.com/search", CoverAnswer(500)),
                     ("api.deezer.com/search", CoverAnswer(502))])
error_cache = ArtworkCache(folder=FIX / "cache-servererror")
error_once = run_art_pass(error_folder, cache=error_cache, say=lambda line: None,
                          fetch=error_web.fetch, sleep=error_web.sleep, clock=error_web.clock)
error_again = run_art_pass(error_folder, cache=error_cache, say=lambda line: None,
                           fetch=error_web.fetch, sleep=error_web.sleep, clock=error_web.clock)
check("AR-88 a 500 off both storefronts is 'no answer from the web' and not a recording with no cover: the file is counted failed, nothing is written down, and the next run asks the same question again",
      error_once["failed"] == 1 and error_once["not_found"] == 0
      and error_again["failed"] == 1 and error_again["not_found"] == 0
      and error_cache.state(cover_key("Adele", "Rolling in the Deep")) is None
      and asks_of(error_web, "itunes.apple.com/search") == 2
      and asks_of(error_web, "api.deezer.com/search") == 2,
      "first=%r second=%r apple=%d deezer=%d"
      % (error_once, error_again, asks_of(error_web, "itunes.apple.com/search"),
         asks_of(error_web, "api.deezer.com/search")))

neither_web = FakeWeb([APPLE_MISS_ROW, DEEZER_NONE_ROW])
neither_chain = mode_chain(constants_mod.ART_SOURCE_APPLE_FIRST, neither_web)
check("AR-89 what Apple has looked for and has not, and Deezer has looked for and has not, is still a real 'no' under `apple-first` - both storefronts asked, and an answer worth remembering",
      neither_chain.cover_for(ArtworkQuery("Adele", "Rolling in the Deep")) is None
      and neither_chain.outcome == OUTCOME_NONE and neither_chain.limited is False
      and neither_chain.report == "apple=none deezer=none"
      and asks_of(neither_web, "itunes.apple.com/search") == 1
      and asks_of(neither_web, "api.deezer.com/search") == 1,
      "outcome=%s limited=%s report=%r" % (neither_chain.outcome, neither_chain.limited,
                                           neither_chain.report))

first_mode_spoken = []
run_art_pass(modes_folder, cache=ArtworkCache(folder=FIX / "cache-modes"),
             say=first_mode_spoken.append, source_mode="Apple First",
             fetch=lambda url, agent: CoverAnswer(404))
check("AR-90 and the pass says the new setting's own words before it asks either storefront, out of a spelling a person would type at a terminal",
      first_mode_spoken[:1] == ["Album art: Apple first, "
                                "Deezer only for what Apple cannot find"],
      repr(first_mode_spoken[:1]))

print()
print("%d/%d checks passed" % (CHECKS - len(FAILS), CHECKS))
if FAILS:
    print("FAILED:")
    for label in FAILS:
        print("  " + label)
    sys.exit(1)
sys.exit(0)


