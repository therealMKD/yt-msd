# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.ytdlp.runner).
import os
import re
import sys
import json
import time
import threading
import subprocess
import shutil
import urllib.error
import urllib.request
from yt_msd.subproc import _child_utf8_env, _hidden_window_kwargs
from yt_msd.util import trace
from yt_msd.ytdlp.install import YTDLP_EXTRACT_TIMEOUT, YtDlpMissingError, _yt_dlp_lookup_paths


_ytdlp_exe_cache = None

_ytdlp_exe_cache_lock = threading.Lock()



def find_yt_dlp_executable(refresh=False):
    """Path of the yt-dlp to use, or None. Resolved once and cached."""
    global _ytdlp_exe_cache
    with _ytdlp_exe_cache_lock:
        cached = _ytdlp_exe_cache
        if cached and not refresh and os.path.isfile(cached):
            return cached
        found = None
        for candidate in _yt_dlp_lookup_paths():
            if candidate and os.path.isfile(candidate):
                found = candidate
                break
        if not found:
            for name in ("yt-dlp", "yt-dlp.exe"):
                candidate = shutil.which(name)
                if candidate:
                    found = candidate
                    break
        _ytdlp_exe_cache = found
        return found



def get_yt_dlp_version(exe_path=None):
    """The version yt-dlp reports (e.g.
    '2026.08.19'), or '' when unavailable.
    """
    exe = exe_path or find_yt_dlp_executable()
    if not exe:
        return ""
    # Which yt-dlp this copy resolved to is the first thing a report about a failed extraction needs,
    # and it is not something the caller can guess at: there are three places it looks.
    trace.command("yt-dlp", [exe, "--version"])
    try:
        result = subprocess.run([exe, "--version"], stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                                stderr=subprocess.DEVNULL, encoding="utf-8", errors="replace",
                                timeout=30, env=_child_utf8_env(), **_hidden_window_kwargs())
        text = (result.stdout or "").strip()
        return text.splitlines()[0] if text else ""
    except Exception:
        return ""



# --------------------------------------------------------------------------
# Stream URL fetches that can be stopped mid-flight
# --------------------------------------------------------------------------
_stream_fetches_lock = threading.Lock()

_stream_fetches = []                      # live stream URL resolutions

_stream_fetch_owner = threading.local()   # .vid_id / .entries for the thread doing the resolving



class StreamFetchSupersededError(RuntimeError):
    """The stream URL fetch was stopped because a newer pick made its answer pointless.
    Distinct from a track that failed to resolve: nothing went wrong with the track, the listener
    simply stopped wanting it, and the caller must not report it as a failure.
    """



def begin_stream_fetch(vid_id):
    """Open a cancellable window for this thread's resolution of vid_id's stream URL."""
    _stream_fetch_owner.vid_id = vid_id
    _stream_fetch_owner.entries = []



def end_stream_fetch():
    """Close it: a resolution that has finished cannot be cancelled and is not tracked."""
    entries = getattr(_stream_fetch_owner, "entries", None)
    _stream_fetch_owner.vid_id = None
    _stream_fetch_owner.entries = None
    if not entries:
        return
    with _stream_fetches_lock:
        for entry in entries:
            try:
                _stream_fetches.remove(entry)
            except ValueError:
                pass



def stream_fetch_vid_for_this_thread():
    """The track this thread is resolving a URL for, or None for any other yt-dlp run."""
    return getattr(_stream_fetch_owner, "vid_id", None)



def note_stream_fetch_process(proc, vid_id):
    """Called by run_yt_dlp_json for the process it just spawned on a stream URL resolution."""
    if vid_id is None:
        return
    entry = {"proc": proc, "vid_id": vid_id, "superseded": False}
    with _stream_fetches_lock:
        _stream_fetches.append(entry)
    entries = getattr(_stream_fetch_owner, "entries", None)
    if entries is not None:
        entries.append(entry)



def stream_fetch_was_superseded():
    """True when this thread's resolution was cancelled while its yt-dlp was still running."""
    return any(entry["superseded"] for entry in (getattr(_stream_fetch_owner, "entries", None) or []))



def cancel_stream_fetches(keep_vid_id=None):
    """Kill the yt-dlp runs resolving stream URLs right now, and return how many were stopped. keep_vid_id
    is the track that still owns an answer worth having - the one the user has just picked, or the one
    still on the player - and its resolution is left to finish.
    """
    stopped = 0
    with _stream_fetches_lock:
        for entry in list(_stream_fetches):
            if keep_vid_id is not None and entry["vid_id"] == keep_vid_id:
                continue
            entry["superseded"] = True
            try:
                entry["proc"].kill()
                stopped += 1
            except Exception:
                pass
    return stopped



def run_yt_dlp_json(args, timeout=YTDLP_EXTRACT_TIMEOUT):
    """Run yt-dlp with -J and return the info dictionary it prints."""
    exe = find_yt_dlp_executable()
    if not exe:
        raise YtDlpMissingError("yt-dlp is not installed on this system")
    started = time.monotonic()
    # The whole command line, including which yt-dlp was resolved: this is the line a search or a stream
    # resolution is decided by, and it is the thing a report is most useful with.
    trace.command("yt-dlp", [exe] + list(args))
    # Popen rather than subprocess.run: a stream URL resolution is cancellable, and cancelling needs the
    # handle to the process while it runs (see cancel_stream_fetches).
    proc = subprocess.Popen([exe] + list(args), stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                            stderr=subprocess.PIPE, encoding="utf-8", errors="replace",
                            env=_child_utf8_env(), **_hidden_window_kwargs())
    note_stream_fetch_process(proc, stream_fetch_vid_for_this_thread())
    try:
        result_stdout, result_stderr = proc.communicate(timeout=timeout)
    except subprocess.TimeoutExpired:
        proc.kill()
        try:
            proc.communicate()
        except Exception:
            pass
        trace.result("no answer within %ds, killed" % timeout)
        raise
    if stream_fetch_was_superseded():
        # The kill came from in here, not from yt-dlp giving up on the track.
        trace.result("stopped: a newer pick made this answer pointless (%.1fs)"
                     % (time.monotonic() - started))
        raise StreamFetchSupersededError("Stream URL fetch superseded by a newer pick")
    if proc.returncode != 0:
        tail = [line for line in (result_stderr or "").splitlines() if line.strip()]
        trace.result("failed: %s" % (tail[-1] if tail else "exit code %d" % proc.returncode))
        raise RuntimeError(tail[-1] if tail else f"yt-dlp exited with code {proc.returncode}")
    info = json.loads(result_stdout or "")
    trace.result(_extracted_summary(info, time.monotonic() - started))
    return info


def _extracted_summary(info, seconds):
    """One line saying what an extraction actually brought back.
    Never the URL.
    """
    if not isinstance(info, dict):
        return "nothing back (%.1fs)" % seconds
    entries = info.get("entries")
    if isinstance(entries, list):
        named = sum(1 for e in entries if isinstance(e, dict) and entry_channel_name(e))
        return "%d entries, %d of them naming a channel (%.1fs)" % (len(entries), named, seconds)
    formats = info.get("formats") or []
    title = info.get("title") or info.get("id") or "no title"
    if not formats:
        return "%s - no formats offered (%.1fs)" % (title, seconds)
    chosen = formats[-1]
    bitrate = chosen.get("abr") or chosen.get("tbr")
    facts = ["%d formats" % len(formats),
             str(chosen.get("ext") or "?"),
             str(chosen.get("acodec") or "no audio"),
             ("%sk" % bitrate) if bitrate else "?k"]
    size = chosen.get("filesize") or chosen.get("filesize_approx")
    if size:
        facts.append("%.1f MB" % (size / 1048576.0))
    host = trace.url_host(chosen.get("url") or "")
    if host:
        facts.append(host)
    return "%s - %s (%.1fs)" % (title, " | ".join(facts), seconds)



# A result row's channel name is read out of the search entry, and a flat search entry carries only what
# YouTube's search response happened to include.
SEARCH_CHANNEL_RETRIES = 2

# A retry is a bonus on top of the search that already answered, so it is not waited on as long as the
# search itself is.
SEARCH_RETRY_TIMEOUT = 90



def entry_channel_name(video):
    """The channel a search entry names for its row, or '' when the entry names none."""
    for key in ('channel', 'uploader', 'artist', 'byline'):
        value = video.get(key)
        if isinstance(value, str) and value.strip():
            return value.strip()
    # The responses that name an owner without spelling it out still give the handle.
    for key in ('uploader_id', 'channel_id'):
        value = video.get(key)
        handle = value.strip() if isinstance(value, str) else ""
        if handle.startswith("@") and len(handle) > 1:
            return handle[1:]
    for key in ('uploader_url', 'channel_url'):
        if isinstance(video.get(key), str):
            found = re.search(r"/@([^/?#]+)", video[key])
            if found:
                return found.group(1)
    # A /channel/UC... link is an id, not a name, and is not used as one.
    return ""



def entry_display_title(video, fallback='Unknown'):
    """The words a search row is drawn with, which must never be nothing."""
    if not isinstance(video, dict):
        return fallback
    for key in ('title', 'fulltitle'):
        value = video.get(key)
        if isinstance(value, str) and value.strip():
            return value.strip()
    channel = entry_channel_name(video)
    if channel:
        return channel
    vid_id = video.get('id')
    if isinstance(vid_id, str) and vid_id.strip():
        return vid_id.strip()
    return fallback



# A search page lists more than tracks.
_YOUTUBE_VIDEO_ID = re.compile(r"[A-Za-z0-9_-]{11}")

_YOUTUBE_WATCH_URL = re.compile(r"youtube\.com/(?:watch\?v=|shorts/|live/)[A-Za-z0-9_-]{11}")


def flat_entry_is_video(entry):
    """Whether a flat-playlist row points at a video this app can play and download.
    Duration is deliberately not the test: a live stream is a video and has no duration, and the
    sparse answer YouTube serves sometimes carries no duration for a real track either.
    """
    if not isinstance(entry, dict):
        return False
    vid_id = entry.get('id')
    if not isinstance(vid_id, str) or not vid_id.strip():
        return False
    url = entry.get('url') if isinstance(entry.get('url'), str) else ""
    ie_key = entry.get('ie_key') if isinstance(entry.get('ie_key'), str) else ""
    if not ('youtube.com' in url or 'youtu.be' in url
            or ie_key in ('Youtube', 'YoutubeTab', 'YoutubeMusic')):
        return True
    if _YOUTUBE_WATCH_URL.search(url):
        # A mix or radio row carries the watch url of the track it is seeded with, and watch?v= with
        # --no-playlist is that track - the row is worth keeping.
        return True
    return bool(_YOUTUBE_VIDEO_ID.fullmatch(vid_id))


# A video shorter than this is not a track. It is what a search page hands back for a video it cannot
# serve - a removed upload, an upload with no stream left - and in the results list it is a row that
# plays as a click that does nothing and downloads as a failure.
MIN_ROW_SECONDS = 1

# The rows a typed-in search shows (ytsearch15:<query>), and how far down the same search is read when
# some of those rows are refused: one extra search, asked only when rows were actually dropped, so one
# row YouTube will not serve does not leave the window a row short.
SEARCH_ROW_LIMIT = 15
SEARCH_FILL_BATCH = 30


def row_is_worth_showing(entry):
    """Whether a row that is a video is long enough to be a track.
    A row that names no duration is kept, because the two answers that carry none are the two worth
    keeping: a live stream, which is a real track with no length, and the sparse answer YouTube
    serves, which strips durations off ordinary tracks too.
    """
    if not isinstance(entry, dict):
        return False
    duration = entry.get('duration')
    if duration is None:
        return True
    try:
        return float(duration) >= MIN_ROW_SECONDS
    except (TypeError, ValueError):
        return True


def search_rows(payload):
    """The rows of one search answer that belong in the results list, in the order given."""
    return [e for e in ((payload or {}).get('entries') or [])
            if flat_entry_is_video(e) and row_is_worth_showing(e)]


def rows_from_further_down(query, kept, status_cb=None):
    """Fill a search's rows out of the rows below its own limit.
    Asked only when the answer lost rows to `flat_entry_is_video` or `row_is_worth_showing`, so a
    search that dropped a channel row still shows the fifteen rows a search usually shows.
    """
    if len(kept) >= SEARCH_ROW_LIMIT:
        return kept
    if status_cb is not None:
        status_cb("Searching... (replacing the results that cannot be played)")
    seen = {e.get('id') for e in kept}
    try:
        info = run_yt_dlp_json(["--flat-playlist", "-J",
                                "--playlist-items", f"16-{SEARCH_FILL_BATCH}",
                                f"ytsearch{SEARCH_FILL_BATCH}:{query}"],
                               timeout=SEARCH_RETRY_TIMEOUT)
    except Exception:
        return kept
    for entry in search_rows(info):
        if len(kept) >= SEARCH_ROW_LIMIT:
            break
        if entry.get('id') in seen:
            continue
        seen.add(entry.get('id'))
        kept.append(entry)
    return kept


def run_yt_dlp_text_search(query, status_cb=None, retries=SEARCH_CHANNEL_RETRIES,
                           retry_timeout=SEARCH_RETRY_TIMEOUT):
    """The flat entries of a typed-in search, retried while no entry names a channel."""
    best = []
    for attempt in range(1, retries + 2):
        # Only the answer the search is waiting for is waited on patiently. A retry is a bonus, and a
        # retry that is slow or gives up must not cost the results already in hand - which is why the
        # first attempt's errors still fly as they always did.
        try:
            info = run_yt_dlp_json(["--flat-playlist", "-J", f"ytsearch15:{query}"],
                                   timeout=YTDLP_EXTRACT_TIMEOUT if attempt == 1
                                   else retry_timeout)
        except Exception:
            if attempt == 1:
                raise
            break
        entries = search_rows(info)
        if not entries:
            return best or entries
        if any(entry_channel_name(entry) for entry in entries):
            # Rows this file refused are replaced from further down the same search, so one row YouTube
            # will not serve does not leave the window a row short.
            return rows_from_further_down(query, entries, status_cb)
        if len(entries) > len(best):
            best = entries
        if attempt <= retries and status_cb is not None:
            status_cb("Searching... (results with no channels, asking again)")
    return rows_from_further_down(query, best, status_cb)


# Which of YouTube's own players a stream URL is asked of, in the order they are asked, and what makes
# an answer worth playing.
STREAM_PLAYER_CLIENTS = ("visionos", "visionos", "web_embedded")

# What the ask is asked over, and it is a flag rather than a guess because it was measured on 11 Dec
# 2026 on the two rows the playback probe uses, one ask of the ladder's own first client each, timed:
# 5.9 s and 6.3 s as that program asked then, and 5.0 s and 5.3 s over IPv4 only.
STREAM_CLI_PREFER_IPV4 = True


def stream_cli_args(player_client=STREAM_PLAYER_CLIENTS[0]):
    """The yt-dlp arguments that turn one video id into a playable stream URL.
    Shared by the play path and by the prefetch thread so the two never resolve a track differently
    - the prefetched URL is the URL the player would have found.
    """
    cli_args = [
        "-J",
        "--format", "bestaudio/best",
        "--extractor-args", "youtube:player_client=%s" % player_client,
        "--no-playlist",
    ]
    if STREAM_CLI_PREFER_IPV4:
        cli_args.insert(0, "-4")
    if getattr(sys, 'frozen', False):
        cli_args.extend(["--ffmpeg-location", getattr(sys, '_MEIPASS', os.path.dirname(sys.executable))])
    return cli_args


def stream_media_options(user_agent):
    """The VLC media options every stream hand-off has to carry, said in one place.
    The header is the whole of it today, and it is not optional: a stream link is minted for the
    client that minted it and googlevideo serves it to nothing else.
    """
    return [":http-user-agent=%s" % user_agent] if user_agent else []


# How many asks one stream resolution gets, and what each of them waits.
STREAM_FETCH_ATTEMPTS = len(STREAM_PLAYER_CLIENTS)

# A retry is a bonus on top of the ask that just failed, so it is not waited on as long as that ask was:
# the first gets the program's whole patience (YTDLP_EXTRACT_TIMEOUT) and the ones after it get their
# own, so a connection that is genuinely gone costs one pause rather than four five-minute waits.
STREAM_RETRY_TIMEOUT = 90

# Two different waits, because two different things can have just gone wrong. A failure of the wire is
# asked again after a moment because the wire is what needs the moment.
STREAM_RETRY_SECONDS = 1.2
STREAM_REASK_SECONDS = 0.4

# What it takes to believe a stream URL before the player is asked to open it: one ranged GET of the
# first bytes of it, carrying the same single header the player is about to carry.
STREAM_PREFLIGHT_TIMEOUT = 8      # seconds the ranged GET is given
STREAM_PREFLIGHT_BYTES = 2048     # how much of the stream it asks for


# The answers worth asking about again that are not an HTTP status code: the socket-level ways a request
# dies with nothing said on either side of it. Compared against the lower-cased last line of yt-dlp's
# own report, which is the whole of what a failed run leaves behind (see run_yt_dlp_json).
_TRANSIENT_STREAM_MARKERS = (
    "timed out",                      # the read that outstayed its timeout, and the timeout itself
    "the read operation timed out",
    "temporarily unavailable",        # 503, in words rather than in a number
    "bad gateway", "service unavailable", "gateway time", "internal server error",
    "too many requests",              # 429, which a short wait is the answer to
    "connection reset", "connection aborted", "connection was aborted",
    "aborted by the software",        # WinError 10053, in the host's own words
    "connection refused", "connection closed",
    "forcibly closed", "remote host closed", "broken pipe",
    "unable to connect", "network is unreachable", "no route to host",
    "handshake", "bad handshake", "eof occurred in violation of protocol",
    "max retries exceeded", "temporary failure in name resolution",
)

# The status codes worth asking about again. Everything else YouTube answers with - 403, 404, 410 - is a
# decision about the track, and a decision is not changed by asking.
_TRANSIENT_HTTP_CODES = frozenset(('408', '409', '425', '429', '451', '500', '502', '503', '504', '509'))

_HTTP_ERROR_CODE = re.compile(r"HTTP Error (\d{3})", re.I)


def stream_failure_is_transient(message):
    """Whether the reason a stream URL resolution just failed is the wire (True) or the track (False)."""
    text = str(message or "")
    code = _HTTP_ERROR_CODE.search(text)
    if code:
        return code.group(1) in _TRANSIENT_HTTP_CODES
    lowered = text.lower()
    return any(marker in lowered for marker in _TRANSIENT_STREAM_MARKERS)


# The answers that mean "the player I asked has nothing for you" rather than "this track has nothing for
# you".
_NOT_THIS_CLIENT_MARKERS = (
    "requested format is not available",
    "format not available",
    "no formats found",
    "no video formats found",
    "the page needs to be reloaded",
)


def stream_failure_wants_another_ask(message):
    """Whether the reason a stream URL resolution failed indicts the ask, not the track."""
    lowered = str(message or "").lower()
    return any(marker in lowered for marker in _NOT_THIS_CLIENT_MARKERS)


def stream_url_answers(url, user_agent, timeout=STREAM_PREFLIGHT_TIMEOUT):
    """Whether a stream URL serves bytes to the one header the player is about to be handed.
    True for any 2xx/3xx, False for a definite HTTP refusal, and None when the request itself got no
    answer at all.
    """
    request = urllib.request.Request(url, headers={"User-Agent": user_agent or ""})
    request.add_header("Range", "bytes=0-%d" % STREAM_PREFLIGHT_BYTES)
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            code = getattr(response, "status", None) or response.getcode()
            return 200 <= int(code) < 400
    except urllib.error.HTTPError as refused:
        if refused.code == 416:
            # An objection to the range, not to the player: a link that answers is a link the player can
            # have, so this is "no answer", not "refused".
            return None
        trace.result("the stream URL it gave refuses the headers the player will carry: HTTP %d"
                     % refused.code)
        return False
    except Exception as unanswered:
        trace.result("the stream URL could not be checked before playing it (%s) - played as given"
                     % type(unanswered).__name__)
        return None


def _chosen_stream(info):
    """(stream url, user agent) out of a stream answer, with no URL for it when it has none.
    A stream answer is usually one format with the link at the top of it.
    """
    url = info.get('url') if info else None
    format_headers = {}
    if not url and info and 'formats' in info:
        for f in reversed(info['formats']):
            if f.get('url') and (f.get('acodec') != 'none' or f.get('vcodec') == 'none'):
                url = f['url']
                format_headers = f.get('http_headers') or {}
                break
        if not url and info['formats']:
            url = info['formats'][-1].get('url')
            format_headers = info['formats'][-1].get('http_headers') or {}
    headers = format_headers or (info.get('http_headers', {}) if info else {})
    user_agent = headers.get('User-Agent', 'com.google.android.youtube/19.29.37 (Linux; U; Android 11)')
    return url, user_agent


def _why_it_failed(exc):
    """The one line of yt-dlp's report worth putting in a trace."""
    text = str(exc).strip()
    return text.splitlines()[-1][:110] if text else "?"


def _pause_before_another_ask(seconds, what, asked_as, attempt, detail):
    """Say which ask is being given up on and how long the next one waits, then wait.
    Returns True when a newer pick took the player over during the wait, which is the one thing not
    to sleep through: the track being resolved has stopped being anybody's track.
    """
    trace.result("ask %d/%d as %s %s (%s) - asking again in %.1fs"
                 % (attempt, STREAM_FETCH_ATTEMPTS, asked_as, what, detail, seconds))
    time.sleep(seconds)
    return stream_fetch_was_superseded()


def resolve_stream_url(vid_id):
    """(stream url, user agent) for a video id, or raises when there is no stream.
    The yt-dlp run is registered while it runs so that picking another track or starting a new
    search can stop it; that raises StreamFetchSupersededError instead of handing back a URL nobody
    is going to play.
    """
    begin_stream_fetch(vid_id)
    watch_url = f"https://www.youtube.com/watch?v={vid_id}"
    last_error = None
    try:
        for attempt, player_client in enumerate(STREAM_PLAYER_CLIENTS, start=1):
            another = attempt < STREAM_FETCH_ATTEMPTS
            try:
                info = run_yt_dlp_json(stream_cli_args(player_client) + [watch_url],
                                       timeout=YTDLP_EXTRACT_TIMEOUT if attempt == 1
                                       else STREAM_RETRY_TIMEOUT)
            except StreamFetchSupersededError:
                raise
            except Exception as exc:
                last_error = exc
                if not another:
                    raise
                for_the_wire = stream_failure_is_transient(exc)
                if not (for_the_wire or stream_failure_wants_another_ask(exc)):
                    raise         # YouTube's verdict about the track, and every ask repeats it
                if _pause_before_another_ask(
                        STREAM_RETRY_SECONDS if for_the_wire else STREAM_REASK_SECONDS,
                        "the wire let it down" if for_the_wire else "came back with nothing",
                        player_client, attempt, _why_it_failed(exc)):
                    raise StreamFetchSupersededError("Stream URL fetch superseded by a newer pick")
                continue

            url, user_agent = _chosen_stream(info)
            if not url:
                last_error = RuntimeError("No playable audio stream URL found")
                if not another:
                    break
                if _pause_before_another_ask(STREAM_REASK_SECONDS,
                                             "handed over no stream URL at all",
                                             player_client, attempt, ""):
                    raise StreamFetchSupersededError("Stream URL fetch superseded by a newer pick")
                continue

            if stream_url_answers(url, user_agent) is not False:
                trace.result("the stream the player gets comes from %s"
                             % (trace.url_host(url) or "an unnamed host"))
                return url, user_agent
            last_error = RuntimeError("YouTube handed over a stream URL that refuses the player's "
                                      "own headers")
            if not another:
                break
            if _pause_before_another_ask(STREAM_REASK_SECONDS,
                                         "gave a link that refuses the player's own headers",
                                         player_client, attempt, ""):
                raise StreamFetchSupersededError("Stream URL fetch superseded by a newer pick")
    finally:
        end_stream_fetch()
    trace.result("no playable audio stream URL found")
    raise last_error or RuntimeError("No playable audio stream URL found")
