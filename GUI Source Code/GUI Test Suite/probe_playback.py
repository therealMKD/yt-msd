"""The yt-msd GUI regression harness.

Sections A-Z cover the playback behaviour of `GUI Source Code/yt-msd-gui.pyw`: the read-ahead
prefetch and what it hands the player, stream resolution, the three "Stop after current" states
and what a finished track does under each, the results-list scroll reset, the one-shot stop a new
search arms for the track already playing, the stream-liveness watchdog and its resume grace, and
what a track that runs to its end is held as - a replay.

Recipe (AI Readme section 20): importlib cannot import a `.pyw`, so the `.pyw` is copied to a
throwaway `.py` in this folder's `copy/`, imported, and its `MainApp` methods are driven against
harness objects holding only the attributes the method under test touches. Nothing in this suite
uses a temp folder outside the repo, shows a window, touches the network, or reads or writes the
music library. `copy/` is rebuilt on every run and is safe to delete, and the whole folder is
gitignored.
"""
import ast
import importlib.util
import os
import re
import shutil
import sys
import threading
import time

from pathlib import Path

HERE = os.path.dirname(os.path.abspath(__file__))              # .../GUI Source Code/GUI Test Suite
SRC = os.path.join(os.path.dirname(HERE), "yt-msd-gui.pyw")    # the master copy, one folder up
SRC_DIR = os.path.dirname(SRC)       # GUI Source Code, which now also holds the yt_msd package
if SRC_DIR not in sys.path:
    sys.path.insert(0, SRC_DIR)      # the copy below imports that package, so it must be reachable
COPY_DIR = os.path.join(HERE, "copy")
os.makedirs(COPY_DIR, exist_ok=True)
TMP_PY = os.path.join(COPY_DIR, "yt_msd_under_test.py")
shutil.copyfile(SRC, TMP_PY)
_spec = importlib.util.spec_from_file_location("yt_msd_under_test", TMP_PY)
mod = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(mod)

# Every replacement this suite makes goes through the seam below, never by writing
# into the entry point. Writing there lands on a re-exported copy that nothing
# calls once a name has moved into yt_msd.*, and the check then passes while
# testing nothing. harness_seam.py explains it, and refuses a name nothing owns.
import harness_seam as seam

seam.install(mod, SRC_DIR)

_REAL_RESOLVE = seam.original("resolve_stream_url")
_REAL_YTDLP_JSON = seam.original("run_yt_dlp_json")

CHECKS = 0
FAILS = []


def check(label, cond, detail=""):
    global CHECKS
    CHECKS += 1
    if cond:
        print(f"ok   {label}")
    else:
        FAILS.append(label)
        print(f"FAIL {label} {detail}")


def wait_for(predicate, timeout=5.0):
    deadline = time.time() + timeout
    while time.time() < deadline:
        if predicate():
            return True
        time.sleep(0.01)
    return predicate()


class Sig:
    """A Qt signal stand-in. `emit` records the call; a slot put in with `connect` is called
    back the same way __init__ connects a real signal to its handler."""

    def __init__(self):
        self.calls = []
        self.slots = []

    def connect(self, slot):
        self.slots.append(slot)

    def emit(self, *a):
        self.calls.append(a)
        for slot in self.slots:
            slot(*a)


class FakeScrollBar:
    def __init__(self, start=700):
        self.value = start
        self.set_values = []

    def setValue(self, v):
        self.set_values.append(v)
        self.value = v


class FakeArea:
    def __init__(self):
        self.sb = FakeScrollBar()

    def verticalScrollBar(self):
        return self.sb


class _FakeStyle:
    def unpolish(self, w):
        pass

    def polish(self, w):
        pass


class FakeBtn:
    def __init__(self):
        self.text = ""
        self.props = {}
        self.tooltips = []
        self.enabled = True

    def setText(self, t):
        self.text = t

    def setProperty(self, k, v):
        self.props[k] = v

    def setToolTip(self, t):
        self.tooltips.append(t)

    def setEnabled(self, v):
        self.enabled = v

    def style(self):
        return _FakeStyle()


class FakeLabel:
    def __init__(self):
        self.text_value = ""

    def setText(self, t):
        self.text_value = t

    def text(self):
        return self.text_value

    def setStyleSheet(self, s):
        pass


class FakeSlider:
    def __init__(self):
        self.value = 0

    def isSliderDown(self):
        return False

    def blockSignals(self, b):
        pass

    def setValue(self, v):
        self.value = v


class FakeVBox:
    def __init__(self):
        self.widgets = []

    def count(self):
        return 0

    def takeAt(self, i):
        class _Nothing:
            def widget(self):
                return None
        return _Nothing()



class FakeMedia:
    def __init__(self, url):
        self.url = url
        self.options = []

    def add_option(self, o):
        self.options.append(o)


class FakeInstance:
    def __init__(self):
        self.medias = []

    def media_new(self, url):
        media = FakeMedia(url)
        self.medias.append(media)
        return media


class FakePlayer:
    def __init__(self, state, ms=0, length=0):
        self.state = state
        self.ms = ms
        self.length = length
        self.media = None
        self.played = 0
        self.paused = None
        self.positions = []
        self.times = []

    def get_state(self):
        return self.state

    def get_time(self):
        return self.ms

    def get_length(self):
        return self.length

    def get_position(self):
        return (self.ms / self.length) if self.length else 0.0

    def set_media(self, m):
        self.media = m

    def play(self):
        self.played += 1

    def pause(self):
        # toggle_playback() calls this. The fake reports the state libVLC reports for a paused
        # media, which is what the stream watchdog is read against.
        self.paused = True
        self.state = mod.vlc.State.Paused
        return 0

    def stop(self):
        self.stops = getattr(self, 'stops', 0) + 1
        self.state = mod.vlc.State.Stopped

    def set_pause(self, v):
        self.paused = bool(v)

    def audio_set_mute(self, v):
        pass

    def set_position(self, p):
        self.positions.append(p)
        return 0

    def set_time(self, ms):
        self.times.append(ms)
        self.ms = ms
        return 0

    def is_playing(self):
        return self.state == mod.vlc.State.Playing


def results(count=5):
    return [{"id": f"vid{i}", "title": f"Track {i}"} for i in range(count)]


def make_app(res=None, index=0, vid="vid0", shuffled=False, history=None, mode=0,
             shadow_play=True):
    """A MainApp that never ran __init__, holding only what these methods touch."""
    app = mod.MainApp.__new__(mod.MainApp)
    app.save_calls = 0
    app.save_config = lambda: None  # a click stores the state; this fake has no widgets to read
    app.search_results = results() if res is None else res
    app.playback_index = index
    app.current_video_id = vid
    app.current_playing_title = "Track 0"
    app.is_shuffled = shuffled
    app.shuffle_history = list(history if history is not None else [index])
    app.is_playing = True
    app.stop_after_current = mode
    app._prefetched_streams = {}
    app._prefetch_lock = threading.Lock()
    app._prefetch_busy = set()
    app._prefetch_decision = None
    app._prefetch_trigger_key = None
    app._has_played_current = True
    app._ended_trigger = False
    app._pending_fetch_id = vid
    app._vlc_ready = True
    app.vlc_instance = FakeInstance()
    app.vlc_player = FakePlayer(mod.vlc.State.Playing, ms=0, length=100000)
    app.play_btn = FakeBtn()
    app.stop_after_btn = FakeBtn()
    app.time_label = FakeLabel()
    app.progress_slider = FakeSlider()
    app.search_btn = FakeBtn()
    app.results_area = FakeArea()
    app.results_vbox = FakeVBox()
    app.show_thumbnails = False
    app.queue_items = []
    app.status_messages = []
    app.playback_started_signal = Sig()
    app.search_failed_signal = Sig()
    app.stream_refreshed_signal = Sig()
    app.stream_fetch_failed_signal = Sig()
    app._stream_skip_streak = 0
    # __init__ connects stream_fetch_failed_signal to _on_stream_fetch_failed. A section that
    # wants that step to actually happen - AH - connects it on its own fixture; the sections
    # written before it only ask what bg_fetch emitted.
    # The stream-liveness watchdog state, as __init__ sets it. Nothing is loaded on a fresh
    # harness, which is also how the app starts.
    app._loaded_stream = None
    app._loaded_stream_at = None
    app._stream_seen_ms = -1
    app._stream_moved_at = None
    app._stream_resuming = False
    app._stream_dead = False
    app._stream_refetching = False
    app._stream_refetch_attempts = 0
    app._stream_renew_probe_ms = None
    app._stream_renew_started_at = None
    app._pending_stream_seek_frac = None
    app._pending_stream_seek_ms = None
    app._pending_stream_pause = False
    app._pending_stream_seek_at = None
    app.started = []
    app._on_status_update = lambda text, playing, color: app.status_messages.append((text, playing, color))
    if shadow_play:
        app.play_result = lambda video, paused_at_start=False, from_nav=False: app.started.append((video, from_nav))
    return app


RESOLVE_CALLS = []
RESOLVE_HOLD = [0.0]      # seconds a fake resolve spends fetching, set per test


def patch_resolve(url="https://example.test/prefetched", user_agent="probe-agent", fail=False,
                  fail_for=()):
    """Fake `resolve_stream_url`. `fail` refuses every id; `fail_for` refuses only the ids
    listed, which is how a list holding one row that has no stream is built."""
    refused = set(fail_for or ())

    def fake_resolve(vid_id):
        if RESOLVE_HOLD[0]:
            time.sleep(RESOLVE_HOLD[0])
        RESOLVE_CALLS.append(vid_id)
        if fail or vid_id in refused:
            raise RuntimeError("simulated stream failure")
        return url, user_agent
    seam.patch("resolve_stream_url", fake_resolve)


def unpatch():
    seam.restore("resolve_stream_url")
    seam.restore("run_yt_dlp_json")
    RESOLVE_CALLS.clear()


    def addWidget(self, w):
        self.widgets.append(w)


# ---------------------------------------------------------------------------
# SEAM. Where a replacement actually lands.
#
#     Every other check in this file only proves something if this section holds.
#     A fake the program never reaches still lets its check pass, quietly, and a
#     suite full of checks that pass while testing nothing is worse than no suite.
#     So the suite checks its own instrument here, including the one hazard the
#     split creates: a name that now lives in two places at once.
# ---------------------------------------------------------------------------
print("=" * 72)
print("SEAM. where a replacement lands")


def _seam_marker(args, timeout=None):
    return "reached"


def _seam_refuses(name):
    """True when patching this name is refused rather than silently doing nothing."""
    try:
        seam.patch(name, None)
    except seam.SeamError:
        return True
    seam.restore(name)
    return False


def _entry_point_writes(path):
    """Names this suite file writes into the entry point, read out of its syntax."""
    tree = ast.parse(Path(path).read_text(encoding="utf-8"), filename=str(path))
    found = []
    for node in ast.walk(tree):
        if not isinstance(node, (ast.Assign, ast.AugAssign, ast.AnnAssign)):
            continue
        targets = list(node.targets) if isinstance(node, ast.Assign) else [node.target]
        for target in targets:
            if (isinstance(target, ast.Attribute) and isinstance(target.value, ast.Name)
                    and target.value.id == "mod"):
                found.append(target.attr)
    return found


_seam_holders = seam.owners("run_yt_dlp_json")
check("SEAM1 a name can already be held by several modules at once - the whole problem",
      len(seam.owners("subprocess")) >= 2 and mod in seam.owners("subprocess"),
      seam.owned_by("subprocess"))
seam.patch("run_yt_dlp_json", _seam_marker)
check("SEAM2 a patch lands on every module holding that name",
      all(getattr(m, "run_yt_dlp_json") is _seam_marker for m in _seam_holders),
      seam.owned_by("run_yt_dlp_json"))
check("SEAM3 and on the entry point too, because MainApp still calls it from there",
      mod in _seam_holders and mod.run_yt_dlp_json(["-J"]) == "reached")
seam.restore("run_yt_dlp_json")
check("SEAM4 restoring hands each module back the value it held for itself",
      all(getattr(m, "run_yt_dlp_json") is _REAL_YTDLP_JSON for m in _seam_holders))
check("SEAM5 a name nothing owns is refused instead of a patch that does nothing",
      _seam_refuses("run_yt_dlp_json_typo"))

_seam_real_subprocess = seam.original("subprocess")
_seam_subprocess = seam.partial_module(_seam_real_subprocess, Popen=lambda *a, **k: None)
check("SEAM6 a stand-in keeps every name the suite did not ask it to replace",
      _seam_subprocess.run is _seam_real_subprocess.run
      and _seam_subprocess.DEVNULL is _seam_real_subprocess.DEVNULL
      and _seam_subprocess.PIPE is _seam_real_subprocess.PIPE
      and _seam_subprocess.Popen is not _seam_real_subprocess.Popen)
seam.patch("subprocess", _seam_subprocess)
check("SEAM7 a replacement reaches across the package boundary, not just the entry point",
      all(getattr(m, "subprocess") is _seam_subprocess for m in seam.owners("subprocess"))
      and "yt_msd.audio.probe" in seam.owned_by("subprocess"),
      seam.owned_by("subprocess"))
seam.restore("subprocess")
check("SEAM8 and the code that was never meant to be faked has the real thing back",
      all(getattr(m, "subprocess") is _seam_real_subprocess for m in seam.owners("subprocess")))

_seam_moved = seam.owners("measure_loudness")
check("SEAM9 a moved name is held by its module and by every re-export, all the same object",
      mod in _seam_moved and len(_seam_moved) >= 2
      and len({getattr(m, "measure_loudness") for m in _seam_moved}) == 1,
      seam.owned_by("measure_loudness"))

_seam_stray = {p.name: _entry_point_writes(p) for p in sorted(Path(HERE).glob("*.py"))}
_seam_stray = {k: v for k, v in _seam_stray.items() if v}
check("SEAM10 nothing left in this suite drives the program by writing into the entry point",
      not _seam_stray, _seam_stray)

print("=" * 72)
print("A. module constants and stream resolution")

check("A1 the prefetch trigger is 30 seconds before the end", mod.PREFETCH_SECONDS_BEFORE_END == 30)
check("A2 the prefetch cache holds four resolved stream URLs at most", mod.PREFETCH_CACHE_LIMIT == 4, mod.PREFETCH_CACHE_LIMIT)
check("A3 a prefetched stream URL is trusted for fifteen minutes", mod.PREFETCH_URL_MAX_AGE == 15 * 60, mod.PREFETCH_URL_MAX_AGE)
check("A4 the stop-after states are off/once/always", (mod.STOP_AFTER_OFF, mod.STOP_AFTER_ONCE, mod.STOP_AFTER_ALWAYS) == (0, 1, 2))
check("A5 every state has a stylesheet name", sorted(mod.STOP_AFTER_STATE_NAMES.values()) == ["always", "off", "once"])
check("A6 every state has a label", all(m in mod.STOP_AFTER_LABELS for m in (0, 1, 2)))
check("A7 every state has a tooltip", all(m in mod.STOP_AFTER_TOOLTIPS for m in (0, 1, 2)))
import yt_msd.ytdlp.runner as _runner
_args = mod.stream_cli_args()
check("A8 stream resolution asks yt-dlp for JSON", "-J" in _args)
check("A9 stream resolution never drags in a playlist", "--no-playlist" in _args)
check("A10 the prefetch asks the client the player is always asked as, and never its own",
      "youtube:player_client=%s" % _runner.STREAM_PLAYER_CLIENTS[0] in " ".join(_args)
      and mod.stream_cli_args() == mod.stream_cli_args(_runner.STREAM_PLAYER_CLIENTS[0]))


def fake_ytdlp_direct(args, timeout=None):
    return {"url": "https://example.test/direct", "http_headers": {"User-Agent": "ua-1"}}


def fake_ytdlp_formats(args, timeout=None):
    return {"formats": [{"url": "https://x/video-only", "acodec": "none", "vcodec": "avc1"},
                        {"url": "https://x/audio-only", "acodec": "mp4a.40.5", "vcodec": "none"}]}


def fake_ytdlp_empty(args, timeout=None):
    return {"formats": []}


seam.patch("run_yt_dlp_json", fake_ytdlp_direct)
_u, _ua = _REAL_RESOLVE("vidA")
check("A11 a direct stream URL is used when yt-dlp offers one", _u == "https://example.test/direct", _u)
check("A12 the user agent yt-dlp asked for is carried along", _ua == "ua-1", _ua)
seam.patch("run_yt_dlp_json", fake_ytdlp_formats)
_u, _ = _REAL_RESOLVE("vidB")
check("A13 an audio format is preferred over a video-only one", _u == "https://x/audio-only", _u)
seam.patch("run_yt_dlp_json", fake_ytdlp_empty)

_raised = False
try:
    _REAL_RESOLVE("vidC")
except Exception:
    _raised = True
check("A14 a track with no playable stream raises instead of returning nothing", _raised)
unpatch()

print("B. previewing the next track (no state is changed)")
app = make_app()
_idx, _hist = app.playback_index, list(app.shuffle_history)
got = app._next_playback_preview()
check("B1 the preview names the track that follows", got is not None and got[0] == 1 and got[1]["id"] == "vid1", got)
check("B2 the preview does not move playback_index", app.playback_index == _idx)
check("B3 the preview does not touch shuffle history", app.shuffle_history == _hist)
check("B4 nothing is previewed after the last track", make_app(index=4, vid="vid4")._next_playback_preview() is None)
check("B5 nothing is previewed with an empty list", make_app(res=[])._next_playback_preview() is None)
app_sh = make_app(shuffled=True, history=[0, 2])
pv = app_sh._next_playback_preview()
check("B6 a shuffled preview only offers unplayed tracks", pv is not None and pv[0] in (1, 3, 4), pv)
check("B7 a shuffled preview leaves the history alone", app_sh.shuffle_history == [0, 2], app_sh.shuffle_history)
app_full = make_app(shuffled=True, history=[0, 1, 2, 3, 4], index=4, vid="vid4")
pv2 = app_full._next_playback_preview()
check("B8 a shuffled list recycles rather than refusing to continue", pv2 is not None and pv2[0] != 4, pv2)
app_local = make_app()
app_local.current_video_id = "local"
app_local.local_playback_index = 0
app_local.current_local_items = [{"is_dir": True, "path": "D:\\music"},
                                 {"is_dir": False, "path": "D:\\music\\one.mp3"},
                                 {"is_dir": False, "path": "D:\\music\\two.mp3"}]
_items, _is_local = app_local._playback_source_items()
check("B9 local playback steps through audio files only", _is_local and len(_items) == 2, _items)
lpv = app_local._next_playback_preview()
check("B10 a local preview follows the folder order", lpv is not None and lpv[0] == 1 and lpv[1]["path"].endswith("two.mp3"), lpv)


patch_resolve()
print("C. the prefetch runs on its own thread")
app = make_app(index=0, vid="vid0")
app._maybe_prefetch_next_track()
check("C1 a successor is decided for the track now playing",
      app._prefetch_decision is not None and app._prefetch_decision[0] == "vid0", app._prefetch_decision)
check("C2 the decision names the next track in the list",
      app._prefetch_decision[1] == 1 and app._prefetch_decision[2]["id"] == "vid1")
check("C3 the next track's stream is resolved", wait_for(lambda: "vid1" in app._prefetched_streams))
check("C4 exactly one resolution happens", RESOLVE_CALLS == ["vid1"], RESOLVE_CALLS)
check("C5 the resolved URL is held ready", app._prefetched_streams["vid1"][0] == "https://example.test/prefetched")
check("C6 the resolved user agent is held ready", app._prefetched_streams["vid1"][1] == "probe-agent")
check("C7 the track now playing was never re-resolved", "vid0" not in RESOLVE_CALLS)
for _ in range(60):
    app._maybe_prefetch_next_track()
check("C8 the 16 ms player timer cannot re-trigger the same track", RESOLVE_CALLS == ["vid1"], RESOLVE_CALLS)
check("C9 the worker cleans up after itself", wait_for(lambda: not app._prefetch_busy), app._prefetch_busy)
RESOLVE_CALLS.clear()
app_armed = make_app(mode=mod.STOP_AFTER_ONCE)
for _ in range(5):
    app_armed._maybe_prefetch_next_track()
check("C10 a track armed to stop after is read ahead for anyway - a manual Next costs the same",
      wait_for(lambda: "vid1" in RESOLVE_CALLS) and app_armed._prefetch_decision is not None,
      RESOLVE_CALLS)
RESOLVE_CALLS.clear()
app_always = make_app(mode=mod.STOP_AFTER_ALWAYS)
for _ in range(5):
    app_always._maybe_prefetch_next_track()
check("C16 the same on 'always': the read-ahead is never what stops the list",
      wait_for(lambda: "vid1" in RESOLVE_CALLS) and app_always._prefetch_decision is not None,
      RESOLVE_CALLS)
RESOLVE_CALLS.clear()
app_local2 = make_app()
app_local2.current_video_id = "local"
app_local2._maybe_prefetch_next_track()
check("C11 local files need no prefetch", RESOLVE_CALLS == [], RESOLVE_CALLS)
RESOLVE_CALLS.clear()
make_app(res=[])._maybe_prefetch_next_track()
check("C12 an empty search list prefetches nothing", RESOLVE_CALLS == [])
RESOLVE_CALLS.clear()
patch_resolve(fail=True)
_crashed = False
app_bad = make_app(index=0, vid="vid0")
try:
    app_bad._maybe_prefetch_next_track()
except Exception as exc:
    _crashed = True
check("C13 a failed prefetch never surfaces as an error", not _crashed)
check("C14 a failed prefetch leaves nothing behind",
      wait_for(lambda: not app_bad._prefetch_busy) and not app_bad._prefetched_streams)
check("C15 a failed prefetch is simply resolved again when the track is played",
      app_bad._take_prefetched_stream("vid1") is None)
patch_resolve(fail=False)


print("D. handing the prefetched stream to the player")
app = make_app()
app._prefetched_streams["vid9"] = ("https://example.test/stream", "agent-9", time.monotonic())
handed = app._take_prefetched_stream("vid9")
check("D1 the cached stream is handed over as (url, user agent, how old it already is)",
      handed[0] == "https://example.test/stream" and handed[1] == "agent-9" and handed[2] < 1.0, handed)
check("D2 a prefetched stream is spent on use", app._take_prefetched_stream("vid9") is None)
check("D3 a track nobody prefetched has nothing cached", app._take_prefetched_stream("no-such-id") is None)
app._prefetched_streams["old"] = ("https://example.test/stale", "agent", time.monotonic() - mod.PREFETCH_URL_MAX_AGE - 5)
check("D4 an expired stream URL is refused", app._take_prefetched_stream("old") is None)
check("D5 an expired entry is dropped rather than kept", "old" not in app._prefetched_streams)
app_cache = make_app()
for n in range(8):
    app_cache._prefetch_stream_worker(f"fill{n}")
wait_for(lambda: len(app_cache._prefetched_streams) >= mod.PREFETCH_CACHE_LIMIT)
check("D6 the prefetch cache cannot grow without bound",
      len(app_cache._prefetched_streams) <= mod.PREFETCH_CACHE_LIMIT, len(app_cache._prefetched_streams))

print("E. play_result uses the prefetched stream instead of yt-dlp")
RESOLVE_CALLS.clear()
app = make_app(shadow_play=False)
app._prefetched_streams["vid0"] = ("https://example.test/prefetched", "probe-agent", time.monotonic())
app.play_result(app.search_results[0])
check("E1 a prefetched track starts without another yt-dlp run",
      wait_for(lambda: app.vlc_instance.medias) and RESOLVE_CALLS == [], RESOLVE_CALLS)
check("E2 the prefetched URL is the URL VLC is given",
      app.vlc_instance.medias[0].url == "https://example.test/prefetched", app.vlc_instance.medias[0].url)
check("E3 the prefetched user agent travels with it",
      app.vlc_instance.medias[0].options == [":http-user-agent=probe-agent"], app.vlc_instance.medias[0].options)
check("E4 the play button state is still reported to the window",
      wait_for(lambda: app.playback_started_signal.calls) and app.playback_started_signal.calls[0][1] == "vid0",
      app.playback_started_signal.calls)
check("E5 the cache is emptied by being used", app._prefetched_streams == {}, app._prefetched_streams)
RESOLVE_CALLS.clear()
app2 = make_app(shadow_play=False)
app2.play_result(app2.search_results[2])
check("E6 with nothing prefetched the track is resolved as it always was, and that resolution is what VLC is given",
      wait_for(lambda: app2.vlc_instance.medias) and RESOLVE_CALLS == ["vid2"]
      and app2.vlc_instance.medias[0].url == "https://example.test/prefetched",
      (RESOLVE_CALLS, app2.vlc_instance.medias))
RESOLVE_CALLS.clear()
app3 = make_app(shadow_play=False)
app3._prefetch_trigger_key = "vid0"              # the look-ahead has already answered for this track
app3._maybe_prefetch_next_track()
wait_for(lambda: "vid1" in RESOLVE_CALLS)
app3.play_result(app3.search_results[0])         # ... and now the same track is started again
wait_for(lambda: len(app3.playback_started_signal.calls) >= 1)
RESOLVE_CALLS.clear()
app3._maybe_prefetch_next_track()
check("E10 a track started again reads ahead for its own successor instead of riding on the old decision",
      wait_for(lambda: "vid1" in RESOLVE_CALLS), RESOLVE_CALLS)
_play_src = open(SRC, encoding="utf-8").read()     # _source is built later in this file
check("E11 that decision belongs to the track play_result started, whoever started it",
      "self._prefetch_trigger_key = None"
      in _play_src[_play_src.index("def play_result"):][:4000])
check("E12 and the look-ahead asks for a track whatever 'stop after current' is set to",
      "'stop_after_current', STOP_AFTER_OFF)" not in
      _play_src[_play_src.index("def _maybe_prefetch_next_track"):][:1400])

print("F. play_next plays the track that was readied")
RESOLVE_CALLS.clear()
app = make_app(index=0, vid="vid0")
app._prefetch_decision = ("vid0", 2, app.search_results[2])
app.play_next()
check("F1 the readied successor is the track that plays",
      len(app.started) == 1 and app.started[0][0]["id"] == "vid2", app.started)
check("F2 the advance counts as navigation, not a new manual pick", app.started[0][1] is True)
check("F3 playback_index follows the successor", app.playback_index == 2, app.playback_index)
check("F4 the decision is spent", app._prefetch_decision is None)
app_sh = make_app(index=0, vid="vid0", shuffled=True, history=[0])
app_sh._prefetch_decision = ("vid0", 3, app_sh.search_results[3])
app_sh.play_next()
check("F5 a shuffled pick is recorded in the shuffle history",
      app_sh.shuffle_history == [0, 3], app_sh.shuffle_history)
app_stale = make_app(index=0, vid="vid0")
app_stale._prefetch_decision = ("vid0", 2, {"id": "vid-gone", "title": "no longer in the list"})
app_stale.play_next()
check("F6 a successor no longer in the list is refused",
      app_stale.started and app_stale.started[0][0]["id"] == "vid1", app_stale.started)
check("F7 refusing a stale decision falls back to the ordinary next track",
      app_stale.playback_index == 1, app_stale.playback_index)
app_plain = make_app(index=1, vid="vid1")
app_plain.play_next()
check("F8 with no decision play_next behaves exactly as before",
      app_plain.started[0][0]["id"] == "vid2" and app_plain.playback_index == 2, app_plain.started)
app_last = make_app(index=4, vid="vid4")
app_last.play_next()
check("F9 nothing plays after the last track", app_last.started == [], app_last.started)
unpatch()
print("G. 'stop after current' walks off -> once -> always -> off")


class Harness:
    """Real MainApp methods, bound to a plain object holding only what they touch.
    Slicing the functions out of MainApp is how this repo tests window code without
    VLC, a tray icon or a display (AI Readme section 20)."""
    cycle_stop_after_current = mod.MainApp.cycle_stop_after_current
    set_stop_after_current = mod.MainApp.set_stop_after_current
    _update_stop_after_ui = mod.MainApp._update_stop_after_ui
    _finish_stop_after_current = mod.MainApp._finish_stop_after_current
    _reset_results_scroll = mod.MainApp._reset_results_scroll
    invalidate_next_track_prefetch = mod.MainApp.invalidate_next_track_prefetch
    update_player_ui = mod.MainApp.update_player_ui
    _watch_stream_liveness = mod.MainApp._watch_stream_liveness
    _apply_pending_stream_seek = mod.MainApp._apply_pending_stream_seek
    _stream_ended_short = mod.MainApp._stream_ended_short
    _recover_stream_if_possible = mod.MainApp._recover_stream_if_possible
    _renew_loaded_stream = mod.MainApp._renew_loaded_stream
    _stream_needs_renew = mod.MainApp._stream_needs_renew
    _mark_stream_dead = mod.MainApp._mark_stream_dead
    _note_loaded_stream = mod.MainApp._note_loaded_stream
    _loaded_stream_age = mod.MainApp._loaded_stream_age
    _stream_is_moving = mod.MainApp._stream_is_moving
    _stream_is_switching = mod.MainApp._stream_is_switching
    _update_play_button = mod.MainApp._update_play_button
    _hold_finished_track = mod.MainApp._hold_finished_track
    _replay_finished_track = mod.MainApp._replay_finished_track
    _player_media_is_finished = mod.MainApp._player_media_is_finished
    _next_playback_preview = mod.MainApp._next_playback_preview
    _playback_source_items = mod.MainApp._playback_source_items

    def save_config(self):
        """Stand-in for the settings write a stop-after click now performs. The click
        is the one place the state is chosen, so it is the one place it is stored; the
        harness only has to prove it happened and never touches a real file."""
        self.save_calls = getattr(self, 'save_calls', 0) + 1

    def _refresh_playback_highlights(self):
        """No-op. The coloured-row pass was added to update_player_ui() after this harness
        was written, and the harness holds no real rows to colour."""


def harness(state=mod.STOP_AFTER_OFF):
    h = Harness()
    h.save_calls = 0
    h.stop_after_current = state
    h.stop_after_btn = FakeBtn()
    h.play_btn = FakeBtn()
    h.is_playing = True
    h.current_video_id = "vid0"
    h.current_playing_title = "Track 0"
    h.search_results = results()
    h.playback_index = 0
    h.is_shuffled = False
    h.shuffle_history = [0]
    h._prefetch_decision = ("vid0", 1, {"id": "vid1"})
    h._prefetch_trigger_key = "vid0"
    h._prefetched_streams = {"vid1": ("https://example.test/x", "agent", time.monotonic())}
    h._prefetch_lock = threading.Lock()
    h._has_played_current = True
    h._ended_trigger = False
    h.time_label = FakeLabel()
    h.progress_slider = FakeSlider()
    h._loaded_stream = None
    h._loaded_stream_at = None
    h._stream_seen_ms = -1
    h._stream_moved_at = None
    h._stream_dead = False
    h._stream_refetching = False
    h._stream_refetch_attempts = 0
    h._stream_renew_probe_ms = None
    h._stream_renew_started_at = None
    h._pending_stream_seek_frac = None
    h._pending_stream_seek_ms = None
    h._pending_stream_pause = False
    h._pending_stream_seek_at = None
    h._is_loading_stream = False
    h._pending_fetch_id = None
    h.stream_refreshed_signal = Sig()
    h.advances = []
    h.statuses = []
    h._on_status_update = lambda text, playing, color: h.statuses.append((text, playing, color))
    h.play_next = lambda: h.advances.append(h.playback_index + 1)
    return h


def ended(h):
    """One tick of the player timer with the media reporting that it finished."""
    h._ended_trigger = False
    h._has_played_current = True
    h.is_playing = True
    h.vlc_player = FakePlayer(mod.vlc.State.Ended, ms=100000, length=100000)
    h.update_player_ui()


h = harness()
h.cycle_stop_after_current()
check("G1 one click arms 'stop after this track'", h.stop_after_current == mod.STOP_AFTER_ONCE)
check("G2 the button reports the once state", h.stop_after_btn.props.get("stop_after_state") == "once", h.stop_after_btn.props)
check("G3 the tooltip explains what the state does", "Once" in h.stop_after_btn.tooltips[-1], h.stop_after_btn.tooltips)
check("G4 the status line tells the user", any("once" in s[0] for s in h.statuses), h.statuses)
h.cycle_stop_after_current()
check("G5 a second click leaves it on for every track", h.stop_after_current == mod.STOP_AFTER_ALWAYS)
check("G6 the button reports the always state", h.stop_after_btn.props.get("stop_after_state") == "always", h.stop_after_btn.props)
h.cycle_stop_after_current()
check("G7 one more click turns it off", h.stop_after_current == mod.STOP_AFTER_OFF)
check("G8 the button reports the off state", h.stop_after_btn.props.get("stop_after_state") == "off", h.stop_after_btn.props)
check("G9 the whole cycle is three clicks long", (h.stop_after_current, len(h.statuses)) == (mod.STOP_AFTER_OFF, 3), h.statuses)
h.set_stop_after_current("nonsense")
check("G10 an unknown state falls back to off", h.stop_after_current == mod.STOP_AFTER_OFF)


print("H. what a finished track does under each state")
h = harness(mod.STOP_AFTER_OFF)
ended(h)
check("H1 off: a finished track advances as it always did", h.advances == [1], h.advances)
check("H2 off: the trigger fires once, not on every timer tick",
      h._ended_trigger is True and h._has_played_current is False)
h = harness(mod.STOP_AFTER_ONCE)
ended(h)
check("H3 once: nothing advances", h.advances == [], h.advances)
check("H4 once: playback is left stopped", h.is_playing is False)
check("H6 once: the state reset itself to off", h.stop_after_current == mod.STOP_AFTER_OFF)
check("H7 once: the decided successor is dropped and the read-ahead re-armed for a track started again by hand",
      h._prefetch_decision is None and h._prefetch_trigger_key is None,
      (h._prefetch_decision, h._prefetch_trigger_key))
check("H8 once: the user is told it stopped", any("Stopped after" in s[0] for s in h.statuses), h.statuses)
ended(h)
check("H9 once: after the reset the next finished track advances again", h.advances == [1], h.advances)
h = harness(mod.STOP_AFTER_ALWAYS)
ended(h)
check("H10 always: nothing advances", h.advances == [], h.advances)
check("H11 always: the state stayed armed", h.stop_after_current == mod.STOP_AFTER_ALWAYS)
check("H12 always: the status line says the mode is still on", any("still on" in s[0] for s in h.statuses), h.statuses)
ended(h)
check("H13 always: it keeps stopping after every track",
      h.advances == [] and h.stop_after_current == mod.STOP_AFTER_ALWAYS)
h.cycle_stop_after_current()
ended(h)
check("H14 clicking it off again brings auto-advance back", h.advances == [1], h.advances)
h = harness(mod.STOP_AFTER_ALWAYS)
h.stop_after_btn = None
h._update_stop_after_ui()
check("H15 the state works before the player bar exists", h.stop_after_current == mod.STOP_AFTER_ALWAYS)

print("I. a new search scrolls the results back to the top")
sh = Harness.__new__(Harness)
sh.results_area = FakeArea()
sh.results_area.sb.value = 700
sh._prefetched_streams = {"vid1": ("https://example.test/x", "agent", time.monotonic())}
sh._prefetch_lock = threading.Lock()
sh._prefetch_decision = ("vid0", 1, {"id": "vid1"})
sh._prefetch_trigger_key = "vid0"
check("I1 the scroll position was not already at the top", sh.results_area.sb.value != 0)
sh._reset_results_scroll()
check("I2 the reset puts the pane back at the top", sh.results_area.sb.value == 0, sh.results_area.sb.value)
check("I3 it was the scrollbar that moved", sh.results_area.sb.set_values == [0], sh.results_area.sb.set_values)
sh.invalidate_next_track_prefetch()
check("I4 a fresh list forgets the successor and the URL decided for the old one, and re-arms the read-ahead",
      sh._prefetch_decision is None and sh._prefetched_streams == {} and sh._prefetch_trigger_key is None,
      (sh._prefetch_decision, sh._prefetched_streams, sh._prefetch_trigger_key))
sh_no_area = Harness.__new__(Harness)
sh_no_area.results_area = None
try:
    sh_no_area._reset_results_scroll()
    _i7 = True
except Exception:
    _i7 = False
check("I7 the reset is harmless before the window is built", _i7)

print("J. the wiring the owner will actually click")
# The source is no longer one file. These text checks ask where a rule sits and in what
# order, so they read the entry point first and then every module extracted from it. The
# .pyw comes first so an ordering check between two things that both still live in it
# keeps comparing the positions it has always compared.
def _read_sources():
    texts = [open(SRC, encoding="utf-8").read()]
    pkg = os.path.join(SRC_DIR, "yt_msd")
    for root, _dirs, files in os.walk(pkg):
        for name in sorted(files):
            if name.endswith(".py"):
                texts.append(open(os.path.join(root, name), encoding="utf-8").read())
    return "\n".join(texts)


_source = _read_sources()


def _method_source(anchor):
    """The text of one function: from the `def` the anchor names to the next `def` indented no
    deeper than that one is.

    A fixed run of characters after an anchor is the wrong window the moment anyone adds a comment
    inside the function, which is how AH12 and AH14 came to be reading the wrong code. The same
    lesson Z41 records about the stream-liveness block. It lives up here, beside `_source` itself,
    because the watchdog checks (Y23, Y26, Y37) read it too and they run a long way before AH.
    """
    _at = _source.index(anchor)
    _pad = _at - (_source.rfind("\n", 0, _at) + 1)
    _next = re.search(r"(?m)^ {0,%d}def " % _pad, _source[_at + len(anchor):])
    return _source[_at:] if _next is None else _source[_at:_at + len(anchor) + _next.start()]


check("J1 the player bar gained a Stop After Current button", 'setObjectName("stopAfterBtn")' in _source)
check("J2 the button sits with the other play controls",
      _source.index("c.addWidget(self.shuffle_btn)") < _source.index("c.addWidget(self.stop_after_btn)")
      < _source.index('self.time_label = QLabel("0:00 / 0:00")'))
check("J3 the button click cycles the state", "self.stop_after_btn.clicked.connect(self.cycle_stop_after_current)" in _source)
check("J4 the tray menu gained the option", 'self.tray_menu.addAction(f"Stop After Current' in _source)
check("J5 the tray entry is ticked when armed and cycles on click",
      "stop_act.setChecked(stop_mode != STOP_AFTER_OFF)" in _source
      and "stop_act.triggered.connect(lambda checked=False: self.cycle_stop_after_current())" in _source)
check("J6 a track ending checks the state before advancing", "_finish_stop_after_current()" in _source)
check("J7 the state is drawn in the theme", 'QPushButton#stopAfterBtn[stop_after_state="always"]' in _source)
check("J8 the theme re-applies the state after a colour change",
      "_update_stop_after_ui()" in _source[_source.index("self.setStyleSheet(full_css)"):][:400])
check("J9 perform_search scrolls to the top", "_reset_results_scroll()" in _source[_source.index("def perform_search"):][:700])
check("J10 a new search also drops a stale prefetched successor",
      "self.invalidate_next_track_prefetch()" in _source[_source.index("def _on_search_results"):][:2400])
_caption_match = re.search(r'self\.stop_after_btn = QPushButton\(("[^"]*")\)', _source)
_caption = ast.literal_eval(_caption_match.group(1))
check("J12 the stop-after caption is a real text glyph, not a private-use icon codepoint",
      len(_caption) == 1 and not 0xE000 <= ord(_caption) <= 0xF8FF,
      f"caption=U+{ord(_caption):04X}" if _caption else "no caption")
_rule_at = _source.index('QPushButton#stopAfterBtn {{')
check("J13 the stop-after button names the icon font that owns its caption",
      "font-family: 'Segoe MDL2 Assets';" in _source[_rule_at:_rule_at + 300],
      _source[_rule_at:_rule_at + 300])

check("J11 the prefetch is triggered by the player timer",
      "_maybe_prefetch_next_track()" in _method_source("def update_player_ui"))
check("J12a play_result prefers the stream resolved ahead of time",
      "prefetched = self._take_prefetched_stream(vid_id)" in _source)
check("J13a play_result still resolves normally when nothing was prefetched",
      "resolve_stream_url(vid_id)" in _source[_source.index("def play_result"):][:4000])
check("J14 the Cython mirror is regenerated from this file, never edited by hand",
      os.path.exists(os.path.join(os.path.dirname(os.path.dirname(SRC)), "build_gui_cython.py"))
      and os.path.exists(os.path.join(os.path.dirname(SRC), "yt_msd_gui.pyx")))
check("J15 a new search is the only thing that moves the reader back to the top",
      # One call site today: commit f661916 removed the hide-thumbnails paths that used to
      # redraw the list without resetting it, so the count this check used to insist on is gone.
      "def _on_search_results(self, res, is_playlist, reset_view=True):" in _source
      and _source.count("reset_view=False") >= 1
      and "if reset_view:" in _source[_source.index("def _on_search_results"):][:2200])

print("=" * 72)
print("K. the prefetch trigger measured against the player clock")
patch_resolve()
app = make_app(index=0, vid="vid0")
app.vlc_player = FakePlayer(mod.vlc.State.Playing, ms=80000, length=100000)  # 20 s left
RESOLVE_CALLS.clear()
app.update_player_ui()
check("K1 with 20 seconds left the successor is already being resolved",
      wait_for(lambda: "vid1" in RESOLVE_CALLS), RESOLVE_CALLS)
app = make_app(index=0, vid="vid0")
app.vlc_player = FakePlayer(mod.vlc.State.Playing, ms=70000, length=100000)  # exactly 30 s left
RESOLVE_CALLS.clear()
app.update_player_ui()
check("K3 the trigger is exactly 30 seconds before the end",
      wait_for(lambda: "vid1" in RESOLVE_CALLS), RESOLVE_CALLS)
app = make_app(index=0, vid="vid0")
app.vlc_player = FakePlayer(mod.vlc.State.Playing, ms=69999, length=100000)  # 30.001 s left
RESOLVE_CALLS.clear()
app.update_player_ui()
time.sleep(0.35)
check("K4 31 seconds before the end is still too early", RESOLVE_CALLS == [], RESOLVE_CALLS)
app = make_app(index=0, vid="vid0")
app.vlc_player = FakePlayer(mod.vlc.State.Playing, ms=99800, length=100000)  # 0.2 s left
RESOLVE_CALLS.clear()
app.update_player_ui()
check("K5 a track about to end still prefetches", wait_for(lambda: "vid1" in RESOLVE_CALLS), RESOLVE_CALLS)
app = make_app(index=0, vid="vid0")
app.vlc_player = FakePlayer(mod.vlc.State.Playing, ms=100000, length=0)  # length unknown
RESOLVE_CALLS.clear()
app.update_player_ui()
time.sleep(0.35)
check("K6 a track whose length is unknown prefetches nothing", RESOLVE_CALLS == [], RESOLVE_CALLS)
app = make_app(index=0, vid="vid0")
app.vlc_player = FakePlayer(mod.vlc.State.Stopped, ms=95000, length=100000)
RESOLVE_CALLS.clear()
app.update_player_ui()
time.sleep(0.35)
check("K7 a stopped track prefetches nothing", RESOLVE_CALLS == [], RESOLVE_CALLS)
RESOLVE_CALLS.clear()
app_paused = make_app(index=0, vid="vid0")
app_paused.vlc_player = FakePlayer(mod.vlc.State.Paused, ms=95000, length=100000)
app_paused.update_player_ui()
time.sleep(0.35)
check("K8 a paused track prefetches nothing", RESOLVE_CALLS == [], RESOLVE_CALLS)
RESOLVE_CALLS.clear()
app_last = make_app(index=4, vid="vid4")
app_last.vlc_player = FakePlayer(mod.vlc.State.Playing, ms=95000, length=100000)
app_last.update_player_ui()
time.sleep(0.35)
check("K9 the last track of a list prefetches nothing", RESOLVE_CALLS == [], RESOLVE_CALLS)

# K10 to K14: the walk a listener who never touches the player actually takes. K1 to K9 each
# ask about one track; this is a list gone through track by track, which is the case a report
# of "the read-ahead only works for the first one" is about. Every tick here is the real
# update_player_ui(), every changeover is the real play_next() into the real play_result(), and
# the only fake is the player clock and the yt-dlp run.
RESOLVE_CALLS.clear()
app_walk = make_app(index=0, vid="vid0", shadow_play=False)
_walk_reached = []
_walk_keys = []
for _step in (0, 1, 2):
    # A fresh media for the track this step is about to play, as a changeover is, and the
    # stream watchdog as it stands when nothing has been loaded yet.
    app_walk.vlc_player = FakePlayer(mod.vlc.State.Playing, ms=95000, length=100000)
    app_walk._loaded_stream = None
    app_walk._stream_seen_ms = -1
    app_walk._stream_dead = False
    app_walk._has_played_current = True
    app_walk._ended_trigger = False
    app_walk.update_player_ui()                    # the tick twenty seconds from the end
    _walk_keys.append(app_walk._prefetch_trigger_key)
    wait_for(lambda: f"vid{len(_walk_reached) + 1}" in app_walk._prefetched_streams)
    app_walk.vlc_player.state = mod.vlc.State.Ended
    app_walk.vlc_player.ms = 100000
    app_walk.update_player_ui()                    # the tick that finds the track finished
    _expected = len(_walk_reached) + 1
    wait_for(lambda: len(app_walk.playback_started_signal.calls) >= _expected)
    _walk_reached.append(app_walk.playback_started_signal.calls[-1][1])
    app_walk._on_playback_started(*app_walk.playback_started_signal.calls[-1])   # what __init__ connects
check("K10 three tracks in a row each start the track the list says is next",
      _walk_reached == ["vid1", "vid2", "vid3"], (_walk_reached, app_walk.playback_index))
check("K11 and each of them was resolved once, by the read-ahead, before it was needed",
      sorted(RESOLVE_CALLS) == ["vid1", "vid2", "vid3"], RESOLVE_CALLS)
check("K12 the stream each changeover handed the player is the one resolved ahead of it",
      len(app_walk.vlc_instance.medias) == 3
      and all(m.url == "https://example.test/prefetched" for m in app_walk.vlc_instance.medias),
      app_walk.vlc_instance.medias)
check("K13 the look-ahead is keyed to the track on the player and moves with it down the list",
      _walk_keys == ["vid0", "vid1", "vid2"] and app_walk.playback_index == 3,
      (_walk_keys, app_walk.playback_index))
check("K14 walking a list cannot grow the resolved-URL cache past its limit",
      len(app_walk._prefetched_streams) <= mod.PREFETCH_CACHE_LIMIT, app_walk._prefetched_streams)
unpatch()

print("L. the tray menu entry, built for real")
from PySide6.QtWidgets import QApplication, QMenu
qapp = QApplication.instance() or QApplication([])


class TrayHarness(mod.QWidget):
    _build_tray_menu = mod.MainApp._build_tray_menu
    _truncate_title = mod.MainApp._truncate_title
    cycle_stop_after_current = mod.MainApp.cycle_stop_after_current
    set_stop_after_current = mod.MainApp.set_stop_after_current
    _update_stop_after_ui = mod.MainApp._update_stop_after_ui

    def save_config(self):
        """No-op stand-in for the settings write a stop-after click now performs."""


def tray_harness(state=mod.STOP_AFTER_OFF):
    t = TrayHarness()
    t.stop_after_current = state
    t.stop_after_btn = None
    t.tray_menu = QMenu(t)
    t.current_playing_title = "Track 0"
    t.time_label = FakeLabel()
    t.time_label.setText("1:10 / 3:40")
    t.is_playing = True
    t.volume_val = 100
    t.statuses = []
    t._on_status_update = lambda text, playing, color: t.statuses.append((text, playing, color))
    t.toggle_playback = lambda: None
    t.play_previous = lambda: None
    t.play_next = lambda: None
    t._set_tray_volume = lambda val: None
    t._restore_from_tray = lambda: None
    t.close = lambda: None
    return t


def stop_entry(t):
    t._build_tray_menu()
    for act in t.tray_menu.actions():
        if act.text().startswith("Stop After Current"):
            return act
    return None


t = tray_harness()
act = stop_entry(t)
check("L1 the tray menu has a Stop After Current entry", act is not None,
      [a.text() for a in t.tray_menu.actions()])
check("L2 it names the state it is in", act.text() == "Stop After Current (Off)", act.text())
check("L3 it is unticked while off", act.isChecked() is False)
check("L4 the tray entry is a normal clickable action, not a submenu", act.menu() is None)
act.trigger()
check("L5 clicking it once arms 'stop after this track'", t.stop_after_current == mod.STOP_AFTER_ONCE)
act = stop_entry(t)
check("L6 the entry then reads Once", act.text() == "Stop After Current (Once)", act.text())
check("L7 and shows a tick", act.isChecked() is True)
act.trigger()
check("L8 clicking it a second time leaves it on", t.stop_after_current == mod.STOP_AFTER_ALWAYS)
act = stop_entry(t)
check("L9 the entry reads Always and is still ticked",
      act.text() == "Stop After Current (Always)" and act.isChecked() is True, act.text())
act.trigger()
check("L10 clicking it once more turns it off", t.stop_after_current == mod.STOP_AFTER_OFF)
act = stop_entry(t)
check("L11 the entry reads Off and the tick is gone",
      act.text() == "Stop After Current (Off)" and act.isChecked() is False, act.text())
_menu_texts = [a.text() for a in t.tray_menu.actions()]
_idx = _menu_texts.index(next(x for x in _menu_texts if x.startswith("Stop After Current")))
check("L12 the tray entry sits by the transport controls, ahead of the separator",
      _menu_texts[_idx - 1] == "Next Track" and _menu_texts[_idx + 1] == "", _menu_texts)
t2 = tray_harness(mod.STOP_AFTER_ALWAYS)
act2 = stop_entry(t2)
check("L13 a fresh menu opened later still reports the live state",
      act2.text() == "Stop After Current (Always)", act2.text())

# ---------------------------------------------------------------------------
# M. a new search lands the reader at the first row; a redraw of the same list
#    does not move them, and does not discard a prefetch decided for it.
# ---------------------------------------------------------------------------

class ReadingHarness:
    _on_search_results = mod.MainApp._on_search_results
    _reset_results_scroll = mod.MainApp._reset_results_scroll
    invalidate_next_track_prefetch = mod.MainApp.invalidate_next_track_prefetch
    _arm_stop_after_for_new_search = mod.MainApp._arm_stop_after_for_new_search
    _stream_track_in_progress = mod.MainApp._stream_track_in_progress
    _thumbnail_cache_lock = mod.MainApp._thumbnail_cache_lock
    _drop_thumbnail_cache = mod.MainApp._drop_thumbnail_cache
    _warm_search_streams = mod.MainApp._warm_search_streams
    _start_stream_warm = mod.MainApp._start_stream_warm
    set_stop_after_current = mod.MainApp.set_stop_after_current
    _update_stop_after_ui = mod.MainApp._update_stop_after_ui

    def _forget_playback_box(self):
        """No-op. The coloured-row pass was added to _on_search_results() after this
        harness was written, and the harness rows are not coloured by it here."""

    def _clear_thumb_hover(self):
        """No-op. The play-button pass was added to _on_search_results() after this harness was
        written, and none of the harness rows here is the row a pointer is on."""

    def save_config(self):
        """No-op stand-in for the settings write a stop-after click performs."""

r = ReadingHarness()
_r_area = mod.QScrollArea()
_r_container = mod.QWidget()
r.results_vbox = mod.QVBoxLayout(_r_container)
_r_area.setWidget(_r_container)
_r_area.setWidgetResizable(True)
# A scroll range exists only once the pane has been laid out for a real viewport, so the
# harness shows it - parked far off screen, where a probe should not be looked at.
_r_area.resize(320, 180)
_r_area.move(-32000, -32000)
_r_area.show()
r.results_area = _r_area
_r_videos = [{"id": f"vid{i}", "title": f"Track {i}", "duration": "3:40"} for i in range(40)]
r.search_btn = mod.QPushButton()
r.show_thumbnails = False
r.search_results = []
r.statuses = []
r._on_status_update = lambda *a, **k: r.statuses.append(a[0])
r.lazy_load_visible_results = lambda: None
r.update_queue_all_checkbox_state = lambda: None
r._prefetch_decision = None
r._prefetch_busy = set()
r._prefetch_lock = threading.Lock()
r._prefetch_trigger_key = None
r._prefetched_streams = {}
r._prefetch_threads = set()
# The stop-after state a new search may arm, plus everything the arming reads to
# decide whether a stream is in progress. Nothing is playing when M begins, so
# M1-M7 are unaffected by it.
r.stop_after_current = mod.STOP_AFTER_OFF
r._search_stop_after_track = None
r.current_video_id = None
r._is_loading_stream = False
r._pending_fetch_id = None
r.vlc_player = None
r.stop_after_btn = mod.QPushButton()
# A search that lands starts resolving its first rows on threads, exactly as the read-ahead between
# tracks does. The harness stands in for the resolving and records the rows it was asked for, so the
# landing can be checked for what it starts without a yt-dlp process being run by a probe.
r._warmed = []


def _record_warm(vid_id):
    r._warmed.append(vid_id)
    with r._prefetch_lock:
        r._prefetch_busy.discard(vid_id)


r._prefetch_stream_worker = _record_warm


def _pump():
    # The scroll range follows the layout, and the layout settles over a couple of event
    # rounds - which is exactly why the app re-checks the pane after lazy loading.
    for _ in range(4):
        qapp.processEvents()

_pump()

r._on_search_results(_r_videos, False)
_r_bar = _r_area.verticalScrollBar()
_pump()
_r_bar.setValue(400)
_pump()
check("M1 the results pane can be scrolled at all", _r_bar.value() == 400,
      (_r_bar.minimum(), _r_bar.maximum()))

r._prefetch_decision = {"next_id": "vid1", "next_title": "Track 1", "url": "prefetched://vid1"}
r._prefetched_streams["vid1"] = ("prefetched://vid1", "UA", time.time())
r._on_search_results(_r_videos, False, reset_view=False)
_pump()
check("M2 a redraw keeps the reader where they were reading", _r_bar.value() == 400, _r_bar.value())
check("M3 a redraw keeps the prefetch decided for the same list",
      bool(r._prefetch_decision) and r._prefetch_decision["next_id"] == "vid1")

r._on_search_results(_r_videos, False)
_pump()
check("M4 a new search puts the reader back at the first row", _r_bar.value() == 0, _r_bar.value())
check("M5 a new search drops the successor decided for the list it replaced",
      r._prefetch_decision is None and "vid1" not in r._prefetched_streams)
check("M6 the rebuilt list is the one search produced", len(r.search_results) == 40)

_r_bar.setValue(250)
_pump()
r._on_search_results(r.search_results, False, reset_view=False)   # thumbnail-toggle path
_pump()
check("M7 a redraw leaves the reader on the row they were on",
      _r_bar.value() == 250, _r_bar.value())

# M8-M12: the same real _on_search_results, but with a stream on the player - which
# is the situation a new search now has to make a decision about.
r.current_video_id = "vid0"
r.vlc_player = FakePlayer(mod.vlc.State.Playing, ms=40000, length=100000)
r.stop_after_current = mod.STOP_AFTER_OFF
r._search_stop_after_track = None
r._on_search_results(_r_videos, False)
check("M8 a new search while a stream plays arms the one-shot stop",
      r.stop_after_current == mod.STOP_AFTER_ONCE, r.stop_after_current)
check("M9 the arming names the track that was playing",
      r._search_stop_after_track == "vid0", r._search_stop_after_track)
check("M10 the player-bar button reads once",
      r.stop_after_btn.property("stop_after_state") == "once",
      r.stop_after_btn.property("stop_after_state"))
check("M11 the status line says why the state changed",
      any("Stop after current" in s and "last one" in s for s in r.statuses), r.statuses[-3:])
r.stop_after_current = mod.STOP_AFTER_OFF
r._search_stop_after_track = None
r._on_search_results(r.search_results, False, reset_view=False)   # redraw with a stream still playing
_pump()
check("M12 a redraw of the same list arms nothing",
      r.stop_after_current == mod.STOP_AFTER_OFF and r._search_stop_after_track is None,
      (r.stop_after_current, r._search_stop_after_track))

# M13-M14b: the same landing, doing the thing that makes the first click quick. The listener's own
# observation, and the measurement beside it: a track whose URL had been resolved ahead of time starts
# in the time libVLC takes to open it, while a first click out of a fresh search waits the whole yt-dlp
# ask - 5.0 s to 6.3 s on 11 Dec 2026, and nothing tried on the command line got it below that (see
# STREAM_CLI_PREFER_IPV4). So the ask is started as the results land, before anybody has decided which
# row they are going to click.
check("M13 a search that lands starts resolving its first rows before anybody has clicked one",
      wait_for(lambda: len(r._warmed) >= 2)
      and set(r._warmed[:2]) == {"vid0", "vid1"}, r._warmed)
r._warmed.clear()
r._prefetch_busy.clear()
_warm_rows = [{"id": f"warm{i}", "title": f"Warm {i}"} for i in range(6)]
r._on_search_results(_warm_rows, False, reset_view=False)
check("M14 a redraw of the list already on screen asks for nothing",
      not [w for w in r._warmed if w.startswith("warm")], r._warmed)
r._on_search_results(_warm_rows, False)
_warms_landed = wait_for(lambda: len([w for w in r._warmed if w.startswith("warm")])
                         >= mod.PREFETCH_WARM_ROWS)
_warmed_new = [w for w in r._warmed if w.startswith("warm")]
check("M14b while a search that lands resolves the rows it warms, and no rows beyond the warming limit",
      _warms_landed and len(_warmed_new) == mod.PREFETCH_WARM_ROWS
      and set(_warmed_new) == {"warm%d" % i for i in range(mod.PREFETCH_WARM_ROWS)}, r._warmed)

# ---------------------------------------------------------------------------
# N. a new search lands while a stream is playing. Before this change the track
#    already playing carried its index into the new list, so finishing it dropped
#    the listener into the middle of the search they had just run.
# ---------------------------------------------------------------------------
print("=" * 72)
print("N. arming 'stop after current' when a search lands on a playing stream")
patch_resolve()

NEW_LIST = [{"id": f"new{i}", "title": f"New {i}"} for i in range(5)]


def live_app(mode=mod.STOP_AFTER_OFF, state=None, vid="vid0", loading=False,
             shadow_play=True):
    """A real MainApp instance with a stream on the player, ready for a search to land."""
    app = make_app(index=0, vid=vid, mode=mode, shadow_play=shadow_play)
    app._search_stop_after_track = None
    app._is_loading_stream = loading
    app.vlc_player = FakePlayer(state if state is not None else mod.vlc.State.Playing,
                                ms=40000, length=100000)
    return app


app = live_app()
armed = app._arm_stop_after_for_new_search()
check("N1 a search that lands on a playing stream arms 'once'",
      armed is True and app.stop_after_current == mod.STOP_AFTER_ONCE, app.stop_after_current)
check("N2 the arming belongs to the track that was playing",
      app._search_stop_after_track == "vid0", app._search_stop_after_track)
check("N3 the player-bar button reports it",
      app.stop_after_btn.props.get("stop_after_state") == "once", app.stop_after_btn.props)
check("N4 the status line reports it",
      any("once" in text.lower() for text, _p, _c in app.status_messages), app.status_messages)

app = live_app(state=mod.vlc.State.Paused)
check("N5 a paused stream is armed too - resumed, it advances just the same",
      app._arm_stop_after_for_new_search() is True and app.stop_after_current == mod.STOP_AFTER_ONCE)

app = live_app(state=mod.vlc.State.Opening, loading=True)
app._pending_fetch_id = "vid7"
check("N6 a stream still being resolved is armed for that stream",
      app._arm_stop_after_for_new_search() is True and app._search_stop_after_track == "vid7",
      app._search_stop_after_track)

app = live_app(vid="local")
check("N7 a local file is left alone - a search does not replace the folder list",
      app._arm_stop_after_for_new_search() is False and app.stop_after_current == mod.STOP_AFTER_OFF
      and app._search_stop_after_track is None)

_refused_states = {}
for _state in (mod.vlc.State.Stopped, mod.vlc.State.Ended):
    app = live_app(state=_state)
    _refused_states[_state] = (app._arm_stop_after_for_new_search() is False
                               and app.stop_after_current == mod.STOP_AFTER_OFF)
check("N8 a stopped track arms nothing, and so does the id left behind by a finished one",
      all(_refused_states.values()), _refused_states)

app = live_app(state=mod.vlc.State.NothingSpecial, vid=None)
check("N10 with nothing ever played nothing is armed",
      app._arm_stop_after_for_new_search() is False and app.stop_after_current == mod.STOP_AFTER_OFF)

app = live_app(mode=mod.STOP_AFTER_ALWAYS)
check("N11 a state the user chose by clicking is never overwritten",
      app._arm_stop_after_for_new_search() is False and app.stop_after_current == mod.STOP_AFTER_ALWAYS
      and app._search_stop_after_track is None)

app = live_app(mode=mod.STOP_AFTER_ONCE)
check("N12 the same for a 'once' the user chose himself",
      app._arm_stop_after_for_new_search() is False and app._search_stop_after_track is None)

# The reported bug itself: the list is replaced under the track that is playing.
app = live_app()
armed_now = app._arm_stop_after_for_new_search()
app.search_results = NEW_LIST       # what a new search does to the list
app.playback_index = 0              # still the row of the list the track came from
app.vlc_player = FakePlayer(mod.vlc.State.Ended, ms=100000, length=100000)
app.update_player_ui()
check("N13 the armed track ends as the last one of its own list",
      armed_now and app.started == [], app.started)
check("N14 nothing from the new search played",
      not any(video["id"].startswith("new") for video, _nav in app.started), app.started)
check("N15 the one-shot spent itself and the marker went with it",
      app.stop_after_current == mod.STOP_AFTER_OFF and app._search_stop_after_track is None,
      (app.stop_after_current, app._search_stop_after_track))

app = live_app()
app.search_results = NEW_LIST
app.playback_index = 0
app.vlc_player = FakePlayer(mod.vlc.State.Ended, ms=100000, length=100000)
app.update_player_ui()
check("N16 control - left unarmed the finished track walks into the new list",
      len(app.started) == 1 and app.started[0][0]["id"] == "new1", app.started)

app = live_app()
app._arm_stop_after_for_new_search()
RESOLVE_CALLS.clear()
app.vlc_player = FakePlayer(mod.vlc.State.Playing, ms=80000, length=100000)  # 20 s left
app.update_player_ui()
time.sleep(0.3)
check("N17 an armed track is read ahead for too - a listener who armed a stop still presses Next",
      wait_for(lambda: "vid1" in RESOLVE_CALLS) and app.stop_after_current == mod.STOP_AFTER_ONCE
      and app._search_stop_after_track == "vid0",
      (RESOLVE_CALLS, app.stop_after_current, app._search_stop_after_track))

app = live_app(shadow_play=False)
app._arm_stop_after_for_new_search()
app.search_results = NEW_LIST
app.play_result(NEW_LIST[2])        # the user picks a row of the new search
check("N18 picking a track spends an arming that was not about it",
      app.stop_after_current == mod.STOP_AFTER_OFF and app._search_stop_after_track is None,
      (app.stop_after_current, app._search_stop_after_track))
check("N19 the track he picked plays, and is free to advance afterwards",
      wait_for(lambda: app.playback_started_signal.calls != []), app.playback_started_signal.calls)

app = live_app(shadow_play=False)
app._arm_stop_after_for_new_search()
app.play_result({"id": "vid0", "title": "Track 0"})   # the armed track, started again
check("N20 starting the armed track itself keeps its arming",
      app.stop_after_current == mod.STOP_AFTER_ONCE and app._search_stop_after_track == "vid0",
      (app.stop_after_current, app._search_stop_after_track))

app = live_app(shadow_play=False)
app._arm_stop_after_for_new_search()
app.search_results = NEW_LIST
app.play_next()                     # a manual Next always advances
check("N21 a manual Next releases an arming it was never meant to stop",
      app.stop_after_current == mod.STOP_AFTER_OFF, app.stop_after_current)
check("N22 and the successor of the new list plays",
      wait_for(lambda: app.playback_started_signal.calls != []), app.playback_started_signal.calls)

LOCAL = [{"is_dir": False, "path": "C:/fake/one.mp3", "name": "one.mp3"}]
app = live_app(shadow_play=False)
app._arm_stop_after_for_new_search()
app.current_local_items = LOCAL
app._on_local_click(LOCAL[0])
check("N23 a file from the local pane is not the track the arming belonged to",
      app.stop_after_current == mod.STOP_AFTER_OFF and app._search_stop_after_track is None)
app = live_app(mode=mod.STOP_AFTER_ALWAYS, shadow_play=False)
app.current_local_items = LOCAL
app._on_local_click(LOCAL[0])
check("N24 a state the user set by hand survives a local start",
      app.stop_after_current == mod.STOP_AFTER_ALWAYS, app.stop_after_current)

app = live_app()
app._arm_stop_after_for_new_search()
app.cycle_stop_after_current()      # the search armed once; this click means always
check("N25 clicking the button after a search takes the state out of its hands",
      app.stop_after_current == mod.STOP_AFTER_ALWAYS and app._search_stop_after_track is None,
      (app.stop_after_current, app._search_stop_after_track))
app.search_results = NEW_LIST
app.play_result(NEW_LIST[0])
check("N26 and it stays armed when a new track starts",
      app.stop_after_current == mod.STOP_AFTER_ALWAYS, app.stop_after_current)
unpatch()

print("W. the wiring, read as source text")
_search_head = _source[_source.index("def _on_search_results"):][:2400]
check("W1 a new search arms the one-shot for the track playing",
      "_arm_stop_after_for_new_search()" in _search_head, _search_head[:400])
check("W2 only a search that was just run arms it - the call sits in the reset_view branch",
      "if reset_view:" in _search_head and "_arm_stop_after_for_new_search()" in _search_head
      and _search_head.index("if reset_view:") < _search_head.index("_arm_stop_after_for_new_search()"))
check("W3 picking a track releases an arming that is not its own",
      "self._release_search_stop_after(vid_id)" in _source[_source.index("def play_result"):][:1500])
check("W4 starting a local file releases it too",
      'self._release_search_stop_after("local")' in _source[_source.index("def _on_local_click"):][:2200])
check("W5 a finished track spends the arming whoever set it",
      "_search_stop_after_track = None" in _source[_source.index("def _finish_stop_after_current"):][:1700])
check("W6 clicking the button takes the state away from the search",
      "_search_stop_after_track = None" in _source[_source.index("def cycle_stop_after_current"):][:800])
check("W7 the arming is initialised with the rest of the player state",
      "_search_stop_after_track = None" in _source[_source.index("self.stop_after_current = STOP_AFTER_OFF"):][:900])
check("W8 a state the user chose is never overwritten",
      "!= STOP_AFTER_OFF:\n            return False" in _source[_source.index("def _arm_stop_after_for_new_search"):][:1800])
check("W9 local playback is never armed",
      'vid_id == "local"' in _source[_source.index("def _stream_track_in_progress"):][:1700])
check("W10 a paused stream counts as in progress",
      "vlc.State.Paused" in _source[_source.index("def _stream_track_in_progress"):][:1700])
check("W11 a stream still being resolved counts as in progress",
      "_is_loading_stream" in _source[_source.index("def _stream_track_in_progress"):][:1700])
# W12 was retired in the 3.5 modularisation. It asked that yt_msd_gui.pyx carry the .pyw
# text so a compiled build could not ship a stale .pyd. There is no compiled build any more:
# the program is now a package of plain modules, so the promise W12 guarded no longer exists
# to guard. The label is left out rather than re-used, per this suite's own rule.

# ---------------------------------------------------------------------------
# X. keeping one track playing when its stream URL stops answering
# ---------------------------------------------------------------------------
print("=" * 72)
print("X. a stream URL that stops answering is noticed, and reloaded as the same track")
patch_resolve()


def stream_app(vid="vid0", ms=40000, length=100000, state=None, url="https://example.test/loaded",
               age=0.0, moved=1.0, dead=False, attempts=0, renew_age=None, is_playing=True,
               mode=mod.STOP_AFTER_OFF, shadow_play=False, listened=True, resuming=False,
               probe=None):
    """A track sitting on the player, loaded from a stream URL `age` seconds after it was
    resolved, whose reported position last moved `moved` seconds ago (None - never moved).

    Those two numbers are all the app has to work with: libVLC never says a URL expired.
    `listened` is whether anybody has ever heard this media advancing - which is the only case
    where the age of a URL is on its own a reason to re-resolve it - and `resuming` is a track
    the listener stopped and has not yet heard advancing again. `probe` is what has been heard of
    the media a reload put on the player: None when nothing is owed, -1 when the fresh media has
    not reported a position yet, a number for the position its listening was measured from."""
    state = mod.vlc.State.Playing if state is None else state
    app = live_app(state=state, vid=vid, mode=mode, shadow_play=shadow_play)
    app.vlc_player = FakePlayer(state, ms=ms, length=length)
    app._loaded_stream = (vid, url, "probe-agent", 0.0)
    app._loaded_stream_at = time.monotonic() - age
    app._stream_moved_at = None if moved is None else (time.monotonic() - moved)
    app._stream_resuming = resuming
    app._stream_listened = listened
    app._stream_seen_ms = ms
    app._stream_dead = dead
    app._stream_refetch_attempts = attempts
    app._stream_renew_probe_ms = probe
    app._finished_track = False        # the MainApp these fixtures are built with __new__ would
    app._finished_track_armed_under = mod.STOP_AFTER_OFF   # have had these from __init__
    app._replay_in_flight = False
    app._stream_renew_started_at = None if renew_age is None else (time.monotonic() - renew_age)
    app.is_playing = is_playing
    app.advances = []
    app.play_next = lambda: app.advances.append(app.playback_index + 1)
    return app


check("X1 a stream is given half an hour before a scrub or a Play re-resolves it",
      mod.STREAM_URL_MAX_AGE == 30 * 60, mod.STREAM_URL_MAX_AGE)
check("X2 a position that has stood still for eight seconds counts as a dead stream",
      mod.STREAM_STALL_SECONDS == 8, mod.STREAM_STALL_SECONDS)
check("X3 a dead stream reloads itself three times at most, then waits for the listener",
      mod.STREAM_REFETCH_LIMIT == 3, mod.STREAM_REFETCH_LIMIT)
check("X4 a track ending 15 seconds short of its own length did not finish",
      mod.STREAM_END_SLACK_MS == 15000, mod.STREAM_END_SLACK_MS)

app = stream_app(age=120.0, moved=1.0)
check("X5 a track loaded a minute ago is not due for anything",
      app._stream_needs_renew() is False)
app = stream_app(age=3600.0, moved=1.0)
check("X6 an hour-old stream that is still advancing is left alone",
      app._stream_needs_renew() is False)
app = stream_app(age=3600.0, moved=None)
check("X7 an hour-old stream whose position has stopped moving is due",
      app._stream_needs_renew() is True)
RESOLVE_CALLS.clear()
app = stream_app(age=0.0, moved=mod.STREAM_STALL_SECONDS + 5, renew_age=1.0)
app.update_player_ui()
check("X8 a young stream whose position has stopped moving is noticed by the watchdog",
      app._stream_dead is True and RESOLVE_CALLS == [], (app._stream_dead, RESOLVE_CALLS))
check("X8a and once it is noticed dead, a scrub goes to the same decision",
      app._stream_needs_renew() is True)
app = stream_app(vid="local")
app._loaded_stream = None
check("X9 a file on disk is never re-fetched - nothing about it expires",
      app._stream_needs_renew() is False)
app = stream_app(age=3600.0, moved=None)
app._is_loading_stream = True
check("X10 nothing in this block acts while a track is still being fetched",
      app._stream_needs_renew() is False)

RESOLVE_CALLS.clear()
app = stream_app(age=60.0, moved=1.0)
app.on_seek(5000)
check("X11 scrubbing a healthy stream scrubs the media, as it always did",
      app.vlc_player.positions == [0.5] and RESOLVE_CALLS == [], (app.vlc_player.positions, RESOLVE_CALLS))
check("X12 and nothing is queued for it", app._pending_stream_seek_frac is None)

RESOLVE_CALLS.clear()
app = stream_app(age=3600.0, moved=None)
app.on_seek(7500)      # the listener drags the bar to three quarters
wait_for(lambda: app.stream_refreshed_signal.calls)
check("X13 scrubbing a dead stream re-resolves it instead of doing nothing",
      RESOLVE_CALLS == ["vid0"], RESOLVE_CALLS)
check("X14 the scrubbed-to position is queued for the fresh media",
      app._pending_stream_seek_frac == 0.75, app._pending_stream_seek_frac)
check("X15 the dying media is not asked for a scrub it cannot answer",
      app.vlc_player.positions == [], app.vlc_player.positions)
check("X16 the refresh is what the status line says",
      any("Re-fetching stream" in text for text, _p, _c in app.status_messages), app.status_messages)
check("X17 it finished and reported itself",
      wait_for(lambda: app.stream_refreshed_signal.calls) and app.stream_refreshed_signal.calls[0][0] is True,
      app.stream_refreshed_signal.calls)
check("X18 fresh media for the same video is what the player got",
      app.vlc_player.media.url == "https://example.test/prefetched", app.vlc_player.media.url)
app.update_player_ui()
check("X19 the scrub lands once the fresh media answers",
      app.vlc_player.positions == [0.75], app.vlc_player.positions)
check("X20 and only once", (app.update_player_ui(), app.vlc_player.positions == [0.75])[1])
check("X21 the queue empties itself", app._pending_stream_seek_frac is None)

RESOLVE_CALLS.clear()
app = stream_app(ms=523000, length=900000, age=3600.0,
                 moved=mod.STREAM_STALL_SECONDS + 3)   # 8:43 into a 15:00 track, and it froze
app.update_player_ui()
check("X22 a position that has stopped moving while the track is wanted playing is noticed",
      any("stopped responding" in text and "Play will reload it" in text
          for text, _p, _c in app.status_messages),
      app.status_messages)
check("X22a and nothing whatsoever is fetched about it - the player still reports this media Playing",
      app._stream_dead is True and RESOLVE_CALLS == [] and app.vlc_player.media is None,
      (app._stream_dead, RESOLVE_CALLS, app.vlc_player.media))
check("X23 the same track is re-resolved the moment the listener asks, and by nothing before that",
      app._stream_needs_renew() is True and (app.toggle_playback() or True)
      and wait_for(lambda: RESOLVE_CALLS) and RESOLVE_CALLS == ["vid0"], RESOLVE_CALLS)
check("X24 it finished", wait_for(lambda: app.stream_refreshed_signal.calls))
app.update_player_ui()
check("X25 the track resumes where it stopped rather than from the start",
      app.vlc_player.times == [523000], app.vlc_player.times)
check("X26 the same track is still the track - one long buffer, not the song started again",
      (app.current_video_id, app.playback_index) == ("vid0", 0))
RESOLVE_CALLS.clear()
app = stream_app(age=3600.0, moved=None)   # a media the watchdog has never seen move yet
app.update_player_ui()
check("X22b a media not yet seen moving is given its stall clock, not an instant verdict",
      app._stream_moved_at is not None and app._stream_dead is False and RESOLVE_CALLS == [],
      (app._stream_dead, RESOLVE_CALLS))

RESOLVE_CALLS.clear()
app = stream_app(age=3600.0, moved=None, is_playing=False, state=mod.vlc.State.Playing)
app.update_player_ui()
check("X27 a track left paused is not a dead stream and reloads nothing",
      RESOLVE_CALLS == [] and app._stream_dead is False, (RESOLVE_CALLS, app._stream_dead))

RESOLVE_CALLS.clear()
app = stream_app(age=3600.0, state=mod.vlc.State.Error)
app.update_player_ui()
check("X28 vlc.State.Error is noticed too - the other face of a dead URL",
      any("stopped responding" in text and "reloading" in text for text, _p, _c in app.status_messages),
      app.status_messages)
check("X28a and it is reloaded like any other dead stream",
      wait_for(lambda: RESOLVE_CALLS) and RESOLVE_CALLS == ["vid0"]
      and wait_for(lambda: app.stream_refreshed_signal.calls), (RESOLVE_CALLS,))
RESOLVE_CALLS.clear()
app = stream_app(age=30.0, state=mod.vlc.State.Error, renew_age=1.0)
app.update_player_ui()
check("X28b the Error state keeps marking it dead every tick it takes to get a fresh URL",
      app._stream_dead is True and RESOLVE_CALLS == [], (app._stream_dead, RESOLVE_CALLS))

RESOLVE_CALLS.clear()
app = stream_app(state=mod.vlc.State.Error)
app.update_player_ui()
wait_for(lambda: app.stream_refreshed_signal.calls)
app.vlc_player.state = mod.vlc.State.Playing
app.vlc_player.ms = 61000
app._stream_seen_ms = -1
app.update_player_ui()
check("X29 a stream that came back on its own is no longer held to be dead - and the reload it cost is still spent, because the fresh media has only just reported a position",
      app._stream_dead is False and app._stream_refetch_attempts == 1
      and app._stream_renew_probe_ms == 61000,
      (app._stream_dead, app._stream_refetch_attempts, app._stream_renew_probe_ms))
app.vlc_player.ms = 61000 + mod.STREAM_RENEW_OK_MS - 1
app.update_player_ui()
check("X29b one millisecond short of the distance that proves the new media is really being heard, and the spent try is not handed back",
      app._stream_refetch_attempts == 1 and app._stream_renew_probe_ms == 61000,
      (app._stream_refetch_attempts, app._stream_renew_probe_ms))
app.vlc_player.ms = 61000 + mod.STREAM_RENEW_OK_MS
app.update_player_ui()
check("X29c the same media carrying the listener that distance is the proof: the try is handed back, and the probe is spent along with it",
      app._stream_refetch_attempts == 0 and app._stream_renew_probe_ms is None,
      (app._stream_refetch_attempts, app._stream_renew_probe_ms))

RESOLVE_CALLS.clear()
app = stream_app(age=3600.0, moved=None, renew_age=1.0)   # a re-fetch ran a second ago
app.on_seek(3000)
check("X30 a dragged seek bar does not become a fetch storm - the cooldown holds",
      RESOLVE_CALLS == [] and app.vlc_player.positions == [0.3], (RESOLVE_CALLS, app.vlc_player.positions))
check("X31 and the scrub itself is still honoured", app._pending_stream_seek_frac is None)

RESOLVE_CALLS.clear()
app = stream_app(age=3600.0, moved=None)
for _ in range(20):                      # one hundred sliderMoved signals is the realistic number
    app.on_seek(2000)
wait_for(lambda: app.stream_refreshed_signal.calls)
app.on_seek(4000)
check("X32 twenty drags across a dead stream cost one yt-dlp call",
      RESOLVE_CALLS == ["vid0"], RESOLVE_CALLS)

RESOLVE_CALLS.clear()
# Driven by the stream's own report of failure, which is the one verdict still reloaded by itself:
# a stalled position is no longer an automatic fetch at all (see X22a), so it is not the thing that
# can run a track's allowance of tries out.
app = stream_app(state=mod.vlc.State.Error, attempts=mod.STREAM_REFETCH_LIMIT)
app.update_player_ui()
check("X33 a track that cannot be reloaded stops trying, rather than fetching forever",
      RESOLVE_CALLS == [], RESOLVE_CALLS)
check("X34 and says so plainly enough that the listener knows to pick it again",
      any("would not reload" in text and "pick the track" in text for text, _p, _c in app.status_messages),
      app.status_messages)
RESOLVE_CALLS.clear()
app = stream_app(age=3 * 3600, moved=None, is_playing=False)   # left paused for three hours
app.toggle_playback()
wait_for(lambda: RESOLVE_CALLS)
check("X35 a track left paused past the life of its URL is picked up by the play button",
      RESOLVE_CALLS == ["vid0"] and app.is_playing is True and app.play_btn.text == "\uE769",
      (RESOLVE_CALLS, app.is_playing, app.play_btn.text))
check("X35b a Play press is not held by the cooldown a dragged seek bar had to wait out",
      wait_for(lambda: app.stream_refreshed_signal.calls), app.stream_refreshed_signal.calls)

RESOLVE_CALLS.clear()
app = stream_app(ms=40000, length=900000, state=mod.vlc.State.Ended)   # died 14 minutes early
app.update_player_ui()
wait_for(lambda: RESOLVE_CALLS)
check("X36 a stream that gave out mid-track is not taken as a track that finished",
      RESOLVE_CALLS == ["vid0"] and app.advances == [], (RESOLVE_CALLS, app.advances))
check("X37 the playlist does not walk on while the listener was still hearing it",
      app.playback_index == 0 and app.current_video_id == "vid0", (app.playback_index, app.current_video_id))
RESOLVE_CALLS.clear()
app = stream_app(ms=900000, length=900000, state=mod.vlc.State.Ended)  # a real ending
app.update_player_ui()
check("X38 a track that genuinely finished still advances to the next one",
      app.advances == [1] and RESOLVE_CALLS == [], (app.advances, RESOLVE_CALLS))
RESOLVE_CALLS.clear()
app = stream_app(ms=120000, length=900000, state=mod.vlc.State.Ended)
app._loaded_stream = None               # a file on disk that stopped where it stopped
app.update_player_ui()
check("X39 a local file is never treated as a died stream",
      app.advances == [1] and RESOLVE_CALLS == [], (app.advances, RESOLVE_CALLS))

RESOLVE_CALLS.clear()
RESOLVE_HOLD[0] = 0.4          # keeps the self-heal in flight across the tick being checked
# What a self-heal leaves alone is proved on a stream that reports its own failure - the only thing
# that still reloads itself now, since a stalled position is never fetched by itself (see X22a).
app = stream_app(mode=mod.STOP_AFTER_ONCE, state=mod.vlc.State.Error)
app.is_shuffled = True
app.shuffle_history = [0, 2]
app._prefetch_decision = ("vid0", 3, {"id": "vid3"})
app.update_player_ui()
wait_for(lambda: app.stream_refreshed_signal.calls)
RESOLVE_HOLD[0] = 0.0
check("X40 a self-heal leaves the shuffle history where it was",
      app.shuffle_history == [0, 2], app.shuffle_history)
check("X41 leaves the stop-after state armed as the listener set it",
      app.stop_after_current == mod.STOP_AFTER_ONCE, app.stop_after_current)
check("X42 leaves the successor already decided for this track",
      app._prefetch_decision is not None and app._prefetch_decision[1] == 3, app._prefetch_decision)
check("X43 and holds the ending rather than spending it mid-swap",
      app._ended_trigger is True and app.advances == [], (app._ended_trigger, app.advances))

RESOLVE_CALLS.clear()
RESOLVE_HOLD[0] = 0.4
app = stream_app(age=3600.0, moved=None, is_playing=False)
app.toggle_playback()
wait_for(lambda: app._stream_refetching)
app.toggle_playback()          # pressed again while the re-fetch is still running
check("X44 a second Play during a re-fetch does not fight the dying media",
      app.vlc_player.paused is None and app.vlc_player.played == 0,
      (app.vlc_player.paused, app.vlc_player.played))
check("X45 it only means play it when it lands",
      app.is_playing is True and app._pending_stream_pause is False,
      (app.is_playing, app._pending_stream_pause))
wait_for(lambda: app.stream_refreshed_signal.calls)
RESOLVE_HOLD[0] = 0.0

patch_resolve(fail=True)
RESOLVE_CALLS.clear()
app = stream_app(age=3600.0, moved=None)
app.on_seek(5000)
check("X46 a re-fetch that itself fails is reported rather than swallowed",
      wait_for(lambda: app.stream_refreshed_signal.calls) and app.stream_refreshed_signal.calls[0][0] is False,
      app.stream_refreshed_signal.calls)
check("X47 the listener is told to pick the track",
      (app._on_stream_refreshed(False, "Track 0") or True)
      and any("Could not re-fetch" in text for text, _p, _c in app.status_messages), app.status_messages)
check("X48 the app is not left thinking a fetch is still running",
      app._stream_refetching is False and app._is_loading_stream is False,
      (app._stream_refetching, app._is_loading_stream))
check("X49 the queued position is not left to pounce minutes later",
      app._pending_stream_seek_frac is not None and app._pending_stream_seek_at is not None)
patch_resolve()

RESOLVE_CALLS.clear()
app = live_app(shadow_play=False)
app.play_result(app.search_results[1])
check("X50 starting a track records what the player was loaded with",
      wait_for(lambda: app.playback_started_signal.calls) and app._loaded_stream[0] == "vid1"
      and app._loaded_stream[1] == "https://example.test/prefetched"
      and app._loaded_stream[2] == "probe-agent", app._loaded_stream)
app._prefetched_streams["vid2"] = ("https://example.test/ahead", "probe-agent", time.monotonic() - 40)
app.play_result(app.search_results[2])
check("X51 a stream read ahead of time carries the age it already has",
      wait_for(lambda: len(app.playback_started_signal.calls) == 2) and app._loaded_stream[3] >= 40.0,
      app._loaded_stream)
app = live_app(shadow_play=False)
app.current_local_items = LOCAL
app._on_local_click(LOCAL[0])
check("X52 a local file leaves the watchdog watching nothing",
      app._loaded_stream is None, app._loaded_stream)
RESOLVE_CALLS.clear()
app.update_player_ui()
check("X53 so a file that is scrubbed is only ever scrubbed",
      RESOLVE_CALLS == [], RESOLVE_CALLS)

check("X54 the player timer is what runs the watchdog",
      "_watch_stream_liveness(state, ms)" in _source[_source.index("def update_player_ui"):][:1600])
check("X55 and a queued position lands from the same timer",
      "_apply_pending_stream_seek()" in _source[_source.index("def update_player_ui"):][:2400])
check("X56 an ending is read as an ending only after it is checked for being short",
      "_stream_ended_short(total_ms, ms)" in _source[_source.index("def update_player_ui"):][:2400])
check("X57 a scrub goes through the same decision",
      "_stream_needs_renew()" in _source[_source.index("def on_seek"):][:1400])
check("X58 a Play press goes through it too",
      "_renew_loaded_stream(force=True)" in _source[_source.index("def toggle_playback"):][:1800])
check("X59 the refresh runs on its own thread like every other yt-dlp call does",
      "threading.Thread(target=bg_renew" in _source)
check("X60 and only its result is reported to the window",
      "stream_refreshed_signal = Signal(bool, str)" in _source
      and "self.stream_refreshed_signal.connect(self._on_stream_refreshed)" in _source)
check("X61 the watchdog state is initialised with the rest of the player state",
      "self._loaded_stream = None" in _source[_source.index("self._prefetched_streams = {}"):][:1800])

# ---------------------------------------------------------------------------
# Y. a stream the listener paused used to be re-fetched the moment it was played again:
#    the stall clock had kept counting through the pause, so the first tick reporting
#    Playing convicted the track on the position it had left behind before the pause -
#    before the stream had had the chance to reconnect, and for a stream that was still
#    perfectly playable.
# ---------------------------------------------------------------------------
print("=" * 72)
print("Y. a pause is not a stall, and a stream that still answers is never re-fetched")
patch_resolve()
RESOLVE_HOLD[0] = 0.0

check("Y1 a resumed track gets a longer clock than one that has been running",
      mod.STREAM_RESUME_GRACE > mod.STREAM_STALL_SECONDS,
      (mod.STREAM_STALL_SECONDS, mod.STREAM_RESUME_GRACE))

RESOLVE_CALLS.clear()
app = stream_app(ms=40000, length=100000, age=60.0, moved=1.0)     # playing, and advancing
app.toggle_playback()                                              # the listener pauses it
check("Y2 the pause holds the stall clock and marks the track a resumed one",
      app._stream_moved_at is None and app._stream_resuming is True and app._stream_dead is False,
      (app._stream_moved_at, app._stream_resuming, app._stream_dead))
for _ in range(5):                    # thirty seconds of paused ticks, reporting no new position
    app.update_player_ui()
check("Y3 nothing is convicted while the listener has the track stopped",
      app._stream_dead is False and RESOLVE_CALLS == [], (app._stream_dead, RESOLVE_CALLS))
app.toggle_playback()                          # Play, thirty seconds on from the pause
app.vlc_player.state = mod.vlc.State.Playing   # libVLC reports Playing, still at 40000 ms: reconnecting
for _ in range(4):
    app.update_player_ui()
check("Y4 the resume is a play() and nothing else - no yt-dlp call and no new media",
      app.vlc_player.played == 1 and app.vlc_player.media is None and RESOLVE_CALLS == [],
      (app.vlc_player.played, app.vlc_player.media, RESOLVE_CALLS))
check("Y5 the resumed stream is not convicted on the position it left behind",
      app._stream_dead is False and app._stream_resuming is True,
      (app._stream_dead, app._stream_resuming))
check("Y6 the stall clock is armed again at the first tick worth watching",
      app._stream_moved_at is not None and (time.monotonic() - app._stream_moved_at) < 1.0,
      app._stream_moved_at)
app.vlc_player.ms = 45000             # the stream caught up, as it always could
app.update_player_ui()
check("Y7 the first moving position pays for the grace and the track is an ordinary one",
      app._stream_resuming is False and app._stream_seen_ms == 45000 and app._stream_dead is False,
      (app._stream_resuming, app._stream_seen_ms, app._stream_dead))

RESOLVE_CALLS.clear()
RESOLVE_HOLD[0] = 1.0        # would hold a self-heal in flight; none is allowed to start from here
app = stream_app(ms=40000, length=100000, age=60.0,
                 moved=mod.STREAM_STALL_SECONDS + 4, resuming=True)   # resumed, still for 12 s
app.update_player_ui()
check("Y8 a resumed track inside its grace is not convicted",
      app._stream_dead is False and RESOLVE_CALLS == [], (app._stream_dead, RESOLVE_CALLS))
app._stream_moved_at = time.monotonic() - (mod.STREAM_RESUME_GRACE + 3)   # ...and still for 23 s
app.update_player_ui()
check("Y9 a resumed track still past its grace is convicted - and convicted is all it is",
      app._stream_dead is True and RESOLVE_CALLS == [], (app._stream_dead, RESOLVE_CALLS))
check("Y10 and it is the same track on the player, not the playlist moved on",
      (app.current_video_id, app.playback_index) == ("vid0", 0))
RESOLVE_HOLD[0] = 0.0

RESOLVE_CALLS.clear()
app = stream_app(ms=40000, length=100000, age=60.0, moved=mod.STREAM_STALL_SECONDS + 3)  # never paused
app.update_player_ui()
check("Y11 a stream that stopped moving while it had been playing all along is still convicted at once",
      app._stream_dead is True and app._stream_resuming is False,
      (app._stream_dead, app._stream_resuming))
check("Y11a and a conviction the player disagrees with is never a fetch of that track",
      RESOLVE_CALLS == [] and app.stream_refreshed_signal.calls == [],
      (RESOLVE_CALLS, app.stream_refreshed_signal.calls))

RESOLVE_CALLS.clear()
app = stream_app(ms=40000, length=100000, age=60.0, moved=None,
                 state=mod.vlc.State.Paused, is_playing=False)
app.on_seek(6000)
check("Y12 scrubbing a paused stream whose URL is still young scrubs the media, nothing else",
      app.vlc_player.positions == [0.6] and RESOLVE_CALLS == [],
      (app.vlc_player.positions, RESOLVE_CALLS))

RESOLVE_CALLS.clear()
app = stream_app(ms=40000, length=100000, age=90.0, moved=1.0)
app.toggle_playback()                 # pause it
for _ in range(5):
    app.update_player_ui()            # thirty seconds of paused ticks
app.on_seek(3000)                     # and the listener drags the bar while it is paused
app.toggle_playback()                 # then plays it again
app.vlc_player.state = mod.vlc.State.Playing
for _ in range(4):
    app.update_player_ui()
check("Y13 pause, scrub, resume: the stream on the player is left exactly where it is",
      RESOLVE_CALLS == [] and app._stream_dead is False and app.is_playing is True,
      (RESOLVE_CALLS, app._stream_dead, app.is_playing))

app = stream_app(age=3600.0, moved=100.0, dead=True)
app.vlc_player.ms = 61000     # not the position the watchdog last recorded: this media is advancing again
check("Y14 a stream that is measurably advancing is not due for a new URL, even an old one held dead",
      app._stream_is_playing_now() is True and app._stream_needs_renew() is False,
      (app._stream_is_playing_now(), app._stream_needs_renew(), app._stream_dead))
app = stream_app(age=3600.0, moved=1.0, state=mod.vlc.State.Paused, is_playing=False)
check("Y15 a paused stream is not a provably playing one", app._stream_is_playing_now() is False)
_opening = stream_app(age=3600.0, moved=1.0, state=mod.vlc.State.Opening)
app = stream_app(age=3600.0, moved=1.0, state=mod.vlc.State.Error)
check("Y16 neither a stream reporting vlc.State.Error nor one still opening counts as provably playing",
      app._stream_is_playing_now() is False and _opening._stream_is_playing_now() is False)
app = stream_app(vid="local")
app._loaded_stream = None
check("Y18 a file on disk is never asked", app._stream_is_playing_now() is False)
app = stream_app(age=3600.0, moved=1.0)
app._is_loading_stream = True
check("Y19 nor is a track whose fetch is already running", app._stream_is_playing_now() is False)
app = stream_app(age=3600.0, moved=None, listened=False)   # preloaded at start up and never played
check("Y20 an hour-old URL on a stream nobody has ever heard advancing is still not due",
      app._stream_needs_renew() is False, app._stream_needs_renew())

RESOLVE_CALLS.clear()
app = stream_app(age=30.0, state=mod.vlc.State.Error, is_playing=False)
app.update_player_ui()
check("Y21 an Error on a track the listener stopped says so without re-fetching anything",
      app._stream_dead is True and RESOLVE_CALLS == []
      and any("Play will reload it" in text for text, _p, _c in app.status_messages),
      (RESOLVE_CALLS, app.status_messages))
app.toggle_playback()
check("Y22 and the play button re-resolves that same track when it is asked for",
      wait_for(lambda: RESOLVE_CALLS) and RESOLVE_CALLS == ["vid0"]
      and app.current_video_id == "vid0" and app.is_playing is True,
      (RESOLVE_CALLS, app.current_video_id, app.is_playing))

check("Y23 the watchdog holds the clock while the listener has the track stopped",
      "self._stream_resuming = True" in _method_source("def _watch_stream_liveness"))
check("Y24 the play button holds it too, for a pause and a Play inside one timer tick",
      "self._stream_resuming = True" in _source[_source.index("def toggle_playback"):][:3200])
check("Y25 every re-resolution a listener asks for is refused by the playing check first",
      "if self._stream_is_playing_now():" in _source[_source.index("def _stream_needs_renew"):][:3200])
check("Y26 fresh media does not inherit a resumed track's grace",
      "self._stream_resuming = False" in _method_source("def _note_loaded_stream"))
check("Y27 the grace is a constant, in the same commented block as the window it replaces",
      "STREAM_RESUME_GRACE = 20" in _source
      and "STREAM_RESUME_GRACE" in _source[:_source.index("STREAM_SEEK_RESTORE_TIMEOUT")])

# ---------------------------------------------------------------------------
# The hard gate in front of every re-resolution the app starts by itself: while libVLC reports
# the media on the player as Playing, this app does not fetch that track. The listener's own Play
# press and seek bar are still answered - a frozen stream answers neither of them - and a stream
# that reports its own failure (vlc.State.Error, or an ending well short of its length) still
# reloads itself, because neither of those is the player saying the track is playing.
# ---------------------------------------------------------------------------
RESOLVE_CALLS.clear()
_gate = stream_app(ms=40000, length=100000, age=60.0, moved=None)   # Playing, and stuck at 40 s
check("Y28 the gate asks only what the player reports, so a Playing media passes it however stale",
      _gate._player_says_playing() is True)
_gate.vlc_player.state = mod.vlc.State.Ended
check("Y29 an ending - the other thing this app reloads by itself - does not pass it",
      _gate._player_says_playing() is False)
_gate.vlc_player.state = mod.vlc.State.Error
check("Y30 neither does a stream reporting its own failure", _gate._player_says_playing() is False)
_gate.vlc_player.state = mod.vlc.State.Playing
_gate.vlc_player.get_state = lambda: (_ for _ in ()).throw(RuntimeError("the player will not answer"))
check("Y31 and a player that will not answer is not one that reports anything",
      _gate._player_says_playing() is False)

RESOLVE_CALLS.clear()
_gate2 = stream_app(ms=40000, length=100000, age=3600.0, dead=True,
                    moved=mod.STREAM_STALL_SECONDS + 3)   # held dead, still reporting Playing
check("Y32 a stream held dead while the player still says Playing is never fetched by the app",
      _gate2._recover_stream_if_possible() is False and RESOLVE_CALLS == [],
      (_gate2._stream_dead, RESOLVE_CALLS))
check("Y33 and the listener's own ask is still answered: the same app re-resolves it on request",
      (_gate2.toggle_playback() or True) and wait_for(lambda: RESOLVE_CALLS)
      and RESOLVE_CALLS == ["vid0"], RESOLVE_CALLS)

RESOLVE_CALLS.clear()
_gate3 = stream_app(ms=40000, length=100000, age=3600.0, moved=mod.STREAM_STALL_SECONDS + 3)
_gate3.vlc_player.state = mod.vlc.State.Error     # the stream saying it failed, instead of Playing
check("Y34 the same refusal is not applied to a stream that reports its own failure",
      _gate3._recover_stream_if_possible() is True and wait_for(lambda: RESOLVE_CALLS == ["vid0"]),
      RESOLVE_CALLS)
_err = stream_app(ms=40000, length=100000, age=3600.0, state=mod.vlc.State.Error)
_err.update_player_ui()
check("Y35 and that one is still said as a reload, which is what a stall may no longer say",
      any("stopped responding" in text and "reloading it" in text
          for text, _p, _c in _err.status_messages),
      _err.status_messages)

_stall = stream_app(ms=40000, length=100000, age=3600.0,
                    moved=mod.STREAM_STALL_SECONDS + 3)   # and the player still says Playing
_stall.update_player_ui()
check("Y35b while the stall the player disagrees with is said as a promise about the play button",
      any("stopped responding" in text and "Play will reload it" in text
          for text, _p, _c in _stall.status_messages)
      and not any("reloading it" in text for text, _p, _c in _stall.status_messages),
      _stall.status_messages)

check("Y36 the gate is the first question _recover_stream_if_possible asks",
      "if self._player_says_playing():"
      in _source[_source.index("def _recover_stream_if_possible"):][:3000])
check("Y37 and the stall verdict is the one that marks the stream dead without asking to reload it",
      "self._mark_stream_dead(auto=False)" in _method_source("def _watch_stream_liveness")
      and "self._mark_stream_dead()\n            self._recover_stream_if_possible()"
      in _method_source("def _watch_stream_liveness"))

unpatch()

# ---------------------------------------------------------------------------
# Z. a track that runs to its end is held on the player, and both the button and a
#    scrubbed bar mean "this track again" - because a media libVLC has finished with
#    answers neither a seek nor a resume, and dragging the bar back after an ending used
#    to do nothing at all.
# ---------------------------------------------------------------------------
print("Z. a finished track is held, and the play button becomes the way to hear it again")
patch_resolve()
RESOLVE_HOLD[0] = 0.0

try:                                                     # a caption only counts if this machine's
    from PySide6.QtGui import QFont, QFontMetrics        # font can draw it, and the published
    from PySide6.QtWidgets import QApplication           # chart's "Replay" (U+E76A) provably
    QApplication.instance() or QApplication([])          # cannot - see the AI Readme gotcha
    _metrics = QFontMetrics(QFont("Segoe MDL2 Assets", 14))
    _replay_drawn = _metrics.inFontUcs4(ord(mod.REPLAY_GLYPH))
    _chart_replay_drawn = _metrics.inFontUcs4(0xE76A)
except Exception:
    _replay_drawn = _chart_replay_drawn = True

check("Z1 the replay caption is a glyph this machine's Segoe MDL2 Assets can draw",
      _replay_drawn, mod.REPLAY_GLYPH)
check("Z2 and it is not the chart's own 'Replay' codepoint, which this font has no glyph for",
      not _chart_replay_drawn and mod.REPLAY_GLYPH != chr(0xE76A), mod.REPLAY_GLYPH)
check("Z3 play, pause and replay are three different captions on the one button",
      len({mod.PLAY_GLYPH, mod.PAUSE_GLYPH, mod.REPLAY_GLYPH}) == 3)


def finished_app(mode=mod.STOP_AFTER_OFF, index=4, ms=100000, length=100000, age=60.0,
                 attempts=0, local=False, decision=None):
    """A track that has just run to the end of itself, `age` seconds after its URL was resolved,
    at `index` in a five-track list - the last row by default, which is the case where nothing
    can advance and the listener is left holding a finished track. It stopped at its own reported
    length, so this is a track that finished rather than a stream that gave up early (see
    _stream_ended_short), and `attempts` is how many self-healing reloads it spent getting here."""
    app = stream_app(ms=ms, length=length, age=age, moved=1.0, mode=mode, attempts=attempts,
                     state=mod.vlc.State.Ended)
    app.playback_index = index
    app.shuffle_history = [index]
    app._prefetch_decision = decision
    app._finished_track = False        # every real MainApp has this from __init__; this one is
    app._finished_track_armed_under = mod.STOP_AFTER_OFF   # built by __new__, so it is put here
    app._replay_in_flight = False
    if local:
        app._loaded_stream = None
    return app


app = finished_app(decision=("vid0", 9, {"id": "vid9"}))
app.update_player_ui()
check("Z4 a track that ends with nothing after it is held on the player",
      app._finished_track is True and app.advances == [], (app._finished_track, app.advances))
check("Z5 held means stopped: the button never claims a pause for a media that is not playing",
      app.is_playing is False and app.play_btn.text == mod.REPLAY_GLYPH,
      (app.is_playing, app.play_btn.text))
check("Z6 the button says what a press of it would now do",
      bool(app.play_btn.tooltips) and "Replay" in app.play_btn.tooltips[-1], app.play_btn.tooltips)
check("Z7 the same track is still the track: nothing about it moved",
      (app.current_video_id, app.playback_index) == ("vid0", 4),
      (app.current_video_id, app.playback_index))
check("Z8 the successor readied for the finished track is dropped", app._prefetch_decision is None)
for _ in range(4):
    app.update_player_ui()
check("Z9 the hold is not re-spent on every player tick, and holds no re-fetch",
      app._finished_track is True and app.advances == [] and app.is_playing is False)
app10 = finished_app(index=0)
app10.update_player_ui()
check("Z10 a track with a successor after it still advances and is never held",
      app10.advances == [1] and app10._finished_track is False, (app10.advances, app10._finished_track))
app11 = finished_app(mode=mod.STOP_AFTER_ONCE)
app11.update_player_ui()
check("Z11 'stop after current' holds the finished track as it always did, and holds a replay",
      app11._finished_track is True and app11.advances == []
      and app11.play_btn.text == mod.REPLAY_GLYPH, (app11.advances, app11.play_btn.text))
app12 = finished_app(mode=mod.STOP_AFTER_ALWAYS)
app12.update_player_ui()
check("Z12 'always' stays armed, and holds every track it stops",
      app12._finished_track is True and app12.stop_after_current == mod.STOP_AFTER_ALWAYS,
      (app12._finished_track, app12.stop_after_current))

RESOLVE_CALLS.clear()
app = finished_app(mode=mod.STOP_AFTER_ONCE)
app.update_player_ui()
media_before = app.vlc_player.media
app.toggle_playback()
check("Z13 the replay re-resolves the track rather than replaying the media it finished on, and that fresh stream is what the player is given",
      wait_for(lambda: RESOLVE_CALLS) and RESOLVE_CALLS == ["vid0"]
      and wait_for(lambda: app.vlc_player.media is not None)
      and app.vlc_player.media is not media_before
      and app.vlc_player.media.url == "https://example.test/prefetched",
      (RESOLVE_CALLS, app.vlc_player.media))
check("Z14 it is the same video on the same row: the playlist never moved",
      (app.current_video_id, app.playback_index) == ("vid0", 4) and app.advances == [],
      (app.current_video_id, app.playback_index, app.advances))
check("Z15 the hold is over, and the button is a pause button while the replay runs",
      app._finished_track is False and app.is_playing is True and app.play_btn.text == mod.PAUSE_GLYPH,
      (app._finished_track, app.is_playing, app.play_btn.text))
check("Z16 a replay asks for the top of the track, not for the end the finished media last reported",
      app._pending_stream_seek_frac == 0.0 and app._pending_stream_seek_ms is None,
      (app._pending_stream_seek_frac, app._pending_stream_seek_ms))
check("Z17 the replayed track is still the last one its listener said it was",
      app.stop_after_current == mod.STOP_AFTER_ONCE, app.stop_after_current)
plain = finished_app()
plain.update_player_ui()
check("Z18 a hold remembers the state it was made under, and an ordinary hold remembers none",
      app._finished_track_armed_under == mod.STOP_AFTER_ONCE
      and plain._finished_track_armed_under == mod.STOP_AFTER_OFF,
      (app._finished_track_armed_under, plain._finished_track_armed_under))
check("Z19 replaying under 'always' leaves it armed and puts nothing back",
      app12._replay_finished_track() is True and app12.stop_after_current == mod.STOP_AFTER_ALWAYS,
      app12.stop_after_current)
RESOLVE_CALLS.clear()
RESOLVE_HOLD[0] = 0.4            # keeps the re-fetch in flight while the allowance is read
app = finished_app(mode=mod.STOP_AFTER_ONCE, attempts=mod.STREAM_REFETCH_LIMIT)
app.update_player_ui()
check("Z20 a track that had used up its automatic reloads is not refused when it is asked for again",
      app._replay_finished_track() is True and app._stream_refetch_attempts == 1,
      app._stream_refetch_attempts)
check("Z20b the ask is what starts the re-fetch the watchdog would no longer have started",
      wait_for(lambda: RESOLVE_CALLS) and RESOLVE_CALLS == ["vid0"], RESOLVE_CALLS)
RESOLVE_HOLD[0] = 0.0
wait_for(lambda: app.stream_refreshed_signal.calls)
check("Z20c and the fresh media the listener is left with is not treated as a healed stream: the replay's try is still spent, and nothing has been heard from the new media yet",
      app._stream_refetch_attempts == 1 and app._stream_renew_probe_ms == -1,
      (app._stream_refetch_attempts, app._stream_renew_probe_ms))
app._watch_stream_liveness(mod.vlc.State.Playing, 12000)
check("Z20d the first position the replayed track's new media reports is where its listening is measured from, and repays nothing",
      app._stream_refetch_attempts == 1 and app._stream_renew_probe_ms == 12000,
      (app._stream_refetch_attempts, app._stream_renew_probe_ms))
app._watch_stream_liveness(mod.vlc.State.Playing, 12000 + mod.STREAM_RENEW_OK_MS)
check("Z20e half a minute of that media later the allowance is back, so the track can still heal itself",
      app._stream_refetch_attempts == 0 and app._stream_renew_probe_ms is None,
      (app._stream_refetch_attempts, app._stream_renew_probe_ms))
RESOLVE_CALLS.clear()

app = finished_app(mode=mod.STOP_AFTER_ONCE)
app.update_player_ui()
app.on_seek(2500)                              # the bar dragged back to a quarter of the way in
check("Z21 dragging the bar back after an ending re-resolves the track instead of doing nothing",
      wait_for(lambda: RESOLVE_CALLS) and RESOLVE_CALLS == ["vid0"], RESOLVE_CALLS)
check("Z22 the place the bar was dragged to is the place the fresh media is asked for",
      app._pending_stream_seek_frac == 0.25, app._pending_stream_seek_frac)
check("Z23 and the listener is playing again, with the hold gone",
      app.is_playing is True and app.play_btn.text == mod.PAUSE_GLYPH and app._finished_track is False,
      (app.is_playing, app.play_btn.text, app._finished_track))
wait_for(lambda: app.stream_refreshed_signal.calls)
app.vlc_player = FakePlayer(mod.vlc.State.Playing, ms=0, length=100000)
app.update_player_ui()
check("Z24 the fresh media lands at that position on the first tick that reports Playing",
      bool(app.vlc_player.positions) and app.vlc_player.positions[-1] == 0.25,
      app.vlc_player.positions)
RESOLVE_CALLS.clear()

app = finished_app(mode=mod.STOP_AFTER_ONCE, local=True)
app.update_player_ui()
played_before = app.vlc_player.played
check("Z25 a file on disk that finished is held the same way a stream is",
      app._finished_track is True and app.play_btn.text == mod.REPLAY_GLYPH)
app.toggle_playback()
check("Z26 and replaying it needs no re-fetch: libVLC is asked to restart the same media",
      RESOLVE_CALLS == [] and app.vlc_player.played == played_before + 1
      and app.is_playing is True, (RESOLVE_CALLS, app.vlc_player.played, app.is_playing))

patch_resolve(fail=True)
RESOLVE_CALLS.clear()
app = finished_app(mode=mod.STOP_AFTER_ONCE)
app.update_player_ui()
app.toggle_playback()
check("Z27 a replay whose re-fetch fails is reported rather than swallowed",
      wait_for(lambda: app.stream_refreshed_signal.calls)
      and app.stream_refreshed_signal.calls[0][0] is False, app.stream_refreshed_signal.calls)
app._on_stream_refreshed(False, "Track 0")
check("Z28 and the button goes back to being the replay it was",
      app._finished_track is True and app.play_btn.text == mod.REPLAY_GLYPH
      and app.is_playing is False, (app._finished_track, app.play_btn.text, app.is_playing))
check("Z29 it leaves nothing pretending a fetch is still running",
      app._stream_refetching is False and app._is_loading_stream is False)
patch_resolve()
RESOLVE_CALLS.clear()
RESOLVE_HOLD[0] = 0.0

app = finished_app(mode=mod.STOP_AFTER_ONCE)
app.update_player_ui()
app.play_result(app.search_results[1])      # the listener picks another row while the hold is armed
check("Z30 picking another track ends the hold the moment that track's media arrives",
      wait_for(lambda: app.playback_started_signal.calls) and app._finished_track is False
      and app.playback_started_signal.calls[0][1] == "vid1" and app._pending_fetch_id == "vid1",
      (app._finished_track, app.playback_started_signal.calls))

RESOLVE_CALLS.clear()
RESOLVE_HOLD[0] = 0.4
app = finished_app(mode=mod.STOP_AFTER_ONCE)
app.update_player_ui()
app.toggle_playback()
wait_for(lambda: app.stream_refreshed_signal.calls)
RESOLVE_HOLD[0] = 0.0
RESOLVE_CALLS.clear()
app.vlc_player = FakePlayer(mod.vlc.State.Ended, ms=100000, length=100000)
app._ended_trigger = False
app._has_played_current = True
app.is_playing = True
app.update_player_ui()                      # the replayed track has now run to its end as well
check("Z31 the replayed track is stopped after itself again, and held with a replay again",
      app.advances == [] and RESOLVE_CALLS == [] and app._finished_track is True
      and app.play_btn.text == mod.REPLAY_GLYPH, (app.advances, RESOLVE_CALLS, app.play_btn.text))
check("Z32 the one-shot spent itself back to off, with the hold still remembering it was made under one",
      app.stop_after_current == mod.STOP_AFTER_OFF
      and app._finished_track_armed_under == mod.STOP_AFTER_ONCE,
      (app.stop_after_current, app._finished_track_armed_under))
RESOLVE_CALLS.clear()
app.toggle_playback()
check("Z33 the replay keeps working every time it is pressed",
      wait_for(lambda: RESOLVE_CALLS) and RESOLVE_CALLS == ["vid0"] and app._finished_track is False,
      (RESOLVE_CALLS, app._finished_track))
RESOLVE_CALLS.clear()

check("Z34 the tray entry says what the player-bar button says",
      '"Replay Track"' in _source
      and "_finished_track" in _source[_source.index("# Play / Pause Action"):][:400])
check("Z35 a scrub goes through the finished-media verdict before libVLC is asked for anything",
      "_player_media_is_finished()" in _source[_source.index("def on_seek"):][:1400])
check("Z36 so does a Play press, and so does the Space key that reaches it",
      "_replay_finished_track()" in _source[_source.index("def toggle_playback"):][:900])
check("Z37 a replay re-resolves the loaded stream rather than rewinding the media it finished on",
      "_renew_loaded_stream(force=True)" in _source[_source.index("def _replay_finished_track"):][:3000])
_ended_branch = _source[_source.index("elif state == vlc.State.Ended"):]
_ended_branch = _ended_branch[:_ended_branch.index("if total_ms > 0:")]
check("Z38 the hold is armed by the same pass that decides not to advance, and that decision uses the read-ahead's own look-ahead",
      "_hold_finished_track(" in _ended_branch
      and "self._next_playback_preview() is None" in _ended_branch)
_note_block = _source[_source.index("def _note_loaded_stream"):][:3000]
_hold_block = _source[_source.index("def _hold_finished_track"):][:1600]
check("Z40 anything arriving on the player ends the hold, and arming a hold ends any replay still marked in flight",
      "self._finished_track = False" in _note_block and "self._replay_in_flight = False" in _note_block
      and "self._replay_in_flight = False" in _hold_block)
# "With the rest of the player state" means inside the same constructor, so the window this check
# reads is the constructor itself - from the `def` above the anchor to the `def` below it - rather
# than a fixed run of characters after one assignment. Wave 6 moved the constructor into
# yt_msd/ui/bootstrap.py, where what follows that assignment is not what followed it in the .pyw.
_init_at = _source.index("self._pending_stream_seek_at = None")
_init_block = _source[_source.rindex("\n    def ", 0, _init_at):_source.index("\n    def ", _init_at)]
check("Z41 and the hold state is initialised with the rest of the player state",
      "self._finished_track = False" in _init_block and "self._replay_in_flight = False" in _init_block)
check("Z42 the three captions are named constants in one block, one place sets that button, and nothing else captions it",
      all(name in _source[:_source.index("STOP_AFTER_OFF = 0")]
          for name in ("PLAY_GLYPH", "PAUSE_GLYPH", "REPLAY_GLYPH"))
      and _source.count("self.play_btn.setText(") == 0 and "btn.setText(REPLAY_GLYPH)" in _source
      and "btn.setText(PAUSE_GLYPH if getattr(self, 'is_playing', False) else PLAY_GLYPH)" in _source)
check("Z44 nothing in the replay block acts while a fetch or a refresh owns the player",
      "self._stream_is_switching()" in _source[_source.index("def _player_media_is_finished"):][:2000]
      and "self._stream_is_switching()" in _source[_source.index("def _replay_finished_track"):][:3000])

RESOLVE_CALLS.clear()
app = stream_app(ms=40000, length=900000, state=mod.vlc.State.Ended, age=3600.0, moved=None,
                 dead=True, attempts=mod.STREAM_REFETCH_LIMIT)      # died 14 minutes in, and the
app._has_played_current = False                                      # watchdog's reloads ran out
app._finished_track = False
app.update_player_ui()
check("Z45 a stream that gave out part-way through is not offered back as a replay, because the verdict is not taken from vlc.State.Ended on its own",
      app._finished_track is False and app.play_btn.text != mod.REPLAY_GLYPH
      and app.advances == [] and app._player_media_is_finished() is False,
      (app._finished_track, app.play_btn.text, app.advances, app._player_media_is_finished()))
RESOLVE_HOLD[0] = 0.4          # keeps the reload this press started in flight while it is read
app.toggle_playback()
check("Z47 the ask is what starts the reload the watchdog had given up on",
      app._stream_refetch_attempts == 1 and app.is_playing is True
      and app._stream_renew_started_at is not None,
      (app._stream_refetch_attempts, app.is_playing, app._stream_renew_started_at))
check("Z48 and it picks the track up where it stopped, not from 0:00",
      wait_for(lambda: RESOLVE_CALLS) and RESOLVE_CALLS == ["vid0"]
      and app._pending_stream_seek_ms == 40000 and app._pending_stream_seek_frac is None,
      (RESOLVE_CALLS, app._pending_stream_seek_ms, app._pending_stream_seek_frac))
RESOLVE_HOLD[0] = 0.0
wait_for(lambda: app.stream_refreshed_signal.calls)
check("Z48b and the fresh media that arrived does not start with a clean allowance: a stream that gave out part-way through has to be worth half a minute of listening before it may heal itself again",
      app._stream_refetch_attempts == 1 and app._stream_renew_probe_ms == -1,
      (app._stream_refetch_attempts, app._stream_renew_probe_ms))
app.vlc_player.state = mod.vlc.State.Playing
app.vlc_player.ms = 40000
app._stream_seen_ms = -1
app.update_player_ui()
check("Z48c where the Play press asked it to resume is where the listening is measured from, and the first position alone repays nothing",
      app._stream_refetch_attempts == 1 and app._stream_renew_probe_ms == 40000,
      (app._stream_refetch_attempts, app._stream_renew_probe_ms))
app.vlc_player.ms = 40000 + mod.STREAM_RENEW_OK_MS
app.update_player_ui()
check("Z48d and half a minute further on, the track that answered the press gets its allowance back",
      app._stream_refetch_attempts == 0 and app._stream_renew_probe_ms is None,
      (app._stream_refetch_attempts, app._stream_renew_probe_ms))
RESOLVE_CALLS.clear()

app = stream_app(ms=40000, length=900000, state=mod.vlc.State.Ended, age=3600.0, moved=None,
                 dead=True, attempts=mod.STREAM_REFETCH_LIMIT)
app._has_played_current = True
app._finished_track = False
app.playback_index = 4
app.shuffle_history = [4]
app.update_player_ui()
check("Z49 a short-ended stream whose reloads ran out still advances, as it always did",
      app.advances == [5] and app._finished_track is False
      and app.play_btn.text != mod.REPLAY_GLYPH, (app.advances, app._finished_track, app.play_btn.text))
app50 = stream_app(ms=40000, length=900000, state=mod.vlc.State.Ended, age=3600.0, moved=None,
                   dead=True, attempts=mod.STREAM_REFETCH_LIMIT, mode=mod.STOP_AFTER_ONCE)
app50._has_played_current = True
app50._finished_track = False
app50.playback_index = 4
app50.update_player_ui()
check("Z50 the stop-after state is still spent on such a track, holds it, and holds no replay",
      app50.stop_after_current == mod.STOP_AFTER_OFF and app50._finished_track is False
      and app50.advances == [] and app50.is_playing is False
      and app50.play_btn.text != mod.REPLAY_GLYPH,
      (app50.stop_after_current, app50._finished_track, app50.advances, app50.play_btn.text))
check("Z51 only a media that genuinely reached its end can be held for replay",
      "finished = not self._stream_ended_short(total_ms, ms)" in _source
      and "elif finished and self._next_playback_preview() is None" in _source)

patch_resolve(fail=True)
RESOLVE_CALLS.clear()
app = stream_app(ms=40000, length=900000, state=mod.vlc.State.Ended, age=3600.0, moved=None,
                 dead=True, attempts=mod.STREAM_REFETCH_LIMIT - 1)
app._has_played_current = False
app._finished_track = False
app.update_player_ui()
app.toggle_playback()                                  # a Play press, so the reload is tried again
wait_for(lambda: app.stream_refreshed_signal.calls)
app._on_stream_refreshed(False, "Track 0")
check("Z53 a failed self-heal of a stream that died part-way through is not dressed up as a replay",
      app._finished_track is False and app._replay_in_flight is False
      and app.play_btn.text != mod.REPLAY_GLYPH,
      (app._finished_track, app._replay_in_flight, app.play_btn.text))
patch_resolve()
RESOLVE_CALLS.clear()
RESOLVE_HOLD[0] = 0.0

RESOLVE_CALLS.clear()
RESOLVE_HOLD[0] = 0.4
app = finished_app(mode=mod.STOP_AFTER_ONCE)
app.update_player_ui()
app.toggle_playback()
check("Z54 a replay is marked as in flight while its media is on the way",
      app._replay_in_flight is True and wait_for(lambda: app.stream_refreshed_signal.calls),
      app._replay_in_flight)
RESOLVE_HOLD[0] = 0.0
check("Z55 and the flag is gone with the media that arrives, leaving a replay that is replayable",
      app._replay_in_flight is False and app._finished_track is False
      and app._replay_finished_track() is True, (app._replay_in_flight, app._finished_track))
RESOLVE_HOLD[0] = 0.0
RESOLVE_CALLS.clear()

unpatch()

# ---------------------------------------------------------------------------
# AA. A stream URL fetch that a newer pick has made pointless is stopped rather than run out.
#     Only the yt-dlp process is faked here. The registry, the kill, and the error a killed
#     fetch raises are the real ones from the .pyw, and nothing here spawns a process or touches
#     the network.
# ---------------------------------------------------------------------------
print("AA. a superseded stream fetch is stopped")
_REAL_SUBPROCESS = seam.original("subprocess")
_REAL_FIND_YTDLP = seam.original("find_yt_dlp_executable")

SPAWNED = []          # every stand-in process this suite has been asked to produce


class FakeProc:
    """A yt-dlp run willing to be killed. communicate() stalls until something kills it, and
    reports how many stream resolutions were registered at the moment it was asked to run. It
    answers with the (stdout, stderr) pair a real Popen answers with."""

    def __init__(self, payload='{"url": "https://example.test/fetched",'
                              ' "http_headers": {"User-Agent": "probe-agent"}}', stall=1.2):
        self.payload = payload
        self.stall = stall
        self.kills = 0
        self.returncode = 0
        self.vid_id = ""
        self.registered_while_running = None

    def kill(self):
        self.kills += 1

    def communicate(self, timeout=None):
        self.registered_while_running = len(mod._stream_fetches)
        deadline = time.time() + self.stall
        while time.time() < deadline and not self.kills:
            time.sleep(0.01)
        return self.payload, ""


def fake_popen(args, **kwargs):
    proc = FakeProc()
    proc.vid_id = next((str(a).split("v=")[-1] for a in args if "watch?v=" in str(a)), "")
    SPAWNED.append(proc)
    return proc


# Only Popen is replaced, because Popen is the thing under test. Everything else a
# subprocess module offers - run, DEVNULL, PIPE, STARTUPINFO, TimeoutExpired - stays
# the genuine one. This matters more now than it did: the seam patches `subprocess`
# in every module that imports it, including the audio helpers, which call
# subprocess.run for real. A stand-in written for one yt-dlp function would break
# them, and the breakage would show up as a check about something else entirely.
FAKE_SUBPROCESS = seam.partial_module(_REAL_SUBPROCESS, Popen=fake_popen)

seam.patch("subprocess", FAKE_SUBPROCESS)
seam.patch("find_yt_dlp_executable", lambda: "fake-yt-dlp")



def attempt_resolve(vid_id):
    try:
        return ("resolved", _REAL_RESOLVE(vid_id))
    except BaseException as exc:
        return ("raised", type(exc).__name__)


SPAWNED.clear()
aa_single = attempt_resolve("vidSolo")
check("AA1 a stream resolution is registered while its yt-dlp is running",
      aa_single[0] == "resolved" and SPAWNED[-1].registered_while_running == 1,
      (aa_single, SPAWNED[-1].registered_while_running))
check("AA2 a resolution that has finished is not left in the registry",
      mod._stream_fetches == [], mod._stream_fetches)

SPAWNED.clear()
aa_threads = {}
for _tag, _vid in (("kept", "vidKeep"), ("dropped", "vidDrop")):
    threading.Thread(target=lambda t=_tag, v=_vid: aa_threads.__setitem__(t, attempt_resolve(v)),
                     daemon=True).start()
wait_for(lambda: len(mod._stream_fetches) == 2)
by_vid = {p.vid_id: p for p in SPAWNED}
aa_stopped = mod.cancel_stream_fetches(keep_vid_id="vidKeep")
check("AA3 a resolution for a track that has been superseded is stopped",
      aa_stopped == 1 and by_vid["vidDrop"].kills == 1, (aa_stopped, by_vid["vidDrop"].kills))
check("AA4 the resolution of the track that is still wanted is left to finish",
      by_vid["vidKeep"].kills == 0, by_vid["vidKeep"].kills)
_aa_dropped = wait_for(lambda: "dropped" in aa_threads)
check("AA5 the stopped resolution ends as superseded, not as a track that failed to resolve",
      _aa_dropped and aa_threads["dropped"] == ("raised", "StreamFetchSupersededError"), aa_threads)
check("AA6 and it is dropped from the registry while the kept one is still there",
      wait_for(lambda: [e["vid_id"] for e in mod._stream_fetches] == ["vidKeep"]),
      mod._stream_fetches)
by_vid["vidKeep"].kills = 1        # lets the keeper out of its stall without cancelling it
check("AA7 the kept resolution finishes with the URL it was asked for",
      wait_for(lambda: "kept" in aa_threads) and aa_threads["kept"][0] == "resolved"
      and aa_threads["kept"][1][0] == "https://example.test/fetched", aa_threads)
check("AA8 nothing is left registered once both resolutions are done",
      wait_for(lambda: mod._stream_fetches == []), mod._stream_fetches)

SPAWNED.clear()
mod.run_yt_dlp_json(["--flat-playlist", "--no-playlist", "ytsearch5:some artist"])
check("AA9 an extraction run - a search - is not cancellable as a stream fetch is",
      SPAWNED[-1].registered_while_running == 0 and mod._stream_fetches == [],
      (SPAWNED[-1].registered_while_running, mod._stream_fetches))
check("AA10 the stopping is asked for in one place, and keeps one named track",
      _source.count("def cancel_stream_fetches(keep_vid_id=None):") == 1
      and _source.count("def _cancel_superseded_stream_fetches(self, keep_vid_id=None):") == 1)

patch_resolve()
app = make_app(shadow_play=False)
obsolete = FakeProc(stall=0.0)
obsolete.vid_id = "vid9"
own_fetch = FakeProc(stall=0.0)
own_fetch.vid_id = "vid0"
mod._stream_fetches.extend([{"proc": obsolete, "vid_id": "vid9", "superseded": False},
                            {"proc": own_fetch, "vid_id": "vid0", "superseded": False}])
app._stream_refetching = True
app.play_result(app.search_results[0])
check("AA11 picking a track stops a stream fetch that belongs to another track",
      obsolete.kills == 1, obsolete.kills)
check("AA12 and leaves its own fetch - the one its prefetched URL may still arrive through - alone",
      own_fetch.kills == 0, own_fetch.kills)
check("AA13 and releases the refresh flag a stopped reload of the replaced track was holding",
      app._stream_refetching is False, app._stream_refetching)
mod._stream_fetches.clear()
unpatch()

app = make_app(shadow_play=False)
app._loaded_stream = ("vid0", "https://example.test/old", "probe-agent", time.monotonic())


def superseded_resolve(vid_id):
    time.sleep(0.3)     # long enough for the refresh to be seen in flight, then stopped
    raise mod.StreamFetchSupersededError("superseded by a newer pick")


seam.patch("resolve_stream_url", superseded_resolve)
app._renew_loaded_stream(force=True)
check("AA14 a reload of the track on the player is held as in flight while it runs",
      app._stream_refetching is True, app._stream_refetching)
check("AA15 a reload stopped by a newer pick releases that flag and reports no failure",
      wait_for(lambda: app._stream_refetching is False) and app.stream_refreshed_signal.calls == [],
      (app._stream_refetching, app.stream_refreshed_signal.calls))
unpatch()

_search_window = _source[_source.index("def perform_search"):][:1700]
_play_window = _source[_source.index("def play_result"):][:4000]
_dl_window = _source[_source.index("def download_single"):][:5000]
check("AA16 a new search is what stops the fetches it supersedes, keeping the playing track's",
      "keep = keep_fetch_vid_id or getattr(self, 'current_video_id', None)" in _search_window
      and "self._cancel_superseded_stream_fetches(keep_vid_id=keep)" in _search_window)
check("AA17 the search also lets go of the track the player was waiting on",
      "self._pending_fetch_id = None" in _search_window
      and "self._is_loading_stream = False" in _search_window)
check("AA18 a restore that fetches and re-searches back to back keeps its own fetch",
      "def perform_search(self, is_playlist=False, keep_fetch_vid_id=None):" in _source
      and "self.perform_search(is_playlist=is_pl, keep_fetch_vid_id=v_id)" in _source)
check("AA19 picking a track asks for the stopping, keeping its own resolution",
      "self._cancel_superseded_stream_fetches(keep_vid_id=vid_id)" in _play_window)
check("AA20 the play path, the retry loop and the reload path all read superseded as not a failure",
      _source.count("except StreamFetchSupersededError:") == 3,
      _source.count("except StreamFetchSupersededError:"))
check("AA21 a batch announces itself in the click that asked for it, before any yt-dlp answers",
      _source.count('self.dl_progress_signal.emit(f"(0/{self._batch_total_count}) Starting "') == 1
      and _source.index('self.dl_progress_signal.emit(f"(0/{self._batch_total_count}) Starting "')
      < _source.index("threading.Thread(target=bg_download"))
check("AA22 every track is reported as working when yt-dlp is handed it, not after yt-dlp answers",
      'self._dl_progress_percent(vid_id, "0%")' in _dl_window
      and _dl_window.index('self._dl_progress_percent(vid_id, "0%")')
      < _dl_window.index("run_yt_dlp_download("))
check("AA23 a press with nothing queued says so instead of looking like a slow start",
      '"Nothing in the queue to download."' in _source)

seam.restore("subprocess")
seam.restore("find_yt_dlp_executable")

# ---------------------------------------------------------------------------
# AB. The channel name a search row shows, and the search that asks again when
#     YouTube answers with no channels at all. Only yt-dlp is faked: entry_channel_name,
#     the retry loop and the row builder are the real ones read out of the .pyw. Nothing
#     here runs a process, touches the network or shows a window.
# ---------------------------------------------------------------------------
print("=" * 72)
print("AB. a search row's channel name, and a search that came back nameless")

check("AB1 yt-dlp's channel is preferred over its uploader",
      mod.entry_channel_name({"channel": "Mnet K-POP", "uploader": "Mnet"}) == "Mnet K-POP")
check("AB2 an entry that reports only an uploader still gets a channel",
      mod.entry_channel_name({"uploader": "zehitadeuva"}) == "zehitadeuva")
check("AB3 the shelf fields count when channel and uploader are both absent",
      mod.entry_channel_name({"artist": "AND2BLE", "byline": "ignored"}) == "AND2BLE")
check("AB4 a handle on its own is the name, without the at-sign",
      mod.entry_channel_name({"uploader_id": "@1theKOriginals"}) == "1theKOriginals")
check("AB5 the channel handle works the same when the uploader one is missing",
      mod.entry_channel_name({"channel_id": "@Mnet"}) == "Mnet")
check("AB6 so does the handle inside the channel link",
      mod.entry_channel_name({"channel_url": "https://www.youtube.com/@JXSBPOFFICIAL"}) == "JXSBPOFFICIAL")
check("AB7 a /channel/UC link is an id and is not dressed up as a name",
      mod.entry_channel_name({"channel_url": "https://www.youtube.com/channel/UCoe0BXYv01VCt0JRhX1zSug"}) == "")
check("AB8 blank and non-string fields are not names",
      mod.entry_channel_name({"channel": "   ", "uploader": 7}) == "")
check("AB9 the sparse entry YouTube really does serve gets nothing invented",
      mod.entry_channel_name({"id": "yKItFB_HPhE", "title": "OMG - NewJeans", "duration": 232,
                              "channel": None, "channel_url": None, "uploader": None,
                              "uploader_id": None, "uploader_url": None}) == "")

_ab_app = mod.MainApp.__new__(mod.MainApp)
_ab_app.accent_color_name = "Blue"
_ab_app._thumbnail_labels = {}
_ab_app._playback_box = None
_ab_app._fetch_thumbnail = lambda video: None


def _ab_row_for(video):
    row = mod.QWidget()
    row.setFixedHeight(54)
    _ab_app.build_result_ui(row, video, set())
    return row


def _ab_channel(row):
    return next((w for w in row.findChildren(mod.QLabel)
                 if w.objectName() == "channelLabel"), None)


_ab_full = _ab_row_for({"id": "rowFull", "title": "AND2BLE - Aura",
                        "channel": "Mnet K-POP", "duration": 200})
_ab_handle = _ab_row_for({"id": "rowHandle", "title": "AND2BLE _ Aura | 1theKILLPO",
                          "uploader_id": "@1theKOriginals", "duration": 205})
_ab_sparse = _ab_row_for({"id": "rowSparse", "title": "OMG - NewJeans [Music Bank]",
                          "duration": 232})
check("AB10 a row for a normal entry shows the channel it names",
      _ab_channel(_ab_full) is not None and _ab_channel(_ab_full).text() == "Mnet K-POP",
      _ab_channel(_ab_full))
check("AB11 a row for an entry that only names a handle still gets a channel",
      _ab_channel(_ab_handle) is not None and _ab_channel(_ab_handle).text() == "1theKOriginals",
      _ab_channel(_ab_handle))
check("AB12 an entry naming no owner gets no channel label and keeps the rest of its row",
      _ab_channel(_ab_sparse) is None
      and _ab_sparse.findChild(mod.QCheckBox) is not None
      and any(w.objectName() == "durationLabel" for w in _ab_sparse.findChildren(mod.QLabel)))
_ab_app._thumbnail_labels.clear()

_ab_calls = []
_ab_answer = []


def _ab_fake_search(args, **kwargs):
    _ab_calls.append(list(args))
    return _ab_answer[min(len(_ab_calls) - 1, len(_ab_answer) - 1)]


def use_search_answers(payloads):
    """run_yt_dlp_json replaced by a scripted set of answers, recording each run's arguments."""
    _ab_calls.clear()
    del _ab_answer[:]
    _ab_answer.extend(payloads)
    seam.patch("run_yt_dlp_json", _ab_fake_search)
    return _ab_calls


_ab_nameless = {"entries": [{"id": f"s{i}", "title": f"Sparse {i}", "duration": 200 + i,
                             "channel": None, "uploader": None, "uploader_id": None}
                            for i in range(15)]}
_ab_named = {"entries": [{"id": f"r{i}", "title": f"Rich {i}", "duration": 200 + i,
                          "channel": f"Channel {i}"} for i in range(15)]}

_ab_seen = []
_ab_calls = use_search_answers([_ab_nameless, _ab_named])
_ab_res = mod.run_yt_dlp_text_search("newjeans omg live", status_cb=_ab_seen.append)
check("AB13 a search whose results name no channel is asked again", len(_ab_calls) == 2, _ab_calls)
check("AB14 and its rows come from the answer that did name channels",
      len(_ab_res) == 15 and all(mod.entry_channel_name(e) for e in _ab_res), _ab_res[:1])
check("AB15 the retry is said out loud while it happens",
      _ab_seen == ["Searching... (results with no channels, asking again)"], _ab_seen)
check("AB16 it is the same search command every time",
      all(c[:3] == ["--flat-playlist", "-J", "ytsearch15:newjeans omg live"] for c in _ab_calls),
      _ab_calls)

_ab_seen = []
_ab_calls = use_search_answers([_ab_named])
_ab_res = mod.run_yt_dlp_text_search("aura and2ble", status_cb=_ab_seen.append)
check("AB17 a search that names channels is not asked again",
      len(_ab_calls) == 1 and _ab_seen == [], (_ab_calls, _ab_seen))

_ab_calls = use_search_answers([_ab_nameless,
                                {"entries": [{"id": "s0", "title": "One sparse", "duration": 10}]},
                                _ab_nameless])
_ab_res = mod.run_yt_dlp_text_search("lofi hip hop radio", status_cb=_ab_seen.append)
check("AB18 the asking again is bounded", len(_ab_calls) == mod.SEARCH_CHANNEL_RETRIES + 1,
      len(_ab_calls))
check("AB19 and the biggest nameless answer is kept rather than the last one",
      len(_ab_res) == 15, len(_ab_res))

_ab_calls = use_search_answers([{"entries": []}])
_ab_res = mod.run_yt_dlp_text_search("nothing matches this at all")
check("AB20 an answer with no results is not re-run",
      len(_ab_calls) == 1 and _ab_res == [], (_ab_calls, _ab_res))

_ab_calls = use_search_answers([{"entries": [None, {"title": "entry with no id"}]}])
_ab_res = mod.run_yt_dlp_text_search("strange answer")
check("AB21 an entry without an id is dropped, and that is not read as a nameless answer",
      _ab_res == [] and len(_ab_calls) == 1, (_ab_res, _ab_calls))

# AB31 to AB39: rows that are not videos at all. A search for a band's name answers with the
# band's own channel among its fifteen rows - measured on a live search, that row is
# id=UCV1YxS0AVPOrx_HDj9Pgt8Q, ie_key=YoutubeTab, duration=None, url=https://www.youtube.com/
# channel/UCV1YxS0AVPOrx_HDj9Pgt8Q - and it used to be built as a track: no duration to show,
# "This video is unavailable" when played, and an "Open on YouTube" button built as
# watch?v=UCV1YxS0AVPOrx_HDj9Pgt8Q, which is not a page YouTube has. Duration is not the test
# that keeps or drops a row, because a live stream is a video with no duration either.
_ab_is_video = seam.original("flat_entry_is_video")
_ab_channel_row = {"id": "UCV1YxS0AVPOrx_HDj9Pgt8Q", "title": "f5ve", "_type": "url",
                   "ie_key": "YoutubeTab", "duration": None,
                   "url": "https://www.youtube.com/channel/UCV1YxS0AVPOrx_HDj9Pgt8Q",
                   "channel": "f5ve", "uploader": "f5ve", "uploader_id": "@f5ve_official"}
_ab_uploads_row = {"id": "UU1YxS0AVPOrx_HDj9Pgt8Q", "title": "Uploads", "_type": "url",
                   "ie_key": "YoutubeTab", "duration": None,
                   "url": "https://www.youtube.com/channel/UCV1YxS0AVPOrx_HDj9Pgt8Q/videos"}
_ab_playlist_row = {"id": "PLukcNB9L3w6mQh8VXOyE0gQ", "title": "f5ve - Abstract EP",
                    "_type": "url", "ie_key": "YoutubeTab", "duration": None,
                    "url": "https://www.youtube.com/playlist?list=PLukcNB9L3w6mQh8VXOyE0gQ",
                    "channel": "f5ve"}
_ab_radio_row = {"id": "RDMMWL8OwB0ElJg", "title": "f5ve - I Choose You - Topic",
                 "_type": "url", "ie_key": "Youtube", "duration": 173,
                 "url": "https://www.youtube.com/watch?v=WL8OwB0ElJg&list=RDMMWL8OwB0ElJg"}
_ab_live_row = {"id": "jfKfPfyJRdk", "title": "lofi hip hop radio - beats to relax/study to",
                "_type": "url", "ie_key": "Youtube", "duration": None,
                "url": "https://www.youtube.com/watch?v=jfKfPfyJRdk", "channel": "Lofi Girl"}
_ab_short_row = {"id": "aB3dEfGhIjK", "title": "f5ve - Magic Clock (short)", "_type": "url",
                 "ie_key": "Youtube", "duration": 51,
                 "url": "https://www.youtube.com/shorts/aB3dEfGhIjK", "channel": "f5ve"}
_ab_sparse_row = {"id": "yKItFB_HPhE", "title": "OMG - NewJeans", "duration": None,
                  "ie_key": "Youtube", "channel": None, "uploader": None}
_ab_other_row = {"id": "123456789", "title": "a track on another site", "_type": "url",
                 "ie_key": "Soundcloud", "duration": 210,
                 "url": "https://soundcloud.com/someone/a-track-on-another-site"}
check("AB31 the channel a search is named for is not a video row",
      _ab_is_video(_ab_channel_row) is False, _ab_channel_row)
check("AB32 nor is a channel's uploads shelf", _ab_is_video(_ab_uploads_row) is False)
check("AB33 nor a playlist that came back among the tracks", _ab_is_video(_ab_playlist_row) is False)
check("AB34 a radio row is kept: its url is a watch url of a real track",
      _ab_is_video(_ab_radio_row) is True)
check("AB35 a live stream is kept even though it has no duration",
      _ab_is_video(_ab_live_row) is True)
check("AB36 so is a short", _ab_is_video(_ab_short_row) is True)
check("AB37 and so is the sparse answer's row, which names no url at all",
      _ab_is_video(_ab_sparse_row) is True)
check("AB38 another extractor's row is judged by nothing here",
      _ab_is_video(_ab_other_row) is True)
check("AB39 a row with no id is still not a row", _ab_is_video({"title": "no id"}) is False
      and _ab_is_video(None) is False)

_ab_mixed = {"entries": [_ab_channel_row,
                         {"id": "WL8OwB0ElJg", "title": "f5ve - I Choose You", "duration": 173,
                          "ie_key": "Youtube", "channel": "f5ve",
                          "url": "https://www.youtube.com/watch?v=WL8OwB0ElJg"},
                         _ab_live_row,
                         {"id": "xRdIYnRVrSU", "title": "f5ve - Magic Clock", "duration": 154,
                          "ie_key": "Youtube", "channel": "f5ve",
                          "url": "https://www.youtube.com/watch?v=xRdIYnRVrSU"}]}
_ab_calls = use_search_answers([_ab_mixed])
_ab_res = mod.run_yt_dlp_text_search("F5ve")
check("AB40 the channel row is out of the results the search hands the window",
      [e.get('id') for e in _ab_res] == ["WL8OwB0ElJg", "jfKfPfyJRdk", "xRdIYnRVrSU"], _ab_res)
check("AB41 dropping it is not read as a nameless answer - the search itself is asked once, and the"
      " second run is the fill from further down",
      len(_ab_calls) == 2 and _ab_calls[0][:3] == ["--flat-playlist", "-J", "ytsearch15:F5ve"]
      and _ab_calls[1][2:4] == ["--playlist-items", "16-30"], _ab_calls)

# AB44 to AB49: a row under a second long, and the rows that replace the ones refused.
_ab_is_row = seam.original("row_is_worth_showing")
check("AB44 a row under a second long is not a track",
      _ab_is_row({"id": "aB3dEfGhIjK", "duration": 0.4}) is False
      and _ab_is_row({"id": "aB3dEfGhIjK", "duration": 0}) is False)
check("AB45 a row of exactly a second is, and so is a duration carried as text",
      _ab_is_row({"id": "aB3dEfGhIjK", "duration": 1}) is True
      and _ab_is_row({"id": "aB3dEfGhIjK", "duration": "184"}) is True)
check("AB46 no duration at all is kept - a live row, and the sparse answer, are both real tracks",
      _ab_is_row({"id": "jfKfPfyJRdk", "duration": None}) is True
      and _ab_is_row({"id": "jfKfPfyJRdk"}) is True
      and _ab_is_row({"id": "jfKfPfyJRdk", "duration": "not a number"}) is True)


def _ab_video_rows(prefix, count, start=0):
    """Rows shaped like the ones a search really answers: an eleven-character id and a watch url."""
    def _vid(i):
        return f"{prefix}{i}abcdefghij"[:11]
    return [{"id": _vid(i), "title": f"{prefix} {i}", "duration": 180 + i,
             "ie_key": "Youtube", "channel": f"Channel {i}",
             "url": f"https://www.youtube.com/watch?v={_vid(i)}"}
            for i in range(start, start + count)]


_ab_seen = []
_ab_calls = use_search_answers([{"entries": [_ab_channel_row] + _ab_video_rows("near", 14)},
                                {"entries": _ab_video_rows("far", 20, start=15)}])
_ab_res = mod.run_yt_dlp_text_search("and2ble aura", status_cb=_ab_seen.append)
check("AB47 the rows a search loses are replaced from further down the same search",
      len(_ab_res) == 15 and _ab_res[0]["title"] == "near 0" and _ab_res[-1]["title"] == "far 15",
      [e.get('title') for e in _ab_res])
check("AB48 the filling is bounded by the fifteen rows a search shows, and no row appears twice",
      len(_ab_res) == 15 and len({e.get('id') for e in _ab_res}) == 15, len(_ab_res))
check("AB49 the filling says what it is doing, and only happens when rows were actually dropped",
      _ab_seen == ["Searching... (replacing the results that cannot be played)"], _ab_seen)
_ab_seen = []
_ab_calls = use_search_answers([{"entries": _ab_video_rows("full", 15)}])
_ab_res = mod.run_yt_dlp_text_search("bo burnham inside", status_cb=_ab_seen.append)
check("AB50 a search that filled its fifteen rows is not asked a second time",
      len(_ab_calls) == 1 and len(_ab_res) == 15 and _ab_seen == [], (_ab_calls, _ab_res))


def _ab_fill_gives_up(args, **kwargs):
    _ab_calls.append(list(args))
    if len(_ab_calls) == 1:
        return {"entries": [_ab_channel_row] + _ab_video_rows("half", 14)}
    raise RuntimeError("simulated yt-dlp giving up on the deeper half")


_ab_calls.clear()
_ab_seen = []
seam.patch("run_yt_dlp_json", _ab_fill_gives_up)
_ab_res = mod.run_yt_dlp_text_search("half of it playable", status_cb=_ab_seen.append)
check("AB51 a deeper half that fails keeps the rows already in hand",
      len(_ab_res) == 14 and len(_ab_calls) == 2, (len(_ab_res), len(_ab_calls)))
seam.restore("run_yt_dlp_json")

_ab_calls = use_search_answers([{"entries": [_ab_channel_row, _ab_playlist_row]}])
_ab_res = mod.run_yt_dlp_text_search("f5ve official")
check("AB42 a search that found only a channel and a playlist returns no rows",
      _ab_res == [] and len(_ab_calls) == 1, (_ab_res, _ab_calls))
check("AB43 the dropping happens in the search's own reader, not again in the window",
      open(SRC, encoding="utf-8").read().count("flat_entry_is_video") == 0
      and open(SRC, encoding="utf-8").read().count("row_is_worth_showing") == 0,
      open(SRC, encoding="utf-8").read().count("flat_entry_is_video"))
seam.restore("run_yt_dlp_json")


def _ab_retry_gives_up(args, **kwargs):
    _ab_calls.append(list(args))
    if len(_ab_calls) == 1:
        return _ab_nameless
    raise RuntimeError("simulated yt-dlp giving up on the retry")


_ab_calls.clear()
seam.patch("run_yt_dlp_json", _ab_retry_gives_up)
_ab_res = mod.run_yt_dlp_text_search("lofi hip hop radio", status_cb=_ab_seen.append)
check("AB26 a retry that gives up does not lose the search", len(_ab_res) == 15, len(_ab_res))
check("AB27 and it stops asking instead of throwing away the results it has",
      len(_ab_calls) == 2, len(_ab_calls))
seam.restore("run_yt_dlp_json")

_ab_timeouts = []


def _ab_record_timeout(args, **kwargs):
    _ab_timeouts.append(kwargs.get("timeout"))
    return _ab_nameless if len(_ab_timeouts) == 1 else _ab_named


seam.patch("run_yt_dlp_json", _ab_record_timeout)
_ab_res = mod.run_yt_dlp_text_search("lofi hip hop radio")
check("AB28 the search itself is still waited on for the full extraction timeout",
      _ab_timeouts[0] == mod.YTDLP_EXTRACT_TIMEOUT, _ab_timeouts)
check("AB29 a bonus attempt is cut off sooner than the search itself",
      _ab_timeouts[1] == mod.SEARCH_RETRY_TIMEOUT, _ab_timeouts)
_ab_timeouts.clear()
seam.patch("run_yt_dlp_json", lambda args, **kw: (_ab_timeouts.append(kw.get("timeout")), _ab_named)[1])
mod.run_yt_dlp_text_search("aura and2ble")
check("AB30 an answer that names channels is asked once, on the search's own timeout",
      _ab_timeouts == [mod.YTDLP_EXTRACT_TIMEOUT], _ab_timeouts)
seam.restore("run_yt_dlp_json")

_ab_search_window = _source[_source.index("def perform_search"):]
_ab_text_branch = _ab_search_window[_ab_search_window.index("                else:"):][:300]
check("AB22 the typed-in search goes through the retrying helper",
      "run_yt_dlp_text_search(" in _ab_text_branch and "ytsearch15:" not in _ab_text_branch,
      _ab_text_branch)
# Six readers of a channel name now, and all six through the one lookup: the definition, the
# search's retry test, the result row, yt-dlp's summary line (added with the trace, which counts how
# many entries named a channel because that is what a sparse search is judged on), the download path
# (added with the channel-prefix setting, naming a file whose title carries no artist after the same
# owner the row showed), and - new with the nameless-row fix of AI below - the word a row is drawn
# with, which falls back to the channel when the row names no title at all. The count is exact on
# purpose, and AB23b keeps the entry point's own half of it exact too: none of these readers is in the
# entry point.
check("AB23 the row reads its channel through the lookup the search also checks",
      _source.count("entry_channel_name(") == 6, _source.count("entry_channel_name("))
check("AB23b the entry point still reads a channel in exactly one place",
      open(SRC, encoding="utf-8").read().count("entry_channel_name(") == 1,
      open(SRC, encoding="utf-8").read().count("entry_channel_name("))
check("AB24 no search or row code pulls a channel out of an entry by hand any more",
      _source.count(".get('channel')") == 0, _source.count(".get('channel')"))
check("AB25 a pasted URL or playlist search is left exactly as it was",
      '"--flat-playlist", "-J", "--playlist-items", "1-100", query,' in _source)

# ============================================================================
# AC - the play button over a result thumbnail belongs to the pointer
# ============================================================================
# The button is meant to be up while the pointer is on that thumbnail and gone the moment it is
# not, and Qt's own enter and leave events are not a reliable enough account of "the moment it is
# not" to build it on alone: scrolling moves rows out from under a pointer that never moved and Qt
# sends no Leave for a pointer that never moved, a row that the same scroll builds lands under a
# pointer with no Enter, and a row torn down under the pointer is simply deleted. So the button is
# read off the pointer (ThumbnailWidget._pointer_on_tile), only one row at a time may hold it
# (MainApp._hover_tile), and while a row holds it the question is asked again on a timer
# (THUMB_HOVER_RECHECK_MS).
#
# What follows is a real ThumbnailWidget inside a real result row, in a real window parked where
# nobody will look at it, with QCursor replaced by a stand-in that says where the pointer is - the
# harness's own pointer, so a check can put it on a thumbnail without moving anybody's mouse, and
# take it back off again. Enter and Leave are the events Qt itself delivers on a hover, sent here
# the way the suite sends everything it drives. The same behaviours measured against a real cursor
# and Qt's own dispatch, including the case Qt sends no Leave for, are in the scratch probe
# .test_harness/probe_thumb_hover_fix.py.
from PySide6.QtCore import QEvent

_ac_app = QApplication.instance() or QApplication([])


def _ac_drain(times=12):
    for _ in range(times):
        _ac_app.processEvents()


def _ac_until(predicate, timeout=3.0):
    """Spin the event loop - timers and posted events included - until the button is in the state
    asked for, so a check waits for the behaviour rather than for a number of processEvents."""
    deadline = time.time() + timeout
    while time.time() < deadline:
        _ac_app.processEvents()
        if predicate():
            return True
        time.sleep(0.005)
    return predicate()


def _ac_button(tile):
    """A tile's button state, tolerating a row that has already been deleted."""
    try:
        return tile.play_btn.isVisible()
    except RuntimeError:
        return False


class _HarnessPointer:
    """QCursor for the duration of this section: a position the harness says the pointer is at.
    Only pos() is asked of QCursor by the code under test."""

    def __init__(self, at):
        self.at = at

    def pos(self):
        return self.at


_pointer = _HarnessPointer(mod.QPoint(-1, -1))   # a point no row of this window can ever be at
seam.patch("QCursor", _pointer)

_ac_host = mod.MainApp.__new__(mod.MainApp)
_ac_host.accent_color_name = "Blue"
_ac_host._thumbnail_labels = {}
_ac_host._playback_box = None
_ac_host._fetch_thumbnail = lambda video: None
_ac_host._hover_tile = None
# Parentless, unlike the app's own: this MainApp was made with __new__ for the harness, and Shiboken
# refuses a half-built object as a timer's parent. The attribute below is what keeps it alive.
_ac_host._thumb_hover_timer = mod.QTimer()
_ac_host._thumb_hover_timer.setInterval(mod.THUMB_HOVER_RECHECK_MS)
_ac_host._thumb_hover_timer.timeout.connect(lambda: _ac_host._recheck_thumb_hover())

_ac_window = mod.QWidget()
_ac_window.resize(500, 400)
_ac_layout = mod.QVBoxLayout(_ac_window)
_ac_layout.setAlignment(mod.Qt.AlignTop)
_ac_window.move(-32000, -32000)       # shown, because a row is only under a pointer if it is on
_ac_window.show()                     # screen at all, but nowhere a probe should be looked at
_ac_drain()


def _ac_row(video_id):
    """A result row built the way the results pane builds one, with the thumbnail tile inside it."""
    placeholder = mod.QWidget()
    placeholder.setFixedHeight(54)
    _ac_host.build_result_ui(placeholder, {"id": video_id, "title": f"Track {video_id}",
                                           "channel": f"Channel {video_id}"}, set())
    _ac_layout.addWidget(placeholder)
    _ac_drain()
    return placeholder, placeholder.findChild(mod.ThumbnailWidget)


def _ac_point(tile, dx=0, dy=0):
    """A point over this tile, dx and dy away from its middle."""
    centre = tile.mapToGlobal(tile.rect().center())
    return mod.QPoint(centre.x() + dx, centre.y() + dy)


def _ac_hover(tile, dx=0, dy=0):
    """Put the pointer on that tile and hand the row the Enter Qt would have sent for it."""
    _pointer.at = _ac_point(tile, dx, dy)
    QApplication.sendEvent(tile, QEvent(QEvent.Type.Enter))
    _ac_drain()


def _ac_unhover(tile, dx=0, dy=0):
    """Move the pointer off that tile and hand the row the Leave Qt would have sent for it."""
    _pointer.at = _ac_point(tile, dx, dy)
    QApplication.sendEvent(tile, QEvent(QEvent.Type.Leave))
    _ac_drain()



_row_a, _tile_a = _ac_row("hoverOn")
_ac_hover(_tile_a)
check("AC1 the play button goes up when the pointer is put on the thumbnail",
      _ac_button(_tile_a))
check("AC2 that row is the one the app is tracking, and it is being re-checked while it holds it",
      _ac_host._hover_tile is _tile_a and _ac_host._thumb_hover_timer.isActive())

_ac_unhover(_tile_a, dx=150)                        # the same row, beside the thumbnail
check("AC3 the button goes away when the pointer is on the row but not on the thumbnail",
      not _ac_button(_tile_a) and not _tile_a._pointer_on_tile(), _tile_a.mapFromGlobal(_pointer.pos()))
check("AC4 and nothing is left tracking or re-checking that row",
      _ac_host._hover_tile is None and not _ac_host._thumb_hover_timer.isActive())

QApplication.sendEvent(_tile_a, QEvent(QEvent.Type.Enter))
_ac_drain()
check("AC5 an Enter the pointer did not cause does not put a button up",
      not _ac_button(_tile_a) and _ac_host._hover_tile is None)

# A row built while the pointer is already parked where that row ends up - the lazy build of a row
# scrolled back into view. No Enter is sent for it, because no pointer moved, and this is the case
# behind a row whose play button never appeared until the mouse was wiggled.
_pointer.at = _ac_point(_tile_a, dy=54)             # one row down, where the next row will sit
_ac_drain()
_row_b, _tile_b = _ac_row("builtUnderPointer")
check("AC6 a row built under a pointer that has not moved shows its button with no Enter at all",
      _ac_button(_tile_b), (_tile_b.rect(), _tile_b.mapFromGlobal(_pointer.pos())))

# One row at a time: the next row the pointer is genuinely on takes the button off the stale one.
_ac_hover(_tile_a)
check("AC7 only one row holds the button, so pointing at another row takes it off the first",
      _ac_button(_tile_a) and not _ac_button(_tile_b),
      (_ac_button(_tile_a), _ac_button(_tile_b)))
check("AC8 and the row being tracked is the row under the pointer",
      _ac_host._hover_tile is _tile_a)

# The row moved out from under a pointer that never moved - what a scroll does to a row - with the
# recheck held still so what Qt alone leaves behind can be seen on its own.
_ac_hover(_tile_b)
_ac_host._thumb_hover_timer.stop()
_ac_layout.takeAt(_ac_layout.indexOf(_row_b))
_row_b.move(0, 300)                                  # the row is nowhere near the pointer now
_ac_drain()
check("AC9 with nothing re-checking, that row keeps its button: no Leave ever reached it",
      _ac_button(_tile_b) and _ac_host._hover_tile is _tile_b
      and not _tile_b._pointer_on_tile(), _tile_b.mapFromGlobal(_pointer.pos()))
_ac_host._thumb_hover_timer.start()
check("AC10 the recheck takes it off, within the interval it is set to run on",
      _ac_until(lambda: not _ac_button(_tile_b),
                timeout=mod.THUMB_HOVER_RECHECK_MS / 1000.0 + 2.0),
      _ac_button(_tile_b))
check("AC11 and it stops re-checking a list nobody is pointing at",
      _ac_host._hover_tile is None and not _ac_host._thumb_hover_timer.isActive())



# The row going away under the pointer, which is what the results pane does in two places: the
# scroll tearing a row out of a placeholder, and a new search throwing the whole list away.
_ac_hover(_tile_a)                                  # the pointer is on it and its button is up
_tile_a.hide()                                      # the pane scrolls it out from under it
_ac_drain()
check("AC12 a row hidden under the pointer keeps no button - it is not under anything any more",
      not _ac_button(_tile_a) and _ac_host._hover_tile is None
      and not _ac_host._thumb_hover_timer.isActive())

_tile_a.show()
_ac_drain()
_ac_hover(_tile_a)
check("AC13 a row put back under the pointer takes its button back up", _ac_button(_tile_a))
_ac_host.clear_result_ui(_row_a)                    # the scroll tearing this row down
_ac_drain()
check("AC14 clear_result_ui settles the button before the row is deleted, and stops tracking it",
      not _ac_button(_tile_a) and _ac_host._hover_tile is None
      and not _ac_host._thumb_hover_timer.isActive())

_row_c, _tile_c = _ac_row("newSearch")
_ac_hover(_tile_c)
_ac_host._clear_thumb_hover()                       # a new search replacing every row
_ac_drain()
check("AC15 throwing the list away throws the row holding the button away with it",
      not _ac_button(_tile_c) and _ac_host._hover_tile is None
      and not _ac_host._thumb_hover_timer.isActive())
check("AC16 and not one row of the window is left showing a play button",
      not any(_ac_button(t) for t in _ac_window.findChildren(mod.ThumbnailWidget)))

seam.restore("QCursor")                           # the pointer the app reads is the real one again


# The wiring those checks ran through, checked in the source the checks are reading.
_ac_lookup = _source[_source.index("def _pointer_on_tile"): _source.index("def set_pointer_hover")]
_ac_enter = _source[_source.index("    def enterEvent"): _source.index("    def leaveEvent")]
_ac_events = _source[_source.index("    def leaveEvent"): _source.index("    def _box_style")]
_ac_lazy = _source[_source.index("def lazy_load_visible_results"): _source.index("def build_queue_item_ui")]
_ac_new_search = _source[_source.index("def _on_search_results"): _source.index("def _reset_results_scroll")]
_ac_teardown = _source[_source.index("def clear_result_ui"): _source.index("def lazy_load_visible_results")]
check("AC17 a row that is hidden - torn down, or scrolled out of the pane - can never claim the pointer",
      "if not self.isVisible():" in _ac_lookup)
check("AC18 an Enter puts a button up only after the pointer is asked where it is",
      "_pointer_on_tile()" in _ac_enter and "play_btn.show()" not in _ac_enter, _ac_enter)
check("AC19 a row being built re-reads the pointer, and a row going away drops the button",
      "QTimer.singleShot(0, self._refresh_after_layout)" in _ac_events
      and _ac_events.count("self.set_pointer_hover(False)") == 2, _ac_events)
check("AC20 scrolling the list re-checks the row holding the button",
      "self._recheck_thumb_hover()" in _ac_lazy)
check("AC21 tearing a row down settles its button before its widgets are deleted",
      "set_pointer_hover(False)" in _ac_teardown)
check("AC22 a new search drops the row that was holding the button",
      "self._clear_thumb_hover()" in _ac_new_search)
check("AC23 the button is shown in exactly one place, in the row's own hover claim",
      _source.count("play_btn.show()") == 1, _source.count("play_btn.show()"))
check("AC24 the recheck has one timer, on the interval the constant names",
      _source.count("self._thumb_hover_timer = QTimer(self)") == 1
      and "self._thumb_hover_timer.setInterval(THUMB_HOVER_RECHECK_MS)" in _source)
check("AC25 that interval is a delay a person would notice as soon as it stopped being needed",
      50 <= mod.THUMB_HOVER_RECHECK_MS <= 1000, mod.THUMB_HOVER_RECHECK_MS)






print("AD. the number on the volume slider is the number libVLC is told")

from PySide6.QtWidgets import QLabel, QSlider


class _AdVolumeHarness(mod.QWidget):
    on_volume_changed = mod.MainApp.on_volume_changed


def _ad_volume_harness():
    """A widget holding only what on_volume_changed touches, and a stand-in player that
    remembers every value it was handed instead of sending one to an audio output."""
    h = _AdVolumeHarness()
    h.volume_val = 100
    h.vol_slider = QSlider()
    h.vol_pct = QLabel()
    h.applied = []

    class _Recorder:
        def audio_set_volume(self, val):
            h.applied.append(val)

    h.vlc_player = _Recorder()
    return h


h = _ad_volume_harness()
for _ad_val in range(0, 151):
    h.on_volume_changed(_ad_val)
check("AD1 every slider position from 0 to 150 is handed to libVLC as itself",
      h.applied == list(range(0, 151)), h.applied)

h = _ad_volume_harness()
h.on_volume_changed(150)
check("AD2 the top of the slider is 1.5x amplitude, not the 2x it used to be doubled into",
      h.applied == [150] and h.vol_pct.text() == "150%", h.applied)

h = _ad_volume_harness()
h.on_volume_changed(100)
check("AD3 100% raises and lowers nothing - it is 0 dB in the audio output",
      h.applied == [100] and h.vol_pct.text() == "100%", h.applied)

h = _ad_volume_harness()
h.on_volume_changed(135)
check("AD4 the percentage the listener reads is the percentage the player was told",
      h.applied == [135] and h.vol_pct.text() == "135%", h.applied)

_ad_states = {}
for _ad_val in (0, 100, 105, 115, 116, 150):
    h = _ad_volume_harness()
    h.on_volume_changed(_ad_val)
    _ad_states[_ad_val] = h.vol_slider.property("volume_state")
check("AD5 the orange and red warnings keep the thresholds they have always had",
      _ad_states == {0: "normal", 100: "normal", 105: "orange", 115: "orange",
                     116: "red", 150: "red"}, _ad_states)

_ad_handler = _source[_source.index("    def on_volume_changed"):
                      _source.index("    def on_volume_typed")]
check("AD6 the handler rescales nothing any more",
      "vlc_vol" not in _ad_handler and "self.vlc_player.audio_set_volume(val)" in _ad_handler,
      _ad_handler)
check("AD7 no doubling of 101-150 onto 101-200 is left anywhere in the file",
      "(val - 100) * 2" not in _source and "vlc_vol" not in _source)
check("AD8 the slider still spans 0-150, so the honest top is the top the listener sees",
      _source.count("self.vol_slider.setRange(0, 150)") == 1)
check("AD9 the saved volume is applied the same way at start-up as on every slider move",
      _source.count("self.vlc_player.audio_set_volume(self.volume_val)") == 1
      and _source.count("self.vlc_player.audio_set_volume(val)") == 1)


print("=" * 72)
print("AE. the playback clocks are numbers the program itself holds")

# A constant that only the harness reads is a number the tests agree with and the player does not,
# which is exactly what a wave that moves a constant can leave behind. So each of these two is
# patched through the seam and the player's own decision is watched, rather than the value read
# back off the entry point.
RESOLVE_CALLS.clear()
patch_resolve()
seam.patch("PREFETCH_SECONDS_BEFORE_END", 0)
app = make_app(index=0, vid="vid0")
app.vlc_player = FakePlayer(mod.vlc.State.Playing, ms=80000, length=100000)  # 20 s left
app.update_player_ui()
time.sleep(0.35)
check("AE1 with the read-ahead trigger moved to zero seconds, the player stops reading ahead - the decision is made with the number the program holds",
      RESOLVE_CALLS == [], RESOLVE_CALLS)
seam.restore("PREFETCH_SECONDS_BEFORE_END")
RESOLVE_CALLS.clear()
app = make_app(index=0, vid="vid0")
app.vlc_player = FakePlayer(mod.vlc.State.Playing, ms=80000, length=100000)  # the same 20 s left
app.update_player_ui()
check("AE2 and the same track is read ahead again as soon as the program's own number is back",
      wait_for(lambda: "vid1" in RESOLVE_CALLS), RESOLVE_CALLS)
unpatch()

_STALL_AS_THE_PROGRAM_HAS = mod.STREAM_STALL_SECONDS
RESOLVE_CALLS.clear()
patch_resolve()
app = stream_app(age=0.0, moved=13.0, renew_age=1.0)   # a position still for thirteen seconds
app.update_player_ui()
check("AE3 a position that has stood still for thirteen seconds is convicted under the program's own eight-second rule",
      app._stream_dead is True and RESOLVE_CALLS == [], (app._stream_dead, RESOLVE_CALLS))
seam.patch("STREAM_STALL_SECONDS", 60)
RESOLVE_CALLS.clear()
app = stream_app(age=0.0, moved=13.0, renew_age=1.0)   # the same track, the same thirteen seconds
app.update_player_ui()
check("AE4 the same track is left alone when that threshold is moved to sixty seconds - the watchdog asks the program, not the suite",
      app._stream_dead is False and RESOLVE_CALLS == [], (app._stream_dead, RESOLVE_CALLS))
seam.restore("STREAM_STALL_SECONDS")
app = stream_app(age=0.0, moved=13.0, renew_age=1.0)
app.update_player_ui()
check("AE5 the eight-second rule is back and convicts it again",
      mod.STREAM_STALL_SECONDS == _STALL_AS_THE_PROGRAM_HAS and app._stream_dead is True,
      (mod.STREAM_STALL_SECONDS, app._stream_dead))
unpatch()

_playback_numbers = ("PREFETCH_SECONDS_BEFORE_END", "PREFETCH_URL_MAX_AGE", "PREFETCH_CACHE_LIMIT",
                     "STREAM_STALL_SECONDS", "STREAM_RESUME_GRACE", "STREAM_URL_MAX_AGE",
                     "STREAM_REFETCH_LIMIT", "STREAM_RENEW_COOLDOWN", "STREAM_END_SLACK_MS",
                     "STREAM_SEEK_RESTORE_TIMEOUT", "STREAM_RENEW_OK_MS")
_number_holders = {_name: seam.owners(_name) for _name in _playback_numbers}
check("AE6 every one of these numbers is a single object wherever it is held, whichever module ends up holding it",
      all(len({getattr(_m, _name) for _m in _holders}) == 1 for _name, _holders in _number_holders.items()),
      {_name: seam.owned_by(_name) for _name, _holders in _number_holders.items()})


print("AF. a track picked while the player is still starting is held, and says so")
patch_resolve()
RESOLVE_CALLS.clear()
app = make_app(index=0, vid="vid0", shadow_play=False)
app._vlc_ready = False                       # exactly how the window starts: the thread has not finished
app.play_result(app.search_results[2])
check("AF1 nothing is fetched and nothing is handed to VLC while libVLC is still being started",
      RESOLVE_CALLS == [] and not app.vlc_instance.medias, (RESOLVE_CALLS, app.vlc_instance.medias))
check("AF2 the hold is announced - the difference between a wait and a dead click",
      any("Starting the player" in text for text, _p, _c in app.status_messages), app.status_messages)
check("AF3 announced once, not once per 200 ms retry", len(app.status_messages) == 1, app.status_messages)
for _ in range(23):
    app._note_waiting_for_player()
check("AF4 four and a half seconds of retries adds nothing", len(app.status_messages) == 1, app.status_messages)
app._note_waiting_for_player()               # the 25th retry: five seconds of waiting
check("AF5 and it is said again on the five-second mark", len(app.status_messages) == 2, app.status_messages)
check("AF6 the retries are counted on the window, so they can be thinned this way",
      app._vlc_ready_waits == 25, app._vlc_ready_waits)
app._vlc_ready = True
app.play_result(app.search_results[2])
check("AF7 the pick that was held runs as soon as the player exists",
      wait_for(lambda: app.vlc_instance.medias) and RESOLVE_CALLS == ["vid2"],
      (RESOLVE_CALLS, app.vlc_instance.medias))
check("AF8 the counting restarts, so a later wait would announce itself too",
      app._vlc_ready_waits == 0, app._vlc_ready_waits)
RESOLVE_CALLS.clear()
app_nowait = make_app(shadow_play=False)
app_nowait.play_result(app_nowait.search_results[1])
check("AF9 a pick made after the player was ready says nothing about waiting",
      RESOLVE_CALLS == ["vid1"]
      and not any("Starting the player" in text for text, _p, _c in app_nowait.status_messages),
      (RESOLVE_CALLS, app_nowait.status_messages))


class _CapturedStdout:
    """sys.stdout for two checks: what --trace would have printed for this wait."""
    def __init__(self):
        self.text = ""

    def write(self, text):
        self.text += text
        return len(text)

    def flush(self):
        pass


_trace_level_as_it_was = mod.trace.get_level()
_stdout_as_it_was, sys.stdout = sys.stdout, _CapturedStdout()
mod.trace.set_level(1)
app_traced = make_app(shadow_play=False)
app_traced._vlc_ready = False
app_traced._note_waiting_for_player()
mod.trace.set_level(0)
app_traced._note_waiting_for_player()        # the same wait again, with --trace off
_captured_wait = sys.stdout.text
sys.stdout = _stdout_as_it_was
mod.trace.set_level(_trace_level_as_it_was)
check("AF10 --trace records the pick it is holding and for how long",
      "holding the pick" in _captured_wait and "s so far" in _captured_wait, _captured_wait)
check("AF11 with the trace off the same wait prints not one character",
      _captured_wait.count("holding the pick") == 1, _captured_wait)
check("AF12 both ways of picking a track - a search row and a local file - hold it the same way",
      _source.count("self._note_waiting_for_player()") == 2,
      _source.count("self._note_waiting_for_player()"))
check("AF13 the player's own startup is timed where it happens, and only asks for the line when tracing",
      "trace.note(\"libVLC ready after" in _source
      and "_vlc_started_at = time.monotonic()" in _source)
check("AF14 and the wait is measured from the retry, not from a guess about how long VLC takes",
      "trace.note(\"holding the pick" in _source)
unpatch()


# ============================================================================
# AG. what a click is for: the caret a press anywhere else takes away, the number
# typed into the volume box, and the track a thumbnail starts
# ============================================================================
# Three things the pointer could not do until now. A row played only if the press landed on the
# 30 px button floating over its thumbnail. The volume could only be dragged along a 100 px slider.
# And a press that landed on anything that does not ask for focus - a caption, a result row's
# placeholder, the empty part of a pane, the plain widget behind the player bar - left the box that
# had the focus holding it, cursor still blinking, while the next keystroke went nowhere near it.
#
# All of it is measured with real widgets and real press events. QApplication.sendEvent is how the
# suite already drives events (section AC sends Enter and Leave with it) and it runs the
# application's own filters on the way in, which is the path MainApp is installed on as a filter of
# the whole QApplication. MainApp itself cannot be that filter here - a harness MainApp never ran
# __init__ and so has no Qt object behind it to install - so the click half of it is held by a real
# QWidget, and the wiring that puts it on the application is checked in the source below.
import textwrap

from PySide6.QtCore import Qt, QPoint, QPointF
from PySide6.QtGui import QKeyEvent, QMouseEvent
from PySide6.QtWidgets import QLineEdit, QPushButton


def _ag_drain(times=12):
    for _ in range(times):
        QApplication.processEvents()


def _ag_press(widget, dx=0, dy=0, button=Qt.LeftButton):
    """A press delivered to this widget at dx, dy away from its middle - the press a click on that
    spot of it is, without anybody's mouse moving."""
    local = QPoint(widget.rect().center().x() + dx, widget.rect().center().y() + dy)
    QApplication.sendEvent(widget, QMouseEvent(QEvent.MouseButtonPress, QPointF(local),
                                               QPointF(widget.mapToGlobal(local)),
                                               button, button, Qt.NoModifier))
    _ag_drain()


def _ag_release(widget):
    centre = widget.rect().center()
    QApplication.sendEvent(widget, QMouseEvent(QEvent.MouseButtonRelease, QPointF(centre),
                                               QPointF(widget.mapToGlobal(centre)),
                                               Qt.LeftButton, Qt.NoButton, Qt.NoModifier))
    _ag_drain()


def _ag_key(widget, key, text="", modifiers=Qt.NoModifier):
    """A keystroke delivered to this widget - the key a hand on the keyboard is."""
    QApplication.sendEvent(widget, QKeyEvent(QEvent.KeyPress, key, modifiers, text))
    _ag_drain()


class _AgClickFilter(mod.QWidget):
    """MainApp's answer to a click, on an object Qt will accept as an application filter.

    The shim cannot simply hold MainApp.eventFilter: that method ends in a bare super() call bound
    to MainApp itself, which refuses an object that is not one. So the shim makes the same call the
    real filter makes - MainApp's own click answer - and lets the press through, while the check
    below reads the wiring that puts that answer on the whole application."""
    def eventFilter(self, obj, event):
        if event.type() in (event.Type.MouseButtonPress, event.Type.MouseButtonDblClick):
            mod.MainApp._release_typing_focus(self, obj, event)
        return False


_ag_filter = _AgClickFilter()
QApplication.instance().installEventFilter(_ag_filter)

_ag_window = mod.QWidget()
_ag_window.resize(420, 300)
_ag_window.move(-32000, -32000)            # shown, because a press only lands on a widget that is
_ag_layout = mod.QVBoxLayout(_ag_window)   # on screen at all, but nowhere a probe is looked at
_ag_box = QLineEdit("search terms")
_ag_caption = mod.QLabel("Format:")
_ag_button = QPushButton("Search")
_ag_placeholder = mod.QWidget()            # a result row is one of these, with widgets built into it
_ag_placeholder.setFixedHeight(54)
for _ag_w in (_ag_box, _ag_caption, _ag_button, _ag_placeholder):
    _ag_layout.addWidget(_ag_w)
_ag_window.show()
_ag_drain()

_ag_box.setFocus()
_ag_drain()
check("AG1 the typable box holds the caret to begin with", QApplication.focusWidget() is _ag_box)
_ag_press(_ag_caption)
check("AG2 a press on something that cannot type takes the caret out of it",
      QApplication.focusWidget() is None)
_ag_box.setFocus()
_ag_drain()
_ag_press(_ag_box)
check("AG3 a press inside the box leaves the caret where it is", QApplication.focusWidget() is _ag_box)
_ag_box.setFocus()
_ag_drain()
_ag_press(_ag_button)
check("AG4 a press on a control that takes focus for itself is not the window asking for no caret",
      QApplication.focusWidget() is _ag_box)
_ag_box.setFocus()
_ag_drain()
_ag_press(_ag_placeholder)
check("AG5 a press on the empty part of a row or a pane takes the caret too",
      QApplication.focusWidget() is None)
_ag_button.setFocus()
_ag_drain()
_ag_press(_ag_caption)
check("AG6 and a press never strips focus off a control that already had it - the local list's "
      "Ctrl+A, Ctrl+C, Del and F2 are answered only while that focus holds",
      QApplication.focusWidget() is _ag_button)
_ag_filter_src = _source[_source.index("    def eventFilter"):
                         _source.index("    def open_search_on_youtube")]
check("AG7 the answer is wired into the filter MainApp installs on the whole application",
      "MouseButtonPress" in _ag_filter_src
      and "self._release_typing_focus(obj, event)" in _ag_filter_src, _ag_filter_src[:400])


class _AgVolumeBoxHarness(mod.QWidget):
    on_volume_changed = mod.MainApp.on_volume_changed
    on_volume_typed = mod.MainApp.on_volume_typed


def _ag_volume_box():
    """What a typed volume touches: the box, the slider wired to the handler a dragged volume uses,
    and a stand-in player remembering every number it was handed instead of sending one to an output."""
    h = _AgVolumeBoxHarness()
    h.volume_val = 100
    h.applied = []
    h.vol_slider = QSlider(Qt.Horizontal, h)
    h.vol_slider.setRange(0, 150)
    h.vol_slider.setValue(100)      # the slider starts where the saved volume is, as it does in the app
    h.vol_pct = QLineEdit("100%", h)
    h.vol_pct.setMaxLength(4)
    h.vol_slider.valueChanged.connect(h.on_volume_changed)

    class _Recorder:
        def audio_set_volume(self, val):
            h.applied.append(val)

    h.vlc_player = _Recorder()
    return h


_ag_h = _ag_volume_box()
_ag_h.vol_pct.setText("73")                     # what typing 7 then 3 leaves in the box
_ag_h.on_volume_typed()
check("AG8 typing 73 hands 73 to libVLC, to the slider and to the box",
      _ag_h.applied == [73] and _ag_h.vol_slider.value() == 73 and _ag_h.vol_pct.text() == "73%",
      (_ag_h.applied, _ag_h.vol_pct.text()))
_ag_h = _ag_volume_box()
_ag_h.vol_pct.setText("999")
_ag_h.on_volume_typed()
check("AG9 a number past the top of the slider is clamped to it, and the warning colour goes with it",
      _ag_h.applied == [150] and _ag_h.vol_pct.text() == "150%"
      and _ag_h.vol_slider.property("volume_state") == "red", _ag_h.applied)
_ag_h = _ag_volume_box()
_ag_h.vol_pct.setText("")
_ag_h.on_volume_typed()
check("AG10 a box emptied and committed applies nothing and shows the volume the player is holding",
      _ag_h.applied == [] and _ag_h.vol_pct.text() == "100%", _ag_h.applied)
_ag_h = _ag_volume_box()
_ag_h.vol_pct.setText("ab")
_ag_h.on_volume_typed()
check("AG11 a box with no number in it is not a volume",
      _ag_h.applied == [] and _ag_h.vol_pct.text() == "100%", _ag_h.applied)
_ag_h = _ag_volume_box()
_ag_h.vol_pct.setText("0")
_ag_h.on_volume_typed()
check("AG12 0 is reachable by typing, and it is the mute it has always been",
      _ag_h.applied == [0] and _ag_h.vol_slider.property("volume_state") == "normal", _ag_h.applied)
_ag_h = _ag_volume_box()
_ag_h.vol_pct.setText("73")
_ag_h.on_volume_typed()
_ag_h.vol_slider.setValue(60)                   # and then the slider is dragged
check("AG13 a typed number and a dragged one go through the same handler, so they cannot disagree",
      _ag_h.applied == [73, 60] and _ag_h.vol_pct.text() == "60%", _ag_h.applied)
check("AG14 the box commits on Enter and on losing focus, through that one handler",
      _source.count("self.vol_pct.returnPressed.connect(self.on_volume_typed)") == 1
      and _source.count("self.vol_pct.editingFinished.connect(self.on_volume_typed)") == 1
      and "self.vol_pct = VolBox(" in _source)
_ag_commit = _ag_volume_box()
_ag_commit.vol_pct.editingFinished.connect(_ag_commit.on_volume_typed)
_ag_commit.resize(240, 90)
_ag_commit.move(-32000, -32000)
_ag_commit.show()
_ag_drain()
_ag_commit.vol_pct.setFocus()
_ag_drain()
_ag_commit.vol_pct.setText("42")
_ag_press(_ag_commit, 0, 80)                    # the click that goes somewhere else in the window
check("AG15 the click that takes the caret is also the commit - Enter is not the only way out",
      _ag_commit.applied == [42] and _ag_commit.vol_pct.text() == "42%"
      and QApplication.focusWidget() is None, _ag_commit.applied)


_ag_pick_host = mod.MainApp.__new__(mod.MainApp)
_ag_pick_host.accent_color_name = "Blue"
_ag_pick_host._thumbnail_labels = {}
_ag_pick_host._playback_box = None
_ag_pick_host._fetch_thumbnail = lambda video: None
_ag_pick_host._hover_tile = None
_ag_pick_host.current_video_id = None
_ag_pick_host.picked = []
_ag_pick_host.toggles = []
_ag_pick_host.play_result = lambda video, paused_at_start=False, from_nav=False: \
    _ag_pick_host.picked.append(video.get('id'))
_ag_pick_host.toggle_playback = lambda: _ag_pick_host.toggles.append(True)

_ag_pick_window = mod.QWidget()
_ag_pick_window.resize(220, 120)
_ag_pick_window.move(-32000, -32000)
_ag_pick_layout = mod.QVBoxLayout(_ag_pick_window)
_ag_pick_layout.setAlignment(mod.Qt.AlignTop)
_ag_tile = mod.ThumbnailWidget({"id": "tilePress", "title": "Press Anywhere"}, _ag_pick_host)
_ag_pick_layout.addWidget(_ag_tile)
_ag_pick_window.show()
_ag_drain()

for _ag_at in ((0, 0), (-40, -18), (40, 18), (-42, 0)):
    _ag_press(_ag_tile, *_ag_at)                # the middle of the tile, and each side of it
check("AG16 a press anywhere on the thumbnail plays that track - middle and edges alike",
      _ag_pick_host.picked == ["tilePress"] * 4, _ag_pick_host.picked)
_ag_pick_host.picked.clear()
_ag_tile.play_btn.show()
_ag_press(_ag_tile.play_btn)
_ag_release(_ag_tile.play_btn)
check("AG17 the hover button is left in place and still plays its row",
      _ag_pick_host.picked == ["tilePress"], _ag_pick_host.picked)
_ag_pick_host.picked.clear()
_ag_press(_ag_tile, 0, 0, Qt.RightButton)
check("AG18 a right press is not a pick",
      _ag_pick_host.picked == [] and _ag_pick_host.toggles == [])
_ag_pick_host.current_video_id = "tilePress"    # the track on the player is the one under the pointer
_ag_press(_ag_tile)
check("AG19 the tile of the track already on the player is the pause the player bar's own button "
      "gives, not a fresh pick that re-resolves the stream behind a track being heard",
      _ag_pick_host.picked == [] and _ag_pick_host.toggles == [True],
      (_ag_pick_host.picked, _ag_pick_host.toggles))
_ag_pick_host.current_video_id = "someOtherTrack"
_ag_pick_host.toggles.clear()
_ag_press(_ag_tile)
check("AG20 and a tile that is not the loaded track is picked",
      _ag_pick_host.picked == ["tilePress"] and _ag_pick_host.toggles == [])
_ag_pick_host.picked.clear()
_ag_press(_ag_tile.thumb_label)                 # the picture is a label filling the tile, so a click on
check("AG21 a press on the picture reaches the tile through the label that carries it - and the label "
      "wears no focus policy of its own, which is what makes that same press the click away from a "
      "typable box",
      _ag_pick_host.picked == ["tilePress"]
      and not (_ag_tile.thumb_label.focusPolicy() & (Qt.ClickFocus | Qt.StrongFocus)),
      _ag_pick_host.picked)
_ag_pick_host.picked.clear()
_ag_press_src = _source[_source.index("Play this track on a press anywhere"):
                        _source.index("    def enterEvent",
                                      _source.index("Play this track on a press anywhere"))]
check("AG22 the whole tile answers the press, and only a left one, and the tile wears the cursor "
      "that says so",
      "if event.button() == Qt.LeftButton:" in _ag_press_src
      and "self.parent_app.play_result(self.video)" in _ag_press_src
      and _source.count("self.setCursor(Qt.PointingHandCursor)") == 1, _ag_press_src)

# The typed number is written by the class layout.py builds, so that class is lifted out of the
# file it lives in and driven here: what these checks measure is the widget the player bar gets.
_volbox_start = _source.index("        class VolBox(QLineEdit):")
_volbox_src = textwrap.dedent(_source[_volbox_start:
                                      _source.index("        self.vol_pct = VolBox(", _volbox_start)])
_volbox_ns = {"QLineEdit": QLineEdit, "Qt": Qt}      # what the class body reaches for
exec(compile(_volbox_src, "yt_msd/ui/layout.py:VolBox", "exec"), _volbox_ns)

_ag_typed = _ag_volume_box()                    # the same harness a dragged volume is measured on
_ag_typed.vol_pct = _volbox_ns["VolBox"]("73%")
_ag_typed.vol_pct.setObjectName("volPct")
_ag_typed.vol_pct.setFixedWidth(50)
_ag_typed.vol_pct.setMaxLength(4)
_ag_typed.vol_pct.returnPressed.connect(_ag_typed.on_volume_typed)
_ag_typed.vol_pct.editingFinished.connect(_ag_typed.on_volume_typed)
mod.QVBoxLayout(_ag_typed).addWidget(_ag_typed.vol_pct)
_ag_typed.resize(140, 40)
_ag_typed.move(-32000, -32000)
_ag_typed.show()
_ag_drain()
_ag_typed.vol_pct.setFocus()
_ag_drain()
check("AG23 the caret arriving from the keyboard picks the number out and leaves the sign out of it",
      _ag_typed.vol_pct.selectionStart() == 0 and _ag_typed.vol_pct.selectionLength() == 2,
      (_ag_typed.vol_pct.selectionStart(), _ag_typed.vol_pct.selectionLength()))
_ag_press(_ag_typed.vol_pct, 18, 0)             # a press to the right of the percent sign
check("AG24 a press past the sign puts the caret back on the number rather than after the read-out",
      _ag_typed.vol_pct.cursorPosition() <= 2 and _ag_typed.vol_pct.text() == "73%",
      _ag_typed.vol_pct.cursorPosition())
_ag_key(_ag_typed.vol_pct, Qt.Key_End)
check("AG25 and so does End", _ag_typed.vol_pct.cursorPosition() == 2,
      _ag_typed.vol_pct.cursorPosition())
_ag_key(_ag_typed.vol_pct, Qt.Key_5, "5")
check("AG26 which is why a digit typed there can only land inside the number",
      _ag_typed.vol_pct.text() == "735%", _ag_typed.vol_pct.text())
_ag_typed.vol_pct.clearFocus()                  # the click that goes elsewhere is the commit
_ag_drain()
check("AG27 a number typed past the top of the slider is clamped, and the caret it is rewritten "
      "with is back on the number",
      _ag_typed.applied == [150] and _ag_typed.vol_pct.text() == "150%"
      and _ag_typed.vol_pct.cursorPosition() <= len("150%") - 1,
      (_ag_typed.applied, _ag_typed.vol_pct.text(), _ag_typed.vol_pct.cursorPosition()))
_ag_typed.vol_pct.setText("73%")                  # and the read-out itself is not editable
_ag_drain()
_ag_typed.vol_pct.setFocus()                      # the commit above was a focus-out, so it is back
_ag_drain()
_ag_press(_ag_typed.vol_pct, 18, 0)               # caret on the number, nothing selected
_ag_key(_ag_typed.vol_pct, Qt.Key_Delete)
check("AG28 a forward delete stops at the sign rather than eating the read-out",
      _ag_typed.vol_pct.text() == "73%", _ag_typed.vol_pct.text())
_ag_key(_ag_typed.vol_pct, Qt.Key_A, "a", Qt.ControlModifier)   # Ctrl+A over the whole read-out
check("AG29 a select-all that reaches the sign selects the number and stops there",
      _ag_typed.vol_pct.selectionStart() == 0 and _ag_typed.vol_pct.selectionLength() == 2,
      (_ag_typed.vol_pct.selectionStart(), _ag_typed.vol_pct.selectionLength()))
check("AG30 the number wears none of the box every other QLineEdit in the app is given - the theme "
      "says so beside the slider's own colour rules",
      "QLineEdit#volPct {{ background: transparent; border: none; padding: 0px; }}" in _source)
check("AG31 it is the caption's own 50 px again, and the double click that put the volume back to "
      "100 survived the change",
      "self.vol_pct.setFixedWidth(50)" in _source
      and "def mouseDoubleClickEvent" in _volbox_src
      and "win.vol_slider.setValue(100)" in _volbox_src)

# Everything above hands the box the caret with setFocus(), which is the road the Tab key takes.
# A click is two events in Qt's own order - measured with QTest, which takes the focus step that
# QApplication.sendEvent skips: the focus arrives first and says the mouse brought it, and the
# press that follows it in the same click is answered by QLineEdit itself, which puts the caret
# where the pointer landed and loses whatever was picked out. The two steps are asked for here in
# that order, because a click on this box is a request to change the volume and the number has to
# still be picked out when the second of them is done.
_ag_typed.vol_pct.setText("73%")
_ag_typed.vol_pct.clearFocus()
_ag_drain()
check("AG32 the number is nobody's business while the caret is held elsewhere",
      not _ag_typed.vol_pct.hasFocus() and _ag_typed.vol_pct.selectionLength() == 0,
      (_ag_typed.vol_pct.hasFocus(), _ag_typed.vol_pct.selectionStart(),
       _ag_typed.vol_pct.selectionLength()))
_ag_typed.vol_pct.setFocus(Qt.MouseFocusReason)      # the first half of the click
_ag_drain()
check("AG33 that half picks the number out whole - 73 out of 73% - and leaves the sign alone",
      _ag_typed.vol_pct.hasFocus() and _ag_typed.vol_pct.selectionStart() == 0
      and _ag_typed.vol_pct.selectionLength() == 2,
      (_ag_typed.vol_pct.hasFocus(), _ag_typed.vol_pct.selectionStart(),
       _ag_typed.vol_pct.selectionLength()))
_ag_press(_ag_typed.vol_pct)                         # the press the same click delivers
check("AG34 and the press that lands on top of it leaves the number picked out all the same",
      _ag_typed.vol_pct.selectionStart() == 0 and _ag_typed.vol_pct.selectionLength() == 2
      and _ag_typed.vol_pct.text() == "73%",
      (_ag_typed.vol_pct.selectionStart(), _ag_typed.vol_pct.selectionLength(),
       _ag_typed.vol_pct.text()))
_ag_key(_ag_typed.vol_pct, Qt.Key_9, "9")
check("AG35 which is what one key straight after such a click is for: the whole number is replaced",
      _ag_typed.vol_pct.text() == "9%", _ag_typed.vol_pct.text())
_ag_press(_ag_typed.vol_pct)                         # the box already holds the caret now
check("AG36 a click on a box that already holds the caret is the click that puts the caret between "
      "the digits, and it picks nothing out",
      _ag_typed.vol_pct.selectionLength() == 0 and _ag_typed.vol_pct.text() == "9%",
      (_ag_typed.vol_pct.selectionStart(), _ag_typed.vol_pct.selectionLength(),
       _ag_typed.vol_pct.text()))
check("AG37 both roads in end at the same pick-out, and the click is remembered only long enough to "
      "outlast the press that came with it",
      "_pick_out_the_number" in _volbox_src
      and "self._focus_came_with_a_click = (e.reason() == Qt.MouseFocusReason)" in _volbox_src
      and _volbox_src.count("self._focus_came_with_a_click = False") == 2,
      _volbox_src[:400])

QApplication.instance().removeEventFilter(_ag_filter)

# ---------------------------------------------------------------------------
# AH. A row in the results list that has no stream. bg_fetch can fail on a track the player
#     walked into on its own - a removed upload, or a row a search page lists that YouTube will
#     not serve - and when it does, nothing else in the app can notice: the media still on the
#     player is the finished one whose Ended tick was already spent, and play_result() has just
#     cleared the two flags that branch waits on. These checks run the real play_result, the
#     real bg_fetch and the real handler, with only the yt-dlp run and the player clock faked.
#     A real Qt connection hands a failure raised on a worker thread to the GUI thread; the Sig
#     stand-in calls the slot back directly, which is the sequence and thread count here.
# ---------------------------------------------------------------------------
print("=" * 72)
print("AH. a row in the list that has no stream")

RESOLVE_HOLD[0] = 0.0


def app_that_walks(mode=mod.STOP_AFTER_OFF, index=0, vid="vid0", fail_for=()):
    """A list being walked with no hand on the player, wired as __init__ wires it."""
    patch_resolve(fail_for=fail_for)
    app = make_app(index=index, vid=vid, mode=mode, shadow_play=False)
    app._search_stop_after_track = None
    app._is_loading_stream = False
    app._finished_track = False
    app._replay_in_flight = False
    app.playback_started_signal.connect(app._on_playback_started)
    app.stream_fetch_failed_signal.connect(app._on_stream_fetch_failed)
    return app


RESOLVE_CALLS.clear()
app_ah = app_that_walks(fail_for={"vid1"})
app_ah.play_result(app_ah.search_results[0])
wait_for(lambda: len(app_ah.playback_started_signal.calls) >= 1)
RESOLVE_CALLS.clear()
app_ah.play_next()                        # the changeover the player timer makes on its own
wait_for(lambda: len(app_ah.playback_started_signal.calls) >= 2)
check("AH1 one row with no stream does not stop the list - the track after it starts",
      [c[1] for c in app_ah.playback_started_signal.calls] == ["vid0", "vid2"],
      app_ah.playback_started_signal.calls)
check("AH2 the dead row is tried once and no more", RESOLVE_CALLS == ["vid1", "vid2"], RESOLVE_CALLS)
check("AH3 the listener is told which row was skipped",
      any(text.startswith("Skipping Track 1") for text, _p, _c in app_ah.status_messages),
      app_ah.status_messages)
check("AH4 skipping does not rearrange the list the listener is looking at - the walk is by index",
      [v.get('id') for v in app_ah.search_results] == ["vid0", "vid1", "vid2", "vid3", "vid4"]
      and app_ah.playback_index == 2, (app_ah.search_results, app_ah.playback_index))
check("AH5 a track that does start pays the skipping allowance back",
      app_ah._stream_skip_streak == 0, app_ah._stream_skip_streak)

RESOLVE_CALLS.clear()
app_ah2 = app_that_walks(fail_for={"vid1"})
app_ah2.play_result(app_ah2.search_results[1])   # the listener clicked that row themselves
# What a resolution that came back empty raises now is the stream's own signal, not the search's.
# The listener is not being told their search failed - the search answered, and this one row has
# no stream - so waiting on the old signal here would only be a wait for nothing.
wait_for(lambda: app_ah2.stream_fetch_failed_signal.calls)
time.sleep(0.3)
check("AH6 a track the listener picked is theirs to retry - nothing plays behind their click",
      app_ah2.playback_started_signal.calls == [] and app_ah2._stream_skip_streak == 0
      and app_ah2.playback_index == 1,
      (app_ah2.playback_started_signal.calls, app_ah2._stream_skip_streak, app_ah2.playback_index))
check("AH6a and a row with no stream is carried as that row's failure, never as a failed search",
      app_ah2.stream_fetch_failed_signal.calls == [("vid1", False)]
      and app_ah2.search_failed_signal.calls == [],
      (app_ah2.stream_fetch_failed_signal.calls, app_ah2.search_failed_signal.calls))


RESOLVE_CALLS.clear()
app_ah3 = app_that_walks(fail_for={"vid1", "vid2", "vid3", "vid4"})
app_ah3.play_result(app_ah3.search_results[0])
wait_for(lambda: len(app_ah3.playback_started_signal.calls) >= 1)
RESOLVE_CALLS.clear()
app_ah3.play_next()
time.sleep(1.2)
check("AH7 a list with nothing playable in it is tried a bounded number of times, then waits",
      [c[1] for c in app_ah3.playback_started_signal.calls] == ["vid0"]
      and app_ah3._stream_skip_streak == mod.STREAM_ADVANCE_SKIP_LIMIT
      and len(RESOLVE_CALLS) == mod.STREAM_ADVANCE_SKIP_LIMIT + 1,
      (app_ah3.playback_started_signal.calls, app_ah3._stream_skip_streak, RESOLVE_CALLS))

RESOLVE_CALLS.clear()
app_ah4 = app_that_walks(mode=mod.STOP_AFTER_ALWAYS, fail_for={"vid1"})
app_ah4.play_result(app_ah4.search_results[0])
wait_for(lambda: len(app_ah4.playback_started_signal.calls) >= 1)
RESOLVE_CALLS.clear()
app_ah4.play_next()
time.sleep(0.4)
check("AH8 an armed 'stop after current' is not walked past - the listener asked it to stop there",
      RESOLVE_CALLS == ["vid1"] and app_ah4._stream_skip_streak == 0
      and app_ah4.playback_index == 1, (RESOLVE_CALLS, app_ah4._stream_skip_streak))

RESOLVE_CALLS.clear()
app_ah5 = app_that_walks()
app_ah5.play_result(app_ah5.search_results[0])
wait_for(lambda: len(app_ah5.playback_started_signal.calls) >= 1)
RESOLVE_CALLS.clear()
app_ah5._pending_fetch_id = "vid8"               # a newer pick owns the player now
app_ah5.stream_fetch_failed_signal.emit("vid1", True)
time.sleep(0.3)
check("AH9 a failure the window has already moved on from starts nothing",
      RESOLVE_CALLS == [] and app_ah5._stream_skip_streak == 0,
      (RESOLVE_CALLS, app_ah5._stream_skip_streak))
app_ah5.search_results = []                      # a single track opened by url has no list
app_ah5.stream_fetch_failed_signal.emit("vid1", True)
check("AH10 and neither does it when there is no list to walk on through",
      RESOLVE_CALLS == [] and app_ah5._stream_skip_streak == 0,
      (RESOLVE_CALLS, app_ah5._stream_skip_streak))
app_ah5.search_results = results()
app_ah5._pending_fetch_id = "vid1"
app_ah5.stream_fetch_failed_signal.emit("vid1", False)   # a track the listener picked
check("AH11 the same failure raised by a manual pick starts nothing either",
      RESOLVE_CALLS == [] and app_ah5._stream_skip_streak == 0,
      (RESOLVE_CALLS, app_ah5._stream_skip_streak))
check("AH11a and the listener is told it is that row which has no stream, in red, and not that their search failed",
      any(text.startswith("No stream for Track 1") and colour == "#E31E24"
          for text, _p, colour in app_ah5.status_messages)
      and not any(text.startswith("Search failed") for text, _p, _c in app_ah5.status_messages),
      app_ah5.status_messages)


# `_method_source` lives beside `_source` at the top of the file, where the watchdog checks can
# reach it too; `_ah_fetch` and `_ah_handler` are the two functions AH reads through it.
_ah_fetch = _method_source("def bg_fetch")
_ah_handler = _method_source("def _on_stream_fetch_failed")
check("AH12 bg_fetch reports a failed resolution to that handler, saying whether the player made the pick",
      "self.stream_fetch_failed_signal.emit(vid_id, bool(from_nav))" in _ah_fetch
      and "stream_fetch_failed_signal = Signal(str, bool)" in _source)
check("AH13 it is connected where every other signal is connected",
      "self.stream_fetch_failed_signal.connect(self._on_stream_fetch_failed)"
      in open(os.path.join(os.path.dirname(SRC), "yt_msd", "ui", "bootstrap.py"),
              encoding="utf-8").read())
check("AH14 the allowance is a constant the program holds, not a number only the harness reads",
      "STREAM_ADVANCE_SKIP_LIMIT = 3"
      in open(os.path.join(os.path.dirname(SRC), "yt_msd", "playback", "stream.py"),
              encoding="utf-8").read()
      and "STREAM_ADVANCE_SKIP_LIMIT" in _ah_handler)
check("AH15 a started track clears the allowance, so a later dead row gets the same three tries",
      "self._stream_skip_streak = 0"
      in _source[_source.index("def _on_playback_started"):][:900])
check("AH16 nowhere on the play path is a row that would not resolve still reported as a failed search",
      "search_failed_signal.emit()" not in _ah_fetch
      and "No stream for {title}" in _ah_handler
      and "self._on_status_update" in _ah_handler,
      ("search_failed_signal.emit()" in _ah_fetch, "No stream for {title}" in _ah_handler,
       "self._on_status_update" in _ah_handler))
unpatch()

# ============================================================================
# AI - a search row that names no title is still a row, and it is still named
# ============================================================================
# A results window died mid-draw on the installed build. The crash log said it plainly:
#
#   File "GUI Source Code/yt_msd_gui.pyx", line 3713, in yt_msd_gui.MainApp.lazy_load_visible_results
#   File "GUI Source Code/yt_msd_gui.pyx", line 3607, in yt_msd_gui.MainApp.build_result_ui
#   AttributeError: 'NoneType' object has no attribute 'replace'
#
# Line 3607 is `cb = QCheckBox(f"{title.replace('&', '&&')}")`, and `title` came from
# `video.get('title', 'Unknown')` - which supplies its default only when the key is *missing*. yt-dlp
# answers some rows with the key there and nothing in it: the withdrawn upload a playlist still
# lists, a video this client was not allowed to read the name of, and the sparse search answer AB9
# already knows YouTube serves. So the row reaching the row builder carried `title: None`, and the
# first thing done with it was a string method. (AI Readme gotcha 55.)
#
# What is proved below is the answer the program now keeps: `entry_display_title` names a row out of
# whatever it does name - title, then fulltitle, then its channel, then its id - and hands back a word
# the label makers can use for every row it is given, including one that is not a row at all. The row
# that killed the window is then drawn by the real row builder and the real queue-item builder, which
# is the site of the crash rather than a stand-in for it.
print("=" * 72)
print("AI. a search row with no title, and the word it is drawn with")

display_title = seam.original("entry_display_title")

check("AI1 a row whose title key is there and empty is named by the channel it belongs to",
      display_title({'id': 'rowNoTitle', 'title': None, 'channel': 'Song F'}) == 'Song F',
      display_title({'id': 'rowNoTitle', 'title': None, 'channel': 'Song F'}))
check("AI2 a row naming no owner is named by its id, which is the part of it that is definitely real",
      display_title({'id': 'rowNoTitle', 'title': ''}) == 'rowNoTitle',
      display_title({'id': 'rowNoTitle', 'title': ''}))
check("AI3 a row nothing names gets the caller's word for it rather than nothing",
      display_title({'url': 'https://www.youtube.com/watch?v=x'}) == 'Unknown'
      and display_title({}, fallback='the query') == 'the query',
      (display_title({'url': 'https://www.youtube.com/watch?v=x'}),
       display_title({}, fallback='the query')))
check("AI4 a title of only spaces is no more a title than a missing one",
      display_title({'id': 'rowBlank', 'title': '   ', 'channel': 'Ch'}) == 'Ch',
      display_title({'id': 'rowBlank', 'title': '   ', 'channel': 'Ch'}))
check("AI5 a row that does name a title is called by it, with the padding yt-dlp puts around it off",
      display_title({'id': 'rowNamed', 'title': '  NewJeans - OMG  ', 'channel': 'Ch'}) == 'NewJeans - OMG',
      display_title({'id': 'rowNamed', 'title': '  NewJeans - OMG  ', 'channel': 'Ch'}))
check("AI6 yt-dlp's unshortened title is used when the shortened one is not there",
      display_title({'id': 'rowLong', 'title': None,
                     'fulltitle': 'A Very Long Song Name (Official Music Video)'})
      == 'A Very Long Song Name (Official Music Video)',
      display_title({'id': 'rowLong', 'title': None,
                     'fulltitle': 'A Very Long Song Name (Official Music Video)'}))
check("AI7 a row that is not a row at all still gets a word, and nothing is raised about it",
      display_title(None) == 'Unknown' and display_title('not a row', fallback='none') == 'none',
      (display_title(None), display_title('not a row', fallback='none')))

_AI_CRASH_ROW = {'id': 'vidQHn3Ud1Y4', 'title': None,
                 'url': 'https://www.youtube.com/watch?v=vidQHn3Ud1Y4',
                 'duration': None, 'channel': None, 'uploader': None, 'uploader_id': None}
check("AI8 the shape of row the crash log was made by comes back named, and never as None",
      isinstance(display_title(_AI_CRASH_ROW), str) and bool(display_title(_AI_CRASH_ROW)),
      display_title(_AI_CRASH_ROW))


_ai_app = mod.MainApp.__new__(mod.MainApp)
_ai_app.accent_color_name = "Blue"
_ai_app._thumbnail_labels = {}
_ai_app._playback_box = None
_ai_app._fetch_thumbnail = lambda video: None


def _ai_result_row(video):
    """`build_result_ui` on a row of its own, which is how the pane builds each row it scrolls to."""
    row = mod.QWidget()
    row.setFixedHeight(54)
    try:
        _ai_app.build_result_ui(row, video, set())
        return row, None
    except Exception as exc:
        return row, exc


_ai_row, _ai_raised = _ai_result_row(_AI_CRASH_ROW)
check("AI9 the row that killed the results window is drawn by the real row builder without raising",
      _ai_raised is None and _ai_row.property("has_ui") is True, _ai_raised)
_ai_cb = _ai_row.findChild(mod.QCheckBox)
check("AI10 and the nameless row's checkbox is named - by its id, the only name it has",
      _ai_cb is not None and _ai_cb.text() == 'vidQHn3Ud1Y4',
      _ai_cb.text() if _ai_cb is not None else None)
_ai_amp_row, _ai_amp_raised = _ai_result_row({'id': 'rowAmp', 'title': None, 'channel': 'Tom & Jerry'})
check("AI11 a fallback name goes through the same '&' doubling a real title does",
      _ai_amp_raised is None and _ai_amp_row.findChild(mod.QCheckBox).text() == 'Tom && Jerry',
      _ai_amp_row.findChild(mod.QCheckBox).text())
_ai_app._thumbnail_labels.clear()

_ai_queue_row = mod.QWidget()
_ai_queue_raised = None
try:
    _ai_app.build_queue_item_ui(_ai_queue_row, {'status': 'Pending', 'video': _AI_CRASH_ROW}, 0)
except Exception as exc:
    _ai_queue_raised = exc
check("AI12 the queue list names the same row instead of dying on it",
      _ai_queue_raised is None
      and any('vidQHn3Ud1Y4' in label.text() for label in _ai_queue_row.findChildren(mod.QLabel)),
      (_ai_queue_raised, [label.text() for label in _ai_queue_row.findChildren(mod.QLabel)]))

check("AI13 the two places a playing track is named out loud go through the same helper",
      'f"Fetching stream: {entry_display_title(video)}..."' in _source
      and 'self.playback_started_signal.emit(entry_display_title(video), vid_id, paused_at_start)' in _source)
check("AI14 no display line reads a title the way the one that died did",
      _source.count("video.get('title', 'Unknown')") == 0
      and open(SRC, encoding="utf-8").read().count("q['video'].get('title'") == 0
      and _source.count('title = entry_display_title(video)') == 1
      and _source.count("t = entry_display_title(q['video'])") == 2,
      (_source.count("video.get('title', 'Unknown')"), _source.count('title = entry_display_title(video)')))
check("AI15 a playlist named into the recent list falls back to the address it was typed from, not to None",
      "entry_display_title(info, fallback=query)" in _source
      and "info.get('title', query)" not in _source)
check("AI16 the helper is the program's own, held by the module that reads search entries",
      'def entry_display_title' in open(os.path.join(os.path.dirname(SRC), "yt_msd", "ytdlp",
                                                     "runner.py"), encoding="utf-8").read()
      and any(module.__name__ == 'yt_msd.ytdlp.runner' for module in seam.owners('entry_display_title')),
      [module.__name__ for module in seam.owners('entry_display_title')])


# ---------------------------------------------------------------------------
# AJ. the fetched thumbnails are kept at the size a row paints them, the cache is
#     sized in what they cost, and a new search drops the ones it replaced.
# ---------------------------------------------------------------------------
print("=" * 72)
print("AJ. a fetched thumbnail is kept at the size the row paints it")

from collections import OrderedDict as _AJ_OD      # the cache is an LRU; the checks read it as one
from yt_msd.ui.widgets import THUMB_BOX_H as _AJ_BOX_H   # only the width is re-exported to the entry point

_AJ_BOX_BYTES = mod.THUMB_BOX_W * _AJ_BOX_H * 4     # RGBA, four bytes a pixel


def _aj_app(with_label=True, vid="ajVid"):
    """A MainApp carrying only what the thumbnail path touches, with no window built."""
    app = mod.MainApp.__new__(mod.MainApp)
    app.accent_color_name = "Blue"
    app._thumbnail_labels = {}
    app._playback_box = None
    app.thumbnail_cache = _AJ_OD()
    app.thumbnail_cache_size = 0
    app._thumb_generation = 0
    if with_label:
        label = mod.QLabel()
        label.setFixedSize(mod.THUMB_BOX_W, _AJ_BOX_H)
        app._thumbnail_labels[vid] = label
    return app


def _aj_arriving(seed):
    """A picture the size the app downloads one: i.ytimg.com's mqdefault is 320x180."""
    pm = mod.QPixmap(320, 180)
    pm.fill(mod.QColor((seed * 37) % 256, (seed * 91) % 256, (seed * 13) % 256))
    return pm


_aj_paint = _aj_app()
_aj_label = _aj_paint._thumbnail_labels["ajVid"]
_aj_paint._on_thumbnail_loaded("ajVid", _aj_arriving(1))
_aj_kept = _aj_paint.thumbnail_cache.get("ajVid")
check("AJ1 an arriving 320x180 thumbnail is painted at the size the box is",
      _aj_label.pixmap().width() == mod.THUMB_BOX_W and _aj_label.pixmap().height() == _AJ_BOX_H,
      (_aj_label.pixmap().width(), _aj_label.pixmap().height()))
check("AJ2 what is kept for the track is that painted box, not the picture that arrived",
      _aj_kept is not None and _aj_kept.width() == mod.THUMB_BOX_W and _aj_kept.height() == _AJ_BOX_H,
      None if _aj_kept is None else (_aj_kept.width(), _aj_kept.height()))
check("AJ3 the cache is totalled in the bytes the kept picture costs the process",
      _aj_paint.thumbnail_cache_size == mod.thumbnail_pixmap_bytes(_aj_kept)
      and _aj_paint.thumbnail_cache_size == _AJ_BOX_BYTES,
      (_aj_paint.thumbnail_cache_size, _AJ_BOX_BYTES))

_aj_before = (_aj_paint.thumbnail_cache_size, len(_aj_paint.thumbnail_cache))
_aj_paint._on_thumbnail_loaded("ajVid", _aj_kept)
check("AJ4 a cached thumbnail is painted as it is, so a re-scroll scales nothing a second time",
      (_aj_paint.thumbnail_cache_size, len(_aj_paint.thumbnail_cache)) == _aj_before
      and _aj_label.pixmap().width() == mod.THUMB_BOX_W,
      (_aj_before, _aj_paint.thumbnail_cache_size, len(_aj_paint.thumbnail_cache)))

with seam.patched("THUMBNAIL_CACHE_MAX_BYTES", 3 * _AJ_BOX_BYTES):
    _aj_trim = _aj_app(with_label=False)
    for _i in range(5):
        _aj_trim._remember_thumbnail("vid%d" % _i, mod.cover_thumbnail(_aj_arriving(_i)))
    check("AJ5 the cap counts the bytes kept and trims the pictures nothing is looking at",
          len(_aj_trim.thumbnail_cache) == 3 and _aj_trim.thumbnail_cache_size == 3 * _AJ_BOX_BYTES
          and list(_aj_trim.thumbnail_cache) == ["vid2", "vid3", "vid4"],
          (len(_aj_trim.thumbnail_cache), _aj_trim.thumbnail_cache_size, list(_aj_trim.thumbnail_cache)))
check("AJ6 the cap is stated in what a picture costs, not in the bytes it downloaded",
      "THUMBNAIL_CACHE_MAX_BYTES = 32 * 1024 * 1024" in _source
      and "self.thumbnail_cache_size += len(data)" not in _source,
      _source.count("self.thumbnail_cache_size += len(data)"))

_aj_gone = _aj_app(with_label=False)
_aj_gone._on_thumbnail_loaded("ajVid", _aj_arriving(3))
_aj_straggler = _aj_gone.thumbnail_cache.get("ajVid")
check("AJ7 a picture arriving for a row that has been torn down is kept, because that row is rebuilt when it scrolls back",
      _aj_straggler is not None and _aj_straggler.width() == mod.THUMB_BOX_W
      and _aj_gone.thumbnail_cache_size == _AJ_BOX_BYTES,
      (len(_aj_gone.thumbnail_cache), _aj_gone.thumbnail_cache_size))

r.thumbnail_cache = _AJ_OD({"vid0": mod.cover_thumbnail(_aj_arriving(4))})
r.thumbnail_cache_size = _AJ_BOX_BYTES
r._on_search_results(r.search_results, False, reset_view=False)
_pump()
check("AJ8 a redraw of the list that stays keeps the pictures its rows are rebuilt out of",
      "vid0" in r.thumbnail_cache and r.thumbnail_cache_size == _AJ_BOX_BYTES,
      (dict(r.thumbnail_cache), r.thumbnail_cache_size))

_aj_gen_before = getattr(r, "_thumb_generation", 0)
r._on_search_results(_r_videos, False)
_pump()
check("AJ9 a new search drops the pictures of the list it replaced",
      not r.thumbnail_cache and r.thumbnail_cache_size == 0,
      (len(r.thumbnail_cache), r.thumbnail_cache_size))
check("AJ10 a new search drops the fetches that list had queued with it",
      getattr(r, "_thumb_generation", 0) == _aj_gen_before + 1,
      (_aj_gen_before, getattr(r, "_thumb_generation", None)))


class _AJ_Pool:
    """Stands in for the app's shared fetch pool, and records what a row asked it for."""

    def __init__(self):
        self.submitted = []

    def submit(self, target, *args):
        self.submitted.append(args)


_aj_build = _aj_app()
_aj_build._fetch_thumbnail = lambda video: None
_aj_build._thumb_fetch_pool = _AJ_Pool()
_aj_row = mod.QWidget()
_aj_row.setFixedHeight(54)
_aj_video = {"id": "ajRow", "title": "Painted Row", "channel": "Chan"}
_aj_raised = None
try:
    _aj_build.build_result_ui(_aj_row, _aj_video, set())
except Exception as exc:
    _aj_raised = exc
check("AJ11 a result row asks the shared pool for its picture, and raises nothing",
      _aj_raised is None and _aj_build._thumb_fetch_pool.submitted == [(_aj_video,)],
      (_aj_raised, _aj_build._thumb_fetch_pool.submitted))
check("AJ12 no row starts a thread of its own, and a fetch for a replaced list stops short of the cache",
      "threading.Thread(target=self._fetch_thumbnail" not in _source
      and "if generation != self._thumb_generation:" in _method_source("def _fetch_thumbnail"),
      _source.count("threading.Thread(target=self._fetch_thumbnail"))
check("AJ13 closing the window cancels the thumbnail fetches still queued",
      "_thumb_pool.shutdown(wait=False, cancel_futures=True)" in _source[_source.index("def shutdown_for_exit"):][:1500])

# ---------------------------------------------------------------------------
# AK. every picture a fetch finishes gets painted. AJ wrote down what the fetch
#     path was meant to do and left the two things that made thumbnails come and
#     go untested: a download that landed while its row was scrolled out was
#     thrown away, so the row rebuilt out of nothing sat grey; and the cache was
#     read and marked by the fetch threads while the GUI thread walked it to trim
#     it, which raises, in a thread whose exceptions nobody ever reads.
# ---------------------------------------------------------------------------
print("=" * 72)
print("AK. a finished fetch paints, out of the cache the second time, under one lock")

import inspect as _AK_inspect
import threading as _AK_threading
import urllib.request as _AK_request
from yt_msd.ui.widgets import THUMBNAIL_FETCH_WORKERS as _AK_WORKERS

_AK_urlopen = _AK_request.urlopen      # the attribute the entry point calls, kept to be given back


class _AK_Response:
    """What i.ytimg.com answers with, with no request leaving this machine."""

    def __init__(self, payload):
        self.payload = payload

    def read(self):
        return self.payload

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False


def _ak_fake_urlopen(payload, calls):
    """A stand-in for the download, counted, that hands back a real JPEG."""
    def _spy(request, *args, **kwargs):
        calls.append(request)
        return _AK_Response(payload)
    return _spy


def _ak_jpeg(seed):
    """A picture in the shape mqdefault answers in: 320x180, encoded as JPEG."""
    import io as _AK_io
    from PIL import Image as _AK_Image
    _buffer = _AK_io.BytesIO()
    _AK_Image.new("RGB", (320, 180), ((seed * 37) % 256, (seed * 91) % 256, (seed * 13) % 256)).save(_buffer, "JPEG")
    return _buffer.getvalue()


def _ak_wired(app):
    """Plays the part of the connection a real window gets from bootstrap.py.

    An app built with __new__ cannot have its thumbnail signal connected - Qt refuses
    with "Signal source has been deleted", because __init__ never ran - so the fetch's
    emit is caught here and handed to the slot the real window connects. On the GUI
    thread that is exactly what the real connection does. A check that never looked at
    the emit is the shape this bug had: nothing painted, nothing failed.
    """
    app.thumbnails_loaded_signal = _AK_Emits(app)
    return app


class _AK_Emits:
    """What a fetch emitted, and the paint slot that the app's signal is connected to."""

    def __init__(self, app):
        self.app = app
        self.emitted = []

    def emit(self, vid_id, pixmap):
        self.emitted.append((vid_id, pixmap))
        self.app._on_thumbnail_loaded(vid_id, pixmap)


_ak_hit = _ak_wired(_aj_app(vid="akHit"))
_ak_hit.thumbnail_cache["akHit"] = mod.cover_thumbnail(_aj_arriving(11))
_ak_calls = []
try:
    _AK_request.urlopen = _ak_fake_urlopen(_ak_jpeg(11), _ak_calls)
    _ak_hit._fetch_thumbnail({"id": "akHit"})
    _pump()
finally:
    _AK_request.urlopen = _AK_urlopen
check("AK1 a row whose picture is already cached is painted out of the cache, and downloads nothing",
      _ak_calls == [] and len(_ak_hit.thumbnails_loaded_signal.emitted) == 1
      and _ak_hit._thumbnail_labels["akHit"].pixmap().width() == mod.THUMB_BOX_W
      and _ak_hit._thumbnail_labels["akHit"].pixmap().height() == _AJ_BOX_H,
      (_ak_calls, _ak_hit._thumbnail_labels["akHit"].pixmap().rect().size()))

_ak_scales = []
_ak_real_cover = mod.cover_thumbnail


def _ak_counted_cover(pixmap, *args, **kwargs):
    _ak_scales.append(1)
    return _ak_real_cover(pixmap, *args, **kwargs)


_ak_scaled = _ak_wired(_aj_app(vid="akScaled"))
_ak_scaled.thumbnail_cache["akScaled"] = mod.cover_thumbnail(_aj_arriving(12))
_ak_calls2 = []
with seam.patched("cover_thumbnail", _ak_counted_cover):
    try:
        _AK_request.urlopen = _ak_fake_urlopen(_ak_jpeg(12), _ak_calls2)
        _ak_scaled._fetch_thumbnail({"id": "akScaled"})
        _pump()
    finally:
        _AK_request.urlopen = _AK_urlopen
check("AK2 the second visit is painted as the cached picture is, with no scaling done at all",
      _ak_scales == [] and _ak_scaled._thumbnail_labels["akScaled"].pixmap().width() == mod.THUMB_BOX_W,
      (_ak_scales, _ak_scaled._thumbnail_labels["akScaled"].pixmap().rect().size()))

_ak_dl = _ak_wired(_aj_app(vid="akDl"))
_ak_calls3 = []
try:
    _AK_request.urlopen = _ak_fake_urlopen(_ak_jpeg(5), _ak_calls3)
    _ak_dl._fetch_thumbnail({"id": "akDl"})
    _pump()
finally:
    _AK_request.urlopen = _AK_urlopen
_ak_dl_box = _ak_dl.thumbnail_cache.get("akDl")
check("AK3 a fetched picture is painted at the box size and kept at the box size",
      len(_ak_calls3) == 1 and _ak_dl._thumbnail_labels["akDl"].pixmap().width() == mod.THUMB_BOX_W
      and _ak_dl_box is not None and _ak_dl_box.height() == _AJ_BOX_H
      and _ak_dl.thumbnail_cache_size == _AJ_BOX_BYTES,
      (len(_ak_calls3), None if _ak_dl_box is None else (_ak_dl_box.width(), _ak_dl_box.height()),
       _ak_dl.thumbnail_cache_size))

_ak_back = _ak_wired(_aj_app(vid="akBack"))
_ak_calls4 = []
try:
    _AK_request.urlopen = _ak_fake_urlopen(_ak_jpeg(9), _ak_calls4)
    _ak_back._fetch_thumbnail({"id": "akBack"})                       # the row's first visit
    _pump()
    del _ak_back._thumbnail_labels["akBack"]                          # it scrolls out and is torn down
    _ak_back._on_thumbnail_loaded("akBack", _ak_back.thumbnail_cache["akBack"])   # nothing to paint into
    _ak_rebuilt = mod.QLabel()
    _ak_rebuilt.setFixedSize(mod.THUMB_BOX_W, _AJ_BOX_H)
    _ak_back._thumbnail_labels["akBack"] = _ak_rebuilt                # the same row, built again
    _ak_back._fetch_thumbnail({"id": "akBack"})
    _pump()
finally:
    _AK_request.urlopen = _AK_urlopen
check("AK4 a row scrolled out and back is painted out of the cache, on one download for the two visits",
      len(_ak_calls4) == 1 and _ak_rebuilt.pixmap().width() == mod.THUMB_BOX_W
      and len(_ak_back.thumbnail_cache) == 1,
      (len(_ak_calls4), _ak_rebuilt.pixmap().rect().size(), len(_ak_back.thumbnail_cache)))

_ak_stale = _ak_wired(_aj_app(vid="akStale"))
_ak_calls5 = []


def _ak_superseded_urlopen(payload, calls, app):
    """The download answering, with a new search landing while it was in flight - the
    moment the generation check exists for. Raising the generation before the fetch was
    asked would prove nothing: the number it compares is the one it read on the way in."""
    def _spy(request, *args, **kwargs):
        calls.append(request)
        app._drop_thumbnail_cache()
        return _AK_Response(payload)
    return _spy


try:
    _AK_request.urlopen = _ak_superseded_urlopen(_ak_jpeg(7), _ak_calls5, _ak_stale)
    _ak_stale._fetch_thumbnail({"id": "akStale"})
    _pump()
finally:
    _AK_request.urlopen = _AK_urlopen
check("AK5 a fetch superseded by a new search mid-download emits nothing, paints nothing and keeps nothing",
      len(_ak_calls5) == 1 and not _ak_stale.thumbnails_loaded_signal.emitted
      and not _ak_stale.thumbnail_cache and _ak_stale._thumbnail_labels["akStale"].pixmap().isNull(),
      (len(_ak_calls5), _ak_stale.thumbnails_loaded_signal.emitted, len(_ak_stale.thumbnail_cache)))

# The boxes are made on the GUI thread: what is being watched here is one cache being
# read, added to and trimmed by four threads at once, not Qt painting off the GUI thread.
_ak_boxes = [mod.cover_thumbnail(_aj_arriving(_i)) for _i in range(60)]
_ak_shared = _ak_wired(_aj_app(with_label=False))
for _i in range(40):
    _ak_shared._remember_thumbnail("ak%02d" % _i, _ak_boxes[_i])
_ak_errors = []


def _ak_worker(_offset):
    try:
        for _n in range(60):
            _key = "ak%02d" % ((_n + _offset) % 40)
            _ak_shared._fetch_thumbnail({"id": _key})
            _ak_shared._remember_thumbnail(_key, _ak_boxes[_n])
    except Exception as _exc:
        _ak_errors.append("%s: %s" % (type(_exc).__name__, _exc))


with seam.patched("THUMBNAIL_CACHE_MAX_BYTES", 12 * _AJ_BOX_BYTES):
    _ak_threads = [_AK_threading.Thread(target=_ak_worker, args=(k * 9,)) for k in range(4)]
    for _t in _ak_threads:
        _t.start()
    for _t in _ak_threads:
        _t.join()
    _pump()
_ak_sum = sum(mod.thumbnail_pixmap_bytes(_p) for _p in _ak_shared.thumbnail_cache.values())
check("AK6 four threads reading, adding to and trimming the same cache raise nothing and leave the total exact",
      not _ak_errors and _ak_shared.thumbnail_cache_size == _ak_sum
      and _ak_shared.thumbnail_cache_size <= 12 * _AJ_BOX_BYTES
      and len(_ak_shared.thumbnail_cache) <= 12,
      (_ak_errors[:2], _ak_shared.thumbnail_cache_size, _ak_sum, len(_ak_shared.thumbnail_cache)))


class _AK_DeadPool:
    """What the app's pool answers a row that was built after it was shut down."""

    def submit(self, target, *args):
        raise RuntimeError("cannot schedule new futures after shutdown")


_ak_dead = _aj_app(vid="akDead")
_ak_dead._fetch_thumbnail = lambda video: None
_ak_dead._thumb_fetch_pool = _AK_DeadPool()
_ak_dead_row = mod.QWidget()
_ak_dead_row.setFixedHeight(54)
_ak_dead_raised = None
try:
    _ak_dead.build_result_ui(_ak_dead_row, {"id": "akDead", "title": "Dead Pool Row", "channel": "Chan"}, set())
except Exception as _exc:
    _ak_dead_raised = _exc
check("AK7 a row built after the fetch pool is shut down builds itself and raises nothing",
      _ak_dead_raised is None, _ak_dead_raised)

_ak_bootstrap = _AK_inspect.getsource(mod.BootstrapMixin.__init__)
check("AK8 the burst of pictures a scroll asks for is answered by a named pool of workers, not one thread per row",
      "max_workers=THUMBNAIL_FETCH_WORKERS" in _ak_bootstrap and "max_workers=4" not in _ak_bootstrap
      and _AK_WORKERS >= 8,
      ("max_workers=THUMBNAIL_FETCH_WORKERS" in _ak_bootstrap, "max_workers=4" in _ak_bootstrap, _AK_WORKERS))

# ---------------------------------------------------------------------------
# AL. a row built for a track the app has already fetched is painted when it is
#     built. A scroll down and back tears every row in the pane down and builds it
#     again out of nothing, grey, and sends each one to the fetch pool for a picture
#     the cache was holding - which is the whole pane going grey for two seconds and
#     then filling in. The pane is a real scroll area shown off every screen here,
#     because the pass under test decides what to build by reading real geometry.
# ---------------------------------------------------------------------------
print("=" * 72)
print("AL. a rebuilt row wears the picture the cache already has, on the spot")

_al_scales = []


def _al_counted_cover(pixmap, *args, **kwargs):
    _al_scales.append(1)
    return _ak_real_cover(pixmap, *args, **kwargs)


_al_build = _aj_app(vid="alBuild")
_al_build.thumbnail_cache["alBuild"] = mod.cover_thumbnail(_aj_arriving(21))
_al_build._thumb_fetch_pool = _AJ_Pool()
_al_build_row = mod.QWidget()
_al_build_row.setFixedHeight(54)
_al_build_video = {"id": "alBuild", "title": "Cached Row", "channel": "Chan"}
_al_build_calls = []
with seam.patched("cover_thumbnail", _al_counted_cover):
    try:
        _AK_request.urlopen = _ak_fake_urlopen(_ak_jpeg(21), _al_build_calls)
        _al_build.build_result_ui(_al_build_row, _al_build_video, set())
    finally:
        _AK_request.urlopen = _AK_urlopen
_al_build_label = _al_build._thumbnail_labels["alBuild"]
check("AL1 a row built for a track the cache holds is painted as it is built - no download, no scaling, pool not asked",
      _al_build_calls == [] and _al_build._thumb_fetch_pool.submitted == [] and _al_scales == []
      and _al_build_label.pixmap().width() == mod.THUMB_BOX_W
      and _al_build_label.pixmap().height() == _AJ_BOX_H,
      (_al_build_calls, _al_build._thumb_fetch_pool.submitted, _al_scales,
       _al_build_label.pixmap().rect().size()))

_al_row2 = mod.QWidget()
_al_row2.setFixedHeight(54)
_al_row2.setProperty("video", {"id": "alCycle", "title": "Scroll Cycle", "channel": "Chan"})
_al_cycle = _ak_wired(_aj_app(with_label=False))
_al_cycle._thumb_fetch_pool = _AJ_Pool()
_al_cycle_video = _al_row2.property("video")
_al_cycle_calls = []
try:
    _AK_request.urlopen = _ak_fake_urlopen(_ak_jpeg(22), _al_cycle_calls)
    _al_cycle.build_result_ui(_al_row2, _al_cycle_video, set())               # first visit: grey at build
    _al_first_label = _al_cycle._thumbnail_labels["alCycle"]
    _al_grey_at_build = _al_first_label.pixmap().isNull()
    _al_cycle._fetch_thumbnail(_al_cycle_video)                              # the fetch does its job
    _pump()
    _al_after_fetch = _al_first_label.pixmap().width()
    _al_cycle.clear_result_ui(_al_row2)                                      # scrolled out of the band
    _al_cycle.build_result_ui(_al_row2, _al_cycle_video, set())             # scrolled back
    _al_second_label = _al_cycle._thumbnail_labels["alCycle"]
    _al_on_rebuild = _al_second_label.pixmap().width()                       # no _pump() here: it is now
finally:
    _AK_request.urlopen = _AK_urlopen
check("AL2 a row torn down by a scroll and built again wears its picture the moment it is built, not two seconds later",
      _al_grey_at_build and _al_after_fetch == mod.THUMB_BOX_W and _al_on_rebuild == mod.THUMB_BOX_W
      and _al_cycle_calls == [_al_cycle_calls[0]] and len(_al_cycle.thumbnail_cache) == 1,
      (_al_grey_at_build, _al_after_fetch, _al_on_rebuild, len(_al_cycle_calls),
       len(_al_cycle.thumbnail_cache)))
check("AL3 the row built again asks the fetch pool for nothing, because the picture was already there",
      _al_cycle._thumb_fetch_pool.submitted == [(_al_cycle_video,)],
      _al_cycle._thumb_fetch_pool.submitted)

_al_gone = _ak_wired(_aj_app(vid="alGone"))
del _al_gone._thumbnail_labels["alGone"]        # the row is gone and the picture was never fetched
_al_gone_calls = []
try:
    _AK_request.urlopen = _ak_fake_urlopen(_ak_jpeg(23), _al_gone_calls)
    _al_gone._fetch_thumbnail({"id": "alGone"})
    _pump()
finally:
    _AK_request.urlopen = _AK_urlopen
check("AL4 a fetch whose row was torn down while it was queued downloads nothing, leaving the workers to the rows on screen",
      _al_gone_calls == [] and not _al_gone.thumbnail_cache
      and not _al_gone.thumbnails_loaded_signal.emitted,
      (_al_gone_calls, len(_al_gone.thumbnail_cache), _al_gone.thumbnails_loaded_signal.emitted))

_al_pre = _ak_wired(_aj_app(with_label=False))
_al_pre_calls = []
try:
    _AK_request.urlopen = _ak_fake_urlopen(_ak_jpeg(24), _al_pre_calls)
    _al_pre._fetch_thumbnail({"id": "alPre"}, True)          # no row built for it - that is the point
    _pump()
finally:
    _AK_request.urlopen = _AK_urlopen
check("AL5 a prefetch is allowed to fetch the row it is ahead of, and what it gets is kept at the box size",
      len(_al_pre_calls) == 1 and _al_pre.thumbnail_cache.get("alPre") is not None
      and _al_pre.thumbnail_cache["alPre"].width() == mod.THUMB_BOX_W,
      (len(_al_pre_calls), list(_al_pre.thumbnail_cache)))


class _AL_Pane:
    """The results pane the lazy pass works on, holding only what that pass reads.

    A real QScrollArea shown off every screen: the pass decides what to build and what to prefetch
    from the placeholders' geometry, and a widget that was never laid out has no geometry to read.
    """

    lazy_load_visible_results = mod.MainApp.lazy_load_visible_results
    build_result_ui = mod.MainApp.build_result_ui
    clear_result_ui = mod.MainApp.clear_result_ui
    _cached_thumbnail = mod.MainApp._cached_thumbnail
    _thumbnail_cache_lock = mod.MainApp._thumbnail_cache_lock
    _thumbnail_wants_a_fetch = mod.MainApp._thumbnail_wants_a_fetch
    _thumb_fetch_lock = mod.MainApp._thumb_fetch_lock
    _recheck_thumb_hover = lambda self: None      # the pass ends settling a play button; not under test

    def __init__(self, videos):
        self.search_results = videos
        self.queue_items = []
        self._thumbnail_labels = {}
        self.thumbnail_cache = _AJ_OD()
        self.thumbnail_cache_size = 0
        self._thumbnail_lock = _AK_threading.Lock()
        self._thumb_generation = 0
        self._thumb_inflight = {}          # the pictures being fetched right now
        self._thumb_failed_at = {}         # and the ones the last ask could not get
        self._playback_box = None
        self.accent_color_name = "Blue"
        self._thumb_fetch_pool = _AJ_Pool()
        self._fetch_thumbnail = lambda video, prefetch=False: None
        _pane = mod.QWidget()
        self.results_vbox = mod.QVBoxLayout(_pane)
        self.results_vbox.setContentsMargins(0, 0, 0, 0)
        for _v in videos:
            _ph = mod.QWidget()
            _ph.setFixedHeight(54)
            _ph.setProperty("video", _v)
            _ph.setProperty("has_ui", False)
            self.results_vbox.addWidget(_ph)
        self._area = mod.QScrollArea()
        self._area.setWidgetResizable(True)
        self._area.setWidget(_pane)
        self._area.resize(420, 300)
        self._area.move(-32000, 0)
        self.results_area = self._area
        self._area.show()
        _pump()

    def asked_ids(self):
        return [args[0]["id"] for args in self._thumb_fetch_pool.submitted]

    def built_ids(self):
        return [self.results_vbox.itemAt(_i).widget().property("video")["id"]
                for _i in range(self.results_vbox.count())
                if self.results_vbox.itemAt(_i).widget().property("has_ui")]


from yt_msd.ui.widgets import THUMBNAIL_PREFETCH_ROWS as _AL_CAP
from yt_msd.ui.widgets import THUMBNAIL_RETRY_WAIT_SECONDS as _AL_REST

_al_videos = [{"id": "alP%02d" % _i, "title": "Row %d" % _i, "channel": "Chan"} for _i in range(30)]
_al_pane = _AL_Pane(_al_videos)
_al_pane.thumbnail_cache["alP13"] = mod.cover_thumbnail(_aj_arriving(13))   # fetched already, in the prefetch band
_al_pane.lazy_load_visible_results()
_al_asked = _al_pane.asked_ids()
_al_built = _al_pane.built_ids()
_al_prefetch = _al_asked[len(_al_built):]
check("AL6 a scroll pass builds the rows in its band and prefetches the rows just outside it, asking nothing it already has",
      len(_al_built) >= 5 and 0 < len(_al_prefetch) <= _AL_CAP and "alP13" not in _al_asked
      and len(set(_al_asked)) == len(_al_asked),
      (len(_al_built), len(_al_prefetch), _AL_CAP, "alP13" in _al_asked))
check("AL7 the rows on screen are asked for ahead of the prefetch, and the prefetch starts at the row nearest the band",
      _al_asked[:len(_al_built)] == _al_built and bool(_al_prefetch)
      and _al_prefetch[0] == "alP%02d" % len(_al_built),
      (_al_asked[:len(_al_built) + 2], _al_prefetch[:4]))

# AL8-AL10: the rows already on screen, built, and still wearing nothing. A row is only ever
# asked for once when it is built, so anything that went wrong with that one ask - a reset
# connection, a fetch cancelled by the search that replaced the list, a picture trimmed out from
# under a row that stayed on screen - left the row grey until the listener scrolled it out of the
# pane and back to make it build again. The pass now asks again for the rows it can see, and the
# three reasons not to ask are the ones that would make it a storm.
# The pass is run again on the pane AL6 ran it on: the rows it built there are still built and
# still without a picture, and a second pass is exactly what a scroll of the same pane is. (A
# second pane of this shape is not to be had: closing the first one's area once a second one
# exists faults inside Qt - the harness's problem, not the program's.)
_al_pane._thumb_fetch_pool.submitted.clear()       # the pass above asked when it built these rows
_al_pane.lazy_load_visible_results()
_al_swept = _al_pane.asked_ids()
check("AL8 rows on screen that were built and never got a picture are asked for again, ahead of the rows below the screen",
      _al_swept[:len(_al_built)] == _al_built and bool(_al_swept[len(_al_built):])
      and len(set(_al_swept)) == len(_al_swept),
      (_al_swept[:len(_al_built) + 2], _al_built[:2]))

_al_owed = _al_built[:3]
_al_pane._thumb_failed_at[_al_owed[0]] = time.monotonic()    # the ask that just failed
_al_pane._thumb_inflight[_al_owed[1]] = time.monotonic()     # an ask still running
_al_pane.thumbnail_cache[_al_owed[2]] = mod.cover_thumbnail(_aj_arriving(2))   # already got it
_al_pane._thumb_fetch_pool.submitted.clear()
_al_pane.lazy_load_visible_results()
_al_refused = set(_al_pane.asked_ids())
check("AL9 the pass asks nothing for a picture that is kept, already being fetched, or resting after a failure",
      not (set(_al_owed) & _al_refused), sorted(set(_al_owed) & _al_refused))
_al_pane._thumb_failed_at[_al_owed[0]] = time.monotonic() - _AL_REST - 1   # the rest is over
_al_pane._thumb_inflight.pop(_al_owed[1])
_al_pane._thumb_fetch_pool.submitted.clear()
_al_pane.lazy_load_visible_results()
_al_reasked = set(_al_pane.asked_ids())
check("AL10 and the same two rows are asked for again once the failure has had its rest",
      set(_al_owed[:2]) <= _al_reasked and _al_owed[2] not in _al_reasked, sorted(_al_reasked)[:6])
_al_pane.results_area.close()

# ---------------------------------------------------------------------------
# AM. the same picture is asked for once, tried three times, and then rested on.
#     The report is that a whole window of thumbnails went grey at once and two or
#     three stayed grey for the rest of the session. Three things made that. A row is
#     built again every time it scrolls back into view, and every one of those builds
#     sent its own request for a picture a prefetch was already downloading, so one
#     scroll spent a dozen requests on six pictures and the workers were busy with
#     duplicates while the rows on screen waited. A download that failed once was
#     never asked for again, for the life of the session, for that track. And a
#     search burst eats one or two of a dozen near-simultaneous requests, which is
#     the pattern that greys a window and is over by the next second.
# ---------------------------------------------------------------------------
print("=" * 72)
print("AM. the same picture is claimed once, tried three times, and then rested on")

from yt_msd.ui.widgets import (THUMBNAIL_FETCH_ATTEMPTS as _AM_ATTEMPTS,
                               THUMBNAIL_RETRY_SECONDS as _AM_WAIT,
                               THUMBNAIL_RETRY_WAIT_SECONDS as _AM_REST)
import urllib.request as _AM_request          # the module the entry point downloads through


class _AM_Download:
    """The download, counted, that answers with a cut socket the first `fails` times and a real
    JPEG after that - the shape of a search burst that eats one or two of its own requests."""

    def __init__(self, fails, payload):
        self.fails, self.payload, self.calls = fails, payload, []

    def __call__(self, request, *args, **kwargs):
        self.calls.append(request)
        if len(self.calls) <= self.fails:
            raise OSError("[WinError 10054] An existing connection was forcibly closed by the remote host")
        return _AK_Response(self.payload)


_am_tired = _ak_wired(_aj_app(vid="amTired"))
_am_late = _ak_wired(_aj_app(vid="amLate"))
_am_busy = _ak_wired(_aj_app(vid="amBusy"))
_am_never = _AM_Download(_AM_ATTEMPTS, _ak_jpeg(31))
_am_short = _AM_Download(1, _ak_jpeg(32))
_am_busy_download = _AM_Download(0, _ak_jpeg(33))
with seam.patched("THUMBNAIL_RETRY_SECONDS", 0.01):   # the wait between tries, not the fact of one
    try:
        _AM_request.urlopen = _am_never
        _am_tired._fetch_thumbnail({"id": "amTired"})
        _pump()
        _AM_request.urlopen = _am_short
        _am_late._fetch_thumbnail({"id": "amLate"})
        _pump()
        _am_busy._claim_thumbnail_fetch("amBusy")     # a prefetch got there first
        _AM_request.urlopen = _am_busy_download
        _am_busy._fetch_thumbnail({"id": "amBusy"})
        _pump()
    finally:
        _AM_request.urlopen = _AK_urlopen

check("AM1 a picture that will not download is asked for the number of times the program says, and no more",
      len(_am_never.calls) == _AM_ATTEMPTS and _AM_ATTEMPTS == 3,
      (len(_am_never.calls), _AM_ATTEMPTS))
check("AM2 a track whose picture would not come is written down as one to rest on, and nothing is painted for it",
      getattr(_am_tired, "_thumb_failed_at", {}).get("amTired") is not None
      and _am_tired.thumbnails_loaded_signal.emitted == [] and "amTired" not in _am_tired.thumbnail_cache,
      (getattr(_am_tired, "_thumb_failed_at", {}), _am_tired.thumbnails_loaded_signal.emitted))
check("AM3 a picture that answers on a later try is painted, and it stops asking the moment it has one",
      len(_am_short.calls) == 2 and 2 < _AM_ATTEMPTS
      and len(_am_late.thumbnails_loaded_signal.emitted) == 1
      and "amLate" in _am_late.thumbnail_cache
      and "amLate" not in getattr(_am_late, "_thumb_failed_at", {}),
      (len(_am_short.calls), _AM_ATTEMPTS, len(_am_late.thumbnails_loaded_signal.emitted),
       getattr(_am_late, "_thumb_failed_at", {})))
check("AM4 a picture already being fetched is not fetched a second time by the row that asked after it",
      _am_busy_download.calls == [] and _am_busy.thumbnails_loaded_signal.emitted == []
      and "amBusy" in getattr(_am_busy, "_thumb_inflight", {}),
      (_am_busy_download.calls, getattr(_am_busy, "_thumb_inflight", {})))

_am_wants = _ak_wired(_aj_app(with_label=False))
_am_wants.thumbnail_cache["amCache"] = mod.cover_thumbnail(_aj_arriving(34))
_am_wants._claim_thumbnail_fetch("amFlight")
_am_wants._release_thumbnail_fetch("amRest", failed=True)
_am_wants._thumb_failed_at["amRested"] = time.monotonic() - _AM_REST - 1
_am_wants._thumb_failed_at["amRest"] = time.monotonic()
check("AM5 the question fetch and sweep both ask answers no to a cached, an in-flight or a resting picture, and yes once it has rested",
      not _am_wants._thumbnail_wants_a_fetch("amCache")
      and not _am_wants._thumbnail_wants_a_fetch("amFlight")
      and not _am_wants._thumbnail_wants_a_fetch("amRest")
      and _am_wants._thumbnail_wants_a_fetch("amRested")
      and _am_wants._thumbnail_wants_a_fetch("amNever"),
      [_n for _n in ("amCache", "amFlight", "amRest", "amRested", "amNever")
       if _am_wants._thumbnail_wants_a_fetch(_n) != (_n in ("amRested", "amNever"))])

_am_cancelled = _ak_wired(_aj_app(vid="amGone"))
_am_cancelled_calls = []
try:
    _AM_request.urlopen = _ak_superseded_urlopen(_ak_jpeg(35), _am_cancelled_calls, _am_cancelled)
    _am_cancelled._fetch_thumbnail({"id": "amGone"})
    _pump()
finally:
    _AM_request.urlopen = _AK_urlopen
check("AM6 a fetch the new search cancelled is let go, not left claiming its track is still being fetched",
      _am_cancelled_calls and getattr(_am_cancelled, "_thumb_inflight", None) == {}
      and not getattr(_am_cancelled, "_thumb_failed_at", {})
      and _am_cancelled.thumbnails_loaded_signal.emitted == [],
      (len(_am_cancelled_calls), getattr(_am_cancelled, "_thumb_inflight", None),
       getattr(_am_cancelled, "_thumb_failed_at", {})))

_am_reset = _ak_wired(_aj_app(vid="amReset"))
_am_reset._release_thumbnail_fetch("amReset", failed=True)   # the ask that failed, just now
_am_reset._drop_thumbnail_cache()               # the search that replaced the list it failed on
check("AM7 a new search does not make a track that came back in it wait out the rest its old list earned",
      "amReset" not in getattr(_am_reset, "_thumb_failed_at", {}) and _am_reset._thumb_generation == 1,
      (getattr(_am_reset, "_thumb_failed_at", {}), _am_reset._thumb_generation))
check("AM8 the tries, the wait and the rest are constants the program holds, not numbers only the harness reads",
      all(f"{_name} = {_value}" in _source for _name, _value in
          (("THUMBNAIL_FETCH_ATTEMPTS", _AM_ATTEMPTS), ("THUMBNAIL_RETRY_SECONDS", _AM_WAIT),
           ("THUMBNAIL_RETRY_WAIT_SECONDS", _AM_REST)))
      and 0 < _AM_WAIT <= 1.0 and 4 <= _AM_REST <= 30,
      (_AM_ATTEMPTS, _AM_WAIT, _AM_REST))

# ---------------------------------------------------------------------------
# AN. the asks a stream resolution is given, and what an answer has to pass before
#     it is played. The report is "check your internet connection" over a video that
#     plays fine the second time it is clicked. Two things made that: one yt-dlp run
#     was all a resolution ever got, and the reason yt-dlp gave was thrown away. So the
#     reason decides - a failure of the wire between this machine and YouTube is asked
#     again after a short wait, a failure of the answer is asked again after a beat
#     because it is a fresh request either way, and a failure of the track is not asked
#     again at all - and a row that has no stream stopped being reported as a failed
#     search (AH6a, AH11a, AH16).
#     Which asks are worth making was measured by opening the answers in libVLC itself,
#     which is the only judge that matters (AN7-AN9b): a client that resolves every row
#     and plays none of them, and a client that plays every row it resolves, turned out
#     to be different clients. That is also why nothing is handed to the player until it
#     has been fetched once with the one header the player will carry (AN10-AN13) - a
#     dead link looks like a success to everything upstream of the speaker.
# ---------------------------------------------------------------------------
print("=" * 72)
print("AN. the asks a stream resolution is given, and what an answer has to pass first")

import yt_msd.ytdlp.runner as _AN_runner


class _AN_FakeRun:
    """The yt-dlp run, answered from a list of what it would hand back or raise, and counted -
    each answer records the timeout that ask was given and the arguments it was asked with."""

    def __init__(self, answers):
        self.answers, self.timeouts, self.args = list(answers), [], []

    def __call__(self, args, timeout=None):
        self.timeouts.append(timeout)
        self.args.append(list(args))
        _answer = self.answers.pop(0)
        if isinstance(_answer, BaseException):
            raise _answer
        return _answer


_AN_STREAM = {"url": "https://video.invalid/stream.m4a", "http_headers": {"User-Agent": "yt-msd/1"}}
_AN_STREAM2 = {"url": "https://video.invalid/asked-again.m4a", "http_headers": {"User-Agent": "yt-msd/2"}}


class _AN_FakeCheck:
    """The preflight a stream URL is given, answered from a list of verdicts and recorded.

    Each call records the link and the User-Agent it was asked about, which is how the checks know
    the answer was fetched with the same header the player is going to be handed and not with
    something more flattering.
    """

    def __init__(self, verdicts):
        self.verdicts, self.checked = list(verdicts), []

    def __call__(self, url, user_agent, timeout=None):
        self.checked.append((url, user_agent))
        return self.verdicts.pop(0) if self.verdicts else True


def _an_resolve(answers, verdicts=None):
    """What resolve_stream_url makes of a run that answered like `answers` and links that answered
    the preflight like `verdicts`, with the wait between asks shortened to the fact of a wait rather
    than the length of one. The fourth thing it hands back is what was preflighted, in order."""
    _fake, _check = _AN_FakeRun(answers), _AN_FakeCheck(verdicts or [])
    _saved = (_AN_runner.run_yt_dlp_json, _AN_runner.STREAM_RETRY_SECONDS,
              _AN_runner.stream_url_answers)
    _AN_runner.run_yt_dlp_json = _fake
    _AN_runner.STREAM_RETRY_SECONDS = 0.01
    _AN_runner.stream_url_answers = _check
    try:
        _raised, _result = None, _AN_runner.resolve_stream_url("anVid")
    except Exception as _exc:
        _raised, _result = _exc, None
    finally:
        (_AN_runner.run_yt_dlp_json, _AN_runner.STREAM_RETRY_SECONDS,
         _AN_runner.stream_url_answers) = _saved
    return _fake, _result, _raised, _check.checked


_AN_WIRE = ["<urlopen error [WinError 10054] An existing connection was forcibly closed by the remote host>",
            "<urlopen error [WinError 10053] An established connection was aborted by the software in your host machine>",
            "The read operation timed out",
            "ERROR: Unable to download JSON metadata: HTTP Error 503: Service Unavailable",
            "ERROR: Unable to download webpage: HTTP Error 500: Internal Server Error",
            "ERROR: [youtube] anVid: HTTP Error 429: Too Many Requests",
            "ERROR: [youtube] anVid: HTTP Error 509: Bandwidth Limit Exceeded",
            "HTTP Error 408: Request Timeout"]
_AN_TRACK = ["ERROR: [youtube] anVid: Requested format is not available",
             "ERROR: [youtube] anVid: Video unavailable",
             "ERROR: [youtube] anVid: Video is not available",
             "ERROR: Unable to download JSON metadata: HTTP Error 404: Not Found",
             "ERROR: [youtube] anVid: HTTP Error 403: Forbidden",
             "ERROR: unable to extract webpage"]
check("AN1 a failure of the wire is read as the wire's, and a failure of the track as the track's",
      all(_AN_runner.stream_failure_is_transient(_m) for _m in _AN_WIRE)
      and not any(_AN_runner.stream_failure_is_transient(_m) for _m in _AN_TRACK),
      ([_m for _m in _AN_WIRE if not _AN_runner.stream_failure_is_transient(_m)],
       [_m for _m in _AN_TRACK if _AN_runner.stream_failure_is_transient(_m)]))

_an_wire = _an_resolve([OSError(_AN_WIRE[0]), _AN_STREAM])
check("AN2 a resolution the wire let down is asked for again, and the second answer is the one played",
      len(_an_wire[0].timeouts) == 2 and _an_wire[1] == (_AN_STREAM["url"], _AN_STREAM["http_headers"]["User-Agent"])
      and _an_wire[2] is None,
      (_an_wire[0].timeouts, _an_wire[1], str(_an_wire[2])))
_an_no = _an_resolve([RuntimeError(_AN_TRACK[1])])
check("AN3 a resolution YouTube answered no to is asked once, because it answers the same way twice",
      len(_an_no[0].timeouts) == 1 and isinstance(_an_no[2], RuntimeError),
      (_an_no[0].timeouts, str(_an_no[2])))
_an_late_pick = _an_resolve([_AN_runner.StreamFetchSupersededError("superseded by a newer pick")])
check("AN4 a resolution a newer pick took over is never asked again - the newer pick owns the player",
      len(_an_late_pick[0].timeouts) == 1
      and isinstance(_an_late_pick[2], _AN_runner.StreamFetchSupersededError),
      (_an_late_pick[0].timeouts, type(_an_late_pick[2]).__name__))
_an_down = _an_resolve([OSError(_AN_WIRE[2]), OSError(_AN_WIRE[0]), OSError(_AN_WIRE[1])])
check("AN5 a wire that stays down works the whole ladder and gives up with the reason it gave last, rather than looping",
      len(_an_down[0].timeouts) == _AN_runner.STREAM_FETCH_ATTEMPTS
      and _an_down[1] is None and isinstance(_an_down[2], OSError),
      (_an_down[0].timeouts, str(_an_down[2])))
check("AN6 every ask after the first is given a shorter patience, so a dead connection costs one pause",
      _an_wire[0].timeouts == [_AN_runner.YTDLP_EXTRACT_TIMEOUT, _AN_runner.STREAM_RETRY_TIMEOUT]
      and 0 < _AN_runner.STREAM_RETRY_TIMEOUT < _AN_runner.YTDLP_EXTRACT_TIMEOUT
      and "STREAM_FETCH_ATTEMPTS = len(STREAM_PLAYER_CLIENTS)" in _source
      and _AN_runner.STREAM_FETCH_ATTEMPTS == len(_AN_runner.STREAM_PLAYER_CLIENTS) >= 2,
      (_an_wire[0].timeouts, _AN_runner.STREAM_RETRY_TIMEOUT, _AN_runner.YTDLP_EXTRACT_TIMEOUT))

# `Requested format is not available` is not the wire and not the track's own fault either: it is the
# ask having nothing to hand over, and it is measured (see STREAM_PLAYER_CLIENTS in the runner) as the
# answer behind most of the "it failed, I clicked it again and it played" reports. So one track is
# asked about more than once, and the ask that gets played is the one that came back with something
# the player is allowed to fetch.
#
# `No video formats found!` is in this list because leaving it out was the second half of the bug:
# it is what yt-dlp 2026.12.06 prints when the client asked has nothing to give, and the marker the
# list carried instead - "no formats found" - does not appear in it. An ask that answered that way
# was read as YouTube's verdict about the track, the ladder stopped with it, and the row was reported
# unplayable without the client that answers ever being asked.
_AN_ASK_ANSWERS = [_AN_TRACK[0],
                   "ERROR: [youtube] anVid: The page needs to be reloaded.",
                   "ERROR: [youtube] anVid: no formats found",
                   "ERROR: [youtube] anVid: No video formats found!"]
_an_client = _an_resolve([RuntimeError(_AN_TRACK[0]), _AN_STREAM])
check("AN7 a stream the first ask had nothing to offer is asked for again, and the second answer is the one played",
      len(_an_client[0].args) == 2
      and "youtube:player_client=%s" % _AN_runner.STREAM_PLAYER_CLIENTS[0]
          in " ".join(_an_client[0].args[0])
      and "youtube:player_client=%s" % _AN_runner.STREAM_PLAYER_CLIENTS[1]
          in " ".join(_an_client[0].args[1])
      and _an_client[1] == (_AN_STREAM["url"], _AN_STREAM["http_headers"]["User-Agent"])
      and _an_client[2] is None,
      (" | ".join(" ".join(_a) for _a in _an_client[0].args), _an_client[1], str(_an_client[2])))
check("AN8 an answer that indicts the ask is read as the ask's, and an answer that names the track or the wire is not",
      all(_AN_runner.stream_failure_wants_another_ask(_m) for _m in _AN_ASK_ANSWERS)
      and not any(_AN_runner.stream_failure_wants_another_ask(_m) for _m in _AN_TRACK[1:])
      and not any(_AN_runner.stream_failure_wants_another_ask(_m) for _m in _AN_WIRE),
      ([_m for _m in _AN_ASK_ANSWERS if not _AN_runner.stream_failure_wants_another_ask(_m)],
       [_m for _m in _AN_TRACK[1:] + _AN_WIRE if _AN_runner.stream_failure_wants_another_ask(_m)]))
check("AN9 the ladder is a constant of clients measured to play, opening on the fastest one that hands the player a file and closing on the one that has never missed",
      "STREAM_PLAYER_CLIENTS = (" in _source
      and set(_AN_runner.STREAM_PLAYER_CLIENTS) <= {"visionos", "web_embedded"}
      and _AN_runner.STREAM_PLAYER_CLIENTS[0] == "visionos"
      and _AN_runner.STREAM_PLAYER_CLIENTS.count("visionos") >= 2
      and _AN_runner.STREAM_PLAYER_CLIENTS[-1] == "web_embedded"
      and len(_AN_runner.STREAM_PLAYER_CLIENTS) <= 4
      and all("youtube:player_client=%s" % _c in " ".join(_AN_runner.stream_cli_args(_c))
              for _c in set(_AN_runner.STREAM_PLAYER_CLIENTS))
      and "youtube:player_client=%s" % _AN_runner.STREAM_PLAYER_CLIENTS[0]
          in " ".join(_AN_runner.stream_cli_args()),
      (" ".join(_AN_runner.stream_cli_args()), _AN_runner.STREAM_PLAYER_CLIENTS))
check("AN9c every client that answered nothing in that measurement, or answered something the player never opened, is out of the ladder",
      not {"android", "mweb", "tv", "tv_embedded", "web_safari", "ios", "default",
           "android_vr", "web", "tv_simply"} & set(_AN_runner.STREAM_PLAYER_CLIENTS),
      (_AN_runner.STREAM_PLAYER_CLIENTS,))
check("AN9b an answer with nothing to give is re-asked sooner than a failure of the wire, because only the wire needs the wait",
      "STREAM_REASK_SECONDS = " in _source
      and 0 < _AN_runner.STREAM_REASK_SECONDS < _AN_runner.STREAM_RETRY_SECONDS
      and "STREAM_RETRY_SECONDS if for_the_wire else STREAM_REASK_SECONDS" in _source,
      (_AN_runner.STREAM_REASK_SECONDS, _AN_runner.STREAM_RETRY_SECONDS))

# A link that resolves is not the same thing as a stream. Measured again on 28 Dec 2026: `android_vr`
# answered all four rows and the player opened none of them - three of its links were 403 to the one
# header the player is given, and the fourth answered that GET 206 and still opened nothing. An answer
# like that is worse than a refusal, because the app believes it, so no answer is played until it has
# been fetched with the header the player will carry - and what that buys is the 403s, which are most
# of them, not the last one.
_an_dead = _an_resolve([_AN_STREAM, _AN_STREAM2], verdicts=[False, True])
check("AN10 a stream URL that will not answer the player's own header is not played - the track is asked again, and the second link is",
      len(_an_dead[0].args) == 2
      and _an_dead[1] == (_AN_STREAM2["url"], _AN_STREAM2["http_headers"]["User-Agent"])
      and _an_dead[3] == [(_AN_STREAM["url"], _AN_STREAM["http_headers"]["User-Agent"]),
                          (_AN_STREAM2["url"], _AN_STREAM2["http_headers"]["User-Agent"])]
      and _an_dead[2] is None,
      (_an_dead[0].args, _an_dead[1], _an_dead[3], str(_an_dead[2])))
_an_unheard = _an_resolve([_AN_STREAM], verdicts=[None])
check("AN11 a stream URL that could not be asked at all is still played, because no answer is not a refusal",
      _an_unheard[1] == (_AN_STREAM["url"], _AN_STREAM["http_headers"]["User-Agent"])
      and len(_an_unheard[0].args) == 1 and _an_unheard[2] is None,
      (_an_unheard[0].args, _an_unheard[1], str(_an_unheard[2])))


class _AN_Response:
    """What a stream link answers a ranged GET, good for one use and then gone."""

    def __init__(self, status):
        self.status = status

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False


class _AN_Urlopen:
    """The answer urllib gives the preflight, and the request it was asked with."""

    def __init__(self, outcome):
        self.outcome, self.asks = outcome, []

    def __call__(self, request, timeout=None):
        self.asks.append((request.full_url,
                          {_k.lower(): _k_v for _k, _k_v in request.headers.items()}, timeout))
        if isinstance(self.outcome, BaseException):
            raise self.outcome
        return self.outcome


import urllib.error      # the 403 a link that will not serve this machine answers with

_AN_LINK = "https://video.invalid/stream.m4a"
_AN_VERDICTS = {}
_saved_urlopen = _AN_runner.urllib.request.urlopen
for _what, _outcome, _believed in (
        ("serves bytes", _AN_Response(206), True),
        ("refuses the player", urllib.error.HTTPError(_AN_LINK, 403, "Forbidden", None, None), False),
        ("objects to the range only",
         urllib.error.HTTPError(_AN_LINK, 416, "Range Not Satisfiable", None, None), None),
        ("says nothing at all", OSError(_AN_WIRE[0]), None)):
    _spy = _AN_Urlopen(_outcome)
    _AN_runner.urllib.request.urlopen = _spy
    try:
        _AN_VERDICTS[_what] = (_AN_runner.stream_url_answers(_AN_LINK, "yt-msd/1"), _spy.asks[0])
    finally:
        _AN_runner.urllib.request.urlopen = _saved_urlopen
check("AN12 a stream link is believed when it answers, refused when it refuses, and neither when it says nothing or only objects to the range",
      all(_AN_VERDICTS[_what][0] is _believed
          for _what, _believed in (("serves bytes", True), ("refuses the player", False),
                                   ("objects to the range only", None),
                                   ("says nothing at all", None))),
      {_what: _v[0] for _what, _v in _AN_VERDICTS.items()})
check("AN13 what a link is asked is one ranged GET, carrying the one header the player will carry",
      all(_v[1][0] == _AN_LINK
          and _v[1][1].get("user-agent") == "yt-msd/1"
          and _v[1][1].get("range") == "bytes=0-%d" % _AN_runner.STREAM_PREFLIGHT_BYTES
          and _v[1][2] == _AN_runner.STREAM_PREFLIGHT_TIMEOUT
          for _v in _AN_VERDICTS.values())
      and f"STREAM_PREFLIGHT_TIMEOUT = {_AN_runner.STREAM_PREFLIGHT_TIMEOUT}" in _source
      and f"STREAM_PREFLIGHT_BYTES = {_AN_runner.STREAM_PREFLIGHT_BYTES}" in _source,
      {_what: _v[1] for _what, _v in _AN_VERDICTS.items()})

# ---------------------------------------------------------------------------
# AO. a reload spends a try, and only listening hands it back
#
#     X29, Z20c and Z48b ask what the listener is left holding. These ask what the program
#     decides about its own allowance for self-healing, because the loop that made a phone's
#     player churn once every few seconds was exactly this: a stream that had been re-resolved
#     counted as a stream that had got better, so the tries the watchdog holds in reserve were
#     handed back by the very reload that spent them, and a track nobody could hear re-resolved
#     itself for as long as it stayed in the player. A resolved URL is not proof of anything.
#     What proves something is the fresh media carrying the listener on past the point at which
#     it was reloaded - which only _watch_stream_liveness is in a position to see.
# ---------------------------------------------------------------------------
print("=" * 72)
print("AO. a reload spends a try, and only listening hands it back")
patch_resolve()
RESOLVE_CALLS.clear()

RESOLVE_HOLD[0] = 0.35          # keeps the reload in flight while the state it left behind is read
app = stream_app(dead=True)
check("AO1 starting a reload spends one of the tries held in reserve, and asks the fresh media for nothing yet",
      app._renew_loaded_stream(force=True) is True and app._stream_refetch_attempts == 1
      and app._stream_renew_probe_ms == -1,
      (app._stream_refetch_attempts, app._stream_renew_probe_ms))
RESOLVE_HOLD[0] = 0.0
RESOLVE_CALLS.clear()

app = stream_app(attempts=2, probe=-1)
app._note_loaded_stream("vid0", "https://example.test/renewed", "probe-agent", 0.0,
                        keep_pending_seek=True)
check("AO2 fresh media of the track already on the player keeps the tries that track's own reload spent",
      app._stream_refetch_attempts == 2 and app._stream_renew_probe_ms == -1,
      (app._stream_refetch_attempts, app._stream_renew_probe_ms))
app._note_loaded_stream("vid1", "https://example.test/next", "probe-agent")
check("AO2b and a different track's media is the one thing that starts clean, because the allowance of the track before it is nothing to carry across",
      app._stream_refetch_attempts == 0 and app._stream_renew_probe_ms is None,
      (app._stream_refetch_attempts, app._stream_renew_probe_ms))

app = stream_app(attempts=2, probe=-1)
app._watch_stream_liveness(mod.vlc.State.Playing, 20000)
check("AO3 the first position the fresh media ever reports is where its listening is measured from, and repays nothing",
      app._stream_refetch_attempts == 2 and app._stream_renew_probe_ms == 20000,
      (app._stream_refetch_attempts, app._stream_renew_probe_ms))
app._watch_stream_liveness(mod.vlc.State.Playing, 20000 + mod.STREAM_RENEW_OK_MS - 1)
check("AO3b one millisecond short of STREAM_RENEW_OK_MS of that media, and the try is still spent",
      app._stream_refetch_attempts == 2 and app._stream_renew_probe_ms == 20000,
      (app._stream_refetch_attempts, app._stream_renew_probe_ms))
app._watch_stream_liveness(mod.vlc.State.Playing, 20000 + mod.STREAM_RENEW_OK_MS)
check("AO3c STREAM_RENEW_OK_MS of the same media later the whole allowance is handed back - and the probe is spent along with it",
      app._stream_refetch_attempts == 0 and app._stream_renew_probe_ms is None,
      (app._stream_refetch_attempts, app._stream_renew_probe_ms))
app._stream_refetch_attempts = 2      # a second reload has spent tries again, but nothing armed a probe
app._watch_stream_liveness(mod.vlc.State.Playing, 800000)
check("AO3d and those tries are not handed back by listening on their own: it is the probe that was spent, not the counter, that gates a repayment",
      app._stream_refetch_attempts == 2 and app._stream_renew_probe_ms is None,
      (app._stream_refetch_attempts, app._stream_renew_probe_ms))

_level_as_it_was = mod.trace.get_level()
_stdout_as_it_was, sys.stdout = sys.stdout, _CapturedStdout()
mod.trace.set_level(1)
_renewed = stream_app(attempts=2, probe=10000)
_renewed._note_stream_renewed_ok(10000 + mod.STREAM_RENEW_OK_MS)      # the repayment, traced
mod.trace.set_level(0)
_silent = stream_app(attempts=2, probe=10000)
_silent._note_stream_renewed_ok(10000 + mod.STREAM_RENEW_OK_MS)       # the same repayment, untraced
_captured_renew = sys.stdout.text
sys.stdout = _stdout_as_it_was
mod.trace.set_level(_level_as_it_was)
check("AO4 --trace says in so many words that a reloaded stream carried on, which is the one thing that was invisible while the loop was running",
      "this track may heal itself again" in _captured_renew
      and f"{mod.STREAM_RENEW_OK_MS // 1000} s past the reload" in _captured_renew,
      _captured_renew)
check("AO4b and with --trace off that same repayment prints not one character, so knowing the loop ended costs a listener nothing",
      _captured_renew.count("this track may heal itself again") == 1, _captured_renew)

_stdout_as_it_was, sys.stdout = sys.stdout, _CapturedStdout()
mod.trace.set_level(1)
_last = stream_app(dead=True, attempts=mod.STREAM_REFETCH_LIMIT - 1)
_started_last_try = _last._renew_loaded_stream(force=True)
mod.trace.set_level(_level_as_it_was)
_captured_last = sys.stdout.text
sys.stdout = _stdout_as_it_was
check("AO5 the last try the program will make on a stream says which try it is, out of how many",
      _started_last_try is True
      and f"try {mod.STREAM_REFETCH_LIMIT} of {mod.STREAM_REFETCH_LIMIT}" in _captured_last,
      _captured_last)
_last._stream_refetching = False      # the thread the ask started is not what is being asked about
_asked_again = _last._renew_loaded_stream(force=True)
check("AO5b and the ask after that is refused outright: a spent allowance is the end of a stream's own trying, which is the wall the loop used to walk through",
      _asked_again is False and _last._stream_refetch_attempts == mod.STREAM_REFETCH_LIMIT,
      (_asked_again, _last._stream_refetch_attempts))
wait_for(lambda: _last.stream_refreshed_signal.calls)
unpatch()

_nl = _source[_source.index("def _note_loaded_stream"):]
_nl = _nl[:_nl.index("\n    def ")]
check("AO6 a refresh of the track already on the player is the one thing that keeps a spent allowance, and it is the same flag that keeps the position queued for that refresh",
      _nl.count("self._stream_refetch_attempts = 0") == 1
      and "if not keep_pending_seek:\n            self._stream_refetch_attempts = 0" in _nl,
      _nl[:200])
check("AO6b the allowance is only ever handed back where a position was heard moving, and is only ever spent in the one place a reload is started",
      _source.count("self._note_stream_renewed_ok(ms)") == 1
      and _source.count("self._stream_refetch_attempts += 1") == 1
      and "self._stream_renew_probe_ms = -1" in _source,
      (_source.count("self._note_stream_renewed_ok(ms)"),
       _source.count("self._stream_refetch_attempts += 1")))

# ---------------------------------------------------------------------------
# AP. media the player could not open is handed back, and only then called dead
#
#     AN asked what a stream resolution is allowed to do; AO what a reload is worth. Both are built
#     on there being something to watch - a position, an answer, a try spent. This is the case none of
#     them can see because it never produces anything: a link that answers the preflight and is then
#     refused by the player, which reports no position ever and sits in Ended or Opening while the
#     listener hears nothing. Measured on 11 Dec 2026 on this machine - six freshly resolved links
#     handed to libVLC through the app's own hand-off, muted - the first attempt opened nothing on
#     four of the six, each ending inside a second without ever leaving NothingSpecial, while the same
#     link handed over again 1.5 s later opened all six. Fetching the playlist first changed nothing
#     (0 of 3), and so did naming the demuxer: the link is fine, and the moment is what it wants.
# ---------------------------------------------------------------------------
print("=" * 72)
print("AP. media the player could not open is handed back, and only then called dead")
patch_resolve()
RESOLVE_CALLS.clear()


def never_opened_app(state=None, handoff=2.0, tries=0, seen=0, moved=None, carried=None,
                     played=False, url="https://example.test/minted"):
    """Media handed to the player `handoff` seconds ago that has never reported a position.

    `seen` is the largest position this media has ever reported. `moved` is whether it ever handed
    out a position above zero, and `carried` is how far into it the player ever took the listener -
    the two are asked separately because the honest answer in the program is computed rather than
    handed in: measured on 11 Dec 2026, libVLC holds a stream at position 0 - reporting Playing, with
    its length known - for one and a half to nearly three seconds, whether it is about to carry the
    music or about to fall over to Ended, and a link it refuses can hand out a few hundred milliseconds
    before it gives up. So a position above zero settles nothing on its own and `carried` is what
    settles it: in the program `_watch_stream_liveness` keeps the largest position heard, and
    STREAM_CARRIED_MS is the line. `carried` defaults to `seen`, which is the honest default - the
    largest position reported is as far as the listener was carried - and is only given its own value by
    the checks that need the two to disagree. `_has_played_current` is left False the way a freshly
    picked track leaves it, so the ended handling in update_player_ui stays out of these checks exactly
    as it stays out of the real one.
    """
    app = stream_app(state=state or mod.vlc.State.Ended, ms=0, url=url)
    app._stream_seen_ms = seen
    app._stream_ever_moved = (seen > 0) if moved is None else bool(moved)
    app._stream_carried_ms = seen if carried is None else carried
    # `played` is the player's own word that music was coming out - a tick that reported Playing with
    # time under it - which is a different thing from a position having been reported at all, and the
    # one that decides whether a short-lived media is a stream that started or a link that was refused.
    app._stream_ever_played = bool(played)
    app._stream_handoff_at = time.monotonic() - handoff
    app._stream_open_tries = tries
    app._stream_open_retried_at = None
    app._has_played_current = False
    return app


_ended = mod.vlc.State.Ended
app = never_opened_app()
check("AP1 a stream the player refused is handed back to it - the same link, the same header, no new resolution",
      app._watch_the_media_that_never_opened(_ended, 0) is True
      and app.vlc_player.played == 1 and len(app.vlc_instance.medias) == 1
      and app.vlc_instance.medias[0].url == "https://example.test/minted"
      and app.vlc_instance.medias[0].options == [":http-user-agent=probe-agent"]
      and app._stream_open_tries == 1 and RESOLVE_CALLS == [],
      (app.vlc_player.played, app.vlc_instance.medias, RESOLVE_CALLS))
app = never_opened_app(handoff=0.2)
check("AP2 and it waits for the moment the measurement says the link needs, so a stream that is merely slow to open is not touched",
      app._watch_the_media_that_never_opened(_ended, 0) is False
      and app.vlc_player.played == 0 and app._stream_open_tries == 0,
      (app.vlc_player.played, app._stream_open_tries))
app = never_opened_app(state=mod.vlc.State.Opening)
check("AP3 media still Opening is not a failure: Opening is the state this watchdog exists to leave alone",
      app._watch_the_media_that_never_opened(mod.vlc.State.Opening, 0) is False
      and app.vlc_player.played == 0, app.vlc_player.played)
app = never_opened_app(tries=mod.STREAM_OPEN_RETRIES)
check("AP4 the same link goes back a fixed number of times and no further, so a link that is no good is not asked again forever",
      app._watch_the_media_that_never_opened(_ended, 0) is False
      and app.vlc_player.played == 0 and app._stream_dead is False and RESOLVE_CALLS == [],
      (app.vlc_player.played, app._stream_dead, RESOLVE_CALLS))
app = never_opened_app(tries=1, handoff=2.0)
_second_early = app._watch_the_media_that_never_opened(_ended, 0)
app2 = never_opened_app(tries=1, handoff=4.0)
_second_late = app2._watch_the_media_that_never_opened(_ended, 0)
check("AP4b and the second go is held to twice the moment, so the two retries are not two attempts in one instant",
      _second_early is False and _second_late is True
      and app.vlc_player.played == 0 and app2.vlc_player.played == 1,
      (_second_early, _second_late, app.vlc_player.played, app2.vlc_player.played))
app = never_opened_app(handoff=120.0, seen=12345)
check("AP5 one carried position is the whole of what tells a slow opening apart from a dead one - a resumed track is never handed back",
      app._watch_the_media_that_never_opened(_ended, 0) is False and app.vlc_player.played == 0
      and app._stream_dead is False, (app.vlc_player.played, app._stream_dead))
RESOLVE_CALLS.clear()
app = never_opened_app(handoff=mod.STREAM_OPEN_TIMEOUT + 5)
app._watch_the_media_that_never_opened(_ended, 0)
# The flag is not what is read here: the re-resolution the verdict asked for lands its fresh media on
# the player, and _note_loaded_stream clears the flag for media that has not had a chance to fail yet.
# What is being asked is that the verdict spoke and that a re-resolution followed it.
check("AP6 and once it has had every chance and reported nothing at all it is called dead, and re-resolved like any other dead stream",
      wait_for(lambda: RESOLVE_CALLS == ["vid0"])
      and any("stopped responding" in text and "reloading it" in text
              for text, _p, _c in app.status_messages),
      (RESOLVE_CALLS, app.status_messages))
app = never_opened_app(state=mod.vlc.State.Playing, handoff=mod.STREAM_OPEN_TIMEOUT + 5)
RESOLVE_CALLS.clear()
app._watch_the_media_that_never_opened(mod.vlc.State.Playing, 0)
check("AP7 a media the player calls Playing at the very top of the track is convicted at the timeout like any other that never opened - a silent Playing is not an escape from this verdict",
      wait_for(lambda: RESOLVE_CALLS == ["vid0"]), (RESOLVE_CALLS,))
RESOLVE_CALLS.clear()
app = never_opened_app(state=mod.vlc.State.Playing, handoff=mod.STREAM_OPEN_TIMEOUT + 5, seen=40000)
check("AP7b media that has carried time is not convicted however the player reports it - a stream is left to the stall rules, which is where a frozen one belongs",
      app._watch_the_media_that_never_opened(mod.vlc.State.Playing, 40000) is False
      and app._stream_dead is False and app.vlc_player.played == 0 and RESOLVE_CALLS == [],
      (app._stream_dead, app.vlc_player.played, RESOLVE_CALLS))
RESOLVE_CALLS.clear()
app = never_opened_app()
app.update_player_ui()
check("AP8 the tick that used to sit on a stream that never opened - the report behind a track that plays nothing until it is picked again - now hands it back instead",
      app.vlc_player.played == 1 and app.advances == [] and app._stream_dead is False
      and RESOLVE_CALLS == [], (app.vlc_player.played, app.advances, RESOLVE_CALLS))
app = never_opened_app(tries=mod.STREAM_OPEN_RETRIES, handoff=999.0)
app._note_loaded_stream("vid9", "https://example.test/fresh", "probe-agent")
check("AP9 fresh media starts the retry count and its clock over, because both belong to a media and not to a track",
      app._stream_open_tries == 0 and (time.monotonic() - app._stream_handoff_at) < 1.0,
      (app._stream_open_tries, time.monotonic() - app._stream_handoff_at))
check("AP10 every hand-off of a stream to the player takes its options from one place, and nothing builds that header by hand any more",
      _source.count("add_option(f':http-user-agent") == 0
      and _source.count("for option in stream_media_options(user_agent):") == 3
      and mod.stream_media_options("probe-agent") == [":http-user-agent=probe-agent"],
      (_source.count("for option in stream_media_options(user_agent):"),
       mod.stream_media_options("probe-agent")))
check("AP11 the retry, the moment it waits for, and the point where waiting stops are the measured numbers, written down with the other stream rules",
      (mod.STREAM_OPEN_RETRY_AFTER, mod.STREAM_OPEN_RETRIES, mod.STREAM_OPEN_TIMEOUT) == (1.5, 2, 25)
      and "STREAM_OPEN_RETRY_AFTER = 1.5" in _source
      and "STREAM_OPEN_RETRIES = 2" in _source and "STREAM_OPEN_TIMEOUT = 25" in _source,
      (mod.STREAM_OPEN_RETRY_AFTER, mod.STREAM_OPEN_RETRIES, mod.STREAM_OPEN_TIMEOUT))
_wsl = _source[_source.index("def _watch_stream_liveness"):]
_wsl = _wsl[:_wsl.index("\n    def ")]
check("AP12 the verdict is asked on every tick before any of the position rules, which is the only order that can catch a media that never reports one",
      "if self._watch_the_media_that_never_opened(state, ms):" in _wsl
      and _wsl.index("if self._watch_the_media_that_never_opened(state, ms):")
      < _wsl.index("if state == vlc.State.Error:")
      < _wsl.index("if state != vlc.State.Playing:"),
      (_wsl.index("if self._watch_the_media_that_never_opened(state, ms):"),
       _wsl.index("if state != vlc.State.Playing:")))
# AP13-AP15b are the two regressions this watchdog made in a single day, both measured rather than
# guessed. Recording libVLC's state every 16 ms across a first open and the retry of the same link
# showed a stream it has opened sitting at position 0, reporting Playing, for one and a half to nearly
# three seconds; and it showed that a hand-back is itself a hand-off whose first reported state is the
# NothingSpecial this verdict reads as a refusal, so spacing hand-backs off the hand-off alone had the
# second going ahead on top of the open the first had just started. Reacting to the first of those by
# exempting any Playing tick then took the retry away from the refused link it exists for: the media
# that reports Playing at 0 and falls to Ended went straight to a re-resolution, the track's allowance
# went with it, and the listener was left stopped at the top of the track with music that would start
# the moment they pressed Play. AP13 to AP13c are the shape the rule settled on, written to be awkward
# to swing back the other way.
app = never_opened_app(handoff=mod.STREAM_OPEN_TIMEOUT + 5, seen=12345)
check("AP13 a media that has been carried is outside this verdict for good - a resumed track, whose hand-off is an hour old, included",
      app._watch_the_media_that_never_opened(_ended, 0) is False
      and app.vlc_player.played == 0 and app._stream_dead is False,
      (app.vlc_player.played, app._stream_dead))
RESOLVE_CALLS.clear()
app = never_opened_app(state=mod.vlc.State.Playing)
app.update_player_ui()
check("AP13b a Playing tick at position 0 does NOT retire the verdict - a refused link reports exactly that - and the tick itself hands the same link back rather than re-resolving it",
      app._stream_ever_moved is False and app.vlc_player.played == 1
      and app._stream_open_tries == 1 and app._stream_refetch_attempts == 0 and RESOLVE_CALLS == [],
      (app._stream_ever_moved, app.vlc_player.played, app._stream_open_tries, RESOLVE_CALLS))
app = never_opened_app(state=mod.vlc.State.Playing, handoff=mod.STREAM_OPEN_TIMEOUT + 5, seen=40000)
check("AP13c and media that has carried a position is never handed back, however the player reports it - that is the pause this verdict made once and must not make again",
      app._watch_the_media_that_never_opened(mod.vlc.State.Playing, 40000) is False
      and app.vlc_player.played == 0 and app._stream_dead is False,
      (app.vlc_player.played, app._stream_dead))
RESOLVE_CALLS.clear()
app = never_opened_app(state=mod.vlc.State.Playing)
check("AP13d media sat at Playing with nothing at the top of it is handed the same link back: that is the report behind 'it says it is playing but nothing happens', and the player will not ask twice on its own",
      app._watch_the_media_that_never_opened(mod.vlc.State.Playing, 0) is True
      and app.vlc_player.played == 1 and app._stream_open_tries == 1 and RESOLVE_CALLS == [],
      (app.vlc_player.played, app._stream_open_tries, RESOLVE_CALLS))
app = never_opened_app(tries=1, handoff=12.0)
_first_back = app._watch_the_media_that_never_opened(_ended, 0)
_second_back = app._watch_the_media_that_never_opened(_ended, 0)
check("AP14 the second hand-back waits a whole moment for the first, because the open a hand-back starts reports the very NothingSpecial this verdict reads as a refusal - stopping and restarting a stream that had already begun playing",
      _first_back is True and _second_back is False and app.vlc_player.played == 1
      and app._stream_open_retried_at is not None,
      (_first_back, _second_back, app.vlc_player.played, app._stream_open_retried_at is None))
app = never_opened_app()
app._pending_stream_pause = True
app.is_playing = True
app._apply_pending_stream_seek()
check("AP15 a reload queues the pause the listener's play state implied, and asks that wish again the moment it lands: a track the app is being asked to play is never landed stopped",
      app._pending_stream_pause is False and app.vlc_player.paused is not True,
      (app._pending_stream_pause, app.vlc_player.paused))
app = never_opened_app()
app._pending_stream_pause = True
app.is_playing = False
app._apply_pending_stream_seek()
check("AP15b and a track the listener really did leave stopped still lands stopped",
      app._pending_stream_pause is False and app.vlc_player.paused is True,
      (app._pending_stream_pause, app.vlc_player.paused))
check("AP16 fresh media clears the never-started verdict's two clocks and its exemption together, because all three belong to a media and not to a track",
      _source.count("self._stream_ever_moved = False") == 1
      and _source.count("self._stream_open_retried_at = None") == 1
      and _source.index("self._stream_open_tries = 0")
      < _source.index("self._stream_ever_moved = False"),
      (_source.count("self._stream_ever_moved = False"),
       _source.count("self._stream_open_retried_at = None")))
RESOLVE_CALLS.clear()
app = never_opened_app(state=mod.vlc.State.Error, handoff=0.5)
app.update_player_ui()
time.sleep(0.3)
check("AP17 media that reports Error before it has handed out any time is not re-resolved - it waits for the same link to be tried again, which is the thing measured to fix these links, and keeps its allowance",
      app._stream_dead is False and RESOLVE_CALLS == [] and app._stream_refetch_attempts == 0
      and app.vlc_player.played == 0,
      (app._stream_dead, RESOLVE_CALLS, app._stream_refetch_attempts, app.vlc_player.played))
app = never_opened_app(state=mod.vlc.State.Error, handoff=0.5, seen=40000)
app.update_player_ui()
check("AP17b and a stream that had been carrying the listener and then reports Error still gets the reload that failure means",
      wait_for(lambda: app._stream_refetch_attempts == 1) and RESOLVE_CALLS == ["vid0"],
      (app._stream_refetch_attempts, RESOLVE_CALLS))
check("AP18 the questions these verdicts ask are each asked in one place - has this media carried time at all, and has it carried enough of it to count",
      _source.count("def _stream_has_handed_out_time") == 1
      and _source.count("self._stream_has_handed_out_time()") == 1
      and _source.count("def _stream_has_been_carried") == 1
      and _source.count("self._stream_has_been_carried()") == 3,
      (_source.count("self._stream_has_handed_out_time()"),
       _source.count("self._stream_has_been_carried()")))
unpatch()

# ---------------------------------------------------------------------------
# AR. who owns a fault: the free try, or the expensive one
#
#     AP is the rule; this is the ordering the rule needs, and it is what the listener's own report was
#     about - "it fetches, sits at 0:00 saying Playing, and immediately re-fetches", then stopped with the
#     play button as the only way out. Three verdicts in this block can look at the same refused link, and
#     whichever one speaks first spends the track's allowance of re-resolutions on it. Measured on 11 Dec
#     2026, the stall clock armed by the first Playing tick convicted a media sitting at position 0 eight
#     seconds after that tick and told the listener to press Play; the ending of a refused link reaches the
#     auto-recovery on the first tick that reports it, long before the moment and a half the free try waits
#     for; and either of them marked the media dead, which is the one thing that takes it out of the free
#     try's hands for good. What the allowance was for - a stream that carried the listener and then gave
#     out - never got spent, because the loop spent it all on media that had never handed out a
#     millisecond and needed nothing but the link it already had pointed at it again.
# ---------------------------------------------------------------------------
print("=" * 72)
print("AR. a fault that the free try owns is not spent on a re-resolution")
patch_resolve()
RESOLVE_CALLS.clear()

app = never_opened_app(state=mod.vlc.State.Playing, handoff=0.2)
app._stream_moved_at = time.monotonic() - (mod.STREAM_STALL_SECONDS + 3)
app._stream_seen_ms = 0
app._watch_stream_liveness(mod.vlc.State.Playing, 0)
check("AR1 a position that never left zero is not a position that stopped moving: eight seconds of a still zero does not mark media dead, does not say Play will reload it, and does not fetch",
      app._stream_dead is False and app.vlc_player.played == 0 and RESOLVE_CALLS == []
      and not any("stopped responding" in text for text, _p, _c in app.status_messages),
      (app._stream_dead, app.vlc_player.played, RESOLVE_CALLS, app.status_messages))
app = never_opened_app(state=mod.vlc.State.Playing, handoff=0.2, moved=True)
app._stream_moved_at = time.monotonic() - (mod.STREAM_STALL_SECONDS + 3)
app._watch_stream_liveness(mod.vlc.State.Playing, 0)
check("AR2 the same eight seconds on a media that has carried time is still the stall it always was - the exemption is about never having moved, not about how long it has sat",
      app._stream_dead is True
      and any("stopped responding" in text and "Play will reload it" in text
              for text, _p, _c in app.status_messages),
      (app._stream_dead, app.status_messages))

app = never_opened_app(handoff=2.0)
check("AR3 an ending at the very top of the track is still read as a stream that gave up, which is why it used to be re-fetched on the tick that reported it",
      app._stream_ended_short(225000, 0) is True, app._stream_ended_short(225000, 0))
check("AR4 and while a try at the same link is still unspent, that ending buys nothing: the re-resolution stands down and the allowance of them is left where it was",
      app._recover_stream_if_possible() is False and RESOLVE_CALLS == []
      and app._stream_refetch_attempts == 0 and app._stream_open_tries == 0,
      (RESOLVE_CALLS, app._stream_refetch_attempts, app._stream_open_tries))
app = never_opened_app(handoff=2.0, tries=mod.STREAM_OPEN_RETRIES)
check("AR5 once the same link has been tried every time it gets, the very same ending is re-resolved like any other failure - the free try is asked first, never instead",
      app._recover_stream_if_possible() is True
      and wait_for(lambda: RESOLVE_CALLS == ["vid0"]) and app._stream_refetch_attempts == 1,
      (RESOLVE_CALLS, app._stream_refetch_attempts))
app = never_opened_app(handoff=mod.STREAM_OPEN_TIMEOUT + 5)
check("AR6 past the point where waiting on the link stops, the same media is not held by the free try either, so the verdict that finally calls it dead can actually be heard",
      app._stream_refusal_is_pending() is False
      and app._recover_stream_if_possible() is True
      and wait_for(lambda: RESOLVE_CALLS == ["vid0", "vid0"]), (RESOLVE_CALLS,))
check("AR7 both questions are asked in exactly one place each, so a verdict cannot be added to this block without being told who owns the fault",
      _source.count("def _stream_refusal_is_pending") == 1
      and _source.count("self._stream_refusal_is_pending()") == 3
      and "if self._stream_refusal_is_pending():"
      in _method_source("def _recover_stream_if_possible")
      and "and self._stream_refusal_is_pending():"
      in _source[_source.index("elif state == vlc.State.Ended:"):][:1200]
      and "if not self._stream_has_handed_out_time():"
      in _method_source("def _watch_stream_liveness"),
      (_source.count("def _stream_refusal_is_pending"),
       _source.count("self._stream_refusal_is_pending()")))
RESOLVE_CALLS.clear()
app = never_opened_app(handoff=2.0)
app._has_played_current = True   # a Playing tick at position 0 sets this, exactly as the app's own tick does
app.update_player_ui()
check("AR8 the ending of a refused open does not move the playlist on: the track the listener asked for is held for its same-link try rather than skipped by its own failure",
      app.advances == [] and RESOLVE_CALLS == [] and app._ended_trigger is True
      and app._stream_open_tries == 1 and app._stream_refetch_attempts == 0,
      (app.advances, RESOLVE_CALLS, app._ended_trigger, app._stream_open_tries))
RESOLVE_CALLS.clear()
app = never_opened_app(handoff=2.0, tries=mod.STREAM_OPEN_RETRIES)
app._has_played_current = True
app.update_player_ui()
check("AR8b and once those tries are spent the very same ending is the reload it has always been - still not an advance, because a track that never made a sound has not finished",
      wait_for(lambda: RESOLVE_CALLS == ["vid0"]) and app.advances == []
      and app._stream_refetch_attempts == 1, (RESOLVE_CALLS, app.advances))
RESOLVE_CALLS.clear()
app = never_opened_app(handoff=2.0)
app.vlc_player.length = 0     # the media that never opened may report no length at all
check("AR9 a stream that never handed out time is not a track that finished, even with no length to be short of: the play button on it is another try at the link it already has, not a fresh URL from the top",
      app._player_media_is_finished() is False, app._player_media_is_finished())
app = stream_app(state=mod.vlc.State.Ended, ms=100000, length=100000)
check("AR9b and a track that was carried the whole of its own length is still finished - that one is the replay the listener asked for by hand",
      app._player_media_is_finished() is True, app._player_media_is_finished())
RESOLVE_CALLS.clear()

# AR10-AR14 are the floor under all of this, and they are the listener's own report: the track started,
# made no sound, and was re-fetched about a second later. That second is the cost of one stream ask (5.0 s
# to 6.3 s measured on 11 Dec 2026) spent on a fault the free try answers - which it is spent because the
# refused open handed out a few hundred milliseconds of position, and every rule here read that as a stream
# the listener had been hearing. A position above zero is not being carried, and from here the two are
# different questions: STREAM_CARRIED_MS decides the second one.
app = never_opened_app(handoff=2.0)
app.vlc_player.ms = 400
app.vlc_player.length = 225000
app._has_played_current = True
app.update_player_ui()
check("AR10 the refused open that handed out four hundred milliseconds of a 3:45 track and fell over is not re-fetched: it is not carried, it does not spend an allowance, and the tick hands the same link back",
      app.advances == [] and RESOLVE_CALLS == [] and app._stream_refetch_attempts == 0
      and app._stream_open_tries == 1 and app.vlc_player.played == 1 and app._ended_trigger is True,
      (app.advances, RESOLVE_CALLS, app._stream_refetch_attempts, app._stream_open_tries))
app = never_opened_app(handoff=2.0, seen=400, carried=400)
app.vlc_player.length = 225000
check("AR11 that media's fault is owned by the free try and by nothing else - the re-resolution stands down while a same-link try is unspent",
      app._stream_has_handed_out_time() is True and app._stream_has_been_carried() is False
      and app._stream_refusal_is_pending() is True
      and app._recover_stream_if_possible() is False and RESOLVE_CALLS == [],
      (app._stream_has_handed_out_time(), app._stream_has_been_carried(),
       app._stream_refusal_is_pending(), RESOLVE_CALLS))
RESOLVE_CALLS.clear()
app = never_opened_app(handoff=2.0, seen=6400, carried=6400)
app.vlc_player.ms = 6400
app.vlc_player.length = 225000
check("AR11b and a stream that carried the listener six seconds and then gave up is re-resolved exactly as it always was - the floor does not take the allowance away from the fault it is for",
      app._stream_has_been_carried() is True and app._stream_refusal_is_pending() is False
      and app._recover_stream_if_possible() is True
      and wait_for(lambda: RESOLVE_CALLS == ["vid0"]) and app._stream_refetch_attempts == 1,
      (app._stream_has_been_carried(), RESOLVE_CALLS, app._stream_refetch_attempts))
app = never_opened_app(state=mod.vlc.State.Playing, handoff=2.0, seen=400, carried=0)
check("AR12 a Playing tick with a little position under it is not handed back: that is an open that has just begun, and stopping it is the fault this verdict already made once",
      app._watch_the_media_that_never_opened(mod.vlc.State.Playing, 400) is False
      and app.vlc_player.played == 0 and app._stream_open_tries == 0,
      (app.vlc_player.played, app._stream_open_tries))
check("AR13 the floor is the measured number, written down with the other stream rules",
      mod.STREAM_CARRIED_MS == 2000
      and "STREAM_CARRIED_MS = 2000" in open(
          os.path.join(os.path.dirname(SRC), "yt_msd", "playback", "stream.py"),
          encoding="utf-8").read(),
      (mod.STREAM_CARRIED_MS,))
app = never_opened_app(handoff=mod.STREAM_OPEN_TIMEOUT + 5, seen=0, carried=5000)
check("AR13b a media is un-carried by nothing the player says afterwards: a position that falls back to zero does not make a stream the listener heard into a refused open",
      app._stream_has_been_carried() is True
      and app._watch_the_media_that_never_opened(_ended, 0) is False
      and app._stream_dead is False and app.vlc_player.played == 0,
      (app._stream_has_been_carried(), app._stream_dead, app.vlc_player.played))
app = never_opened_app(handoff=999.0, seen=6400, carried=6400)
app._note_loaded_stream("vid9", "https://example.test/fresh", "probe-agent")
check("AR13c fresh media loses the carrying with everything else that belonged to the media before it",
      app._stream_carried_ms == 0 and app._stream_has_been_carried() is False,
      (app._stream_carried_ms,))
RESOLVE_CALLS.clear()
app = never_opened_app(handoff=4.6, tries=mod.STREAM_OPEN_RETRIES)
app._stream_open_retried_at = time.monotonic() - 1.6      # the last free try had its own moment and opened nothing
app._watch_the_media_that_never_opened(_ended, 0)
check("AR14 a link that has been tried every time it gets and has fallen over every time is called dead and re-resolved at once - the listener is not sat in silence until the timeout",
      wait_for(lambda: RESOLVE_CALLS == ["vid0"])
      and any("stopped responding" in text and "reloading it" in text
              for text, _p, _c in app.status_messages),
      (RESOLVE_CALLS, app.status_messages))
RESOLVE_CALLS.clear()
app = never_opened_app(handoff=4.6, tries=mod.STREAM_OPEN_RETRIES, state=mod.vlc.State.Opening)
app._stream_open_retried_at = time.monotonic() - 1.6
app._watch_the_media_that_never_opened(mod.vlc.State.Opening, 0)
check("AR14b and a media that has not fallen over - one still sitting in Opening - is not: the fast backstop is for an open that has reported it gave up, and the timeout stays the last word on one that has not",
      RESOLVE_CALLS == [] and app.vlc_player.played == 0 and app._stream_dead is False,
      (RESOLVE_CALLS, app.vlc_player.played, app._stream_dead))
RESOLVE_CALLS.clear()

# AR15-AR16 are the other side of that floor, and the listener's next report: "sometimes it will START
# PLAYING and still refetch - you hear half a second of music, then a pause and then starts over again."
# Half a second of music is under STREAM_CARRIED_MS, so that media was being treated as a refused open
# and handed straight back to the player - which stops a stream that had begun, and the hand-back lands
# as the track starting over. Position is not the whole of the test: the player saying Playing with time
# under it is its own word that music was coming out, and that word retires the free try however little
# of the track it had reached.
app = never_opened_app(handoff=2.0, seen=500, carried=500, played=True)
app.vlc_player.ms = 500
app.vlc_player.length = 225000
check("AR15 media the player reported Playing with half a second under it HAD started: it is carried, so the same link is not handed back over the top of it",
      app._stream_has_been_carried() is True and app._stream_refusal_is_pending() is False
      and app._watch_the_media_that_never_opened(_ended, 500) is False
      and app.vlc_player.played == 0 and app._stream_open_tries == 0,
      (app._stream_has_been_carried(), app.vlc_player.played, app._stream_open_tries))
check("AR15b and that media is re-resolved as the dead stream it is - the allowance owns a stream that carried the listener, however briefly, which is what it has always been for",
      app._recover_stream_if_possible() is True
      and wait_for(lambda: RESOLVE_CALLS == ["vid0"]) and app._stream_refetch_attempts == 1,
      (RESOLVE_CALLS, app._stream_refetch_attempts))
RESOLVE_CALLS.clear()
app = never_opened_app(state=mod.vlc.State.Playing, handoff=0.4, seen=500)
app.vlc_player.ms = 500
app.update_player_ui()
check("AR16 the player's own tick is what says so: one tick reporting Playing with time under it makes the media carried for the rest of its life",
      app._stream_ever_played is True and app._stream_has_been_carried() is True,
      (app._stream_ever_played, app._stream_has_been_carried()))
app = never_opened_app(handoff=2.0, seen=500, carried=500)
check("AR16b a position handed out WITHOUT the player ever saying Playing is still the shape of a refused link - that one keeps the free try",
      app._stream_has_been_carried() is False and app._stream_refusal_is_pending() is True
      and app._watch_the_media_that_never_opened(_ended, 500) is True
      and app.vlc_player.played == 1 and RESOLVE_CALLS == [],
      (app._stream_has_been_carried(), app.vlc_player.played, RESOLVE_CALLS))
RESOLVE_CALLS.clear()
unpatch()

# ---------------------------------------------------------------------------
# AS. whose player is it: a track the listener has replaced drops its ask
#
#     The listener's own report, and it is the nastiest kind because it is the player doing the wrong
#     thing at the moment he is looking at it: "the previously playing song now overrides manually
#     started tracks on start - if the user manually started a track, that previously playing track needs
#     to drop its fetch." A manual pick writes the new video id into _pending_fetch_id at once, and the
#     media on the player is not replaced until that fetch lands - a second or so when nothing was
#     warmed. Throughout that window `_loaded_stream` is still the track he just replaced, and every
#     automatic recovery in the playback block reads `_loaded_stream`. Two of them could still move:
#     `_renew_loaded_stream`, which writes its OWN track's id into `_pending_fetch_id`, so the recovery
#     that spoke last owned the player and it was the old track's; and `_hand_the_stream_over_again`,
#     which calls set_media and play without asking anybody. The block already had a guard for this
#     shape, but it only asked whether a fetch was in flight - and a reload of the old track that starts
#     after the pick is not in flight yet, it is just about to be.
# ---------------------------------------------------------------------------
print("=" * 72)
print("AS. a track the listener has replaced drops its ask")
patch_resolve()
RESOLVE_CALLS.clear()

app = never_opened_app()
app._pending_fetch_id = "vid0"
check("AS1 the ownership question is only yes when a DIFFERENT track has been started: the track still on the player owning the player is the ordinary case, and nothing here changes for it",
      app._player_belongs_to_another_pick() is False and app._stream_is_switching() is False,
      (app._player_belongs_to_another_pick(), app._stream_is_switching()))
app._pending_fetch_id = "vid9"
check("AS1b and it is yes for the whole stretch between the listener's pick and that pick's media arriving",
      app._player_belongs_to_another_pick() is True and app._stream_is_switching() is True,
      (app._player_belongs_to_another_pick(), app._stream_is_switching()))
RESOLVE_CALLS.clear()
app = never_opened_app()
app._pending_fetch_id = "vid9"
_renewed = app._renew_loaded_stream(force=True)
check("AS2 a re-fetch of the track he replaced is dropped rather than started: it claims the player by writing its own id into the pending fetch, and that is how the old song won the player away from the new one",
      _renewed is False and RESOLVE_CALLS == [] and app._stream_refetching is False
      and app._pending_fetch_id == "vid9" and app._stream_refetch_attempts == 0,
      (_renewed, RESOLVE_CALLS, app._stream_refetching, app._pending_fetch_id))
app = never_opened_app(handoff=2.0)
app._pending_fetch_id = "vid9"
_back = app._hand_the_stream_over_again()
check("AS2b and so is the free same-link retry, which goes straight to set_media and play: a link put back in front of the player by the track he replaced would start playing over his pick",
      _back is False and app.vlc_player.played == 0 and app._stream_open_tries == 0,
      (_back, app.vlc_player.played, app._stream_open_tries))
RESOLVE_CALLS.clear()
app = never_opened_app(handoff=120.0)
app._pending_fetch_id = "vid9"
app.update_player_ui()
check("AS3 and the watchdog as a whole stands down for the same reason - nothing in it acts on media belonging to a track the listener has already chosen, so a pick is never covered over by the track it replaced",
      app.advances == [] and RESOLVE_CALLS == [] and app.vlc_player.played == 0
      and app._stream_dead is False and app._ended_trigger is not True,
      (app.advances, RESOLVE_CALLS, app.vlc_player.played, app._stream_dead))
check("AS4 the question is asked in the two places that can move the player and in the one guard every verdict already asks",
      _method_source("def _renew_loaded_stream").count("self._player_belongs_to_another_pick()") == 1
      and _method_source("def _hand_the_stream_over_again").count("self._player_belongs_to_another_pick()") == 1
      and "self._player_belongs_to_another_pick()" in _method_source("def _stream_is_switching"),
      (_method_source("def _renew_loaded_stream").count("self._player_belongs_to_another_pick()"),
       _method_source("def _hand_the_stream_over_again").count("self._player_belongs_to_another_pick()")))
RESOLVE_CALLS.clear()
app = never_opened_app()
app._pending_fetch_id = "vid0"
app._renew_loaded_stream(force=True)
check("AS4b and a reload of the track that DOES own the player still happens, cooldown and all - this is not a switch that turns self-healing off",
      wait_for(lambda: RESOLVE_CALLS == ["vid0"]) and app._stream_refetch_attempts == 1,
      (RESOLVE_CALLS, app._stream_refetch_attempts))
RESOLVE_CALLS.clear()

# A claim on the player has to die with the ask that made it. `_pending_fetch_id` now stands the whole
# watchdog down, so a pick whose resolution failed for good - the row YouTube would not answer for, the
# dead row at the end of an auto-advance's allowance - would leave that claim sitting there naming a
# track that is never coming, and the media actually on the player would be unable to reload itself for
# the rest of the session: a stopped track with a Play button that does nothing.
app = never_opened_app()
app._pending_fetch_id = "vid9"
app.search_results = []
app._on_stream_fetch_failed("vid9", True)
check("AS5 a pick whose ask has finished failing releases the player it was claiming, so the claim cannot outlive the ask and freeze the watchdog for good",
      app._pending_fetch_id is None and app._player_belongs_to_another_pick() is False
      and app.advances == [], (app._pending_fetch_id, app.advances))
app = never_opened_app()
app._pending_fetch_id = "vid9"
app._on_stream_fetch_failed("vid9", False)
check("AS5b and so does one the listener picked himself that YouTube would not answer for - the message is the last word, and the claim goes with it",
      app._pending_fetch_id is None and app._player_belongs_to_another_pick() is False
      and any("would not answer" in text for text, _p, _c in app.status_messages),
      (app._pending_fetch_id, app.status_messages))
app = never_opened_app()
app._pending_fetch_id = "vid9"
app._release_stream_pick("vid0")
check("AS5c and an older ask giving up never disturbs a newer pick's claim - only the claim that failed is released",
      app._pending_fetch_id == "vid9" and app._player_belongs_to_another_pick() is True,
      (app._pending_fetch_id,))
app = never_opened_app()
app._pending_fetch_id = "vid9"
app.search_results = []
app._on_stream_fetch_failed("vid9", True)
app._renew_loaded_stream(force=True)
check("AS5d and the track actually on the player can look after itself again the instant the failed pick's claim is gone - which is the whole reason the claim had to be cleared",
      wait_for(lambda: RESOLVE_CALLS == ["vid0"]) and app._stream_refetch_attempts == 1,
      (RESOLVE_CALLS, app._stream_refetch_attempts))
RESOLVE_CALLS.clear()
unpatch()

# ---------------------------------------------------------------------------
# AQ. the click does not wait on the ask
#
#     The listener's own report, and it is the useful kind of report: the read-ahead "seems to always
#     work quickly" - the next track, and whatever was resolved ahead of a first click too. The reason
#     is simple and so is the measurement beside it. A track whose URL has already been resolved starts
#     when libVLC has opened it; a track nobody read ahead for starts when yt-dlp has answered, and the
#     app's own ask was timed on 11 Dec 2026 at 5.9 s and 6.3 s on two rows. Nothing tried on the
#     command line made that shorter - --extractor-args player_skip=webpage (6.5 s, 5.7 s), the same
#     with js_configs skipped too (6.8 s, 6.6 s), and dropping the -J dump for --get-url (7.1 s, 6.4 s)
#     all answered no sooner than the plain ask, because the wait is YouTube's player API rather than
#     yt-dlp reading its own bookkeeping. Only asking over IPv4 bought anything: 5.0 s and 5.3 s for
#     the same answers, the same itags, the same preflight. What did move the ask, four and a half weeks
#     later, was asking a different player: 2.4-5.1 s as `visionos` against 3.9-8.5 s as `web_embedded`
#     (see STREAM_PLAYER_CLIENTS), which is a client rather than a flag, and no reason to stop warming.
#
#     So the way to make a first click quick is not a quicker ask. It is the trick the changeover has
#     always used, moved in front of the click: ask as the results land, and when a click arrives while
#     an ask for that row is still running, wait on the one running instead of starting a second.
# ---------------------------------------------------------------------------
print("=" * 72)
print("AQ. the click does not wait on the ask")
check("AQ1 the stream ask is asked over IPv4, the one flag measured to make it shorter, and is otherwise still the ask the player's answer depends on",
      _AN_runner.stream_cli_args()[0] == "-4"
      and _AN_runner.stream_cli_args()[1:3] == ["-J", "--format"]
      and "youtube:player_client=%s" % _AN_runner.STREAM_PLAYER_CLIENTS[0] in " ".join(_AN_runner.stream_cli_args())
      and "--no-playlist" in _AN_runner.stream_cli_args(), _AN_runner.stream_cli_args())
check("AQ2 and every client the ladder asks as gets it, because it is one switch in one place - a machine with no IPv4 route is told there, not here",
      _AN_runner.STREAM_CLI_PREFER_IPV4 is True
      and _AN_runner.stream_cli_args("visionos")[0] == "-4"
      and _AN_runner.stream_cli_args("visionos")[-3:] == ["--extractor-args",
                                                          "youtube:player_client=visionos",
                                                          "--no-playlist"],
      _AN_runner.stream_cli_args("visionos"))
check("AQ3 how many rows a landing warms, and how long a click will wait for an ask already running, sit with the other playback clocks",
      (mod.PREFETCH_WARM_ROWS, mod.PREFETCH_JOIN_WAIT) == (2, 25),
      (mod.PREFETCH_WARM_ROWS, mod.PREFETCH_JOIN_WAIT))


class WarmHarness:
    """Only what the warming touches: the busy guard, the cache, and a worker that records."""
    _start_stream_warm = mod.MainApp._start_stream_warm
    _warm_search_streams = mod.MainApp._warm_search_streams


_w = WarmHarness()
_w._prefetch_lock = threading.Lock()
_w._prefetch_busy = set()
_w._prefetched_streams = {}
_w._asked = []


def _ask_only_record(vid_id):
    _w._asked.append(vid_id)
    with _w._prefetch_lock:
        _w._prefetch_busy.discard(vid_id)


_w._prefetch_stream_worker = _ask_only_record
_w._warm_search_streams([{"id": "a1"}, {"id": "a2"}, {"id": "a3"}, {"id": "a4"}])
_asks_landed = wait_for(lambda: len(_w._asked) >= mod.PREFETCH_WARM_ROWS)
check("AQ4 a search warms its limit of rows and no more, off the GUI thread, without ever touching the player",
      _asks_landed and len(_w._asked) == mod.PREFETCH_WARM_ROWS and set(_w._asked) == {"a1", "a2"}
      and not hasattr(_w, "vlc_player"), _w._asked)
_w._asked.clear()
_w._prefetched_streams["a1"] = ("https://example.test/a1", "UA", time.monotonic())
_w._prefetch_busy.add("a2")
_w._warm_search_streams([{"id": "a1"}, {"id": "a2"}, {"id": "a3"}])
wait_for(lambda: _w._asked != [])
time.sleep(0.2)
check("AQ5 a row whose URL is already resolved, or is being resolved at that moment, is not asked a second time",
      set(_w._asked) == {"a3"}, _w._asked)
_w._asked.clear()
_w._prefetch_busy.clear()
_w._prefetched_streams.clear()
_w._warm_search_streams([{}, {}])
time.sleep(0.2)
check("AQ5b and a row that names no video id asks nothing", _w._asked == [], _w._asked)


class JoinHarness:
    """The click's half of the read-ahead: take an answer, or wait for one that is on its way."""
    _take_prefetched_stream = mod.MainApp._take_prefetched_stream
    _await_prefetched_stream = mod.MainApp._await_prefetched_stream


_j = JoinHarness()
_j._prefetch_lock = threading.Lock()
_j._prefetched_streams = {}
_j._prefetch_busy = {"v1"}
_j._pending_fetch_id = "v1"


def _deposit_when_it_arrives():
    time.sleep(0.2)
    with _j._prefetch_lock:
        _j._prefetched_streams["v1"] = ("https://example.test/v1", "UA", time.monotonic())
        _j._prefetch_busy.discard("v1")


threading.Thread(target=_deposit_when_it_arrives, daemon=True).start()
_waited_from = time.monotonic()
_joined = _j._await_prefetched_stream("v1", mod.PREFETCH_JOIN_WAIT)
_waited_for = time.monotonic() - _waited_from
check("AQ6 a click on a row whose URL is still resolving waits for the ask already running and takes its answer, rather than asking the same track a second time",
      bool(_joined) and _joined[0] == "https://example.test/v1" and _joined[1] == "UA"
      and 0.15 < _waited_for < 5.0, (_joined, _waited_for))
_j._prefetch_busy.clear()
_j._prefetched_streams.clear()
_waited_from = time.monotonic()
check("AQ6b and it gives up as soon as nothing is resolving that row any more, so a click is never later than the ask it would have made anyway",
      _j._await_prefetched_stream("v1", mod.PREFETCH_JOIN_WAIT) is None
      and (time.monotonic() - _waited_from) < 1.0, time.monotonic() - _waited_from)
_j._prefetch_busy = {"v1"}
_j._pending_fetch_id = "a newer pick"
_waited_from = time.monotonic()
check("AQ6c and a newer pick ends the wait, because the fetch belonging to the row the listener wants answers for it",
      _j._await_prefetched_stream("v1", mod.PREFETCH_JOIN_WAIT) is None
      and (time.monotonic() - _waited_from) < 1.0, time.monotonic() - _waited_from)
check("AQ7 the play path asks the cache it already had, then the ask already running, and only then asks yt-dlp for itself",
      _ah_fetch.index("self._take_prefetched_stream(vid_id)")
      < _ah_fetch.index("self._await_prefetched_stream(vid_id, PREFETCH_JOIN_WAIT)")
      < _ah_fetch.index("resolve_stream_url(vid_id)"),
      (_ah_fetch.index("self._take_prefetched_stream(vid_id)"),
       _ah_fetch.index("self._await_prefetched_stream(vid_id, PREFETCH_JOIN_WAIT)")))
_ah_renew = _method_source("def bg_renew")
check("AQ7b and a reload of the track already on the player walks the same three doors in the same order, so the reload a Play press starts is no slower than the click",
      _ah_renew.index("self._take_prefetched_stream(vid_id)")
      < _ah_renew.index("self._await_prefetched_stream(vid_id, PREFETCH_JOIN_WAIT)")
      < _ah_renew.index("resolve_stream_url(vid_id)"),
      (_ah_renew.index("self._take_prefetched_stream(vid_id)"),
       _ah_renew.index("self._await_prefetched_stream(vid_id, PREFETCH_JOIN_WAIT)")))
patch_resolve()
RESOLVE_CALLS.clear()
app = stream_app(age=3600.0, moved=mod.STREAM_STALL_SECONDS + 5, dead=True)
app._prefetch_lock = threading.Lock()
app._prefetch_busy = set()
app._prefetched_streams = {"vid0": ("https://example.test/warmed", "probe-agent", time.monotonic() - 30.0)}
app._renew_loaded_stream(force=True)
check("AQ8 a reload takes a URL the search already resolved for that row rather than asking YouTube again: the warmed link is the one measured to open, and the ask that mints a fresh one is the one measured to be refused",
      wait_for(lambda: RESOLVE_CALLS == [] and app._loaded_stream[1] == "https://example.test/warmed")
      and app.vlc_player.played == 1,
      (RESOLVE_CALLS, app._loaded_stream[1], app.vlc_player.played))
check("AQ8b and the reload carries the age of that URL, because a URL read ahead has already spent part of its life",
      29.0 < app._loaded_stream[3] < 60.0, app._loaded_stream[3])
RESOLVE_CALLS.clear()
app = stream_app(age=3600.0, moved=mod.STREAM_STALL_SECONDS + 5, dead=True,
                 url="https://example.test/prefetched")
app._prefetch_lock = threading.Lock()
app._prefetch_busy = set()
app._prefetched_streams = {"vid0": ("https://example.test/prefetched", "probe-agent", time.monotonic())}
app._renew_loaded_stream(force=True)
check("AQ8c but never the URL that is already on the player, which is the one being replaced: a reload holding onto it would reload the fault instead of the track",
      wait_for(lambda: RESOLVE_CALLS == ["vid0"]), (RESOLVE_CALLS,))
RESOLVE_CALLS.clear()
unpatch()

print(f"{CHECKS - len(FAILS)} / {CHECKS} checks passed")
if FAILS:
    print("FAILED: " + "; ".join(FAILS))
    raise SystemExit(1)

