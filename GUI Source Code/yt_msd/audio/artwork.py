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
phone. The phone app has asked these same services since 4.0.15 (`Artwork.kt`, `CoverCache.kt`,
`MusicBrainz.kt`): Apple, then Deezer, then MusicBrainz, keyed by artist and title, and every answer
put through `ArtworkGate` first. The gate is not decoration. A storefront answers the words it was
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
                              ART_JPEG_QUALITY, ART_MAX_BODY_BYTES, ART_MAX_PIXELS,
                              ART_MAX_REDIRECTS, ART_MUSICBRAINZ_PACING_SECONDS, ART_NAME_LIMIT,
                              ART_PACING_SECONDS, ART_PICTURE_SIZE, ART_RATE_LIMIT_CODES,
                              ART_READ_SECONDS, ART_RECORDING_TRIES, ART_RELEASE_TRIES,
                              ART_SEARCH_LIMIT, ART_USER_AGENT, AUDIO_EXTENSIONS,
                              TAGGABLE_EXTENSIONS)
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
            return _write_id3_picture(filepath, art)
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

    A file with no artist is matched on its title alone, the way MusicBrainz has always been asked
    about such a file: the search's own ranking is the only opinion about who sang it that remains.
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
    """The words a cover is searched for by: the two names in one phrase, the same shape sent to
    every service, because these searches tokenize `Adele - Rolling in the Deep` into the artist and
    the song without being told which is which, and one URL shape is one to keep correct instead of
    three."""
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

    Redirects are not followed here: the Cover Art Archive's are walked by hand in
    `MusicBrainzSource._bytes`, so the https-to-http hop the Archive answers with is seen rather than
    swallowed. An answer over `ART_MAX_BODY_BYTES` is read no further than the limit says.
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
    """The asking: pacing, one service's own clock, and the outcome of the last lookup.

    Shared by the three services. The gap is measured between asks of *this service*, from when it was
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
        self._rate_limited = False


class _SearchSource(_WebAsker):
    """One ask of one storefront, and the picture of the answer that agrees with the recording.

    Two asks at most: the search, and the artwork address the search itself handed back. Every answer
    that is not a picture leaves None, and None is the next service being asked: nothing to say about a
    storefront that has no such recording, and nothing to retry.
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
    folder means Japanese pressings, soundtracks, and the rest of what a US storefront never listed."""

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


MUSICBRAINZ_HOST = "https://musicbrainz.org/ws/2"
COVER_ART_HOST = "https://coverartarchive.org"
COVER_ART_SIZE = 250      # the Archive's own 250 px: a cover, not the 1200 px picture for a desktop


def musicbrainz_query(query):
    """The search's own words: the names the file carries, quoted, on the fields that carry them. The
    artist clause is left out when the file carries no artist - `recording:"Yesterday"` alone is a
    search MusicBrainz answers, and an empty `artist:""` is a clause that matches nothing."""
    parts = []
    if query.artist.strip():
        parts.append('artist:"%s"' % query.artist.strip())
    parts.append('recording:"%s"' % query.title.strip())
    return " ".join(parts)


def recordings_of(search_json):
    """The recordings a search answered with, in the order it ranked them."""
    return [str(row.get("id")) for row in objects_of(search_json, "recordings") if row.get("id")]


def release_ids_of(lookup_json):
    """The releases a recording lookup names. A lookup answers with `releases` as an object carrying a
    `release` array and a search answers with `releases` as the array itself, and both are read because
    both are answers this code asks for."""
    try:
        listed = json.loads(lookup_json).get("releases")
    except Exception:
        return []
    if isinstance(listed, dict):
        listed = listed.get("release")
    if not isinstance(listed, list):
        return []
    return [str(row.get("id")) for row in listed if isinstance(row, dict) and row.get("id")]


def front_thumb_of(covers_json):
    """The 250 px picture of the front image in a Cover Art Archive listing. The Archive marks its
    front picture with `front: true` and its types with `Front`; a listing with neither marking is a
    listing whose first picture is the only picture it has, and is used as the front - the way a person
    with one cover for an album means that cover to be the front of it."""
    try:
        images = json.loads(covers_json).get("images")
    except Exception:
        return None
    if not isinstance(images, list):
        return None
    listed = [item for item in images if isinstance(item, dict)]
    front = next((item for item in listed if item.get("front")), None)
    if front is None:
        front = next((item for item in listed if "Front" in (item.get("types") or [])), None)
    if front is None:
        front = listed[0] if listed else None
    if front is None:
        return None
    thumbs = front.get("thumbnails") if isinstance(front.get("thumbnails"), dict) else {}
    for key in ("250", "small"):      # `small` is the Archive's old name for the same 250 px picture
        claimed = str(thumbs.get(key) or "")
        if claimed.strip():
            return claimed
    return str(front.get("image") or "") or None


class MusicBrainzSource(_WebAsker):
    """MusicBrainz and the Cover Art Archive, asked last: which recording is this artist's this title,
    which releases is it on, and the front picture of one of them.

    Four asks at least and ten at most, of a community database that paces its callers at one a second
    and answers a caller over the limit with 503 - which is why it comes after two storefronts that
    answer in one ask, and why its pacing is the service's own number rather than the storefronts'. It
    stays in the chain because it is the only one of the three with the art of the releases no
    storefront ever sold.
    """

    name = "musicbrainz"

    def cover_for(self, query):
        self._start()
        if not query.is_askable:
            self.outcome = OUTCOME_NOT_ASKABLE
            return None
        search = self._text("%s/recording/?fmt=json&limit=%d&query=%s" % (
            MUSICBRAINZ_HOST, ART_RECORDING_TRIES,
            urllib.parse.quote(musicbrainz_query(query))))
        if search is None:
            return self._finished()
        for recording_id in recordings_of(search)[:ART_RECORDING_TRIES]:
            if self._rate_limited:
                return self._finished()
            lookup = self._text("%s/recording/%s?fmt=json&inc=releases"
                                % (MUSICBRAINZ_HOST, urllib.parse.quote(recording_id)))
            if lookup is None:
                continue
            for release in release_ids_of(lookup)[:ART_RELEASE_TRIES]:
                if self._rate_limited:
                    return self._finished()
                # The front endpoint answers with a redirect, which _bytes walks. A release with no
                # front picture answers 404, and the Archive's own listing says what it has instead.
                direct = self._bytes("%s/release/%s/front-%d"
                                     % (COVER_ART_HOST, release, COVER_ART_SIZE))
                if direct:
                    self.outcome = OUTCOME_FOUND
                    return direct
                listing = self._text("%s/release/%s" % (COVER_ART_HOST, release))
                if listing is None:
                    continue
                picture = front_thumb_of(listing)
                if not picture:
                    continue
                kept = self._bytes(picture)
                if kept:
                    self.outcome = OUTCOME_FOUND
                    return kept
        return self._finished()

    def _text(self, url):
        answer = self._bytes(url)
        return answer.decode("utf-8", "replace") if answer else None

    def _bytes(self, url):
        """The bytes at an address, redirects walked by hand. The Cover Art Archive answers from https
        with a redirect to an http address at archive.org and a connection will not cross that scheme
        on its own, which leaves a caller holding a 307 and no picture. `ART_MAX_REDIRECTS` is the
        guard against an answer that keeps pointing: a person's internet connection is not a maze."""
        at = url
        for _ in range(ART_MAX_REDIRECTS + 1):
            answer = self._ask(at)
            if answer is None:
                return None
            if 300 <= answer.code < 400:
                if not answer.location:
                    return None
                # A `Location` is often a bare path, so it is read against the address that answered it.
                at = urllib.parse.urljoin(at, answer.location)
                continue
            if answer.code in ART_RATE_LIMIT_CODES:
                return None
            return answer.body if answer.code == 200 else None
        return None


class ChainOfSources:
    """Several services, asked in order, stopped by the first one that agrees it has the picture.

    The order is the order of the answer and not of the paperwork: the storefronts first, because each
    answers in one ask and their catalogues are the ones a person's files were bought from; MusicBrainz
    and the Cover Art Archive last, because they are four asks paced a second apart of a community
    database - and still worth asking, because they are the ones with the art of the releases no
    storefront ever sold.

    A service that throws is asked no more of than a service that answers with nothing, and the next one
    is asked regardless - this is a renamer and not a monitoring service. What it keeps for the summary
    line is `report`: a file with no cover is three services that each had their own reason, and "not
    found" written over all three of them is the sentence that tells a person nothing they could not see.
    """

    def __init__(self, sources):
        self.sources = list(sources)
        self.outcome = OUTCOME_NONE
        self.matched = None
        self.report = ""

    def cover_for(self, query):
        said = []
        limited = False
        for source in self.sources:
            label = getattr(source, "name", "") or "source"
            fell = ""
            try:
                data = source.cover_for(query)
            except Exception as problem:
                fell = ":%s" % type(problem).__name__.lower()
                data = None
            how = OUTCOME_FOUND if data else getattr(source, "outcome", OUTCOME_NONE)
            said.append("%s=%s%s" % (label, how, fell))
            if how == OUTCOME_RATE_LIMITED:
                limited = True
            if how == OUTCOME_FOUND:
                self.outcome = OUTCOME_FOUND
                self.matched = getattr(source, "matched", None)
                self.report = " ".join(said)
                return data
        self.outcome = OUTCOME_RATE_LIMITED if limited else OUTCOME_NONE
        self.matched = None
        self.report = " ".join(said)
        return None


def default_chain(fetch=None, sleep=time.sleep, clock=time.monotonic):
    """The services this program asks, in the order it asks them: the phone's chain
    (`CoverSources.phoneSources()`), in the desktop's own pacing numbers.

    Built once per run and kept, because the gap each service is kept to is measured across the
    recordings a pass walks, and a chain built afresh for every file is a chain that has forgotten how
    recently it last asked."""
    return ChainOfSources([
        AppleSource(fetch=fetch, sleep=sleep, clock=clock),
        DeezerSource(fetch=fetch, sleep=sleep, clock=clock),
        MusicBrainzSource(fetch=fetch, sleep=sleep, clock=clock),
    ])


# ==========================================================================================
# WHAT SIZE, AND WHAT FORMAT
# ==========================================================================================
# A picture bigger than it is ever drawn is a library that grows for no reason. Apple answers at 600 px
# already, Deezer at 500, the Cover Art Archive at 250 - so a fetched cover almost always goes in as it
# arrived, and only a full-size Archive image or something a person dropped in by hand is ever rescaled.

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
# pass asks once per recording, never opens a file that already has a picture, stops the whole folder the
# moment a service says it is at its limit, and writes nothing down about a recording it did not really
# ask about.

# What a lookup can end as, beyond the phone's four: a service that threw is its own answer, because a
# folder where the network died halfway through is not a folder whose remaining recordings have no cover.
OUTCOME_ERROR = "error"

ART_COUNT_KEYS = ("added", "from_cache", "had_it", "not_found", "failed", "no_title",
                  "not_asked", "untaggable", "rate_limited")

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


def run_art_pass(folder, chain=None, cache=None, say=None):
    """Every file in `folder` that has no picture, given one - and the counts that say what happened.

    `chain` is anything with `cover_for(query)` and an `outcome` (see `default_chain`; a probe stands a
    table of answers behind the same shape, so the whole pass is walkable without a connection). `cache`
    is an `ArtworkCache`, or None to keep nothing. `say` is where a line goes. Nothing here raises: a
    pass that dies on file 90 of 120 has taught a person nothing about the other 30.
    """
    folder = Path(folder)
    if say is None:
        say = print
    if chain is None:
        chain = default_chain()
    if cache is None:
        cache = ArtworkCache()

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

    stopped = False
    for path in candidates:
        # The cheap question first, and the whole rule behind it: a file that carries a picture is that
        # person's file, in the format they chose, and this pass has no business opening it.
        already = read_art(path)
        if already is not None:
            counts["had_it"] += 1
            continue
        if stopped:
            counts["not_asked"] += 1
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
        elif outcome == OUTCOME_RATE_LIMITED:
            # The first service-level failure stops the folder rather than waiting out 450 more
            # timeouts, and nothing about the recordings left unasked is remembered.
            asked[dedupe] = (OUTCOME_RATE_LIMITED, None)
            counts["rate_limited"] += 1
            counts["not_asked"] += 1
            stopped = True
            say("  %sA music service is at its limit (%s) - stopping here, so it is not asked again.%s"
                % (Colors.YELLOW, report or "no answer", Colors.END))
        elif outcome == OUTCOME_NOT_ASKABLE:
            asked[dedupe] = (OUTCOME_NOT_ASKABLE, None)
            counts["no_title"] += 1
        elif outcome == OUTCOME_ERROR:
            asked[dedupe] = (OUTCOME_ERROR, None)
            counts["failed"] += 1
            say("  %s%s: no answer from the web%s" % (Colors.YELLOW, path.name, Colors.END))
        else:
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
    if counts.get("failed"):
        parts.append("%d failed" % counts["failed"])
    if counts.get("no_title"):
        parts.append("%d no title to search" % counts["no_title"])
    if counts.get("not_asked"):
        parts.append("%d not looked up%s" % (
            counts["not_asked"], " (a service stopped answering)" if counts.get("rate_limited") else ""))
    if counts.get("untaggable"):
        parts.append("%d file(s) of a kind that has nowhere for a picture" % counts["untaggable"])
    return "Album art: " + (", ".join(parts) if parts else "nothing to do")
