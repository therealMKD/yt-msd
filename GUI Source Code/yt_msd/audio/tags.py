# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.audio.tags).
import os
from yt_msd.util.console import Colors


from mutagen.easyid3 import EasyID3

from mutagen.id3 import ID3, COMM, ID3NoHeaderError, TALB

from mutagen.easymp4 import EasyMP4

from mutagen import File as MutagenFile


def read_metadata_tags(filepath):
    suffix = filepath.suffix.lower()
    try:
        if suffix == ".mp3":
            try:
                tags = EasyID3(filepath)
                artist = tags.get("artist", [None])[0] or tags.get("albumartist", [None])[0] or tags.get("performer", [None])[0]
                title = tags.get("title", [None])[0]
                return (str(artist).strip() if artist else None), (str(title).strip() if title else None)
            except ID3NoHeaderError:
                return None, None
        elif suffix == ".m4a":
            try:
                tags = EasyMP4(filepath)
                artist = tags.get("artist", [None])[0] or tags.get("albumartist", [None])[0]
                title = tags.get("title", [None])[0]
                return (str(artist).strip() if artist else None), (str(title).strip() if title else None)
            except Exception:
                return None, None
    except Exception:
        pass
    return None, None


def write_metadata_tags(filepath, artist, title):
    suffix = filepath.suffix.lower()
    try:
        if suffix == ".mp3":
            try:
                tags = EasyID3(filepath)
            except ID3NoHeaderError:
                tags = EasyID3()
                tags.save(filepath)
                tags = EasyID3(filepath)
            tags["artist"] = artist
            tags["title"] = title
            tags.save()
            return True
        elif suffix == ".m4a":
            try:
                tags = EasyMP4(filepath)
            except Exception:
                tags = EasyMP4(filepath)
            tags["artist"] = artist
            tags["title"] = title
            tags.save()
            return True
    except Exception as e:
        print(f"{Colors.RED}Error writing tags to {filepath.name}: {e}{Colors.END}")
    return False


def read_album_tag(filepath):
    """The album this file names, or `""` when it names none.

    Asked by the album-art pass before it writes the album name it fetched, because an album a person
    typed in himself is his answer to a question this program is only guessing at, and a guess does not
    win. Read the same easy way as the artist and title are read, so both answers come from the same tag
    system behind the container.
    """
    suffix = filepath.suffix.lower()
    try:
        if suffix == ".mp3":
            try:
                value = EasyID3(filepath).get("album", [None])[0]
            except ID3NoHeaderError:
                return ""
        elif suffix == ".m4a":
            value = EasyMP4(filepath).get("album", [None])[0]
        else:
            return ""
    except Exception:
        return ""
    return str(value).strip() if value else ""


def write_album_tag(filepath, album):
    """Put an album name into this file, replacing the one it had. `(True, None)` or `(False, reason)`.

    Only ever called for a file this pass has just written a cover into and that had no album of its own,
    which is the whole reason the two writes are kept apart: the caller decides whether a name is wanted,
    this function only puts the one it was given.

    An mp3's tag is saved back **at the version it already had**, exactly as `_write_id3_picture` does,
    and this is why the frame is written through `ID3`/`TALB` rather than through `EasyID3`: `EasyID3`
    saves at v2.4 whatever arrived, so a pass that meant to add one string would move the whole tag
    between two versions every other program in the field reads differently. An m4a has no version to
    keep, so it goes through the easy interface that artist and title already go through.
    """
    suffix = filepath.suffix.lower()
    words = str(album or "").strip()
    if not words:
        return False, "no album name to write"
    try:
        if suffix == ".mp3":
            try:
                tags = ID3(str(filepath))
                version = tags.version[1]
            except ID3NoHeaderError:
                tags = ID3()
                version = 3
            tags.add(TALB(encoding=3, text=words))
            tags.save(str(filepath), v2_version=version)
            return True, None
        if suffix == ".m4a":
            tags = EasyMP4(filepath)
            tags["album"] = words
            tags.save()
            return True, None
        return False, "%s has nowhere to put an album name" % suffix
    except Exception as error:
        return False, "%s: %s" % (type(error).__name__, error)


def _add_placeholder_tag(filepath):
    if not os.path.exists(filepath): return
    ext = os.path.splitext(filepath)[1].lower()
    try:
        if ext == ".mp3":
            try:
                audio = ID3(filepath)
            except ID3NoHeaderError:
                audio = ID3()
            audio.setall('COMM', [COMM(encoding=3, lang='eng', desc='ytmsd', text='YTMSD_PENDING_VERIFY')])
            audio.save(filepath)
        elif ext == ".m4a":
            try:
                tags = EasyMP4(filepath)
                tags['comment'] = ['YTMSD_PENDING_VERIFY']
                tags.save()
            except Exception:
                pass
    except Exception:
        pass


def _remove_placeholder_tag(filepath):
    if not os.path.exists(filepath): return
    ext = os.path.splitext(filepath)[1].lower()
    try:
        if ext == ".mp3":
            audio = ID3(filepath)
            comms = [c for c in audio.getall('COMM') if 'YTMSD_PENDING_VERIFY' not in str(c.text)]
            audio.setall('COMM', comms)
            audio.save(filepath)
        elif ext == ".m4a":
            tags = EasyMP4(filepath)
            if 'comment' in tags:
                tags['comment'] = [c for c in tags['comment'] if c != 'YTMSD_PENDING_VERIFY']
                tags.save()
    except Exception:
        pass
