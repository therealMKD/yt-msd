# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.cli_help).
#
# The one place the words that explain yt-msd's command line exist.

import sys

from yt_msd.constants import (APP_VERSION, ART_CACHE_FOLDER, ART_HOME_FOLDER, HELP_FLAGS,
                              REOPEN_GUI_FLAGS, RENAMER_ONLY_FLAGS, TAGGABLE_EXTENSIONS,
                              is_help_arg, is_renamer_only_arg, is_reopen_gui_arg)


# What the program is called on a command line, both ways it is started. The exe is what a person has
# installed and what a shortcut names; the source line is what a terminal in this repo runs.
PROGRAM_EXE = "yt-msd-gui.exe"
SOURCE_COMMAND = 'python "GUI Source Code/yt-msd-gui.pyw"'

# What the program is, in the words it uses for itself. The renamer's banner calls itself an
# "Interactive MP3/M4A Renamer, Tagger & Loudness Normalizer"; this is the whole copy of the program.
_TAGLINE = "downloader, player, phone sync, renamer and loudness normalizer"

# The words on the flag list that are not switches: the folder the renamer works on, and the row that
# says what starting the program with nothing at all means. They are excluded from the switch names a
# typed startup tag is checked against - a folder is never given a second dash.
_POSITIONAL_WORDS = ("folder", "(nothing)")


def _flag_rows():
    """Every flag the program answers, in the order a person meets them on a command line."""
    renamer_flags = ", ".join(RENAMER_ONLY_FLAGS)
    help_flags = ", ".join(HELP_FLAGS)
    audio_formats = " ".join(sorted(TAGGABLE_EXTENSIONS))
    return [
        ("(nothing)",
         "open the window: the player, the downloader and the phone sync."),
        (help_flags,
         "this list, then stop. No window, no tray icon, no watchers."),
        ("--console",
         "open the window and a console with it, which is how an error in\n"
         "                       the installed program is read the way it is read from source."),
        ("--trace, -v, --trace=all",
         "that same console, plus a running account of every ffmpeg,\n"
         "                       ffprobe and yt-dlp command this copy starts. `=all` adds the\n"
         "                       ffprobe that asks about every local file."),
        (renamer_flags,
         "the renamer in a console window, and no window of its own. The\n"
         "                       folder it works on follows the flag; left out, a folder picker\n"
         "                       asks - raised in front - then a path typed at the console.\n"
         "                       Every switch below belongs to that console, and starts it on\n"
         "                       its own: -sub and --norm are the renamer's words, so a copy\n"
         "                       started with one of them runs the renamer rather than opening\n"
         "                       a window that has no use for the word."),
        ("folder",
         "the folder the renamer works on. Files it reads: " + audio_formats + "."),
        ("--norm=on|off|ask",
         "loudness normalization: always, never, or ask each run (ask)."),
        ("--auto",
         "accept every rename the program predicts, without asking."),
        ("--silence-pad=SECONDS",
         "silence added at the end of each normalized file (default 2.0)."),
        ("--silence-trim=on|off",
         "trim the silence at the start and end of each file (on)."),
        ("--norm-threads=N",
         "worker threads for the loudness pass and for cutting MusicBee's\n"
         "                       clips (default half the cores)."),
        ("--custom-norm-cmd=CMD",
         "replace only the loudnorm part of the ffmpeg -af chain. The\n"
         "                       silence trim is built around it and is unaffected."),
        ("--art",
         "album art and nothing else: a picture for every file in the folder\n"
         "                       that has none. No renames, no tags, no loudness, no trim and\n"
         "                       no questions. Takes no value, so the folder follows it. Alone\n"
         "                       on a line it opens that console by itself - `-art D:\\Music` is\n"
         "                       the whole command."),
        ("--fetch-art=on|off",
         "run, or do not run, the album-art pass at the end of a normal run\n"
         "                       (on). This is the Settings box on the command line."),
        ("--art-source=auto|apple-first|apple|deezer",
         "which storefront a cover is looked up from. Left out, this is the\n"
         "                       choice in the window's Settings - `auto` where there is no\n"
         "                       settings file beside the program to read. apple and deezer ask that\n"
         "                       one storefront alone, so nothing is ever fetched from the other,\n"
         "                       and a rate limit is waited out in front of the file instead of\n"
         "                       being walked past - there is nobody to walk past to. apple-first\n"
         "                       asks Apple first and Deezer about one kind of song only: the one\n"
         "                       Apple was asked about and answered 'I have nothing for that'. A\n"
         "                       limit, an error or a block page off Apple is waited out the same\n"
         "                       way - not answered with Deezer's picture of a song Apple may well\n"
         "                       have."),
        ("--art-names=on|off",
         "write, or leave alone, the album name that arrives with a cover.\n"
         "                       On (the default) writes the name of the record a cover came off\n"
         "                       into a file that names no album of its own; a file that already\n"
         "                       names an album is never told what its album is called. Off writes\n"
         "                       pictures and touches no tag at all, which is what a collection\n"
         "                       whose storefront names come out sloppy asks for. The name the\n"
         "                       storefront gave is kept in the cover cache either way, so a box\n"
         "                       turned back on names a cover out of an answer this machine\n"
         "                       already has. This is the Settings box on the command line."),
        ("--redo-art",
         "look every cover up again and write it again, over the one a file\n"
         "                       already has. Left out, the pass never opens a file that already\n"
         "                       carries a picture, which is the rule this pass is mostly there to\n"
         "                       keep - so this is the one flag that asks to have forty files\n"
         "                       rewritten. `-redoart` in a Settings box. Alone, it is the covers\n"
         "                       and nothing else; beside --renamer, it redoes the covers at the\n"
         "                       end of a full run instead."),
        ("--clip",
         "make MusicBee's start and end times real, and\n"
         "                       nothing else. Those two times live in MusicBee's\n"
         "                       library and never in the file, so a track that starts\n"
         "                       at 0:12 on this computer starts at 0:00 on the phone,\n"
         "                       in the car, and on anybody else's copy - until this\n"
         "                       pass cuts the file. It reads the report that\n"
         "                       Tools > yt-msd clip writes inside MusicBee, prints\n"
         "                       every file it would cut and every file it refuses to\n"
         "                       touch and why, asks, then re-encodes the audio of each\n"
         "                       one to the exact second asked for (a video's picture\n"
         "                       stream is copied, not re-encoded, so only its audio\n"
         "                       lands exactly). No renames, no tags, no loudness, and\n"
         "                       no folder to name - the report names the files, and it\n"
         "                       names the whole library. `-clip` in a Settings box."),
        ("--repair",
         "one folder brought back in line with MusicBee,\n"
         "                       in five steps: ask MusicBee which files it clips, name\n"
         "                       every file after the artist and title it carries, fetch\n"
         "                       the covers and album names that are missing, cut\n"
         "                       MusicBee's start and end times into the files for real\n"
         "                       (printing the plan and asking first, since that half\n"
         "                       cannot be undone), then check the loudness. MusicBee is\n"
         "                       started if it is installed and shut; if it is not\n"
         "                       installed at all the two clip steps are skipped and the\n"
         "                       rest of the run goes ahead. A file that already carries\n"
         "                       tags is renamed, a file without both halves is left\n"
         "                       alone, and a file whose name its tags already match is\n"
         "                       not touched. Normalized files are NOT re-encoded: one is\n"
         "                       only re-encoded when more than 0.1 dB of gain is still\n"
         "                       available to it - a file this program finished offers a\n"
         "                       hundredth of a dB, and 0.05 at the worst ever measured, while\n"
         "                       one that never went through anything offers three to eight.\n"
         "                       Cutting runs on as many threads as --norm-threads says. The\n"
         "                       summary ends by saying how long the run took, and what the\n"
         "                       folder was owed on average and at its most. Takes the\n"
         "                       folder, and -sub, --norm, --art-names and --art-source\n"
         "                       mean what they mean on any other run. --redo-art is\n"
         "                       ignored: a repair fills gaps, it does not choose again.\n"
         "                       `-repair` in a Settings box."),
        ("--sub",
         "the folders inside the folder too. Every pass of the run follows it\n"
         "                       - renaming, tagging, loudness and album art - and a file is\n"
         "                       renamed inside the folder it already lives in. Off by default,\n"
         "                       because a folder named Music that happens to hold the rest of the\n"
         "                       computer is not the folder he meant. `-sub` in a Settings box.\n"
         "                       Alone, it opens the renamer console too - the rename, the tags,\n"
         "                       the loudness and the album art of every folder inside."),
        ("--gui",
         "start the window again when this renamer console closes. The\n"
         "                       window puts it there itself when you press Run MP3 Renamer, and\n"
         "                       closes its own copy on the way - one program works a folder at\n"
         "                       a time. Nothing to type, and it is ignored by a window."),
        ("--from-musicbee",
         "the MusicBee plugin's own flag. Not for typing."),
    ]


def long_switch_names():
    """Every long switch the program answers, without its dashes and without its value."""
    names = []
    for row, _description in _flag_rows():
        for token in row.split(","):
            name = token.strip().lstrip("-").partition("=")[0].strip().lower().replace("_", "-")
            if name in _POSITIONAL_WORDS or not name or name in names:
                continue
            if name.replace("-", "").isalpha():
                names.append(name)
    return tuple(names)


def folded_switch_names():
    """Each canonical switch name, keyed by the spelling-independent fold of it.
    `--silence-pad` and `--silence_pad` and `-Silence-Pad` are one switch to a hand that half
    remembers it, and the fold that says so is the same one `is_renamer_only_arg` runs: dashes,
    inner hyphens, underscores and case off.
    """
    folded = {}
    for name in long_switch_names():
        folded.setdefault(name.replace("-", ""), name)
    return folded


def normalize_startup_tag(tag):
    """One startup tag, spelled the way the program spells it.
    The tags typed into the Settings box are written the way a hand writes them, and the shape a
    hand reaches for is one dash - `-art`, `-renameronly` - because that is how a flag looks on a
    shortcut.
    """
    text = str(tag or "").strip()
    if not text.startswith("-") or text.startswith("---"):
        return text
    name, equals, value = text.lstrip("-").partition("=")
    folded = name.lower().replace("_", "").replace("-", "")
    canonical = folded_switch_names().get(folded)
    if canonical and len(folded) > 1:
        return "--" + canonical + equals + value
    return text


def _startup_words(text):
    r"""One line of startup tags, cut into words, with a double quote taken as grouping only."""
    words = []
    word = []
    inside = False
    for char in str(text or ""):
        if char == '"':
            inside = not inside
            continue
        if char.isspace() and not inside:
            if word:
                words.append("".join(word))
                word = []
            continue
        word.append(char)
    if word:
        words.append("".join(word))
    return words


def split_startup_tags(text):
    """The tags one box holds, as the separate words a command line is built from."""
    return [normalize_startup_tag(word) for word in _startup_words(text)]


def fold_command_line(argv):
    """Every word this copy was started with, folded to the words this program answers."""
    words = list(argv or [])
    return words[:1] + [normalize_startup_tag(word) for word in words[1:]]


# The flag-list names that are NOT the renamer's to answer, and so must never be the reason a copy
# starts a console window.
_JOB_NEUTRAL_WORDS = ("help", "h", "console", "trace", "v", "gui")

# The two switches that ARE the album-art job by name.
_ART_ONLY_WORDS = ("art", "redoart")


def _switch_name(word):
    """One command-line word, folded to the name of the switch it is - or "" when it is not one.
    The same fold `normalize_startup_tag` runs: leading dashes, inner hyphens, underscores and case
    off.
    """
    text = str(word or "").strip()
    if not text.startswith("-") or text.startswith("---"):
        return ""
    name = text.lstrip("-").partition("=")[0].strip().lower().replace("_", "-")
    return name.replace("-", "")


def renamer_switch_names():
    """Every switch whose presence means the renamer console rather than the window.
    Read off `long_switch_names()`, which is read off the flag list itself, so a switch added to the
    renamer's parser and written into that list starts the console for free.
    """
    return tuple(name for name in long_switch_names()
                 if name.replace("-", "") not in _JOB_NEUTRAL_WORDS)


def starts_the_renamer(words):
    """Whether this command line asked for the renamer - by naming the job, or by naming its switches.
    `--renamer`, `-r` and every dash-shape of `renameronly` have always been the answer.
    """
    words = list(words or ())
    if any(is_renamer_only_arg(word) for word in words):
        return True
    answers = {name.replace("-", "") for name in renamer_switch_names()}
    return any(_switch_name(word) in answers for word in words)


def imply_art_switch(words):
    """The same words, with `--art` added when an art switch was the only job on the line.
    `--art` always means the art pass and nothing else, with or without `--renamer`.
    """
    words = list(words or ())
    if any(is_renamer_only_arg(word) for word in words):
        return words
    if not any(_switch_name(word) in _ART_ONLY_WORDS for word in words):
        return words
    return words + ["--art"]


def renamer_words(words):
    """The words to hand the renamer's parser: the art switch implied where it was meant, and the words
    that only name the job gone - which a copy already known to be the renamer has no use for.
    """
    return [word for word in imply_art_switch(words) if not is_renamer_only_arg(word)]


def wants_the_window_back(words):
    """Whether this console job came from a window that closed itself and is owed a new one."""
    return any(is_reopen_gui_arg(word) for word in words or ())


def without_the_window_word(words):
    """The words of a copy that opens the window, with `--gui` gone: it is said about the end of a console
    run, and a window has no console run to end - and Qt would be handed a flag of ours.
    """
    return [word for word in (words or ()) if not is_reopen_gui_arg(word)]


def ends_without_a_window(words):
    """Whether a copy started with these words ends with no program window on the screen.
    Two shapes do that, and they are the same hazard.
    """
    words = list(words or ())
    return any(is_help_arg(word) for word in words) or starts_the_renamer(words)


# What a startup-tags box may hold that is not the renamer's to answer. `--renamer` and its shapes say
# which job a copy has, and the copy started for the renamer has already been told; `--help` and its
# shapes end a copy where they appear, which would make the renamer a program that prints a flag list
# and closes;
_TAGS_NOT_FOR_THE_RENAMER = ("console", "trace", "gui")


def renamer_switches_from_startup_tags(text):
    """The switches a startup-tags box asks for, as the words the renamer's parser answers."""
    kept = []
    for word in split_startup_tags(text):
        if not word.startswith("--") or is_renamer_only_arg(word) or is_help_arg(word):
            continue
        name, _, _value = word[2:].partition("=")
        if name.strip().lower().replace("_", "").replace("-", "") in _TAGS_NOT_FOR_THE_RENAMER:
            continue
        if word not in kept:
            kept.append(word)
    return kept


def cli_help_text():
    """The whole flag list, as one block of text, ready to print."""
    lines = [
        "%s %s - %s" % (PROGRAM_EXE[:-len(".exe")], APP_VERSION, _TAGLINE),
        "",
        "  Usage:  %s [flags] [folder]" % PROGRAM_EXE,
        "  Source: %s [flags] [folder]" % SOURCE_COMMAND,
        "",
    ]
    # The two columns of this list are separated by whatever is left of the flag column plus this gap,
    # and four is what the widest row needs: the renamer's row spells itself out as four comma-separated
    # flags, so the column is that wide, and two spaces after it reads as `--renameronly the renamer in
    # a console window` - one sentence, and the wrong one.
    gap_flags = 4
    width = max(len(row[0]) for row in _flag_rows())
    gap = " " * (2 + width + gap_flags)
    rows = list(_flag_rows())
    for _row, (flag, description) in enumerate(rows):
        first, _, rest = description.partition("\n")
        lines.append("  %-*s%s%s" % (width, flag, " " * gap_flags, first))
        for follow in rest.split("\n") if rest else []:
            # Continuation lines line up under the first description, whatever the widest flag is.
            lines.append(gap + follow.lstrip())
        if _row < len(rows) - 1:
            # And a flag is separated from the flag under it, because most of these descriptions wrap
            # onto a second and third line. Run together, a list of wrapped rows reads as one long
            # paragraph, and the flag at the head of each block - the only part anybody is hunting for -
            # is the part the eye loses on the way.
            lines.append("")
    lines.extend([
        "",
        "  Three things that are always true of the album-art pass:",
        "",
        "    A file that already carries a picture is not opened, and a recording",
        "    the folder found no cover for is not asked about again - unless the run",
        "    was given --redo-art, which is the one flag that asks for both rules back.",
        "",
        "    A cover is never taken from a service whose answer is not about that",
        "    recording: the artist has to be the file's artist and the title the",
        "    file's title, once the (Remastered 2021) and [Official Video] come off.",
        "",
        "    An album name is written only into a file that names no album of its own,",
        "    and only from the same answer the cover came from - it is never asked for",
        "    on its own, and it never overwrites a name the file already carried.",
        "",
        "  Covers are kept under ~/%s/%s/ - beside your home folder, because"
        % (ART_HOME_FOLDER, ART_CACHE_FOLDER),
        "  an exe is replaced and a library is not.",
        "",
    ])
    return "\n".join(lines)


# The words that keep open a console this copy opened for itself. The launcher inside the installed exe
# says the same words (see build_gui_exe.py), restated there rather than shared for the same reason it
# restates HELP_FLAGS: that half has to work before any of this package can be imported.
CLOSE_PROMPT = "Press ENTER to close... "


def _owns_this_console():
    """Whether the console window these words are being printed into belongs to this copy alone."""
    try:
        import ctypes
        pids = (ctypes.c_uint32 * 4)()
        attached = ctypes.windll.kernel32.GetConsoleProcessList(pids, len(pids))
        at_a_terminal = sys.stdin.isatty() and sys.stdout.isatty()
    except Exception:
        return False
    return attached == 1 and at_a_terminal


def print_cli_help():
    """Print the flag list, and hold the console when this copy is the only thing inside it.
    Called by whoever asked for help, after a console was made for it.
    """
    print(cli_help_text())
    if _owns_this_console():
        try:
            input(CLOSE_PROMPT)
        except Exception:
            # Nothing to read a keypress from - a redirected stream or a closed window. The list was the
            # job, and it went out.
            pass
