# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.audio.artwork).
"""The picture a file carries: read it, and put it back.

Two things are proved here by measurement rather than assumed, and both came from running the program's
own loudness pass over a file that already had a cover (8 Dec 2026, ffmpeg 8.1, mutagen 1.48.1):

  - ffmpeg is handed `-af` and an audio codec and **nothing about streams**, so it selects streams by
    itself and a cover it can decode arrives as a video stream. In an m4a that ends the run: the muxer
    refuses to put h264 in an `ipod` brand, writes no packets, and the file is reported as a failed
    normalization when nothing about the audio was ever wrong. In an mp3 it "succeeds" and quietly
    swaps an 18 KB JPEG cover for a 120 KB PNG of itself.
  - once `-vn` tells ffmpeg to leave video streams alone, the picture is simply **gone** from the copy.
    So a pass that re-encodes has to carry the picture across itself, which is what `read_art` and
    `write_art` are for: read it before ffmpeg runs, write the same bytes back after.

Neither half of that is about fetching a picture from anywhere, and that is still most of what this
module is for: a cover already inside a person's file is theirs, in the format they and their tagger
chose, and this module's whole duty is that a yt-msd pass neither destroys it, nor re-encodes it, nor
decides to like a different one. `write_art` still writes the bytes it is handed, byte for byte.

The other half - `cover_for`, the services, the cache and `run_art_pass` - is the desktop copying the
phone. The phone app has asked these services since 4.0.15 (`Artwork.kt`, `CoverCache.kt`): Apple, then
Deezer, keyed by artist and title, and every answer put through `ArtworkGate` first. The desktop asks
those two and nothing else. MusicBrainz and its Cover Art Archive stood behind them in this chain for one
release and came out of it on measurement: four asks a second apart was the whole cost of a folder, one
503 among those asks was enough to take every recording after it out of the run, and the pictures that
did come back were the ones a person overrode by hand most often - a release search answers with the
releases no storefront ever sold, which is also the releases nobody is listening to. Two storefronts, two
asks apiece at most, and a recording neither of them has a picture of is a recording this pass skips. A
storefront that says it is at its limit is set aside for ten tracks and then asked one question again,
because the flakier of the two is the one with the catalogue the other never carried.

The "Album art source" choice in Settings - and `--art-source` on this program's own command line - can
narrow that chain to one storefront, `apple` or `deezer`, for the collection whose covers are known to
live in one storefront's catalogue and never in the other's. A chain with one door cannot walk past a
refusal, so that case waits the limit out in front of the file instead: `ART_LIMIT_POLL_SECONDS` at a
time, up to `ART_LIMIT_WAIT_SECONDS` about one recording, and only then the set-aside rule above. The
answer to the two questions the waiting cannot answer is still the rule that has always answered them -
nothing written to the cache, the file left exactly as it was, and the next run asking from scratch.
`auto` is both doors, and is what everything that has ever built a chain has asked for.

The gate is not decoration. A storefront answers the words it was
given rather than the recording meant: `Celine Dion - Goodbye My Love` comes back as "The Power of
Love", `L'Arc~en~Ciel - Honey` comes back with four cover bands. A player that painted its first hit
hangs a wrong cover on one track and a person can see it. A renamer that wrote its first hit's cover
into forty files in a folder has hung somebody else's album on a record collection, on every machine
that folder ever syncs to, and it cannot be unseen. So the gate is ported rule for rule, and the pass
would rather write nothing.

Both containers the renamer can touch are handled - `TAGGABLE_EXTENSIONS` is `.mp3` and `.m4a` - and
nothing else is claimed. The ID3 tag is saved back at **the version it already had**: moving a tag
between v2.3 and v2.4 is not what this pass was called for, and the two versions disagree about things
other programs read differently. When a file has no tag at all, v2.3 is what gets created, because a
version nobody asked for should be the one every reader in the field can see.
"""
import hashlib
import json
import os
import re
import time
import unicodedata
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import NamedTuple

from mutagen.id3 import APIC, ID3, ID3NoHeaderError
from mutagen.mp4 import MP4, MP4Cover

from yt_msd.audio.tags import read_metadata_tags
from yt_msd.constants import (ART_CACHE_FOLDER, ART_CACHE_INDEX, ART_CACHE_KEY_HEX_DIGITS,
                              ART_CACHE_SUFFIX, ART_CONNECT_SECONDS, ART_HOME_FOLDER,
                              ART_JPEG_QUALITY, ART_LIMIT_POLL_SECONDS, ART_LIMIT_WAIT_SECONDS,
                              ART_MAX_BODY_BYTES, ART_MAX_PIXELS, ART_NAME_LIMIT,
                              ART_PACING_SECONDS, ART_PICTURE_SIZE, ART_RATE_LIMIT_CODES,
                              ART_READ_SECONDS, ART_SEARCH_LIMIT, ART_SOURCE_AUTO,
                              ART_SOURCE_RETRY_TRACKS, ART_SOURCES, ART_USER_AGENT,
                              AUDIO_EXTENSIONS, TAGGABLE_EXTENSIONS, art_source_words,
                              normalize_art_source)
from yt_msd.util import trace
from yt_msd.util.console import Colors

# How a lookup ended, in the four words the phone's own `CoverOutcome` uses. "There is no cover for
# this recording" and "the service would not answer me" leave a pass with the same empty hands and are
# two different sentences to tell a person, which is the only reason the difference exists.
OUTCOME_FOUND = "found"
OUTCOME_NONE = "none"
OUTCOME_RATE_LIMITED = "rate_limited"
OUTCOME_NOT_ASKABLE = "not_askable"

# A picture as it sits in a file: the bytes, and what they are. `_mime_of` answers from the bytes; a
# container's own label is only ever used when the bytes are not a format this program recognises.
Art = NamedTuple("Art", [("data", bytes), ("mime", str)])



def _mime_of(data, claimed=None):
    """What these bytes are, from their first few bytes, trusting the bytes over any label.

    An `APIC` frame's mime field is a claim made by whoever wrote it, and plenty of taggers write
    image/jpeg over a PNG. The magic numbers answer the question directly; the claim is only used when
    the bytes are not a format this program knows how to put back.
    """
    if data[:3] == b"\xff\xd8\xff":
        return "image/jpeg"
    if data[:8] == b"\x89PNG\r\n\x1a\n":
        return "image/png"
    if data[:6] in (b"GIF87a", b"GIF89a"):
        return "image/gif"
    if data[:2] == b"BM":
        return "image/bmp"
    if data[:4] == b"RIFF" and data[8:12] == b"WEBP":
        return "image/webp"
    return claimed or "application/octet-stream"


def read_art(filepath):
    """The picture this file carries, or None when it carries none or cannot be read.

    This is asked of every file in a folder before anything is decided about it, so it is built to be
    the cheap question. It never raises: a file mutagen cannot open has, correctly, no art as far as
    this program is concerned.
    """
    suffix = filepath.suffix.lower()
    try:
        if suffix == ".mp3":
            tags = ID3(str(filepath))
        elif suffix == ".m4a":
            tags = MP4(str(filepath)).tags or {}
        else:
            return None
    except Exception:
        return None

    try:
        if suffix == ".mp3":
            # mutagen upgrades an ID3v2.2 `PIC` frame to an `APIC` on load, so one test here covers
            # every version a library already holds. Type 3 is "cover (front)", the one this program
            # writes; a file with several pictures almost always means front plus artist plus icon,
            # and the front is the one that belongs on a music library.
            frames = [frame for frame in tags.values()
                      if frame.FrameID == "APIC" and frame.data]
            if not frames:
                return None
            fronts = [frame for frame in frames if frame.type == 3]
            data = (fronts or frames)[0].data
            return Art(data=data, mime=_mime_of(data))
        covers = [bytes(cover) for cover in tags.get("covr", []) if bytes(cover)]
        if not covers:
            return None
        return Art(data=covers[0], mime=_mime_of(covers[0]))
    except Exception:
        return None


def write_mp3_picture(filepath, art):
    """Put a picture into an MP3's own ID3 tag, replacing whatever picture it had. `(True, None)` or
    `(False, reason)`.

    `write_art` reaches this for a file whose suffix says `.mp3`. It is named out loud as well because a
    caller that already knows what the file it is holding *is*, and cannot be trusted to read it off the
    name: the host's conversion cache keeps a half-written entry as `song-96k-....mp3.part` precisely so a
    sweep can tell it from a published copy, and a picture writer that asks that file's suffix would turn
    the picture away. See `_carry_art` in `sync/transcode.py`.
    """
    return _write_id3_picture(filepath, art)


def write_art(filepath, art):
    """Put this picture into this file, replacing any picture it already had.

    `(True, None)` or `(False, reason)` - the caller prints, because a file the person can see is the
    place a lost cover has to be reported. The bytes go in exactly as they came: no resampling, no
    re-encoding, no opinion. Re-encoding a cover a person already chose is how an 18 KB JPEG becomes a
    120 KB PNG, which is the mistake this module exists to stop.
    """
    suffix = filepath.suffix.lower()
    try:
        if suffix == ".mp3":
            return write_mp3_picture(filepath, art)
        if suffix == ".m4a":
            return _write_mp4_picture(filepath, art)
        return False, "%s has nowhere to put a picture" % suffix
    except Exception as error:
        return False, "%s: %s" % (type(error).__name__, error)


def _write_id3_picture(filepath, art):
    try:
        tags = ID3(str(filepath))
        version = tags.version[1]
    except ID3NoHeaderError:
        # Nothing to inherit a version from, so pick the broadly-readable one rather than mutagen's
        # default: v2.4 frames are the ones older readers have historically missed.
        tags = ID3()
        version = 3
    for key in list(tags.keys()):
        if key.startswith("APIC") or key.startswith("PIC"):
            del tags[key]
    tags.add(APIC(encoding=3, mime=art.mime, type=3, desc="", data=art.data))
    tags.save(str(filepath), v2_version=version)
    return True, None


# mutagen only names two of these, but the number it writes is one byte of an atom and the others are
# defined by the same box. Naming them here is what keeps an unusual cover in a person's file rather than
# dropped: a GIF or a BMP cover has a code, so it is written with it.
_MP4_IMAGE_FORMATS = {
    "image/jpeg": MP4Cover.FORMAT_JPEG,      # 13
    "image/png": MP4Cover.FORMAT_PNG,        # 14
    "image/bmp": 6,
    "image/gif": 15,
}


def _write_mp4_picture(filepath, art):
    audio = MP4(str(filepath))
    if audio.tags is None:
        audio.add_tags()
    audio.tags["covr"] = [MP4Cover(
        art.data, imageformat=_MP4_IMAGE_FORMATS.get(art.mime, MP4Cover.FORMAT_JPEG))]
    audio.save()
    return True, None


# ==========================================================================================
# THE GATE - whether an answer off the web is about the recording this file names
# ==========================================================================================
# Ported from `ArtworkGate` (Artwork.kt:191-259), rule for rule, including the brace escaping the
# two regex engines on a phone disagree about. What the phone does for one track in a bar, a renamer
# does to a whole folder at once and writes the answer into the files, which is the same mistake with
# a longer shadow: no score to tune and no threshold to guess at, just two names that have to agree
# once the accents, the punctuation and the asides come off them.

# Anything that is not a letter or a digit: punctuation, spacing, an apostrophe, a tilde, a period.
_NOT_A_WORD = re.compile(r"[^a-z0-9]+")

# More than one space, which is what a run of punctuation leaves behind it.
_SPACES = re.compile(" +")

# A bracketed aside, and what is inside it: `(Live at ...)`, `[2011 remaster]`, `{mono}`. Stripped
# because an aside is the same recording wearing a label - and stripped from the ends only in effect,
# which is why `The Beginning` and `The Beginning of The Adventure` stay two recordings.
_ASIDES = re.compile(r"\([^)]*\)|\[[^\]]*\]|\{[^}]*\}")


def folded(words):
    """The words a comparison is made on: accents gone, case gone, and every mark that is not a
    letter or a digit turned into a space - so `Céline Dion`, `Celine Dion` and `Celine  Dion!` are
    all `celine dion`, and `L'Arc~en~Ciel` is `l arc en ciel`.

    Accents come off the way the JVM does it: decompose, then drop the combining marks. A character
    pair nobody meant can make the decomposition throw, and losing the accent half of a comparison is
    not a reason to lose the cover, so this answers with the words it was given.
    """
    apart = str(words if words is not None else "")
    try:
        apart = "".join(ch for ch in unicodedata.normalize("NFD", apart)
                        if unicodedata.category(ch) != "Mn")
    except Exception:
        pass
    return _SPACES.sub(" ", _NOT_A_WORD.sub(" ", apart.lower()).strip()).strip()


def packed(words):
    """`folded`, with the spaces taken out too: `l arc en ciel` becomes `larcenciel`. Artists are
    compared this way, so a name punctuated one way matches the same name punctuated another."""
    return folded(words).replace(" ", "")


def title_key(words):
    """The title a comparison is made on: `folded` with the asides and what they hold gone."""
    return folded(_ASIDES.sub(" ", str(words if words is not None else "")))


class ArtworkQuery:
    """What a cover is asked for: the two names a file is certain of. A title is the ask - a good
    many of a person's files carry a title and no artist, and a pass that refused those refused a
    recording it has the words for."""

    def __init__(self, artist="", title=""):
        self.artist = str(artist or "")
        self.title = str(title or "")

    @property
    def is_askable(self):
        return bool(self.title.strip())

    def __repr__(self):
        return "ArtworkQuery(%r, %r)" % (self.artist, self.title)


class ArtworkHit:
    """One service's answer about a recording: the two names it matched, and where the picture is."""

    def __init__(self, artist="", title="", picture_url=""):
        self.artist = str(artist or "")
        self.title = str(title or "")
        self.picture_url = str(picture_url or "")


def same_recording(query, hit):
    """Whether a service's answer is about the recording `query` names.

    Two things have to hold, and they hold in the plain way with nothing to tune. **The title** is
    the file's title once the asides come off, compared with its spacing kept and removed: the space
    in `snow drop` is not part of the recording, and a pass that could not see past it would say it
    had never heard of the song. **The artist** is the file's artist once packed, and the two are
    allowed to stand inside one another because a collaboration answers under `Artist & Somebody` -
    and a cover band's name does not stand inside anybody's, which is the whole of what stops
    `L'Arc~en~Ciel` being answered by the four bands that cover it.

    A file with no artist is matched on its title alone: the ranking of the search that answered is the
    only opinion left about who sang it, and a storefront that lists a recording under two names is naming
    both of them when it hands back the picture.
    """
    asked = title_key(query.title)
    answered = title_key(hit.title)
    one_word = asked.replace(" ", "") == answered.replace(" ", "")
    if not asked or (asked != answered and not one_word):
        return False
    artist = packed(query.artist)
    if not artist:
        return True
    sung_by = packed(hit.artist)
    return bool(sung_by) and (artist in sung_by or sung_by in artist)


def best_for(query, hits):
    """The best answer about the recording `query` names, out of the ones a service sent back, or
    None. First past the gate, in the order the service ranked them - that order is the service's own
    opinion of which recording the words mean, and it is the only opinion there is."""
    for hit in hits:
        if hit.picture_url and same_recording(query, hit):
            return hit
    return None


def search_words(query):
    """The words a cover is searched for by: the two names in one phrase, the same shape sent to both
    storefronts, because these searches tokenize `Adele - Rolling in the Deep` into the artist and the
    song without being told which is which, and one query string is one thing to keep correct rather than
    two."""
    if not query.artist.strip():
        return query.title.strip()
    return "%s - %s" % (query.artist.strip(), query.title.strip())


def objects_of(answer, array_name):
    """The objects of a named array of a json answer, in the order the answer put them. An answer
    that is not json is an answer with nothing in it: a service's error page, a login wall, or a
    cafe's own welcome page standing where the search should have been."""
    try:
        listed = json.loads(answer).get(array_name)
    except Exception:
        return []
    if not isinstance(listed, list):
        return []
    return [item for item in listed if isinstance(item, dict)]


class CoverAnswer:
    """One answer from the web: the code, the bytes it carried, and the address an answer that points
    elsewhere points at.

    Kept in this shape so the whole chain can be walked with no connection in it - the code the Cover
    Art Archive answers its front address with, the scheme change it answers with, and the code that
    says "ask again later" are all read out of here, which is what lets a probe stand a web behind a
    cover lookup instead of failing when a service is down."""

    def __init__(self, code, body=None, location=None):
        self.code = int(code)
        self.body = body
        self.location = location


def open_on_web(url, user_agent, connect_seconds=ART_CONNECT_SECONDS, read_seconds=ART_READ_SECONDS):
    """One ask of the web, answered as a CoverAnswer, or None when it cannot be made at all - no
    signal, an address that will not answer, a name the resolver has never heard.

    A redirect is left to urllib, which follows it: both storefronts answer the picture they named at the
    scheme they name it with, so there is no hop left to walk by hand. An answer over
    `ART_MAX_BODY_BYTES` is read no further than the limit says.
    """
    request = urllib.request.Request(url, headers={"User-Agent": user_agent,
                                                   "Accept": "application/json, image/*;q=0.8, */*"})
    try:
        with urllib.request.urlopen(request, timeout=connect_seconds) as response:
            return _answer_of(response)
    except urllib.error.HTTPError as answer:
        # A 404, a 429 and a 503 all arrive here rather than as a response, and all three are answers
        # the chain reads a decision out of - so they are turned into the same shape as any other.
        return _answer_of(answer, read_body=False)
    except Exception:
        return None


def _answer_of(response, read_body=True):
    """The code, the bytes and the Location of whatever urllib handed back."""
    code = int(getattr(response, "status", None) or response.getcode())
    location = None
    try:
        location = response.headers.get("Location")
    except Exception:
        pass
    body = None
    if read_body and not (300 <= code < 400):
        try:
            body = response.read(ART_MAX_BODY_BYTES + 1)
        except Exception:
            body = None
    return CoverAnswer(code, body, location)


class _WebAsker:
    """The asking: pacing, one service's own clock, the outcome of the last lookup, and whether that
    lookup was answered by anything at all.

    Shared by the two storefronts. The gap is measured between asks of *this service*, from when it was
    last asked rather than from the start of this lookup - a limit a service states is a rate, and a
    pass that walks a folder as fast as a loop can walk it is a pass that makes ten asks inside one
    second if nothing spaces them.
    """

    name = ""

    def __init__(self, fetch=None, pacing_seconds=ART_PACING_SECONDS, user_agent=ART_USER_AGENT,
                 sleep=time.sleep, clock=time.monotonic):
        self.pacing_seconds = pacing_seconds
        self.user_agent = user_agent
        self._fetch = fetch or open_on_web
        self._sleep = sleep
        self._clock = clock
        self.outcome = OUTCOME_NONE
        self.matched = None
        self.unanswered = False
        self._asks = 0
        self._last_ask_at = None
        self._rate_limited = False

    # -- asking --------------------------------------------------------------------------

    def _pace(self):
        self._asks += 1
        if self._asks > 1 and self.pacing_seconds > 0 and self._last_ask_at is not None:
            wait = self.pacing_seconds - (self._clock() - self._last_ask_at)
            if wait > 0:
                self._sleep(wait)
        self._last_ask_at = self._clock()

    def _ask(self, url):
        self._pace()
        trace.note("art: GET %s" % url)
        answer = None
        try:
            answer = self._fetch(url, self.user_agent)
        except Exception:
            answer = None
        if answer is None:
            # No answer at all - no signal, an address that will not answer, a name the resolver has never
            # heard. That is not an answer about the recording, and the chain reads the difference.
            self.unanswered = True
        if answer is not None and answer.code in ART_RATE_LIMIT_CODES:
            # A service at its limit is answered once and not asked again: a pass that keeps calling a
            # server that has told it to come back later is what makes the server say it to everyone.
            self._rate_limited = True
        return answer

    def _finished(self):
        """The end of a lookup with no picture in it. A service at its limit says so; a cover that is
        not there is quiet."""
        self.outcome = OUTCOME_RATE_LIMITED if self._rate_limited else OUTCOME_NONE
        return None

    def _start(self):
        self.outcome = OUTCOME_NONE
        self.matched = None
        self.unanswered = False
        self._rate_limited = False


class _SearchSource(_WebAsker):
    """One ask of one storefront, and the picture of the answer that agrees with the recording.

    Two asks at most: the search, and the artwork address the search itself handed back. Every answer that
    is not a picture leaves None, and None is the next storefront being asked - and when there is no next
    storefront, it is the recording being skipped. Nothing to say about a storefront that has no such
    recording, and nothing to retry.
    """

    def search_url(self, query):
        raise NotImplementedError

    def hits_of(self, answer):
        raise NotImplementedError

    def picture_url_of(self, hit):
        return hit.picture_url

    def cover_for(self, query):
        self._start()
        if not query.is_askable:
            self.outcome = OUTCOME_NOT_ASKABLE
            return None
        search = self._ask(self.search_url(query))
        if search is None or search.code != 200:
            return self._finished()
        hit = best_for(query, self.hits_of((search.body or b"").decode("utf-8", "replace")))
        if hit is None:
            return self._finished()
        picture = self._ask(self.picture_url_of(hit))
        data = picture.body if picture is not None and picture.code == 200 else None
        if not data:
            return self._finished()
        self.matched = hit
        self.outcome = OUTCOME_FOUND
        return data


APPLE_HOST = "https://itunes.apple.com"

# Apple names the size it served inside the address it served (`.../191404113868.png/100x100bb.jpg`)
# and answers any size written there instead. Nothing else in the address moves, and the CDN replies
# with the same artwork larger - the picture a storefront shows a person browsing, at the size asked
# for. That is the entire trick, and it is why Apple is asked first: one ask, at the size wanted.
APPLE_SERVED_SIZE = "100x100bb"
APPLE_ASKED_SIZE = "%dx%dbb" % (ART_PICTURE_SIZE, ART_PICTURE_SIZE)


def apple_picture_url(served):
    """The same address, at `ART_PICTURE_SIZE`."""
    return served.replace(APPLE_SERVED_SIZE, APPLE_ASKED_SIZE)


class AppleSource(_SearchSource):
    """Apple's iTunes Search - the public search of Apple's own storefronts, asked without a key. No
    account and no OAuth, and every hit carries the album's artwork, because a storefront sells a
    recording by its cover."""

    name = "apple"

    def search_url(self, query):
        return "%s/search?entity=song&limit=%d&term=%s" % (
            APPLE_HOST, ART_SEARCH_LIMIT, urllib.parse.quote(search_words(query)))

    def hits_of(self, answer):
        hits = []
        for row in objects_of(answer, "results"):
            served = str(row.get("artworkUrl100") or "")
            if served.strip():
                hits.append(ArtworkHit(row.get("artistName"), row.get("trackName"),
                                       apple_picture_url(served)))
        return hits

    def picture_url_of(self, hit):
        return apple_picture_url(hit.picture_url)


DEEZER_HOST = "https://api.deezer.com"

# The sizes Deezer names in an answer, best first: 500 px is a cover, 1000 px is bytes.
DEEZER_PICTURE_KEYS = ("cover_big", "cover_xl", "cover_medium")


class DeezerSource(_SearchSource):
    """Deezer's public search - the second storefront, and the one with the deeper catalogue of the
    two. Asked after Apple and not before it: Apple answers at the size wanted already, and Deezer is
    what this pass reaches for when Apple has nothing to say about a track, which for a person's own
    folder means Japanese pressings, soundtracks, and the rest of what a US storefront never listed.
    Deezer is also the last ask there is: a recording it has no picture of is a recording this pass is
    finished with, and says so."""

    name = "deezer"

    def search_url(self, query):
        return "%s/search?q=%s&limit=%d" % (
            DEEZER_HOST, urllib.parse.quote(search_words(query)), ART_SEARCH_LIMIT)

    def hits_of(self, answer):
        hits = []
        for row in objects_of(answer, "data"):
            album = row.get("album") if isinstance(row.get("album"), dict) else {}
            picture = None
            for key in DEEZER_PICTURE_KEYS:
                claimed = str(album.get(key) or "")
                if claimed.strip():
                    picture = claimed
                    break
            if picture:
                artist = row.get("artist") if isinstance(row.get("artist"), dict) else {}
                hits.append(ArtworkHit(artist.get("name"), row.get("title"), picture))
        return hits


class ChainOfSources:
    """The storefronts, asked in order, stopped by the first one that agrees it has the picture.

    The order is the order of the answer and not of the paperwork: Apple first, because it answers at the
    size asked for in one ask; Deezer after it, because it is the deeper catalogue of the two and what
    this pass reaches for when Apple has nothing to say about a track. Nothing is asked after Deezer - a
    recording neither storefront has a picture of is a recording this pass skips, and answers with
    `OUTCOME_NONE`, which is the answer the pass has always given for "there is no cover for this".

    A storefront that says it is at its limit is set aside - not asked about on the tracks straight after
    it - and then asked one question `retry_tracks` lookups later to find out whether the limit has lifted.
    It comes back into the chain on the first lookup where it actually answers, and it stays out for another
    `retry_tracks` on every lookup where it refuses or fails to answer. That is the whole of what a bad
    afternoon now costs: one wasted ask per interval, and covers from the storefront that is standing in the
    meantime. It used to cost the folder - a 429 out of Apple stopped the pass over the 449 files behind it -
    and before that, the number in `ART_SOURCE_RETRY_TRACKS` is why it is not simply asked again every track:
    Deezer is the flakier of the two, it is the last ask there is, and it is the one with the catalogue Apple
    never carried, so writing it off for a whole folder is the more expensive mistake of the two.

    `limited` says whether this recording's answer was shortened by a limit rather than by there being no
    cover - a storefront sitting out its interval shortens the answer exactly as much as one that refused -
    which is what lets the pass hold its cache entry back without stopping anything else.

    `retired` is the storefronts currently set aside, and `waiting` how many lookups each has sat out so
    far; both are kept on the chain so a check can see the polling without a clock or a network.
    A service that throws is asked no more of than a service that answers with nothing, and the next one is
    asked regardless - this is a renamer and not a monitoring service. But when nothing answered a
    recording at all, the chain says `OUTCOME_ERROR` and not `OUTCOME_NONE`: two storefronts that never
    replied is not two storefronts that have never heard of the song, and that difference is the difference
    between a cache that is right and a cache a person has to delete by hand.

    Set-aside is only the right answer while there is somebody else to hand the track to, so a chain built
    out of one storefront - `default_chain(source_mode="apple")`, or `"deezer"`, the two Settings choices
    that name a single provider - answers a limit differently, under `waits_for_limit`. There is no second
    door to knock on, so the chain waits `poll_seconds`, asks the same recording again, and says each wait
    out loud as it takes it, until the storefront answers something or `wait_seconds` of waiting have gone
    by about that one recording. Then, and only then, it falls back to the set-aside rule above - because a
    limit that lasts an hour in front of a 400-file folder must not become a folder that runs all night, and
    the next run starts the waiting again from the first file that is still bare.

    What it keeps for the summary line is `report`: a file with no cover is two storefronts that each had
    their own reason, and "not found" written over both of them is the sentence that tells a person nothing
    they could not see.
    """

    def __init__(self, sources, retry_tracks=ART_SOURCE_RETRY_TRACKS,
                 poll_seconds=ART_LIMIT_POLL_SECONDS, wait_seconds=ART_LIMIT_WAIT_SECONDS,
                 sleep=time.sleep, waits_for_limit=None, notice=None):
        self.sources = list(sources)
        self.retry_tracks = max(1, int(retry_tracks))
        self.poll_seconds = float(poll_seconds)
        self.wait_seconds = float(wait_seconds)
        self._sleep = sleep
        # Where a line about this chain's own waiting goes - the pass hands its own `say` in, and a
        # chain a check built has None and says nothing, which is what keeps these waits out of a
        # probe's expected console while they still reach the person watching a folder.
        self.notice = notice
        # One storefront and nobody to hand a refused track on to, so a limit is waited out instead of
        # walked past. Left out by everything that just builds a chain, because the rule is about how
        # many doors there are and not about which one was chosen: a chain built by hand out of a single
        # source waits too, and a chain built by hand out of both does not.
        self.waits_for_limit = (len(self.sources) == 1 if waits_for_limit is None
                                else bool(waits_for_limit))
        self.outcome = OUTCOME_NONE
        self.matched = None
        self.report = ""
        self.limited = False
        self.retired = []
        self.waiting = {}
        # What the lookup in hand has cost in waiting, and how many of its asks were re-asks of a
        # storefront that had already refused it. Both are kept on the chain so a check can see the
        # polling without a clock or a network, the same reason `retired` and `waiting` are on it.
        self.waited = 0.0
        self.reasks = 0

    @property
    def retry_words(self):
        """What this chain does next about a storefront that refused, in the words the pass repeats
        back. The two provider settings answer that differently, because sitting a storefront out is
        only cheap while another one is standing: the pass says the sentence its own chain keeps,
        rather than one it was handed from outside."""
        if self.waits_for_limit:
            return ("that storefront is waited out and asked again - %d s at a time, up to %d minutes - "
                    "then set aside and asked again in %d tracks"
                    % (int(self.poll_seconds), int(self.wait_seconds // 60), self.retry_tracks))
        return "that service is set aside and asked again in %d tracks" % self.retry_tracks

    def _notice(self, line):
        """One line for the person watching the folder, if anybody is listening to this chain."""
        if self.notice is None:
            return
        try:
            self.notice(line)
        except Exception:
            pass

    def _ask_of(self, source, query):
        """One ask of one storefront: the picture it handed back, how the lookup ended, and whether the
        ask threw instead of answering."""
        fell = ""
        try:
            data = source.cover_for(query)
        except Exception as problem:
            fell = ":%s" % type(problem).__name__.lower()
            data = None
        return data, (OUTCOME_FOUND if data else getattr(source, "outcome", OUTCOME_NONE)), fell

    def _wait_out(self, label, left):
        """One pause of waiting a limit out - said before it is taken, so a console that looks stalled
        has said why it is stalled, and counted once the wait has actually happened."""
        self._notice("  %s%s is at its limit - waiting %.0f s and asking it again (%.0f s of waiting "
                     "left on this file)%s"
                     % (Colors.YELLOW, label, self.poll_seconds, left, Colors.END))
        if self.poll_seconds > 0:
            self._sleep(self.poll_seconds)
        self.waited += self.poll_seconds
        self.reasks += 1

    def cover_for(self, query):
        said = []
        # A storefront sitting out its interval shortens this answer just as much as one that refused on
        # this lookup: what Deezer alone said "no" to is not the same sentence as two storefronts saying
        # it, and only the second one is worth writing into a cache.
        limited = bool(self.retired)
        asked_of = 0
        silent = 0
        self.waited = 0.0
        self.reasks = 0
        for source in self.sources:
            label = getattr(source, "name", "") or "source"
            polled = False
            refused = False
            if label in self.retired:
                waited = self.waiting.get(label, 0) + 1
                if waited < self.retry_tracks:
                    self.waiting[label] = waited
                    said.append("%s=retired" % label)
                    continue
                # The interval is up, so the set-aside storefront gets asked one question about this
                # recording. That is the whole cost of finding out whether it has come round: one ask, and
                # this recording still goes on to whoever is left standing if it has not.
                self.waiting[label] = 0
                polled = True
            while True:
                asked_of += 1
                data, how, fell = self._ask_of(source, query)
                if (polled or refused) and how == OUTCOME_RATE_LIMITED:
                    # Asked whether the limit had lifted and told no again, which is a different sentence
                    # from the refusal that started the asking - whether that asking was a poll ten tracks
                    # later or a wait of twenty seconds beside this very file.
                    said.append("%s=still_rate_limited" % label)
                else:
                    said.append("%s=%s%s" % (label, how, fell))
                if fell or getattr(source, "unanswered", False):
                    silent += 1
                if how != OUTCOME_RATE_LIMITED:
                    if label in self.retired:
                        # It answered - a cover, a "no", a "that is not searchable", anything but a
                        # refusal - so it is back in the chain and every storefront has now had its say
                        # about this recording. A storefront that would not answer at all is not put back
                        # by this: it never refused, and the no-answer rule below is what catches that one.
                        self.retired.remove(label)
                        self.waiting.pop(label, None)
                        limited = bool(self.retired)
                    if how == OUTCOME_FOUND:
                        self.outcome = OUTCOME_FOUND
                        self.matched = getattr(source, "matched", None)
                        self.limited = limited
                        self.report = " ".join(said)
                        return data
                    break
                if self.waits_for_limit and not polled and \
                        self.waited + self.poll_seconds <= self.wait_seconds:
                    # The only storefront this chain has, so this recording gets its cover from here or
                    # gets no cover at all: there is nobody to hand it to, so wait and ask it the same
                    # question again. `not polled` is what keeps the second pass over a folder cheap - a
                    # storefront already set aside gets its one ask per interval, not a second ceiling of
                    # waiting, or a limit that lasts an hour runs a 400-file folder overnight.
                    self._wait_out(label, max(0.0, self.wait_seconds - self.waited - self.poll_seconds))
                    refused = True
                    continue
                if self.waits_for_limit and self.waited:
                    # Patience out. Said once, because the line the pass goes on to say carries the rest,
                    # and a folder that has been waiting five minutes does not need telling twice.
                    self._notice("  %s%s is still at its limit after %.0f s of waiting - this file goes "
                                 "uncovered%s" % (Colors.YELLOW, label, self.waited, Colors.END))
                # Refused, and no more asking about this recording. Set aside for another interval, and the
                # recording goes on to the storefront behind it - which is where every recording in the
                # folder goes in the meantime.
                limited = True
                if label not in self.retired:
                    self.retired.append(label)
                self.waiting[label] = 0
                break
        # Nothing answered this recording at all - every ask threw, timed out, or found no signal - so the
        # honest answer is that there was no answer, not that both storefronts have never heard of it. The
        # pass counts it as a failure and writes no cache entry, so the next run asks again.
        self.outcome = OUTCOME_ERROR if asked_of and silent == asked_of else OUTCOME_NONE
        self.matched = None
        self.limited = limited
        self.report = " ".join(said)
        return None


def sources_for(source_mode):
    """The storefront classes this run is allowed to knock on, in the order it knocks.

    `auto` - which is everything that has ever been passed to this function, and what Settings says
    until a person changes it - is the whole of `ART_SOURCES`, and `apple` or `deezer` is that one
    storefront alone: the value of the setting names the storefronts to ask, never the storefront to
    ask first, and `normalize_art_source` has already turned anything unrecognisable back into
    `auto`. A single storefront is also the only case where a limit is waited out instead of walked
    past, which is what `ChainOfSources.waits_for_limit` reads off the length of this list."""
    wanted = normalize_art_source(source_mode)
    classes = {AppleSource.name: AppleSource, DeezerSource.name: DeezerSource}
    return [classes[name] for name in ART_SOURCES if wanted == ART_SOURCE_AUTO or wanted == name]


def default_chain(source_mode=ART_SOURCE_AUTO, fetch=None, sleep=time.sleep, clock=time.monotonic,
                  notice=None):
    """The storefronts this program asks, in the order it asks them, for the album-art source the run
    was given: `ART_SOURCES` - the phone's chain (`CoverSources.phoneSources()`) with its third service
    left off - in the desktop's own pacing numbers, or one storefront of it when the setting names one.

    Built once per run and kept, because the gap each storefront is kept to is measured across the
    recordings a pass walks, and a chain built afresh for every file is a chain that has forgotten how
    recently it last asked - and because a storefront set aside for having a bad afternoon is counted in
    tracks of this folder, and not in the one file that happened to ask it first.

    `notice` is where the chain's own waiting is said out loud; the pass hands its `say` in.

    `sleep` is handed to both halves: the storefronts, because the gap a service states is kept there,
    and the chain, because a wait out of a limit is kept there too. Handed to one of the two and a caller
    that thinks it has removed the clock is still sitting in front of one - which is the difference
    between a suite that waits and a suite that measures.
    """

    return ChainOfSources([source(fetch=fetch, sleep=sleep, clock=clock)
                           for source in sources_for(source_mode)], sleep=sleep, notice=notice)


# ==========================================================================================
# WHAT SIZE, AND WHAT FORMAT
# ==========================================================================================
# A picture bigger than it is ever drawn is a library that grows for no reason. Apple is asked at 600 px
# and Deezer answers at 500 - so a fetched cover almost always goes in exactly as it arrived, and only a
# storefront's own master size or something a person dropped in by hand is ever rescaled.

def _image_library():
    """Pillow, or None when this copy has no image library at all. It ships with the program - the GUI
    has been moving pictures between Pillow and Qt for thumbnails for years - so None means a broken
    install rather than a platform, and a cover nobody can validate is not written."""
    try:
        from PIL import Image
        return Image
    except Exception:
        return None


def _carries_transparency(image):
    """Whether this image has pixels that a cover would have to be a PNG to show. A flat gradient is the
    one shape where PNG beats JPEG on bytes (14,911 B against 18,380 B, measured), and a gradient is not
    a cover; a PNG of a photograph is five times the bytes for the same picture (140,482 B as JPEG q85
    against 823,781 B), and a cover is a photograph."""
    if image.mode not in ("RGBA", "LA", "PA") and "transparency" not in image.info:
        return False
    if "transparency" in image.info:
        return True
    try:
        return bool(image.getextrema()[-1][0] < 255)     # the alpha band's darkest pixel
    except Exception:
        return True


def prepare_image(data):
    """What a picture off the web becomes before it is written: `(Art, None)`, or `(None, reason)`.

    Written what the service gave wherever that is already sensible, because resampling a CDN's own JPEG
    costs quality for nothing. Anything over `ART_MAX_PIXELS` on a side is scaled down with Lanczos and
    never up; a JPEG stays a JPEG at `ART_JPEG_QUALITY`; a PNG is kept only when it carries real
    transparency. An answer that is not an image at all - a service's error page served as `image/jpeg`
    - is refused here and nowhere else, because writing one is how a broken tag gets baked into forty
    files.
    """
    if not data:
        return None, "empty answer"
    if len(data) > ART_MAX_BODY_BYTES:
        return None, "answer is %d B, over the %d B ceiling" % (len(data), ART_MAX_BODY_BYTES)
    image_module = _image_library()
    if image_module is None:
        return None, "no image library to check the picture with"
    import io
    try:
        image = image_module.open(io.BytesIO(data))
        image.load()
    except Exception:
        return None, "not an image this program can read"
    format_name = (image.format or "").upper()
    oversize = max(image.size) > ART_MAX_PIXELS
    keep_png = format_name == "PNG" and _carries_transparency(image)
    if not oversize and (keep_png or format_name == "JPEG"):
        return Art(data=data, mime=_mime_of(data)), None
    if oversize:
        resampling = getattr(image_module, "Resampling", image_module).LANCZOS
        image.thumbnail((ART_MAX_PIXELS, ART_MAX_PIXELS), resampling)
    out = io.BytesIO()
    try:
        if keep_png:
            image.save(out, "PNG", optimize=True)
            return Art(data=out.getvalue(), mime="image/png"), None
        if image.mode not in ("RGB", "L"):
            image = image.convert("RGB")
        image.save(out, "JPEG", quality=ART_JPEG_QUALITY, optimize=True)
        return Art(data=out.getvalue(), mime="image/jpeg"), None
    except Exception as problem:
        return None, "could not be written as a picture: %s" % problem


# ==========================================================================================
# THE CACHE - what this machine has already decided about a recording
# ==========================================================================================
# Keyed by artist and title, exactly as the phone keys (`CoverCache.keyFor`, CoverCache.kt:148-169), so
# a recording is one recording on both machines while neither reads the other's folder. The phone needs
# no index and has no reason to remember a decision; the desktop writes its decisions into a person's
# files, which is why `index.json` exists and why the rule about what is never written down matters.

def name_words(filename_hint):
    """The title a file's own name gives a cover: the part after the first ` - ` when a downloader wrote
    a track number in front of the title (`01 - Yesterday.mp3`), and the name whole when it did not, cut
    to `ART_NAME_LIMIT`. A name longer than that is a filename and not a title."""
    stem = str(filename_hint or "").rstrip("\\/").split("\\")[-1].split("/")[-1]
    if "." in stem:
        stem = stem.rsplit(".", 1)[0]
    stem = stem.strip()
    cut = stem.find(" - ")
    words = stem[cut + 3:] if cut >= 0 else stem
    return words.strip()[:ART_NAME_LIMIT]


def cover_key(artist, title, filename_hint=""):
    """The key a recording's cover is kept under: the artist and the title, trimmed and lower-cased, in
    SHA-1 hex - so `A2O Lite` and `a2o lite ` are one recording, which is what a person who keeps the
    same song in two folders is asking for.

    A cover is found by two names, so a recording named by one name is a recording this cache holds
    nothing for: a cache keyed on an empty artist is a pile of covers sitting under a key that the files
    with no artist will never ask for again. Such a recording is still looked up once per run; it is
    simply not remembered between runs.
    """
    who = str(artist or "").strip()
    what = str(title or "").strip() or name_words(filename_hint)
    if not who or not what:
        return None
    digest = hashlib.sha1(("%s\n%s" % (who, what)).lower().encode("utf-8"))
    return digest.hexdigest()


def is_cache_entry(name):
    """Whether a file name is one this cache wrote - the guard every read, count and delete runs
    through, so a file in this folder that this cache did not make is never opened by it."""
    return (len(str(name)) == ART_CACHE_KEY_HEX_DIGITS + len(ART_CACHE_SUFFIX)
            and str(name).endswith(ART_CACHE_SUFFIX)
            and all(ch in "0123456789abcdef" for ch in str(name)[:ART_CACHE_KEY_HEX_DIGITS]))


def artwork_cache_folder():
    """`~/.yt-msd/artwork`, the folder this machine's covers live in. A folder the program owns, so the
    program creates it - but not beside itself, because an exe is replaced and a library is not, and not
    in a roaming app-data folder, because a 60 MB cover cache has no business being copied by a profile
    roaming service."""
    return Path(os.path.expanduser("~")) / ART_HOME_FOLDER / ART_CACHE_FOLDER


def cache_report(folder=None):
    """What this machine's covers cost it: `(covers, bytes)`, read off the folder.

    `ArtworkCache.words()` answers the same question out of `index.json`, which is right at the end of a
    pass because the pass is what wrote the index. Settings is not at the end of a pass: it is opened at
    any moment, by a program that may have had its cache emptied by hand since the last run, or by a
    person with a second copy of yt-msd filling the folder up in a terminal right now. So the number a
    person is shown is counted where the covers are.

    Only files `is_cache_entry` accepts are counted - the same guard every read, count and delete here
    runs through - and `index.json` is deliberately not counted, because what a person is asking about is
    the pile of pictures, not the few kilobytes of decisions beside it.
    """
    root = Path(folder) if folder else artwork_cache_folder()
    covers = 0
    used = 0
    try:
        names = os.listdir(str(root))
    except OSError:
        return 0, 0          # no folder yet: the ordinary answer before a first cover was ever fetched
    for name in names:
        if not is_cache_entry(name):
            continue
        try:
            used += os.path.getsize(str(root / name))
        except OSError:
            continue         # gone between the listing and the asking, so there is nothing to count
        covers += 1
    return covers, used


def cache_words(folder=None):
    """The cache in the words a person reads a size in: `412 covers, 58.3 MB`, or `no covers cached`."""
    covers, used = cache_report(folder)
    if not covers:
        return "no covers cached"
    return "%d cover%s, %s" % (covers, "" if covers == 1 else "s", _words_for_bytes(used))


def clear_cache(folder=None):
    """Throw the covers away - every image this cache wrote, and the index that remembers asking - and
    report `(covers_removed, bytes_freed, problem)`, `problem` being `""` when nothing went wrong.

    The index goes with the pictures on purpose. It holds both answers a search can give: `found`, which
    points at an image this function has just deleted, and `none`, which is the promise that the next run
    will not ask about a coverless recording again. Clearing the images and keeping the index would leave
    four hundred recordings still remembered as having no cover, which is not what emptying the folder of
    covers was meant to achieve - and every one of those pointers would be a miss the next pass has to
    discover for itself anyway.

    A file this cache did not write is left exactly where it is. Nothing here asks permission; that is the
    window's job.
    """
    root = Path(folder) if folder else artwork_cache_folder()
    try:
        names = os.listdir(str(root))
    except FileNotFoundError:
        return 0, 0, ""      # nothing was ever fetched, so there was nothing to clear
    except OSError as cannot_look:
        return 0, 0, str(cannot_look)
    removed = 0
    freed = 0
    problem = ""
    for name in names:
        if not is_cache_entry(name):
            continue
        try:
            freed += os.path.getsize(str(root / name))
        except OSError:
            pass             # counted as gone either way; its size was never the point
        try:
            os.remove(str(root / name))
            removed += 1
        except OSError as cannot_delete:
            problem = str(cannot_delete)
    for leftover in (ART_CACHE_INDEX, ART_CACHE_INDEX + ".tmp"):
        try:
            os.remove(str(root / leftover))
        except OSError:
            pass             # the ordinary answer is that there was no index to remove
    return removed, freed, problem


class ArtworkCache:
    """What this machine already knows about a recording: the cover it kept, or the fact that it looked
    and there was none.

    Two answers are written and one deliberately is not. `found` points at a cached image; `none` says a
    search was made and the recording has no cover. A rate limit, a timeout, or a service that threw
    writes **nothing**, because a folder of 450 files where Apple was having a bad afternoon must not end
    with 450 entries that say, permanently, that those recordings have no cover - that is the one mistake
    a cache like this can make that a person cannot undo without deleting it by hand.

    The index is what is read on the way in; an image file is opened only when the index names it, and
    only through `is_cache_entry`, so a stranger in this folder is never touched.
    """

    def __init__(self, folder=None, enabled=True):
        self.folder = Path(folder) if folder else artwork_cache_folder()
        self.enabled = bool(enabled)
        self._index = None
        self._failed = ""

    # -- the index ---------------------------------------------------------------------------

    def _load(self):
        if self._index is None:
            self._index = {}
            try:
                with open(str(self.folder / ART_CACHE_INDEX), encoding="utf-8") as handle:
                    written = json.load(handle)
                if isinstance(written, dict):
                    # Entries this program did not write - a key of the wrong shape, a state word from a
                    # newer version - are dropped rather than trusted.
                    self._index = dict((key, value) for key, value in written.items()
                                       if is_cache_entry(str(key) + ART_CACHE_SUFFIX)
                                       and isinstance(value, dict)
                                       and value.get("state") in (OUTCOME_FOUND, OUTCOME_NONE))
            except FileNotFoundError:
                pass
            except Exception as problem:
                # A half-written index from a machine that lost power mid-write is an index with nothing
                # in it, not a reason to stop the pass. The next write replaces it whole.
                trace.note("art: cover index unreadable (%s) - starting with an empty one" % problem)
                self._index = {}
        return self._index

    def _write_folder(self):
        if not self.enabled:
            return False
        try:
            self.folder.mkdir(parents=True, exist_ok=True)
            return True
        except Exception as problem:
            self._failed = str(problem)
            return False

    def _save(self):
        if not self._write_folder():
            return False
        body = json.dumps(self._load(), indent=1, sort_keys=True)
        # Written beside itself and moved into place, so an answer interrupted half way through leaves
        # the old index rather than a truncated one.
        temp = self.folder / (ART_CACHE_INDEX + ".tmp")
        try:
            with open(str(temp), "w", encoding="utf-8") as handle:
                handle.write(body)
            os.replace(str(temp), str(self.folder / ART_CACHE_INDEX))
            return True
        except Exception as problem:
            self._failed = str(problem)
            trace.note("art: cover index could not be written (%s)" % problem)
            return False

    # -- asking and keeping -------------------------------------------------------------------

    def state(self, key):
        """`found`, `none`, or None when this machine has never been asked about the recording."""
        if not key or not self.enabled:
            return None
        entry = self._load().get(key)
        return entry.get("state") if entry else None

    def image(self, key):
        """The kept cover, or None when it is not there any more - the folder having been cleared by
        hand being the ordinary way for that to happen."""
        if not key or not self.enabled or self.state(key) != OUTCOME_FOUND:
            return None
        name = key + ART_CACHE_SUFFIX
        if not is_cache_entry(name):
            return None
        try:
            with open(str(self.folder / name), "rb") as handle:
                data = handle.read(ART_MAX_BODY_BYTES + 1)
        except Exception:
            return None
        if not data or len(data) > ART_MAX_BODY_BYTES:
            return None
        return Art(data=data, mime=_mime_of(data, (self._load().get(key) or {}).get("mime")))

    def remember_found(self, key, art, query=None):
        """Keep a fetched cover, and the fact that this recording has one. Nothing is written to the
        index unless the image itself was written, so an entry never points at a picture that is not
        there."""
        if not key or not self.enabled or art is None or not art.data:
            return False
        name = key + ART_CACHE_SUFFIX
        if not is_cache_entry(name) or not self._write_folder():
            return False
        try:
            with open(str(self.folder / name), "wb") as handle:
                handle.write(art.data)
        except Exception as problem:
            self._failed = str(problem)
            return False
        self._load()[key] = self._entry(OUTCOME_FOUND, art, query)
        self._save()
        return True

    def remember_none(self, key, query=None):
        """Remember that this recording was looked for and has no cover. Called for a real answer of
        "nothing", and never for a service that would not talk."""
        if not key or not self.enabled:
            return False
        self._load()[key] = self._entry(OUTCOME_NONE, None, query)
        self._save()
        return True

    @staticmethod
    def _entry(state, art, query):
        entry = {"state": state}
        if art is not None:
            entry["mime"] = art.mime
            entry["bytes"] = len(art.data)
        if query is not None:
            entry["artist"] = query.artist.strip()
            entry["title"] = query.title.strip()
        return entry

    def words(self):
        """What this is holding, for a line about it: `3 covers, 4.1 MB cached`."""
        kept = [entry for entry in self._load().values() if entry.get("state") == OUTCOME_FOUND]
        used = sum(int(entry.get("bytes") or 0) for entry in kept)
        if not kept:
            return "no covers cached"
        return "%d cover%s, %s cached" % (len(kept), "" if len(kept) == 1 else "s",
                                          _words_for_bytes(used))


def _words_for_bytes(count):
    """Bytes in the words a person reads a size in. The sync package has its own formatter; this one is
    here so the renamer's cover cache does not pull the sync package in to print a number."""
    size = float(count)
    for unit in ("B", "KB", "MB", "GB"):
        if size < 1024.0 or unit == "GB":
            return "%d B" % size if unit == "B" else "%.1f %s" % (size, unit)
        size /= 1024.0
    return "%d B" % count


# ==========================================================================================
# THE PASS - the whole folder: read, skip or look up, write
# ==========================================================================================
# What makes this pass different from the three before it is that its mistakes are invisible. A wrong
# rename is on the screen; a wrong cover is in forty files, on every machine the folder syncs to. So the
# pass asks once per recording and at most twice about it - Apple, then Deezer, and nothing after them -
# never opens a file that already has a picture, skips the recording when neither storefront has one and
# remembers that it skipped it, walks on past a storefront that is having a bad afternoon instead of
# stopping the folder out of politeness to it, and writes nothing down about a recording it never really
# asked about.

# What a lookup can end as, beyond the phone's four: a service that threw is its own answer, because a
# folder where the network died halfway through is not a folder whose remaining recordings have no cover.
OUTCOME_ERROR = "error"

ART_COUNT_KEYS = ("added", "from_cache", "had_it", "not_found", "failed", "no_title",
                  "untaggable", "rate_limited")

# A downloader's track number standing where an artist should be: `01 - Yesterday.mp3`, and `12 of 20`.
_TRACK_NUMBER = re.compile(r"^\d{1,3}(\s*[-\u2013]\s*\d{1,3})?$")


def names_for(path):
    """The two names a file is asked about: its own tags first, and its own name after.

    `read_metadata_tags` already prefers embedded tags over the filename and already knows the
    `Artist - Title` shape, which is what the rename pass has written by the time the art pass runs. The
    name is only reached for a file the rename pass never tagged - which is the ordinary case for `--art`
    on its own, over a folder as it came off a downloader.
    """
    try:
        artist, title = read_metadata_tags(path)
    except Exception:
        artist = title = None
    artist = str(artist or "").strip()
    title = str(title or "").strip()
    if title:
        return artist, title
    stem = path.stem
    cut = stem.find(" - ")
    if cut > 0:
        before, after = stem[:cut].strip(), stem[cut + 3:].strip()
        # A track number is not an artist, and asking `01` about Yesterday is how the gate gets
        # satisfied by nothing at all - so that name is left out and the title carries the ask.
        if not artist and not _TRACK_NUMBER.match(before):
            artist = before
        title = after[:ART_NAME_LIMIT]
    else:
        title = stem.strip()[:ART_NAME_LIMIT]
    if not folded(title):
        # A name with no word in it - `...mp3`, `01 - .mp3`, a downloader's scratch file - names no
        # recording, and asking a service about punctuation is how a pass comes back having looked up
        # nothing forty times. Such a file is counted "no title to search" and never asked about.
        title = ""
    return artist, title


def run_art_pass(folder, chain=None, cache=None, say=None, source_mode=ART_SOURCE_AUTO,
                 fetch=None, sleep=time.sleep, clock=time.monotonic):
    """Every file in `folder` that has no picture, given one - and the counts that say what happened.

    `chain` is anything with `cover_for(query)` and an `outcome` (see `default_chain`; a probe stands a
    table of answers behind the same shape, so the whole pass is walkable without a connection). A
    recording the chain has no picture of is **skipped**: its file is left exactly as it was, the folder's
    next file is asked about, and the answer is remembered so that neither of them is asked again next
    run. A chain that says its answer was shortened by a limit - `chain.limited`, or an outcome of
    `OUTCOME_RATE_LIMITED` - has had a storefront refuse it, so that recording is skipped as well but
    remembered as nothing: the storefront is set aside and the recording is asked about from scratch,
    whether that set-aside has come round by the next run or the waiting this pass does has not.
    `cache` is an `ArtworkCache`, or None to keep nothing. `say` is where a line goes. Nothing here raises:
    a pass that dies on file 90 of 120 has taught a person nothing about the other 30.

    `source_mode` is the album-art source the run was given - `auto`, `apple`, or `deezer`, the three
    values of the Settings choice and of `--art-source` - and it only means anything about the chain this
    pass builds itself: a caller that hands a chain in has already decided the question. The mode is said
    out loud on the way in, because a folder that took forty minutes to do nothing is a folder a person
    wants to know which storefront they are looking at afterwards.

    `fetch`, `sleep` and `clock` go the same way, and only as far as the chain this pass builds: they are
    `default_chain`'s own three seams, held here so that the whole of a pass - the waiting through a
    limit included, which is otherwise three minutes of a test suite's wall clock - is walkable against a
    table of answers. A caller that hands a chain in has already wired its own.
    """
    folder = Path(folder)
    if say is None:
        say = print
    source_mode = normalize_art_source(source_mode)
    if chain is None:
        # The voice this chain's waiting is said in is this pass's voice, because it is this pass that is
        # standing in front of a folder while a storefront sits out a limit.
        chain = default_chain(source_mode, fetch=fetch, sleep=sleep, clock=clock, notice=say)
    if cache is None:
        cache = ArtworkCache()
    # The one line that says which storefronts this pass will knock on, before the first file asks. Said
    # even when a chain was handed in, because the caller named the mode and the person reading the
    # console is the same person who chose it in Settings.
    say("Album art: %s" % art_source_words(source_mode))

    counts = dict((key, 0) for key in ART_COUNT_KEYS)
    try:
        listed = sorted(folder.iterdir())
    except OSError as problem:
        say("%sCould not read the folder: %s%s" % (Colors.RED, problem, Colors.END))
        return counts

    candidates = []
    for path in listed:
        if not path.is_file():
            continue
        suffix = path.suffix.lower()
        if suffix in TAGGABLE_EXTENSIONS:
            candidates.append(path)
        elif suffix in AUDIO_EXTENSIONS:
            # Said out loud rather than left out of the counts: a folder of .wav and .wma is a folder
            # where nothing happened, and silence about it reads as a pass that found nothing to do.
            counts["untaggable"] += 1

    asked = {}        # one recording, one ask: two copies of a file is one lookup, not two

    def put(path, art, where):
        """Write the picture and count whichever way it went. A file this pass could not open is said
        about, because the person standing in front of the folder is the only one who can do anything."""
        done, why = write_art(path, art)
        if done:
            counts["added"] += 1
            say("  %s%s%s  cover from %s (%s)"
                % (Colors.GREEN, path.name, Colors.END, where, _words_for_bytes(len(art.data))))
            return True
        counts["failed"] += 1
        say("  %s%s: %s%s" % (Colors.RED, path.name, why, Colors.END))
        return False

    for path in candidates:
        # The cheap question first, and the whole rule behind it: a file that carries a picture is that
        # person's file, in the format they chose, and this pass has no business opening it.
        already = read_art(path)
        if already is not None:
            counts["had_it"] += 1
            continue

        artist, title = names_for(path)
        query = ArtworkQuery(artist, title)
        if not query.is_askable:
            counts["no_title"] += 1
            continue
        key = cover_key(artist, title, path.name)
        dedupe = key or (query.artist.lower(), query.title.lower())
        if dedupe in asked:
            # The second file of one recording: same answer, one ask, and the same bytes written in.
            # Checked before the cache on purpose - an answer this same run fetched a moment ago is not
            # a cover "from the cache", and saying it was would be a summary line that lies about what
            # the run did on the machine it ran on.
            outcome, known = asked[dedupe]
            if outcome == OUTCOME_FOUND and known is not None:
                put(path, known, "the same ask")
            elif outcome == OUTCOME_NONE:
                counts["not_found"] += 1
            elif outcome == OUTCOME_NOT_ASKABLE:
                counts["no_title"] += 1
            elif outcome == OUTCOME_RATE_LIMITED:
                counts["rate_limited"] += 1
            else:
                counts["failed"] += 1
            continue
        remembered = cache.state(key)
        if remembered == OUTCOME_NONE:
            # This machine asked once already and was told no. Asking a service again what the last run
            # was told is the whole reason an index exists.
            counts["not_found"] += 1
            continue
        if remembered == OUTCOME_FOUND:
            kept = cache.image(key)
            if kept is not None:
                asked[dedupe] = (OUTCOME_FOUND, kept)
                counts["from_cache"] += 1
                put(path, kept, "the cache")
                continue

        try:
            data = chain.cover_for(query)
            outcome = getattr(chain, "outcome", OUTCOME_NONE)
        except Exception as problem:
            data, outcome = None, OUTCOME_ERROR
            trace.note("art: the lookup for %s threw %s: %s"
                       % (path.name, type(problem).__name__, problem))
        report = getattr(chain, "report", "")
        # Whether a storefront actually refused to answer is a different sentence from a storefront that
        # looked and had nothing, and the cache, the counts and the next run all read the difference.
        # `chain.limited` is how a real chain says this lookup was shortened by a limit; an outcome of
        # `OUTCOME_RATE_LIMITED` is that same sentence from a chain that answers the way the phone's does.
        limited = outcome == OUTCOME_RATE_LIMITED or bool(getattr(chain, "limited", False))

        if outcome == OUTCOME_FOUND:
            prepared, why = prepare_image(data)
            if prepared is None:
                # A service pointed at a picture and handed over something that is not one. That is a
                # failure to report, and it is not remembered as "this recording has no cover".
                asked[dedupe] = (OUTCOME_ERROR, None)
                counts["failed"] += 1
                say("  %s%s: the cover served was not a picture (%s)%s"
                    % (Colors.RED, path.name, why, Colors.END))
                continue
            if key:
                cache.remember_found(key, prepared, query)
            asked[dedupe] = (OUTCOME_FOUND, prepared)
            put(path, prepared, report or "the web")
        elif outcome == OUTCOME_NOT_ASKABLE:
            asked[dedupe] = (OUTCOME_NOT_ASKABLE, None)
            counts["no_title"] += 1
        elif outcome == OUTCOME_ERROR:
            asked[dedupe] = (OUTCOME_ERROR, None)
            counts["failed"] += 1
            say("  %s%s: no answer from the web%s" % (Colors.YELLOW, path.name, Colors.END))
        elif limited:
            # A storefront refused to answer at all. The recording is skipped, its file is left exactly as
            # it was, and nothing is written down about it - and then the pass walks on to the next file,
            # which is the whole of the difference from the rule this one replaces: a service having a bad
            # afternoon used to be the end of the folder.
            asked[dedupe] = (OUTCOME_RATE_LIMITED, None)
            counts["rate_limited"] += 1
            if counts["rate_limited"] == 1:
                # Said once and not once per file, because a folder of files nobody will answer for is one
                # sentence and not four hundred - and its wording is the promise the chain then keeps, which
                # is why it is read off the chain and not out of the constant: an `auto` folder sits the
                # storefront out for `ART_SOURCE_RETRY_TRACKS` tracks, and an `apple`-only folder waits the
                # limit out in front of this file first and only then sits it out.
                retry_note = getattr(chain, "retry_words", "") or \
                    ("that service is set aside and asked again in %d tracks" % ART_SOURCE_RETRY_TRACKS)
                say("  %sA music service is at its limit (%s) - this file is skipped, and %s.%s"
                    % (Colors.YELLOW, report or "no answer", retry_note, Colors.END))
        else:
            # Both storefronts were asked and neither had a picture of this recording. That is an answer
            # and not a shrug, so it is written down: neither this file nor another copy of the same
            # recording is asked about again, this run, next run, or on the next machine it syncs to.
            if key:
                cache.remember_none(key, query)
            asked[dedupe] = (OUTCOME_NONE, None)
            counts["not_found"] += 1
    return counts


def art_summary_line(counts):
    """The session summary's one line about this pass, in the same style as the lines above it - and
    only the parts of it that happened. Counts that hide work are how a silent failure stays silent."""
    parts = []
    if counts.get("added"):
        line = "%d added" % counts["added"]
        if counts.get("from_cache"):
            line += " (%d from cache)" % counts["from_cache"]
        parts.append(line)
    if counts.get("had_it"):
        parts.append("%d already had it" % counts["had_it"])
    if counts.get("not_found"):
        parts.append("%d not found" % counts["not_found"])
    if counts.get("rate_limited"):
        parts.append("%d skipped while a music service was at its limit" % counts["rate_limited"])
    if counts.get("failed"):
        parts.append("%d failed" % counts["failed"])
    if counts.get("no_title"):
        parts.append("%d no title to search" % counts["no_title"])
    if counts.get("untaggable"):
        parts.append("%d file(s) of a kind that has nowhere for a picture" % counts["untaggable"])
    return "Album art: " + (", ".join(parts) if parts else "nothing to do")
