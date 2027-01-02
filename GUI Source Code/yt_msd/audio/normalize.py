# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.audio.normalize).
import os
import tempfile
import subprocess
from concurrent.futures.thread import ThreadPoolExecutor
from concurrent.futures import as_completed
from yt_msd.audio.artwork import read_art, write_art
from yt_msd.audio.folders import audio_files
from yt_msd.audio.probe import _ffmpeg_binary, _get_audio_duration, check_ffmpeg_available, measure_loudness
from yt_msd.audio.tags import read_metadata_tags, write_metadata_tags
from yt_msd.audio.tuning import BITRATE, SILENCE_DURATION, SILENCE_KEEP, SILENCE_THRESHOLD, TARGET_LUFS, TRUE_PEAK, TUNING
from yt_msd.constants import TAGGABLE_EXTENSIONS
from yt_msd.subproc import _hidden_window_kwargs
from yt_msd.util import trace
from yt_msd.util.console import Colors, _safe_print


def _silence_trim_filters():
    """
    The built-in silence-trim filters, exactly as they have always been built:
    one pass for the front of the track, then the same filter over a reversed
    stream so the trailing silence is trimmed too, then reversed back.
    """
    single = (
        f"silenceremove=start_periods=1:start_duration={SILENCE_DURATION}:"
        f"start_threshold={SILENCE_THRESHOLD}:start_silence={SILENCE_KEEP}:stop_silence={SILENCE_KEEP}"
    )
    return f"{single},areverse,{single},areverse"



def build_af_chain(loudnorm_filter=None, include_silence_trim=None, include_pad=True):
    """
    Assemble the ffmpeg -af chain from its three independent parts:

      1. silence trim    - _silence_trim_filters(), gated by the TUNING.silence_trim setting
      2. loudnorm        - the built-in whole-track gain, or the loudnorm/EQ override
      3. end-of-file pad - apad, gated by TUNING.silence_pad_dur

    A loudnorm override only replaces part 2. Silence trimming is never overridden
    by it, and turning silence trimming off never touches the loudnorm part.
    """
    trim_on = TUNING.silence_trim if include_silence_trim is None else include_silence_trim
    parts = []
    if trim_on:
        parts.append(_silence_trim_filters())
    if loudnorm_filter:
        parts.append(loudnorm_filter)
    if include_pad and TUNING.silence_pad_dur > 0:
        parts.append(f"apad=pad_dur={TUNING.silence_pad_dur}")
    return ",".join(parts)



def normalize_file(index, total, filepath, custom_norm_cmd=None):
    suffix = filepath.suffix.lower()
    artist, title = read_metadata_tags(filepath)

    # The cover, read here while the file still has it. ffmpeg re-encodes audio and this command says
    # -vn, which keeps a picture out of the output entirely; the bytes are picked up again after the
    # copy has replaced the original. Read before anything else touches the file, because everything
    # after this point is a file that no longer has a picture.
    carried_art = read_art(filepath)

    # Measure original duration only when silence-trim reporting needs it (saves a
    # ffprobe subprocess per file when trimming is off).
    orig_duration = _get_audio_duration(filepath) if TUNING.silence_trim else None
    
    input_i, input_tp, err = measure_loudness(filepath)
    if err:
        return False, filepath.name, f"Loudness measurement failed: {err}"
        
    target_lufs = float(TARGET_LUFS)
    true_peak_limit = float(TRUE_PEAK)
    
    gain = target_lufs - input_i
    max_gain = true_peak_limit - input_tp
    final_gain = min(gain, max_gain)
    
    limit_str = " (Peak Limited)" if final_gain < gain else ""
    _effective_norm_cmd = (custom_norm_cmd or TUNING.custom_norm_cmd or "").strip()
    gain_line = (
        f"  └─ Loudnorm/EQ override: {_effective_norm_cmd}" if _effective_norm_cmd
        else f"  └─ Applying Whole-Track Gain: {final_gain:+.2f} dB{limit_str} (Target: {target_lufs} LUFS)"
    )
    _safe_print(
        f"[{index}/{total}] {Colors.CYAN}Processing:{Colors.END} {filepath.name}...\n"
        f"  ├─ Measured: {input_i:+.2f} LUFS | True Peak: {input_tp:+.2f} dB\n"
        f"{gain_line}"
    )
    
    try:
        temp_fd, temp_path = tempfile.mkstemp(suffix=suffix)
        os.close(temp_fd)
    except Exception as e:
        return False, filepath.name, f"Failed to create temp file: {e}"
        
    # The three parts of the chain are independent: silence trimming, the loudnorm
    # filter and the end-of-file pad. A loudnorm override replaces ONLY the loudnorm
    # filter and can never replace the silence trimming command.
    loudnorm_filter = _effective_norm_cmd or f"volume={final_gain:.2f}dB"
    af_chain = build_af_chain(loudnorm_filter)

    command = [_ffmpeg_binary(), "-nostdin", "-y", "-i", str(filepath), "-af", af_chain]
    
    if suffix == ".mp3":
        command += ["-codec:a", "libmp3lame", "-b:a", BITRATE]
    elif suffix == ".m4a":
        command += ["-codec:a", "aac", "-b:a", BITRATE]
    else:
        command += ["-b:a", BITRATE]
        
    # -vn: audio is what this pass is about, and ffmpeg has to be told. Without it, stream selection is
    # ffmpeg's own and a cover it can decode arrives as a video stream - which makes an m4a fail the
    # whole run ("Could not find tag for codec h264 in stream #0") and makes an mp3 come back with its
    # JPEG cover replaced by a PNG of itself six times the size. Both measured 8 Dec 2026.
    command += ["-vn", "-map_metadata", "0"]
    if suffix == ".m4a":
        command += ["-movflags", "+faststart"]
        
    command.append(temp_path)
    # The whole ffmpeg command, filters included. This is the line that answers "what did it
    # actually do to my file" - the -af chain is built from four settings the user changed, and
    # until now the only way to see the result was to read build_af_chain() and guess.
    trace.command("ffmpeg", command)
    
    try:
        result = subprocess.run(
            command,
            stdin=subprocess.DEVNULL,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
            **_hidden_window_kwargs()
        )
    except Exception as e:
        try: os.remove(temp_path)
        except: pass
        trace.result("could not run ffmpeg: %s" % e)
        return False, filepath.name, f"FFmpeg execution failed: {e}"
        
    if result.returncode != 0:
        try: os.remove(temp_path)
        except: pass
        trace.result("ffmpeg exited with code %d: %s"
                     % (result.returncode, trace.tail(result.stderr)))
        return False, filepath.name, result.stderr
        
    try:
        os.replace(temp_path, str(filepath))
    except Exception as e:
        return False, filepath.name, f"Failed to replace original file with temp: {e}"
    
    # Report silence removal stats (only meaningful when the trim filters ran)
    new_duration = _get_audio_duration(filepath) if TUNING.silence_trim else None
    if TUNING.silence_trim and orig_duration is not None and new_duration is not None:
        total_removed = orig_duration - new_duration
        pad_added = TUNING.silence_pad_dur if TUNING.silence_pad_dur > 0 else 0.0
        net_removed = total_removed + pad_added  # silence removed before pad was added
        front_est = net_removed / 2.0
        back_est = net_removed / 2.0
        _safe_print(
            f"  {Colors.DIM}├─ Original duration: {orig_duration:.2f}s  →  New: {new_duration:.2f}s{Colors.END}\n"
            f"  {Colors.DIM}└─ Silence removed: ~{front_est:.2f}s front, ~{back_est:.2f}s back (total: {net_removed:.2f}s){Colors.END}"
        )
        
    if (artist or title):
        write_metadata_tags(filepath, artist, title)

    # The cover goes back last, after the tag tail has had its say, so this is the step that creates no
    # tag of its own - a file that had no tag and no picture is left with neither. A picture this pass
    # could not put back is a loss the person should see rather than a number in a summary: the audio
    # is fine, the file is finished, and the only honest report left is one line about the cover.
    if carried_art is not None:
        kept, reason = write_art(filepath, carried_art)
        if not kept:
            trace.result("could not put the cover back into %s: %s" % (filepath.name, reason))
            _safe_print(f"  {Colors.YELLOW}! Re-encoded, but its cover could not be put back:{Colors.END} {reason}\n")

    return True, filepath.name, None



def run_loudness_normalization(folder_path, skip_files=None, include_subfolders=False):
    """Re-encode every file the pass is pointed at to the loudness in Settings, and return (done, failed).

    `include_subfolders` is the renamer's `-sub`. It matters most here, because this is the one pass in
    the program that cannot be undone: a wrong rename is a rename back, and a re-encode is a re-encode.
    Off, the pass sees the folder he pointed at and nothing below it; on, it sees everything below it and
    says so before it starts, since "every folder under Music" is a sentence worth reading once before
    eight hundred files lose a generation of their audio.
    """
    print(f"\n{Colors.CYAN}{Colors.BOLD}========================================{Colors.END}")
    print(f"{Colors.CYAN}{Colors.BOLD}=== TWO-PASS VOLUME ADJUSTMENT PASS ===={Colors.END}")
    print(f"{Colors.CYAN}{Colors.BOLD}========================================{Colors.END}\n")
    
    if not check_ffmpeg_available():
        print(f"{Colors.YELLOW}[!] FFmpeg was not found in your system's PATH.{Colors.END}")
        print(f"{Colors.DIM}    Loudness normalization requires FFmpeg to process files.{Colors.END}")
        print(f"{Colors.DIM}    Skipping volume adjustment pass.{Colors.END}\n")
        return 0, 0
        
    # The same walk every other pass in this program does, so `-sub` means one thing across all of them
    # rather than one thing per pass. A folder that cannot be read raises rather than answering with an
    # empty list: "nothing to adjust" is the wrong thing to say about a folder that is not there.
    files = audio_files(folder_path, include_subfolders, TAGGABLE_EXTENSIONS)
    if include_subfolders and files:
        print(f"{Colors.DIM}Subfolders included: {len(files)} file(s) found below {folder_path}.{Colors.END}")

    # Filter out files that were already tagged before the renaming pass started
    if skip_files:
        pre_skip_count = len([f for f in files if f in skip_files])
        files = [f for f in files if f not in skip_files]
        if pre_skip_count:
            print(f"{Colors.DIM}Skipping {pre_skip_count} already-tagged file(s) from normalization.{Colors.END}")

    if not files:
        print(f"{Colors.YELLOW}No MP3 or M4A files found to adjust.{Colors.END}\n")
        return 0, 0
        
    print(f"{Colors.GREEN}Starting static volume adjustment on {len(files)} files with {TUNING.max_workers} worker threads...{Colors.END}")
    print(f"{Colors.DIM}Settings: Target Loudness={TARGET_LUFS} LUFS | Max Peak={TRUE_PEAK} dB | Output Bitrate={BITRATE}{Colors.END}")
    print(f"{Colors.DIM}Silence trim: {'ON' if TUNING.silence_trim else 'OFF'} | End pad: {TUNING.silence_pad_dur}s | Loudnorm: {TUNING.custom_norm_cmd or 'built-in whole-track gain'}{Colors.END}\n")
    
    completed = 0
    failed = 0
    
    with ThreadPoolExecutor(max_workers=TUNING.max_workers) as executor:
        futures = []
        for idx, file in enumerate(files, 1):
            futures.append(executor.submit(normalize_file, idx, len(files), file))
            
        for future in as_completed(futures):
            success, filename, error = future.result()
            if success:
                completed += 1
                _safe_print(f"  {Colors.GREEN}✔ Adjusted Volume:{Colors.END} {filename}\n")
            else:
                failed += 1
                _safe_print(f"\n  {Colors.RED}✘ Failed to adjust volume {filename}:{Colors.END}")
                _safe_print(f"{Colors.DIM}{error}{Colors.END}\n")
                
    print(f"\n{Colors.CYAN}{Colors.BOLD}Volume Adjustment Complete!{Colors.END}")
    print(f"  {Colors.GREEN}Success: {completed}{Colors.END} | {Colors.RED}Failed: {failed}{Colors.END}\n")
    return completed, failed


# ---------------------------------------------------------------------------------------
# The loudness *check*: which files were never normalized, and which ones are finished
# ---------------------------------------------------------------------------------------
#
# `run_loudness_normalization()` above re-encodes everything it is pointed at, which is the right
# behaviour for a folder that has just been downloaded and the wrong behaviour for a library that
# has been through this program once already. A lossy re-encode of a file that is already at
# target buys nothing and costs a generation, so the repair pass asks a different question: which
# files could still be moved by the gain this program would actually apply?

# How far off target a file may sit before the repair pass calls it un-normalized.
#
# This line sat at two dB for a reason that turned out to be a guess about how far a finished file
# can drift, and the drift was measured on 1 Jan 2027 instead: a 626-file library that had all been
# through this program's own loudness pass was walked file by file, and the gain this pass could
# still apply to those finished files came out 0.00 or 0.01 dB nearly everywhere, and 0.05 dB at its
# very worst. A file that never went through anything sits three to eight dB out. So the line moved
# to a tenth of a dB - twice the worst a finished file offered, and a twentieth of what a raw file
# offers - which leaves the half-dB files, which really are half a dB quiet, to be found, and still
# costs a finished library nothing but the measurement that reads it.
#
# Where the line is only matters as much as what it is drawn against: the number is the gain this
# program could actually apply, not the distance to target - see `normalization_needed()`.
REPAIR_NORM_TOLERANCE_DB = 0.1


def normalization_needed(input_i, input_tp, target=None, peak=None,
                         tolerance=REPAIR_NORM_TOLERANCE_DB):
    """Whether one measured file is worth re-encoding: `(needed, gain, reason)`.

    The number the answer is built on is not *how far from target is it* but **how much gain this
    program's own pass could actually apply** - `min(target − measured, ceiling − true peak)`,
    which is what `normalize_file()` computes and not one operation more. That distinction is the
    whole reason the check is written this way:

      A track that measures -19.5 LUFS with its true peak already at the ceiling is 3.5 LU from
      target by the loudness number alone, and this program could only ever give it +0.4 dB. A
      check that read the loudness column would re-encode it on every run, lose a generation of
      its audio on every run, and never once bring it nearer the number it was chasing.

    So "already normalized" here means "this pass would have nothing worth having to do", which is
    the only sense in which leaving a file alone is safe. `reason` is the sentence that goes beside
    the file name, because a check that says nothing about the files it skipped cannot be told
    apart from a check that never looked at them."""
    if input_i is None or input_tp is None:
        return False, 0.0, "could not be measured, so it is being left alone"

    target_lufs = float(TARGET_LUFS if target is None else target)
    ceiling = float(TRUE_PEAK if peak is None else peak)
    wanted = target_lufs - float(input_i)
    headroom = ceiling - float(input_tp)
    gain = min(wanted, headroom)

    if abs(gain) <= float(tolerance):
        return False, gain, ("%+.2f dB to offer, under the %.2f dB line - already normalized"
                             % (gain, float(tolerance)))

    source = "its true peak" if headroom < wanted else "its loudness"
    return True, gain, "%+.2f dB of gain available, from %s - never normalized" % (gain, source)


def loudness_verdict(index, total, filepath, tolerance=REPAIR_NORM_TOLERANCE_DB):
    """Measure one file and say what the measurement means. `(filepath, needed, gain, error)`.

    Prints as it goes, the way `normalize_file()` does, because a folder of four hundred files
    that answers all at the end is a folder that looks frozen for the whole of the walk."""
    input_i, input_tp, err = measure_loudness(filepath)
    needed, gain, reason = normalization_needed(input_i, input_tp, tolerance=tolerance)

    if input_i is None or input_tp is None:
        _safe_print(f"[{index}/{total}] {Colors.DIM}Checked:{Colors.END} {filepath.name}\n"
                    f"  {Colors.YELLOW}└─ {reason}{Colors.END}\n")
    else:
        _safe_print(
            f"[{index}/{total}] {Colors.DIM}Checked:{Colors.END} {filepath.name}\n"
            f"  ├─ Measured: {input_i:+.2f} LUFS | True Peak: {input_tp:+.2f} dB\n"
            f"  {Colors.DIM}└─ {reason}{Colors.END}\n")
    return filepath, needed, gain, err


def loudness_offer_text(offers):
    """One phrase for what a whole folder was owed: the average offer and the biggest one.

    Both are magnitudes. What a person wants out of these two numbers is "was anything here off by a
    lot, and how much on average", and the direction of each file is already beside its name when the
    pass prints its verdicts. It is also the number that shows whether the re-encode line is drawn in
    the right place: a finished library offers hundredths, and a folder that says its highest offer
    was 0.02 dB was not lying when the pass left every file of it alone.

    `offers` holds what `normalization_needed()` computed for every file that could be measured, so
    nothing measured is not the same sentence as everything measured at zero, and is said apart."""
    figures = [abs(float(gain)) for gain in (offers or ())]
    if not figures:
        return "nothing measurable to offer an amount from"
    return "offers avg %.2f dB, highest %.2f dB" % (sum(figures) / len(figures), max(figures))


def normalization_check_summary_line(already, fixed, failed, unreadable, offers=()):
    """The SESSION SUMMARY's one line about the loudness check, ending with what the whole folder
    was owed - the two numbers that tell a person whether the files the pass left alone were really
    left alone because they needed nothing."""
    parts = [f"{Colors.GREEN}{already} already at target{Colors.END}"]
    if fixed:
        parts.append(f"{Colors.GREEN}{fixed} re-normalized{Colors.END}")
    if unreadable:
        parts.append(f"{Colors.YELLOW}{unreadable} could not be measured{Colors.END}")
    if failed:
        parts.append(f"{Colors.RED}{failed} could not be re-normalized{Colors.END}")
    parts.append(f"{Colors.DIM}{loudness_offer_text(offers)}{Colors.END}")
    return ", ".join(parts)


def run_normalization_check(folder, include_subfolders=False,
                            tolerance=REPAIR_NORM_TOLERANCE_DB, workers=None):
    """Measure every file this pass is pointed at, and re-encode only the ones that were never
    normalized. Returns `(already, fixed, failed, unreadable, offers)`, where `offers` holds the
    gain every measurable file was owed - the numbers the summary reports as an average and a
    highest, which is how a pass that skipped 626 files can be checked without re-running it.

    Nothing is written unless a file is further from target than `tolerance` of gain, which is
    what makes this the one pass in a repair run that is safe to point at a finished library: a
    file it leaves alone is untouched in every sense, opened only by the measurement that reads it
    and changes nothing.

    The measurement is the expensive half - every file is decoded once - so the count and the
    thread count are said before it starts. A pass that goes quiet for twenty minutes over a
    library a person has not had measured in years is otherwise indistinguishable from one that
    has stopped."""
    print(f"\n{Colors.CYAN}{Colors.BOLD}========================================{Colors.END}")
    print(f"{Colors.CYAN}{Colors.BOLD}=== LOUDNESS CHECK (LOOSE) ================{Colors.END}\n")
    print(f"{Colors.CYAN}{Colors.BOLD}========================================{Colors.END}\n")

    if not check_ffmpeg_available():
        print(f"{Colors.YELLOW}[!] FFmpeg was not found in your system's PATH.{Colors.END}")
        print(f"{Colors.DIM}    The loudness check needs it. Skipping the loudness pass.{Colors.END}\n")
        return 0, 0, 0, 0, []

    files = audio_files(folder, include_subfolders, TAGGABLE_EXTENSIONS)
    if include_subfolders and files:
        print(f"{Colors.DIM}Subfolders included: {len(files)} file(s) found below {folder}.{Colors.END}")
    if not files:
        print(f"{Colors.YELLOW}No MP3 or M4A files found to check.{Colors.END}\n")
        return 0, 0, 0, 0, []

    threads = workers or TUNING.max_workers
    print(f"{Colors.GREEN}Checking the loudness of {len(files)} files with {threads} worker "
          f"threads...{Colors.END}")
    print(f"{Colors.DIM}Settings: Target Loudness={TARGET_LUFS} LUFS | Max Peak={TRUE_PEAK} dB | "
          f"Re-encode only when more than {float(tolerance):.2f} dB of gain is available{Colors.END}")
    print(f"{Colors.DIM}Every file is decoded once to measure it, so this part takes a while."
          f"{Colors.END}\n")

    already = unreadable = 0
    offenders = []
    offers = []
    with ThreadPoolExecutor(max_workers=threads) as executor:
        futures = [executor.submit(loudness_verdict, index, len(files), path, tolerance)
                   for index, path in enumerate(files, 1)]
        for future in as_completed(futures):
            path, needed, gain, err = future.result()
            if err:
                unreadable += 1
            else:
                offers.append(gain)
                if needed:
                    offenders.append(path)
                else:
                    already += 1

    if not offenders:
        print(f"\n{Colors.GREEN}Nothing to re-encode: every file here is already where this "
              f"program would put it.{Colors.END}")
        print(f"  {Colors.DIM}{loudness_offer_text(offers)} across the {len(offers)} file(s) that "
              f"could be measured.{Colors.END}\n")
        return already, 0, 0, unreadable, offers

    print(f"\n{Colors.BOLD}{len(offenders)} file(s) never got normalized and will be re-encoded."
          f"{Colors.END}\n")
    fixed = failed = 0
    with ThreadPoolExecutor(max_workers=threads) as executor:
        futures = [executor.submit(normalize_file, index, len(offenders), path)
                   for index, path in enumerate(offenders, 1)]
        for future in as_completed(futures):
            success, name, error = future.result()
            if success:
                fixed += 1
                _safe_print(f"  {Colors.GREEN}✔ Re-normalized:{Colors.END} {name}\n")
            else:
                failed += 1
                _safe_print(f"\n  {Colors.RED}✘ Failed to re-normalize {name}:{Colors.END}")
                _safe_print(f"{Colors.DIM}{error}{Colors.END}\n")

    print(f"\n{Colors.CYAN}{Colors.BOLD}Loudness Check Complete!{Colors.END}")
    print(f"  {Colors.GREEN}Already right: {already}{Colors.END} | "
          f"{Colors.GREEN}Re-normalized: {fixed}{Colors.END} | "
          f"{Colors.RED}Failed: {failed}{Colors.END}")
    print(f"  {Colors.DIM}{loudness_offer_text(offers)} across the {len(offers)} file(s) that "
          f"could be measured.{Colors.END}\n")
    return already, fixed, failed, unreadable, offers
