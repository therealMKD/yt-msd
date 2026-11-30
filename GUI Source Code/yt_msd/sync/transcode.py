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

Qt-free and LAN-free like the rest of `yt_msd.sync`. Nothing here knows about chains, which profile a
chain prefers, or windows; `host.py` decides when to ask for a copy, and this makes one.
"""
import shutil
import subprocess
import tempfile
import threading
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path
from typing import List, Optional, Tuple

from yt_msd.subproc import _hidden_window_kwargs
from yt_msd.sync import protocol
from yt_msd.sync.transfer import compute_file_sha256

# Where the conversions are kept. `set_phone_copy_root` is what a program that keeps its own folders -
# the app, a probe, a test - names; a default under the system temp folder is what a host with no such
# program running falls back on.
_DEFAULT_ROOT = Path(tempfile.gettempdir()) / "yt-msd-phone-copies"
_ROOT = _DEFAULT_ROOT

# How many threads ffmpeg uses for each conversion, and how many conversions run in parallel.
# Both are read from the host's `normalization_threads` (the same Settings value the normalizer uses):
# a host with 8 threads has 8 cores to convert with, and a phone pulling 200 files at 128k should not
# be waiting 18 seconds per file when 4 conversions can run at once.
_THREADS: int = 1

# One lock over the whole cache, deliberately. Two chains can be syncing at the same moment, both
# pointing at one hosted file, and the second of them must not read a half-written conversion. The
# work the lock covers is a finished ffmpeg run and two file operations, so the chain that arrives
# second waits for a rename - and the conversion it is waiting for is the conversion it needs.
_CACHE_LOCK = threading.Lock()

# How long a conversion is allowed to take. Measured on 2026-11-29 with the ffmpeg 8.0.1 this machine
# has: libmp3lame at 128k runs at roughly 200x realtime (106 seconds of audio in 0.6 seconds), so an
# hour-long recording takes about 18 seconds and the 200-file fixture converts in a few seconds. Ten
# minutes is that measured number with room for a slow drive, a spinning disk, and a machine doing

def phone_copy_root() -> Path:
    """Where conversions are kept right now."""
    return _ROOT


def set_phone_copy_root(path) -> Path:
    """Keep conversions under `path`. Returns the folder, created."""
    global _ROOT
    _ROOT = Path(path) if path else _DEFAULT_ROOT
    _ROOT.mkdir(parents=True, exist_ok=True)
    return _ROOT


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


def cache_path_for(source, profile: str, root=None) -> Path:
    """The cache entry holding `source` converted to `profile`, under `root` (the default root when
    none is named).

    Name, size and date, exactly as the header says. A source that has not changed names the entry it
    already has; a source that has changed cannot name it.
    """
    source = Path(source)
    stat = source.stat()
    stamp = f"{int(stat.st_mtime)}-{stat.st_size}"
    tag = protocol.normalize_pull_profile(profile)
    return (Path(root) if root else _ROOT) / f"{source.stem}-{tag}-{stamp}.mp3"


def _conversion_command(ffmpeg: str, source: Path, profile: str, sink: Path) -> list:
    """The ffmpeg line that makes one phone copy.

    `-vn` because hosted audio travels in containers that carry pictures (`.m4a`, `.mp4`, `.webm` from
    yt-dlp) and a phone wants the audio and nothing else; `-c:a libmp3lame -b:a 128k` because MP3 is
    what every Android release this app has ever decoded; `-y` because the sink is a file this function
    made and is on its second attempt if it is not empty; `-threads N` so the encoder uses the machine's
    cores at the parallelism the person already chose for normalization — a host with 8 threads and a
    phone pulling 200 files should not be single-threading every conversion.
    """
    threads = str(_THREADS)
    return [ffmpeg, "-v", "error", "-nostdin", "-y", "-threads", threads,
            "-i", str(source),
            "-vn", "-c:a", "libmp3lame", "-b:a", protocol.transcode_bitrate_for(profile),
            "-f", "mp3", str(sink)]

# something else; a conversion that outlives it is a hung ffmpeg, and a phone waiting on a hung ffmpeg
# is a sync that never answers.
CONVERT_TIMEOUT_SECONDS = 600.0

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
    target = cache_path_for(source, profile)
    with _CACHE_LOCK:
        if target.is_file() and target.stat().st_size > 0:
            return target, ""
        target.parent.mkdir(parents=True, exist_ok=True)
        sink = target.with_name(target.name + ".part")
        try:
            # `_hidden_window_kwargs` because a host is a windowed program and ffmpeg is a console one:
            # without it a chain of small copies flashes a black window once per file, on the machine of
            # the person whose phone is asking for them. The same kwargs every other ffmpeg, yt-dlp and
            # probe call in this package passes uses - see `yt_msd.subproc`.
            finished = subprocess.run(_conversion_command(ffmpeg, source, profile, sink),
                                      stdout=subprocess.DEVNULL, stderr=subprocess.PIPE,
                                      timeout=CONVERT_TIMEOUT_SECONDS,
                                      **_hidden_window_kwargs())

        except subprocess.TimeoutExpired:
            sink.unlink(missing_ok=True)
            return None, (f"Converting {source.name} to {profile} took longer than "
                          f"{int(CONVERT_TIMEOUT_SECONDS)} seconds and was stopped")
        except OSError as problem:
            sink.unlink(missing_ok=True)
            return None, f"ffmpeg could not run: {getattr(problem, 'strerror', None) or problem}"
        if finished.returncode != 0 or not sink.is_file() or sink.stat().st_size == 0:
            detail = ""
            try:
                detail = (finished.stderr or b"").decode(errors="ignore").strip().splitlines()[-1:]
                detail = detail[0] if detail else ""
            except Exception:
                detail = ""
            sink.unlink(missing_ok=True)
            return None, (f"ffmpeg refused to convert {source.name} to {profile}"
                          + (f": {detail}" if detail else ""))
        sink.replace(target)
        return target, ""


def clear_phone_copies() -> int:
    """Throw every conversion away, and answer how many went.

    The cache is derived data - every file in it is a conversion of a file that is in a hosted folder,
    and making it again is a ffmpeg run rather than a loss - which is why this is safe to expose, and
    why a probe can call it between checks.
    """
    with _CACHE_LOCK:
        gone = 0
        for stray in list(_ROOT.glob("*.mp3")) + list(_ROOT.glob("*.part")):
            try:
                stray.unlink()
                gone += 1
            except OSError:
                pass
        return gone


def phone_copy_sha256(path) -> str:
    """The checksum of a conversion, for the `SENDING` frame that announces it."""
    return compute_file_sha256(Path(path))


def prefetch_phone_copies(sources: List[Path], profile: str) -> int:
    """Convert multiple files in parallel so the phone never waits for a conversion on PULL_FILE.

    Called by the host after answering GET_INDEX: the host knows what the phone is about to ask for,
    and `normalization_threads` conversions run at once. The cache lock makes it safe for a PULL_FILE
    arriving mid-prefetch to find a finished conversion (the one it is waiting for) and not a half-written
    one (the cache rule: the rename is the publish, and the lock covers both). Returns the number of
    conversions that landed.
    """
    profile = protocol.normalize_pull_profile(profile)
    if not profile:
        return 0
    ffmpeg = ffmpeg_path()
    if not ffmpeg:
        return 0
    _ROOT.mkdir(parents=True, exist_ok=True)

    def _convert_one(source: Path) -> bool:
        """Convert one file; True if it landed (or was already cached)."""
        target = cache_path_for(source, profile)
        with _CACHE_LOCK:
            if target.is_file() and target.stat().st_size > 0:
                return True
            target.parent.mkdir(parents=True, exist_ok=True)
            sink = target.with_name(target.name + ".part")
            try:
                finished = subprocess.run(
                    _conversion_command(ffmpeg, source, profile, sink),
                    stdout=subprocess.DEVNULL, stderr=subprocess.PIPE,
                    timeout=CONVERT_TIMEOUT_SECONDS,
                    **_hidden_window_kwargs())
            except subprocess.TimeoutExpired:
                sink.unlink(missing_ok=True)
                return False
            except OSError:
                sink.unlink(missing_ok=True)
                return False
            if finished.returncode != 0 or not sink.is_file() or sink.stat().st_size == 0:
                sink.unlink(missing_ok=True)
                return False
            sink.replace(target)
            return True

    workers = min(_THREADS, len(sources))
    landed = 0
    with ThreadPoolExecutor(max_workers=workers) as pool:
        futures = [pool.submit(_convert_one, s) for s in sources if s.suffix.lower() == ".mp3"]
        for fut in as_completed(futures):
            try:
                if fut.result():
                    landed += 1
            except Exception:
                pass
    return landed

