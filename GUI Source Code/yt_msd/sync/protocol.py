# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.sync.protocol).
"""The words both ends of a sync chain speak, and the version of them this machine speaks.
`docs/sync-protocol.md` is the specification - the frames, the order they are allowed in, the
timeouts and the sizes.
"""
from pathlib import Path
from typing import Any, Dict, Optional, Tuple


# --------------------------------------------------------------------------
# The version
# --------------------------------------------------------------------------

PROTOCOL_VERSION = 1

# The versions this machine answers. A tuple and not a range, because the honest answer is a list of the
# dialects somebody wrote, and a machine that agreed to answer "anything from 1 upward" would be
# promising to answer versions that do not exist yet.
SUPPORTED_PROTOCOL_VERSIONS: Tuple[int, ...] = (1,)

# The key a version is carried under, on the request and on the answer.
PROTOCOL_VERSION_KEY = "protocol_version"


# --------------------------------------------------------------------------
# Commands a client sends
# --------------------------------------------------------------------------

CMD_HELLO = "HELLO"                        # "are you a yt-msd, and what do you host?" - no chain, no code
CMD_AUTH = "AUTH"                          # "this is the chain I belong to" - the door every real exchange goes through
CMD_GET_INDEX = "GET_INDEX"                # "give me your file list"
CMD_PULL_FILE = "PULL_FILE"                # "send me that file"
CMD_PING = "PING"                          # "keep this connection warm while I ask somebody a question"
CMD_GET_CONFIG = "GET_CONFIG"              # "send me your settings file"
CMD_RESTORE_REQUEST = "RESTORE_REQUEST"    # "put a code on your screen; I have the copy you lost"
CMD_RESTORE_CONFIRM = "RESTORE_CONFIRM"    # "the code on your screen is this one"
CMD_RESTORE_CANCEL = "RESTORE_CANCEL"      # "never mind - take the code off your screen"
CMD_PUSH_REQUEST = "PUSH_REQUEST"          # "I made files here that you do not have"
CMD_PUSH_START = "PUSH_START"              # "I read your push code out" - or "this address was let through already"
CMD_PUSH_CANCEL = "PUSH_CANCEL"            # "take the push code off your screen"
CMD_PUSH_INDEX = "PUSH_INDEX"              # "here is my list; tell me which ones you want"
CMD_PUSH_FILE = "PUSH_FILE"                # "the next bytes on this socket are this file"
CMD_PUSH_DONE = "PUSH_DONE"                # "that is the last of them"

CLIENT_COMMANDS = frozenset({
    CMD_HELLO, CMD_AUTH, CMD_GET_INDEX, CMD_PULL_FILE, CMD_PING, CMD_GET_CONFIG,
    CMD_RESTORE_REQUEST, CMD_RESTORE_CONFIRM, CMD_RESTORE_CANCEL,
    CMD_PUSH_REQUEST, CMD_PUSH_START, CMD_PUSH_CANCEL, CMD_PUSH_INDEX, CMD_PUSH_FILE, CMD_PUSH_DONE,
})


# --------------------------------------------------------------------------
# Statuses a host answers with
# --------------------------------------------------------------------------

STATUS_OK = "OK"
STATUS_ERROR = "ERROR"
STATUS_SENDING = "SENDING"                 # PULL_FILE: the bytes follow this answer on the same socket
STATUS_PONG = "PONG"
STATUS_CONFIG = "CONFIG"
STATUS_CANCELLED = "CANCELLED"
STATUS_WAITING_FOR_CODE = "WAITING_FOR_CODE"
STATUS_CODE_ACCEPTED = "CODE_ACCEPTED"
STATUS_RESTORING = "RESTORING"
STATUS_RECEIVING = "RECEIVING"             # PUSH_FILE: send the bytes now
STATUS_SYNCED = "SYNCED"
STATUS_WAITING_FOR_PUSH_CODE = "WAITING_FOR_PUSH_CODE"
STATUS_PUSH_ALLOWED = "PUSH_ALLOWED"       # a trusted address gets to push with no code at all
STATUS_PUSH_ACCEPTED = "PUSH_ACCEPTED"
STATUS_PUSHING = "PUSHING"
STATUS_RESTORE_CLOSED = "RESTORE_CLOSED"   # the offer a PING was waiting on has gone away
STATUS_PUSH_CLOSED = "PUSH_CLOSED"

HOST_STATUSES = frozenset({
    STATUS_OK, STATUS_ERROR, STATUS_SENDING, STATUS_PONG, STATUS_CONFIG, STATUS_CANCELLED,
    STATUS_WAITING_FOR_CODE, STATUS_CODE_ACCEPTED, STATUS_RESTORING, STATUS_RECEIVING,
    STATUS_SYNCED, STATUS_WAITING_FOR_PUSH_CODE, STATUS_PUSH_ALLOWED, STATUS_PUSH_ACCEPTED,
    STATUS_PUSHING, STATUS_RESTORE_CLOSED, STATUS_PUSH_CLOSED,
})


# --------------------------------------------------------------------------
# The discovery frames, which are UDP and carry a "type" and not a "cmd"
# --------------------------------------------------------------------------

TYPE_BEACON = "BEACON"                      # a host announcing the chains it is willing to name
TYPE_PROBE = "PROBE"                        # "who hosts this code?"
TYPE_PROBE_ALL = "PROBE_ALL"                # "who hosts anything, and what is it?"
TYPE_PROBE_REPLY = "PROBE_REPLY"
TYPE_CHAIN_UPDATED = "CHAIN_UPDATED"        # "the folder you follow has changed"
TYPE_CHAIN_SYNC_REQUEST = "CHAIN_SYNC_REQUEST"  # "a host you follow is up; run your normal sync"
TYPE_QR_REQUEST = "QR_REQUEST"              # "a phone is pointing its camera at this network - show the codes"
TYPE_QR_REPLY = "QR_REPLY"                  # "how many chains I am about to put on my screen, or none"

DISCOVERY_TYPES = frozenset({
    TYPE_BEACON, TYPE_PROBE, TYPE_PROBE_ALL, TYPE_PROBE_REPLY, TYPE_CHAIN_UPDATED,
    TYPE_CHAIN_SYNC_REQUEST, TYPE_QR_REQUEST, TYPE_QR_REPLY,
})


# --------------------------------------------------------------------------
# The code a phone's camera is pointed at
# --------------------------------------------------------------------------

# What a phone is asked to read instead of a four-digit code typed on a glass keyboard. The payload is
# text of this program's own making, and it opens with this word and its version for the same reason a
# restore code opens with `ytmsd-restore-code:`: a camera does not know what it was pointed at, and a
# machine holding a QR code is a machine holding a URL, a wifi key, or somebody's business card far
# more often than it is a machine holding a sync chain.
QR_PAYLOAD_PREFIX = "ytmsd-chains:"

# The shape of what follows the prefix. Version 1 is a JSON object of the four keys below, `chains`
# being a list of `chain` entries. A phone reads a code whose version it does not know and says so,
# rather than guessing at keys that may not mean what they mean today.
QR_PAYLOAD_VERSION = 1

# The one text the prefix and the version together make, as it appears at the front of every code this
# build draws. `QR_PAYLOAD_PREFIX + str(QR_PAYLOAD_VERSION) + ':'` - spelled out here because both ends
# of a scan have to agree on the separator as well as the word.
QR_PAYLOAD_HEAD = "ytmsd-chains:1:"

# Inside the payload. Short keys, because a code is read off a screen by a phone standing at arm's
# length, and every character drawn is a module a camera has to resolve.
QR_HOST_IP_KEY = "ip"           # the address to open a socket on
QR_HOST_PORT_KEY = "port"       # the port this machine's host answered on, which is not always 63350
QR_HOST_NAME_KEY = "host"       # what to call this machine to a person holding a phone
QR_CHAINS_KEY = "chains"        # the chains this code offers
QR_CHAIN_CODE_KEY = "code"      # the four digits a chain is opened with
QR_CHAIN_NAME_KEY = "name"      # the host's own name for it, which a phone may overrule

# On a `QR_REPLY`: how many chains the machine that answered is about to put on its screen, which can be
# none at all - a machine that hosts only private chains has nothing a stranger's camera can be shown,
# and says so rather than staying quiet. It is a count and not the chains themselves because the code,
# not this packet, is where a phone reads a chain from.
QR_CHAIN_COUNT_KEY = "chain_count"


# --------------------------------------------------------------------------
# Shapes both ends rely on
# --------------------------------------------------------------------------

# What one row of a file index looks like. `artist` and `title` travel on the index a host sends, and on
# the index a restoring client sends, because a rebuild is a whole library and a library that arrives
# with its tags is a library that need not be opened again to be named.
INDEX_ENTRY_KEYS = ("name", "size", "mtime", "sha256", "artist", "title")
PUSH_INDEX_ENTRY_KEYS = ("name", "size", "mtime", "sha256")

# The checksum both ends promise each other, as it appears in a frame: 64 hex characters. A host that is
# told a file is coming and is handed fewer characters than that has nothing to check it against, and
# says so instead of reading bytes it cannot verify.
SHA256_HEX_LENGTH = 64

# A sync code is four digits, chosen for being readable off a screen, and travels as text and not as a
# number - `Sync code 8888 not found on host` names it as text at both ends.
SYNC_CODE_LENGTH = 4

# The app's own name, as a host introduces itself to a stranger. A scan of a network finds this word or
# nothing at all: it is the one thing that lets a search tell a sync host from a machine that merely has
# a port open.
APP_NAME = "yt-msd"


def requested_protocol_version(message: Optional[Dict[str, Any]]) -> int:
    """The protocol version the machine on the other end says it speaks.
    Read the way every other number a chain carries is read - with a fallback, because a frame from
    a machine this program has never talked to is a frame that can hold anything.
    """
    raw = (message or {}).get(PROTOCOL_VERSION_KEY)
    if raw is None or isinstance(raw, bool):
        return PROTOCOL_VERSION
    try:
        value = int(raw)
    except (TypeError, ValueError):
        return PROTOCOL_VERSION
    return value if value > 0 else PROTOCOL_VERSION


def protocol_version_accepted(requested) -> bool:
    """Will this machine answer a client that asked for `requested`?"""
    try:
        return int(requested) in SUPPORTED_PROTOCOL_VERSIONS
    except (TypeError, ValueError):
        return False


def version_refusal(requested) -> str:
    """What to tell a machine this program will not speak with.
    Two sentences, because the two cases end differently.
    """
    try:
        wanted = int(requested)
    except (TypeError, ValueError):
        wanted = PROTOCOL_VERSION
    if wanted > PROTOCOL_VERSION:
        return (f"This host speaks sync protocol version {PROTOCOL_VERSION}; it cannot answer version "
                f"{wanted}. Update yt-msd on this machine.")
    return (f"This host speaks sync protocol version {PROTOCOL_VERSION}; it no longer answers version "
            f"{wanted}. Update yt-msd on the machine that asked.")


def version_answer(message: Optional[Dict[str, Any]]) -> Optional[str]:
    """Nothing at all if this machine should answer, or the sentence telling it not to.
    The one question a host asks at its door: read the version out of the frame, and answer with a
    refusal only when there is one to give.
    """
    requested = requested_protocol_version(message)
    if protocol_version_accepted(requested):
        return None
    return version_refusal(requested)


def with_protocol_version(message: Dict[str, Any]) -> Dict[str, Any]:
    """This frame, with this machine's protocol version named on it.
    Copies rather than writing into the caller's dict, because these frames are built by the code
    above: a sync that added a key to the dict it was handed would be a sync that changed its
    caller's copy of a chain for the exchange after this one.
    """
    framed = dict(message)
    framed[PROTOCOL_VERSION_KEY] = PROTOCOL_VERSION
    return framed


def answered_protocol_version(message: Optional[Dict[str, Any]]) -> Optional[int]:
    """The version a host named in its answer, or nothing at all if it named none."""
    raw = (message or {}).get(PROTOCOL_VERSION_KEY)
    if raw is None or isinstance(raw, bool):
        return None
    try:
        value = int(raw)
    except (TypeError, ValueError):
        return None
    return value if value > 0 else None




# --------------------------------------------------------------------------
# The shape a file is sent in
# --------------------------------------------------------------------------

PULL_PROFILE_KEY = "profile"                   # on a PULL_FILE request, echoed on the SENDING answer
PULL_PROFILE_RAW = ""                          # the bytes as they lie in the hosted folder - no profile

# The small copies a host is asked to be able to make, in the order a settings box lists them.
TRANSCODE_PROFILES = ("128k", "96k")

# The bitrate each profile names, as ffmpeg 8.0.1 takes it (`-b:a`), measured on 2026-11-29.
TRANSCODE_BITRATES = {"128k": "128k", "96k": "96k"}

# A conversion is keyed on the source file's size and date as well as its name (see
# `transcode.cache_path_for`); this is the part of the phone's name for it that a person reads.
TRANSCODE_SUFFIX = "-phone"


# The revision of the conversion recipe this host runs. A phone cannot tell one small copy of a
# recording from another.
PHONE_COPY_REV_KEY = "copy_rev"                      # on the OK answer to AUTH
PHONE_COPY_REV = 2                                   # the recipe this host runs
LEGACY_PHONE_COPY_REV = 1                            # every build before the cover was carried, and any host that names none


def answered_phone_copy_rev(answer: Optional[Dict[str, Any]]) -> int:
    """The conversion revision a host named, or the legacy one when it named none.
    A host built before this field existed made pictureless small copies, which is exactly what
    revision 1 means, so an absent field is not a mystery to be guessed at - it has one honest
    reading.
    """
    if not answer:
        return LEGACY_PHONE_COPY_REV
    try:
        revision = int(answer.get(PHONE_COPY_REV_KEY))
    except (TypeError, ValueError):
        return LEGACY_PHONE_COPY_REV
    return revision if revision > 0 else LEGACY_PHONE_COPY_REV


# How many files a host could not read while it was listing a chain's folder. `GET_INDEX` builds its
# list file by file, and a file that will not stat or will not hash is left out - a recording on a drive
# that has gone to sleep, a file another program has open for writing.
INDEX_INCOMPLETE_KEY = "incomplete"                  # on the OK answer to GET_INDEX


def normalize_pull_profile(requested) -> str:
    """The profile this host will answer, out of whatever a client named.
    A missing key, an empty string, a name that is not a profile, and a name with spaces or capitals
    in it all answer the raw file.
    """
    name = str(requested or "").strip().lower()
    return name if name in TRANSCODE_PROFILES else PULL_PROFILE_RAW


def transcode_bitrate_for(profile: str) -> str:
    """The `-b:a` value `profile` names. The raw file has no bitrate, and asks for none."""
    return TRANSCODE_BITRATES.get(normalize_pull_profile(profile), "")


def transcoded_filename(filename, profile: str) -> str:
    """What a phone calls `filename` when it is holding the `profile` copy of it.
    The name is in the specification and not inside the host for the same reason the statuses are:
    the phone decides what it already has by looking for this name, and the host must name the bytes
    it sends with it.
    """
    profile = normalize_pull_profile(profile)
    source = Path(str(filename or ""))
    if not profile:
        return source.name
    return f"{source.stem}-{profile}{TRANSCODE_SUFFIX}{source.suffix.lower() or '.mp3'}"
