# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.constants).

# Internal version number - the numeric part of the latest GitHub release tag. (RELEASE-4.0 is tagged as
# "RELEASE-4.0" and read here as "4.0": _extract_version_number() reduces both sides to their numbers
# before comparing them, so a tag is still recognised as this version or as a newer one.
APP_VERSION = "4.2"


# GitHub repository whose releases page is polled for newer versions.
UPDATE_REPO = "therealMKD/yt-msd"


# Which file of a release this copy of yt-msd downloads depends on how it is being run: the packaged exe
# is updated with its setup program, a copy started from the source is updated with the new source file
# written over the one being run.
INSTALLER_ASSET = "yt-msd-setup.exe"   # what the packaged exe looks for on a release

SOURCE_ASSET = "yt-msd-gui.pyw"        # what a copy started from the source looks for


# How a downloaded update gets applied, reported to UpdateReadyDialog and used by _launch_swap_helper:
UPDATE_MODE_INSTALLER = "installer"  # run the downloaded setup program; this file is left alone

UPDATE_MODE_REPLACE = "replace"      # the download was written over the file being run

UPDATE_MODE_SWAP = "swap"            # keep both files, delete this one, launch the new one


# The captions the play button carries, and the one place they are set (_update_play_button). Play and
# Pause are the codes that button has always used;
PLAY_GLYPH = "\uF5B0"

PAUSE_GLYPH = "\uE769"

REPLAY_GLYPH = "\uE72C"


# The captions of the two buttons either side of the play button, and the same hollow-to-solid change:
# U+E892 / U+E893 are the chart's "Previous" / "Next" and draw as an outlined triangle standing next to
# a bar, U+F8AC / U+F8AD are the same pair drawn solid.
PREV_GLYPH = "\uF8AC"

NEXT_GLYPH = "\uF8AD"


# The command-line flags that mean "this copy is the MP3 renamer, not the player". With any of them the
# program never builds a window, never claims the single-instance name and never starts a watcher: it
# runs the renamer CLI and that is the whole of it.
RENAMER_ONLY_FLAGS = ("--renamer", "-r", "-renameronly", "--renameronly")


def is_renamer_only_arg(arg):
    """Whether one command-line word names the renamer job on its own, however it is spelled.
    `--renamer` and `-r` are matched exactly: that pair is what the GUI puts on a second copy of
    itself when a batch ends (see run_mp3_renamer), written by code rather than typed by a hand.
    """
    if arg in ("--renamer", "-r"):
        return True
    return str(arg or "").lower().lstrip("-").replace("-", "").replace("_", "") in ("renamer",
                                                                                     "renameronly")


# The words that mean "tell me what the flags are and stop".
HELP_FLAGS = ("--help", "-help", "-h")


def is_help_arg(arg):
    """Whether one command-line word asks for the flag list, however it is spelled.
    Folded the same way is_renamer_only_arg folds its word - leading dashes and case off - so
    `--help`, `-help`, `-h` and `--HELP` are one flag.
    """
    return str(arg or "").lower().lstrip("-").replace("_", "") in ("help", "h")


# The word that says "this console job came from the window, and the window is owed a new copy".
REOPEN_GUI_FLAGS = ("--gui",)


def is_reopen_gui_arg(arg):
    """Whether one command-line word asks for the window back when the console job has finished."""
    return str(arg or "").lower().lstrip("-").replace("_", "") == "gui"


# "Stop after current", cycled one state per click: off -> once -> always -> off.
STOP_AFTER_OFF = 0     # playback advances to the next track when one ends, as it always did

STOP_AFTER_ONCE = 1    # stop when the current track ends, then the state returns to off

STOP_AFTER_ALWAYS = 2  # stop after every track until the button is clicked again

STOP_AFTER_STATE_NAMES = {STOP_AFTER_OFF: "off", STOP_AFTER_ONCE: "once", STOP_AFTER_ALWAYS: "always"}

STOP_AFTER_LABELS = {STOP_AFTER_OFF: "Off", STOP_AFTER_ONCE: "Once", STOP_AFTER_ALWAYS: "Always"}

STOP_AFTER_TOOLTIPS = {
    STOP_AFTER_OFF: "Stop After Current: Off - playback advances to the next track.\n"
                    "Click once: stop after this track.",
    STOP_AFTER_ONCE: "Stop After Current: Once - this track is the last one, then the button returns to Off.\n"
                     "Click again: keep stopping after every track.",
    STOP_AFTER_ALWAYS: "Stop After Current: Always - every track stops when it ends.\n"
                       "Click once: turn it off.",
}


# The formats the Format dropdown offers, and therefore the formats a download can be saved as. The rule
# for this list is strict: a format is only allowed if the tagger can write artist/title into it and
# read them back, because the player gets everything it displays out of those two tags.
DOWNLOAD_FORMATS = ("mp3", "m4a")

DEFAULT_DOWNLOAD_FORMAT = "mp3"


# The same list as file suffixes, for the passes that walk a folder.
TAGGABLE_EXTENSIONS = {f".{fmt}" for fmt in DOWNLOAD_FORMATS}


# Audio extensions the local file browser and the sync scan accept.
AUDIO_EXTENSIONS = {'.mp3', '.flac', '.wav', '.m4a', '.ogg', '.opus', '.aac', '.wma', '.mka', '.aiff', '.alac', '.ape', '.wv'}


# The containers mutagen can read artist/title out of, measured against mutagen 1.48.1.
MUTAGEN_TAGGABLE_EXTENSIONS = {'.mp3', '.m4a', '.alac', '.flac', '.ogg', '.opus', '.wma', '.wv'}


# ============================================================
# ALBUM ART
# ============================================================
ART_SOURCES = ("apple", "deezer")

# Where a cover is allowed to come from, which is a Settings dropdown directly under the "Fetch album
# art" box and a command-line flag (`--art-source`) beside it. `apple-first` is the middle of the two,
# and it is the one that reads a storefront's answer instead of its silence.
ART_SOURCE_AUTO = "auto"
ART_SOURCE_APPLE_FIRST = "apple-first"
ART_SOURCE_APPLE = "apple"
ART_SOURCE_DEEZER = "deezer"
ART_SOURCE_MODES = (ART_SOURCE_AUTO, ART_SOURCE_APPLE_FIRST, ART_SOURCE_APPLE, ART_SOURCE_DEEZER)

# The dropdown's four rows, in the order a person reads them: the value stored in gui_config.json and
# carried to the renamer on the command line first, then the words.
ART_SOURCE_CHOICES = (
    (ART_SOURCE_AUTO, "Auto  (Apple, then Deezer)"),
    (ART_SOURCE_APPLE_FIRST, "Apple first  (Deezer only for what Apple can't find)"),
    (ART_SOURCE_APPLE, "Apple only"),
    (ART_SOURCE_DEEZER, "Deezer only"),
)
ART_SOURCE_PHRASES = {ART_SOURCE_AUTO: "Apple, then Deezer",
                      ART_SOURCE_APPLE_FIRST: "Apple first, Deezer only for what Apple cannot find",
                      ART_SOURCE_APPLE: "Apple only",
                      ART_SOURCE_DEEZER: "Deezer only"}

# The same settings spelled the ways a hand at a terminal spells them.
_ART_SOURCE_SPELLINGS = {
    "auto": ART_SOURCE_AUTO,
    "apple": ART_SOURCE_APPLE,
    "appleonly": ART_SOURCE_APPLE,
    "applefirst": ART_SOURCE_APPLE_FIRST,
    "applefirstonly": ART_SOURCE_APPLE_FIRST,
    "deezer": ART_SOURCE_DEEZER,
    "deezeronly": ART_SOURCE_DEEZER,
}


def normalize_art_source(value):
    """One of `ART_SOURCE_MODES` out of whatever a settings file, an imported package or a command line
    held.
    """
    folded = "".join(char for char in str(value if value is not None else "").strip().lower()
                     if char.isalnum())
    return _ART_SOURCE_SPELLINGS.get(folded, ART_SOURCE_AUTO)


def art_source_words(value):
    """The provider setting in the words this program shows a person - the dropdown's own words are
    `ART_SOURCE_CHOICES`, and this is the same settings said once, for a console line.
    """
    return ART_SOURCE_PHRASES[normalize_art_source(value)]


# The picture size Apple is asked for. The phone's own number, chosen there because it is a cover on a
# phone and not a download; the desktop writes what the service gives at this size rather than taking
# Apple's own 100 px thumbnail or its 3000 px master.
ART_PICTURE_SIZE = 600

# Anything that arrives bigger than this is scaled down to fit inside it (never up): a storefront's own
# master size, or a JPEG a person dropped in by hand with a tag editor.
ART_MAX_PIXELS = 900

# A cover stays a JPEG at this quality. A PNG of a photograph measured 823,781 B against 140,482 B for
# the same 600x600 image at q85 on this machine, and a cover is a photograph; a PNG is kept only when it
# carries real transparency.
ART_JPEG_QUALITY = 85

# The ceiling on a downloaded body, and the guard against a service answering a picture request with
# something that is not a picture at all.
ART_MAX_BODY_BYTES = 10 * 1024 * 1024

# Timeouts, in seconds. Connect is what a service that has stopped answering costs; read is what a CDN
# that has started sending and stalled costs.
ART_CONNECT_SECONDS = 10
ART_READ_SECONDS = 15

# The gap kept between asks of one service.
ART_PACING_SECONDS = 0.4

# A storefront that said it is at its limit is not asked about every track after that, and not given up
# on either. The chain sets it aside and asks it one question this many lookups later, to find out
# whether the limit has lifted - and it comes back into the chain the moment it actually answers.
ART_SOURCE_RETRY_TRACKS = 10

# The other half of what a limit costs. When there is a second storefront behind the one that refused,
# setting it aside is cheap: the folder keeps getting covers from the other one while it sits out
# `ART_SOURCE_RETRY_TRACKS` tracks.
ART_LIMIT_MIN_SECONDS = 5.0
ART_LIMIT_POLL_SECONDS = 20.0
ART_LIMIT_COOL_OFF_SECONDS = 60.0
ART_LIMIT_GROWTH = 3.0
ART_LIMIT_WAIT_SECONDS = 300.0
ART_LIMIT_REST_SECONDS = 300.0
ART_LIMIT_MAX_ROUNDS = 4

# How many ranked answers a search is asked for. The gate wants a few to choose between, and no more.
ART_SEARCH_LIMIT = 5

# "come back later", in the codes that say it. Two of them are the codes everybody says it with; the 403
# is there because it is how Apple's own CDN answers a folder that has asked too fast - a refusal to
# answer, and not one word about the recording that was asked about.
ART_RATE_LIMIT_CODES = (403, 429, 503)

# The two codes that are a sentence about the *recording* rather than about the service answering: 200 -
# whose body still has to be the shape a search was asked for, which `_looks_like_answer_body` below
# decides - and 404, which is a search address that says there is nothing behind it.
ART_ANSWER_CODES = (200, 404)

# The longest a file's own name is allowed to be when it is the title a cover is looked up by. A name
# longer than this is a filename, and a cover looked up by a filename that long finds nothing.
ART_NAME_LIMIT = 48

# Every ask arrives named. A storefront answers a caller it cannot name the way a shop answers a hand it
# cannot see, and the address put here is the one the people who run the services can reach, which is
# the whole point of a User-Agent.
ART_USER_AGENT = "yt-msd-desktop/%s (https://github.com/%s)" % (APP_VERSION, UPDATE_REPO)

# The desktop's own cover cache, in a folder it owns and creates under the person's home folder - beside
# the `~/.yt-msd/` the phone writes its own covers into, and deliberately not beside the program: an exe
# is replaced and a library is not.
ART_HOME_FOLDER = ".yt-msd"
ART_CACHE_FOLDER = "artwork"
ART_CACHE_INDEX = "index.json"
ART_CACHE_SUFFIX = ".jpg"
ART_CACHE_KEY_HEX_DIGITS = 40
