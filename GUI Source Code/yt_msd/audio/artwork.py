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
refusal, so that case waits the limit out in front of the file instead: `ART_LIMIT_POLL_SECONDS` first,
longer every time, for `ART_LIMIT_WAIT_SECONDS` about one recording. When even that is spent the file is not
given up on: the pass keeps quiet `ART_LIMIT_REST_SECONDS` - a gap longer than any single wait in the ladder,
and the one shape of gap measured to lift a throttle - and asks the same file again from the top of the
chain, until the storefront says something about the recording. A refusal has never once been a reason to
leave a file bare. The one thing that ends it is `ART_LIMIT_MAX_ROUNDS` whole goes at that file, and what
ends is the run, said out loud: the covers fetched are in the files, nothing is written down about the rest,
and the next run starts again from the first file that is still bare. `auto` is both doors and keeps the rule
it has always had - the refused storefront is set aside and polled every ten tracks while the standing one
keeps answering for the folder. `auto` is both doors, and is what everything that has ever built a chain
has asked for.

`apple-first` is the fourth setting, and the one that keeps both doors open while asking only one of
them the question that decides. Apple is asked first and waited out exactly as `apple` waits; Deezer is
then asked about the recordings Apple has actually looked for and does not have, and about nothing
else. That is a narrower thing than it sounds, because it means the chain has to tell "Apple has no
picture of this" apart from "Apple is not answering me about this" - and an answer that is not about
the recording is where the two used to be the same number. `ART_ANSWER_CODES` is that line: a 200 whose
body is the JSON a search was asked for, or a 404, is a sentence about the recording; a 500, a 502, a
redirect onto a block page, and a 200 that is HTML, are all sentences about the service. They are said
as `OUTCOME_ERROR` - no cache entry, the file left exactly as it was, the next run asking again - and
they never open the door to the second storefront. A storefront that says it is at its limit sits in the
same camp (`ART_RATE_LIMIT_CODES`, where the 403 Apple's CDN throttles with lives beside the 429), and
under `apple-first` it is waited out rather than answered with Deezer's picture of somebody else's song.

What the cache keeps is a picture and nothing else. A recording the storefronts have no picture of is
written down nowhere, because "neither catalogue had this in November" is a sentence about November and
not about the recording: a single is released in the spring, Deezer fills out a catalogue, a person
retags the file so the ask finally matches. A run that remembered the refusal walks past that file for
the rest of its life, which is the one way for a cover that does exist to stay missing forever. A folder
still asks about one recording once and not twice - the run is where the repeating stops.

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

The second thing this module puts into a file is an album name, and it puts it in exactly one situation:
a file this pass has just written a cover into, that names no album of its own, from a storefront answer
that had named one in the same bytes the cover arrived in. A file that already names an album is not
touched - the name in it may be his own, and the name over here is a storefront's guess about which
record a recording was released on, which is a good cover and a poor opinion about his library. That
last half is the reason there is a Settings box for it (`album_art_names`, and `--art-names=off` at a
terminal): a storefront's guess is a sloppy album name about as often as it is a right one - `21 (Deluxe
Edition)`, the soundtrack rather than the song, a single credited to the album it was promoted off. Off,
this pass writes pictures and touches no tag at all. The name the storefront gave is still kept in the
cover cache, because it arrived in the bytes this program already paid for - so a box ticked back on names
the covers it writes out of an answer this machine already has, at no extra ask. (A file that already
carries a cover is never opened, so whatever tag is in it stays exactly as it is.)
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

from yt_msd.audio.folders import audio_files
from yt_msd.audio.tags import read_album_tag, read_metadata_tags, write_album_tag
from yt_msd.constants import (ART_ANSWER_CODES, ART_CACHE_FOLDER, ART_CACHE_INDEX,
                              ART_CACHE_KEY_HEX_DIGITS, ART_CACHE_SUFFIX, ART_CONNECT_SECONDS,
                              ART_HOME_FOLDER, ART_JPEG_QUALITY, ART_LIMIT_COOL_OFF_SECONDS,
                              ART_LIMIT_GROWTH, ART_LIMIT_MAX_ROUNDS, ART_LIMIT_MIN_SECONDS,
                              ART_LIMIT_POLL_SECONDS, ART_LIMIT_REST_SECONDS, ART_LIMIT_WAIT_SECONDS,
                              ART_MAX_BODY_BYTES, ART_MAX_PIXELS, ART_NAME_LIMIT,
                              ART_PACING_SECONDS, ART_PICTURE_SIZE,
                              ART_RATE_LIMIT_CODES, ART_READ_SECONDS, ART_SEARCH_LIMIT,
                              ART_SOURCE_APPLE_FIRST, ART_SOURCE_AUTO, ART_SOURCE_RETRY_TRACKS,
                              ART_SOURCES, ART_USER_AGENT, AUDIO_EXTENSIONS, TAGGABLE_EXTENSIONS,
                              art_source_words, normalize_art_source)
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
    """One service's answer about a recording: the two names it matched, where the picture is, and the
    album that picture belongs to.

    The album is here because the search answer already named it. Apple's `/search` row carries
    `collectionName` and Deezer's carries `album.title` beside the cover address, so the name arrives in
    the bytes this program is fetching anyway - asking for it costs nothing, and a cover whose album was
    never recorded is the only part of the answer this program used to throw away.
    """

    def __init__(self, artist="", title="", picture_url="", album=""):
        self.artist = str(artist or "")
        self.title = str(title or "")
        self.picture_url = str(picture_url or "")
        self.album = str(album or "")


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
    """One answer from the web: the code, the bytes it carried, the address an answer that points
    elsewhere points at, and - when the answer said "come back later" - how many seconds later.

    Kept in this shape so the whole chain can be walked with no connection in it - the code the Cover
    Art Archive answers its front address with, the scheme change it answers with, and the code that
    says "ask again later" are all read out of here, which is what lets a probe stand a web behind a
    cover lookup instead of failing when a service is down.

    `retry_after` is what the service itself asked for, in seconds, or None when it did not say. It is
    worth reading because it is the only number in the whole exchange that comes from the server's own
    idea of when it will be able to answer, rather than from a guess made on this machine."""

    def __init__(self, code, body=None, location=None, retry_after=None):
        self.code = int(code)
        self.body = body
        self.location = location
        self.retry_after = retry_after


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


def _retry_after_of(response):
    """How many seconds the service said to wait, or None when it did not say a number.

    `Retry-After` is the only number in a rate limit that the service itself chose, and it is allowed
    to be either a number of seconds or a date - the date form is not worth reading off a search
    address, and a value that is not a number, or is a silly one, is answered the way a missing one
    is: by falling back to what this program would have waited anyway."""
    try:
        words = response.headers.get("Retry-After")
        if words is None:
            return None
        seconds = float(str(words).strip())
    except Exception:
        return None
    if seconds != seconds or seconds <= 0 or seconds > 3600:
        return None
    return seconds


def _answer_of(response, read_body=True):
    """The code, the bytes, the Location and any stated wait of whatever urllib handed back."""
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
    return CoverAnswer(code, body, location, _retry_after_of(response))


def _looks_like_answer_body(body):
    """Whether the bytes a search came back with are the shape of answer a search was asked for.

    A throttled storefront does not always have the grace to say so in the code: a CDN standing in
    front of one answers a folder that has asked too fast with a block page at 200. Read that page as
    "I looked, and I have nothing for that" and a file that was never really asked about is counted,
    named in red and printed in the summary as a recording no store has a picture of - and under
    `apple-first` it is the one sentence that opens the door behind this storefront, so a block page
    answers for the whole folder. So the shape is checked before the answer is believed. An empty body
    is left to the ordinary path, which has always counted it as a storefront with nothing to say."""
    if not body:
        return True
    return body[:64].lstrip()[:1] in (b"{", b"[")


def answered_about_recording(answer):
    """Whether this answer is a sentence about the recording that was asked about, or only about the
    service that was asked.

    `ART_ANSWER_CODES` is the line, with one more demand on the 200: its body has to be a search
    answer. A 500, a 502, a redirect landed on, an HTML page served as JSON and an answer that never
    came at all are all sentences about the service. That difference is what decides whether a file is
    skipped forever or asked again next run - and, under the `apple-first` setting, whether the second
    storefront is allowed to be asked about it at all."""
    if answer is None or int(answer.code) not in ART_ANSWER_CODES:
        return False
    return answer.code != 200 or _looks_like_answer_body(getattr(answer, "body", None))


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
        # What the last refusal asked to be waited out, in seconds, or None when it said nothing. Read by
        # the chain when it decides how long to be quiet for - see `ChainOfSources._proposed_wait`.
        self.retry_seconds = None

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
            self.retry_seconds = getattr(answer, "retry_after", None)
        return answer

    def _finished(self, answer=None):
        """The end of a lookup with no picture in it, in whichever of the three sentences the service
        actually said. A service at its limit says so; a cover that is not there is quiet; and an
        answer that was about the service rather than about the recording - a 500, a redirect onto a
        block page, a 200 that is not the JSON a search was asked for, or no answer at all - is neither
        of those two, so it is kept as no answer: nothing written into the cache, the file left exactly
        as it was, and the next run asking the question again. `answer` is the answer this lookup ended
        on, and leaving it out means nothing answered it."""
        if self._rate_limited:
            self.outcome = OUTCOME_RATE_LIMITED
        elif not answered_about_recording(answer):
            self.unanswered = True
            self.outcome = OUTCOME_ERROR
        else:
            self.outcome = OUTCOME_NONE
        return None

    def _start(self):
        self.outcome = OUTCOME_NONE
        self.matched = None
        self.unanswered = False
        self._rate_limited = False
        self.retry_seconds = None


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
        if search is None:
            return self._finished()
        if search.code != 200:
            # Not the answer a search gives. `_finished` reads which of the three it is out of the
            # codes: a limit to be waited out, or a sentence about the service and not the recording.
            return self._finished(search)
        if not _looks_like_answer_body(search.body):
            # 200 of something that is not a search answer - a block page or a login page served as if
            # it were JSON. That is a service talking about itself, so it is said as "no answer from
            # the web" and never written down as a recording with no cover.
            return self._finished(search)
        hit = best_for(query, self.hits_of((search.body or b"").decode("utf-8", "replace")))
        if hit is None:
            # The one answer that really does mean "I have looked, and I have nothing for that" - and
            # the only one that lets a storefront held back behind this one be asked about it.
            return self._finished(search)
        picture = self._ask(self.picture_url_of(hit))
        data = picture.body if picture is not None and picture.code == 200 else None
        if not data:
            # The recording was found and its picture was not. A 404 off the picture address is that
            # storefront's own "no"; anything else it answers with is about the CDN, and is not a
            # reason to tell the next run that this recording has no cover.
            return self._finished(picture)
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
                                       apple_picture_url(served), row.get("collectionName")))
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
                hits.append(ArtworkHit(artist.get("name"), row.get("title"), picture,
                                       album.get("title")))
        return hits


class StorefrontAtItsLimitError(RuntimeError):
    """A recording was refused, rested for and refused again, as many times as the chain is allowed to try.

    Raised by `ChainOfSources.cover_for` and caught by the album-art pass, which says it out loud and ends
    the run there. It is deliberately not a way of giving one file up - the file it is raised about is
    counted as unanswered, nothing is written about it to the cache, and every file behind it in the folder
    is left exactly as it was, because a storefront that has refused the same recording through a whole run
    of ladders and rests is not going to answer about the three hundred behind it either. The covers this
    run already fetched are in the files, and the next run starts again from the first one that is still
    bare. The person watching can also end it sooner: a Ctrl-C lands in the renamer's own handler, which
    says so and exits with the covers it had got to already written.
    """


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
    replied is not two storefronts that have never heard of the song. Which of those two the recording was
    is what its own line says, whether the storefront held back for a real `no` is allowed to be asked at
    all, and which of the two numbers in the summary it is counted into.

    Set-aside is only the right answer while there is somebody else to hand the track to, so a chain built
    out of one storefront - `default_chain(source_mode="apple")`, or `"deezer"`, the two Settings choices
    that name a single provider - answers a limit differently, under `waits_for_limit`. There is no second
    door to knock on, so the chain waits - first what the storefront asked for if it said, and longer each
    time it is refused, for `wait_seconds` - asks the same recording again, and says each wait out loud in
    seconds as it takes it. That stretch of waiting is one round, and for a chain that waits a round that
    ends uncovered and refused is not the end of the file: the chain goes quiet for `rest_seconds` - longer
    than any wait it has just taken - comes back with every storefront in the chain asked again and every
    ladder back at its first rung, and works through the whole of it until the storefront answers something.
    `max_rounds` is where that stops, and what it stops is the run and not the file: the file is counted as
    unanswered, nothing about it is written down, every file behind it is left as it was, and
    `StorefrontAtItsLimitError` is the sentence the pass says on its way out. `rest_seconds=0` is the seam
    that turns the resting off, which leaves the older shape - one round, then the set-aside rule above - for
    a caller that wants a file given up on rather than waited for, and for a check that means to look at a
    single round without sitting through a second one.

    What it keeps for the summary line is `report`: a file with no cover is two storefronts that each had
    their own reason, and "not found" written over both of them is the sentence that tells a person nothing
    they could not see.

    `miss_only` is the third shape a chain can take, and it is `apple-first`: a storefront that is asked
    about one kind of recording only - the kind an earlier storefront was asked about, answered, and said
    it has nothing for. A limit, a refusal, a body that was not an answer and a storefront still sitting
    out its interval are none of them "it does not have it", so the held-back storefront is not asked about
    those either and says so in the report as `deezer=held`. It is a rule about what a storefront's silence
    means, and not about which door is open: the same two storefronts are in the chain, and which of them
    may be asked is decided by what the first one said.
    """

    def __init__(self, sources, retry_tracks=ART_SOURCE_RETRY_TRACKS,
                 poll_seconds=ART_LIMIT_POLL_SECONDS, wait_seconds=ART_LIMIT_WAIT_SECONDS,
                 rest_seconds=ART_LIMIT_REST_SECONDS, max_rounds=ART_LIMIT_MAX_ROUNDS,
                 sleep=time.sleep, waits_for_limit=None, miss_only=(), notice=None):
        self.sources = list(sources)
        self.retry_tracks = max(1, int(retry_tracks))
        self.poll_seconds = float(poll_seconds)
        self.wait_seconds = float(wait_seconds)
        # How long the chain goes quiet for when a whole round of waiting about one recording has come to
        # nothing and the recording is still uncovered. `0` is the seam that gives the file up instead of
        # resting for it, which is what a check that means to look at one round and nothing else asks for.
        self.rest_seconds = float(rest_seconds)
        # How many whole goes at one recording are spent before the chain ends the run instead of giving the
        # file up - `StorefrontAtItsLimitError`. Only a chain that waits ever rests, so only a chain that
        # waits can need it, and `0` is the one that waits forever and leaves the decision to the person
        # standing in front of the console.
        self.max_rounds = int(max_rounds)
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
        # Which of these storefronts may be asked only after an earlier one has looked for the recording
        # and said it has nothing for it - `apple-first`'s Deezer. Kept as names, and only names that are
        # actually in this chain: and dropped outright from a chain with one door, because a storefront
        # held back behind nobody is a storefront that is never asked anything, and a chain built by hand
        # out of a single source has never meant that.
        self.miss_only = (set(miss_only)
                          & set(getattr(source, "name", "") for source in self.sources))
        if len(self.sources) < 2:
            self.miss_only = set()
        self.outcome = OUTCOME_NONE
        self.matched = None
        self.report = ""
        self.limited = False
        self.retired = []
        self.waiting = {}
        # How long this chain is currently making itself quiet for, per storefront: the wait it took last
        # about a limit, so the next wait can be longer than it. Emptied the moment the storefront answers
        # anything, because a limit that has passed does not need its patience remembered.
        self.cool_off = {}
        # What the lookup in hand has cost in waiting, and how many of its asks were re-asks of a
        # storefront that had already refused it. Both are kept on the chain so a check can see the
        # polling without a clock or a network, the same reason `retired` and `waiting` are on it.
        self.waited = 0.0
        self.reasks = 0
        # And what the recording has cost all together: every round's waiting, every rest between the
        # rounds, and how many rounds it has taken. `waited` is the round, because a round is what the
        # ceiling spends; these two are what the file's own line says when it is done with.
        self.total_waited = 0.0
        self.attempts = 0

    @property
    def retry_words(self):
        """What this chain does next about a storefront that refused, in the words the pass repeats
        back. The provider settings answer that differently, because sitting a storefront out is
        only cheap while another one is standing and is willing to be asked: the pass says the sentence
        its own chain keeps, rather than one it was handed from outside."""
        if self.waits_for_limit:
            words = ("that storefront is waited out - kept quiet %d s, then %d s, then longer, up to %d "
                     "minutes of waiting in front of this file - and if it is still not answering, %d "
                     "minutes more of quiet and the same file asked again from the top of the chain, until "
                     "it answers"
                     % (int(self.poll_seconds), int(ART_LIMIT_COOL_OFF_SECONDS),
                        int(self.wait_seconds // 60), int(self.rest_seconds // 60)))
            if self.max_rounds:
                words += (", and up to %d goes at one file before this run says so out loud and stops"
                          % self.max_rounds)
        else:
            words = "that service is set aside and asked again in %d tracks" % self.retry_tracks
        if self.miss_only:
            # `apple-first`: the storefront behind this one answers a "no" and not a "not now", so
            # sitting this one out does not hand the folder to it the way it does under `auto` - and a
            # person watching the console should not be left to wonder why nothing is being fetched.
            words += (", and %s is held back rather than asked in its place"
                      % " and ".join(sorted(self.miss_only)))
        return words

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

    def _proposed_wait(self, label, source):
        """How long the next quiet period in front of this storefront should be.

        The first is what the storefront itself asked for, read off its `Retry-After` and kept between
        `ART_LIMIT_MIN_SECONDS` and this file's ceiling, or `ART_LIMIT_POLL_SECONDS` when it said nothing
        - Apple's search answers a folder that has asked too fast with both kinds, a 429 naming two to six
        seconds and a 403 off its CDN naming nothing at all. Every wait after the first is
        `ART_LIMIT_GROWTH` times the one before it and never less than `ART_LIMIT_COOL_OFF_SECONDS`.

        The growing is not a courtesy, it is the faster answer, and it is measured rather than assumed.
        Probed on the 31st of December 2026, a run that knocked on Apple every five seconds through a
        limit was still being refused two and a half minutes later - one answer slipping through every
        half minute or so, which is the forty- and sixty-second wait a person sees in front of a single
        file - while a run that kept quiet got a whole batch of asks answered as soon as it spoke again.
        Knocking early does not ask a question. It answers the question for the service, badly, and the
        service keeps the answer."""
        last = self.cool_off.get(label)
        if last is not None:
            # Longer than the last, never shorter than the measured window even when multiplying would
            # already have passed it, and never long enough to walk past this file's ceiling quietly.
            return min(max(last * ART_LIMIT_GROWTH, ART_LIMIT_COOL_OFF_SECONDS), self.wait_seconds)
        said = getattr(source, "retry_seconds", None)
        if said:
            return min(max(said, ART_LIMIT_MIN_SECONDS), self.wait_seconds)
        return min(self.poll_seconds, self.wait_seconds)

    def _wait_out(self, label, seconds, left, again):
        """One quiet period in front of a storefront - said before it is taken, so a console that looks
        stalled has said why, in seconds, which is the one thing a person watching a folder wants to
        know. `again` says whether this is the first wait about this recording or a longer one after it."""
        self._notice("  %s%s is%s at its limit - keeping quiet %.0f s and asking it again "
                     "(%.0f s of waiting left on this file)%s"
                     % (Colors.YELLOW, label, " still" if again else "", seconds, left, Colors.END))
        if seconds > 0:
            self._sleep(seconds)
        self.waited += seconds
        self.reasks += 1

    def _rest_out(self):
        """The one line that says a whole round of waiting has come to nothing and the pass is still not
        done with the file. Said before the quiet is taken, and in the same words the waits are said in,
        because the person watching a folder that has stopped moving wants two things: how long this quiet
        is, and the knowledge that it ends with the same file being asked again rather than with the
        folder moving on without it."""
        spent = (" after %.0f s of waiting" % self.waited) if self.waited else ""
        who = ", ".join(self.retired) or "the storefront"
        self._notice("  %s%s: still at its limit%s - keeping quiet %.0f s and asking this file again "
                     "(attempt %d)%s"
                     % (Colors.YELLOW, who, spent, self.rest_seconds, self.attempts + 1, Colors.END))

    def cover_for(self, query):
        """This chain's answer about one recording, asked for as long as it takes to get one.

        One pass down the storefronts is `_cover_once`. This is the rule wrapped around it: for a chain that
        waits, a round that ends with the recording uncovered and a storefront still refusing is not the end
        of that recording's turn. The chain goes quiet for `rest_seconds` - longer than any wait inside a
        round, and the one shape of gap measured to lift a throttle rather than feed it - and then asks about
        the same recording from the top of the chain again. The set-aside counters and the growing ladders
        are cleared for the second round and every one after it, because the long quiet is what the ladder
        was built to reach: arriving at a five-minute gap again and again is the whole of its purpose, and a
        storefront that has heard nothing for five minutes has earned the cheap first ask back.

        Only an answer ends it. A cover, a real "no", a recording with no name worth searching - each of
        those finishes the file, because the chain has been told something about the recording. A refusal has
        never told anyone anything about a recording, and none of them counted up adds up to permission to
        leave a file without a picture of itself.

        Two things keep that short of forever, and neither one of them is the file being given up. A chain
        that does not wait - `auto`, the one setting with a second door standing to answer - has spent no
        wait on this file and so has no timeout to recover from: it keeps the rule it has always had, taking
        what the standing door said and polling the refused one every `retry_tracks` tracks. And a chain that
        does wait stops the whole run after `max_rounds` goes at one recording, because a refusal that has
        outlasted every kind of quiet this program knows how to keep is not going to answer about the three
        hundred files behind this one either. `StorefrontAtItsLimitError` is how that is said; the pass ends
        there, and the files behind it are left exactly as they were."""
        self.attempts = 0
        self.total_waited = 0.0
        while True:
            self.attempts += 1
            data = self._cover_once(query)
            self.total_waited += self.waited
            if (data is not None or not self.limited
                    or not self.waits_for_limit or not self.rest_seconds):
                return data
            if self.max_rounds and self.attempts >= self.max_rounds:
                raise StorefrontAtItsLimitError(
                    "%s is still at its limit after %d goes at one file and %.0f s of keeping quiet about it"
                    % (", ".join(self.retired) or "a storefront", self.attempts, self.total_waited))
            self._rest_out()
            self._sleep(self.rest_seconds)
            self.total_waited += self.rest_seconds
            # A fresh round is a fresh start about this recording: everything is in the chain again, and
            # every ladder is back at its first rung. See the sentence above about what the quiet is for.
            del self.retired[:]
            self.waiting.clear()
            self.cool_off.clear()

    def _cover_once(self, query):
        """One pass down this chain about one recording - every storefront asked in its order, every wait
        the ladder says to take taken, and the answer, or the reason there is none, left on the chain for
        the pass to read. `cover_for` above is the rule that decides whether this gets to happen again."""
        said = []
        # A storefront sitting out its interval shortens this answer just as much as one that refused on
        # this lookup: what Deezer alone said "no" to is not the same sentence as two storefronts saying
        # it, and only the second one is worth writing into a cache.
        limited = bool(self.retired)
        asked_of = 0
        silent = 0
        # Whether a storefront in front of this one has actually looked for this recording and said it has
        # nothing for it. That is the only sentence that lets a storefront in `miss_only` be asked, and
        # nothing else a lookup can end on earns it: not a limit, not a refusal, not an answer that turned
        # out to be a block page, and not a storefront still sitting out its interval.
        missed = False
        self.waited = 0.0
        self.reasks = 0
        for source in self.sources:
            label = getattr(source, "name", "") or "source"
            if label in self.miss_only and not missed:
                # Not this storefront's question to answer. `apple-first` keeps it for the recordings the
                # one in front of it has looked for and does not have - because a cover off a storefront
                # that was never asked is a picture of somebody else's record, and because a folder Apple
                # is merely refusing to answer for is not a folder of songs Apple has never heard of.
                said.append("%s=held" % label)
                continue
            polled = False
            reasked = False
            answered = None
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
                answered = how
                if polled and how == OUTCOME_RATE_LIMITED:
                    # Asked whether the limit had lifted and told no again, which is a different sentence
                    # from the refusal that started the asking, and worth a word of its own: a poll is one
                    # ask about a storefront already sitting out its interval.
                    said.append("%s=still_rate_limited" % label)
                elif reasked and how == OUTCOME_RATE_LIMITED:
                    # The same refusal, met again after keeping quiet about the last one. Nothing about the
                    # recording has changed, so nothing is said a second time: how long all that quiet came
                    # to belongs on the file's own line once, and not one token per wait - which is the
                    # sentence this program used to print four times in a row and never once in seconds.
                    pass
                else:
                    said.append("%s=%s%s" % (label, how, fell))
                if fell or getattr(source, "unanswered", False):
                    silent += 1
                if how != OUTCOME_RATE_LIMITED:
                    # It answered. Whatever patience this storefront had earned is spent, and the next
                    # limit it states gets the wait it asks for rather than the end of the last one.
                    self.cool_off.pop(label, None)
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
                if self.waits_for_limit and not polled:
                    step = self._proposed_wait(label, source)
                    if self.waited + step <= self.wait_seconds:
                        # Nothing behind this storefront will answer for this recording - either there is
                        # nothing behind it at all, or what is behind it is only allowed to answer a real
                        # "no" and this was a "not now" - so this recording gets its cover from here or
                        # gets no cover at all. Keep quiet, and ask it the same question again. `not
                        # polled` is what keeps the second pass over a folder cheap - a storefront already
                        # set aside gets its one ask per interval, not a second ceiling of waiting, or a
                        # limit that lasts an hour runs a 400-file folder overnight. The wait itself grows
                        # each time it is refused, which is the part that was wrong here for as long as
                        # this rule has existed: the same short wait over and over is how a folder spent
                        # forty seconds in front of one file and came out of it with nothing.
                        self.cool_off[label] = step
                        self._wait_out(label, step, max(0.0, self.wait_seconds - self.waited - step),
                                       bool(self.waited))
                        reasked = True
                        continue
                # Nothing is said here about the patience running out, because this round is not the last
                # word on the file and this storefront is not the whole of the answer: `cover_for` says the
                # line that comes next, once every storefront has had its say and it is known whether
                # anything is left standing to answer for this recording at all.
                # Refused, and no more asking about this recording. Set aside for another interval, and the
                # recording goes on to the storefront behind it - which is where every recording in the
                # folder goes in the meantime, unless the one behind it is a storefront that is only ever
                # asked about a real "no", in which case this recording goes uncovered and says so.
                limited = True
                if label not in self.retired:
                    self.retired.append(label)
                self.waiting[label] = 0
                break
            if answered == OUTCOME_NONE:
                # The one sentence that opens the door behind this storefront: it looked, and it has
                # nothing for this recording. Every other way a lookup ends keeps that door shut.
                missed = True
        # Nothing answered this recording at all - every ask threw, timed out, answered with a server
        # error or a block page, or found no signal - so the honest answer is that there was no answer,
        # and not that both storefronts have never heard of it. The pass counts it as a failure and writes
        # no cache entry, so the next run asks again.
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
    `auto`. `apple-first` is the whole of `ART_SOURCES` too - which storefronts are open and which
    storefronts are asked what are two different questions, and the second one is `held_back_for`.
    A single storefront is also the only case where a limit is waited out instead of walked
    past, which is what `ChainOfSources.waits_for_limit` reads off the length of this list - except
    for `apple-first`, which waits anyway, and is why `default_chain` does not read it off here."""
    wanted = normalize_art_source(source_mode)
    classes = {AppleSource.name: AppleSource, DeezerSource.name: DeezerSource}
    both = wanted in (ART_SOURCE_AUTO, ART_SOURCE_APPLE_FIRST)
    return [classes[name] for name in ART_SOURCES if both or wanted == name]


def held_back_for(source_mode):
    """The storefronts in this mode's chain that may be asked only about a recording an earlier
    storefront looked for and does not have.

    `apple-first` holds Deezer back: Apple answers for the folder, and Deezer is the answer to "Apple
    has looked and has nothing" - never to "Apple is not answering". Every other mode holds nothing
    back, which is `auto`'s rule and the rule this program has always run: an empty hand from the first
    storefront is permission to ask the second."""
    return {DeezerSource.name} if normalize_art_source(source_mode) == ART_SOURCE_APPLE_FIRST else set()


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

    `apple-first` is the one mode that answers a limit differently from the way the number of doors
    would decide: it has two doors and waits in front of the first one anyway, because the door behind
    it is not open to a recording that storefront was never allowed to be asked about.
    """
    mode = normalize_art_source(source_mode)
    sources = [source(fetch=fetch, sleep=sleep, clock=clock) for source in sources_for(mode)]
    return ChainOfSources(sources, sleep=sleep, notice=notice,
                          waits_for_limit=(True if mode == ART_SOURCE_APPLE_FIRST else None),
                          miss_only=held_back_for(mode))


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
# THE CACHE - what this machine already has for a recording
# ==========================================================================================
# Keyed by artist and title, exactly as the phone keys (`CoverCache.keyFor`, CoverCache.kt:148-169), so
# a recording is one recording on both machines while neither reads the other's folder. The phone needs
# no index and has no reason to remember a decision; the desktop writes its decisions into a person's
# files, which is why `index.json` exists, why what is in it is only ever a picture, and why the rule
# about what is never written down matters.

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

    The index goes with the pictures on purpose: it points at images this function has just deleted, so an
    index left beside an emptied folder is a folder full of pointers to covers that are not there, and
    every one of them a miss the next pass has to discover for itself anyway. An index written by an older
    version - one that also remembered which recordings it had asked about and found nothing for - goes
    with it for the same reason, and is not worth keeping either.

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
    """What this machine already knows about a recording: the cover it kept, and nothing else.

    One answer is written. `found` points at a cached image; a recording the storefronts have no picture
    of is not written down at all, because "neither catalogue had this today" says nothing about the
    recording - the single arrives in the spring, Deezer fills out a catalogue, the person retags the file
    so the ask matches, and a run that remembered the refusal walks past it for good. A rate limit, a
    timeout and a service that throw were already never written down, for the same reason in a bigger way:
    450 index entries saying, permanently, that those recordings have no cover is the one mistake here a
    person could not undo without deleting the cache by hand. Now there is no such entry to delete.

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
                    # Entries this program does not keep are dropped rather than trusted: a key of the
                    # wrong shape, a state word from a version this one does not speak, and every `none`
                    # answer left behind by the versions that used to remember a storefront's refusal. The
                    # next `_save` therefore writes an index that holds covers and nothing else, so the
                    # recordings an old run settled as coverless are asked about again on their own, with
                    # nothing to clear by hand.
                    self._index = dict((key, value) for key, value in written.items()
                                       if is_cache_entry(str(key) + ART_CACHE_SUFFIX)
                                       and isinstance(value, dict)
                                       and value.get("state") == OUTCOME_FOUND)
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
        """`found`, or None when this machine holds no cover for the recording. Since a storefront's `no`
        is never written down, None is also the answer for every recording a past run asked about and came
        back empty-handed from - and the pass asks those again, which is the whole point."""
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

    def remember_found(self, key, art, query=None, album=""):
        """Keep a fetched cover, and the fact that this recording has one. Nothing is written to the
        index unless the image itself was written, so an entry never points at a picture that is not
        there.

        `album` travels with it. The name was in the same answer the cover came from, the file the cover
        is written into wants it, and a cache that forgot it would leave the next run - or the second copy
        of the same recording in another folder - holding the picture and unable to say what it is the
        picture of.
        """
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
        self._load()[key] = self._entry(OUTCOME_FOUND, art, query, album)
        self._save()
        return True

    def album(self, key):
        """The album name this machine recorded with a kept cover, or `""` when it recorded none.

        `""` is also the answer for every cover kept before this program recorded album names at all,
        which is why the pass treats it as "nothing to write" and not as "write nothing".
        """
        if not key or not self.enabled:
            return ""
        entry = self._load().get(key) or {}
        return str(entry.get("album") or "").strip()

    @staticmethod
    def _entry(state, art, query, album=""):
        entry = {"state": state}
        if art is not None:
            entry["mime"] = art.mime
            entry["bytes"] = len(art.data)
        if query is not None:
            entry["artist"] = query.artist.strip()
            entry["title"] = query.title.strip()
        words = str(album or "").strip()
        if words:
            entry["album"] = words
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
# never opens a file that already has a picture unless he asked for the redo, skips the recording when
# neither storefront has one and makes no promise about the next run, walks on past a storefront that is
# having a bad afternoon instead of stopping the folder out of politeness to it, and writes down about a
# recording only the thing it actually put into the recording: the picture.

# What a lookup can end as, beyond the phone's four: a service that threw is its own answer, because a
# folder where the network died halfway through is not a folder whose remaining recordings have no cover.
OUTCOME_ERROR = "error"

ART_COUNT_KEYS = ("added", "replaced", "from_cache", "had_it", "not_found", "failed", "no_title",
                  "albums", "untaggable", "rate_limited")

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
                 fetch=None, sleep=time.sleep, clock=time.monotonic,
                 redo=False, include_subfolders=False, album_names=True):
    """Every file in `folder` that has no picture, given one - and the counts that say what happened.

    `chain` is anything with `cover_for(query)` and an `outcome` (see `default_chain`; a probe stands a
    table of answers behind the same shape, so the whole pass is walkable without a connection). A
    recording the chain has no picture of is **skipped**: its file is left exactly as it was, the folder's
    next file is asked about, and nothing whatever is written down about it - a storefront's `no` is an
    answer about the day it was asked, and the next run asks the same recording again. A chain that says
    its answer was shortened by a limit - `chain.limited`, or an outcome of `OUTCOME_RATE_LIMITED` - has
    had a storefront refuse it, so that recording is skipped as well and remembered as nothing too: the
    storefront is set aside and the recording is asked about from scratch, whether that set-aside has
    come round by the next run or the waiting this pass does has not.
    `cache` is an `ArtworkCache`, or None to keep nothing. `say` is where a line goes. Nothing here raises:
    a pass that dies on file 90 of 120 has taught a person nothing about the other 30.

    `source_mode` is the album-art source the run was given - `auto`, `apple-first`, `apple` or `deezer`,
    the values of the Settings choice and of `--art-source` - and it only means anything about the chain
    this pass builds itself: a caller that hands a chain in has already decided the question. The mode is
    said out loud on the way in, because a folder that took forty minutes to do nothing is a folder a
    person wants to know which storefront they are looking at afterwards.

    `fetch`, `sleep` and `clock` go the same way, and only as far as the chain this pass builds: they are
    `default_chain`'s own three seams, held here so that the whole of a pass - the waiting through a
    limit included, which is otherwise three minutes of a test suite's wall clock - is walkable against a
    table of answers. A caller that hands a chain in has already wired its own.

    `include_subfolders` is the renamer's `-sub`: the walk goes into every folder under `folder` instead
    of stopping at its own files, which is the same walk the rename and loudness passes do when they are
    given the same flag. Without it this pass stays one level deep, which is what every action in this
    program has always done and what a folder named `Music` that happens to hold the rest of the computer
    still needs.

    `redo` is `-redo-art`. It changes two decisions and nothing else: a file that already carries a
    picture is fetched for and written over rather than counted and left alone, and a recording this
    machine already settled is asked about again rather than served from the index - because a person who
    says *redo* is saying the covers he has were chosen by a rule he no longer wants, which is the one
    decision the cache was never entitled to make for him. What the run learns is still written down, so
    the pass after a redo starts from what this one decided.

    `album_names` is the Settings box about the album name, and `--art-names` at a terminal: whether the
    name of the record a cover came off goes into a file that names no album of its own. Off, this pass
    writes pictures and touches no tag. What the storefront named is still kept in the cover cache either
    way, because it arrived in the bytes this program already paid for - so a box turned back on names the
    covers it writes out of an answer this machine already has, rather than going to ask again.

    Every file this pass leaves without a picture is said about, in red, with the reason: not found,
    remembered as not found, nothing in its name to search, refused by a service at its limit, or no
    answer off the web at all. A summary line that says `12 not found` over a folder of four hundred
    files tells a person something is missing and tells him nothing he can go and look at.
    """
    folder = Path(folder)
    if say is None:
        say = print
    redo = bool(redo)
    include_subfolders = bool(include_subfolders)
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
    if include_subfolders:
        say("Subfolders: included - everything below this folder is in the pass")
    if redo:
        say("Redo: files that already have a cover are searched for and written again")
    if not album_names:
        # Said once, up front, in the same shape as the two lines above: it is one decision about the
        # folder, it is the opposite of what this pass does by default, and a person who turned the box
        # off wants to see that this run knew so.
        say("Album names: not written - this pass writes pictures and leaves the tags alone")

    counts = dict((key, 0) for key in ART_COUNT_KEYS)
    try:
        listed = audio_files(folder, include_subfolders, AUDIO_EXTENSIONS)
    except OSError as problem:
        say("%sCould not read the folder: %s%s" % (Colors.RED, problem, Colors.END))
        return counts

    def shown(path):
        """The name to say a file by: its own, or its place under the folder once subfolders are in -
        forty files called `01 - Yesterday.mp3` across twenty folders is not a line anyone can act on."""
        if not include_subfolders:
            return path.name
        try:
            return str(path.relative_to(folder))
        except ValueError:
            return path.name

    def bare(path, why):
        """The line that says this file is going back the way it came: no picture, and the reason for it
        in the same sentence. In red, and about the file rather than only counted in the summary, because
        a pass that ends `12 not found` over four hundred files has said something is missing without
        saying which ones - and the whole point of running the pass over a folder is to end up knowing
        which files still need a person to find their own cover."""
        say("  %s%s: %s%s" % (Colors.RED, shown(path), why, Colors.END))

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
    answers = {}      # and the album name that ask came with, kept beside the picture it came with

    def album_into(path, album_words):
        """The half of a cover write that is not the cover: the name of the album the cover came off,
        into the file that just got it - and only into a file that has no album of its own to defend.

        A file that already names an album keeps what it says. He may have typed that name himself, and
        the name this pass holds is a storefront's guess about which record a recording was released on -
        good at being a cover, and no better at being his intent than the filename was.

        `album_names` is that same respect, written as a Settings box: the storefront's guess about which
        record a song was released on is a sloppy album name about as often as it is a right one, so a
        person can tell this pass to leave his tags alone and write pictures only.
        """
        if not album_names:
            # Off, nothing about the tag is even opened - and the name the storefront gave is still kept
            # in the cover cache by the caller, because it arrived in bytes this program already paid
            # for. That is what lets a box turned back on name a cover out of an answer this machine has
            # already had, instead of going back to the storefront for it.
            return ""
        if not album_words:
            return ""
        if read_album_tag(path):
            return ""
        done, why = write_album_tag(path, album_words)
        if not done:
            # The cover is in and stays in: an album name the tagger refused to take is one short
            # sentence, and not a reason to pretend the file got nothing.
            return "  %s(album not written: %s)%s" % (Colors.YELLOW, why, Colors.END)
        counts["albums"] += 1
        return '  album "%s"' % album_words

    def put(path, art, where, album_words="", replaced=False, waited=0.0, tries=1):
        """Write the picture and count whichever way it went. A file this pass could not open is said
        about, because the person standing in front of the folder is the only one who can do anything.

        A file that had a picture and was redone is counted `replaced` and not `added`: a person who
        asked for two hundred files to be done again wants the two hundred split honestly, not a number
        that says the folder was empty when it was full.

        `waited` is how long this recording's answer was spent keeping quiet about a limit - every wait and
        every rest between the rounds of waiting, which is the whole of what the folder stood still for. It
        is said in the same parentheses as the size, because a file that took a minute and a half out of a
        folder is the one number about it that means something, and because the alternative - a line for
        every refusal along the way - says the same sentence four times and the length of it never once.
        `tries` is how many times the chain had to be walked over this recording to get an answer, and is
        said only when it took more than the once: a file that came back after a five-minute rest is a file
        worth knowing kept somebody waiting twice.
        """
        done, why = write_art(path, art)
        if done:
            counts["replaced" if replaced else "added"] += 1
            note = album_into(path, album_words)
            say("  %s%s%s  cover from %s (%s%s%s)%s"
                % (Colors.GREEN, shown(path), Colors.END, where, _words_for_bytes(len(art.data)),
                   "" if not waited else ", waited %.0f s" % waited,
                   "" if tries < 2 else " in %d tries" % tries, note))
            return True
        counts["failed"] += 1
        say("  %s%s: %s%s" % (Colors.RED, shown(path), why, Colors.END))
        return False

    for path in candidates:
        # The cheap question first, and the whole rule behind it: a file that carries a picture is that
        # person's file, in the format they chose, and this pass has no business opening it - unless he
        # asked for the redo, in which case opening it is the job and the picture in it is the thing he
        # decided he did not want.
        already = read_art(path)
        if already is not None and not redo:
            counts["had_it"] += 1
            continue
        replaced = already is not None

        artist, title = names_for(path)
        query = ArtworkQuery(artist, title)
        if not query.is_askable:
            counts["no_title"] += 1
            bare(path, "no cover - nothing in its name to search for")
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
                put(path, known, "the same ask", answers.get(dedupe, ""), replaced)
            elif outcome == OUTCOME_NONE:
                counts["not_found"] += 1
                bare(path, "no cover - the same recording was asked, and there is none")
            elif outcome == OUTCOME_NOT_ASKABLE:
                counts["no_title"] += 1
                bare(path, "no cover - nothing in its name to search for")
            elif outcome == OUTCOME_RATE_LIMITED:
                counts["rate_limited"] += 1
                bare(path, "no cover - a music service is at its limit")
            else:
                counts["failed"] += 1
                bare(path, "no cover - the last ask about it came back broken")
            continue
        # A recording this machine has a picture of already: the cover comes off the disk and nothing goes
        # to the web. A recording it has no picture of is asked about - this run, and every run after it -
        # because the index holds covers and nothing else, and a storefront's `no` was never worth
        # remembering. A redo run reads the index for that cover either, because what the last run chose is
        # precisely the decision this run was called to make again.
        remembered = None if redo else cache.state(key)
        if remembered == OUTCOME_FOUND:
            kept = cache.image(key)
            if kept is not None:
                asked[dedupe] = (OUTCOME_FOUND, kept)
                answers[dedupe] = cache.album(key)
                counts["from_cache"] += 1
                put(path, kept, "the cache", answers[dedupe], replaced)
                continue

        try:
            data = chain.cover_for(query)
            outcome = getattr(chain, "outcome", OUTCOME_NONE)
        except StorefrontAtItsLimitError as wall:
            # The chain waited, rested, and asked this file again as many times as it is allowed to, and was
            # refused the whole way. So the run ends here rather than the file being given up: what has been
            # fetched is already in the files, nothing is written down about this recording or any of the ones
            # behind it, and the next run starts again from the first file that is still bare - which is the
            # same shape as the person standing there deciding so himself, and is said in the same words.
            counts["rate_limited"] += 1
            bare(path, "no cover - a music service is at its limit")
            say("  %s%s%s" % (Colors.YELLOW, wall, Colors.END))
            say("  %sThis run stops here. Nothing was written down about %s or the files behind it, so the "
                "next run asks about them again.%s" % (Colors.YELLOW, shown(path), Colors.END))
            break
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
                    % (Colors.RED, shown(path), why, Colors.END))
                continue
            # The name of the album this cover came off, for every file of this recording from here on.
            # Nothing was asked for it: the storefront answered one question with the whole record, and
            # the name is the part of that answer that was free to keep.
            album_words = str(getattr(getattr(chain, "matched", None), "album", "") or "").strip()
            if key:
                cache.remember_found(key, prepared, query, album_words)
            asked[dedupe] = (OUTCOME_FOUND, prepared)
            answers[dedupe] = album_words
            # What this recording cost, said once on its own line rather than once per refusal: every wait
            # the chain kept and every rest it kept between the rounds of waiting, and how many times the
            # chain had to be walked over it to get an answer. A chain that does no waiting of its own -
            # the phone's shape, or one a check built - carries neither, and the line says nothing about it.
            cost = getattr(chain, "total_waited", None) or getattr(chain, "waited", 0.0)
            put(path, prepared, report or "the web", album_words, replaced,
                waited=cost, tries=int(getattr(chain, "attempts", 0) or 0))
        elif outcome == OUTCOME_NOT_ASKABLE:
            asked[dedupe] = (OUTCOME_NOT_ASKABLE, None)
            counts["no_title"] += 1
            bare(path, "no cover - nothing in its name to search for")
        elif outcome == OUTCOME_ERROR:
            asked[dedupe] = (OUTCOME_ERROR, None)
            counts["failed"] += 1
            # Red, and not the softer colour it used to be: this file went back without a picture like
            # every other miss, and a colour that forgives the network for not answering is a colour
            # that hides the miss in a folder that was never going to answer again.
            bare(path, "no cover - no answer from the web")
        elif limited:
            # A storefront refused to answer at all, and this is a chain that gives a file up rather than
            # rest for it: a `ChainOfSources` with its `rest_seconds` at the shipped value has already
            # waited, kept quiet for the rest, and asked the same file again - as many times as it took -
            # before it lets one through to here. So the recording is left exactly as it is, nothing is
            # written down about it, and the pass walks on to the next file: a service having a bad
            # afternoon is not the end of the folder, and it is not the end of the file either.
            asked[dedupe] = (OUTCOME_RATE_LIMITED, None)
            counts["rate_limited"] += 1
            bare(path, "no cover - a music service is at its limit")
            if counts["rate_limited"] == 1:
                # Said once and not once per file, because a folder of files nobody will answer for is one
                # sentence and not four hundred - and its wording is the promise the chain then keeps, which
                # is why it is read off the chain and not out of the constant: an `auto` folder sits the
                # storefront out for `ART_SOURCE_RETRY_TRACKS` tracks and waits the ones it leaves bare, and
                # an `apple`-only folder waits the limit out in front of the file before it rests at all.
                retry_note = getattr(chain, "retry_words", "") or \
                    ("that service is set aside and asked again in %d tracks" % ART_SOURCE_RETRY_TRACKS)
                say("  %sA music service is at its limit (%s) - this file is left as it is, and %s.%s"
                    % (Colors.YELLOW, report or "no answer", retry_note, Colors.END))
        else:
            # Both storefronts were asked and neither had a picture of this recording. That is an answer
            # and not a shrug - and still not a thing to write down. A cover that is in neither catalogue
            # this month turns up all the same next spring: a single released, a catalogue filled out, a
            # person retagging the file so the ask matches. Remembering the `no` is how a cover that does
            # exist goes on being missed forever, so the only answer kept is the one that came with bytes.
            # Within this run the recording is still asked about once and not twice, which is what `asked`
            # and the cache's own picture are for.
            asked[dedupe] = (OUTCOME_NONE, None)
            counts["not_found"] += 1
            bare(path, "no cover - no music store has a picture of it")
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
    if counts.get("replaced"):
        # Its own number and not folded into "added", because these are files that already had a picture
        # and were asked to have it changed: a redo run that reports "200 added" over a full folder reads
        # as a run that found an empty folder.
        parts.append("%d replaced" % counts["replaced"])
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
    if counts.get("albums"):
        # Said even though the covers are the headline, because it is the other thing this pass put into
        # his files, and a pass that writes two things and reports one has started keeping secrets.
        parts.append("%d given an album name" % counts["albums"])
    if counts.get("untaggable"):
        parts.append("%d file(s) of a kind that has nowhere for a picture" % counts["untaggable"])
    return "Album art: " + (", ".join(parts) if parts else "nothing to do")
