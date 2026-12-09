# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.sync.transcode).
"""The host's side of a phone's small copy: run ffmpeg, keep the result, say what happened.

A phone mirroring a whole library cannot hold that library at full bitrate - 400 tracks of an hour at
320 kbps is 57 GB of music on a device that holds photos - so a chain can ask for the same recordings
small (`docs/sync-protocol.md` section 2.1). Only the host has ffmpeg, so only the host can do the
conversion, and the answer has to arrive through the same door a normal file arrives through: a
`SENDING` frame naming a size and a checksum, and the bytes of exactly that file behind it.

So the bytes are made before they are announced. The conversion runs into a file under the cache root,
it is hashed and measured like any hosted file, and `host.py` sends it with those numbers. The rule
that makes that safe is the rule this module is built on:

  The cached copy is keyed on the source file's name, its size and its date, plus the profile asked
  for. A source that is re-downloaded, re-normalised, renamed, or converted at a different bitrate
  therefore names a different cache entry, and the copy a phone is being offered is always a conversion
  of the bytes that are in the hosted folder now. A cache keyed on the name alone would answer a phone
  with the conversion of a file that stopped existing, while the host's index named a file whose bytes
  match nothing the client was sent.

The output is named for the source file with the profile in it (`title.mp3` becomes `title-128k.mp3`),
so a phone's folder says in its own name which copy of the recording it is holding. See
`protocol.transcoded_filename`, the one place that shape is written, which the phone uses to decide
what it already has.

The cache is bounded, and by three rules, because a conversion cache that is only ever added to is a
folder of derived audio that grows past the library it was made from: a re-downloaded, re-normalised or
renamed recording names a new entry and leaves the old one behind, and a chain moved from 128k to 96k
names a second shape of every file in the library.

  A phone copy is thrown away when it stops being useful. `clear_phone_copies` is called by the app on
  the way in and on the way out, so a session never serves bytes a previous session made, and
  `sweep_phone_copies` throws away an entry that has been sat untouched for
  `PHONE_COPY_IDLE_SECONDS` - a copy nobody has pulled in half an hour is a copy the phone already
  holds, and the next phone that wants it pays one ffmpeg run.

  An entry is named for the recipe that made it (`recipe_tag`, part of every name `cache_path_for`
  writes), because the *shape* of a copy changes with the recipe and its source does not: the copies
  made before the recording's own cover began being carried into them were the same name, in the same
  profile, under the same source date and size as the ones that carry it. A phone cannot tell those
  two files apart by looking at its own folder - a 96k copy made without a picture and a 96k copy made
  with one are both smaller than the host's file and hashed over bytes the index never named - so the
  host reports `PHONE_COPY_REV` on `AUTH` and a phone re-asks for what it took under an older recipe.
  That re-ask is only worth anything if this host answers it with the new bytes, which is what the
  revision in the name guarantees: an entry made by a recipe this program no longer runs is not the
  file this program would name, and `drop_phone_copies_from_other_recipes` takes those entries off the
  disk on the way in, so a cache folder that outlived an upgrade - a crash before the exit clear, a
  cache pointed at a folder an older yt-msd filled - cannot hand a phone a stale copy again.

What decides an entry's age is its last touch and not its date on disk: `cache_path_for` keys the entry
on the source's date, so a conversion made now of a recording downloaded last month has last month in
its name, and sweeping by date alone would delete a conversion the moment it is made.

What a phone is sent is the recording and its picture. A conversion is told `-vn` - a phone wants the
audio and nothing else - and an attached cover is a stream to ffmpeg, so `-vn` would otherwise drop the
person's own cover on the floor and leave the phone to ask a web service for the picture the file it
already holds used to carry. `_carry_art` lifts the picture across by hand, which is why the size and the
checksum announced for a small copy describe a file with its cover in it. See the function for the detail.

Qt-free and LAN-free like the rest of `yt_msd.sync`. Nothing here knows about chains, which profile a
chain prefers, or windows; `host.py` decides when to ask for a copy, and this makes one.
"""
import shutil
import subprocess
import tempfile
import threading
import time
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path
from typing import Callable, Dict, List, Optional, Set, Tuple

from yt_msd.subproc import _hidden_window_kwargs
from yt_msd.sync import protocol
from yt_msd.sync.transfer import compute_file_sha256

# Where the conversions are kept. `set_phone_copy_root` is what a program that keeps its own folders -
# the app, a probe, a test - names; a default under the system temp folder is what a host with no such
# program running falls back on.
_DEFAULT_ROOT = Path(tempfile.gettempdir()) / "yt-msd-phone-copies"
_ROOT = _DEFAULT_ROOT

# How long a conversion may sit untouched before it is thrown away. Half an hour is the phone's own
# rhythm, not a number out of the air: a phone that has pulled a file has the file, a phone that is
# working through a library is pulling one every couple of seconds, and an entry nobody has asked for
# in thirty minutes is an entry the phone already holds. Re-making one costs one ffmpeg run.
PHONE_COPY_IDLE_SECONDS = 1800.0

# The extensions a cache entry can be written with: the published conversion and the half-written file
# it is renamed from. `clear_phone_copies` and `sweep_phone_copies` sweep both, so an interrupted
# conversion cannot outlive the session that started it.
_CACHE_SUFFIXES = (".mp3", ".part")


# The tag that says which conversion recipe an entry was made by, written into every cache name by
# `recipe_tag` and read back by `entry_recipe`. `r2`, for the recipe that carries a recording's own
# cover into its small copy; the entries written before this tag existed name no recipe at all.
RECIPE_TAG_PREFIX = "r"

# How many threads ffmpeg is asked for per conversion, and how many conversions may run at once. Both
# come from the host's `normalization_threads` (the same Settings value the normalizer uses) - but neither
# of them is that number outright: see the two caps below, which is what the Settings count is allowed to
# become. A host with 8 threads has 8 cores to convert with, and a phone pulling 200 files at 128k should
# not be waiting 18 seconds per file when 4 conversions can run at once.
_THREADS: int = 1

# How many threads one conversion may ask ffmpeg for, and how many conversions a prefetch may run at
# once - and neither of them is `_THREADS`, which is what both were until 9 Dec 2026 and what made a
# phone's first small-copy ask fail on this program's own machine.
#
# The number in Settings counts *jobs* a person is willing to have in flight at once - thirty
# downloads, thirty normalizations - and on the machine this was measured on it is `30`. Read as
# `ffmpeg -threads 30` it buys nothing at all: libmp3lame is a serial encoder, so thirty threads are
# thirty times the thread bookkeeping and no extra speed. Read as the number of prefetch workers it is
# worse than nothing: thirty ffmpeg processes converting one library at once is a machine that spends
# its whole day converting, and the recording a phone is waiting for at the back of that queue is
# announced long after the phone has given up on it.
#
# So a conversion asks for a handful of threads and a prefetch is allowed a handful of lanes, however
# big the job count in Settings is. Both caps live here rather than in `host.py` because a conversion is
# this module's business, and a probe that sets thirty threads is testing this module.
FFMPEG_THREADS_CAP = 4
PREFETCH_LANES = 3

# One lock over the cache's own bookkeeping - the publish, and the sweeps that walk the folder. It is
# deliberately NOT held while a conversion runs, and that is the whole point of this paragraph.
#
# It used to be. The first version of this module reasoned that two chains pointing at one hosted file
# must not read a half-written conversion, so `phone_copy` took the lock, converted inside it, renamed,
# and let go - which is true, and which quietly made the whole cache the width of one ffmpeg run. Every
# phone asking for a second recording waited for the first recording's conversion to finish, and a
# prefetch of a library - which converts hundreds of files - put a phone's own ask at the back of a
# queue of hundreds of conversions. `host.py` starts that prefetch on the first small-copy ask of every
# connection, so a phone that connects, asks, gives up after twelve seconds and reconnects adds another
# whole-library prefetch to the queue it is waiting behind, and the machine never catches up with itself.
#
# What actually has to be atomic is the publish: a rename is atomic on one volume, so an asker either
# sees no entry or sees the finished one, and the lock covers the rename and the sweeps. Two askers of
# the *same* recording are settled by `_IN_FLIGHT` below, so the second waits for the copy instead of
# writing a second copy of it under one name. Two askers of *different* recordings convert at the same
# moment, which is what the pool was always for.
_CACHE_LOCK = threading.Lock()

# Which recording is being converted right now, and the event its waiters sleep on. Guarded by a lock
# of its own rather than by `_CACHE_LOCK`, because the sweeps take `_CACHE_LOCK` and must be able to
# ask this question - and answer it with "leave that `.part` alone, ffmpeg is in it" - while a
# conversion is running.
_WAIT_LOCK = threading.Lock()
_IN_FLIGHT: "Dict[Path, threading.Event]" = {}

# How long an asker waits for somebody else's conversion of the same recording before calling it lost:
# the conversion's own ceiling, plus the publish and a phone's patience.
_ASKER_GRACE_SECONDS = 30.0

# When each cache entry was last asked for. The table is the point of `last_touch_for`: an entry's
# date on disk is the date of the recording it was made from, which says nothing about whether
# anybody is using it.
#
# Written and read without the cache lock, on purpose. `_note_use` runs on the cache-hit path of
# `phone_copy`, on the publish path of `_finish`, and on the path that waits for somebody else's
# conversion - and none of them may be holding the cache lock while they do it, because that lock is
# what the sweeps walk the folder under. A dict item assignment and a `dict.get` are each one CPython
# bytecode, so they cannot interleave into a torn value; the worst a sweep can do with a touch racing it
# is notice an entry one round later.
_LAST_USE = {}


def phone_copy_root() -> Path:
    """Where conversions are kept right now."""
    return _ROOT


def set_phone_copy_root(path) -> Path:
    """Keep conversions under `path`. Returns the folder, created."""
    global _ROOT
    _ROOT = Path(path) if path else _DEFAULT_ROOT
    _ROOT.mkdir(parents=True, exist_ok=True)
    return _ROOT


def _note_use(target) -> float:
    """Say this cache entry was just handed to a phone. Returns the stamp written."""
    stamp = time.time()
    _LAST_USE[Path(target)] = stamp
    return stamp


def last_touch_for(path) -> float:
    """When `path` was last asked for, as a `time.time()` number.

    The later of the touch table and the file's own date. The table is what a cache hit writes and
    what a conversion written now gets for free; the file's date is what an entry has when nobody has
    asked for it this session, and what a `.part` being written by ffmpeg carries as ffmpeg fills it.
    Zero is a file that is not there: a sweep wants an answer for a folder entry that vanished
    mid-sweep, and "oldest possible" is the answer that deletes it.
    """
    path = Path(path)
    try:
        written = path.stat().st_mtime
    except OSError:
        return 0.0
    return max(_LAST_USE.get(path, 0.0), written)


def _entry_parts(name: str) -> Optional[Tuple[str, str, Optional[str], str, str]]:
    """The five parts of a cache entry's own name: the source's stem, the profile, the recipe (or
    `None` for the shape written before the recipe was in the name), the source's date and the
    source's size. `None` when the name is not an entry's name at all.
    """
    stem = name[: -len(".part")] if name.endswith(".part") else name
    if not stem.endswith(".mp3"):
        return None
    body = stem[: -len(".mp3")]
    # The name this module writes now: stem, profile, recipe, source date, source size. A stem that
    # carries hyphens of its own is read from the right, so only the last four are the entry's.
    five = body.rsplit("-", 4)
    if len(five) == 5 and _is_recipe_tag(five[2]):
        source_stem, profile, revision, written, size = five
        if source_stem and profile in protocol.TRANSCODE_PROFILES and written.isdigit() and size.isdigit():
            return source_stem, profile, revision, written, size
    # The name this module wrote before the recipe was part of it - stem, profile, source date,
    # source size. Read as an entry so the sweeps can still take what an older yt-msd left behind;
    # `entry_recipe` answers `None` for these, which is what makes them a different recipe's bytes.
    four = body.rsplit("-", 3)
    if len(four) != 4 or not four[0]:
        return None
    source_stem, profile, written, size = four
    if profile in protocol.TRANSCODE_PROFILES and written.isdigit() and size.isdigit():
        return source_stem, profile, None, written, size
    return None


def _is_recipe_tag(token: str) -> bool:
    """Whether a name's third-from-last part is this module's recipe tag: `r2`, and not `128k`."""
    return (len(token) > len(RECIPE_TAG_PREFIX) and token.startswith(RECIPE_TAG_PREFIX)
            and token[len(RECIPE_TAG_PREFIX):].isdigit())


def entry_recipe(name) -> Optional[int]:
    """Which conversion recipe an entry was made by, and `None` when the name is from before the
    recipe was written into it.

    `None` is an answer and not a shrug: an entry that names no recipe was made by the first recipe
    there ever was - `protocol.LEGACY_PHONE_COPY_REV` - and that is a recipe this program may no
    longer be running.
    """
    parts = _entry_parts(str(name))
    if parts is None:
        return None
    if parts[2] is None:
        return protocol.LEGACY_PHONE_COPY_REV
    return int(parts[2][len(RECIPE_TAG_PREFIX):])


def is_cache_entry(name) -> bool:
    """Say whether a file name in the cache folder is an entry this module wrote.

    Both sweeps ask this before they delete, and it is the one protection a sweep of derived audio
    needs. `cache_path_for` writes a name with five parts at the end - the source's stem, the
    profile, the recipe, the source's date, the source's size - and a file that does not carry them
    is a file this module did not write: a recording a person dropped into the folder, a copy an
    older version of this cache wrote in a shape this one does not use, a file the folder's owner
    keeps for some reason of their own. Deleting those is not what a cache sweep is for, and a name
    test the sweep does not pass is a file that stays where it is.

    Both shapes this module has ever written pass: the four-part name of an older build is still an
    entry this module wrote, and the sweep's whole point is that it can clean up after itself.
    """
    return _entry_parts(str(name)) is not None


def set_threads(n: int) -> int:
    """How many threads ffmpeg uses per conversion and how many run in parallel.

    Read from `MainApp.normalization_threads` — the same Settings value the normalizer uses — so the
    host converts phone copies at the parallelism the person already chose for audio processing.
    Returns the value set (bounded to 1..64).
    """
    global _THREADS
    _THREADS = max(1, min(64, int(n)))
    return _THREADS


def get_threads() -> int:
    """The thread count in use right now."""
    return _THREADS


def ffmpeg_path() -> Optional[str]:
    """The ffmpeg this host can run, or None when it cannot convert at all.

    The lookup is the one the audio side of the program uses - `get_ffmpeg_exe_path`: an `ffmpeg.exe`
    sitting in the program's own folder, then the one on PATH, then `ffmpeg` - asked lazily so this
    module costs nothing on a machine that is never asked for a small copy. The audio module is
    imported inside the function for the same reason, and because it pulls in more of the program than
    a sync host needs.
    """
    try:
        from yt_msd.audio.audio_processing import get_ffmpeg_exe_path
        found = get_ffmpeg_exe_path()
    except Exception:
        found = shutil.which("ffmpeg")
    return found


def recipe_tag(revision: Optional[int] = None) -> str:
    """The part of a cache entry's name that says which recipe made it: `r2`.

    One place writes it, and `entry_recipe` is the one place that reads it back, so a recipe change
    cannot leave half the names in the folder speaking the old shape.
    """
    return "%s%d" % (RECIPE_TAG_PREFIX, int(protocol.PHONE_COPY_REV if revision is None else revision))


def cache_path_for(source, profile: str, root=None) -> Path:
    """The cache entry holding `source` converted to `profile`, under `root` (the default root when
    none is named).

    Name, profile, recipe, size and date, exactly as the header says. A source that has not changed
    names the entry it already has; a source that has changed cannot name it - and neither can the
    recipe this program converts by, which is what the revision in the middle of the name is for.
    """
    source = Path(source)
    stat = source.stat()
    stamp = f"{int(stat.st_mtime)}-{stat.st_size}"
    tag = protocol.normalize_pull_profile(profile)
    return (Path(root) if root else _ROOT) / f"{source.stem}-{tag}-{recipe_tag()}-{stamp}.mp3"


def _conversion_command(ffmpeg: str, source: Path, profile: str, sink: Path) -> list:
    """The ffmpeg line that makes one phone copy.

    `-vn` because hosted audio travels in containers that carry pictures (`.m4a`, `.mp4`, `.webm` from
    yt-dlp) and a phone wants the audio and nothing else; `-c:a libmp3lame -b:a 128k` because MP3 is
    what every Android release this app has ever decoded; `-y` because the sink is a file this function
    made and is on its second attempt if it is not empty; and `-threads N` capped at
    `FFMPEG_THREADS_CAP` - libmp3lame encodes serially, so asking it for the thirty threads a person
    has allowed for downloads buys thread bookkeeping and no speed, and the parallelism a phone pull
    wants comes from converting several recordings at once rather than one recording in thirty pieces.
    """
    threads = str(max(1, min(FFMPEG_THREADS_CAP, _THREADS)))
    return [ffmpeg, "-v", "error", "-nostdin", "-y", "-threads", threads,
            "-i", str(source),
            "-vn", "-c:a", "libmp3lame", "-b:a", protocol.transcode_bitrate_for(profile),
            "-f", "mp3", str(sink)]


def _carry_art(source: Path, sink: Path) -> None:
    """Put the picture the source recording carries into a finished conversion, before it is published.

    `-vn` is in the conversion command for a good reason - a phone wants the audio of a recording and
    nothing else - and it has a consequence the phone cannot see its way around. A cover travels as a
    stream, so `-vn` drops the person's own cover along with any video: a 96k copy of a file that carries
    a picture arrives on a phone carrying none, and the phone then does the only thing left to it - it
    asks a storefront for the picture the file on the PC already had, on every play of every file in the
    chain, over the phone's radio.

    So the picture is lifted across by hand, out of the source and into the sink, with the program's own
    reader and writer for the job (`read_art` / `write_art` in `yt_msd.audio.artwork` - the same pair the
    album-art pass uses, so a picture this program can write into a library file is a picture it can write
    into a conversion). The bytes go across unchanged: no resampling, no re-encoding, no opinion. And it
    happens to the `.part`, before the rename that publishes the entry, because the size and the checksum
    the host announces are computed from the published file - a picture added afterwards would be a file
    the phone checks and refuses.

    Nothing here is worth failing a sync over. A source with no picture, a picture the writer will not
    take, a file the reader cannot open and a machine with no mutagen all mean the same thing to the
    person holding the phone: the recording arrived, in the shape they asked for, without its cover - which
    is exactly what every phone got before this function existed. So nothing raises into the caller, and a
    failure is written to the log rather than said out loud, because a chain of four hundred conversions is
    not four hundred lines on a sync's status.
    """
    # Imported here and not at the top of the file: `yt_msd.sync` is the half of the program that knows
    # nothing about audio and does not need mutagen to answer a `HELLO`, and a host that is never asked for
    # a small copy should never pay for the library.
    try:
        from yt_msd.audio.artwork import read_art, write_mp3_picture
        from yt_msd.util import trace
    except Exception:
        return
    try:
        art = read_art(source)
        if art is None or not art.data:
            return
        # The MP3 writer and not `write_art`, because a sink is named `song-96k-....mp3.part` until it is
        # published and `write_art` decides what a file is from its suffix. Every conversion this module
        # makes is an MP3, so it is named here rather than guessed from a name that is half-written.
        done, why = write_mp3_picture(sink, art)
        if not done:
            trace.note("phone-copy art: %s kept no cover of %s: %s" % (sink.name, source.name, why))
    except Exception as problem:
        trace.note("phone-copy art: %s could not take a cover from %s: %s"
                   % (sink.name, source.name, problem))

# How long a conversion is allowed to take. Measured on 2026-11-29 with the ffmpeg 8.0.1 this machine
# has: libmp3lame at 128k runs at roughly 200x realtime (106 seconds of audio in 0.6 seconds), so an
# hour-long recording takes about 18 seconds and the 200-file fixture converts in a few seconds. Ten
# minutes is that measured number with room for a slow drive, a spinning disk, and a machine doing
# something else; a conversion that outlives it is a hung ffmpeg, and a phone waiting on a hung ffmpeg
# is a sync that never answers.
#
# A phone is not left waiting this long in the dark: the client's own wait for a small copy is
# `Protocol.COPY_ANSWER_TIMEOUT_MS`, which is long enough for an hour-long recording and short enough to
# notice a machine that has stopped.
CONVERT_TIMEOUT_SECONDS = 600.0

def _copy_is_ready(target: Path) -> bool:
    """Is there a finished conversion sitting at `target` right now?

    Asked without the cache lock, and safe to ask that way: the only way an entry appears at a name is
    `os.replace` of a finished `.part` onto it, and a rename within one folder is atomic. A caller
    therefore sees either no entry or a whole one.
    """
    try:
        return target.is_file() and target.stat().st_size > 0
    except OSError:
        return False


def _conversions_in_flight() -> "Set[Path]":
    """The names a conversion owns right now: the entry it means to publish, and the `.part` ffmpeg is
    writing into it.

    The three sweeps ask this before they delete anything. Without it a `clear_phone_copies` - the one
    the app runs on the way in, and the one it runs on the way out - is a program deleting a file out
    from under a running ffmpeg, which turns a conversion one second from finishing into a refusal a
    phone has to read.
    """
    with _WAIT_LOCK:
        owned: "Set[Path]" = set()
        for target in _IN_FLIGHT:
            owned.add(target)
            owned.add(target.with_name(target.name + ".part"))
        return owned


def _claim(target: Path) -> Optional[threading.Event]:
    """Say this thread is about to convert `target`, and answer what it has to wait for instead.

    `None` when this thread is the first to ask and may go and run ffmpeg. Otherwise the caller is the
    second asker of one recording - two chains pointing at one hosted file is the ordinary case - and
    gets the first one's event: waiting for a conversion that is running is both cheaper than running a
    second copy of it and the only way two writers do not land on one `.part`.
    """
    with _WAIT_LOCK:
        running = _IN_FLIGHT.get(target)
        if running is not None:
            return running
        _IN_FLIGHT[target] = threading.Event()
        return None


def _finish(target: Path, sink: Path, made: bool) -> None:
    """Publish a finished conversion, or take the failed one off the disk, and wake whoever waited on it.

    The rename is the publish, and it is the only part of a conversion the cache lock still covers - one
    `os.replace`, and every reader of the cache sees the entry or sees its absence. Waiters are woken
    once the entry is on disk and out of `_IN_FLIGHT`, so the first thing a woken asker does is find a
    finished file rather than a name still owned by somebody else's ffmpeg.
    """
    if made:
        with _CACHE_LOCK:
            sink.replace(target)
        _note_use(target)
    else:
        try:
            sink.unlink(missing_ok=True)
        except OSError:
            pass
    with _WAIT_LOCK:
        waiting = _IN_FLIGHT.pop(target, None)
    if waiting is not None:
        waiting.set()


def _ffmpeg_refusal(finished) -> str:
    """The last line ffmpeg had to say about refusing a conversion, in the words it said it."""
    detail = ""
    try:
        detail = (finished.stderr or b"").decode(errors="ignore").strip().splitlines()[-1:]
        detail = detail[0] if detail else ""
    except Exception:
        detail = ""
    return detail


def _run_conversion(ffmpeg: str, source: Path, profile: str, sink: Path):
    """One ffmpeg run, and nothing else: no lock, no cache, no opinion about who asked for it.

    `_hidden_window_kwargs` because a host is a windowed program and ffmpeg is a console one: without it
    a chain of small copies flashes a black window once per file, on the machine of the person whose
    phone is asking for them. The same kwargs every other ffmpeg, yt-dlp and probe call in this package
    passes uses - see `yt_msd.subproc`.
    """
    return subprocess.run(_conversion_command(ffmpeg, source, profile, sink),
                          stdout=subprocess.DEVNULL, stderr=subprocess.PIPE,
                          timeout=CONVERT_TIMEOUT_SECONDS,
                          **_hidden_window_kwargs())


def _make_copy(ffmpeg: str, source: Path, profile: str) -> Tuple[Optional[Path], str]:
    """Convert `source` to `profile`, publish it, and hand back the file - or why there is none.

    Runs with no cache lock held, from the first byte of ffmpeg to the rename that publishes the result.
    That is the fix for a phone that could not get a chain onto it: a conversion used to hold the one
    lock every other conversion, every cache hit and every prefetch worker in the process queued on, so
    a phone asking for the second recording of a chain waited out the first recording's ffmpeg - and
    behind a whole-library prefetch, for hundreds of ffmpegs. Two recordings convert at the same moment
    now, which is what the host's pool was always for, and the asker of a recording somebody else has
    already started waits on that one conversion rather than on every conversion in the machine.
    """
    target = cache_path_for(source, profile)
    if _copy_is_ready(target):
        _note_use(target)
        return target, ""
    waiting = _claim(target)
    if waiting is not None:
        # Somebody else is making this exact file. Their copy is the copy this caller wants, and the
        # wait is the conversion's own ceiling with room for the publish, so a conversion that was
        # killed by a clear leaves the asker with a reason rather than with a phone that never answers.
        if waiting.wait(CONVERT_TIMEOUT_SECONDS + _ASKER_GRACE_SECONDS) and _copy_is_ready(target):
            _note_use(target)
            return target, ""
        return None, (f"Another conversion of {source.name} to {profile} did not finish. Ask again and "
                      f"this host will make it again")
    sink = target.with_name(target.name + ".part")
    target.parent.mkdir(parents=True, exist_ok=True)
    try:
        finished = _run_conversion(ffmpeg, source, profile, sink)
    except subprocess.TimeoutExpired:
        _finish(target, sink, made=False)
        return None, (f"Converting {source.name} to {profile} took longer than "
                      f"{int(CONVERT_TIMEOUT_SECONDS)} seconds and was stopped")
    except OSError as problem:
        _finish(target, sink, made=False)
        return None, f"ffmpeg could not run: {getattr(problem, 'strerror', None) or problem}"
    if finished.returncode != 0 or not sink.is_file() or sink.stat().st_size == 0:
        detail = _ffmpeg_refusal(finished)
        _finish(target, sink, made=False)
        return None, (f"ffmpeg refused to convert {source.name} to {profile}"
                      + (f": {detail}" if detail else ""))
    # The recording's own cover, into the file about to be published, so a phone is not sent a
    # pictureless copy of a file that had one (see `_carry_art`).
    _carry_art(source, sink)
    _finish(target, sink, made=True)
    return target, ""


def phone_copy(source, profile: str) -> Tuple[Optional[Path], str]:
    """The file to send a phone for `source` at `profile`, and what to say when there is none.

    Returns `(path, "")` when there is a conversion to send - the one made now, or the one the cache
    already holds - and `(None, the reason)` when there is not. A reason travels over the wire to the
    phone, so it names the thing the person holding the phone has to fix.
    """
    source = Path(source)
    profile = protocol.normalize_pull_profile(profile)
    if not profile:
        return None, "No small copy was asked for"
    if source.suffix.lower() != ".mp3":
        # Measured 2026-11-29 on this machine's ffmpeg 8.0.1: MP3 encodes with libmp3lame, and there is
        # no encoder for `.opus` at all (the libopus build answers `opus` output with "The opus encoder
        # is not supported"), so the shape of a copy is fixed at MP3 and the shape it starts from is
        # fixed at MP3 too. Every recording this program writes when its Output format box says mp3 -
        # which is what it says by default - is already an MP3 and needs no conversion to be a phone
        # copy, which is why this is a refusal and not a fallback.
        return None, (f"{source.name} is a {source.suffix.lstrip('.')} file, and a host can only make "
                      f"a small copy of an MP3")
    ffmpeg = ffmpeg_path()
    if not ffmpeg:
        return None, ("This host has no ffmpeg, so it cannot make a small copy. Install ffmpeg, or set "
                      "this chain to the full copy")
    return _make_copy(ffmpeg, source, protocol.normalize_pull_profile(profile))


def clear_phone_copies() -> int:
    """Throw every conversion away, and answer how many went.

    The cache is derived data - every file in it is a conversion of a file that is in a hosted folder,
    and making it again is a ffmpeg run rather than a loss - which is why this is safe to expose, and
    why a probe can call it between checks.

    The app calls it twice per session: on the way in, so the first phone that connects to a started
    yt-msd is served conversions made by that yt-msd and not bytes left by the last one, and on the
    way out, so a person who has watched the cache reach a gigabyte sees it gone when the program
    closes rather than a folder they have to open File Explorer at. `yt_msd.ui.bootstrap` names both
    call sites, and `shutdown_for_exit` runs the exit clear on the thread that is closing the window -
    a daemon thread is killed at the interpreter exit that follows, and the files it had not deleted
    would stay where they are.

    Only the entries this module wrote go (`is_cache_entry`), and never one a conversion is writing into
    right now - `_conversions_in_flight` is asked first so a clear does not pull a `.part` out from under
    an ffmpeg and turn a conversion one second from finishing into a refusal a phone has to read.
    """
    owned = _conversions_in_flight()
    with _CACHE_LOCK:
        gone = 0
        for stray in [p for suffix in _CACHE_SUFFIXES for p in _ROOT.glob("*" + suffix)
                      if is_cache_entry(p.name) and p not in owned]:
            try:
                stray.unlink()
                gone += 1
            except OSError:
                pass
        _LAST_USE.clear()
        return gone


def drop_phone_copies_from_other_recipes(revision: Optional[int] = None) -> int:
    """Throw away the conversions this host's recipe did not make, and answer how many went.

    A cache hit is the answer a phone gets, and a hit is decided by name alone. So the day a copy's
    shape changes without its source changing - the recording's own cover began being carried into
    small copies, and the 96k copy of an untouched recording became a different file under the old
    name - a host that kept its cache folder would go on handing out the older bytes to phones it had
    just told, with `copy_rev`, that its copies were newer. The phone would take the old file, write
    down the new revision beside it, and never ask again: the exact way a person ends up with four
    hundred pictureless copies and a phone fetching a picture for every one of them off the web.

    The name carries the recipe for that reason, and this function is the tidy-up: it runs on the way
    into a session, beside `clear_phone_copies`, so an install that updated over the top of a cache
    folder it left behind loses the entries that folder can no longer mean. Entries are still only
    deleted when their names are ones this module wrote (`is_cache_entry`), which is how a cache
    pointed at a folder a person shares with other things keeps everything it was never told to hold.
    """
    wanted = int(protocol.PHONE_COPY_REV if revision is None else revision)
    owned = _conversions_in_flight()
    with _CACHE_LOCK:
        gone = 0
        for stray in [p for suffix in _CACHE_SUFFIXES for p in _ROOT.glob("*" + suffix)
                      if is_cache_entry(p.name) and p not in owned
                      and entry_recipe(p.name) != wanted]:
            try:
                stray.unlink()
                gone += 1
            except OSError:
                pass
            _LAST_USE.pop(stray, None)
        return gone


def sweep_phone_copies(idle_seconds: float = PHONE_COPY_IDLE_SECONDS) -> int:
    """Throw away the conversions nobody has asked for recently, and answer how many went.

    The rule is the app's, and it is the reason this is not `clear_phone_copies`: a chain syncing on a
    schedule keeps its entries warm, and a chain that has finished with this machine stops touching
    them. An entry last asked for more than `idle_seconds` ago is a copy the phone already holds, so
    the sweep deletes it and the next phone pays one ffmpeg run for it. An entry younger than the
    window is left alone however old its bytes are - `cache_path_for` stamps the *source's* date into
    the name, so a conversion of a recording downloaded last month is fresh the second it is made and
    must survive the sweep that runs a minute later.

    Half-written `.part` files are swept by the same clock, which is what makes this the whole
    lifetime rule: a conversion in flight has a file ffmpeg is writing and a date minutes old, and a
    `.part` left by a conversion that was killed has been sat at the same date for longer than the
    window and goes with it. `idle_seconds` of zero is "everything now", which is a sweep a probe
    asks for; it is not what the app's timer passes.

    The entries this module wrote are the entries it deletes (`is_cache_entry`), whatever their age.
    """
    cutoff = time.time() - max(0.0, float(idle_seconds))
    owned = _conversions_in_flight()
    with _CACHE_LOCK:
        gone = 0
        for stale in [p for suffix in _CACHE_SUFFIXES for p in _ROOT.glob("*" + suffix)
                      if is_cache_entry(p.name) and p not in owned]:
            if last_touch_for(stale) > cutoff:
                continue
            try:
                stale.unlink()
                gone += 1
            except OSError:
                continue
            _LAST_USE.pop(stale, None)
        return gone


def phone_copy_sha256(path) -> str:
    """The checksum of a conversion, for the `SENDING` frame that announces it."""
    return compute_file_sha256(Path(path))


def prefetch_phone_copies(sources: List[Path], profile: str, lanes: Optional[int] = None,
                          should_stop: Optional[Callable[[], bool]] = None) -> int:
    """Convert the recordings a phone is about to ask for, before it asks, and say how many landed.

    `host.py` starts this on the first small-copy ask of a chain and walks the folder in its own order,
    which is the order a phone walks its index in - so the conversions run ahead of the asks instead of
    under them. Two rules keep that help from becoming the thing that breaks the sync:

      **A handful of lanes, not the thread count from Settings.** A prefetch exists to stay ahead of one
      sequential phone, and three lanes is already further ahead of a pull than anyone can reach. The
      count in Settings on the machine this failed on is `30`, and thirty ffmpegs is a machine that
      spends its whole day converting: the recording a phone is waiting for at the front of its own ask
      is late for it, the phone gives up, reconnects, and starts another thirty.

      **It stops when the caller says so.** A phone whose radio took a nap used to leave a prefetch of
      the rest of a library converting for nobody, and each retry started another. `should_stop` is
      asked before every file, and once it says yes the files that have not started are taken off the
      queue; the ones already inside ffmpeg finish, and their entries are cache the next ask is glad of.

    A `PULL_FILE` arriving mid-prefetch finds a finished conversion or makes its own and waits for
    neither, because `_make_copy` converts with no cache lock held; the asker of a recording the prefetch
    happened to start first waits on that one conversion and nothing else in the machine.
    """
    profile = protocol.normalize_pull_profile(profile)
    if not profile:
        return 0
    ffmpeg = ffmpeg_path()
    if not ffmpeg:
        return 0
    _ROOT.mkdir(parents=True, exist_ok=True)
    stopping = should_stop or (lambda: False)

    def _convert_one(source: Path) -> bool:
        """Convert one file; True if it landed (or was already cached)."""
        if stopping():
            return False
        made, _why = _make_copy(ffmpeg, source, profile)
        return made is not None

    queued = [s for s in sources if s.suffix.lower() == ".mp3"]
    workers = max(1, min(int(lanes) if lanes else PREFETCH_LANES, len(queued)))
    landed = 0
    with ThreadPoolExecutor(max_workers=workers) as pool:
        futures = [pool.submit(_convert_one, s) for s in queued]
        for fut in as_completed(futures):
            try:
                if fut.result():
                    landed += 1
            except Exception:
                pass
            if stopping():
                for pending in futures:
                    pending.cancel()
                break
    return landed

