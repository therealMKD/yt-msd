# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.audio.renamer).
import os
import sys
from pathlib import Path
from yt_msd.audio.artwork import art_summary_line, run_art_pass
from yt_msd.audio.clip import clip_summary_line, run_clip_pass
from yt_msd.audio.folders import audio_files
from yt_msd.audio.normalize import run_loudness_normalization
from yt_msd.audio.repair import repair_summary_lines, run_repair_pass
from yt_msd.audio.tags import read_metadata_tags, write_metadata_tags
from yt_msd.audio.tuning import TUNING, _available_threads
from yt_msd.constants import TAGGABLE_EXTENSIONS, normalize_art_source
from yt_msd.util import trace
from yt_msd.util.console import Colors
from yt_msd.util.text import clean_youtube_title


def _print_renamer_banner():
    banner = rf"""{Colors.CYAN}{Colors.BOLD}                                                  
 _____ _____ ___    _____                           
|     |  _  |_  |  | __  |___ ___ ___ _____ ___ ___ 
| | | |   __|_  |  |    -| -_|   | .'|     | -_|  _|
|_|_|_|__|  |___|  |__|__|___|_|_|__,|_|_|_|___|_|  
{Colors.END}"""
    print(banner)
    print(f"{Colors.BOLD}Interactive MP3/M4A Renamer, Tagger & Loudness Normalizer{Colors.END}")
    print(f"{Colors.BOLD}Available CPU Threads: {_available_threads}{Colors.END}\n")
    print(f"{Colors.BOLD}Using {TUNING.max_workers} CPU Threads for Processing{Colors.END}\n")
    print(f"{Colors.GREEN}[✓] Mutagen library active. Automatic metadata tagging is enabled.{Colors.END}\n")


def _saved_renamer_folder():
    """The folder the renamer worked on last, from the settings beside the program - '' if none.

    Only ever used so the picker opens where the last run left off, which makes the ordinary case one
    Enter. It is read here rather than handed in because the renamer also runs on its own, with the
    window never built at all - see run_integrated_renamer_cli and the --renameronly flag.
    """
    try:
        import json
        from yt_msd.paths import program_folder
        with open(os.path.join(program_folder(), "gui_config.json"), encoding="utf-8") as fh:
            return str(json.load(fh).get("renamer_path") or "")
    except Exception:
        return ""


def _saved_art_source():
    """The album-art source the window is set to, from the settings beside the program - '' if none.

    The same reason `_saved_renamer_folder` reads that file: this copy runs on its own, with the window
    never built at all - `-redoart` held in the startup-tags box, `-art` typed at a prompt, a shortcut with
    `-sub` on it. A copy that never built a window has no settings in memory to ask, and the switches the
    window does forward come only on the command line the window itself writes. So a cover lookup started
    any other way was answered by this program's own default, `auto`, whatever a person had chosen in
    Settings - which is how a folder set to Apple ends up with a Deezer picture in it and no explanation
    anywhere on the screen. Read here, a start that says nothing about storefronts fetches from the
    storefront Settings names, which is the only way the copies of this program can be trusted to agree
    about where a folder's covers came from.

    It is a default and not an override: `--art-source=deezer` on the line is still the answer this copy
    gives, and the window names the switch on every command line it writes. `''` - no settings file, no
    such key, a file this copy cannot read - means "not said", and `normalize_art_source` turns that into
    `auto`, the answer this switch has always given for a flag that was left out.
    """
    try:
        import json
        from yt_msd.paths import program_folder
        with open(os.path.join(program_folder(), "gui_config.json"), encoding="utf-8") as fh:
            return str(json.load(fh).get("album_art_source") or "")
    except Exception:
        return ""


def _select_renamer_folder():
    """Ask which folder to work on: a picker first, then a path typed at the console.

    The picker is given an owner and put on top deliberately. A Tk dialog opened by a copy that owns
    no window - the renamer from a console, packaged or from source - arrives wherever the window
    manager fancies, which on a full desktop is behind the terminal that is sitting there waiting for
    it, and nobody can tell that apart from a program that did nothing because the console has no
    prompt left to read. So the dialog is raised, said out loud before it opens, and started in the
    folder the last run used; Cancel or Esc gives the typed path.
    """
    print(f"{Colors.BLUE}Please select the folder containing your audio files...{Colors.END}")
    print(f"{Colors.DIM}A folder picker is opening - if you cannot see it, press Esc or Cancel and type the path below.{Colors.END}")
    folder_path = ""
    picker_args = {"title": "Select Audio Folder (MP3/M4A)", "mustexist": True}
    started_in = _saved_renamer_folder()
    if started_in and Path(started_in).is_dir():
        picker_args["initialdir"] = started_in
    try:
        import tkinter as tk
        from tkinter import filedialog
        root = tk.Tk()
        root.withdraw()
        root.attributes("-topmost", True)     # so the dialog this copy owns is not buried under a terminal
        root.lift()
        root.focus_force()
        folder_path = filedialog.askdirectory(parent=root, **picker_args)
        root.attributes("-topmost", False)
        root.destroy()
    except Exception:
        pass
    if not folder_path:
        folder_path = input(f"{Colors.BOLD}Enter the folder path containing MP3/M4A files:{Colors.END}\n").strip()
    if not folder_path:
        print(f"{Colors.RED}No folder selected. Exiting.{Colors.END}")
        sys.exit(0)
    path = Path(folder_path)
    if not path.exists() or not path.is_dir():
        print(f"{Colors.RED}The folder '{folder_path}' does not exist or is not a directory.{Colors.END}")
        sys.exit(1)
    return path



def clean_and_tag_files(folder_path, start_auto=False, include_subfolders=False):
    """Rename and tag every file this run is pointed at, and return (renamed, tagged, skipped, already).

    `include_subfolders` is the renamer's `-sub`, and the one thing it changes here beyond the file list
    is where a renamed file ends up: a file found in a folder below the one he picked is renamed **in**
    that folder, not gathered up into the top of the tree. The folders a person made are the shape of his
    library, and a renamer that flattened one on the way past would take the shape with it.
    """
    files = audio_files(folder_path, include_subfolders, TAGGABLE_EXTENSIONS)
    
    if not files:
        print(f"{Colors.YELLOW}No MP3 or M4A files found in this folder."
              f"{'' if include_subfolders else ' (Subfolders are not included - use -sub for that.)'}"
              f"{Colors.END}")
        return 0, 0, 0, 0
        
    print(f"{Colors.GREEN}Found {len(files)} audio files for renaming"
          f"{', in this folder and every folder inside it' if include_subfolders else ''}.{Colors.END}\n")
    
    def shown(file):
        """How a file is named on the screen: by itself, or by where it lives once the folders under this
        one are in the run - `Take 3.mp3` in eight places is eight files nobody can tell apart."""
        if not include_subfolders:
            return file.name
        try:
            return str(file.relative_to(folder_path))
        except ValueError:
            return file.name
    
    renamed_count = 0
    tagged_count = 0
    skipped_count = 0
    already_formatted_count = 0
    
    def run_renaming_pass(file_list, is_manual_skipped_pass=False):
        nonlocal renamed_count, tagged_count, skipped_count, already_formatted_count
        
        auto_mode = start_auto if not is_manual_skipped_pass else False
        skipped_files = []
        forced_redo_indices = set()
        
        idx = 1
        while idx <= len(file_list):
            file = file_list[idx - 1]
            stem = file.stem
            suffix = file.suffix.lower()
            
            current_suggestion = clean_youtube_title(stem)
            existing_artist, existing_title = read_metadata_tags(file)
            
            filename_is_correct = (current_suggestion == stem and " - " in stem)
            has_valid_tags = bool(existing_artist and existing_title)
            
            is_forced_redo = (idx in forced_redo_indices)
            if is_forced_redo:
                forced_redo_indices.remove(idx)
            
            # Skip renaming AND normalization if file already has both artist and title tags
            if not is_manual_skipped_pass and not is_forced_redo and has_valid_tags:
                print(f"{Colors.DIM}[{idx}/{len(file_list)}] {Colors.GREEN}✔ Already tagged (artist+title present), skipping: {Colors.END}{shown(file)}")
                already_formatted_count += 1
                idx += 1
                continue
            
            is_manually_inputted = False
            if auto_mode:
                has_artist_sep = " - " in current_suggestion
                artist_name = ""
                title_name = ""
                if has_artist_sep:
                    parts = current_suggestion.split(" - ", 1)
                    artist_name = parts[0].strip()
                    title_name = parts[1].strip()
                
                if not has_artist_sep or not artist_name or not title_name:
                    skipped_files.append(file)
                    skipped_count += 1
                    idx += 1
                    continue
                else:
                    final_name = current_suggestion
            else:
                final_name = None
                skip_file = False
                go_prev = False
                while True:
                    print(f"{Colors.DIM}─" * 60)
                    print(f"{Colors.BOLD}[{idx}/{len(file_list)}] File: {Colors.END}{shown(file)}")
                    print(f"  {Colors.YELLOW}Original  :{Colors.END} {stem}")
                    print(f"  {Colors.GREEN}Predicted :{Colors.END} {current_suggestion}")
                    
                    if has_valid_tags:
                        print(f"  {Colors.CYAN}Tags found:{Colors.END} Artist='{existing_artist}', Title='{existing_title}'")
                    else:
                        print(f"  {Colors.DIM}Tags found: [None/Missing]{Colors.END}")
                        
                    has_artist_sep = " - " in current_suggestion
                    artist_name = ""
                    title_name = ""
                    if has_artist_sep:
                        parts = current_suggestion.split(" - ", 1)
                        artist_name = parts[0].strip()
                        title_name = parts[1].strip()
                        
                    if not has_artist_sep or not artist_name or not title_name:
                        artist_prompt = (
                            f"\n  {Colors.CYAN}No artist found.{Colors.END} Predicted title: {Colors.BOLD}{current_suggestion}{Colors.END}\n"
                            f"  Type the {Colors.GREEN}artist name{Colors.END} to build '{Colors.BOLD}Artist - {current_suggestion}{Colors.END}',\n"
                            f"  {Colors.YELLOW}'n'{Colors.END} to enter a full name manually, {Colors.YELLOW}'s'{Colors.END} to skip, {Colors.YELLOW}'prev'{Colors.END} to redo previous, or type {Colors.YELLOW}'AUTO'{Colors.END} to switch to auto-mode:\n  > "
                        )
                        user_input = input(artist_prompt).strip()
                        
                        if user_input.upper() == 'AUTO':
                            auto_mode = True
                            break
                        elif user_input.lower() == 'prev':
                            if idx > 1:
                                go_prev = True
                                forced_redo_indices.add(idx - 1)
                            else:
                                print(f"  {Colors.YELLOW}Already at the first file.{Colors.END}")
                            break
                        elif user_input.lower() == 's':
                            print(f"  {Colors.YELLOW}Skipped.{Colors.END}\n")
                            skipped_count += 1
                            skipped_files.append(file)
                            skip_file = True
                            break
                        elif user_input.lower() == 'n' or not user_input:
                            prompt = f"\n  Type custom {Colors.BOLD}Artist - Title{Colors.END} name, or {Colors.YELLOW}'s'{Colors.END} to skip:\n  > "
                            custom_input = input(prompt).strip()
                            if custom_input.lower() == 's':
                                print(f"  {Colors.YELLOW}Skipped.{Colors.END}\n")
                                skipped_count += 1
                                skipped_files.append(file)
                                skip_file = True
                                break
                            elif custom_input.upper() == 'AUTO':
                                auto_mode = True
                                break
                            elif custom_input:
                                final_name = custom_input
                                is_manually_inputted = True
                                break
                            else:
                                print(f"  {Colors.YELLOW}Skipped.{Colors.END}\n")
                                skipped_count += 1
                                skipped_files.append(file)
                                skip_file = True
                                break
                        else:
                            final_name = f"{user_input} - {current_suggestion}"
                            is_manually_inputted = True
                            break
                    else:
                        prompt = f"\n  {Colors.BOLD}Accept predicted name?{Colors.END}\n  {Colors.CYAN}[ENTER]{Colors.END} to accept, type {Colors.GREEN}'f'{Colors.END} to flip Artist/Title, type a new {Colors.BOLD}Artist - Title{Colors.END}, {Colors.YELLOW}'s'{Colors.END} to skip, {Colors.YELLOW}'prev'{Colors.END} to redo previous, or {Colors.YELLOW}'AUTO'{Colors.END} to auto-process remaining:\n  > "
                        user_input = input(prompt).strip()
                        
                        if user_input.upper() == 'AUTO':
                            auto_mode = True
                            break
                        elif user_input.lower() == 'prev':
                            if idx > 1:
                                go_prev = True
                                forced_redo_indices.add(idx - 1)
                            else:
                                print(f"  {Colors.YELLOW}Already at the first file.{Colors.END}")
                            break
                        elif user_input.lower() == 's':
                            print(f"  {Colors.YELLOW}Skipped.{Colors.END}\n")
                            skipped_count += 1
                            skipped_files.append(file)
                            skip_file = True
                            break
                        elif user_input.lower() == 'f':
                            parts = current_suggestion.split(" - ", 1)
                            flipped_name = f"{parts[1]} - {parts[0]}"
                            current_suggestion = clean_youtube_title(flipped_name)
                            print(f"  {Colors.CYAN}Flipped Layout Prediction to:{Colors.END} {current_suggestion}")
                            continue
                        else:
                            if user_input:
                                final_name = user_input
                                is_manually_inputted = True
                            else:
                                final_name = current_suggestion
                                is_manually_inputted = False
                            break
                
                if auto_mode:
                    continue
                if go_prev:
                    idx -= 1
                    continue
                if skip_file:
                    idx += 1
                    continue
            
            # A break out of the prompt that never settled on a name - 'prev' typed at the
            # first file, where there is no previous to redo - leaves `final_name` as it was
            # left: nothing. Cleaning that was the crash; the check on the next line is what
            # was written to handle a file with no name, and it still gets to run.
            if not is_manually_inputted and final_name:
                final_name = clean_youtube_title(final_name)
            if not final_name:
                print(f"  {Colors.RED}Invalid name. Skipped.{Colors.END}\n")
                skipped_count += 1
                skipped_files.append(file)
                idx += 1
                continue
                
            new_filename = f"{final_name}{suffix}"
            # The folder the file is in, not the folder the run was aimed at: a rename moves a name, and
            # the name a person gave a folder is not part of what he asked to have moved.
            new_filepath = file.parent / new_filename
            
            renamed = False
            active_filepath = file
            
            if final_name != stem:
                if new_filepath.exists():
                    print(f"  {Colors.RED}Error: A file named '{new_filename}' already exists. Skipping rename.{Colors.END}\n")
                    skipped_count += 1
                    skipped_files.append(file)
                    idx += 1
                    continue
                try:
                    file.rename(new_filepath)
                    print(f"  {Colors.GREEN}Renamed to:{Colors.END} {new_filename}")
                    active_filepath = new_filepath
                    file_list[idx - 1] = new_filepath
                    renamed_count += 1
                    renamed = True
                except Exception as e:
                    print(f"  {Colors.RED}Rename failed: {e}{Colors.END}\n")
                    skipped_count += 1
                    skipped_files.append(file)
                    idx += 1
                    continue
            
            # If this file was recorded as skipped earlier in the pass (e.g. its rename
            # failed because of an illegal character in a manually entered name) but is
            # now being handled successfully - typically because the user went back to it
            # with 'prev' and gave it a valid name - drop it from the skipped list so it
            # is not presented again in the end-of-pass review of skipped files.
            while file in skipped_files:
                skipped_files.remove(file)
                skipped_count -= 1

            artist, title = None, None
            if " - " in final_name:
                parts = final_name.split(" - ", 1)
                artist = parts[0].strip()
                title = parts[1].strip()
                
            if artist and title:
                success = write_metadata_tags(active_filepath, artist, title)
                if success:
                    tagged_count += 1
                    tag_status = "Renamed & Tagged" if renamed else "Tagged"
                    print(f"  {Colors.GREEN}✔ {tag_status} successfully:{Colors.END} Artist='{artist}', Title='{title}'")
                else:
                    print(f"  {Colors.YELLOW}Renamed, but failed to write metadata tags.{Colors.END}")
            else:
                print(f"  {Colors.YELLOW}Could not parse 'Artist - Title' format. Skipping metadata tagging.{Colors.END}")
                
            print()
            idx += 1
            
        return skipped_files
    
    skipped_files = run_renaming_pass(files, is_manual_skipped_pass=False)
    
    if skipped_files:
        print(f"{Colors.DIM}─" * 60)
        print(f"\n{Colors.BOLD}Auto-mode / Renaming Pass Complete.{Colors.END}")
        print(f"There are {len(skipped_files)} files that were skipped or did not match the naming pattern.")
        try:
            choice = input(f"Do you want to manually go over the skipped ones? ({Colors.GREEN}y{Colors.END}/{Colors.RED}n{Colors.END}): ").strip().lower()
            if choice in ('y', 'yes'):
                skipped_count -= len(skipped_files)
                run_renaming_pass(skipped_files, is_manual_skipped_pass=True)
        except KeyboardInterrupt:
            print(f"\n\n{Colors.RED}Process interrupted by user. Exiting.{Colors.END}")
            sys.exit(0)
            
    return renamed_count, tagged_count, skipped_count, already_formatted_count


def run_integrated_renamer_cli():
    if sys.platform == "win32":
        os.system("")
        try:
            import ctypes
            kernel32 = ctypes.windll.kernel32
            hStdin = kernel32.GetStdHandle(-10)  # STD_INPUT_HANDLE
            mode = ctypes.c_uint32()
            if kernel32.GetConsoleMode(hStdin, ctypes.byref(mode)):
                new_mode = (mode.value & ~0x0040) | 0x0080  # Disable ENABLE_QUICK_EDIT_MODE, set ENABLE_EXTENDED_FLAGS
                kernel32.SetConsoleMode(hStdin, new_mode)
        except Exception:
            pass
        
    # --trace / -v reach the renamer two ways: this copy was started with them, or the window
    # re-ran this program with them (see run_mp3_renamer in the entry point). They come out before
    # argparse so they are not mistaken for the folder argument, and they turn on the account of
    # every ffmpeg and ffprobe command the normalization pass then builds.
    sys.argv = trace.parse_flags(sys.argv)

    # The words a terminal handed this copy, folded to the words this program answers - the same folding
    # the Settings box's tags get before a relaunch (see cli_help.split_startup_tags), applied here to the
    # command line itself. A hand that types `-redoart` into the box is the same hand that types it at a
    # prompt, and argparse reads that word as three unknown single-letter switches; because this parser
    # ends with `parse_known_args`, it would say nothing whatever about it, and the forty covers this
    # person came back for would not be redone. cli_help is imported here rather than at the top because
    # it is this one job that wants the flag list's spelling, and nothing else in the audio package does.
    from yt_msd.cli_help import fold_command_line, wants_the_window_back
    sys.argv = fold_command_line(sys.argv)
    if wants_the_window_back(sys.argv[1:]):
        # The window that started this copy closed itself on the way out, so however this run ends the
        # person is left with a console and no program. atexit rather than the last line of the happy
        # path, because a run that faulted, or that was interrupted, is the one whose person most needs
        # the window back - and it runs after the final "Press ENTER", not before it, since the summary
        # is the last thing worth reading in the window that is going away.
        import atexit
        from yt_msd.subproc import reopen_program_window
        atexit.register(reopen_program_window)

    import argparse
    parser = argparse.ArgumentParser(description="Integrated MP3 Renamer 5000", add_help=False)
    parser.add_argument('folder', nargs='?', default=None,
                        help="Target folder path. If omitted or invalid, a prompt will appear.")
    parser.add_argument('--norm', choices=['on', 'off', 'ask'], default='ask',
                        help="Normalization: on=always run, off=always skip, ask=prompt (default)")
    parser.add_argument('--auto', action='store_true',
                        help="Auto-accept all rename predictions without user prompts")
    parser.add_argument('--silence-pad', type=float, default=None,
                        help="Seconds of silence to append at end of each normalized file")
    parser.add_argument('--norm-threads', type=int, default=None,
                        help="Worker threads for normalization pass")
    parser.add_argument('--silence-trim', choices=['on', 'off'], default='on',
                        help="Silence trimming: on=trim front and back (default), off=leave silence alone")
    parser.add_argument('--custom-norm-cmd', default=None,
                        help="Replace ONLY the loudnorm part of the ffmpeg -af chain (silence trim unaffected)")
    # Two flags for album art, and the reason there are two is that one of them takes a folder. `--art`
    # is a bare switch - a `--art D:\Music` that could swallow a value would read the folder as an album
    # name, and print an error that looks like a flag that was ignored - so the on/off of the ordinary
    # run needed its own spelled-out name. `--art` with `--fetch-art=off` is not a contradiction: the
    # bare switch wins, and it is the one that is listed first in --help.
    parser.add_argument('--art', action='store_true',
                        help="Album art and nothing else: a picture for every file in the folder without one")
    parser.add_argument('--fetch-art', choices=['on', 'off'], default='on',
                        help="Run (on, the default) or skip (off) the album-art pass at the end of a normal run")
    # Not `choices=`: like the setting it mirrors, an unrecognisable value is the default and not a run
    # that failed to start, and `normalize_art_source` is the one place that sentence is written. A value
    # the phone's Settings could hold is a value this flag takes. Left out, the answer is the choice held
    # in the window's Settings and not this program's own `auto` - see `_saved_art_source` - which is why
    # `default` is None rather than a mode: argparse cannot tell a flag that was not given from one given
    # as `auto` any other way, and that difference is the whole of this flag for a copy started out of the
    # startup-tags box, a shortcut or a terminal, where no window is standing behind it to be asked.
    parser.add_argument('--art-source', default=None, metavar='SOURCE',
                        help="Where album art comes from: auto (Apple, then Deezer), apple-first (Apple, "
                             "and Deezer only for a song Apple has looked for and does not have), apple, "
                             "or deezer. Left out, the choice the window's Settings holds - `auto` where "
                             "there is no settings file to read. apple, deezer and apple-first each wait "
                             "out a rate limit in front of the file instead of falling back to the "
                             "other storefront")
    # ...and the second of the two boxes about covers, for the same reason and in the same on/off shape:
    # the renamer is a second copy of this program and reads nothing out of gui_config.json, so a setting
    # the window does not say here is a setting this copy does not have. `on` is what this program has
    # always done - a file that has just been given a cover, and names no album of its own, is given the
    # name of the record that cover came off. `off` is for the collection where those storefront names
    # come back sloppy: the pass then writes pictures and touches no tag at all.
    parser.add_argument('--art-names', choices=['on', 'off'], default='on',
                        help="Write (on, the default) or leave alone (off) the album name that arrives "
                             "with a cover, in a file that names no album of its own")
    # `-redoart` on a command line, and `--redo-art` where argparse reads it: argparse wants a hyphen
    # inside a long name, and the window's startup tags and the phone's spelling have no such rule. The
    # one that changes is that the pass stops asking only the files without a picture, which is the whole
    # reason it is a flag of its own and not a value of `--art`: a person can ask for the redo on a normal
    # run, where the art pass is already coming, without asking for the pictures to be the only work done.
    parser.add_argument('--redo-art', action='store_true',
                        help="Replace the picture in every file, not only the ones without one")
    # MusicBee's start and end times, made real. Two flags, not one flag with two names, and the
    # difference is how much of the library they touch: `--clip` cuts and says nothing else, while
    # `--repair` renames the folder to its tags, fills in what is missing, and cuts - which is the
    # word a person reaches for when he says "my MusicBee library and my files have drifted apart".
    parser.add_argument('--clip', action='store_true',
                        help="Cut the files MusicBee was told to start or stop early, and nothing else")
    parser.add_argument('--repair', action='store_true',
                        help="Bring a folder back in line with MusicBee: rename every file to the "
                             "artist/title it carries, fetch the covers and album names that are "
                             "missing, cut MusicBee's start/end times for real, and check the "
                             "loudness without re-encoding what was already normalized")
    # One flag for the whole run rather than one per pass, because "this folder, and everything in it" is
    # one sentence about what the folder is, and four flags would be four ways to run the rename over the
    # subfolders and the loudness pass over only the top - which is exactly the mistake worth preventing,
    # since the loudness pass is the part of the run that cannot be undone.
    parser.add_argument('--sub', action='store_true',
                        help="Work on the folders inside the folder too")
    args, _ = parser.parse_known_args()

    if args.silence_pad is not None:
        TUNING.silence_pad_dur = args.silence_pad
    TUNING.silence_trim = (args.silence_trim == 'on')
    if args.custom_norm_cmd:
        TUNING.custom_norm_cmd = args.custom_norm_cmd
    if args.norm_threads is not None and args.norm_threads > 0:
        TUNING.max_workers = args.norm_threads

    if trace.enabled():
        # What the ffmpeg -af chain is about to be built from. Four settings, each of them a
        # command-line switch or a Settings window field, and the reason a normalized file came
        # out the way it did.
        trace.note("renamer settings: silence trim %s, end pad %.1fs, %d worker threads, loudnorm %s"
                   % ("on" if TUNING.silence_trim else "off", TUNING.silence_pad_dur,
                      TUNING.max_workers, TUNING.custom_norm_cmd or "built-in whole-track gain"))

    norm_mode = args.norm
    start_auto = args.auto
    fetch_art = (args.fetch_art == 'on')
    # Normalized here and not at the two places it is used, so that a flag typed as `--art-source Apple`
    # or left at a value from a Settings file this build does not know is one answer for the whole run.
    # Nothing on the line at all is answered the same way: the settings beside the program are asked, so a
    # copy started from the startup-tags box, a shortcut or a terminal covers this folder from the
    # storefront the window is set to rather than from this program's own default. Read once, here, because
    # a setting read at both call sites could answer the question differently for two files in one folder.
    art_source = normalize_art_source(args.art_source or _saved_art_source())
    # `-sub` is one decision for the whole run, and `--redo-art` is one decision about the album-art pass.
    # Both are settled here rather than at the four places they are read, so that the answer to "which
    # files" cannot be different in the rename pass from the answer in the loudness pass.
    include_subfolders = bool(args.sub)
    redo_art = bool(args.redo_art)
    # The album-name box. Read once, here, rather than at the two places the art pass is started below,
    # so that `--art` on its own and a normal run whose covers come last cannot answer the question about
    # a person's own tags differently from one another.
    album_names = (args.art_names == 'on')
    if redo_art and not args.art and not fetch_art:
        # Asked for the redo of a pass that is not going to run. Said out loud, because the alternative
        # is a run that ends exactly like the run he meant and never mentions the flag he typed.
        print(f"{Colors.YELLOW}--redo-art starts the album-art pass over, and --fetch-art=off skips that "
              f"pass - so nothing will be redone.{Colors.END}\n")

    _print_renamer_banner()

    if args.clip:
        # The MusicBee cut, and nothing else. A branch of its own rather than a flag threaded
        # through the three passes below, for the same reason `--art` is: what it says is *this
        # and no other work*. It also comes before the folder is picked, because there is no
        # folder to pick — the plugin's report names every file it found, in whatever library
        # MusicBee keeps it, and a folder picker in front of that would be a question about a
        # thing this pass does not ask.
        print(f"{Colors.BOLD}MusicBee Cut Pass{Colors.END}  "
              f"{Colors.DIM}(the files MusicBee was told to start or stop early){Colors.END}\n")
        try:
            clip_counts = run_clip_pass(auto_confirm=start_auto)
        except KeyboardInterrupt:
            print(f"\n\n{Colors.RED}Process interrupted by user. Exiting.{Colors.END}")
            sys.exit(0)
        print(f"\n{Colors.CYAN}{Colors.BOLD}{'═' * 50}{Colors.END}")
        print(f"{Colors.CYAN}{Colors.BOLD}  SESSION SUMMARY{Colors.END}")
        print(f"{Colors.CYAN}{Colors.BOLD}{'═' * 50}{Colors.END}")
        print(f"  {Colors.GREEN}{clip_summary_line(*clip_counts)}{Colors.END}")
        print(f"{Colors.CYAN}{Colors.BOLD}{'═' * 50}{Colors.END}")
        print(f"\n{Colors.CYAN}{Colors.BOLD}All processes complete.{Colors.END}")
        try:
            input(f"\n{Colors.DIM}Press ENTER to exit...{Colors.END}")
        except (KeyboardInterrupt, EOFError):
            pass
        return

    if args.folder and Path(args.folder).is_dir():
        folder = Path(args.folder)
        print(f"{Colors.GREEN}[✓] Using folder: {folder}{Colors.END}\n")
    else:
        folder = _select_renamer_folder()

    if include_subfolders:
        # Said once here rather than once per pass, because it is one decision about the folder and every
        # pass below is standing on it - and because the loudness pass re-encodes what it is pointed at,
        # a person should see "and everything in it" before he sees the first file go past.
        print(f"{Colors.BOLD}Subfolders:{Colors.END} every pass in this run also works on the folders "
              f"inside {folder}\n")

    if args.repair:
        # A folder brought back in line with MusicBee, and nothing else. It needs a folder, unlike
        # `--clip`, because it is the only pass in this program that changes files on purpose in
        # four different ways at once - names, pictures, lengths and loudness - and a pass like that
        # works on the folder a person pointed at rather than on whatever a library happens to know
        # about. `--art`, `--norm` and the art-source flags all feed into it: they are the same
        # questions the ordinary run asks, answered here once instead of twice.
        if args.clip:
            print(f"{Colors.DIM}--clip is one of the five steps of --repair, so the cut pass runs as"
                  f" step four of this one.{Colors.END}\n")
        if args.art:
            print(f"{Colors.DIM}--art is part of --repair: step three fetches the covers and album"
                  f" names that are missing.{Colors.END}\n")
        print(f"{Colors.BOLD}Repair Pass{Colors.END}  "
              f"{Colors.DIM}(names, covers, MusicBee's cuts and loudness - in that order){Colors.END}\n")
        try:
            repair_counts = run_repair_pass(folder, include_subfolders=include_subfolders,
                                            art_source=art_source, album_names=album_names,
                                            norm_mode=norm_mode, auto_confirm=start_auto,
                                            redo_art=redo_art)
        except KeyboardInterrupt:
            print(f"\n\n{Colors.RED}Process interrupted by user. Exiting.{Colors.END}")
            sys.exit(0)
        print(f"\n{Colors.CYAN}{Colors.BOLD}{'═' * 50}{Colors.END}")
        print(f"{Colors.CYAN}{Colors.BOLD}  SESSION SUMMARY{Colors.END}")
        print(f"{Colors.CYAN}{Colors.BOLD}{'═' * 50}{Colors.END}")
        for line in repair_summary_lines(repair_counts):
            print(line)
        print(f"{Colors.CYAN}{Colors.BOLD}{'═' * 50}{Colors.END}")
        print(f"\n{Colors.CYAN}{Colors.BOLD}All processes complete.{Colors.END}")
        try:
            input(f"\n{Colors.DIM}Press ENTER to exit...{Colors.END}")
        except (KeyboardInterrupt, EOFError):
            pass
        return

    if args.art:
        # Album art, and nothing else. This is a branch of its own rather than a flag threaded through
        # the three passes below, because what `--art` says is *do nothing else*: no renames, no tags,
        # no loudness, no trim, no questions - and a flag threaded through three passes is three chances
        # to do something else. The pre-tagged snapshot is not taken, normalization is never offered, and
        # the counts the pass returns are the whole of what this run did. Art goes last in an ordinary
        # run for the same reason it is the only thing here: nothing after it may re-encode the picture.
        print(f"{Colors.BOLD}Album Art Pass{Colors.END}  {Colors.DIM}(pictures only - no renames, no tags, no loudness){Colors.END}\n")
        try:
            art_counts = run_art_pass(folder, source_mode=art_source, redo=redo_art,
                                      album_names=album_names,
                                      include_subfolders=include_subfolders)
        except KeyboardInterrupt:
            print(f"\n\n{Colors.RED}Process interrupted by user. Exiting.{Colors.END}")
            sys.exit(0)
        print(f"\n{Colors.CYAN}{Colors.BOLD}{'═' * 50}{Colors.END}")
        print(f"{Colors.CYAN}{Colors.BOLD}  SESSION SUMMARY{Colors.END}")
        print(f"{Colors.CYAN}{Colors.BOLD}{'═' * 50}{Colors.END}")
        print(f"  {Colors.GREEN}{art_summary_line(art_counts)}{Colors.END}")
        print(f"{Colors.CYAN}{Colors.BOLD}{'═' * 50}{Colors.END}")
        print(f"\n{Colors.CYAN}{Colors.BOLD}All processes complete.{Colors.END}")
        try:
            input(f"\n{Colors.DIM}Press ENTER to exit...{Colors.END}")
        except (KeyboardInterrupt, EOFError):
            pass
        return

    # Snapshot which files already have both artist+title tags BEFORE renaming writes new tags. The same
    # walk the renaming is about to do, so that the set the normalization pass is handed matches the set
    # the renaming pass touched - with `-sub` that means folders below this one, and without it it means
    # this folder alone, which is the pair of answers every pass in this run has to agree on.
    _pre_tagged = frozenset(
        f for f in audio_files(folder, include_subfolders, TAGGABLE_EXTENSIONS)
        if all(read_metadata_tags(f))
    )
    if _pre_tagged:
        print(f"{Colors.DIM}Found {len(_pre_tagged)} already-tagged file(s) — will skip them in normalization/trim.{Colors.END}\n")

    renamed_count, tagged_count, skipped_count, already_formatted_count = clean_and_tag_files(
        folder, start_auto=start_auto, include_subfolders=include_subfolders)

    norm_completed, norm_failed = 0, 0

    try:
        if norm_mode == 'on':
            norm_completed, norm_failed = run_loudness_normalization(
                folder, skip_files=_pre_tagged, include_subfolders=include_subfolders)
        elif norm_mode == 'off':
            print(f"\n{Colors.YELLOW}Skipping volume adjustment (disabled in settings).{Colors.END}\n")
        else:
            print(f"{Colors.BOLD}Normalization and Silence Trimming{Colors.END}")
            choice = input(f"Do you want to run normalization and silence trimming? ({Colors.GREEN}y{Colors.END}/{Colors.RED}n{Colors.END}): ").strip().lower()
            if choice in ('y', 'yes'):
                norm_completed, norm_failed = run_loudness_normalization(
                    folder, skip_files=_pre_tagged, include_subfolders=include_subfolders)
            else:
                print(f"\n{Colors.YELLOW}Skipping normalization and silence trim pass.{Colors.END}\n")
    except KeyboardInterrupt:
        print(f"\n\n{Colors.RED}Process interrupted by user. Exiting.{Colors.END}")
        sys.exit(0)

    # Album art, last of the passes that touch a file - and deliberately after the loudness pass rather
    # than inside it. Measured with ffmpeg 8.1: a picture written before normalization is destroyed
    # outright in an .m4a and transcoded to a PNG six times its size in an .mp3, and a picture written
    # after is untouched, because nothing later in this program ever opens the file again. A "do you want
    # normalization" answer of `n` does not skip this pass: they are two different questions.
    art_counts = None
    if fetch_art:
        try:
            art_counts = run_art_pass(folder, source_mode=art_source, redo=redo_art,
                                      album_names=album_names,
                                      include_subfolders=include_subfolders)
        except KeyboardInterrupt:
            print(f"\n\n{Colors.RED}Process interrupted by user. Exiting.{Colors.END}")
            sys.exit(0)

    print(f"\n{Colors.CYAN}{Colors.BOLD}{'═' * 50}{Colors.END}")
    print(f"{Colors.CYAN}{Colors.BOLD}  SESSION SUMMARY{Colors.END}")
    print(f"{Colors.CYAN}{Colors.BOLD}{'═' * 50}{Colors.END}")
    print(f"  {Colors.GREEN}Already formatted / skipped:{Colors.END} {already_formatted_count}")
    print(f"  {Colors.GREEN}Renamed:                    {Colors.END} {renamed_count}")
    print(f"  {Colors.GREEN}Tagged:                     {Colors.END} {tagged_count}")
    print(f"  {Colors.YELLOW}Skipped (user / no artist): {Colors.END} {skipped_count}")
    if norm_completed or norm_failed:
        print(f"  {Colors.GREEN}Volume-equalized:           {Colors.END} {norm_completed}  "
              f"{Colors.RED}(failed: {norm_failed}){Colors.END}")
    if art_counts is not None:
        print(f"  {Colors.GREEN}{art_summary_line(art_counts)}{Colors.END}")
    print(f"{Colors.CYAN}{Colors.BOLD}{'═' * 50}{Colors.END}")
    print(f"\n{Colors.CYAN}{Colors.BOLD}All processes complete.{Colors.END}")

    try:
        input(f"\n{Colors.DIM}Press ENTER to exit...{Colors.END}")
    except (KeyboardInterrupt, EOFError):
        pass
