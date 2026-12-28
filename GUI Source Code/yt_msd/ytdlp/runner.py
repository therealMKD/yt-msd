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
    """The version yt-dlp reports (e.g. '2026.08.19'), or '' when unavailable."""
    exe = exe_path or find_yt_dlp_executable()
    if not exe:
        return ""
    # Which yt-dlp this copy resolved to is the first thing a report about a failed extraction
    # needs, and it is not something the caller can guess at: there are three places it looks.
    trace.command("yt-dlp", [exe, "--version"])
    try:
        result = subprocess.run([exe, "--version"], stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                                stderr=subprocess.DEVNULL, encoding="utf-8", errors="replace",
                                timeout=30, env=_child_utf8_env(), **_hidden_window_kwargs())
        text = (result.stdout or "").strip()
        return text.splitlines()[0] if text else ""
    except Exception:
        return ""



# ---------------------------------------------------------------------------
# Stream URL fetches that can be stopped mid-flight
# ---------------------------------------------------------------------------
# Resolving one track's stream URL is a yt-dlp run that takes seconds of network
# time. It is worth stopping that run when something newer makes its answer
# pointless - the listener clicked a different track, or started a new search -
# because the URL is going to be thrown away either way, and a request that is no
# longer wanted is still competing for the same network with the one that now
# matters. Every yt-dlp run that resolves a stream URL registers itself here while
# it runs, tagged with the track it is resolving and with the thread that started
# it. resolve_stream_url() is the only caller that registers: search extraction and
# downloading ask different questions and are not superseded this way.
_stream_fetches_lock = threading.Lock()

_stream_fetches = []                      # live stream URL resolutions

_stream_fetch_owner = threading.local()   # .vid_id / .entries for the thread doing the resolving



class StreamFetchSupersededError(RuntimeError):
    """The stream URL fetch was stopped because a newer pick made its answer pointless.

    Distinct from a track that failed to resolve: nothing went wrong with the track, the
    listener simply stopped wanting it, and the caller must not report it as a failure.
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
    """Kill the yt-dlp runs resolving stream URLs right now, and return how many were stopped.

    keep_vid_id is the track that still owns an answer worth having - the one the user has just
    picked, or the one still on the player - and its resolution is left to finish.
    """
    stopped = 0
    with _stream_fetches_lock:
        for entry in list(_stream_fetches):
            if keep_vid_id is not None and entry["vid_id"] == keep_vid_id:
                continue
            # Marked before the kill so the waiting thread can tell its own cancellation apart
            # from a yt-dlp failure, and does not report the track as unplayable.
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
    # The whole command line, including which yt-dlp was resolved: this is the line a search or a
    # stream resolution is decided by, and it is the thing a report is most useful with.
    trace.command("yt-dlp", [exe] + list(args))
    # Popen rather than subprocess.run: a stream URL resolution is cancellable, and cancelling
    # needs the handle to the process while it runs (see cancel_stream_fetches).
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

    Never the URL. For a stream request the answer is a signed googlevideo link - a kilobyte of
    tokens with an expiry stamped on it - and trace output gets pasted into issue reports the way
    yt-msd-crash.log is. What is worth pasting is which formats were offered, which one is at the
    top of the list, how big it is and which host it comes from.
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



# A result row's channel name is read out of the search entry, and a flat search entry
# carries only what YouTube's search response happened to include. Asked the same query
# twice in a row, yt-dlp has answered with channel names on all fifteen entries and with
# none at all - the entry reduced to id / title / url / duration, with channel,
# channel_url, uploader and uploader_id all null. Which of the two shapes YouTube serves
# is not something the GUI can decide: pinning youtube:player_client on the search
# changed nothing, every client following whatever that run was already going to be. A
# search is therefore retried when it comes back nameless, and a row reads whichever
# field the entry did manage to carry.
SEARCH_CHANNEL_RETRIES = 2

# A retry is a bonus on top of the search that already answered, so it is not waited on
# as long as the search itself is.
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
    """The words a search row is drawn with, which must never be nothing.

    `.get('title', 'Unknown')` only supplies its default when the key is *missing*, and yt-dlp
    answers some rows with the key present and nothing in it: the withdrawn upload a playlist
    still lists, a video whose title this client was not allowed to read, and the sparse search
    answer that strips a row down to its id. That None travels with the row into every checkbox,
    queue label and status line built from it, and it is what killed a results window while it was
    drawing a row - `AttributeError: 'NoneType' object has no attribute 'replace'`.

    The row itself is kept: it is a row of the search the listener asked for, and dropping the
    nameless ones would lose a track in silence. What changes is what it is called by - whatever
    the row does name becomes its label, in the order the row is worth reading: its own title,
    then the channel it belongs to, then its id, then the caller's word for it.
    """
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



# A search page lists more than tracks. Among the fifteen rows yt-dlp hands back can be the
# channel itself, a playlist, or a shelf of that channel's uploads, and a flat entry for one
# of those looks like any other entry - id, title, url, the channel's own name - except that
# its id is a channel id (UC…), a playlist id (PL… / UU…) or a radio id (RD…), its url is
# /channel/…, /playlist?list=… or /videos, and it carries no duration. Those rows used to
# reach the results list and read as a track that had gone missing: it has no duration to
# show, playing it spends a yt-dlp run on watch?v=<channel id>, which answers "This video is
# unavailable", and its "Open on YouTube" button opens the page YouTube says does not exist.
# A row is kept only when it points at a watchable video. Rows of any other extractor are
# kept exactly as they were - nothing here knows their id shapes and nothing used to judge them.
_YOUTUBE_VIDEO_ID = re.compile(r"[A-Za-z0-9_-]{11}")

_YOUTUBE_WATCH_URL = re.compile(r"youtube\.com/(?:watch\?v=|shorts/|live/)[A-Za-z0-9_-]{11}")


def flat_entry_is_video(entry):
    """Whether a flat-playlist row points at a video this app can play and download.

    Duration is deliberately not the test: a live stream is a video and has no duration, and
    the sparse answer YouTube serves sometimes carries no duration for a real track either.
    What tells the two kinds of row apart is the url the row points at, and - when the row
    names no url worth reading - the shape of the id itself.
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
        # A mix or radio row carries the watch url of the track it is seeded with, and
        # watch?v= with --no-playlist is that track - the row is worth keeping.
        return True
    return bool(_YOUTUBE_VIDEO_ID.fullmatch(vid_id))


# A video shorter than this is not a track. It is what a search page hands back for a video
# it cannot serve - a removed upload, an upload with no stream left - and in the results list
# it is a row that plays as a click that does nothing and downloads as a failure.
MIN_ROW_SECONDS = 1

# The rows a typed-in search shows (ytsearch15:<query>), and how far down the same search is
# read when some of those rows are refused: one extra search, asked only when rows were
# actually dropped, so one row YouTube will not serve does not leave the window a row short.
SEARCH_ROW_LIMIT = 15
SEARCH_FILL_BATCH = 30


def row_is_worth_showing(entry):
    """Whether a row that is a video is long enough to be a track.

    A row that names no duration is kept, because the two answers that carry none are the
    two worth keeping: a live stream, which is a real track with no length, and the sparse
    answer YouTube serves, which strips durations off ordinary tracks too.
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

    Asked only when the answer lost rows to `flat_entry_is_video` or `row_is_worth_showing`,
    so a search that dropped a channel row still shows the fifteen rows a search usually
    shows. It asks for the deeper half of a bigger search - rows 16 to 30 of
    `ytsearch30:<query>` - because the rows already in hand are the better matches, and it
    deduplicates by id, keeps the batch to the search's own limit, and is silent about a
    deeper search that fails: the rows already in hand are the answer.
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
    """The flat entries of a typed-in search, retried while no entry names a channel.

    Rows that are not videos - the channel the search is named for, a playlist, a shelf of
    uploads - are dropped here, in the one place a typed-in search's rows are read, and so is
    a video under a second long, which is what a search page hands back for an upload YouTube
    will not serve. Whatever the fifteen rows lose is replaced from further down the same
    search (see `rows_from_further_down`), so the window is not left short by a row that
    cannot play and cannot download.

    Retrying costs a search only in the case worth paying for: an answer where not one
    entry has an owner, which is the answer that strips a channel name and usually a
    duration off every row it produced, and which a second request often answers rich
    instead of sparse. An answer with a channel somewhere is taken as it stands - a row
    without a channel next to nine with one is a track YouTube really does list without
    an owner, and asking again cannot change that.
    """
    best = []
    for attempt in range(1, retries + 2):
        # Only the answer the search is waiting for is waited on patiently. A retry is a
        # bonus, and a retry that is slow or gives up must not cost the results already in
        # hand - which is why the first attempt's errors still fly as they always did.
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
            # Rows this file refused are replaced from further down the same search, so one
            # row YouTube will not serve does not leave the window a row short.
            return rows_from_further_down(query, entries, status_cb)
        if len(entries) > len(best):
            best = entries
        if attempt <= retries and status_cb is not None:
            status_cb("Searching... (results with no channels, asking again)")
    return rows_from_further_down(query, best, status_cb)


# Which of YouTube's own players a stream URL is asked of, in the order they are asked, and what
# makes an answer worth playing.
#
# A stream URL is only worth what the player can do with it, and the player is handed one header and
# one only: the entry point gives libVLC `:http-user-agent=<the User-Agent the answer names>` and
# nothing else. googlevideo serves a link to the client that minted it and to nothing else, so a
# player that answers with a link this machine is not allowed to fetch is worse than a player that
# refuses outright: the ask is a success as far as this file can see, the player is handed a dead
# link, and the listener watches a status line reading "Playing" in front of silence.
#
# Re-measured on 28 Dec 2026 with yt-dlp 2026.12.12 - three releases past the measurement the
# ladder below replaced - because the report was "this used to be instant and consistent, and it is
# neither". Four rows out of the listener's own search list (`0-p5EbAsxUM`, `fIeKy8mD-1k`,
# `qugrqkWfEx4`, `8RvAKRoIDqU`), every client yt-dlp knows asked for every row, every answer given
# the one ranged GET the player is about to make with the one header the player will carry, and
# every answer that survived that GET then opened in this machine's own libVLC and read for a
# position above zero. `tmp/scratch_client_matrix.py` is the first half of that and
# `tmp/scratch_player_verdict.py` the second; the player is the only judge, which is what the two
# measurements below this one kept having to learn the hard way:
#
#   visionos      4 of 4, and 4 of 4 played. itag 251 - a webm/opus audio file, plain https, one
#                 fetch, no manifest - served to this machine on every row. Asked in 2.4-5.1s and
#                 opened by libVLC 0.4-0.9s later. The only client here that hands over audio as a
#                 file and gets it away fast.
#   tv_simply     4 of 4, and 4 of 4 played. itag 18 - a 360p mp4, the audio inside a video
#                 container - fetching and playing every row, but at 4.4-8.4s a question. Measured,
#                 and not shipped: the shape of visionos at twice the wait for twice the bytes.
#   android_vr    4 of 4 resolved, 0 of 4 played. itag 18 again, and googlevideo will not serve what
#                 this client mints: three of the four links answered the GET 403, and the fourth -
#                 the one that answered 206 - opened nothing in the player. It also answers quicker
#                 than anything here (2.4-4.9s), which is precisely what makes it expensive.
#   mweb          4 of 4 resolved, 0 of 4 fetchable. The same itag 18 links, every one 403.
#   tv_embedded   4 of 4 resolved, 0 of 4 fetchable. itag 251 webm links this machine is not given.
#   default       4 of 4 resolved, 0 of 4 fetchable. yt-dlp's own choice, and it is those same 251
#                 links with those same 403s - which is what the answer was before anything was
#                 pinned to a player at all.
#   web_embedded  4 of 4, and 4 of 4 played - but itag 96/301 is an HLS media playlist rather than a
#                 file, the ask took 3.9-8.5s where visionos took 2.4-5.1s, and libVLC sat on the
#                 hand-off 1.3-2.0s before a position came out of it against visionos' 0.4-0.9s.
#   android, web, web_safari, tv, ios
#                 0 of 4 each, every one of them "Requested format is not available", at 2.1-6.8s a
#                 go. yt-dlp explains the rest of them itself: "Some <client> client https formats
#                 have been skipped as they are missing a URL. YouTube may have enabled the
#                 SABR-only streaming experiment for the current session" - the same sentence that
#                 had just taken `android` off the board, arriving now for `web` and `ios` as well.
#
# That is the whole answer to "go back to the instant, consistent fetch", and it is not in the shape
# of the ask - the section below this one measured that road to its end and found nothing on it. It is
# in which player gets asked. Measured again over eight rows with the two players trading places on alternate
# rows - so neither one pays for what YouTube has started doing to this machine by the time it is asked - one
# fresh ask and one open each: `visionos` answered in a median 3.3s and gave the listener audio a median 3.9s
# after the click, and the player this ladder used to open with took 7.5s to answer and 10.3s to audio. It
# opened 6 of those 8 rows against 4, and that is the noisy half of the difference - every other measurement
# today put both nearer two thirds - so nothing here bets on the quick player's links opening better. The ladder
# asks twice, the same-link hand-back in yt_msd.playback.stream stays exactly where it is, and the quick ask is
# the one to open with for the plain reason that a fast ask that has to be made twice is still the quicker
# fetch, and a slow ask is slow twice.
#
# The shape of the answer is the other half of why, and it is not noise: visionos gives an audio file,
# which is one request; web_embedded gives an HLS media playlist, which has to be fetched, parsed and
# its segments asked for before a position appears - 1.3-2.0s against 0.4-0.9s, measured in the same
# sitting, on the rows where both of them opened at all.
#
# So the ladder opens on visionos, asks it twice, and closes on web_embedded. One ask when YouTube is
# cooperating, in the time of the quickest ask that works - which is what "it should work the first
# time" means, and what the ladder before this one did not do: it put android_vr last and
# web_embedded twice, so the ask that worked was the slow one and it was made first.
#
# The second ask is the same client rather than a different one because of how visionos fails when it
# fails at all: `8RvAKRoIDqU` handed back a link that answered the preflight 206 and then opened
# nothing, and the next fresh ask of that same row - a new ask, not the same link a second time -
# brought a link that opened in 0.4s, as did the one after it (`tmp/scratch_repeat_ask.py`). A link is
# what goes wrong, not the row, so the recovery is another ask; and it is the quick ask, 5.1s against
# the closer's 8.4s, so a ladder that spends its second ask somewhere else pays for the mistake twice.
#
# It closes on web_embedded, which has answered every row it was asked about in three separate
# measurements now - 8 of 8 on 8 Dec, 4 of 4 on 11 Dec, 4 of 4 today - and is the only fetchable
# client here whose answer is audio rather than a video container. It stays last because it is the
# slowest thing that works.
#
# `android_vr` is out, and it is worth writing the reason down twice because this ladder held it twice:
# it resolves everything, fast, and plays nothing. Last cost every fetch nothing; first, which is where
# it sat before 11 Dec, cost 2.4-4.9s of every one of them. Neither does `tv_simply`, which played all
# four rows and needed 4.4-8.4s to do it.
#
# One thing worth having in writing, because `visionos` is a newer client than the yt-dlp on some of
# these machines and somebody will ask: yt-dlp skips a player it does not know - "Skipping unsupported
# client" - and carries on down the rest of the list, verified on 2026.12.12. A ladder that ends on a
# client every yt-dlp knows is therefore an old yt-dlp's ordinary fetch rather than a failed one, which
# is a second reason web_embedded keeps the last slot.
#
# A bad link is the other thing an ask can do wrong, and that is what stream_url_answers() is for: it
# fetches the link once, with that one header, before the player is asked to open it. What it catches
# is a link minted for another machine's proof of origin, which googlevideo refuses outright, and that
# is worth catching because a refusal still leaves asks left to make. What it does not catch is a link
# the player cannot open, and saying so is the point of writing this down: measured again on 28 Dec
# 2026, every answer the ladder accepts answered this GET with 200 or 206 - the closer answers with an
# HLS playlist, and a playlist is a text file a server hands over without a thought about the segments
# inside it - while libVLC opened nothing on four of the eight answers it was handed, one of which had
# had its bytes fetched by the GET that believed it. It is not one client's fault either: on that same
# row, asked three times over, the first fresh ask of visionos and the first fresh ask of
# web_embedded each opened nothing and the second and third of each opened. So the check is a filter on
# refusals, not a promise about playback, and the promise is made somewhere else: see
# yt_msd.playback.stream, which hands a refused link back to the player again.
STREAM_PLAYER_CLIENTS = ("visionos", "visionos", "web_embedded")

# What the ask is asked over, and it is a flag rather than a guess because it was measured on
# 11 Dec 2026 on the two rows the playback probe uses, one ask of the ladder's own first client each,
# timed: 5.9 s and 6.3 s as that program asked then, and 5.0 s and 5.3 s over IPv4 only. Same itag,
# same protocol, same answer from the preflight either way, so the saving was the whole of it and cost
# a tenth of the wait on every cold click.
#
# Re-measured on 28 Dec 2026 on the ask the ladder makes now, both arms asked of the same rows back to
# back: 3.3 s and 4.4 s with the flag, 3.2 s and 3.7 s without it. Nothing much to read out of a pair
# that small except that the second is gone, and nothing measured says to take the flag out either -
# the ask it was bought on is still the one the ladder falls back to - so it stays as it is, and this
# is the paragraph to distrust if it ever comes back.
#
# The flag is a switch and not a certainty, because it is a machine-level assumption: a machine with no
# IPv4 route to YouTube would lose every stream ask with this set, and that is a worse failure than
# waiting a second longer. Flip it to False on one and every ask goes back to resolving both families.
#
# Nothing else tried made the same ask shorter, which is worth having written down because "make the
# fetch faster" is the ask this invites: --extractor-args player_skip=webpage answered in 6.5 s and
# 5.7 s, player_skip=webpage,js_configs in 6.8 s and 6.6 s, and dropping the -J dump for --get-url in
# 7.1 s and 6.4 s - all of them no quicker than the 5.9 s and 6.3 s above, and the last of them giving
# up the headers and the length the answer comes with. The wait is YouTube's player API answering, not
# yt-dlp reading its own bookkeeping. What did answer quicker, and answers quicker still, is asking a
# different player - which is what the ladder above is for, and where the second that used to be worth
# a flag now comes from.
STREAM_CLI_PREFER_IPV4 = True


def stream_cli_args(player_client=STREAM_PLAYER_CLIENTS[0]):
    """The yt-dlp arguments that turn one video id into a playable stream URL.

    Shared by the play path and by the prefetch thread so the two never resolve a
    track differently - the prefetched URL is the URL the player would have found.
    `player_client` is the YouTube player to ask as; resolve_stream_url() works down
    STREAM_PLAYER_CLIENTS, which says the order and why it is that order.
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
    client that minted it and googlevideo serves it to nothing else. It lives here rather than at each
    of the places a media gets built for the player - the play path, the reload path, and the watchdog
    putting a refused link in front of the player again - because a hand-off carrying a different
    header from the one the link was preflighted with is a hand-off that gets refused for a reason
    nobody can read back out of a trace.

    Anything libVLC needs told about a stream belongs in this list too, and it is worth recording what
    was measured and did not belong: on 11 Dec 2026, when a freshly resolved link was being refused by
    the player's first attempt at it, `:demux=adaptive` and `:demux=hls` made no difference at all -
    each played the same three of four attempts as carrying no option whatever. What the link needed
    was the moment, not a different demuxer (see yt_msd.playback.stream).
    """
    return [":http-user-agent=%s" % user_agent] if user_agent else []


# How many asks one stream resolution gets, and what each of them waits. YouTube answers a stream
# request with a hiccup now and then - the page it extracts from 500s, a connection is cut partway
# through the handshake, a request outstays its timeout - and the next ask answers, which is the
# thing the listener has worked out for themselves and pays for with a second click. Retrying every
# failure would be as much of a mistake as retrying none of them, so the reason yt-dlp gave
# decides: the failures that belong to the wire between this machine and YouTube are asked again,
# and so are the ones that mean the player that was asked had nothing to hand over. What settles the
# count is that an answer is only as good as the player's ability to fetch it, so an ask also moves
# on when the link it brought back refuses the player's own headers (see stream_url_answers). That
# is why the count is the length of the player ladder rather than a number of its own.
STREAM_FETCH_ATTEMPTS = len(STREAM_PLAYER_CLIENTS)

# A retry is a bonus on top of the ask that just failed, so it is not waited on as long as that ask
# was: the first gets the program's whole patience (YTDLP_EXTRACT_TIMEOUT) and the ones after it get
# their own, so a connection that is genuinely gone costs one pause rather than four five-minute
# waits.
STREAM_RETRY_TIMEOUT = 90

# Two different waits, because two different things can have just gone wrong. A failure of the wire
# is asked again after a moment because the wire is what needs the moment. An answer that simply had
# nothing to give - a refusal, or a link googlevideo will not serve - needs no moment at all: the
# next ask is a fresh request either way, and every second spent waiting here is a second the
# listener spends watching a status line. It gets a beat, so the asks are not literally simultaneous.
STREAM_RETRY_SECONDS = 1.2
STREAM_REASK_SECONDS = 0.4

# What it takes to believe a stream URL before the player is asked to open it: one ranged GET of
# the first bytes of it, carrying the same single header the player is about to carry. This is not
# extra traffic - it is the request a player makes first anyway, made one step earlier, where a 403
# still leaves asks left to make. The bytes are few on purpose: enough to see that googlevideo is
# serving this link to this machine, and nothing more.
STREAM_PREFLIGHT_TIMEOUT = 8      # seconds the ranged GET is given
STREAM_PREFLIGHT_BYTES = 2048     # how much of the stream it asks for


# The answers worth asking about again that are not an HTTP status code: the socket-level ways a
# request dies with nothing said on either side of it. Compared against the lower-cased last line of
# yt-dlp's own report, which is the whole of what a failed run leaves behind (see run_yt_dlp_json).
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

# The status codes worth asking about again. Everything else YouTube answers with - 403, 404, 410 -
# is a decision about the track, and a decision is not changed by asking.
_TRANSIENT_HTTP_CODES = frozenset(('408', '409', '425', '429', '451', '500', '502', '503', '504', '509'))

_HTTP_ERROR_CODE = re.compile(r"HTTP Error (\d{3})", re.I)


def stream_failure_is_transient(message):
    """Whether the reason a stream URL resolution just failed is the wire (True) or the track (False).

    yt-dlp reports a failed run as the last line of what it printed, and that line is what this reads
    - "Unable to download JSON metadata: HTTP Error 503: Service Unavailable" is the wire, "Video
    unavailable" is the track. A named status code decides on its own: it is the more specific thing
    yt-dlp could have said, and a 404 wrapped in "unable to download" is still a video that is gone.
    """
    text = str(message or "")
    code = _HTTP_ERROR_CODE.search(text)
    if code:
        return code.group(1) in _TRANSIENT_HTTP_CODES
    lowered = text.lower()
    return any(marker in lowered for marker in _TRANSIENT_STREAM_MARKERS)


# The answers that mean "the player I asked has nothing for you" rather than "this track has nothing
# for you". They are worth another ask because the next ask is a fresh request to a YouTube that has
# since changed its mind - measured: the same row that refused three asks in a row also gave a
# stream on another ask of the same minute - while an upload YouTube withdrew says the same thing to
# every player that ever asks about it. Compared against the whole lower-cased report, not just its
# last line, because "Requested format is not available" is yt-dlp's own conclusion rather than a
# line YouTube's page ever said.
#
# "No video formats found!" is the wording this list was missing, and it cost whole rows. yt-dlp
# 2026.12.06 says it when the client it asked has no formats it will hand over - the `android`
# client's standing answer on the machine that reports "I can't fetch a single stream" - and the
# phrase the list did carry, "no formats found", is not a substring of it: the words are not in that
# order. The row was therefore read as YouTube's verdict about the track and the ladder stopped
# without ever asking the client that answers. Both spellings stay, because which one a given
# yt-dlp prints depends on which extractor path the ask fell down.
_NOT_THIS_CLIENT_MARKERS = (
    "requested format is not available",
    "format not available",
    "no formats found",
    "no video formats found",
    "the page needs to be reloaded",
)


def stream_failure_wants_another_ask(message):
    """Whether the reason a stream URL resolution failed indicts the ask, not the track.

    Read after stream_failure_is_transient, which owns the failures of the wire: a track that came
    back through a working connection with nothing to play is this question's to answer, and a track
    the wire never delivered an answer about is not worth another ask either.
    """
    lowered = str(message or "").lower()
    return any(marker in lowered for marker in _NOT_THIS_CLIENT_MARKERS)


def stream_url_answers(url, user_agent, timeout=STREAM_PREFLIGHT_TIMEOUT):
    """Whether a stream URL serves bytes to the one header the player is about to be handed.

    True for any 2xx/3xx, False for a definite HTTP refusal, and None when the request itself got
    no answer at all. None is not False: a GET that died on the way to googlevideo says nothing
    about whether the link is any good, and the wrong answer here costs the listener a stream they
    could have had. What this is for is the other case - a link minted for a client whose proof of
    origin this machine does not have, which yt-dlp resolves happily and googlevideo answers 403.
    That is as far as the evidence goes: measured again on 11 Dec 2026, this GET said yes to every
    answer the ladder accepted and the player still refused its first attempt at four of six of them,
    because the answer is an HLS playlist and the playlist answering is not the audio answering. A
    yes here is "nobody has refused this link yet", and the player's own report is what decides.
    """
    request = urllib.request.Request(url, headers={"User-Agent": user_agent or ""})
    request.add_header("Range", "bytes=0-%d" % STREAM_PREFLIGHT_BYTES)
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            code = getattr(response, "status", None) or response.getcode()
            return 200 <= int(code) < 400
    except urllib.error.HTTPError as refused:
        if refused.code == 416:
            # An objection to the range, not to the player: a link that answers is a link the
            # player can have, so this is "no answer", not "refused".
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

    A stream answer is usually one format with the link at the top of it. When it is a list of
    formats instead, the last one of them that carries audio is the best, which is the format the
    selector was asked for - and the User-Agent that goes with it is the one named by the client
    that minted that particular link, which is not necessarily the one named for the answer as a
    whole.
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
    search can stop it; that raises StreamFetchSupersededError instead of handing back a URL
    nobody is going to play.

    The ask is made STREAM_FETCH_ATTEMPTS times down STREAM_PLAYER_CLIENTS - a beat apart when an
    answer had nothing to give, the longer STREAM_RETRY_SECONDS when the wire let the ask down - and
    it moves on for three reasons: the wire, an answer with nothing to select, or a link that
    refuses the headers the player is about to be given (see stream_url_answers). YouTube's own
    verdict about the track stops it early, because every ask repeats that one. Being superseded is
    never retried: a newer pick owns the player, and asking again only spends the seconds the newer
    pick is waiting in.

    Nothing is handed to the player that has not answered a request of its own first. That is the
    difference between a link that resolves and a stream that plays, and it is the whole reason this
    function is longer than one yt-dlp run.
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
