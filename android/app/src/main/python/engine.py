"""The phone's YouTube engine: yt-dlp, run by the CPython Chaquopy embeds.

Two functions Kotlin calls, each returning a JSON string, matching the shapes the Kotlin parser expects:

    search(query)  -> [{"id","title","channel","duration"}, ...]
    resolve(video_id) -> {"url","type","headers"}   (type: "progressive" | "dash"; {} when nothing)

yt-dlp is the door for both search and playback: it rotates clients and decodes the `n`/`s` signatures
that gate the signed stream URLs, so `resolve` hands back a direct audio URL the player can fetch - the
same thing the desktop's yt-dlp does. When yt-dlp yields no direct URL, its DASH `manifest_url` is the
fallback and the player's own DASH source plays it.
"""
import json

import yt_dlp

# The options the engine runs yt-dlp with: no download, quiet, and the Android home as the cache/cookie
# directory so yt-dlp writes only where an app is allowed to.
import os

_HOME = os.environ.get("HOME", ".")

_BASE = {
    "quiet": True,
    "no_warnings": True,
    "skip_download": True,
    "noplaylist": True,
    "cachedir": os.path.join(_HOME, "yt-dlp-cache"),
    "cookies": os.path.join(_HOME, "yt-dlp-cookies.txt"),
    "cookiefile": None,
}


def search(query):
    """The search rows for `query`, as a JSON array of {id,title,channel,duration}."""
    opts = dict(_BASE)
    opts["extract_flat"] = "in_playlist"
    opts["default_search"] = "ytsearch15"
    try:
        with yt_dlp.YoutubeDL(opts) as ydl:
            info = ydl.extract_info("ytsearch15:%s" % query, download=False)
    except Exception as ex:  # yt-dlp raises on a network or extraction failure
        raise Exception("reach YouTube: %s" % ex)

    rows = []
    for entry in (info.get("entries") or []):
        if not entry:
            continue
        vid = entry.get("id")
        if not vid:
            continue
        duration = entry.get("duration")
        rows.append({
            "id": vid,
            "title": entry.get("title") or "",
            "channel": entry.get("channel") or entry.get("uploader") or "",
            "duration": int(duration) if duration else 0,
        })
    return json.dumps(rows)


def resolve(video_id):
    """The playable audio for `video_id`, as a JSON object; {} when yt-dlp found no stream."""
    url = "https://www.youtube.com/watch?v=%s" % video_id
    opts = dict(_BASE)
    # Ask for no format selection: yt-dlp returns the full `formats` list and never raises the
    # "Requested format is not available" a strict `bestaudio/best` selector hits on a limited client.
    # Picking the stream is done here, where the fallback rules can be the app's own.
    opts["format"] = None
    try:
        with yt_dlp.YoutubeDL(opts) as ydl:
            info = ydl.extract_info(url, download=False)
    except Exception as ex:
        raise Exception("reach YouTube: %s" % ex)

    headers = info.get("http_headers") or {}

    # A progressive single file chosen by yt-dlp (format=None leaves it when the video is a single file).
    direct = info.get("url")
    if direct:
        return json.dumps({"url": direct, "type": "progressive", "headers": headers})

    # Pick the best audio from the format list: the highest-bitrate format that carries an audio codec
    # and a direct URL. mp4a is preferred (the widest player support) among the audio-bearing formats.
    audio = [f for f in (info.get("formats") or [])
             if f.get("url") and f.get("acodec") and f.get("acodec") != "none"]
    audio.sort(key=lambda f: (
        1 if (f.get("vcodec") == "none") else 0,        # audio-only over muxed video
        1 if f.get("acodec") == "mp4a" else 0,          # mp4a over opus/etc.
        f.get("abr") or 0,
    ), reverse=True)
    if audio:
        return json.dumps({"url": audio[0]["url"], "type": "progressive", "headers": headers})

    # No direct audio URL (a format yt-dlp could not sign, a live stream): fall back to the DASH manifest,
    # which the player's own DASH source fetches.
    manifest = info.get("manifest_url")
    if manifest:
        return json.dumps({"url": manifest, "type": "dash", "headers": headers})
    return json.dumps({})