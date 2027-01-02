# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.sync.transcode).
"""The host's side of a phone's small copy: run ffmpeg, keep the result, say what happened."""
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

# How long a conversion may sit untouched before it is thrown away.
PHONE_COPY_IDLE_SECONDS = 1800.0

# The extensions a cache entry can be written with: the published conversion and the half-written file
# it is renamed from. `clear_phone_copies` and `sweep_phone_copies` sweep both, so an interrupted
# conversion cannot outlive the session that started it.
_CACHE_SUFFIXES = (".mp3", ".part")


# The tag that says which conversion recipe an entry was made by, written into every cache name by
# `recipe_tag` and read back by `entry_recipe`. `r2`, for the recipe that carries a recording's own
# cover into its small copy; the entries written before this tag existed name no recipe at all.
RECIPE_TAG_PREFIX = "r"

# How many threads ffmpeg is asked for per conversion, and how many conversions may run at once.
_THREADS: int = 1

# How many threads one conversion may ask ffmpeg for, and how many conversions a prefetch may run at
# once - and neither of them is `_THREADS`, which is what both were until 9 Dec 2026 and what made a
# phone's first small-copy ask fail on this program's own machine.
FFMPEG_THREADS_CAP = 4
PREFETCH_LANES = 3

# One lock over the cache's own bookkeeping - the publish, and the sweeps that walk the folder. It is
# deliberately NOT held while a conversion runs, and that is the whole point of this paragraph.
_CACHE_LOCK = threading.Lock()

# Which recording is being converted right now, and the event its waiters sleep on.
_WAIT_LOCK = threading.Lock()
_IN_FLIGHT: "Dict[Path, threading.Event]" = {}

# How long an asker waits for somebody else's conversion of the same recording before calling it lost:
# the conversion's own ceiling, plus the publish and a phone's patience.
_ASKER_GRACE_SECONDS = 30.0

# When each cache entry was last asked for. The table is the point of `last_touch_for`: an entry's date
# on disk is the date of the recording it was made from, which says nothing about whether anybody is
# using it.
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
    The later of the touch table and the file's own date.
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
    source's size.
    `None` when the name is not an entry's name at all.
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
    # The name this module wrote before the recipe was part of it - stem, profile, source date, source
    # size. Read as an entry so the sweeps can still take what an older yt-msd left behind;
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
    """Which conversion recipe an entry was made by, and `None` when the name is from before the recipe
    was written into it.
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
    needs.
    """
    return _entry_parts(str(name)) is not None


def set_threads(n: int) -> int:
    """How many threads ffmpeg uses per conversion and how many run in parallel.
    Read from `MainApp.normalization_threads` — the same Settings value the normalizer uses — so the
    host converts phone copies at the parallelism the person already chose for audio processing.
    """
    global _THREADS
    _THREADS = max(1, min(64, int(n)))
    return _THREADS


def get_threads() -> int:
    """The thread count in use right now."""
    return _THREADS


def ffmpeg_path() -> Optional[str]:
    """The ffmpeg this host can run, or None when it cannot convert at all."""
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
    Name, profile, recipe, size and date, exactly as the header says.
    """
    source = Path(source)
    stat = source.stat()
    stamp = f"{int(stat.st_mtime)}-{stat.st_size}"
    tag = protocol.normalize_pull_profile(profile)
    return (Path(root) if root else _ROOT) / f"{source.stem}-{tag}-{recipe_tag()}-{stamp}.mp3"


def _conversion_command(ffmpeg: str, source: Path, profile: str, sink: Path) -> list:
    """The ffmpeg line that makes one phone copy.
    `-vn` because hosted audio travels in containers that carry pictures (`.m4a`, `.mp4`, `.webm`
    from yt-dlp) and a phone wants the audio and nothing else;
    """
    threads = str(max(1, min(FFMPEG_THREADS_CAP, _THREADS)))
    return [ffmpeg, "-v", "error", "-nostdin", "-y", "-threads", threads,
            "-i", str(source),
            "-vn", "-c:a", "libmp3lame", "-b:a", protocol.transcode_bitrate_for(profile),
            "-f", "mp3", str(sink)]


def _carry_art(source: Path, sink: Path) -> None:
    """Put the picture the source recording carries into a finished conversion, before it is published.
    `-vn` is in the conversion command for a good reason - a phone wants the audio of a recording
    and nothing else - and it has a consequence the phone cannot see its way around.
    """
    # Imported here and not at the top of the file: `yt_msd.sync` is the half of the program that knows
    # nothing about audio and does not need mutagen to answer a `HELLO`, and a host that is never asked
    # for a small copy should never pay for the library.
    try:
        from yt_msd.audio.artwork import read_art, write_mp3_picture
        from yt_msd.util import trace
    except Exception:
        return
    try:
        art = read_art(source)
        if art is None or not art.data:
            return
        # The MP3 writer and not `write_art`, because a sink is named `song-96k-....mp3.part` until it
        # is published and `write_art` decides what a file is from its suffix. Every conversion this
        # module makes is an MP3, so it is named here rather than guessed from a name that is
        # half-written.
        done, why = write_mp3_picture(sink, art)
        if not done:
            trace.note("phone-copy art: %s kept no cover of %s: %s" % (sink.name, source.name, why))
    except Exception as problem:
        trace.note("phone-copy art: %s could not take a cover from %s: %s"
                   % (sink.name, source.name, problem))

# How long a conversion is allowed to take. Measured on 2026-11-29 with the ffmpeg 8.0.1 this machine
# has: libmp3lame at 128k runs at roughly 200x realtime (106 seconds of audio in 0.6 seconds), so an
# hour-long recording takes about 18 seconds and the 200-file fixture converts in a few seconds.
CONVERT_TIMEOUT_SECONDS = 600.0

def _copy_is_ready(target: Path) -> bool:
    """Is there a finished conversion sitting at `target` right now? Asked without the cache lock, and
    safe to ask that way: the only way an entry appears at a name is `os.replace` of a finished `.part`
    onto it, and a rename within one folder is atomic.
    """
    try:
        return target.is_file() and target.stat().st_size > 0
    except OSError:
        return False


def _conversions_in_flight() -> "Set[Path]":
    """The names a conversion owns right now: the entry it means to publish, and the `.part` ffmpeg is
    writing into it.
    The three sweeps ask this before they delete anything.
    """
    with _WAIT_LOCK:
        owned: "Set[Path]" = set()
        for target in _IN_FLIGHT:
            owned.add(target)
            owned.add(target.with_name(target.name + ".part"))
        return owned


def _claim(target: Path) -> Optional[threading.Event]:
    """Say this thread is about to convert `target`, and answer what it has to wait for instead.
    `None` when this thread is the first to ask and may go and run ffmpeg.
    """
    with _WAIT_LOCK:
        running = _IN_FLIGHT.get(target)
        if running is not None:
            return running
        _IN_FLIGHT[target] = threading.Event()
        return None


def _finish(target: Path, sink: Path, made: bool) -> None:
    """Publish a finished conversion, or take the failed one off the disk, and wake whoever waited on
    it.
    The rename is the publish, and it is the only part of a conversion the cache lock still covers -
    one `os.replace`, and every reader of the cache sees the entry or sees its absence.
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
    `_hidden_window_kwargs` because a host is a windowed program and ffmpeg is a console one:
    without it a chain of small copies flashes a black window once per file, on the machine of the
    person whose phone is asking for them.
    """
    return subprocess.run(_conversion_command(ffmpeg, source, profile, sink),
                          stdout=subprocess.DEVNULL, stderr=subprocess.PIPE,
                          timeout=CONVERT_TIMEOUT_SECONDS,
                          **_hidden_window_kwargs())


def _make_copy(ffmpeg: str, source: Path, profile: str) -> Tuple[Optional[Path], str]:
    """Convert `source` to `profile`, publish it, and hand back the file - or why there is none.
    Runs with no cache lock held, from the first byte of ffmpeg to the rename that publishes the
    result.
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
    already holds - and `(None, the reason)` when there is not.
    """
    source = Path(source)
    profile = protocol.normalize_pull_profile(profile)
    if not profile:
        return None, "No small copy was asked for"
    if source.suffix.lower() != ".mp3":
        # Measured 2026-11-29 on this machine's ffmpeg 8.0.1: MP3 encodes with libmp3lame, and there is
        # no encoder for `.opus` at all (the libopus build answers `opus` output with "The opus encoder
        # is not supported"), so the shape of a copy is fixed at MP3 and the shape it starts from is
        # fixed at MP3 too.
        return None, (f"{source.name} is a {source.suffix.lstrip('.')} file, and a host can only make "
                      f"a small copy of an MP3")
    ffmpeg = ffmpeg_path()
    if not ffmpeg:
        return None, ("This host has no ffmpeg, so it cannot make a small copy. Install ffmpeg, or set "
                      "this chain to the full copy")
    return _make_copy(ffmpeg, source, protocol.normalize_pull_profile(profile))


def clear_phone_copies() -> int:
    """Throw every conversion away, and answer how many went.
    The cache is derived data - every file in it is a conversion of a file that is in a hosted
    folder, and making it again is a ffmpeg run rather than a loss - which is why this is safe to
    expose, and why a probe can call it between checks.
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
    A cache hit is the answer a phone gets, and a hit is decided by name alone.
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
    The rule is the app's, and it is the reason this is not `clear_phone_copies`: a chain syncing on
    a schedule keeps its entries warm, and a chain that has finished with this machine stops
    touching them.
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
    `host.py` starts this on the first small-copy ask of a chain and walks the folder in its own
    order, which is the order a phone walks its index in - so the conversions run ahead of the asks
    instead of under them.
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
