# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.constants).

# Internal version number - the numeric part of the latest GitHub release tag.
# (RELEASE-4.0 is tagged as "RELEASE-4.0" and read here as "4.0":
# _extract_version_number() reduces both sides to their numbers before comparing
# them, so a tag is still recognised as this version or as a newer one. The same
# numbers are what build_gui_exe.py puts in the installer and in the version
# resource of the exe, so the app, the setup program and the file's own
# Properties dialog all report one version.)
APP_VERSION = "4.2"


# GitHub repository whose releases page is polled for newer versions.
UPDATE_REPO = "therealMKD/yt-msd"


# Which file of a release this copy of yt-msd downloads depends on how it is being
# run: the packaged exe is updated with its setup program, a copy started from the
# source is updated with the new source file written over the one being run.
INSTALLER_ASSET = "yt-msd-setup.exe"   # what the packaged exe looks for on a release

SOURCE_ASSET = "yt-msd-gui.pyw"        # what a copy started from the source looks for


# How a downloaded update gets applied, reported to UpdateReadyDialog and used by
# _launch_swap_helper:
UPDATE_MODE_INSTALLER = "installer"  # run the downloaded setup program; this file is left alone

UPDATE_MODE_REPLACE = "replace"      # the download was written over the file being run

UPDATE_MODE_SWAP = "swap"            # keep both files, delete this one, launch the new one


# The captions the play button carries, and the one place they are set (_update_play_button).
# Play and Pause are the codes that button has always used; Replay is the state the button
# takes when the media on the player has run to its end and nothing was started after it - a
# media libVLC can no longer seek, scrub or resume, so the only thing a press can mean is
# "this track again, from the top". U+E72C rather than the published MDL2 chart's own "Replay"
# (U+E76A) for the same reason the stop-after button avoids a private-use codepoint (see the
# comment where that button is built): U+E76A has no glyph in this machine's copy of the font
# and Qt would draw an empty box. U+E72C was drawn at the size the button uses and looked at
# to confirm it reads as "start this again".
#
# U+F5B0 rather than the chart's "Play" (U+E768), because the one the chart prints draws as an
# outlined triangle - the triangle of a play button, on a black disc, on every media control the
# listener has ever pressed, and a hollow one reads as a button that has not been given anything
# to play yet. The two codepoints are drawn at the 30 px the player bar's rule asks for, and both
# are 19x26 px of ink; the outline holds 162 of those pixels and the solid one holds 272, which
# is the whole of the difference. U+E769 "Pause" is already solid, so it stays.
PLAY_GLYPH = "\uF5B0"

PAUSE_GLYPH = "\uE769"

REPLAY_GLYPH = "\uE72C"


# The captions of the two buttons either side of the play button, and the same hollow-to-solid
# change: U+E892 / U+E893 are the chart's "Previous" / "Next" and draw as an outlined triangle
# standing next to a bar, U+F8AC / U+F8AD are the same pair drawn solid. Measured at the 20 px
# those rules ask for, the outlined pair is 24x22 px holding 202 pixels of ink and the solid pair
# is 25x26 holding 362 - so the buttons gain weight without changing shape, and the pair stays a
# mirrored pair. (check_glyphs.py G12a is what fails if this machine's icon font ever loses them.)
PREV_GLYPH = "\uF8AC"

NEXT_GLYPH = "\uF8AD"


# The command-line flags that mean "this copy is the MP3 renamer, not the player". With any of
# them the program never builds a window, never claims the single-instance name and never starts a
# watcher: it runs the renamer CLI and that is the whole of it. The CLI is interactive, so the
# installed exe allocates a console window for the copy first (see run_renamer in the launcher
# build_gui_exe.py writes) and the .pyw relies on the terminal it was started from.
#   --renamer / -r   the flags the GUI hands to a second copy of itself when a download batch ends
#                    with "run the renamer" (see run_mp3_renamer), and the ones a terminal has
#                    always been able to ask for.
#   -renameronly     the same job spelled out, for a shortcut or a command line that wants a name
#                    saying exactly what it opens. Every dash-and-hyphen shape of that word is
#                    taken - `--renameronly`, `-renameronly`, `--Renamer_Only` - because a hand
#                    typing a flag it half-remembers is not choosing between one dash and two, and
#                    the mistake it produces looks nothing like a typo: the copy opens the player
#                    instead, finds a copy already open, and exits as if it had done something.
#   -renamer         the same thing said about `--renamer` itself, which is how a hand that types
#                    one dash in front of every other word types it here too.
# The folder to work on is the argument after the flag. Left out, the renamer's own prompt asks for
# it - a folder picker first, and a path typed in if that picker is declined.
#
# This tuple is the whole of the answer only for words that NAME the job. The renamer's own switches
# - `--sub`, `--norm`, `--art` - name the same job without being spelled here, and are answered by
# cli_help.starts_the_renamer, which is the question both dispatchers really ask.
RENAMER_ONLY_FLAGS = ("--renamer", "-r", "-renameronly", "--renameronly")


def is_renamer_only_arg(arg):
    """Whether one command-line word names the renamer job on its own, however it is spelled.

    `--renamer` and `-r` are matched exactly: that pair is what the GUI puts on a second copy of
    itself when a batch ends (see run_mp3_renamer), written by code rather than typed by a hand. The
    spelled-out words are folded - leading dashes, inner hyphens, underscores and case all off - so
    it works whichever way it arrives. `-renamer` is folded with them rather than matched beside
    them, because a hand that types one dash types it into every word and the mistake it makes is
    the loud one: the copy opens the player, finds a window already open, hands the word to it and
    quits as if it had done the job. See RENAMER_ONLY_FLAGS for what a match is worth.
    """
    if arg in ("--renamer", "-r"):
        return True
    return str(arg or "").lower().lstrip("-").replace("-", "").replace("_", "") in ("renamer",
                                                                                     "renameronly")


# The words that mean "tell me what the flags are and stop". They are answered by the launcher and
# by the entry block, ahead of every other branch - before the renamer branch, so a command line
# that asks for help does not open a console to be asked which folder it meant - and the copy ends
# there with exit code 0, because asking how a program is spelled is not an error.
#   --help   the word everyone types
#   -help    the same word with one dash, which is what a Windows program has always answered
#   -h       the two characters a hand reaches for
HELP_FLAGS = ("--help", "-help", "-h")


def is_help_arg(arg):
    """Whether one command-line word asks for the flag list, however it is spelled.

    Folded the same way is_renamer_only_arg folds its word - leading dashes and case off - so
    `--help`, `-help`, `-h` and `--HELP` are one flag. Only the bare word matches: a folder path a
    person typed is never mistaken for a request for help, and the mistake it would cause is a
    list printed instead of the job asked for.
    """
    return str(arg or "").lower().lstrip("-").replace("_", "") in ("help", "h")


# The word that says "this console job came from the window, and the window is owed a new copy".
# `run_mp3_renamer` puts it on the child's command line and closes this copy: a renamer re-tags and
# re-encodes files in the download folder, and a window still open beside it is a second copy of the
# same program with one folder between them - watching it, hosting it, playing files out of it. The
# renamer reads the word as it finishes and starts a fresh window (see subproc.reopen_program_window),
# so the program the person closed comes back when the console goes. Typed into a terminal by itself
# it asks for nothing, and the copy opens the window - which is what a person who typed it expected.
#   --gui   the word, folded like every other one here: `-gui` and `-GUI` are the same word.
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


# The formats the Format dropdown offers, and therefore the formats a download can
# be saved as. The rule for this list is strict: a format is only allowed if the
# tagger can write artist/title into it and read them back, because the player gets
# everything it displays out of those two tags. Three formats used to be on this
# list and are off it on purpose, each verified against mutagen:
#   .aac  - a raw ADTS bitstream with no tag container of any kind.
#   .wav  - RIFF/PCM. mutagen opens it but gives it no tag API at all, so the
#           tagger has nowhere to put an artist or a title.
#   .flac - taggable, but only through Vorbis comments, which is a different tag
#           system from the ID3/MP4 path this tagger uses.
# All three are still in AUDIO_EXTENSIONS below, so a file someone already downloaded
# in one of them stays visible and playable - it can just no longer be produced. The
# two that are left are the two the whole pipeline actually supports: MP3 (ID3v2) and
# M4A (MP4 atoms). M4A is the same AAC codec, so no codec was ever lost, only the
# containers that could not carry a tag.
DOWNLOAD_FORMATS = ("mp3", "m4a")

DEFAULT_DOWNLOAD_FORMAT = "mp3"


# The same list as file suffixes, for the passes that walk a folder. Derived from
# DOWNLOAD_FORMATS so that a format cannot be offered in the dropdown without also
# being handled by the rename/tag/normalize/silence-trim passes, which is how aac,
# flac and wav ended up downloadable-but-never-taggable in the first place.
TAGGABLE_EXTENSIONS = {f".{fmt}" for fmt in DOWNLOAD_FORMATS}


# Audio extensions the local file browser and the sync scan accept. This is wider
# than DOWNLOAD_FORMATS on purpose: it also covers files that are already sitting in
# someone's library, including .aac files downloaded by older versions of the app,
# which should stay visible and playable even though they can no longer be produced.
AUDIO_EXTENSIONS = {'.mp3', '.flac', '.wav', '.m4a', '.ogg', '.opus', '.aac', '.wma', '.mka', '.aiff', '.alac', '.ape', '.wv'}


# The containers mutagen can read artist/title out of, measured against mutagen 1.48.1.
# Everything else on AUDIO_EXTENSIONS is outside this set for a reason: .aac is a raw
# ADTS bitstream with no tag container, .wav and .aiff open fine but mutagen gives them
# no tag API, and .mka and .ape are formats mutagen will not open at all. Those keep
# going to ffprobe for their tags, exactly as they did before.
MUTAGEN_TAGGABLE_EXTENSIONS = {'.mp3', '.m4a', '.alac', '.flac', '.ogg', '.opus', '.wma', '.wv'}


# ============================================================
# ALBUM ART
# ============================================================
# The phone app has asked these same services since 4.0.15 (android/app/src/main/kotlin/
# mkd/ytmsd/phone/Artwork.kt), so the desktop does not invent a second opinion: it copies the
# chain, the pacing, the four answers and the gate, and it keys a cover by the same two names the
# phone keys by - artist and title, not artist and album - because nothing in this program has ever
# written an album tag, and the same recording kept in two shapes on two PCs is one cover.
#
# Two of the phone's three services, and not the third. The desktop ran MusicBrainz and its Cover Art
# Archive behind the two storefronts for a release, and a folder of a few hundred files is what taught
# the difference: four asks a second apart per recording was the whole cost of a pass, one 503 out of
# those asks was enough to take every recording after it out of the run, and the pictures it did bring
# back were the ones a person corrected by hand most often - a release search answers with the releases
# no storefront ever sold, which is also the releases nobody is listening to. The two storefronts answer
# in one ask each, and a recording neither of them has a picture of is a recording this pass skips
# rather than one it goes hunting for a third way. This tuple is the whole of the chain.
ART_SOURCES = ("apple", "deezer")

# Where a cover is allowed to come from, which is a Settings dropdown directly under the "Fetch album
# art" box and a command-line flag (`--art-source`) beside it. `auto` is the chain above, and the two
# single-storefront settings exist because the two storefronts are not the same picture: Apple serves
# the artwork its own storefront shows a person browsing, Deezer serves a 500 px cover of its own
# crop, and a person who has decided which one he wants on his files should get that one and only
# that one - not the other one for the tracks the first has nothing to say about.
#
# `apple-first` is the middle of the two, and it is the one that reads a storefront's answer instead
# of its silence. Like `apple` it asks Apple alone and waits Apple out when Apple says it is at its
# limit; unlike `apple` it then asks Deezer - about one kind of recording and exactly one. That kind
# is the recording Apple was asked about, answered, and said it has nothing for. A refusal is not a
# "no": a storefront at its limit, a storefront that answered with a block page, and a storefront
# still sitting out its interval have none of them said anything about this recording, so Deezer is
# not asked in their place. `auto` reads any empty hand as permission to knock on the second door;
# this setting reads only a real "I have looked and I do not have it" that way.
ART_SOURCE_AUTO = "auto"
ART_SOURCE_APPLE_FIRST = "apple-first"
ART_SOURCE_APPLE = "apple"
ART_SOURCE_DEEZER = "deezer"
ART_SOURCE_MODES = (ART_SOURCE_AUTO, ART_SOURCE_APPLE_FIRST, ART_SOURCE_APPLE, ART_SOURCE_DEEZER)

# The dropdown's four rows, in the order a person reads them: the value stored in gui_config.json
# and carried to the renamer on the command line first, then the words. `art_source_words()` below is
# the same settings in the shorter shape the renamer's console line uses, so the box and the
# console cannot tell a person two different stories about one setting.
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

# The same settings spelled the ways a hand at a terminal spells them. The dropdown writes the value;
# somebody typing `--art-source` copies a word out of the label he just read - `appleonly`,
# `apple-first`, `Apple First` - and every one of those is the choice he was looking at, not a run
# that quietly fell back to `auto` and fetched covers from a storefront he had just excluded. So the
# fold below strips the letters a terminal puts between words (spaces, dashes, underscores) and the
# table answers the rest. Nothing here is a mode of its own: every value on the right of this table
# is already one of `ART_SOURCE_MODES`.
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
    """One of `ART_SOURCE_MODES` out of whatever a settings file, an imported package or a command
    line held. Anything this copy does not know - a blank, a word from a newer yt-msd, a number - is
    answered with `auto`, which is the chain this program has always run: a provider nobody chose must
    never become a folder that silently fetches nothing. Spelling is folded out first, so the label's
    own words are accepted; meaning is not folded at all, because a word that means a different
    storefront is not a near miss and must not be guessed at."""
    folded = "".join(char for char in str(value if value is not None else "").strip().lower()
                     if char.isalnum())
    return _ART_SOURCE_SPELLINGS.get(folded, ART_SOURCE_AUTO)


def art_source_words(value):
    """The provider setting in the words this program shows a person - the dropdown's own words are
    `ART_SOURCE_CHOICES`, and this is the same settings said once, for a console line."""
    return ART_SOURCE_PHRASES[normalize_art_source(value)]


# The picture size Apple is asked for. The phone's own number, chosen there because it is a cover on
# a phone and not a download; the desktop writes what the service gives at this size rather than
# taking Apple's own 100 px thumbnail or its 3000 px master.
ART_PICTURE_SIZE = 600

# Anything that arrives bigger than this is scaled down to fit inside it (never up): a storefront's own
# master size, or a JPEG a person dropped in by hand with a tag editor.
ART_MAX_PIXELS = 900

# A cover stays a JPEG at this quality. A PNG of a photograph measured 823,781 B against 140,482 B
# for the same 600x600 image at q85 on this machine, and a cover is a photograph; a PNG is kept only
# when it carries real transparency.
ART_JPEG_QUALITY = 85

# The ceiling on a downloaded body, and the guard against a service answering a picture request with
# something that is not a picture at all.
ART_MAX_BODY_BYTES = 10 * 1024 * 1024

# Timeouts, in seconds. Connect is what a service that has stopped answering costs; read is what a
# CDN that has started sending and stalled costs.
ART_CONNECT_SECONDS = 10
ART_READ_SECONDS = 15

# The gap kept between asks of one service. The two storefronts are public searches that ask only to be
# named and not hammered, and the gap is measured from when that service was last asked rather than from
# the start of this lookup - a limit a service states is a rate, and a folder walked as fast as a loop
# can walk it is ten asks inside one second if nothing spaces them.
ART_PACING_SECONDS = 0.4

# A storefront that said it is at its limit is not asked about every track after that, and not given up on
# either. The chain sets it aside and asks it one question this many lookups later, to find out whether the
# limit has lifted - and it comes back into the chain the moment it actually answers. The number is this
# rather than never because Deezer, the flakier of the two and the last ask there is, has the deeper
# catalogue: a chain that stopped asking it for the rest of a folder wrote off the storefront it most needs
# for one bad minute, and gave up the Japanese pressings and the soundtracks that Apple never listed. It is
# this rather than every track because a service that has just said "come back later" should not be leaned
# on, and a folder walked as fast as a loop walks it is four hundred leans a minute. Ten tracks, one ask,
# and the cache never hears about a recording whose answer is still only half in.
ART_SOURCE_RETRY_TRACKS = 10

# The other half of what a limit costs. When there is a second storefront behind the one that refused,
# setting it aside is cheap: the folder keeps getting covers from the other one while it sits out
# `ART_SOURCE_RETRY_TRACKS` tracks. When there is no second storefront there is nobody to hand the track
# to - the answer is either a cover from that storefront or no cover at all, so setting it aside costs
# the folder. Instead the pass keeps quiet, asks the same recording again, and keeps the folder moving the
# moment the limit lifts. The rest at the end of this block is kept whatever the setting says.
#
# What "keep quiet" means is the whole of this, and it was measured rather than guessed. Probing Apple's
# search on the 31st of December 2026 - 60 asks, then knocking every 5 s through the block that followed,
# then flooding it again after waiting it out - found that a block knocked on every few seconds does not
# lift: after two and a half minutes of one knock every five seconds it was still answering 403, one
# request in twenty-odd seconds slipping through, which is the forty- and sixty-second wait in front of a
# single file that this rule used to produce. The same asks, after sixty seconds of saying nothing at all,
# went through twelve out of twelve. A throttled storefront is not being asked too many questions, it is
# being asked too soon after the last one, and the only wait that gets the folder moving is long enough to
# be a different conversation. So the waits grow, and the second one is the measured window.
#
# `ART_LIMIT_POLL_SECONDS` is the wait when the refusal did not name one; a refusal that does name one is
# obeyed, within `ART_LIMIT_MIN_SECONDS` and `ART_LIMIT_COOL_OFF_SECONDS`. Every wait after the first is
# `ART_LIMIT_GROWTH` times the one before it and never less than `ART_LIMIT_COOL_OFF_SECONDS`, so a
# storefront that named nothing is waited out at 20 s, then a minute, then three - and a store that asked
# for six seconds is waited out at six, then a minute, then three: the same quiet, reached faster.
# `ART_LIMIT_WAIT_SECONDS` is how long one round of that lasts about one recording.
#
# A round running out is not the end of the file - not in the three settings that wait, which are the three
# where a timeout would otherwise cost that file its cover. `ART_LIMIT_REST_SECONDS` is the quiet kept next:
# longer than any single wait in the ladder, and on the measurement above long enough to be a different
# conversation with the service rather than one more knock in the same one. When it is over, the same file
# is asked again from the top of the chain - every storefront back in it, the first rung of the ladder
# again, the set-aside counters back to zero. As many times as it takes, because a file that went uncovered
# on somebody's bad minute is a file the next run has to be run over for, and the next run can find that
# same bad minute waiting for it.
#
# `ART_LIMIT_MAX_ROUNDS` is the one thing put a limit on, and it is there for the case where the limit is
# not going to lift: a refusal that survives `ART_LIMIT_MAX_ROUNDS` whole goes at one file is not a throttle
# any more, and a storefront that will not answer about this recording will not answer about the three
# hundred behind it either. What ends there is the run, said out loud - not the file. The covers already
# fetched are in the files, nothing was written down about the ones that were not, and the next run starts
# again from the first file that is still bare. `0` is the setting that waits forever and leaves the
# decision to the person standing in front of the console.
#
# `auto` keeps the rule it has always had: a refused storefront is set aside, the standing one keeps
# answering for the folder, and the set-aside door is asked one question every `ART_SOURCE_RETRY_TRACKS`
# tracks. It is the one setting where a refusal never costs a file its cover by itself - and a folder that
# stopped five minutes at a time on the one recording Deezer has never heard of is a folder that never
# finished. Every wait and every rest is said on the console as it happens, because a renamer that prints
# nothing for four minutes is a renamer a person turns off.
ART_LIMIT_MIN_SECONDS = 5.0
ART_LIMIT_POLL_SECONDS = 20.0
ART_LIMIT_COOL_OFF_SECONDS = 60.0
ART_LIMIT_GROWTH = 3.0
ART_LIMIT_WAIT_SECONDS = 300.0
ART_LIMIT_REST_SECONDS = 300.0
ART_LIMIT_MAX_ROUNDS = 4

# How many ranked answers a search is asked for. The gate wants a few to choose between, and no more.
ART_SEARCH_LIMIT = 5

# "come back later", in the codes that say it. Two of them are the codes everybody says it with; the
# 403 is there because it is how Apple's own CDN answers a folder that has asked too fast - a refusal
# to answer, and not one word about the recording that was asked about. An answer in any of them is
# remembered as nothing at all - see the cache's rule about what is never written down.
ART_RATE_LIMIT_CODES = (403, 429, 503)

# The two codes that are a sentence about the *recording* rather than about the service answering: 200
# - whose body still has to be the shape a search was asked for, which `_looks_like_answer_body` below
# decides - and 404, which is a search address that says there is nothing behind it. Every other code
# says something about the service and nothing about the recording: a 500, a 502, a login page
# redirected onto, a 400 from an address this build got wrong. Those are never written into the cache
# as "this recording has no cover", never counted as a storefront having finished its search, and -
# under the `apple-first` setting - never taken as the "Apple does not have it" that lets the second
# storefront be asked about a file the first one was only failing to answer.
ART_ANSWER_CODES = (200, 404)

# The longest a file's own name is allowed to be when it is the title a cover is looked up by. A name
# longer than this is a filename, and a cover looked up by a filename that long finds nothing.
ART_NAME_LIMIT = 48

# Every ask arrives named. A storefront answers a caller it cannot name the way a shop answers a hand
# it cannot see, and the address put here is the one the people who run the services can reach, which is
# the whole point of a User-Agent.
ART_USER_AGENT = "yt-msd-desktop/%s (https://github.com/%s)" % (APP_VERSION, UPDATE_REPO)

# The desktop's own cover cache, in a folder it owns and creates under the person's home folder -
# beside the `~/.yt-msd/` the phone writes its own covers into, and deliberately not beside the
# program: an exe is replaced and a library is not. The key a recording's cover is kept under is a
# SHA-1 of "artist\ntitle" lower-cased, so a phone and a PC name one recording identically while
# neither reads the other's folder - the file itself is what carries a cover between machines.
ART_HOME_FOLDER = ".yt-msd"
ART_CACHE_FOLDER = "artwork"
ART_CACHE_INDEX = "index.json"
ART_CACHE_SUFFIX = ".jpg"
ART_CACHE_KEY_HEX_DIGITS = 40
