"""What a phone's small-copy ask costs on a real host, before and after 9 Dec 2026.

Not part of the regression harness. It converts real recordings from a real hosted folder - a gigabyte of
them, on a machine that is probably doing something else - and nothing here is a check: the question is
"how many seconds does the phone wait for the copy it asked for?", and the only honest answer to that is a
stopwatch over the folder the person actually hosts. Nothing is written outside a temp folder, and the
temp folder is deleted again.

    python "GUI Test Suite/measure_copy_queue.py" [folder-of-mp3s]

Two rows, same machine, same ffmpeg, same folder:

  BEFORE  the discipline the tree had until 9 Dec 2026. `tmp` cannot hold it - the code is gone - so it is
          rebuilt here: `_CACHE_LOCK` taken across the whole ffmpeg run, `-threads` straight from
          Settings, every worker in the process queued behind whoever holds the lock, and a prefetch that
          hands the pool one worker per recording. `tmp/measure_old_copy_cost.py` was the first version of
          this; it lives on as this function.
  AFTER   what `transcode.phone_copy` does today: the conversion runs with no lock, one conversion per
          recording, and the folder is prefetched on `transcode.PREFETCH_LANES` lanes.

Each half starts a prefetch and then asks, one after the other, for recordings that the prefetch has
already queued - which is exactly the moment a person's first sync of a chain lands in. The number that
matters is the phone's first ask, because that ask is what the phone gives up on: the client waited
`Protocol.SOCKET_TIMEOUT_MS`, twelve seconds, for it.
"""
import shutil
import subprocess
import sys
import tempfile
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))                      # `GUI Source Code`, one folder up
from yt_msd.sync import transcode  # noqa: E402

DEFAULT_FOLDER = Path("C:/Users/mason/Music/Christian")
SETTINGS_THREADS = 30        # what this machine's Settings says (`normalization_threads`)
PROFILE = "128k"
BEFORE_QUEUE = 20            # how many recordings the BEFORE half queues: it is slow on purpose


def _hosted(folder: Path) -> "list":
    sources = sorted(folder.glob("*.mp3"), key=lambda f: f.name)
    if len(sources) < 3:
        raise SystemExit("%s holds fewer than three MP3s - name a real hosted folder" % folder)
    return sources


def measure_conversions(sources: "list") -> None:
    """What one conversion costs on this machine, alone, and what a lane full of them costs together.

    Three recordings, converted one at a time out of a cache that has nothing else in it, and then twelve of
    them prefetched together - so the section the numbers go into can say both what a conversion is and what
    a phone's ask is when three of them are going at once.
    """
    print("\nCONVERSIONS - one at a time, nothing else in the cache")
    for source in sources[:3]:
        before = source.stat().st_size
        asked_at = time.time()
        made, why = transcode.phone_copy(source, PROFILE)
        took = time.time() - asked_at
        if not made:
            print("         %s REFUSED: %s" % (source.name[:52], why))
            continue
        after = made.stat().st_size
        print("         %-52s %6.1f MB -> %5.1f MB in %5.2f s"
              % (source.name[:52], before / 1048576.0, after / 1048576.0, took))
    transcode.clear_phone_copies()

    asked_at = time.time()
    landed = transcode.prefetch_phone_copies(sources[:12], PROFILE)
    print("         %d of twelve prefetched on %d lanes in %.1f s"
          % (landed, transcode.PREFETCH_LANES, time.time() - asked_at))
    transcode.clear_phone_copies()


def measure_before(sources: "list") -> float:
    """The old discipline, rebuilt, and the seconds the phone's first ask waits under it."""
    queue = sources[:BEFORE_QUEUE]
    print("\nBEFORE - one lock across the whole ffmpeg run, %d workers, ffmpeg -threads %d, %d recordings"
          " queued by the prefetch" % (SETTINGS_THREADS, SETTINGS_THREADS, len(queue)))
    started = time.time()
    with ThreadPoolExecutor(max_workers=SETTINGS_THREADS) as pool:
        warming = [pool.submit(the_old_way, source) for source in queue]

        time.sleep(0.5)          # the phone has listed its chain and asked for the first recording
        asked_at = time.time()
        made = the_old_way(sources[0])
        waited = time.time() - asked_at
        print("         the phone's first ask was answered in %5.2f s%s"
              % (waited, "  <-- past the phone's 12 s" if waited > 12 else ""))
        for future in warming:
            future.result()
    print("         the whole prefetch took %.1f s, and none of it was the phone asking for it"
          % (time.time() - started))
    return waited


def the_old_way(source: Path) -> Path:
    """One conversion the way `phone_copy` ran it until today: the cache lock held across ffmpeg."""
    target = transcode.cache_path_for(source, PROFILE)
    with transcode._CACHE_LOCK:
        if target.is_file() and target.stat().st_size > 0:
            return target
        sink = target.with_name(target.name + ".part")
        target.parent.mkdir(parents=True, exist_ok=True)
        command = transcode._conversion_command(transcode.ffmpeg_path(), source, PROFILE, sink)
        command[command.index("-threads") + 1] = str(SETTINGS_THREADS)   # what the old code passed
        subprocess.run(command, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE,
                       timeout=transcode.CONVERT_TIMEOUT_SECONDS,
                       **transcode._hidden_window_kwargs())
        transcode._carry_art(source, sink)
        sink.replace(target)
        return target


def measure_after(sources: "list") -> float:
    """Today's code: the same question, asked while the whole folder is being prefetched."""
    stop = threading.Event()
    landed = {}
    print("\nAFTER  - no lock across the conversion, %d lanes, ffmpeg -threads %d, all %d recordings"
          " queued by the prefetch"
          % (transcode.PREFETCH_LANES, transcode.FFMPEG_THREADS_CAP, len(sources)))
    started = time.time()
    warming = threading.Thread(
        target=lambda: landed.update(
            count=transcode.prefetch_phone_copies(sources, PROFILE, should_stop=stop.is_set)),
        daemon=True)
    warming.start()

    first = None
    for which in (0, 5, 20, 60):
        if which >= len(sources):
            break
        time.sleep(0.3)
        asked_at = time.time()
        made, why = transcode.phone_copy(sources[which], PROFILE)
        waited = time.time() - asked_at
        if first is None:
            first = waited
        print("         the phone's ask for %-42s %s in %5.2f s%s"
              % (sources[which].name[:42], "answered" if made else "REFUSED", waited,
                 "" if made else " - " + why))

    # And the phone walks away in the middle of the folder, which is what a dropped sync is. The prefetch
    # has to notice, because a host that keeps converting for a phone that has gone is the bug all over
    # again - just politely.
    while time.time() - started < 12.0:
        time.sleep(0.2)
    stop.set()
    warming.join(60)
    print("         the prefetch stood down %.1f s after the phone went, with %s of %d landed"
          % (time.time() - started, landed.get("count"), len(sources)))
    return first


def main() -> int:
    folder = Path(sys.argv[1]) if len(sys.argv) > 1 else DEFAULT_FOLDER
    sources = _hosted(folder)
    ffmpeg = transcode.ffmpeg_path()
    print("%d recordings, %.2f GB in %s"
          % (len(sources), sum(f.stat().st_size for f in sources) / 1073741824.0, folder))
    print("ffmpeg %s" % (ffmpeg or "NOT FOUND - a host without ffmpeg cannot make small copies at all"))
    if not ffmpeg:
        return 1

    scratch = Path(tempfile.mkdtemp(prefix="yt-msd-copy-queue-"))
    transcode.set_phone_copy_root(scratch)
    transcode.set_threads(SETTINGS_THREADS)   # the Settings count, so the caps are what is measured
    try:
        measure_conversions(sources)
        before = measure_before(sources)
        transcode.clear_phone_copies()
        after = measure_after(sources)
        print("\nthe phone waited %.1f s for its own recording under the old discipline and %.1f s now"
              % (before, after))
    finally:
        transcode.clear_phone_copies()
        shutil.rmtree(scratch, ignore_errors=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())

