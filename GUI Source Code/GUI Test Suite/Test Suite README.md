# GUI Test Suite

This file is an AI generated summary of the test suite.

Everything in this folder exists to prove the GUI still behaves. The scripts themselves are tracked;
what they produce is not - `copy/` and `captions.png` are gitignored - and nothing here is shipped
with the app. The master copy remains `GUI Source Code/yt-msd-gui.pyw`: nothing in this folder is a
second source of truth, and the regression scripts copy that file rather than treating anything here
as the program.

## Running it

From `GUI Source Code`:

```powershell
python "GUI Test Suite\probe_playback.py"      # 703 playback / search / search-row / seam checks. No visible window, no network, no library writes. AM is the thumbnail a row asks for and no other row asks for twice: the claim that keeps one fetch per video, the tries a failed download gets before the row rests, the cancel that gives the place back without marking the video failed, and the sweep that asks for visible rows before any prefetch. AN is a stream resolution that failed: which errors mean ask again after a wait and which mean ask again after a beat and which mean do not ask again, the ladder of YouTube clients the asks work down, and the ranged fetch every stream link has to pass before the player is handed it. AO is what happens when the stream dies mid-song: the reload that spends a recovery attempt, the same track asked for again keeping the spend, the new track that resets it, and the real seconds of media - not the answered request - being the only thing that can pay it back. AP is the stream the player would not open at all: the same link handed back a measured moment later, the retries that stop, and the point where media that never reported a position is called dead instead of sitting in Opening forever. AR is who owns that fault: the stall clock, the ending at the very top of a track and the stream's own Error all stand down while a try at the same link is still unspent, and go back to being themselves once it is not. AS is whose player it is: a track the listener has replaced drops its re-fetch and its same-link retry instead of winning the player back from the track he just chose. AQ is the click taken out of the ask's way: a search that resolves its own top rows as it lands, a click that joins the ask already running rather than starting a second one, the ask made shorter by asking over IPv4, and the reload that takes a URL the search already resolved instead of minting a fresh one.
python "GUI Test Suite\probe_sync.py"          # 257 sync-chain checks. Loopback sockets only, fixture folders only, no LAN broadcast and no removable device; the Restore Host exchange runs as a real client socket against a real host server over two fixture folders.
python "GUI Test Suite\probe_phone_wire.py"    # 70 sync-protocol checks for a client that is not this program: the Qt-free wire layer driven against a real host over a real loopback socket - discovery, the whole offline-playback session, the refusals at the door, a keepalive, a Restore Host rebuild, a coded push and a code-free one, and the recorded session compared with `fixtures/protocol/phone_session.json`. `PW51`-`PW57` is how long a small copy lives: the half-hour idle window, the sweep that takes an idle entry and the `.part` a killed conversion left, the touch a cache hit writes, and the names a sweep may delete. `PW62`-`PW65` is the conversion recipe written into that name: an entry names the recipe that made it, an entry made by another recipe is never the file this host names for the same recording (which is what makes a phone that re-asks after `copy_rev` moved be answered with the new bytes and not the pictureless old ones), and the drop takes another recipe's entries while the name guard still refuses a shape this module never wrote. `PW66`-`PW70` is the queue a phone's own copy used to wait behind: a conversion holds no cache lock, so two recordings convert at once and a `PULL_FILE` is not the width of an ffmpeg run; a second asker of one recording waits on the conversion running instead of writing a second copy of it into the same `.part`; a clear and a sweep leave the entry and the `.part` a conversion owns alone, so the app's start and shutdown clears cannot pull a file out from under ffmpeg; a prefetch runs on `PREFETCH_LANES` and asks ffmpeg for no more than `FFMPEG_THREADS_CAP` however big the Settings thread count is; and one prefetch warms a folder per cache folder and profile, and stands down when the connection that started it goes.
python "GUI Test Suite\probe_windows.py"       # 379 window checks: the settings window, the three chain builders, the sync manager and the visibility badge on a hosted card, the tray bubble, the three update windows, the rename window, the two promises made to the machine - which file Windows starts, which yt-dlp is looked for - what MainApp is assembled from since wave 6, the question a sync asks before it deletes, the window that searches the network for a host and how big it makes itself, and the main window's own start when there is a saved search and no saved session to go with it, and the three windows the Restore Host answer puts on screen and the main-window handlers that drive them, and the filters the Import button opens with - which is what puts a gui_config.json in the list without touching a dropdown. `WN-P` is the phone-copy cache: the start that clears it before the host takes a connection, the close that clears it through the window's whole shutdown, and the sweep an open window runs on a worker. `WN-A26`-`WN-A32` are the ON THIS MACHINE half of the settings window: that the page carries no path of its own any more - the folder label, the Open Folder button and their handler are gone, and the dialog module asks nothing at all about where the program was started from - that the heading still heads the tags box and the button beside it, in that order down the page, and that the words the next copy is started with are saved exactly as typed, a word this build has never heard of saved as honestly as one it has, and handed over at the moment Relaunch Now is pressed rather than as they were when the window opened.
python "GUI Test Suite\probe_shell.py"         # 91 single-instance, crash-reporting and startup-tag checks. The crash log these checks write lands in their own fixture folder, never in the log a user reads. `SH-D16`-`SH-D18` read the shutdown's own lines for where the phone-copy cache clear sits: after the LAN services that served those copies out, on the thread that is closing the window, with the sweep's timer in the list of timers that get stopped. `SH-D19` reads the entry block's renamer-only branch instead, which folds the flag's dashes so that every way of typing `renameronly` opens the renamer and none of them opens the window. `SH-D25`-`SH-D29c` are the words a person types into the settings box: which ways of typing a flag are the same flag (`-art`, `--ART`, `_art`) and which are two different ones (`-a` is not `-art`), that a word this build has never heard of is handed on as written rather than dropped, and that a quoted folder path is one word rather than two - which is why the splitting is done by hand here and not by a shell, because a shell eats the backslashes a Windows folder path is made of.
python "GUI Test Suite\probe_export.py"        # 70 export-package checks. Fixture folders only; every archive built is read back and deleted.
python "GUI Test Suite\probe_trace.py"         # 45 command-trace checks. Fake yt-dlp, ffmpeg, ffprobe and winget stand in for the real ones: no network, no audio touched, nothing installed.
python "GUI Test Suite\probe_local_pane.py"    # 16 local-folder-pane checks: how a folder is filled in chunks, whose number decides each chunk's size, and which module builds the app that fills it.
python "GUI Test Suite\check_glyphs.py"        # 22 icon-caption checks. Paints into bitmaps, never shows a window, writes captions.png. G13 is the transport row painted filled - play, prev and next solid, not the chart hollow play - and the grey ground an armed "stop after current once" wears, which must not be the accent, because a red accent made it read as armed always.
python "GUI Test Suite\probe_tuning_seam.py"   # 14 checks that the settings seam carries across module boundaries.
python "GUI Test Suite\probe_artwork.py"       # 61 album-art checks. Half of it is fixture audio this machine's ffmpeg really re-encodes: a cover that arrives in a file leaves in it, byte for byte, in the same container, at the same tag version. `AR-19`-`AR-58` is the fetch, with every service stood behind a table of answers - the gate that turns away an answer that is not about the recording, the chain that is Apple then Deezer and nothing behind them, a storefront at its limit being set aside for ten tracks and polled again instead of stopping the folder, and what a pass is allowed to remember about a recording it never really asked about. No network, no window.
python "GUI Test Suite\measure_changeover.py"  # optional dev tool: where the time at a real track change goes. Touches the network.
python "GUI Test Suite\measure_copy_queue.py"  # optional dev tool: how many seconds a phone waits for the small copy it asked for, the old discipline against the new one. Converts a real hosted folder into a temp folder it deletes.
python "GUI Test Suite\run_suite.py"            # all eleven at once, in one command - the gate in a minute, not in seven; see 'Running it at once'.

```

## Running it at once

`run_suite.py` is the gate in one command: it starts all eleven scripts at once, one per core, waits for each
to finish, and prints one line per script - its check count, its seconds, its answer - and the total. It is
a runner and not a twelfth suite: it imports nothing of the program, runs each script exactly the way the
list above runs it (`python "GUI Test Suite\<script>"` from `GUI Source Code`), and the line per check still
comes from the script itself, in `copy/logs/<script>.log`, with a failing script's last lines printed beside
its summary line here.

Running them at once is safe because they touch nothing each other touches: each copies the entry point to a
module of its own name (`yt_msd_under_test.py`, `yt_msd_sync_under_test.py`, ...), each keeps its fixtures in
a folder of its own (`copy/sync_fixture/`, `copy/windows_fixture/`, ...), the sockets are loopback on port 0,
`winreg` is a `partial_module` stand-in, the single-instance local pipe belongs to `probe_shell.py` alone,
and `check_glyphs.py` writes `captions.png` and nothing else. No two of them can see each other, so the gate
takes as long as its slowest script rather than as long as all eleven: measured 2026-11-30 on 32 threads, 61
script-seconds of work landed in 37 wall seconds - 1465 checks, exit 0.

Three of them do reach for the same thing, and they are kept apart by a lock between them: `probe_sync.py`,
`probe_phone_wire.py` and `probe_windows.py` all bind loopback sockets in the sync range 63350-63370, and
`WN-J7` asks the program which port it found free - a question about the whole machine, answered by which of
the three is holding what at that moment. Those three never run at the same moment as each other; the other
seven run beside them. A script that fails while the other nine are on the machine is run a second time with
all of them finished, and its line says how many runs it took: a check that passes alone was broken by the
load, and a check that fails alone failed.

`--only probe_sync.py probe_windows.py` (short names work too: `--only sync windows`) runs a piece of the
gate, `--jobs 4` leaves cores for the rest of the machine, `--serial` runs the ten one after the other in the
order this file lists them - the way to measure what running at once saved - and `--machine` prints
`GATE <script> exit=<code> checks=<n>` per script plus a `GATE TOTAL CHECKS = <n>  NONZERO EXITS = <n>`
line, which is the shape `build_dir_cython\run_gate.ps1` writes to `gate-protocol.log`. It exits 0 only when
every script ran and every check passed, so it is safe to chain. It is what the three wrappers that used to
loop over the ten scripts now call: `run_gate.ps1`, `android_desktop_suite.ps1 -Task gate`, and the harness's
`desktop` command (`android\harness\src\main\kotlin\dev\ytmsd\harness\Main.kt`), whose 2 s settle between
probes - the gap `probe_sync.py`'s `SY-P14` needed while the socket the probe before it was tearing down -
went away with the serial loop, because nothing runs before a probe any more.


Every regression script prints one line per check and a final `N / N checks passed`, and exits 1 when
anything fails, so they are safe to chain. Those ten are the gate - 1524 checks, measured on 8 Dec 2026 -
and they are what a
wave is measured against before it is accepted. `probe_playback.py` is the one to run after any edit to
the `.pyw` or to `yt_msd/`; `probe_sync.py` is the one to run after anything in the sync chains - the
TAG.yaml marker, the socket protocol, either end of a chain, the Restore Host offer registry and the
exchange built on it, the removable-media worker, or the message a host puts on the network a moment
after it comes up and the beacon that reads it; `probe_phone_wire.py` after the wire protocol itself -
`yt_msd/sync/protocol.py`, `yt_msd/sync/wire.py`, the host's answers, or the protocol version;
`probe_windows.py` after any window, the setting it writes, the question a sync asks before it deletes and
the windows the Restore Host answer needs, the box that says this copy has just become a new version, or
the startup entry and yt-dlp lookup the
program asks of Windows; `probe_shell.py` after the crash reporting or the single-instance name;
`probe_export.py` after the shape of an exported package; `probe_trace.py` after anything that starts
another program - the yt-dlp funnels, the ffmpeg and ffprobe calls, winget, the copy that runs the
renamer - or after the flag that decides whether any of it is printed; `probe_local_pane.py` after how
a folder is filled onto the screen; `check_glyphs.py` is the one to run after anything that paints a
caption, a tooltip or a button rule.

The split that produced `yt_msd/` is closed. The wave plan in `.test_harness/refactor/waves.py` ran
from 1 to 5g and moved 72 of the entry point's 73 top-level blocks; the 73rd is `MainApp`, and it
stays in `yt-msd-gui.pyw` on purpose - it is the last large piece the compiled build holds
(`build_gui_cython.py` compiles the entry point into a single `.pyd` while `yt_msd` travels as plain
Python), a class split across modules runs exactly as the one class does, and the time in this
program goes to VLC, ffmpeg and the network rather than to attribute lookup. So there is no wave
left to run: `python .test_harness/refactor/splitlib.py analyze` reports `LEFT IN THE .pyw BY
DECISION : 1` with the reason, `BLOCKS THE PLAN STILL OWES : 0` and `... of them over 150 lines : 0`,
and `check_wave` refuses any wave that lists `MainApp` until `LEFT_BY_DECISION["MainApp"]` is deleted
from `waves.py` - which is the edit that reopens the question, if the class ever outgrows being read
as one piece.

Wave 5h was the last one and it moved nothing: it removed 117 names the entry point imported back
from the package that nothing reads - not the file that imports them, not `mod.<name>` in the suite,
not a string the suite contains - together with the thirteen wave banners that still promised a
final wave, taking `yt-msd-gui.pyw` from 6,995 lines to 6,882. `.test_harness/refactor/prune_reexports.py`
does it and `.test_harness/refactor/splitlib.py analyze` reports `... of which nothing reads
anywhere : 0`, so a wave that moves code out and leaves its import behind shows up as a number
rather than quietly adding to the file. Names the suite reaches are kept on purpose: a good third of
what remains in the import layer exists so a check can find it.

Wave 6 is listed in `LIFTS` in that same file rather than in `WAVES`, because it moved methods and not
blocks: `MainApp` stayed, and the five methods that had outgrown a screenful went into modules it now
inherits - `yt_msd.ui.bootstrap` (`__init__`), `yt_msd.ui.layout` (`setup_ui`), `yt_msd.ui.stylesheet`
(`apply_theme`), `yt_msd.ui.settings_reset` (`reset_to_defaults`) and `yt_msd.ytdlp.batch`
(`start_batch_download`, whose nested `_run_batch` and `download_single` went with it). 1,618 lines,
cut and pasted at the same indentation, which is why `verify.py` still reports not one changed line in
any of them. `.test_harness/refactor/lift_methods.py` writes those modules and refuses a method whose
out-edges still point at the entry point. `yt-msd-gui.pyw` went from 6,882 lines to 5,252, and the
longest thing left in it is 132 lines.

Three checks moved with it, and the one that complained loudest was the one that was right. `WN-G9`
refuses a module under `yt_msd` that reads its own `__file__` for a location, and the constructor had
done exactly that to decide where `gui_config.json` lives - after the move it would have been
`yt_msd/ui/`, so it reads `program_folder()` now. `Z41` and `LP9`/`LP9b` were text windows pinned to a
place in the `.pyw`, so they now ask the same questions of the whole program. The wave also left 18
imports nothing read behind, which `analyze` reported and `prune_reexports.py` removed.

Five checks were added rather than re-pointed. `WN-H1`-`WN-H5` ask the question the rest of the suite
is structurally unable to ask: every other check drives `MainApp`'s methods as unbound functions on
hand-made stand-ins, so a shadowed method, a duplicated one or a base in the wrong place would have
left all 847 of them green. They assert that the five mixins are inherited ahead of `QMainWindow`,
that each lifted method resolves to the mixin that owns it, that none of the five is redefined in
`MainApp` on top of the mixin that holds it, that the constructor resolves to `BootstrapMixin` rather
than to the Qt one behind it, and that the signals `MainApp` wires its threads to are still declared
on the class itself.

## What is in here

| name | what it is |
| --- | --- |
| `probe_playback.py` | The regression harness, sections `A`-`AI`, `AJ`-`AO`: prefetch and what it hands the player, stream resolution and expiry, the three "Stop after current" states, the results-list scroll reset, the one-shot stop a new search arms, the stream-liveness watchdog and its resume grace, what a track that ran to its end is held as (a replay), `AA`: a stream URL fetch that a newer pick has superseded being stopped rather than run out - the registry, the kill, the `StreamFetchSupersededError` a killed run raises and what the play and reload paths do with it, plus the wiring that makes a search, a pick and a session restore agree on which fetch is still wanted, `AB`: the channel name a search row wears and the search that is asked again when every entry came back naming no owner, `AC`: the play button a result thumbnail wears while the pointer is on it - built, hidden, torn down, replaced and scrolled out from under a pointer that never moved, and `AE`: the playback clocks - the read-ahead trigger and the stall threshold - moved through the seam with the player's own decision watched at each step, because a constant the harness reads while the player reads a stale copy is the failure mode a wave that moves constants has, and `AF`: a track picked while the player is still starting - held by the 200 ms retry rather than dropped, nothing fetched and nothing handed to VLC while libVLC is being set up, announced once and then thinned to one line per five seconds of waiting, the same notice from a search row and from a local file, the retry count cleared when the pick finally gets through so a later wait announces itself too, and the two trace lines - how long libVLC took to become ready and how long the pick was held - printed when `--trace` asked for them and not one character printed when it did not; and `AI`: a search row whose title key is there and empty - the shape of row yt-dlp answers for a withdrawn upload a playlist still lists, and the row a results window died on mid-draw - named by `entry_display_title` out of whatever it does name (title, fulltitle, channel, id) and then drawn by the real `build_result_ui` and the real queue-item builder, which are the crash site rather than a stand-in for it. It copies the `.pyw` to `copy/yt_msd_under_test.py` because importlib cannot import a `.pyw`, then drives `MainApp` methods against harness objects holding only the attributes the method under test touches. `AA` stands its own fake in for `subprocess` so a resolution can be inspected and killed without a process ever being spawned, and `AC` stands its own fake in for `QCursor` so a row can be pointed at and un-pointed without anybody's mouse moving - both through `harness_seam`, which puts them wherever the program is currently reading them from; its rows are built by the real `build_result_ui` in a window shown at `-32000`, off every screen, because a row is only under a pointer if it is on screen at all. Its `SEAM` section is the harness checking its own instrument: that a replacement lands on the code the program actually calls. |
| `harness_seam.py` | Not a check - the instrument the checks patch through. `seam.patch(name, value)` reads the corpus with ast, finds every module that holds `name` at module level (the entry point's re-export included), and writes to all of them; `seam.restore(name)` gives each module back the value it held for itself. It exists because writing into the entry point stops meaning anything once a name has moved: the patch lands on a copy no caller reads, the check stays green, and it tests nothing. `seam.partial_module(real, **overrides)` is the other half - a stand-in that replaces only the names named and leaves every other attribute genuine, which matters when the name being patched is `subprocess` and the audio helpers import it too. |
| `probe_sync.py` | The sync-chain harness, sections `SY-A`-`SY-R`, written before wave 4 so the move had something to preserve: `SY-A` the TAG.yaml marker a chain leaves on a drive and what reads back out of it (style, owner, alternate names, the `XXXX` placeholder that is not a chain), `SY-B` the two forms `last_synced` takes - epoch in the chain dict, wall-clock string in the marker - and the clock grace between them, `SY-C` the drive scan that finds tagged folders one level down, `SY-D` the id a runtime removable chain gets, `SY-E` chain persistence in the same `gui_config.json` `MainApp` writes (pauses, Wi-Fi binding and the stray-key fold, the legacy file migration), `SY-F` the primitives a link is built out of (length-prefixed messages, the hash both ends agree on, the temporary file that never survives a bad hash, per-drive locks, throttled progress), `SY-G` what `SyncHostServer` answers a client, `SY-H` what `SyncClientWorker` downloads, deletes and leaves alone, `SY-I` the removable worker's copy decisions, `SY-J` the failsafe that refuses to roll a newer drive back to an older copy and the question it asks before it does, `SY-K` the hosted folder watcher's debounce, `SY-M` the number of files a client chain may delete before it has to ask and the `PING` that keeps its host patient while it decides, `SY-N` which chains a host is willing to name to somebody who has not authenticated - the beacon, the UDP probe answer, the `HELLO` answer, and what `HostScanner` makes of each answer including the one an older build gives, `SY-O` what a host calls its own chain and where the client keeps that name - a host hosting two chains naming both, the name in the answer that lets a client in, the name saved in the client's chain record, the name learned by a sync that reaches its host and by the search that finds a host whose address moved - and `SY-L` the seam again; `SY-P` Restore Host - the answer a sync can be given besides Keep and Delete: the code alphabet with the look-alikes taken out and the shape a typed code is read in (`SY-P1`-`SY-P2`), the host's offer registry - one open offer per chain, a newer request replacing the older, a wrong code closing rather than leaving an offer open to be guessed at, an unused offer expiring on its own, and a card refresh cancelling only the code its own window holds (`SY-P3`-`SY-P7`), the path rule no restored file may climb out of (`SY-P8`), the exchange at the host end - the answer that says the host is waiting without putting the code on the wire, the code held only in the host's own callback, the `PING` that keeps a host patient while a code is read off another screen, a code closed on the host's screen reported to the machine that was waiting for it, the shortlist a host builds from what its own folder still needs, a folder mid-rebuild refusing an index, a file and a second rebuild each with a reason that says why, and refusals that neither write anything nor close the connection (`SY-P9`-`SY-P20`), the client half asking, waiting, listing and sending only the files the host comes back and asks for (`SY-P21`-`SY-P22`), a mistype or a code nobody read ending the restore on the client's own side and leaving both folders as they were (`SY-P23`-`SY-P24`), the answer a window hands back being read as one of the three names this program has for an answer, and the wording both questions carry through unchanged (`SY-P25`-`SY-P26`), a refused restore told apart from a host that could not be reached at all (`SY-P27`), and `SY-P28`-`SY-P32` running Keep, Delete and Restore Host through a whole worker run over two fixture folders, each with the host asked the same question in the same words, `SY-Q` Push To Host - the client half that offers its own new files to the host before the sync that follows would delete them out of its own folder, the code the host shows and the refusal that still leaves the folders matching - and `SY-R` the message a host puts on the network a moment after it comes up: its own message type, the port a client would fetch from and the address it came from, the codes it is allowed to name and the private ones it is not, and the beacon that reads one - including a beacon built before that message existed, which reads it, ignores it, and goes on delivering the chain updates it has always delivered. Sockets are loopback only and LAN discovery is patched out, so no check can put a packet on the network; everything it writes goes into `copy/sync_fixture/` and is deleted again at the end. |
| `probe_windows.py` | The windows harness, sections `WN-A`-`WN-P`: the settings window and where each of its controls writes, the folder the copy was started from and the words the next copy is started with, the three windows that build a chain, the sync manager that lists and pauses and removes them, the playlist picker, the tray progress bubble, the three update windows, the rename-from-metadata window and the names it writes onto files, and `WN-G` - the two promises the program makes to Windows: the startup entry it registers names the file the program was started as rather than the module that asked for it, a `yt-dlp.exe` placed beside the program is looked for beside the program rather than inside `yt_msd/`, and no module under the package reads its own `__file__` for a location; `WN-I` the question a sync asks the user before it deletes more than its chain allows, and since Restore Host the three windows that answer puts on screen and the main-window handlers that drive them - the gate that parks a worker until a window has answered, and which window a question is asked of (`WN-I9b`-`WN-I15`), the window that asks a person for a code and the one that shows it on the host's own screen with its countdown and its refusal to cancel itself twice (`WN-I16`-`WN-I27`), and the handlers that keep an offer alive while the sync manager is open, settle the four host events into one outcome, and keep a folder change arriving mid-rebuild off the notice (`WN-I28`-`WN-I35b`); `WN-J` the window that searches the network for a host - what a found host fills in, the port it remembers, the thread it will not let outlive the window - and the once-only notice a Host is given about chains that were already visible before the visible/private choice existed; `WN-L` the size *Connect To Remote Chain* gives itself - measured off the widgets rather than off a screenshot, because the window used to be `setFixedSize(520, 640)` and its own rows did not fit in it once a search had put a host list inside - and the name a host gives its own chain arriving on the client: two chains on one host being two rows, the row picked filling the name the local folder is made from, a name typed at the box outranking it, and the host's name kept beside it in the record and on the card; and `WN-K` the main window's own start, run by lifting the restore half of `setup_ui` out of `yt_msd/ui/layout.py` and running it over a stub holding only the attributes it asks for - a saved search with the session option off, which is how every new install starts and which used to end in an `UnboundLocalError` before the window was drawn, with the saved-session and saved-playlist starts checked alongside it, and the rename pass asked not to clean a name its prompt never settled on, `WN-M` the box a copy puts on screen the first time it starts as a version it has not reported before - which version counts as news and which is silence, the record that keeps it a once-only box written into the same `gui_config.json` before the window is ever answered and read back by the next start, including a settings file written by a build that kept no such record, and the release page the box links to, named the way every release in this repository is named - along with what a host says to the clients of its chains when it comes up: which chains it names, that a private chain is named in nothing, that a machine with no host server running says nothing either, what Force Sync All adds to the network beside the message it has always sent, and what a client that follows one of the chains named starts - the ordinary auto-sync pass, the same call its own timer makes. `winreg` is replaced with a recorder for the length of those checks, so the real HKCU startup entry is neither read nor changed; `WN-P` the phone-copy cache - the small copies a host converts for phones are thrown away on the way into a session before the host takes a connection, on the way out through the window's whole shutdown, and swept while the window is open on a worker thread at an interval inside the idle window it measures, driven on the window's own handlers with a stand-in holding only the folder its host was told to use. Fixture folders only, under `copy/windows_fixture/`. |
| `probe_shell.py` | The shell harness, sections `SH-A`-`SH-E`: the local name that keeps a second copy from starting and what the first copy does when asked, which folders a crash log may live in, what an entry says, how the log is kept from growing without bound, the throttle that logs a repeating fault instead of dialoguing it, the guards that keep a dialog from being raised where no window can raise it, the three roads an unhandled error takes - the interpreter hook, the thread hook and the unraisable hook - and everything handed back afterwards. Its `QLocalServer` / `QLocalSocket` pair is the program's own mechanism driven for real on a named local pipe, and the crash log these checks write goes to `copy/shell_fixture/`, never to the log a user reads. `SH-D16`-`SH-D18` read the lines of the window's own shutdown for where the phone-copy cache clear sits - after the LAN services that served those copies out, on the thread closing the window rather than on a daemon thread the interpreter exit would kill, and with the sweep's timer in the list of timers that are stopped. `SH-D25`-`SH-D29c` are the words a person types into the settings box for the next copy to start with: which ways of typing a flag are the same flag and which are two different ones, that a word this build has never heard of is handed on as written rather than dropped, and that a quoted folder path is one word rather than two. `SH-D41`-`SH-D42` are the album-art source of a renamer copy that no window started: it reads the setting from the file beside the program, the way it already reads the folder the picker should open, and a `--art-source` typed on the line still answers ahead of it. |
| `probe_export.py` | The export harness, sections `EX-A`-`EX-H`: the vocabulary a package is known by, the three cases `build_exported_config` answers, `export.yaml` written by hand and read back by the program, the name a folder takes inside the archive, the walk that copies a music folder into it, a package built by these functions and read back by them, the window that asks for a package, and the seam again. Everything it writes lands under `copy/export_fixture/` and is deleted at the end. |
| `probe_trace.py` | The trace harness, checks `TR1`-`TR45`: that `--trace`, `-v` and `--trace=all` are read and then dropped before Qt or the renamer's own argparse can mistake one for something else; that off means not one character printed and nothing buffered for later; that turning the gate on changes nothing about the call being watched - same returned path, same progress-callback count, same exception raised; and that what is printed is the whole command, including which program was resolved to run it. `TR11`-`TR13` are why the trace never prints a resolved stream URL: the formats offered, the host they come from and the size are printed, the signed query never is, and the player still gets the URL whole. `TR16` and `TR17` hold the feature's one performance promise - sixty progress lines from yt-dlp come out as one line of chatter while every line that names something (a destination, a conversion, an error) passes through. `TR21`-`TR25` are the renamer's half of it: the ffmpeg command as actually built, the silence-trim filter intact through the wrapping, the codec chosen for the suffix, and the per-file ffprobe question kept out of level 1 because a library folder of a few thousand songs is a few thousand lines answering nobody's question. `TR28b`-`TR28d` are winget installing yt-dlp - the command, the last thing winget said, and a machine with no winget saying so. `TR29`-`TR31` cover where the lines can go - dropped rather than raised when there is no console, kept when the console cannot take the box-drawing characters, and eight background threads producing eight whole commands rather than one interleaved mess. Fake yt-dlp, ffmpeg, ffprobe and winget are written into `copy/trace_fixtures/` and stood in through the same seams the program uses to find the real ones, so no request leaves the machine, no real audio is touched and nothing is installed. `TR39`-`TR40` are the stream ladder on the account: that a link which refuses the one header the player is given is printed as the player that minted it having failed, naming the player asked next, and that a ladder with nothing left to ask ends with a line saying so. `TR38` reads `build_gui_exe.py` itself: the launcher folds the renamer flag's dashes the same way the program does, because the launcher is what decides whether a packaged start gets a console at all, and it decides before anything of the program has been read. |
| `probe_local_pane.py` | Written for wave 5g, which moved the five `LOCAL_RENDER_*` constants into `yt_msd.ui.render` - nothing in this suite touched the local folder pane before it. `LP1`-`LP12` drive `_local_screenful_rows` and `_fill_local_chunk` against a pane stand-in that holds a viewport height and a minimum height it was told, and check each constant by moving it through the seam and watching the next chunk change size: the screenful floor, the budget a chunk is measured against, the ceiling over it, the floor under it, and the height the pane is handed while only its first chunk exists. No folder is scanned, nothing is written, no window is shown. |
| `probe_tuning_seam.py` | The 14 checks on the one seam the split has introduced that had no coverage of any kind before it: `yt_msd.audio.tuning.TUNING`, the object that replaced the four module globals the settings dialog used to write. It proves a write made from the entry point is visible to the module that reads it, that `from_settings()` decides the way the three call sites used to, and that a settings value survives into a subprocess. |
| `probe_artwork.py` | The album-art harness, `AR-1`-`AR-98`. Half of it is the promise a re-encoding pass makes about a picture it did not ask for: an m4a with a cover normalizes instead of failing the run, an mp3 leaves with the JPEG bytes it arrived with rather than the muxer's PNG of them, the rename pass's own tagger leaves a cover where it is, and a cover that cannot be put back is said out loud while the file is still counted as normalized. The other half is where a cover comes from, with every service stood behind a table of answers so that no check can fail because a storefront is having a problem: the gate (`same_recording`) taking and turning away the phone's own logged answers, `ART_SOURCES` being Apple then Deezer and nothing behind them, the asks of one service paced and arriving named, a 429 read as a limit and not as "no cover", a storefront at its limit set aside for ten tracks and polled again on the eleventh, back in the chain the moment it answers and one wasted ask per interval while it does not, a limit waited out in a ladder of quiet that grows into the minute Apple's own throttle was measured to need and a stated `Retry-After` obeyed rather than guessed at, while the folder is walked to the end of it, a lookup nothing answered at all counted as no answer rather than as no cover, the key a cover is kept under, what the cache may remember and what it must never remember, the picture policy (never up, a photograph stays a JPEG), and the pass's one summary line. Fixture audio through this machine's ffmpeg, `copy/artwork_fixtures/` only, and never the network. |
| `probe_phone_wire.py` | The phone harness, checks `PW1`-`PW70`: the Qt-free wire layer (`yt_msd/sync/wire.py`) driven against a real `SyncHostServer` over a real loopback socket, exactly as a client that is not this program drives it - that the wire layer and the protocol module import no Qt and load none, that every command and status `protocol.py` names is a word `host.py` really says, the `HELLO` discovery a phone runs and what a private chain may be told to a machine that has its code, the whole offline-playback session (`AUTH` with the protocol version, `GET_INDEX`, two `PULL_FILE`s verified by the announced hash, a re-pull, `GET_CONFIG`, `PING`), the refusals at the door read as refusals, a keepalive that hands the socket back clean, the whole Restore Host exchange - requested, taken away mid-read, code mistyped, given up, rebuilt with nothing deleted - and a Push with a code and a Push from a trusted address, with the host keeping its own copy of a name it holds. It is the only suite here that does not import the entry point, because a phone speaks to the package. Loopback sockets on port 0 and `copy/phone_wire_fixture/` only. `PW51`-`PW57` is how long a small copy lives - the half-hour idle window, a sweep that takes an idle entry and the `.part` a killed conversion left behind while leaving a conversion made minutes ago of a recording dated months ago, the touch a cache hit writes so a phone working through a library keeps the entry under it, and the name test that keeps a sweep of derived audio from taking a file the cache never wrote. `PW66`-`PW70` is the queue a phone's own copy used to wait behind - a conversion holds no cache lock, so two recordings convert at the same moment; a second asker of one recording waits on the conversion that is running instead of writing a second copy of it into the same `.part`; a clear and a sweep leave alone the entry and the `.part` a conversion owns, so the app's start and shutdown clears cannot pull a file out from under ffmpeg; a prefetch runs on `PREFETCH_LANES` and asks ffmpeg for no more than `FFMPEG_THREADS_CAP`, however big the thread count in Settings is; and one prefetch warms a folder per cache folder and profile, and stands down when the connection that started it goes. It needs no conversion and no ffmpeg: an entry is a file with the name `cache_path_for` writes. |
| `fixtures/protocol/phone_session.json` | The recorded session `probe_phone_wire.py` compares against: 18 frames - every frame the client sent and every frame the host answered, in order, with the digest of the bytes that followed each `SENDING`. Written by `python probe_phone_wire.py --record`. **The contract a phone client is written against**: changing it is a protocol change, and it is reviewed like one. It is tracked by a negation in `.gitignore`, because the repo ignores `*.json` and this file is not scratch. |
| `check_glyphs.py` | The icon-caption check that used to be several throwaway scripts in the OS temp folder. It asks Qt whether every private-use codepoint the source paints has a glyph on this machine, and then measures what the real buttons paint - a shape, or the hollow fallback box. |
| `captions.png` | The sheet `check_glyphs.py` writes: the app's own captions at the sizes the app uses, beside the box they must not be, and every caption codepoint with the font's answer. A by-product, not an input - rewrite it by re-running the script. |
| `measure_changeover.py` | Not a regression check. It times `resolve_stream_url()`, the libVLC open and `get_length()` on a real machine, which is the only way to know how much a prefetch can possibly save. The only thing here that touches the network. |
| `measure_copy_queue.py` | Not a regression check, and not a gate addition either. It answers "how many seconds does a phone wait for the small copy it asked for?" over a real hosted folder, twice: once with the discipline the tree had before 9 Dec 2026 - the cache lock held across the whole ffmpeg run, `-threads` straight from Settings, one worker per recording - rebuilt in the file because the real one is gone, and once with what `transcode.phone_copy` does now. It converts a gigabyte of a person's actual library, so it is run when the machine is free; it writes nothing outside a temp folder it deletes again, and touches no network. |
| `copy/` | The throwaway `.py` the harness imports, rebuilt from the `.pyw` on every run. Safe to delete at any time. |
| `__pycache__/` | Python's own residue. Safe to delete at any time. |

## Rules that keep it honest

- **A check label never moves.** A gap in the numbering means a check was removed as redundant, and
  the gap is listed below rather than back-filled, so an older entry in `AI Readme.md` naming `Y24`
  or `J15` still points at the right promise.
- **Behaviour first, source-text second.** Most checks drive the code and read what came out. A
  handful read the source as text where a promise is awkward to reach with fixtures; those say so in
  their label, and each is paired with a behavioural check of the same promise.
- **A replacement lands where the program reads it.** Nothing in this suite writes into the entry
  point's namespace: `mod.<name> = fake` injects behaviour only while that name resolves in the
  module the suite imported, and the split means a name may now resolve somewhere else. Replacements
  go through `harness_seam.patch()`, which writes to every module holding the name. A name nothing
  owns is refused outright, because a patch that silently does nothing is worse than a check that
  fails. `SEAM1`-`SEAM10` hold this, and `.test_harness/refactor/splitlib.py` reads the suite's
  syntax to refuse any wave that would put a name back in that shape.
- **Nothing here may write.** No config file, no library file, no network, no visible window - with
  the exceptions of `measure_changeover.py`, which needs the network, and `measure_copy_queue.py`, which
  needs a real hosted folder and converts into a temp folder it deletes again - both say so in their own
  docstrings. `probe_sync.py`
  keeps to the same rule in the two places a chain cannot be proven without it: its sockets are
  loopback only (`127.0.0.1`, including a fake host listening on an ephemeral loopback port, and LAN
  discovery patched out so nothing is ever broadcast), and its files are fixture folders under
  `copy/sync_fixture/` that are rebuilt at the start of a run and deleted at the end - never a
  removable device, never the app's own config folder, never the library, never the startup registry.
- **Glyph checks must not set `QT_QPA_PLATFORM=offscreen`.** The offscreen plugin's font database
  holds no private-use codepoint at all, so under it every icon caption in the app reports as
  missing. `check_glyphs.py` uses the normal platform and paints with `grab()`, which does not need
  a widget to be shown.
- **`probe_playback.py` stays on the normal platform for the same reason** - `Z1` asks this
  machine's font the same question - so section `AC` owns its pointer instead of moving the real
  one: it swaps `QCursor` through the seam for a stand-in that says where the harness puts the
  pointer, shows its
  rows in a window at `-32000` because a widget is only under a pointer if it is on screen at all,
  and sends the Enter and Leave Qt itself sends on a hover. `.test_harness/probe_thumb_hover_fix.py`
  runs the same cases the other way round - offscreen, a real cursor, Qt's own dispatch - which is
  where the two agree, and `.test_harness/probe_thumb_hover.py` is the measurement of what Qt
  reports on its own, which is where a stuck button and a missing button come from.

## Pruning done when this suite was assembled

The harness moved here out of `%TEMP%\ytmsd_playback_probe` on 25 Oct 2026, and 16 checks were folded
or dropped on the way - 338 down to 322, with the same coverage:

| label | what happened |
| --- | --- |
| `E7` | folded into `E6`: "what was resolved" and "what VLC was given" are one promise about one prefetch. |
| `H5` | dropped: the H fixture's stop-after hold leaves the replay glyph, which `Z11` already asserts on a fixture that really is finished. |
| `H7a` | folded into `H7`: dropping the decided successor and re-arming the read-ahead are one reset. |
| `I5`, `I6` | folded into `I4`: a fresh list clears the successor, the cached URL and the trigger key together. |
| `I7` | kept, but made real - it used to assert `True` after calling the reset, which reported nothing whether or not the call worked. |
| `K2` | dropped: `K4` already proves "too early prefetches nothing", and `K2` said the same thing at a wider margin. |
| `N9` | folded into `N8`: a stopped track and the id left behind by a finished one are refused by the same guard. |
| `J12`, `J13` | relabelled `J12a`, `J13a`. The stop-after caption checks already held those labels, so two different checks were answering to the same names. |
| `W12` | rewritten rather than removed. It used to assert that `build_gui_cython.py` exists, which `J14` already asserted; it now asserts that `yt_msd_gui.pyx` carries this exact source, which is the promise worth keeping. |
| `X22a` | dropped: `X8` already proves a stalled stream is held dead while the cooldown refuses a fetch. |
| `X62` | dropped: `X1` already pins `STREAM_URL_MAX_AGE` at `30 * 60`. |
| `Y17` | folded into `Y16`: Erroring and still-Opening are both "not provably playing". |
| `Z13b` | folded into `Z13`: the re-resolve and the media it produced are one outcome. |
| `Z39` | folded into `Z38`: the hold and the look-ahead it consults are written in the same branch. |
| `Z43` | folded into `Z42`: the named constants and the one place that captions that button. |
| `Z46` | folded into `Z45`: the died-early stream is not held *because* the verdict is not the raw `Ended` state. |
| `Z52` | dropped: `Z47` already proves a Play press restarts a reload the watchdog gave up on, and reads more of the state while doing it. |
| `Z56` | folded into `Z40` and `Z41`: the in-flight flag is initialised with the rest of the hold state and cleared on both sides. |

`A2`, `A3`, `X2`, `X3` and `X4` were tightened at the same time, from "some positive number" to the
numbers the code actually uses - 4 cached URLs, 15 minutes, 8 seconds, 3 attempts, 15000 ms - which
is what makes them worth re-running.

`glyph_probe.py`, `glyph_render.py`, `glyph_final.py`, `probe_glyph.py`, `stop_after_glyph_picker.pyw`,
`backslash_check.py`, `escape_test.txt`, `out.txt` and the picker/candidate PNGs were left in the temp
folder and deleted with it. Every question they answered - is this codepoint drawable, does it paint
as a shape rather than a box, does the app's own QSS rule actually apply the family it names - is
answered by `check_glyphs.py` now, against the app's real rules. The one-off survey that compared
candidate replay glyphs and settled on `U+E72C` is not repeated here; its result is recorded in
`AI Readme.md` (gotcha 37).


## Added with the search-row filter and the dead-row changeover (23 Nov 2026)

`probe_playback.py` went 439 to 515 and the gate to 985. Nothing was folded and no label moved.

- `AB31`-`AB43` which rows a search may show at all: the channel a query is named for, its uploads shelf and a playlist that came back among the tracks are
  refused; a live row with no duration, a short and a radio row are kept; a row of another extractor is judged by nothing here. The shapes are the ones measured
  on a live `ytsearch15:F5ve` answer, whose first row is the band's own channel (`id=UCV1YxS0AVPOrx_HDj9Pgt8Q`, `url=https://www.youtube.com/channel/…`).
- `AB44`-`AB51` the row under a second long, and the one deeper fetch - `--playlist-items 16-30` of `ytsearch30:` - that replaces refused rows. It happens only
  when something was actually refused (`AB49`), not when the list filled itself (`AB50`); it stops at fifteen rows with no repeats (`AB48`); and a half that
  fails keeps the rows already in hand (`AB51`). `AB41` moved from `call[3]` to `call[2:4]` for one reason - the deeper call carries the `--playlist-items` pair
  the original search does not, so the third and fourth arguments are what stay comparable between the two.
- `C10`, `C16`, `E10`-`E12`, `K10`-`K14` and `N17` the read-ahead's scope: a track is read ahead for in its last 30 seconds whatever the stop-after state is and
  however that track got onto the player, and the decision belongs to the track now on the player rather than to the track it was decided for. `C10` and `N17`
  were **rewritten rather than added to**: both used to assert the armed-state gate this wave removed, and a label that asserts the opposite of what the program
  now does is worth keeping as a rewritten check rather than as a gap. The `E7` gap listed above stays a gap - the new look-ahead checks are `E10`-`E12`.
- `AH1`-`AH15` a changeover to a row with no stream behind it: the row after it starts (`AH1`), the dead row is tried once and no more (`AH2`), the listener is
  told which row was skipped (`AH3`), the list is not rearranged to do it (`AH4`), the allowance is the program's own `STREAM_ADVANCE_SKIP_LIMIT` (`AH14`) and any
  track that does start pays it back (`AH5`, `AH15`). `AH6`, `AH9` and `AH11` hold the half that must never move: a failure the listener caused by clicking a row
  is theirs to retry, and nothing plays behind their click.
- Two pieces of the harness itself grew, and both are load-bearing for the above: `Sig.connect()` is now recorded, because a signal the window connects at
  start-up was otherwise invisible to the fixture (`AH13` asks about it directly), and `patch_resolve(..., fail_for=...)` makes exactly one video id
  unresolvable so that a scripted search list can hold one dead row while every other row plays.


## Added with the volume read-out picked out under a click (24 Nov 2026)

`probe_playback.py` went 515 to 521 and the gate to 991. Nothing was folded and no label moved. `AG23` was **relabelled rather than rewritten**: it has always
driven `setFocus()`, which is the road the Tab key takes into the box, and its label said click. What it asserts is unchanged.

- `AG32`-`AG36` the road a hand on the mouse takes into the volume read-out: nothing picked out while another control holds the caret (`AG32`), the focus half of
  the click picking 73 out of 73% and leaving the sign alone (`AG33`), the press that same click delivers leaving it picked out all the same (`AG34`) - the promise
  the box did not keep before, because `QLineEdit` answers that press by putting the caret where the pointer landed and losing the selection with it - one key
  after that replacing the whole number instead of landing inside it (`AG35`), and a click on a box that already holds the caret placing the caret and picking
  nothing out (`AG36`), which is the half that must not change because it is how one digit is edited.
- `AG37` is the source-text pair to `AG34` and `AG36`: one `_pick_out_the_number` for both roads in, and the flag that remembers the click set only for
  `Qt.MouseFocusReason` and cleared again by the single press that came with it.
- The order these checks ask for was measured first, in `.test_harness/scratch_volbox_click.py`, with `QTest.mouseClick` - `QApplication.sendEvent`, which is how
  every press in this suite is delivered, hands a widget the press *without* the focus a pointer causes, so a press-only harness cannot see the undo at all and
  `AG34` would have been written against the wrong order. `QtTest` is not imported here: the two halves are asked for by hand, `setFocus(Qt.MouseFocusReason)`
  then `_ag_press`, in the order that measurement showed them.


## Added with a nameless search row, and a connect window that sizes itself (24 Nov 2026)

`probe_playback.py` went 521 to 537, `probe_sync.py` 174 to 180, `probe_windows.py` 183 to 201 and the gate to 1149. Nothing was folded and no label moved, with
one exception: `AB23` counts the readers of a channel name, and `entry_display_title` is now the sixth of them - it falls back to the channel when a row names no
title - so its exact count went 5 to 6 and the comment above it names the new reader.

Later the same day the hosted card's visibility control became the badge itself, and `probe_windows.py` went 201 to 203. `WN-C26`-`WN-C32` now press the
**Visible / Private** button that is the state: `C26` that the card carries exactly one such widget and no `Make …` button beside it, `C27` that its tooltip and the
card's own sentence both say what a click does, `C28`-`C30` that pressing it writes the decision, rebuilds the card and needs no watcher re-arming, `C31` that it is
Tab-reachable, named for a screen reader and never the window's default button - so the keyboard access the removed button carried is still there - and `C32` that a
chain saved before the choice existed still shows a pressable `Visible`. `WN-J17` reads the notice's wording for the badge it now names.

- `AI1`-`AI8` are `entry_display_title` asked about the shape of search row yt-dlp serves: `title` present and empty (`AI1`), a row naming no owner named by its id
  (`AI2`), a row nothing names given the caller's word rather than None (`AI3`), a title of only spaces (`AI4`), a real title trimmed (`AI5`), `fulltitle` when
  `title` is absent (`AI6`), a row that is not a dict at all (`AI7`), and the exact row the crash log was made by (`AI8`). `AI9`-`AI11` then hand that row to the
  real `build_result_ui` - which is where a results window died, `AttributeError: 'NoneType' object has no attribute 'replace'` - and ask what the checkbox it
  builds is named, including that a fallback name goes through the same `&` doubling a real title does. `AI12` is the same row in the queue list, `AI13`-`AI15`
  are source-text checks that the stream status line, the playback notification, both queue labels and the recent-playlist name read titles through the helper,
  and `AI16` that the helper is the program's own, in `yt_msd/ytdlp/runner.py`.
- `WN-L1`-`WN-L7` are the connect window's size, measured off the widgets: the window is not pinned to a size it cannot grow past (`WN-L1`), it is already roomier
  than its rows ask for before a search has found anything (`WN-L2`), hosts arriving make it taller rather than squeezing the rows that were already there
  (`WN-L3`), the host list holds a height of its own (`WN-L4`), the search button is at least as wide as the sentence it carries and is not pinned (`WN-L5`),
  "Searching..." does not shrink it (`WN-L6`), and what the search did is said on a wrapping line of its own instead of sharing a row with the button (`WN-L7`).
  `WN-L5` and `WN-L6` compare the button's minimum with `QFontMetrics.horizontalAdvance` of its own text - the width it needs in the font it will be drawn in -
  which is what lets the same check say the same thing at 100%, 125% and 150% Windows scaling instead of asserting 185 px.
- `WN-L8`-`WN-L13` are a host hosting two chains - "Other" and "Christian" - arriving as two rows, the row picked filling the name the local folder is made from
  (`WN-L8`-`WN-L10`), a name typed at the box surviving the next pick while the host's own name is still kept beside it (`WN-L11`-`WN-L12`), and an address typed
  in afterwards not being given another machine's chain name (`WN-L13`). `WN-L14`-`WN-L17` carry that name into the chain record and onto the client card,
  including the refresh that rebuilds a card when the name is learned; `WN-L18` is the source-text pair for the two answers a client takes it from.
- `SY-O1`-`SY-O6` are the same name on the wire and in the worker: a host naming both of its chains to a search, the `AUTH` answer naming the chain it is letting
  a client into, the name saved in the chain record - empty rather than absent when no host has ever said one - a sync learning it from its host, a chain whose
  host has moved address being found again and bringing the name back with the address, and a search that finds an address it cannot reach still leaving the name
  it was given on the chain.
- One harness detail these checks needed: `AI9`-`AI12` build a real result row and a real queue row on a `MainApp` made with `__new__`, which is the idiom `AB`
  already uses, with `_fetch_thumbnail` replaced on the instance so a row built by a check does not go looking for a thumbnail on the network.


## Added with the Restore Host answer (24 Nov 2026)

`probe_sync.py` went 180 to 212, `probe_windows.py` 203 to 252, and the gate to 1232. Nothing was folded and no label that had been written down before moved: `WN-I7` and `WN-I8` were extended rather than replaced, and everything from `WN-I8b` on and all of `SY-P` is new.

- `SY-P1`-`SY-P8` are what both ends must agree on before a byte moves: the four-character alphabet with the look-alikes out and the fact that a restore code can never be a number a sync code already is (`SY-P1`), the shape a typed code is read in and every way it is refused before it is compared to anything (`SY-P2`), what an offer holds - chain, the address that asked, the code, the moment it stops being any use (`SY-P3`) - and the four ways an offer stops: a newer request replacing the older and killing the code it replaced (`SY-P4`), a wrong code closing rather than leaving an offer open to be guessed at (`SY-P5`), an unused code expiring and being unusable after that (`SY-P6`), and a card refresh that happened because somebody else was let in cancelling nothing while the code window closing does close its own code (`SY-P7`). `SY-P8` is the path rule every restored name is checked against.
- `SY-P9`-`SY-P20` run the host half over a real `SyncHostServer` on a loopback port with a real socket against it, because the half of this feature that can do damage is the ordering of the exchange - which message the host will read while it waits, and what a mid-rebuild folder will and will not answer. The answer says the host is waiting and puts no code on the wire (`SY-P9`); the code lives in the host's own callback and reaches no other socket (`SY-P10`); a client holding its connection open while somebody reads a code off another screen does it with a `PING`, and the host answers it (`SY-P11`); a code closed on the host's own screen is reported to the machine that was waiting for it (`SY-P12`); a mistype closes the offer and writes nothing (`SY-P13`); the right code lets the client through and starts the host's own half at that moment (`SY-P14`); a host being rebuilt answers with a shortlist built from what its folder still needs and a count of what it already holds (`SY-P15`); a folder mid-rebuild is neither a host nor a half-host and refuses an index, a file and a second rebuild, each with a reason that says why (`SY-P16`); a host takes only what it asked for and only inside its folder, and neither refusal closes the connection or writes anything (`SY-P17`); the files land with the dates the tracks were made on, beside files that were never touched (`SY-P18`); the close says what was received and what never arrived, leaves the folder a host again, and deletes nothing on either machine (`SY-P19`); and a client that sends the wrong thing midway ends the restore instead of leaving a host stuck in one (`SY-P20`).
- `SY-P21`-`SY-P27` are the client half and the words it comes back with: asks for an offer, waits on the code, lists its own folder and sends only the files the host comes back and asks for (`SY-P21`), a report a window can print without guessing - which host it rebuilt, how much it wrote, and that nothing was deleted here (`SY-P22`), a mistype and a code nobody read each ending the restore on the client's own side, closing what it was waiting on, and leaving both folders exactly as they were (`SY-P23`, `SY-P24`), the answer a window gives being read as one of the three answers this program names an answer with and anything else - a half answer, a garbled one, a window that cannot answer - read as the one that deletes nothing (`SY-P25`), both halves of the question built with the chain's name in the title they hand the window and the words they were given carried through unchanged (`SY-P26`), and a restore that was refused, mistyped or given up on told apart from a host that could not be reached at all (`SY-P27`).
- `SY-P28`-`SY-P32` run all three answers through a whole `SyncClientWorker` over two fixture folders: Keep keeping every file the host stopped offering, saying so, and the rest of the sync still running (`SY-P28`), Delete meaning what it has always meant - the same warning, the same files gone, nothing else touched (`SY-P29`), a Restore Host answer the worker cannot carry out, with no window to read a code off, leaving every file where it is and writing nothing anywhere (`SY-P30`), a Restore Host answer given the code read off the host's own screen turning the client's folder into its host's library, deleting nothing on either machine, and stopping there (`SY-P31`), and the host having been asked the same question the Delete and Keep answers were given, in the same words, with the code it was typed coming from the host that was waiting for it (`SY-P32`).
- `WN-I8b`-`WN-I18b` are the main window's two gates. `WN-I9b` that Restore Host's two extra questions are a signal and a slot each on the same window `WN-I9` already describes, and that the host server has a signal to talk back to this screen with; the decision gate - the parked worker getting back the word it acts on, on the words the chain put on the question (`WN-I10`), which window the question is raised against (the main window when no Sync Chains window is open (`WN-I11`), that window when it is, because that is where anybody watching the sync is looking (`WN-I11b`), and no parent at all when it was deleted underneath the worker (`WN-I11c`)), the answer clearing the waiter it was parked on exactly as the Yes/No box did (`WN-I12`), a decision nobody answers being Keep on a bounded wait so a sync cannot be held open by a window nobody read (`WN-I13`), an answer that is not one of the three words this program names an answer with being Keep and never permission to delete (`WN-I14`), and a slot called for a request nothing is parked on building no window at all (`WN-I15`); the code gate - the typed code coming back to the worker that is holding the host's connection open, with the machine it is being typed for written on the window (`WN-I16`), the request the worker parked on gone the moment the code arrives so one code cannot be handed to two syncs (`WN-I17`), and nobody typing anything being no code at all, which is the answer that closes the host's offer from this end (`WN-I18`, `WN-I18b`).
- `WN-I19`-`WN-I23b` build the two windows a person actually sees. The three-answer question carries the warning the Yes/No box used to carry as the first thing said, in the host's own words (`WN-I19`), all three answers on it with the one it opens on being the one that changes nothing (`WN-I19b`), and what each answer does to this PC said before anybody reads them - Delete takes files out of this folder and Restore takes none (`WN-I19c`) - then pressing each answer closing the window on the answer the worker reads back (`WN-I20`, `WN-I20b`) and a window closed by its X, by Escape or by nobody at all being Keep, because the safe answer is the one that needs no button pressed (`WN-I20c`). The code window hands back nothing until there is a whole code, names the machine being written into from the window's own label, upper-cases what is typed because both ends compare a code upper case and leaves a half code unpressable (`WN-I21`, `WN-I21b`), refuses as a code the four characters this code never uses instead of quietly normalising them into one (`WN-I21c`), opens its button only for a whole code and says the host is the one that will check it (`WN-I22`), hands back the code and nothing else, upper-cased (`WN-I22b`), refuses a press that has only half a code and stays where it is (`WN-I23`), and hands back no code on Cancel even when a whole one had been typed, leaving the host exactly as it is (`WN-I23b`).
- `WN-I24`-`WN-I27` are the host's own code window: the machine waiting named, the code shown so a person can read it out, and the countdown already running (`WN-I24`); nothing cancelled and nothing written while it is open (`WN-I24b`); the time running out closing the code here, telling the machine waiting on it, and not leaving the offer open for whoever asks next (`WN-I25`); a code that has closed no longer something the person here can act on, both of its buttons shut (`WN-I25b`); and closing not being counted twice - a second Cancel reporting nothing a second time (`WN-I25c`), a window the rebuild has already settled closing without cancelling the offer the other side owns (`WN-I26`), and that window being unable to report a cancellation over the top of the first one whether by its Cancel button or by its own X (`WN-I27`).
- `WN-I28`-`WN-I35b` drive the main window's own handlers, lifted unbound off `MainApp` rather than re-implemented: a client asking this machine to rebuild itself putting that chain's code on this machine's own screen under the chain it belongs to (`WN-I28`), the code shown being the one this host's own registry is holding and not the one that arrived over the connection, because the window and the offer behind it have to be the same code (`WN-I28b`), and the person sitting here being told to read it out in the chain's own name (`WN-I28c`); an offer that closed between the socket making it and the window raising it showing no code at all and saying so rather than showing a code nothing would accept (`WN-I29`); a newer request for the same chain taking the older window off the screen before the new one goes up, exactly as it took the offer off the host (`WN-I30`); the code named taking the window off the screen and the screen saying what is about to happen to this host - only what it is missing is written, and nothing here is deleted (`WN-I31`); a restore that did not happen being said out loud on this machine too with the reason the host was given (`WN-I32`); and nothing left open in the host's own registry when the section is done (`WN-I32b`). Cancel on this machine's window closes the offer behind it and says what that did to the machine waiting on it (`WN-I33`), and a Cancel arriving after that restore was already accepted or closed says so instead of reporting a cancellation that never happened (`WN-I33b`). A rebuild that finished is said out loud here and the rest of the chain is told about a folder that is now whole (`WN-I34`), this PC's folder list being asked for again when the folder rebuilt is the one being looked at (`WN-I34b`) and the other clients being told either way because the rebuild is theirs to hear about (`WN-I34c`); and a hosted folder mid-rebuild telling the clients nothing, because a Mirror client that synced against a half-built folder would delete its own tracks to match it (`WN-I35`), the same folder telling them once - and only once - when it is whole (`WN-I35b`).
- Three harness pieces grew for this. `harness_seam.py` gained `seam.patched(name, value)`, a context manager around the existing patch/restore pair, because a check that failed between `patch()` and `restore()` used to leave the patched value live for every check that ran after it. `probe_windows.py` gained `_HostRestoreApp`, which takes `MainApp._on_host_restore_event`, `_cancel_host_restore_offer` and `_on_hosted_folder_changed` unbound off the class rather than re-implementing them - the same guarantee `WN-H1`-`WN-H5` exist to hold - and `_HostCodeWindowStandIn`, a `QDialog` whose `show()` records instead of painting, so a host-side window can be checked without one ever reaching the desktop. `WN-I28`-`WN-I32b` go through the real `issue_restore_code` / `cancel_restore_offer` in `yt_msd/sync/host.py` and assert the registry is empty again at the end, so the offer registry is tested as a side effect rather than compared against a hand-written dict. And no `WN-I` window check calls `exec()`: the decision and code boxes are stood in for at class level and the gates are driven from a worker thread, which is the only way a check can tell a parked worker from a worker that was never parked. On the sync side the restore checks run a real `SyncHostServer` with a real socket against it rather than calling handler methods by hand, because the half of this feature that can do damage is the ordering of the exchange - which message a host is willing to read while it waits, and what a mid-rebuild folder will and will not answer.


## Added with the thumbnail cache measured and sized (26 Nov 2026)

`probe_playback.py` went 537 to 558 and the gate to 1332. Nothing was folded and no label written before moved.

A playlist of a few hundred tracks was costing the process about 240 kB a track in fetched thumbnails, against
a box a row paints at 86x46. `.test_harness/probe_ram.py` measures both through the app's own `pil_to_qpixmap`
and `cover_thumbnail` - 240 kB cached at the arriving 320x180 size, 32 kB at the painted size, 48 MB of process
with Qt loaded and nothing cached - and `.test_harness/probe_thumb_cache.py` weighs the cache as the app now
fills it: 1000 tracks, 26.3 MB resident. `AJ1`-`AJ13` hold the behaviour that number came out of.

- `AJ1`-`AJ3` a thumbnail arriving at 320x180 is painted at the box size and *kept* at the box size, with the
  cache totalled in the RGBA bytes the kept picture costs. It used to hold the arriving picture and be capped at
  256 MB of the downloaded JPEG bytes - over 17,000 tracks of pictures the pane cannot show.
- `AJ4` a cached picture is painted as it is, so scrolling a row back in scales nothing a second time.
- `AJ5`, `AJ6` the cap counts bytes kept, trims the pictures nothing is looking at, and is written in the unit it guards.
- `AJ7` a picture arriving for a row that has been torn down is kept by nothing.
- `AJ8`-`AJ10` run through the real `_on_search_results`: a redraw of the list that stays keeps the pictures its
  rows are rebuilt out of - the one job the cache has - and a new search drops the pictures and the queued fetches
  of the list it replaced.
- `AJ11`, `AJ12` a row asks the app's shared fetch pool for its picture; it used to start a thread of its own,
  which is a thread per row for a scroll through a long playlist. `AJ13` closing the window cancels what is queued.

Two of these checks failed on code written the same day, which is what they are for. `AJ4` caught a `NameError`
on the cache-hit path - `THUMB_BOX_H` was read in the entry point and never imported there, and the first three
checks passed only because `and` short-circuited before it. `AJ5` caught the trim unpacking an `OrderedDict` as
pairs when it iterates keys. Both were fixed in the program; the check text never moved.

`ReadingHarness` gained `_drop_thumbnail_cache` bound to `MainApp`'s own, the way it already binds
`invalidate_next_track_prefetch` and `_arm_stop_after_for_new_search`, so `M4` and `AJ9` exercise the real drop
rather than a stand-in for it.

### The thumbnails that came and went (`AK`, same day)

The cache landed in a build and the RAM came down - 283 MB to 150 MB on a playlist the user measures - and the
thumbnails started appearing only some of the time. `AJ` had written down what the fetch path was *meant* to do and
never drove it end to end, so two defects passed every check it had:

- A finished download whose row had scrolled out was **thrown away** - not painted, not kept. The row rebuilt when
  it scrolled back had nothing to paint out of and sat grey until it fetched all over again. The code this replaced
  cached in the fetch thread, so the scroll-back was always instant. `AJ7` had this behaviour written down as the
  requirement, which is what let it through; its expectation is now the opposite, and `AK4` is the symptom itself -
  fetch, tear the row down, rebuild it, fetch again, and check the second visit paints **with one download for the
  two visits**.
- The cache's mutations all moved onto the GUI thread (insert, and the trim's `next(iter(cache))`) while the fetch
  threads kept reading it and calling `move_to_end` on it. That raises - `KeyError` on a trimmed key, `RuntimeError`
  on a dict that changed size mid-walk - and the cache-hit `move_to_end` sits outside the `try`, so the raise landed
  in a `ThreadPoolExecutor` future nobody ever inspects: **that row never painted, and nothing was ever reported.**
  `self._thumbnail_lock` (made in `BootstrapMixin.__init__`, handed out by `MainApp._thumbnail_cache_lock`) is taken
  by every read, write, trim and clear. `AK6` runs four threads doing exactly that at once, with the cap patched
  small so trims are happening under them, and checks the total is still exact.
- `THUMBNAIL_FETCH_WORKERS = 8` replaces the four workers that serialized a burst of downloads: the row the person
  is looking at was waiting behind the rows they had already scrolled past, which reads as pictures arriving late on
  some rows and never on others. `AK8` holds the name and the floor.
- `AK1`-`AK3` drive the fetch path through the signal, not the slot. An app built with `__new__` cannot have a Qt
  signal connected (`Signal source has been deleted` - `__init__` never ran), so `_AK_Emits` plays the connection
  bootstrap.py makes for a real window: it records what was emitted and hands it to `_on_thumbnail_loaded`. The
  download itself is stood in for on `urllib.request.urlopen` - the attribute the entry point calls - with a real
  320x180 JPEG, so no request leaves the machine and a check can count downloads, which is the only way `AK1` and
  `AK4` can say *nothing was fetched*.
- `AK5` failed on its first run and the check was the wrong one, not the code: it raised the generation *before*
  calling `_fetch_thumbnail`, which proves nothing because the number compared is the one read on the way in. It now
  drops the cache from inside the fake download, the way a new search lands mid-flight.
- A row built after the pool is shut down (`AK7`) must not take the window's shutdown down with it: `submit` on a
  shut pool raises, and that raise came out of `build_result_ui`. A row with no picture is the answer; a row build
  that fails is not.
- The re-visit charged the track twice: a cache hit hands the kept picture back to `_remember_thumbnail`, which added
  its cost again and trimmed a picture nothing was looking at. `AJ4` caught that on the first run of the fixed code.

### The whole pane going grey on a scroll, and filling back in two seconds later (`AL`, same day)

With the cache fixed, thumbnails stopped disappearing - but a large playlist still showed pictures only in the rows
on screen, and scrolling down and back turned *every* thumbnail grey for about two seconds before they all came back.
The cause is how the results pane is virtualized: `lazy_load_visible_results` builds rows inside viewport plus 200 px
each way and `clear_result_ui` tears down everything outside it, so a scroll down and back **rebuilds every row from
nothing** - a new `ThumbnailWidget`, a grey placeholder label - and each rebuilt row asked the fetch pool for a
picture the cache was already holding. Eight workers and a trip back through the event loop for a thousand rows is
exactly a two-second grey pane.

- `build_result_ui` now asks `MainApp._cached_thumbnail` first and, when the cache has the picture, puts it on the
  label there and then: GUI thread, no download, no thread, no signal. The pool is asked only for a track the cache
  does not have.
- `_fetch_thumbnail` takes `prefetch`, and a **non-prefetch** fetch whose row has been torn down by the time it gets a
  worker returns before downloading: that work was for a row nobody can see, and it was making the row on screen
  queue behind it.
- `THUMBNAIL_PREFETCH_ROWS` / `THUMBNAIL_PREFETCH_BAND`: the scroll pass now collects the rows just outside the built
  band, sorts them by distance from it, and asks for their pictures after the rows on screen have been queued -
  capped per pass, so a scroll over a thousand tracks cannot queue a thousand downloads. A row that reaches the fold
  with its picture already fetched appears wearing it.
- `AL`'s pane is a real `QScrollArea` shown at `-32000`, because the pass under test decides what to build by reading
  the placeholders' geometry. `AL2` is the symptom verbatim: build (grey) → fetch (painted) → tear down → rebuild →
  painted, **with no event pump between the rebuild and the assertion**, which is what makes it say *on the spot*.
  `AL6`/`AL7` check the pass: the rows on screen are queued ahead of the prefetch, the prefetch starts at the row
  nearest the band, nothing is asked for twice, and a track already in the cache is not asked for at all.
- `AL7` failed on its first run because the check assumed rows are pitched 54 px apart; the layout adds its default
  spacing, so the pitch is 60. The code had the nearest row right - the check now says "the first row that was not
  built" and does not care what the pitch is.

## Import showing a settings file without a dropdown (`WN-N52`, `WN-N53`, 26 Nov 2026)

`open_import_dialog` has offered a settings file beside a package since the bare-config-import change, and `WN-N38`
has checked it since: `"yt-msd Package (*.zip);;yt-msd Settings (*.json);;All Files (*)"`. What that does not buy is
visibility - `QFileDialog.getOpenFileName` **opens on its first filter**, so the Import dialog listed `.zip` files and
a `gui_config.json` was invisible until somebody changed the filter in the dropdown. Nothing the suite asserted, so
nothing the suite caught.

- The filter string is now `"yt-msd Package And Settings (*.zip *.json);;yt-msd Package (*.zip);;yt-msd Settings
  (gui_config.json);;yt-msd Settings (*.json);;All Files (*)"`. The first entry names both things the button can
  read, so a settings file is in the list on opening; packages only, the settings file by its exact name, any json,
  and everything follow behind it. Routing is untouched - `.json` goes to the settings import, everything else to the
  package reader - and `WN-N38`/`WN-N39` keep their meaning, including `WN-N38`'s ordering assertion, which still
  holds because the combined label does not contain the string `yt-msd Package (*.zip)`.
- `WN-N52` reads the **first** filter entry and requires both `*.zip` and `*.json` in it, with the narrower views
  behind it and `All Files (*)` last. `WN-N53` keeps the exact-name view honest: the name it names is the file the
  app keeps its own settings in, so the view is naming something a settings import can be asked for.
- `probe_windows.py` went 360 to 362. The per-file counts written in this README and in `AI Readme.md` had drifted
  behind the harness (307 and 252 against 362 measured, and gate totals of 1339 and 1232 against 1412 measured);
  they now carry the measured 26 Nov numbers.

## A protocol a phone can speak (`SY-G15`-`SY-G17`, `PW1`-`PW39`, 26 Nov 2026)

The plan is at `feature-android-client-2026-11-26.md`, the specification at `docs/sync-protocol.md`, and the
reasoning at `docs/voice-2026-11-26-android-client.md`. What the suite has to keep true:

- **A version, named at last.** The protocol has run for six builds without one. `protocol.py` says
  `PROTOCOL_VERSION = 1`; the host names it in its `HELLO` answer and its `AUTH` answer, and refuses a version
  it does not speak at the door. `SY-G15` is a client that names 1, `SY-G16` is the one that matters - a client
  that names **nothing**, which is every 3.0-to-3.5 client there is, answered exactly as it has always been
  answered - and `SY-G17` is a client naming 99, refused, told which versions the two machines have, and not
  answered at. `SY-G3` grew the new key in the `AUTH` answer, the one existing assertion that was an exact-dict
  comparison.
- **The words in one place, and checked against the words the host says.** `PW3`-`PW5` scan `host.py` and
  `discovery.py` for every command, status and discovery type `protocol.py` names. A constant nobody compares
  against the code is a constant that drifts; these are the comparison.
- **A client with no Qt in it.** `PW1` reads the imports of `wire.py` and `protocol.py` out of their syntax
  trees and `PW2` asserts no Qt module is loaded in the process - a phone cannot import PySide6, so this is a
  buildability rule, not a tidiness one. It is why `probe_phone_wire.py` is the only suite here that imports the
  package directly instead of the copied entry point: a phone speaks to `yt_msd`, not to the GUI, and the seam
  exists for replacements inside the entry point, of which this suite makes none.
- **The whole phone session, on a real socket.** `PW15`-`PW21` is M1 of the plan in one block: pair, list, pull
  twice, re-pull, take the settings, ping. `PW17` is the rule that makes a pull trustworthy - the bytes are
  checked against the hash the host announced *in its answer*, the file lands as `.tmp_sync`, and only a hash
  match ever takes the final name. `PW19` is a host refusing to hand over `notes.txt`. `PW22`-`PW25` are the
  refusals at the door, which a phone has to read as refusals: a host answers once and closes.
- **The exchanges a phone is worst at.** `PW26` is a keepalive that pings while a person reads a code and hands
  the socket back clean, so the next command is the next command and not somebody's `PONG`. `PW27`-`PW31` are a
  whole Restore Host exchange - requested, taken away mid-read (`RESTORE_CLOSED` on the next `PING`), a code
  mistyped, given up, and a rebuild that writes 5 files, keeps the host's 3, and deletes nothing. `PW32`-`PW36`
  are a Push: a coded one whose limit of 3 takes the newest three, refuses the fourth for being over the limit
  and refuses the phone's copy of `old song.mp3` because that name is the host's; and a trusted address pushing
  with no code at all.
- **The recording is the contract.** `PW37` compares the session's 18 frames with
  `fixtures/protocol/phone_session.json`, byte for byte, on every run. Fixture files have fixed bytes and fixed
  mtimes, which is what makes the recording reproducible on any machine. It is re-recorded with
  `python probe_phone_wire.py --record` - read what it wrote before committing it, because the fixture is the
  protocol.
- **The host reports a change to its own screen before it answers a client about that change.** `host.py`
  fires the `requested` / `started` / `cancelled` / `push_*` event into the window's callback *first* and sends
  the answer second - at a code issued, a code named wrongly, a code accepted, an offer taken away on the host's
  own screen (`RESTORE_CLOSED` / `PUSH_CLOSED` on a `PING`), and a cancel from either side (27 Nov 2026; found
  by `PW36` failing reproducibly on a loaded machine, and by `PW28`, with `PW29` having passed the same shape on
  luck). A code exists only in the host's own report, so a client told the offer is closed must not be able to
  ask the host where it is and be told it is still on the screen.
- **Two harness lessons for anyone adding socket checks here.** A host that refuses at its door closes the
  connection, and a socket closed with data it has not read discards what it had already queued to send: send
  the follow-up request first and you may read a reset instead of the refusal. `SY-G17` and `PW24` read in
  order, one request and one answer at a time. And a probe must never call `SyncHostServer.start()`: it binds
  63350-63370, and a yt-msd genuinely running is sitting on the first free one of them. `LoopbackHost` binds
  port 0 and sets `active_port` itself, which is also what makes a `HELLO` answer's `port` mean anything.
- `probe_sync.py` went 254 to 257, `probe_phone_wire.py` is 39, and the gate is **1454 checks** - 565 + 257 +
  39 + 362 + 75 + 70 + 42 + 16 + 14 + 14, counted off the run, not off the sum of two numbers in prose
  (`probe_trace.py` prints `42/42 checks passed` with no spaces, so anything that counts the gate by
  matching that line has to match it as it is written).

## The same session, spoken by the client it was recorded for (27 Nov 2026)

`android/` is a Gradle build with the phone client in it, and the contract this suite keeps is the contract
that build is tested against. Nothing here runs on a phone, and nothing here needs one.

- **`:protocol` is plain Kotlin/JVM (16 checks, 2 skipped).** `PhoneSessionTest` runs the Kotlin client against
  `ScriptedHost`, which answers out of `fixtures/protocol/phone_session.json` on a loopback socket, and compares
  the phone's side of the session with the recording frame for frame - the frames the suite records in `PW37`,
  read by the language the phone is written in. `ProtocolNamesTest` reads `yt_msd/sync/protocol.py` off disk and
  fails when a name in Python is missing from Kotlin, when a count differs, when the version rules answer
  differently, and when a host naming no version is treated as a host naming version 1. `FixtureContractTest`
  says out loud when the contract is missing. `LiveHostTest` runs the session against a host that is not a
  recording (`-Pytmsd.host=…`) and skips itself when no host is named.
- **`:app` builds, and its checks are green (13 suites, 152 checks, 2 Dec 2026).** `SyncViewModelTest` is M1's
  acceptance in Robolectric: scan, pair, list, pull, and the file landing whole in the app's own library folder,
  hashing to the checksum the host announced. The rest of the suites are the player page (`SyncPageTest`), the
  play bar (`PlaybarTest`), the session and its rules (`PlayQueueTest`, `RowTapsTest`, `PlayerTabsTest`), the
  file tags (`TagsTest`), the shapes and quality rule (`ChainSyncTest`), the player's audio path
  (`PhonePlayerTest`), the YouTube bridge (`YouTubeSearchTest`), the phone's screen changed under a playing
  app (`RotationTest`, `R1`-`R12` - a rotation leaves the same window standing on the same player, does not
  start the last stream again, touches nothing that is playing, and lays the sideways window as a band with
  the list of files the rest of it) and the shuffle's pool across the chain tabs (`ShuffleTabsTest` - the
  Settings tick, the pool of every chain tab's files, the window moving to the tab of the file it is playing).
  `gradlew.bat :app:assembleDebug :app:testDebugUnitTest` builds an APK out of it, and writes nothing outside
  the tree.
- **Run it from the suite's own directory.** `build_dir_cython/android_desktop_suite.ps1 -Task all` runs the
  wire checks, this gate, the Kotlin protocol checks, the window build and the window checks, and exits non-zero
  if any of them failed; `-Task wire|gate|protocol|app|apptest|record` runs one. The Kotlin side takes its
  fixture path from `-Pytmsd.fixture=…` and its chain from `-Pytmsd.chain=…`, both defaulting to
  `fixtures/protocol/phone_session.json` and `7301`.
- **The toolchain is pinned in the build, and Compose is out of it.** `android/gradle/wrapper/` names Gradle
  8.14.8; AGP 8.13.0, Kotlin 2.0.21, Media3 1.5.1, compileSdk 36. Jetpack Compose was tried on the 2026 stack
  and the reason it is not in the app is written up in `docs/voice-2026-11-26-android-client.md` - read it before
  adding Compose back. `JAVA_HOME` must point at the JDK Gradle runs on; it does not inherit from a shell that
  only sets `PATH`.

## The phone-copy cache gets a lifetime (`PW51`-`PW57`, `WN-P1`-`WN-P9`, `SH-D16`-`SH-D18`, 2 Dec 2026)

`GUI Source Code/yt-msd-gui/phone-copies` was measured at 476 files and 1.08 GB. Nothing in the program had ever
deleted one of them: `clear_phone_copies()` existed with no caller, chain deletion does not touch it, and a chain
moved from 128k to 96k names a second copy of every file in the hosted folder. The cache is derived audio, so the
window now owns its lifetime outright - cleared on the way in, cleared on the way out, swept every five minutes
while it is open - and `PW51`-`PW57`, `WN-P1`-`WN-P9` and `SH-D16`-`SH-D18` are the checks that say so.

- **Age is measured by touches, not by dates.** `cache_path_for` keys an entry on the *source's* mtime and size, so
  a conversion made this minute of a recording downloaded last month carries last month in its name. A sweep that
  read dates off the disk would delete a conversion the moment it was made. `transcode._LAST_USE` records every
  cache hit and every conversion published, `last_touch_for` is the later of that record and the file's own date,
  and `PW54`/`PW55` are the pair that proves it: a file dated an hour ago is swept an hour after it is made, and
  swept by nothing once a pull has reused it.
- **The touch table is written without the cache lock, and it has to be.** `_note_use` runs from inside
  `_CACHE_LOCK` on the cache-hit path of `phone_copy`, and `_CACHE_LOCK` is not reentrant - a locked touch would be
  the same thread taking the same lock twice, which is a sync that never answers. A dict assignment and a
  `dict.get` are each one bytecode, so they cannot interleave into a torn value, and the worst a sweep can do with
  a touch racing it is notice an entry one round later.
- **A sweep deletes files the cache wrote and nothing else.** `is_cache_entry` reads the four trailing parts of
  `cache_path_for`'s name - stem, profile, source mtime, source size - and a name that does not carry all four is
  not deleted at any age. `WN-P2` caught this on its first run: a `.part` with a name in the old shape survived the
  clear, and that is the intended answer. The folder is one a person can point anywhere, and a clear of a cache has
  never been a clear of somebody's library.
- **The close clear runs on the closing thread, and `SH-D17` is the check that keeps it there.**
  `shutdown_for_exit` returns to `app.quit()`, the entry block's `app.exec()` returns, `sys.exit()` follows, and
  the interpreter takes its daemon threads with it. A clear handed to a worker is a clear whose files stay where
  they are, and the suite that only reads the shutdown's lines is the cheap way to keep that true.
- **The sweep is the cache's rule with the window's schedule.** `transcode.PHONE_COPY_IDLE_SECONDS` (1800) is the
  idle window and `bootstrap.PHONE_COPY_SWEEP_INTERVAL_MS` (300000) the tick; `WN-P6` requires the tick to be inside
  the window, `WN-P4` requires the sweep to run on a worker - deletes over a folder on a disk that may be spinning,
  on a machine that is playing audio - and `WN-P5` requires a sweep already running not to be started again by the
  next tick.
- The gate is **1484 checks** - 565 + 257 + 57 + 371 + 78 + 70 + 42 + 16 + 14 + 14. `probe_phone_wire.py` went 50 to
  57, `probe_windows.py` 362 to 371, `probe_shell.py` 75 to 78, and `run_suite.py`'s expected counts moved with them.
  The golden session fixture is untouched: the cache is host-side implementation and no frame on the wire changed.
## Added with filled transport captions, a grey "once", thumbnails that wait their turn and a stream retry (7 Dec 2026)

`check_glyphs.py` went 14 to **22** and `probe_playback.py` 565 to **585**; the gate is now **1512 checks** - 585 + 257 +
57 + 371 + 78 + 70 + 42 + 16 + 22 + 14 - and `run_suite.py`'s expected counts moved with them. Nothing was folded and no
label that had been written down before moved.

- `G11a`-`G11b` keep the trap this file exists for alive: `G11a` asks this machine's font to paint the chart's Play and
  requires an outline rather than a shape - if the font ever solidifies it, the check under it stops meaning anything and
  wants rewriting rather than going green - and `G11b` asks the real button widget, not the constant, which caption it
  carries: the solid one, at the player bar's 26px and a result row's 17px.
- `G13a`-`G13f` are the two things the transport row and the stop-after button now promise. `G13a` reads the "once"
  button's rule and refuses the accent in it, in either theme - a red accent had made an armed "once" paint the red
  ground of an armed "always", two states a person is meant to tell apart at a glance. `G13b` paints both buttons under
  a red accent and requires two different grounds. `G13c` requires the prev and next captions to paint something and not
  the fallback box. `G13d` requires both to hold more ink than the outlined captions they replaced, painted on the same
  ground and measured the same way. `G13e` requires prev and next still to be two different shapes of the same size of
  picture, and `G13f` that neither filled caption is smaller than the outlined one it replaced. The last four measure
  the **ink bounding box** - the script's own `_bbox()` - rather than the set of coordinates, because a solid picture and
  an outlined one can cover the same box while sharing not one coordinate, and a caption set that says otherwise is the
  reason the check was written.
- The contact sheet gained the comparisons these checks are about: the chart's hollow Play and the solid one the app
  paints, side by side at the sizes the app uses, and the outlined prev and next beside the filled ones.

- `AL8`-`AL10` are the thumbnails of rows that are already on screen: a built row with nothing in its box asks for its
  picture before any prefetch row does (`AL8`); the sweep does not ask twice for a picture that is cached, already wanted
  or resting after a failure (`AL9`); and a row that was resting asks again once the rest is spent (`AL10`), which is the
  half that keeps a dead link grey for the rest of the session from being the answer.
- `AM1`-`AM8` are the promise that one picture is only fetched once: `AM1` a failed download is tried exactly
  `THUMBNAIL_FETCH_ATTEMPTS` times and no more; `AM2` the failed video is put to rest and its row left unmarked; `AM3` a
  download that arrives late paints the row it was asked for and then stops being asked for; `AM4` a visible row does not
  start a second download of a picture already on its way; `AM5` asks `_thumbnail_wants_a_fetch` about all five states of
  one video - cached, in flight, resting, rested, never seen; `AM6` a fetch a new search superseded gives its place back
  without marking the video failed, which is why switching searches is not a wall of grey; `AM7` the cache reset drops the
  rests of failed videos, because a video that reappears gets a fresh chance and a row that outlived a search gets no rest
  owed to it out of the failure that only stopped it being painted; `AM8` the three constants are sane and where the
  program reads them.
- `AN1`-`AN6` are the stream fetch a dead wire interrupted: `AN1` reads `stream_failure_is_transient` against the lines
  yt-dlp and urllib really answer with - the connection reset, the read that timed out, the host that aborts the socket,
  the DNS that will not answer, and `Max retries exceeded` - and against the ones that name the video rather than the wire
  (HTTP 410 and 403, "Video unavailable", "Unsupported URL"); `AN2` a transient failure that resolved on the second try
  hands the second URL to the player; `AN3` a track with nothing to give is tried once and not twice; `AN4` a fetch a
  newer pick superseded is not retried at all, because that is `AA`'s promise and not this one; `AN5` a wire that stays
  dead gives up inside the bound rather than after it; `AN6` the first attempt is given the full extract timeout and the
  retry the shorter `STREAM_RETRY_TIMEOUT`, because a second attempt exists to catch a wire that came back, not to wait
  out the same dead seconds twice.
- `AH6`, `AH6a`, `AH11a` and `AH16` are the half that changed meaning rather than being added. A row a person clicked that
  has no stream is **that row's** failure and not the search's: it does not raise `search_failed_signal`, and what the
  listener is handed is `No stream for Track 1: ...` in red. `AH6` and `AH11` keep the promise they always made - a
  failure behind a click is the click's to retry, and nothing plays behind it - now asserted through the row failure
  instead of through a search failure that was never the search's to report, and `AH6a` and `AH11a` are what that
  assertion became. `AH16` refuses `search_failed_signal.emit()` anywhere in the download worker's body.
- `AA20` went from two `except StreamFetchSupersededError:` sites to three: the play path, the reload path, and the retry
  loop that hands a held track to the player - which now retries a resolution a newer pick superseded instead of giving up
  on the track it was holding.
- Two pieces of the harness itself grew for the above. `_method_source(name)` reads the whole **body** of a method by
  indentation rather than a fixed slice of source from an `index()`: `AJ12`'s window of characters was no longer long
  enough to reach the bottom of the download worker once the thumbnail retry went into it, so the check was quietly
  reading less than it said it read. And the thumbnail pane `AL` builds carries the bookkeeping `AM` asks about -
  `_thumbnail_wants_a_fetch`, `_thumb_fetch_lock`, `_thumb_inflight`, `_thumb_failed_at`, and the
  `_claim_thumbnail_fetch` / `_release_thumbnail_fetch` pair the fetch itself uses - so `AM` asks a real widget's real
  methods rather than re-implementing them on a stand-in. `AL9` and `AL10` reuse `AL8`'s pane rather than building a
  second one: a second thumbnail pane in the same process took Qt down with it, which is a harness fault and not the
  program's, and a check that crashes the process is worth less than a check that reuses the widget it already has.





## Added with every dash-shape of the renamer flag and a stream ask that changes player (7 Dec 2026)

`probe_playback.py` went 585 to **588**, `probe_shell.py` 78 to **79** and `probe_trace.py` 42 to **43**; the gate is now
**1517 checks** - 588 + 257 + 57 + 371 + 79 + 70 + 43 + 16 + 22 + 14 - and `run_suite.py`'s expected counts moved with them.
One label moved rather than being re-pointed, and it is called out below.

- `AN7`-`AN9` are the other half of the second ask. The report was a track that failed and played the second time it was
  clicked, and the wire was not to blame: measured with this machine's yt-dlp (2026.12.06) against two tracks out of the
  listener's own saved session, the player the ask is made against (`android`) answered **4 of 6** asks and both refusals said
  `Requested format is not available` - the wire's failure it was not, the track's neither, the player's. `AN7` requires the
  second ask to be made as `STREAM_RETRY_PLAYER_CLIENT` and to be the answer that reaches the player; `AN8` reads
  `stream_failure_wants_another_client` against the answers that name the player and against the ones that name the track or
  the wire; `AN9` pins that each ask names the player it is made as out of a constant, and that the fast player is the first
  ask. `tv` was measured too - none of 6, every one of them "The page needs to be reloaded" - and is not in the program;
  `default` answered 6 of 6 at about twice the delay, which is what the retry asked for - and which turned out to be the
  wrong answer entirely, for a reason the following section is the record of.
- `AN3` is the label that moved. It asked about `Requested format is not available`, which the program no longer accepts the
  first time round, so it asks now about "Video unavailable" - an answer that genuinely does come back the same twice, which
  is what the check was always about. `AN1` and `AN6` were left alone: `stream_failure_is_transient` still says no to that
  answer, because the second ask it earns is asked for a different reason and is `AN7`'s to check.
- `SH-D19` is the renamer flag. `--renameronly` - two dashes, the way every other long flag this program has is typed - was
  not in `RENAMER_ONLY_FLAGS`, so the copy opened the player instead, found a copy of itself already running, handed its words
  to it and exited as though it had done the job. The entry block folds the word now (`is_renamer_only_arg`), so
  `--renameronly`, `-renameronly` and `--Renamer_Only` every one opens the renamer, and the check asks the folded question of
  those and of the words that must stay somebody else's: `--console`, `--trace=all`, and a folder called
  `My renamer only songs`.
- `TR38` is the same rule read out of the packaged launcher, which decides whether a start gets a console before it has read
  anything of the program and so repeats the rule rather than importing it - the reason the flag tuple was already spelled out
  twice.
- Nothing in this batch draws, so the manual checklist did not grow: the filled transport captions, the grey "once", the
  thumbnails and the dead-row message from the earlier batch of the same day still want their pass on the packaged build.




## A stream URL that resolves is not a stream: the player ladder, and the fetch that proves it (8 Dec 2026)

**Superseded the same day by the section after this one.** The ladder and the retry client both
changed again; the measurement below is kept because it is what killed `default` as a retry, and
because the preflight it records survives. Read the next section before repeating any of it.

`probe_playback.py` went 588 to **593** and `probe_trace.py` 43 to **45**; the gate is now **1524 checks** -
593 + 257 + 57 + 371 + 79 + 70 + 45 + 16 + 22 + 14 - and `run_suite.py`'s expected counts moved with them.

The previous day's fix made this failure **more** common, and measuring the asks instead of reading them said why. The
report was that streams which used to need a second click now needed more. `STREAM_RETRY_PLAYER_CLIENT = "default"`
asked yt-dlp to pick its own set of players the second time round, and that set does resolve more tracks than the android
family - but every link it handed back answered **403** to a ranged GET made with the one header the player is given
(`:http-user-agent=`, which is all libVLC is ever handed). The ask was a success as far as `resolve_stream_url` could
see, the player was handed a dead link, and the listener watched a status line reading "Playing" in front of silence.
Five tracks - three out of the listener's own list, two well-known - twice each, this machine's yt-dlp 2026.12.06, every
returned link fetched with the player's own header:

| asked | asks answered | links that answer that GET |
| --- | --- | --- |
| `android_vr` | 10 / 10 (2.0-4.2 s) | 6 of 10 |
| `android` | 6 / 10 (2.2-3.3 s) | 6 of 6 - every link it gave |
| `ios` | 0 / 10 | never got that far |
| `mweb` | 3 / 3 | 0 of 3 |
| `web` | crashed: `cannot access local variable 'new_player_ytcfg'` | - |
| `default` | 3 / 3 | 0 of 3 |

- `STREAM_PLAYER_CLIENTS = ("android_vr", "android", "android_vr")` is the ladder, and `STREAM_FETCH_ATTEMPTS` is now its
  length rather than a number of its own. It is the android family because those are the clients whose links answer a
  User-Agent, and the first of them appears twice because a `Requested format is not available` refusal is a flap rather
  than a verdict - a track refused three times over was asked again three times and answered 3 of 3.
- `stream_url_answers()` is what the old code was missing: every answer is fetched once - the first
  `STREAM_PREFLIGHT_BYTES` of it, carrying the one header the player will carry - before it is believed. `True` for a
  2xx/3xx, `False` for an HTTP refusal, `None` when the request itself never got an answer, and `None` is played, because
  no answer is not a refusal. It is not extra traffic: it is the request a player makes first anyway, made one step
  earlier, where a 403 still leaves players left to ask.
- End to end against YouTube, on those five tracks: three were resolved by the first ask in 2.5-3.6 s, the two whose
  `android_vr` links answer 403 recovered on the second ask in 7.6-8.2 s, and **5 of 5 ended with a link the player can
  actually open** - which is the claim the whole batch exists to keep.
- `AN9` is re-pointed rather than re-pointed-away: it used to pin `STREAM_PLAYER_CLIENT` and `STREAM_RETRY_PLAYER_CLIENT`
  as named constants, and both went out with the wrong answer. It now pins the ladder - that it is a constant, that every
  member of it is one of the two clients measured to answer a User-Agent, that `android_vr` is the first ask, and that
  every ask names the player it is made as.
- `AN2` moved because it had to. It asserted that the number of asks equals `STREAM_FETCH_ATTEMPTS`, which was only ever
  true while the ladder was two asks long and its fixture happened to run out after two; it now asserts the count its own
  fixture can produce, and `AN5` - a wire that stays down - is the check that walks the whole ladder.
- `AN10`-`AN13` are new and are the point of the change: `AN10` refuses to play a link that will not answer the player's
  own header and requires the next player to be asked and its link to be the one played; `AN11` plays a link that could
  not be reached at all; `AN12` is the three verdicts themselves (answered, refused, silent); `AN13` pins what is asked
  of a link - one ranged GET, the one header, the constant timeout.
- `TR39` and `TR40` put the same behaviour on the trace account: which player was asked, that it is the link rather than
  the track that failed, which player is asked next, and a line when the ladder has nothing left to ask.
- `probe_trace.py` now answers the preflight on behalf of its fake stream host, whose link does not exist and must not be
  looked up; the checks that a link is asked at all are `AN10`-`AN13`'s.
- Nothing in this batch draws, so the manual checklist did not grow.




## libVLC is the only judge: which client actually plays, and what an ask is allowed to cost (8 Dec 2026, later)

`probe_playback.py` is **593** - one check added, `AN9b` - and `probe_trace.py` stays **45**; the gate is **1524 checks** -
593 + 257 + 57 + 371 + 79 + 70 + 45 + 16 + 22 + 14.

The report on the section above was that streams still failed, and now took longer. Both halves were true, and the reason
was the method: every number in that section came from what a returned link answers to a `urllib` GET. That is a proxy for
the player, not the player. This time every answer was **opened in this machine's own libVLC**, with the one media option
the play path sets (`:http-user-agent=`), over eight rows out of the kind of list the listener listens to - NewJeans,
YOASOBI, Blackpink - and the two judges disagreed about everything that mattered.

| client | resolves | playable by libVLC | mean resolve | what it hands over |
| --- | --- | --- | --- | --- |
| `android` | ~1 ask in 2 | **every answer it gives** | 2.7 s (opens in 122-491 ms) | plays |
| `web_embedded` | 8 / 8 | **8 / 8** | 4.4 s (opens in 306-408 ms) | plays, slowly to fetch |
| `android_vr` | 8 / 8 | **0 / 8** | - | format 18, a 360p mp4, link answers 403 |
| `ios`, `tv`, `tv_embedded`, `tv_simply`, `web_safari`, `web` | rare | 0 | - | `web` crashes this yt-dlp build |
| `mweb` | 3 / 3 | 1 / 4 | 7.2 s | mostly links that answer 403 |
| `default` (yt-dlp's own choice) | 3 / 3 | 0 / 3 | - | every link answers 403 |

Two things fell out of that table, and both were missed by the earlier method:

- **`android_vr` resolves everything and plays nothing.** `bestaudio/best` has nothing audio to select from that client, so
  it falls through to `best` - a video container - and googlevideo will not serve that link here. It was the ladder's
  *first* ask, so every play spent an ask, a preflight and a pause before anything playable was even asked for. That is the
  "way longer" the listener felt, and the fix is not in the ladder's retries but in its ordering.
- **The preflight is a faithful stand-in, and only for that one question.** Over the fourteen answers that were both
  preflighted and opened, it agreed with libVLC every single time: the links that answered are the links that played
  (122-491 ms to first audio), and the links that answered 403 never played. So `stream_url_answers()` stays exactly as it
  is - cheap, and correct - and the client choice is the thing that had to change.

The ladder is therefore `("android", "android", "web_embedded")`: the client that plays, given two independent draws at a
flap that is not the track's fault, closing on the one client that did not miss a row. End to end through
`resolve_stream_url()` on those same eight rows, twice: **16 of 16 picks ended in libVLC playing**, median 3.6 s, the two
slowest (12.5 s and 14.1 s) being the rows where both fast draws refused and the closer had to be asked - and asked, they
played. Prefetch runs the same ladder off the GUI thread thirty seconds ahead, so in ordinary sequential listening none of
that time is in front of the listener at all.

- **A pause is now chosen by what went wrong, which is `AN9b`.** A failure of the wire is waited on
  (`STREAM_RETRY_SECONDS`, 1.2 s) because the wire is what needs the moment. An answer that simply had nothing to give is
  re-asked after `STREAM_REASK_SECONDS` (0.4 s) - it is a fresh request either way, and every second spent there is a
  second the listener watches a status line. `stream_failure_wants_another_client()` became
  `stream_failure_wants_another_ask()`, because there is no longer more than one client to want.
- `AN7`, `AN8`, `AN9` and `AN10` were re-pointed at what the ladder is now rather than at what was guessed yesterday: the
  first two asks are the same client, so `AN10` no longer requires the args to differ - it requires that a refused link is
  not played and that the track is asked again until a link that answers turns up. `AN9` pins the shape rather than the
  count: opens on `android`, closes on `web_embedded`, `android` at least twice, never more than four asks.
- `TR39` reads the new line, which names the *ask* rather than the player: `ask 1/3 as android gave a link that refuses
  the player's own headers (...) - asking again in 0.4s`.
- The measurement tools are throwaway and live in `tmp/` (gitignored), but they are the reason any of this is worth
  believing: `probe_vlc.py` (does libVLC open it, old behaviour vs new), `probe_clients.py` (the same client asked twice,
  plus a client known not to work), `probe_sweep.py` (the tv/embedded/safari family), `probe_we.py` (`web_embedded` over
  the full sample), `probe_shipped.py` (the shipped ladder end to end). None of them belong to the gate, because none of
  them can run without a network and a real YouTube.
- Nothing in this batch draws, so the manual checklist did not grow.


## Album art asks two storefronts, and skips what neither of them has (8 Dec 2026)

`probe_artwork.py` went 48 to **61** and the gate is now **1624 checks** - 612 + 257 + 57 + 379 + 91 + 70 +
45 + 16 + 22 + 14 + 61 - and `run_suite.py`'s expected counts moved with them. This is also where
`probe_artwork.py` finally gets its row in the table above: it has been part of the gate since the album-art
wave and had never been listed in it.

The art pass had a third service standing behind the two storefronts - MusicBrainz, and the Cover Art Archive
it points at - and that third service is what a stalled art pass was about. It is four asks per recording of a
database that paces its callers at one a second, so it was the whole cost of a folder; and one 503 among those
asks was answered once and then obeyed as a stop sign for the rest of the folder, which is what a person sees
as a pass that stopped. Taking it out removes the stall, and it costs the art of the releases no storefront ever
sold - which is also, going by the folders this pass runs over, the art least often left in place afterwards.

- `ART_SOURCES` is `("apple", "deezer")`. `MusicBrainzSource`, its pacing constant
  (`ART_MUSICBRAINZ_PACING_SECONDS`), its ambition (`ART_RECORDING_TRIES`, `ART_RELEASE_TRIES`) and its redirect
  ceiling (`ART_MAX_REDIRECTS`) are out of the module and out of `constants.py` with it, and no ask goes to
  `musicbrainz.org` or `coverartarchive.org` again - `AR-52` reads the shipped module and the shipped constants
  for those names and addresses, and `AR-45` reads what a lookup actually knocked on.
- **A recording neither storefront has a picture of is skipped**, and skipped out loud: counted, its file left
  exactly as it was, remembered in the cache as "no cover" so no later run asks either, and the folder walked on
  to the next file. That is `AR-45` (two asks and nothing more), `AR-24` (the file is untouched) and `AR-31`
  (asked about once, ever).
- **A storefront at its limit is set aside, not obeyed as a stop sign**, and the recording is offered to the
  one behind it. The rule this replaces stopped the whole folder at the first 429, counted every recording
  behind it `not_asked`, and remembered nothing: `not_asked` is gone out of `ART_COUNT_KEYS`, `rate_limited`
  now counts only the files actually skipped for that reason, and the summary line says "N skipped while a
  music service was at its limit". `AR-28` walks a four-file folder past a limited first service and
  `AR-28b` says the news once and not four times.
- **Set aside means ten tracks and one question, because the flaky one is the one worth waiting for.**
  "Not asked again while this run lives" was the first cut at the bullet above, and it is the wrong promise
  to make about Deezer: Deezer is the flakier of the two, it is the last ask there is, and it is the one that
  carries the Japanese pressings, the soundtracks and the rest of what a US storefront never listed - so a
  bad minute of Deezer's cost the rest of the folder its deepest catalogue while the summary said nothing was
  wrong. `ART_SOURCE_RETRY_TRACKS = 10` is the interval: the chain walks ten tracks, asks the set-aside
  storefront the one question that says whether it has come round, and takes it back into the chain on the
  first lookup where it actually answers - a cover, a "no", anything but a refusal. A poll that is refused
  again is reported as `apple=still_rate_limited` rather than as the first refusal, so a trace can tell the
  two apart, and the line the folder is told promises the interval instead of promising never. `AR-47` and
  `AR-48` are a chain that never reaches the polling because nothing gets ten tracks behind it; `AR-53` and
  `AR-54` are the poll and the tracks in between still being covered, `AR-55` a poll refused twice and tried
  a third time, `AR-56` the shipped interval itself - asked on the first track, on the eleventh, and on
  nothing in between - `AR-57` Deezer being the one set aside, the folder still walking, and the cache
  hearing nothing about a recording until Deezer has answered about it, and `AR-58` the one line that tells
  the person, in the words the chain then keeps.
- **Half an answer is not an answer.** Once a storefront has been retired, every "none" after it is one
  storefront's opinion and not two, so `chain.limited` says so and no cache entry is written for it (`AR-48`,
  `AR-50`). A lookup that nothing answered at all - both asks threw, or timed out, or found no signal - now ends
  as `OUTCOME_ERROR`, is said as "no answer from the web", and is never remembered either (`AR-49`). A cache
  that has to be deleted by hand is the one thing about this pass a person cannot undo, and a dead network used
  to write one.
- One drawn thing changed: the album-art tooltip in the settings window says *Apple, then Deezer* and says a
  track neither of them has is skipped. Nothing else in the settings window moved, and the windows checks say so.
- The phone still asks its three services (`CoverSources.phoneSources()`); nothing under `android/` moved with
  this. If the desktop's two turn out to be what the phone should ask too, that is a second change with its own
  tests.


## A phone's own copy queued behind copies it never asked for (9 Dec 2026)

`probe_phone_wire.py` went 65 to **70** and the gate is now **1637 checks** - 612 + 257 + 70 + 379 + 91 + 70 +
45 + 16 + 22 + 14 + 61 - and `run_suite.py`'s expected counts moved with them. (The header's 1624 was itself
eight behind: the recipe wave moved `probe_phone_wire.py` from 57 to 65 in `run_suite.py` and left the sum
alone, and this wave's five are the rest.)

The person's report was a sync of the 126-file Christian chain that failed on the phone *while the phone was
awake and in the app*, with the PC hosting, and failed the same way on every retry - which is not the sleep
path, the radio, or a host that stopped answering. The chain's record said `pull_profile: "128k"`, so the phone
was asking for small copies, and the host's cache folder had never existed: this machine has never published
one. `GUI Test Suite/measure_copy_queue.py` says why, on the real folder: **the phone's first ask was answered
in 48.11 s under the old discipline** - and the phone gave up at 12 s. It is now answered in **1.28 s** with a
whole-folder prefetch running, and the installed host answered the same ask over a real socket in **5.7 s**.

- **A conversion holds no cache lock.** `_CACHE_LOCK` used to be taken for the whole of an ffmpeg run, which
  made the cache the width of one conversion: every other ask, and every prefetch worker, queued behind
  whoever was converting. The lock now covers the publish (`_finish`'s rename) and the sweeps; `_run_conversion`
  runs unlocked and `_copy_is_ready` is a lock-free stat, which is sound because the rename is inside one
  folder. `PW66`.
- **One conversion per recording.** `_IN_FLIGHT` / `_claim`: a second asker of the same source and profile waits
  on the conversion that is running instead of writing a second copy of it into the *same* `.part` - which the
  old prefetch pool could already do. `PW67`.
- **The sweeps leave a conversion alone.** `clear_phone_copies`, `drop_phone_copies_from_other_recipes` and
  `sweep_phone_copies` ask `_conversions_in_flight()` first, so the clear the app runs on the way in and the one
  it runs on the way out cannot delete the file an ffmpeg has one second left to write. `PW68`.
- **`FFMPEG_THREADS_CAP = 4`, `PREFETCH_LANES = 3`.** The Settings thread count is a count of *jobs*, and on this
  machine it is 30: 30 workers, each handed `ffmpeg -threads 30` for a serial encoder. `PW69`.
- **One prefetch per folder and profile, and it stops.** `host.py` keeps `_prefetches` with a stop event each;
  the connection that goes sets it, and so does `stop()`. The old code started a whole-library prefetch on every
  connection and stopped none of them. `PW70`.
- The phone's side: `Protocol.COPY_ANSWER_TIMEOUT_MS` (60 s) for a `PULL_FILE` answer, `WireClient.pull`'s
  `answerTimeoutMs` and `hangUp()` for the case where the phone's patience runs out while the host's `SENDING` is
  still on its way, and a `withReadTimeout` that stops a socket that has already gone from turning "the host
  answered nothing" into a socket error. Four Kotlin checks in `CopyAnswerWaitTest`.
- Everything above is reproducible on a real folder: `python "GUI Test Suite/measure_copy_queue.py"` prints the
  per-file conversion costs, the old-discipline first ask, the new first ask, and how long the prefetch takes to
  stand down after the phone goes away. It converts about four minutes of audio and writes nothing outside its
  own cache folder.


## A stream that was playing got re-fetched out from under the listener (9 Dec 2026)

`probe_playback.py` went 612 to **625** and the gate is now **1650 checks** - 625 + 257 + 70 + 379 + 91 + 70 +
45 + 16 + 22 + 14 + 61 - and `run_suite.py`'s expected counts moved with them.

The report was the opposite trouble from the one above: a track fetched fine, started, and was being listened to
when yt-msd decided to fetch it again - "Re-fetching stream: ..." over a track that was playing. The watchdog's
own rule was the cause. `STREAM_STALL_SECONDS` of libVLC reporting `Playing` with a position that has not moved
was read as a dead stream, and a dead stream was reloaded on the spot. A reported position is the only evidence
there is, and it does not tell a stopped stream apart from one refilling its buffer, or one whose reported
position has fallen behind the audio still on its way out of VLC - and on those last two the listener is hearing
music while a fetch replaces the media under him.

- **The hard gate.** `_recover_stream_if_possible()` asks one question before anything else, and it is the
  player's own report rather than an inference of this app's: `_player_says_playing()` is
  `player.get_state() == vlc.State.Playing`. While that is true, nothing in this program re-fetches that track.
  `Y32` proves the refusal and `Y36` that the gate is the first thing the function asks; `Y28`-`Y31` are what
  that question answers - Playing passes however stale its position, an ending and an Error do not, and a player
  that will not answer reports nothing.
- **What a stall does instead of fetching.** It is still noticed and still said, so the listener knows something
  is wrong, but with the play-button wording: `_mark_stream_dead(auto=False)` says
  "Stream stopped responding - Play will reload it". `X22`, `X22a`, `Y35b`.
- **What a listener can still do, exactly as before.** `_stream_needs_renew()` is not gated that way - he asked -
  so his Play press and his dragged bar re-resolve the same track at the position it stopped at. `X23`, `Y33`.
- **What still self-heals, exactly as before.** `vlc.State.Error`, and an ending more than `STREAM_END_SLACK_MS`
  short of the track's own length: neither of those is the player saying the track is playing. `X28`, `X36`,
  `Y34`, `Y35`.
- Four checks that had been using a stall verdict to start a self-heal (`X33`/`X34` and `X40`-`X43`) now drive
  the same assertions off an `Error`, because that is the verdict that still reloads a track by itself. `Y9` and
  `Y11` keep their convictions and lose their fetches, and say so in their labels.


## The stream ladder worked down a client that had stopped answering at all (11 Dec 2026)

`probe_playback.py` went 625 to **626** and the gate is now **1651 checks** - 626 + 257 + 70 + 379 + 91 + 70 +
45 + 16 + 22 + 14 + 61 - and `run_suite.py`'s expected counts moved with them.

The report was the desktop app failing on the very first fetch - "Failed to fetch stream for X" - while the phone
app played the same searches, and the owner's read was right: the ladder decided the row was unplayable before
the one client that answers ever got asked. Two things were wrong, and the ladder's shape was the less important
of them.

- **`android` stopped answering.** Re-measured on yt-dlp 2026.12.06 with four ordinary search hits
  (`0-p5EbAsxUM`, `fIeKy8mD-1k`, `qugrqkWfEx4`, `8RvAKRoIDqU`): `web_embedded` answered all four in 4.1-6.1 s and
  every one of those links loaded in libVLC on one try; `android_vr` answered one in 4.4 s; and every client the
  ladder used to open with answered nothing - `android` in 12.3, 12.4, 11.1, 13.9 s, `ios`, `tv`, `tv_embedded`,
  `web_safari`, `mweb` at 2.4-7.8 s each and all of them empty-handed. The client that used to miss about half the
  time has gone from a miss to a refusal, and it held the first two of three asks, so a row that would have been
  answered at 4 s was answered at 9.1-13.2 s at best - and was reported dead whenever the third ask was not reached.
- **The ladder opens on the client that answers.** `STREAM_PLAYER_CLIENTS` is now `("web_embedded",
  "web_embedded", "android_vr")`: the answering client twice, then the only other one that answered anything in
  that measurement, then nothing. `android` is out. `AN9` fixes the new shape, `AN9c` says no client that answered
  nothing in that measurement may come back into the ladder, and `A10` now ties the prefetch to the same constant
  rather than to the name `android` so it cannot go stale a second time. `probe_trace.py`'s `TR39` builds its
  expected wording from the same constant for the same reason.
- **The wording yt-dlp gives when a client has nothing to hand was missing from the list.** This is the half that
  made rows fail outright rather than merely late: 2026.12.06 prints `No video formats found!`, the list carried
  `no formats found`, which is not a substring of it, so such an ask was read as YouTube's verdict about the track
  rather than about the client - no re-ask, no ladder, `No stream for X` on the first click. The real wording is
  now in `_NOT_THIS_CLIENT_MARKERS` and in `AN8`'s fixture.
- **The ladder is still a ladder of asks of the same video,** `STREAM_FETCH_ATTEMPTS = len(STREAM_PLAYER_CLIENTS)`
  and `stream_cli_args()` defaulting to the ladder's first client, exactly as the batch above insisted; and the
  ranged preflight that the previous batch measured into the path is untouched - the fast client's links pass it
  in 0.2-0.3 s.

Measuring, on the real play path (`play_result` → background fetch → preflight → libVLC) with the real search
results and the real `gui_config.json`, twelve rows: before, 9.1-13.2 s every row, one row refused outright
("No video formats found", the wording above); after, 3.8-4.7 s every row, every row answering on the first ask,
and the refused row loading in 4.0 s. The click-to-sound promise the 8 Dec section made is now kept at the time
the ladder was first measured at, and `measure_changeover.py`'s default client moved with the ladder.

Nothing in this batch draws, so the manual checklist did not grow: the check is the desktop app - click a search
row and it should start the first time, in about four seconds, with no "Re-asking yt-dlp" line in the trace unless
a client genuinely missed.


## The player is what a stream link has to pass, and it was never asked (11 Dec 2026, later)

`probe_playback.py` went 626 to **639** and the gate is now **1664 checks** - 639 + 257 + 70 + 379 + 91 + 70 +
45 + 16 + 22 + 14 + 61 - and `run_suite.py`'s expected counts moved with them. `Y23` and `Y37` read the watchdog
source through a window, and both windows moved (3000 to 3300, 5200 to 5600) because the verdict below was added to
the top of that function.

The report was that the desktop app "plays but does not detect it" - audio came out of the machine while the app
behaved as though nothing had arrived, or went straight into "Re-fetching stream" and never played at all. The
ladder and the selector were the suspects, and both turned out to be fine. What was wrong is that the one component
whose opinion decides whether a stream works - libVLC - was never asked, and the one component that was being asked,
the preflight, cannot answer the question.

- **The morning's claim, corrected by measuring it again.** "every one of those links loaded in libVLC on one try",
  above, does not survive one fresh resolution per attempt. Re-measured the same day, muted, through the app's own
  hand-off (`--quiet --no-video`, one `:http-user-agent=` media option) on `0-p5EbAsxUM` and `fIeKy8mD-1k`: the
  first attempt at a brand new link opened **nothing on 4 of 6**, every one of them ending inside a second without
  ever leaving `NothingSpecial`, while a second attempt at that same link opened **10 of 11**, reaching a position
  in 0.8-1.6 s. A two-second tone written to this disk played first time through the identical code, so the player
  and the harness were never the variable.
- **The ladder's answer is an HLS playlist, which is exactly what a preflight cannot judge.** Every answer
  `web_embedded` gives at `bestaudio/best` is `protocol=m3u8_native` - a VOD media playlist whose lines are direct
  segment URLs on `rrN---sn-...googlevideo.com`. The preflight GET answers that 200 every single time, because a
  playlist is a text file a server hands over without any thought about the segments inside it. So what
  `stream_url_answers()` returns yes to is "nobody has refused this link yet", not "the player will play this
  link"; the two places in `runner.py` that claimed the earlier, flattering agreement now say what the check is,
  what it is not, and what it was measured against.
- **Two other levers were measured and are not the fix.** `:demux=adaptive` and `:demux=hls` changed nothing (the
  same three of four attempts played either way, on the same link). And every client's answer does list plain audio
  files - `139`/`140` m4a, `249`/`250`/`251` webm - but googlevideo refuses them to this machine: with
  `bestaudio[protocol!~=m3u8]` (nothing behind it) the only clients that answer at all are `tv_embedded` and
  `default`, and every header set tried came back 403 - UA alone, UA+Referer, UA+Referer+Origin, yt-dlp's own
  `http_headers`, across four clients and two rows. The one link that lifted with a Referer was progressive
  `itag 18`, a 360p video file. The ladder, the selector and the single header stay exactly as the morning left them.
- **What the link wants is the moment, and the moment is free.** Fetching the playlist ourselves before the player
  is asked - the preflight's own GET, made one step earlier - made it *worse*, 0 of 3, which is what says the
  request is not the thing. Waiting 1.5 s and asking for nothing opened **6 of 6**. So `STREAM_OPEN_RETRY_AFTER = 1.5`
  and `STREAM_OPEN_RETRIES = 2`, written into `yt_msd/playback/stream.py` with the measurement above them: media that
  has never reported a position and has already fallen to Ended, Error, Stopped or NothingSpecial is handed straight
  back to the player - same URL, same headers, no new resolution and no try of the track's spent - 1.5 s after the
  hand-off, up to twice - the second held until 3.0 s, a multiple of the first, and every one of them counted from
  the one hand-off so the whole business cannot run past the timeout below. Nothing waits on anything when the
  first open works, which is the case the listener is in
  about three times out of four, and `measure_changeover.py` never sees the difference.
- **`STREAM_OPEN_TIMEOUT = 25` is the backstop, and its absence is why the fault was invisible.** Every other
  verdict the watchdog makes is built on a position, and Opening and Buffering are deliberately left alone because a
  stream slow to open is not a stream that has given up. A media that never opens therefore reports nothing forever:
  no audio, no reload, nothing in the status line - and `update_player_ui`'s `Ended` branch declines to act as well,
  correctly, because a media that never played cannot have finished. The only way out was for the listener to pick
  the row again, which is exactly what they reported doing. Now it is two hand-backs, and then at 25 s the media is
  called dead, re-resolved inside the track's allowance, and said out loud when the allowance is out.
- **One place says what a hand-off carries.** `stream_media_options(user_agent)` in `ytdlp/runner.py`, used by the
  play path, the reload path and the retry, so the list can never differ from the header the link was preflighted
  with - and it is where the demuxer options were tried and written down as not wanted.
- **`AP1`-`AP12` are the gate's half.** `AP1` refused media is handed back with the same link and the same header and
  resolves nothing; `AP2` it waits for the measured moment; `AP3` a media still Opening is not touched; `AP4` the
  retries run out instead of looping, and `AP4b` that the second go waits twice the moment so the two are not two
  attempts in one instant; `AP5` one reported position - a resumed track - exempts the media forever;
  `AP6` the timeout convicts it in words and in a re-resolution; `AP7` media the player calls Playing is not this
  verdict's; `AP8` drives the whole thing off one `update_player_ui()` tick, which is the report the listener
  actually made; `AP9` fresh media restarts the count and the clock; `AP10` no hand-off builds that header by hand
  any more; `AP11` pins the three numbers to what they were measured at; `AP12` pins the order, because a verdict
  that runs after the position rules can never see a media that reports no position.
- The tools are throwaway and live in `tmp/` (gitignored): `scratch_warm_probe.py` (the arms above, a fresh
  resolution per arm), `scratch_adaptive_check.py` (the demuxer options, read off position rather than state -
  libVLC's state visibly lags its own clock, which is why the morning's "opens in 306 ms" and today's "silent" could
  both be honest readings of the same media), `scratch_audio_matrix.py` (every direct format against every header
  set) and `scratch_local_control.py` (the tone that says the player is fine). None of them belong to the gate,
  because none of them can run without a network and a real YouTube.

Nothing in this batch draws, so the manual checklist did not grow. The check is the desktop app again: click a
search row and it should start the first time in about four seconds; when the first open is refused - it will be,
about a third of the time on this machine - what the listener loses is a second and a half, and `--trace` says
`stream media never opened: handing the same link to the player again (try 1 of 2)`.


## The retry opened the stream, and then stopped it (11 Dec 2026, later still)

`probe_playback.py` went 639 to **662** and the gate is now **1687 checks** - 662 + 257 + 70 + 379 + 91 + 70 +
45 + 16 + 22 + 14 + 61 - and `run_suite.py`'s expected counts moved with them. Three checks that read the watchdog
and the hand-off through a fixed run of characters (`Y23`, `Y26`, `Y37`) went onto `_method_source` instead, which
was hoisted to sit beside `_source` so they can reach it: the same lesson AH12 and Z41 record, applied before it
could bite a fourth time.

The report was short and exact: **the self-healing pauses the stream once it has got the stream - it needs to start
playing.** The retry from the section above was the suspect, and it was guilty - not of failing to open anything,
but of opening something and then taking it away.

**Measuring, this time the player's own state rather than its answers.** `tmp/scratch_open_timeline.py` records
`get_state()`, `get_time()` and `get_length()` every 16 ms - fast enough to see a state that lives 30 ms - across a
first open of a freshly resolved link and the same link handed back 1.5 s later, muted, two rows:

| row | first open, 8 s of polling | the retry 1.5 s later |
| --- | --- | --- |
| `0-p5EbAsxUM` (itag 301, m3u8) | `Ended 0/225` from the very first poll to the last; never `Playing`, never a position | opened: `NothingSpecial → Playing 0/225` for **6 polls at position 0** before the position moved |
| `fIeKy8mD-1k` (itag 96, m3u8) | `Ended 0/117` for all 32 polls; same nothing reported | opened: `NothingSpecial → Opening → Playing 0/117` for **11 polls at position 0** |

Two things came out of that table. The morning's finding reproduced - the first open of a fresh link opened nothing
on 2 of 2, ending inside a quarter-second without ever leaving `NothingSpecial`. And the thing that had been missed:
**a stream libVLC has opened and is carrying reports `Playing` at position 0 for one and a half to nearly three
seconds** before that position moves a step. `get_time()` is not a lie; it is an HLS stream that has not yet
demuxed its first sample.

**What that did to the verdict.** It was exempting "a position above zero", which is not the same as "it opened" - so
it stayed armed across the first two seconds of every stream that had opened. And a hand-back is itself a hand-off:
the first thing the open it starts reports is `NothingSpecial`, which is exactly the state the verdict reads as a
refusal, and the retry clock ran off the original hand-off only. So at 3.0 s the verdict found the media it had just
put on the player sitting in the state its own open begins with, and handed the link over again - a track the
listener could hear, stopped and restarted, twice, until the 25 s timeout re-resolved the track. That is the pause.

- `_stream_has_handed_out_time()` - the one question every verdict here has to have settled before it acts: has this
  media ever reported a position above zero? `_watch_stream_liveness` remembers it the first time one comes out of
  the media (`_stream_ever_moved`), because a stream whose link gave out stops reporting a position at all and the
  number read this tick is not the number the media has ever reported. Zero is not an answer - see the correction
  below - and only a hand-off makes a new media, so only a hand-off clears it.
- `_stream_open_retried_at` - each hand-back is now held a whole `STREAM_OPEN_RETRY_AFTER` from the hand-back before
  it, as well as a multiple of it from the hand-off. The clock the whole business ends on is still the hand-off's own
  and is never restarted, so `STREAM_OPEN_TIMEOUT` is still the last word on a link that is genuinely no good.
- `_apply_pending_stream_seek` asks the listener's wish again at the moment it lands. A reload queues the pause the
  play state implied when the fetch started, and the fetch outlives that state: a queued pause is applied only if the
  track is still wanted stopped. A track the listener really did leave stopped still lands stopped.
- Three new trace lines: the never-opened conviction says so with the same-link tries it spent, and every queued
  position and queued pause says where it landed and why a queued pause was dropped.

### The same rule, corrected the same day: 0 is not an answer

The fix above widened the exemption to *any* `Playing` tick, on the strength of the timeline showing a working open
sitting at position 0. That was a right measurement read the wrong way round, and the report that came back was the
same one: **the stream fetches, sits at 0 while saying Playing, is then re-fetched, and ends up stopped at 0:00 -
press Play and it starts.**

`Playing 0` is what a working open and a refused one BOTH report, for the same one and a half to nearly three seconds
- the timeline logs show the retry that worked spending 6 and 11 polls at 0, and the refusals spending their whole 8 s
there too. Exempting that shape exempted the fault with it: a media that reported `Playing 0` and then fell to
`Ended` or `Error` skipped the same-link hand-back because it had "opened", went straight to a re-resolution - the
expensive answer, and one that costs the track a third of its allowance - and after three of those the app stopped
trying. That is a track stopped at the top that starts the instant Play is pressed, which is the report. A position of
zero settles nothing, so the exemption waits for a position above zero, and what protects a stream that is carrying
audio is the **state**: this verdict acts only out of `Ended`, `Error`, `Stopped` and `NothingSpecial`, never out of
`Playing`, `Opening` or `Buffering`.

`tmp/scratch_warm_age_probe.py` ruled the other suspect out on the way, because the first pick of a search is now
handed a URL resolved when the results landed. Same row, one link handed over immediately and one handed over 20 s
later, the app's own preflight asked of the warmed link just before the player was given it:

| row | handed over at 0 s | handed over 20 s later | preflight on the warmed link |
| --- | --- | --- | --- |
| `0-p5EbAsxUM` | opened, position moving at 1.3 s | opened, moving at 1.0 s | 206 |
| `fIeKy8mD-1k` | opened, moving at 1.5 s | opened, moving at 0.8 s | 206 |

A warmed link is as good as a fresh one - so the warming stays, and what was failing was what the app did next.

- The `Error` branch waits now, for exactly the media the retry exists for: the listener wants it playing, it has
  never handed out time, and its same-link tries are unspent. The trace says so - "waiting for the same-link try
  instead of spending a re-resolution on it" - and the allowance stays whole until the cheap try has failed.
- `AP13`-`AP13c`: a media that handed out time above zero is exempt for good; a `Playing` tick at position 0 does
  **not** retire the verdict, and the media that falls from it to `Ended` is handed the same link rather than
  re-resolved; media the player calls `Playing` is never handed back, however long it has sat at that position.
- `AP17`/`AP17b`: an `Error` from media that never handed out time spends no allowance and fetches nothing; the same
  `Error` from a stream that had been carrying the listener reloads it, as it always did. `AP18` pins the question
  to one place.

### The fetch time, measured (the same day)

**The speed question, answered by measuring the ask instead of guessing at it.** `tmp/scratch_speed_probe.py` ran one
ask per arm, two rows, and reports what each answer was and what the app's own preflight says about the link:

| arm | `0-p5EbAsxUM` | `fIeKy8mD-1k` | the answer |
| --- | --- | --- | --- |
| the ask as it ships (`web_embedded`, `-J`) | 5.9 s | 6.3 s | itag 301 / 96, m3u8, preflight 206 |
| `player_skip=webpage` | 6.5 s | 5.7 s | the same answer, no sooner |
| `player_skip=webpage,js_configs` | 6.8 s | 6.6 s | the same answer, no sooner |
| `-J` traded for `--get-url` | 7.1 s | 6.4 s | the URL alone, no sooner, and no headers or length with it |
| **the same ask with `-4`** | **5.0 s** | **5.3 s** | the same answer, ~1 s sooner on both rows |
| `android_vr` | 3.1 s | 2.6 s | itag 18, progressive https - and its link was **refused (403)** on one of the two |

The wait is YouTube's player API, not yt-dlp reading its own bookkeeping: nothing that makes yt-dlp do less work made
the ask shorter. `-4` is the one flag that did, and it is `STREAM_CLI_PREFER_IPV4`, written down with the machine it
was measured on and the one machine it would break. `android_vr` answers in half the time and is the only client left
that still answers with a progressive mp4 - which is what "it used to be quick" remembers - and its link being refused
on one row of two is why it stays second in the ladder rather than first: an ask that has to be asked twice is not
quick.

**The way to make a first click quick is not a quicker ask.** It is what the listener's own observation already said:
a track whose URL is resolved ahead of the click starts in the time libVLC takes to open it. So the read-ahead moved
in front of the click.

- `_warm_search_streams(res)` runs as a search lands (`_on_search_results`, `reset_view` only): the first
  `PREFETCH_WARM_ROWS` rows are resolved on threads before anybody has chosen one. It goes through the new
  `_start_stream_warm`, which is the busy-guard-and-worker the between-tracks read-ahead already used, now shared -
  so the same track cannot be resolved twice at once by either of them.
- `_await_prefetched_stream(vid_id, PREFETCH_JOIN_WAIT)`: a click on a row whose ask is still running waits for that
  ask instead of starting a second one, and gives up at once if nothing is resolving it or if a newer pick has taken
  the player. It can only take time off a click, never add to it.
- `bg_fetch` now asks the cache, then the ask in flight, and only then yt-dlp - and says in the trace which of the
  three the URL came from, and how old it was.

**The gate's half.** `M13`-`M14b`: a search that lands starts resolving its first rows, a redraw of the list already
on screen asks for nothing, and the limit is the limit. `AP13`-`AP16`: media reported carrying something - at position
0 included - is outside the never-opened verdict for good, and one `Playing` tick at position 0 is what says so; a
second hand-back waits a whole moment for the first; a reload's queued pause is never landed on a track the app is
being asked to play, while one the listener left stopped still lands stopped; fresh media clears both clocks and the
exemption together. `AQ1`-`AQ7`: the ask is over IPv4 and is otherwise unchanged, for every client in the ladder; the
two new clocks are pinned; warming takes its limit of rows, reuses a resolve already running, ignores a row with no
id and never touches the player; and the join takes the answer that arrives, gives up when nothing is running, and
stops when a newer pick arrives.

Nothing here draws. The check is the desktop app: run a search and click the top row inside a second or two - it
should start almost at once, because the ask went off when the results landed. Click a row further down and it should
still start no later than it did before. Play a track, let it run, and the self-healing must not interrupt it: if a
first open is refused there is a 1.5 s gap and `--trace` says the retry, but a track that is already playing must keep
playing through the whole recovery. Pause a track, let it sit past the URL's life, press Play - it should still land
where it was, stopped.


## Three verdicts, one fault: who is allowed to spend a re-resolution (11 Dec 2026, last)

`probe_playback.py` went 662 to **703** and the gate is now **1728 checks** - 703 + 257 + 70 + 379 + 91 + 70 + 45 + 16
+ 22 + 14 + 61 - and `run_suite.py`'s expected counts moved with them. `J11` and `Z38`, which read the player timer
and the ending branch through a fixed run of characters, went onto the method and onto real end-anchors instead, so
the next comment written inside either of them is not a gate failure.

The report survived two rounds of fixing and came back sharper for it: **the search's own prefetch starts instantly,
but a track started by hand goes into `Re-fetching`, stops, and leaves the listener pressing Play.** Same machine, same
rows, same links - and `tmp/scratch_warm_age_probe.py` settled the first suspicion by showing that a warmed URL and a
freshly minted one both open. The difference was never the URL. It was that three separate verdicts in
`_watch_stream_liveness` can each look at one refused link and spend the track's allowance of re-resolutions on it.

**The loop, tick by tick.** A refused link is handed over, sits `Playing` at position 0 for the moment and a half any
open takes, and falls to `Ended 0/225`. `update_player_ui`'s `Ended` branch is the first to see it, and
`_stream_ended_short(225000, 0)` is honestly `True` - an ending at the very top of a track is a stream that gave up - so
`_recover_stream_if_possible()` re-resolved on the tick that reported it, roughly two seconds ahead of the 1.5 s the
free same-link try waits. That mints a link with the same problem, which is refused the same way, and
`_mark_stream_dead` counts it. Or the media stays `Playing` at position 0, the stall clock - armed by the first
`Playing` tick, at position 0 or not - convicts it eight seconds later, marks it dead and says *"Play will reload it"*,
and `is_playing` plus `_stream_dead` make his next Play press a `_renew_loaded_stream(force=True)`: `Re-fetching
stream: ...`, a fresh URL, refused again. Three tries, three refused opens, one stopped track - and none of it ever
pointed the player at the link it already had, which is the one thing measured to work.

**The rule.** `_stream_refusal_is_pending()` answers the question all three verdicts were answering badly: *is this
media one the listener wants playing, that has never handed out a millisecond of time, with a try at the same link
still unspent, inside the timeout that ends the waiting?* While that is `True`, `_recover_stream_if_possible()` refuses
- whichever tick noticed the failure - and the never-opened verdict owns the fault. `_watch_stream_liveness`'s `Error`
branch asks the same question instead of keeping its own hand-written copy of it, so there is one answer. Past
`STREAM_OPEN_TIMEOUT`, or past `STREAM_OPEN_RETRIES`, the answer flips and every one of those verdicts is itself again,
which is what keeps this from being where a stream goes to be quietly never fixed.

- **A position that never left zero is not a position that stopped moving.** The stall rule reads the same two numbers
  as every other rule and cannot tell them apart, so it convicted media that had never moved at all. It asks
  `_stream_has_handed_out_time()` first now: media that has never carried time is not the stall's to judge, is not
  marked dead, and is not announced as needing the play button. `AR1`/`AR2` are the pair - eight seconds of a still
  zero on never-heard media buys nothing, and the same eight seconds on a media that did carry the listener is still
  the stall it always was, said in the same words.
- **`Playing` at position 0 is a state the retry may act from.** It was excluded, which meant the media that sits at
  the top of a track making no sound - the report behind *"it says it is playing but nothing happens"* - was never
  handed back at all. `_watch_the_media_that_never_opened` takes the position now, and hands back from `Playing` only

## A storefront's "no" and a storefront's silence are two different answers (31 Dec 2026)

`probe_artwork.py` went 88 to **97** and `probe_windows.py` 398 to **399**; the gate is **1827 checks** - 703 +
257 + 70 + 399 + 105 + 70 + 53 + 16 + 22 + 14 + 97 + 21 - and `run_suite.py`'s expected counts moved with them.

The report behind it was a folder of Deezer covers where the setting said Apple, and the words were *"it is still
switching over to deezer instead of waiting out the block"*. The chain provably could not have done that - a chain
built for `apple` has no Deezer in it, which `AR-59` has been holding still since 28 Dec - so the run that fetched
those covers was a run whose command line never said `apple` at all, which is what a terminal run of this program
is: the renamer is a second copy and reads no `gui_config.json`, so `--art-source` is the only way a terminal can
say it. What came out of the report is the half that was genuinely wrong, and a fourth setting for the collection
that wants Apple and nothing but Apple's second opinion.

- **`apple-first` is the fourth row of "Album art source"** - `ART_SOURCE_APPLE_FIRST`, stored as `apple-first`,
  offered between `Auto` and `Apple only`, and accepted from a terminal in whatever shape a hand types it
  (`Apple First`, `applefirst`, `apple-first`), because a setting that silently falls back to `auto` on a spelling
  miss is a setting that fetches covers from the storefront a person just excluded. It opens both doors and asks
  Deezer one kind of question only: the recording Apple was asked about, answered, and said it has nothing for.
  That is `ChainOfSources.miss_only`, built by `held_back_for()`, and a held-back storefront says so in the report
  as `deezer=held` rather than being quiet about it. `AR-82` is the mode list and the spellings, `AR-83` the shape
  of the chain (both doors, waiting anyway, `miss_only` cleared from a chain that has no door to hold back).
- **A limit is not a "no", under any setting.** Under `apple-first` a refusal on Apple is waited out in front of the
  file exactly as it is under `apple` - `default_chain` hands `waits_for_limit=True` in, instead of letting
  `len(sources) == 1` decide it - and the second door stays shut through every re-ask. `AR-84` is the waiting, and
  `AR-85` is the shipped ceiling spent on a **403** - the code Apple's own CDN throttles with, and a code that used
  to read as a storefront with nothing to say. `retry_words` grew the half-sentence that says the storefront behind
  is held back rather than asked in its place, because the folder is told once and that line is the promise.
- **`ART_ANSWER_CODES` is where the two answers come apart.** A 200 that carries JSON and a 404 are sentences about
  the recording; a 500, a 502, and a block page served at 200 are sentences about the service. `_SearchSource` used
  to answer all of them with `OUTCOME_NONE`, and the pass wrote that into the cache as *this recording has no cover*
  - asked once ever, on this machine and on every machine that folder syncs to. Now those lookups end as
  `OUTCOME_ERROR`: the console says "no answer from the web", the file is left exactly as it was, nothing is
  remembered, and the next run asks again. `AR-86` holds a block page at the chain (and shows Deezer still not
  being asked), `AR-87` shows `auto` walking on to Deezer for the same page - the whole difference between the two
  settings, told in one number - and `AR-88` walks a folder twice past a 500 to show the asking is not forgotten.
- **What is still a real "no" is still remembered.** Apple looked, Apple does not have it, Deezer looked, Deezer
  does not have it: two asks, one `none`, written down and never asked again - `AR-89`, beside `AR-45` and `AR-31`,
  which are the same rules for `auto`. `AR-90` is the pass saying the new setting's own words before it asks either
  storefront, out of a spelling a person would type; `WN-A33b` is the fourth dropdown row, its stored value and the
  tooltip that says what it promises.

  while the position it reports is zero. The same holds at the timeout: a silent `Playing` is convicted like any other
  media that never opened (`AP7`), because the exemption is a position the media handed out and nothing else - and a
  media that has carried time is left to the stall rules however the player reports it (`AP7b`, `AP13c`).
- **An ending at the top of a track holds; it does not advance.** `update_player_ui`'s `Ended` branch asked
  `_recover_stream_if_possible()` and, on a `False`, fell through to the rules that decide the track finished - so a
  refusal the reload now turns down became a `play_next()`: the listener's own track skipped by its own failure. The
  branch asks who owns the fault first and holds the ending - the same two flags a reload holds - for the try that is
  about to hand the same link back.
- **A track that never handed out time has not finished.** `_player_media_is_finished()` is the verdict that turns a
  Play press into *"this track all over again"*, and it asked only whether the media had ended near its own length - so
  a refused open that reports no length at all was read as a track that finished, and the one press the listener had
  left answered it by throwing away the link on the player and minting another. It asks whether the media ever carried
  time as well now: nothing that never ran out can be out. A track carried to its own length is still a replay.
- **Carried is not the same as reported, and the difference cost five seconds.** The line between "the player refused
  this link" and "the listener was hearing this stream" was any position above zero, and the listener's next report
  found the gap: **it plays, but it starts, doesn't play, and then refetches to play properly - about a second in.**
  A refused open can hand out a few hundred milliseconds before it gives up, which reads to every rule in the block as
  a stream that had been carried, so the fault went to `_stream_ended_short` and a re-resolution - a fresh ask, 5.0 s
  to 6.3 s measured, for a fault the free second try answers. `STREAM_CARRIED_MS = 2000` and
  `_stream_has_been_carried()` say what has actually been heard: under it a media is still a refusal, gets the
  same-link try, and keeps its allowance whole; over it the listener had music and the allowance is exactly what it is
  for. `_stream_carried_ms` is the largest position the player has ever reported for this media, reset by a hand-off,
  and it is never taken back by a position that falls - `AP5`, `AP13` and `AP18` moved onto it, and `AR10`-`AR13c`
  are the floor and both sides of it. The stall rule deliberately still asks the old question, so a stream that froze
  after carrying the listener is convicted as fast as it always was.
- **The fast end of the wait.** Two same-link tries at 1.5 s and 3.0 s used to be followed by silence until the 25 s
  backstop before a media that had already reported `Ended` twice was called dead. A media that has fallen over after
  every free try is convicted a moment after the last one - about **4.5 s** after the hand-off - because it has already
  said it gave up; the 25 s backstop stays exactly where it was for the case it is for, a media that sits in `Opening`
  and says nothing at all. `AR14` and `AR14b` are the two halves of that distinction.
- **Position is half of it; the player's own word is the other half.** The floor went too far the same evening it
  landed: **sometimes it will START PLAYING and still refetch - half a second of music, a pause, then the track starting
  over again.** Half a second of music is under the line, so that media was treated as a refused open and handed the
  same link back over the top of itself - which stops a stream that had begun, and a stop and restart is exactly the
  pause being complained of. `_stream_ever_played` is the player saying `Playing` **with** time under it: had audio
  been coming out of it, that media is carried at once, however little of the track it had reached, and the allowance
  owns it as it always did. A position handed out while the player never said `Playing` - the shape a refused link
  makes on its way to `Ended` - is still not carried, and still gets the free try. `AR15`, `AR15b`, `AR16`, `AR16b`.
- **Whose player is it: a track the listener has replaced drops its ask.** "The previously playing song now overrides
  manually started tracks on start - if the user manually started a track, that previously playing track needs to drop
  its fetch." A manual pick writes the new id into `_pending_fetch_id` at once; the media on the player is not
  replaced until that fetch lands, so for the second or so in between `_loaded_stream` is still the track he replaced -
  and every automatic recovery reads `_loaded_stream`. `_renew_loaded_stream()` writes its **own** track's id into
  `_pending_fetch_id` as it starts, so the recovery that spoke last owned the player, and the old track was speaking
  at a predictable moment now that the fast backstop exists; `_hand_the_stream_over_again()` reaches `set_media` and
  `play` without asking anybody. `_player_belongs_to_another_pick()` is the question both now ask, and it is folded
  into `_stream_is_switching()` so the whole watchdog stands down while a pick the listener made owns the player.
  `AS1`-`AS5d`: the ordinary case is unchanged, both routes drop the ask instead of starting it, and a reload of the
  track that really does own the player still runs. And a claim dies with the ask that made it — `_release_stream_pick()`
  clears `_pending_fetch_id` at every point where `_on_stream_fetch_failed()` gives up, because a claim left naming a
  track that is never coming would stand the watchdog down against the media actually on the player for the rest of the
  session (`AS5`-`AS5d`).
- **A reload takes the URL the search already resolved.** `bg_renew` walks the same three doors `bg_fetch` does - the
  cache, the ask already running, and only then yt-dlp - so the reload a Play press starts is no slower, and no more
  likely to be refused, than the click that already works. The URL already on the player is turned down even when the
  cache is holding it, because that one is the URL being replaced. `AQ7b` pins the order, `AQ8`-`AQ8c` the behaviour.

**The gate's half.** `AR1`-`AR16b`: the stall stands down on never-heard media and not on heard media; an ending at the
top of a track is still read as a stream that gave up, still buys no re-resolution while a same-link try is unspent,
and buys one the moment they are spent; the same ending never moves the playlist on, held in one case and reloaded in
the other; a stream that never handed out time is not a finished track, and one carried to its own length still is; a
refused open that handed out four hundred milliseconds is handed the same link rather than re-fetched, while one the
player reported Playing with half a second under it is re-fetched rather than restarted on top of itself; a `Playing`
tick with a little position under it is not stopped and restarted; the floor is pinned to the measurement and belongs
to the media, not the track; and a link that has failed every free try is called dead at once, while one still
`Opening` is left until the backstop. `AS1`-`AS4b` are the ownership of the player. Both fault-ownership questions are
pinned to exactly one place each. `AP5`, `AP7`, `AP7b`, `AP13`, `AP13b`, `AP13c`, `AP13d` and `AP18` are the shape the
position and carrying rules settled on, and every call into the never-opened verdict passes the position now - a rule
that reads a position cannot be tested without one.

Nothing here draws. The check is the desktop app, and it is the listener's own path: run a search, wait, and press
**Play** rather than clicking a row - it should start, and there should be no `Re-fetching stream` line at all for a
track that has never made a sound. When a first open is refused, `--trace` should say `handing the same link to the
player again (try 1 of 2)` inside about two seconds, with no re-resolution before it, and if both tries fail the
re-resolution should arrive about four seconds and a half after the hand-off rather than at twenty-five. **A track that
has audibly started must never be stopped and restarted**: if half a second of music is followed by a pause and the
track coming in again, that is the fault this round was for and it is not fixed. Then play a track to a real position
and leave it past the URL's life: the reload must still happen for *that* - a stream that carried the listener is the
only kind the allowance of them is for. Finally, **start a track while another one is still sorting itself out** - let
one go while it is silent or recovering and pick a different row: the track just picked must be the one that plays, and
`--trace` should say `stream reload of <old id> dropped: <new id> owns the player now` if the old one tried to speak.


## It was never the shape of the ask: the ladder's first player hands the listener a file, not a playlist (28 Dec 2026)

`probe_playback.py` stayed at **703** and the gate ran green at **1783 checks** across 12 scripts. Nothing was
added: the four checks that pinned the ladder's old shape - `AN9`, `AN9c`, `AQ1`, `AQ2` - were re-pointed at the
new one, and `run_suite.py`'s expected counts did not move.

The report was the same one from 11 Dec arriving from the other direction: `this used to be instant and
consistent, and it is neither`. The 3.5 build asked one client once and started in about four seconds; 4.x
carries a three-ask ladder, a preflight and an open-retry, and was starting in nine. Three yt-dlp releases went
between the two measurements, and the ladder had been standing on a YouTube that is not the one it ships into.

- **Every player yt-dlp 2026.12.12 knows, asked of four ordinary search hits; every answer given the player's
  own ranged GET with the player's own one header; and every answer that survived that GET opened in libVLC and
  read for a position** (`tmp/scratch_client_matrix.py`, then `tmp/scratch_player_verdict.py`):
  - `visionos` - 4 of 4 asked, 4 of 4 fetched, and **itag 251 every time: a webm/opus audio file over plain
    https**. Asked in 2.4-5.1 s, and handing the player a position **0.4-0.9 s later**.
  - `web_embedded` - 4 of 4 asked, 4 of 4 fetched, and itag 96/301 every time: **an HLS media playlist, not a
    file**. 3.9-8.5 s to ask, and **1.3-2.0 s** before a position came out of it, on the rows where it opened.
  - `tv_simply` - 4 of 4 asked, 4 of 4 played, at 4.4-8.4 s: itag 18, the audio inside a 360p mp4. The right
    shape at twice the wait and twice the bytes. Measured, and not shipped.
  - `android_vr` - 4 of 4 asked, **0 of 4 played**: three of its links 403 to the one header the player carries
    and the fourth answered 206 and then opened nothing. `mweb`, `tv_embedded` and yt-dlp's own unpinned choice
    (`default`) likewise answered every row and were unfetchable on every row. `android`, `web`, `web_safari`,
    `tv` and `ios` answered nothing at all - `Requested format is not available`, 2.1-6.8 s each - and yt-dlp
    says why for the rest of them: the SABR-only streaming experiment has taken their https formats too.
- **The ask is the half of the wait that is stable, and the new client halves it.** Eight rows, one fresh ask
  per player per row, and the two arms trading places on alternate rows so neither one pays for whatever
  YouTube has started doing to this machine by the time it is asked:

  | | asked | opened by libVLC | median ask | median ask + open |
  |---|---|---|---|---|
  | `visionos` | 8 of 8 | **6 of 8** | **3.3 s** | **3.9 s** |
  | `web_embedded` | 8 of 8 | 4 of 8 | 7.5 s | 10.3 s |

  One attempt at a fresh link, counted as the listener counts it: **3.9 s against 10.3 s.** The open is the noisier
  half of that - 6 of 8 against 4 of 8, where every other probe today put both players nearer two thirds - so the
  ladder is not being sold as a bet that the fast player's links open better. It is the observation that a fast ask
  that has to be made twice is still the quicker fetch, and a slow ask is slow twice.
- **`STREAM_PLAYER_CLIENTS` is now `("visionos", "visionos", "web_embedded")`.** It opens on the player that
  answers quickest and hands over a file. It asks that player **twice**, because what goes wrong with it is the
  link and not the row: `8RvAKRoIDqU` gave a link that answered the preflight 206 and then opened nothing in the
  player, and the *next fresh ask of that same row* gave a link that opened in 0.4 s - as did the one after it
  (`tmp/scratch_repeat_ask.py`, which found the same thing about `web_embedded` on the same row: first fresh ask
  opened nothing, second and third opened). A second ask of the client that answers is therefore both the
  recovery and the cheap one, 5.1 s against the closer's 8.4 s; a ladder that spends its second ask on a
  different player pays for the mistake twice. And it closes on `web_embedded`, which has now answered every row
  it was ever asked about in three separate measurements - 8 of 8 on 8 Dec, 4 of 4 on 11 Dec, 4 of 4 today - and
  is the only fetchable player here whose answer is audio rather than a video container. It stays last because it
  is the slowest thing that works.
- **`android_vr` is out.** It resolves everything, fast, and plays nothing; it has now been measured doing that
  twice, on 8 Dec (0 of 8) and today (0 of 4, one of its links passing the preflight on the way to opening
  nothing). It sat last in the ladder this replaces, which is the cheapest place for it; before that it sat
  first, which cost every fetch 2.4-4.9 s. `tv_simply` does not replace it: it played all four rows, and took
  4.4-8.4 s to do it.
- **`STREAM_CLI_PREFER_IPV4` is unchanged, and its saving has gone.** Asked of the same two rows back to back,
  both arms, on the ask the ladder makes now: **3.3 s and 4.4 s with `-4`, 3.2 s and 3.7 s without.** Two rows
  is not a measurement of much except that the second is no longer there; nothing measured says to take the flag
  out either, so it stays and the paragraph beside it says which numbers it is standing on.
- **Old ladder against new, through the app's own rules** - `resolve_stream_url()`, the hand-off, the 1.5 s and
  3.0 s same-link hand-backs, the 4.5 s conviction, and the re-resolutions the track's allowance buys
  (`tmp/scratch_ship_e2e.py`). This one did not come out as a number: the same arm on the same row moved by more
  between two runs minutes apart than the two ladders differ by, and one row opened for the old ladder in 7.3 s in
  one run and never opened in four resolutions in the other. That is the finding rather than a flaw in it - a
  refused open is a per-link coin and not a per-player property, which is why the free hand-back and the
  re-resolution stay exactly where the 11 Dec waves left them, and why the ladder change is founded on the
  order-balanced ask numbers above instead. Every run of that probe reached audio, on both ladders, on every row
  except the one above; none of them needed the ladder's third ask.
- **Four checks re-pointed, none added.** `AN9` fixes the new order and allows nothing outside
  `visionos`/`web_embedded`; `AN9c` keeps out every player measured to answer nothing *or to answer something
  the player never opened*, which is how `android_vr` and `tv_simply` are both now named there; and `AQ1`/`AQ2`
  ask the ladder's own first client rather than naming `web_embedded` and `android_vr` in the fixture, which is
  how they went stale in the first place. `A10` and `TR39` were already built from the constant and needed
  nothing, which is the lesson from 11 Dec working.
- Comments that made claims rather than reporting a date were corrected where the measurement moved: the length
  of an ask in `playback/prefetch.py`, two `five or six seconds` in the entry point's reload rules, the ladder
  and IPv4 paragraphs in `ytdlp/runner.py`, and `measure_changeover.py`'s default arms (now `visionos` against
  `web_embedded`).

Nothing in this batch draws, so the manual checklist did not grow. The check is the desktop app: click a search
row and `--trace` should show the ask going to `youtube:player_client=visionos` and the answer coming back in
three or four seconds, with the player starting on that answer. When the first open is refused - it still will
be, about a third of the time, for any player - what the listener should lose is a second and a half to the
same-link hand-back, and only then a second `visionos` ask; a trace that walks to `web_embedded` on a first
click is the ladder being asked about a row that the quick player refused twice, which is a row that was already
being fetched in nine seconds before this change.

## A copy with no window behind it takes its album-art source from the settings too (31 Dec 2026)

`probe_shell.py` went 105 to **107**; the gate is **1829 checks** - 703 + 257 + 70 + 399 + 107 + 70 + 53 + 16 + 22 +
14 + 97 + 21 - and `run_suite.py`'s expected counts moved with them.

The report behind it is the same report as the section above, one layer down: *"still starts fetching from deezer"*,
with the dropdown now saying `Apple first`. The chain is provably right - a live `apple-first` lookup of a recording
Apple holds asked `itunes.apple.com` and nothing else, `deezer=held` in the report, and Deezer was asked only for a
song Apple had been asked about and answered "I have nothing for that" - and the setting was saved:
`"album_art_source": "apple-first"` was sitting in the file. What it never reached was the copy doing the fetching.
The window forwards its switches on the child's command line in `run_mp3_renamer`, and the one path with no window to
do the forwarding was the path this folder took every day: the startup-tags box holds `-redoart -sub`, so every
relaunch starts `yt-msd-gui.exe -redoart -sub`, `starts_the_renamer` answers yes, and
`run_integrated_renamer_cli` parses a line on which nothing names a storefront - so `--art-source`'s own default
answered, and its own default was `auto`: Apple, then Deezer, nobody waited for, and `-sub` walking the whole library.

- **`_saved_art_source()` is the renamer's second read of the file beside the program.** The first was already there:
  `_saved_renamer_folder` opens `gui_config.json` so the folder picker opens where the last run left off, for the
  reason written in its own docstring - "the renamer also runs on its own, with the window never built at all". A copy
  that builds no window has no settings in memory to ask about, and the setting that decides whose picture goes into
  a person's files was the one left behind. `SH-D41` drives it: the key read, `''` answered for no file, no key, a
  blank, an unreadable file and a file that holds a list, and `normalize_art_source` folding `''` to `auto` - so a
  machine with no settings file behind it behaves exactly as it did before - and a stored value in a shape a hand
  would type (`Apple First`) to the mode it means.
- **A default, and not an override.** `--art-source` parses to `None` when nothing put it on the line, because
  argparse cannot tell a flag that was not given from a flag given as `auto` any other way, and the run resolves
  `normalize_art_source(args.art_source or _saved_art_source())` - once, here, into the one variable both art passes
  read. A flag typed at a prompt is still the answer the copy obeys; the window still names the switch on every
  command line it writes, so a renamer it starts never reads the file at all; and the flag list now says what leaving
  it out means. `SH-D42` holds those four.
- **The sentence two sections above, that the renamer reads no `gui_config.json`, was already untrue** - it read
  `renamer_path`. It is truer than it was: the copy reads exactly two fields, and both of them are things a copy with
  no window cannot be handed.

Nothing in this batch draws, so the manual checklist did not grow. The check is the desktop app: hold `-redoart -sub`
in the startup-tags box, relaunch with those words, and the console's first album-art line should be `Album art: Apple
first, Deezer only for what Apple cannot find` rather than `Apple, then Deezer` - with a throttled Apple answered by
the waiting lines and no `deezer=` ask anywhere until a song Apple has actually said it does not have.


## A limit is waited out in a shape that was measured, and said in seconds (31 Dec 2026)

`probe_artwork.py` went 97 to **101**; the gate is **1833 checks** - 703 + 257 + 70 + 399 + 107 + 70 + 53 + 16 + 22 +
14 + 101 + 21 - and `run_suite.py`'s expected counts moved with them.

The report was the waiting itself: *"in files it has to wait for, it repeats `apple=still_rate_limited` for every 20
seconds it had to wait"*, and *"most of the time that leads to 40 or 60 second waits for a single track"*. Those are
two halves of one rule, and the second half was not a bug - it was a wrong idea of what a wait is. The idea was
tested rather than argued with: 114 asks of Apple's own search address, at the pace the pass itself keeps, in
`.test_harness/apple_throttle_probe.py` - a measurement kept because the number in it is the reason a constant
is what it is, and because it can be run again if Apple ever changes its mind.

- **A flood gets partly through.** 60 asks, 25 answers, refusing from the first of them.
- **Knocking every 5 seconds never gets through.** 20 refusals deep, one answer slipping through every half minute
  or so, and still refusing **150 seconds** later. That is the 40-60 s per file the report describes, and it is what
  the old 20 s poll was doing - twenty seconds is a knock, not a wait.
- **A minute of silence gets all of it.** The same 12 asks straight after that were 9 of 12; after **60 seconds** of
  saying nothing they were **12 of 12**, and stayed 12 of 12 after 120 s and after 240 s. So the window Apple needs
  is about a minute, and the pass now sits out at least that.

- **`ART_LIMIT_COOL_OFF_SECONDS` (60 s) is that measured minute**, and the waits grow into it. `ART_LIMIT_POLL_SECONDS`
  (20 s) is only the first wait; `ART_LIMIT_GROWTH` (3) makes every later one longer, and the cool-off is its floor -
  so a storefront that named nothing is waited out at **20 s, then 60 s, then 180 s**, and `ART_LIMIT_WAIT_SECONDS`
  (300 s) still spends the file after that. `ChainOfSources.cool_off` holds where a storefront got to, and it is
  emptied the moment the storefront answers anything, because a limit that has passed does not need its patience
  remembered. `AR-62`, `AR-63` and `AR-84` pin the first two waits of that ladder, `AR-64` and `AR-85` the whole
  shipped ladder spent against one file and then costing one file and not the folder, and `AR-66` the words the pass
  promises from the same numbers.
- **A refusal that names its own wait is obeyed.** Apple answers a fast folder two ways: a 429 carrying
  `Retry-After: 2..6`, and a 403 off its CDN carrying nothing. `CoverAnswer` now carries a fourth thing,
  `retry_after`, read by the new `_retry_after_of()` in `_answer_of()` - seconds only, a date and a nonsense value
  being no answer - and a chain that is waiting a limit out sits out what was asked for, floored at
  `ART_LIMIT_MIN_SECONDS` (5 s, because a wait of one second is another knock) and capped at the file's own ceiling,
  before growing into the measured minute. `AR-91` is a named 6 s obeyed and then grown to the minute, `AR-92` the
  floor and the ceiling, and `AR-93` every shape of `Retry-After` that is not a wait.
- **The repeated token is gone, and the seconds are on the file's line.** A wait in front of a file used to add
  `apple=still_rate_limited` to the report for every 20 s it cost, so a file that took a minute and a half said the
  same four words four times and never said a number. Re-asks that came out of this file's own waiting now add
  nothing, and `put()` says the whole wait once, in the same parentheses as the size:
  `cover from apple=found (88.0 KB, waited 80 s)`. `apple=still_rate_limited` survives where it always meant
  something different - a set-aside storefront polled ten tracks later and refused again - because that really is a
  second sentence. `AR-94` is the pass saying it once with the number in it, and the two `keeping quiet` lines the
  chain says along the way now carry their seconds too.
- **What did not change**, and should not be a surprise: the set-aside path still counts tracks and not time, so
  under `auto` a throttled Deezer is polled ten tracks later - a few seconds of folder-walking, which is this same
  mistake in smaller clothes. Changing it to a time interval changes what every polling check in this file pins, and
  it is a separate call.

Nothing in this batch draws, so the manual checklist did not grow. The check is the desktop app on a throttled
folder: two yellow lines - `apple is at its limit - keeping quiet 20 s and asking it again (280 s of waiting left on
this file)`, then `apple is still at its limit - keeping quiet 60 s ...` - and then the file's own line,
`(…, waited 80 s)`, with no `still_rate_limited` anywhere on it.


## A timeout is a rest and a second go at the same file, not a file skipped (31 Dec 2026)

`probe_artwork.py` went 101 to **103**; the gate is **1835 checks** - 703 + 257 + 70 + 399 + 107 + 70 + 53 + 16 + 22 +
14 + 103 + 21 - and `run_suite.py`'s expected counts moved with them.

The report was one sentence: *"I don't want a timeout to mean a file gets skipped. Once a file times out, wait a full
five minutes, and retry that file, so everything gets a cover."* It was aimed at the ceiling, and the ceiling had been
doing exactly what it was built to do - spend `ART_LIMIT_WAIT_SECONDS` (300 s) of waiting, find the storefront still
refusing, count the file `rate_limited` and leave it bare. A file left bare by a refusal is a file the next run has to
be walked over again, and the next run can find that same bad minute waiting for it, so the ceiling was never a floor on
the folder's time. It was a promise that the folder would be walked twice.

- **The ceiling is one round now, and a round that comes to nothing is followed by a rest.** `ChainOfSources.cover_for`
  is the loop, and what used to be the whole of it is `_cover_once`. When a round ends with the recording uncovered and
  a storefront still refusing, the chain says so - `apple: still at its limit after 260 s of waiting - keeping quiet
  300 s and asking this file again (attempt 2)` - sleeps `ART_LIMIT_REST_SECONDS` (300 s), and asks the same recording
  again from the top of the chain. `retired`, `waiting` and `cool_off` are cleared for that second go, which is the
  point rather than a detail: the ladder exists to reach a five-minute gap, so a chain that has just kept one has earned
  the cheap first ask back, and a set-aside counter that counted *other people's files* has nothing to say about a file
  that is being waited for. `AR-95` pins the reset, and the `attempts` / `total_waited` that come out of it.
- **The file's own line carries the whole cost, not the last round's.** `total_waited` adds every wait and every rest
  and `attempts` counts the rounds, so `put()` says `cover from apple=found (61.1 KB, waited 1120 s in 3 tries)`. A
  chain that does no waiting of its own carries neither number, and the line says nothing about either.
- **Resting is for the chains that were already standing still.** Under `auto` the refused storefront is set aside, the
  standing one keeps answering for the folder, and the set-aside door is polled every `ART_SOURCE_RETRY_TRACKS` tracks -
  the rule it has always had, and every polling check in this file still pins it. `cover_for` reads `waits_for_limit`
  before it rests: a chain that spent no wait on this file has no timeout to recover from, and a folder that stopped
  five minutes at a time on the one recording Deezer has never heard of is a folder that never finished. `retry_words`
  is read off the same branch, so the settings still promise each their own sentence and `AR-66` pins both of them.
- **`ART_LIMIT_MAX_ROUNDS` (4) is where forever stops, and what it stops is the run and not the file.** A refusal that
  has outlasted four whole goes at one recording - 1940 s of ladders and rests - is not a throttle any more, and a
  storefront that will not say anything about this recording will not say anything about the three hundred behind it
  either. `StorefrontAtItsLimitError` ends the pass: the walled file is counted at a limit, nothing is written about it
  or about anything behind it, and the console says `This run stops here. Nothing was written down about w0.mp3 or the
  files behind it, so the next run asks about them again.` `AR-96` walks that through the pass against a fake web that
  refuses forever, which makes it the check that keeps the rule above from being a hang. Ctrl-C stays the sooner answer,
  and lands in the renamer's own handler.
- **Three checks moved, and the fixtures are the reason.** `AR-64` now walks a two-file folder through three rounds on
  one file and two on the other - `Album art: 2 added`, `[20, 60, 180, 300]` slept three times over, `waited 1120 s in
  3 tries` on the first file's line; `AR-85` does the same to a **403** and proves Deezer is still not asked once in
  either round; and `AR-92`, the ceiling check, had to be handed `rest_seconds=0.0` - the seam that turns the resting
  off, and the reason that number is a constructor argument and not just a constant - so it can look at one round
  without sitting through a second. The waiting fixtures now answer with `apple_row(artist, title)`, because the shared
  `APPLE_BODY_ROW` names Adele and a file tagged `Alone Set` is not Adele: the gate is right to refuse that answer, and
  a fixture that waits a storefront out has to be asked about a record the storefront can be made to have.

Nothing in this batch draws, so the manual checklist did not grow. The check is the desktop app on a throttled folder:
the two `keeping quiet` waits, then `…: still at its limit after 260 s of waiting - keeping quiet 300 s and asking this
file again (attempt 2)`, then the file's own line carrying `(…, waited 560 s in 2 tries)` - and no file counted at a
limit in the summary, unless the run stopped, which says so in its own two lines.


## Every file that comes back without a cover says so, and the album name becomes a box (31 Dec 2026)

`probe_artwork.py` went 103 to **106**, `probe_shell.py` 107 to **108** and `probe_windows.py` 399 to **401**; the gate is
**1841 checks** - 703 + 257 + 70 + 401 + 108 + 70 + 53 + 16 + 22 + 14 + 106 + 21 - and `run_suite.py`'s expected counts moved
with them.

The report was two sentences: *"When the track doesn't get an art found, I want a notification (in red)."* and *"Add a
settings checkbox to fetch the album name with the art or not, since album names can be sloppy."* One of them was about
a thing this pass has always counted and never named. The other was about the second thing the pass puts into a file,
which has always been written there on a storefront's say-so.

- **Every miss is a line now, in red, with the file's own name on it.** `run_art_pass` grew `bare(path, why)`, called at
  every one of the ways a file leaves the pass without a picture: `no cover - no music store has a picture of it`,
  `no cover - asked on an earlier run, and there is none` (the index said so, so nothing was asked, and the line says
  that rather than pretending it just looked again), `no cover - the same recording was asked, and there is none` (the
  dedupe), `no cover - nothing in its name to search for`, `no cover - a music service is at its limit`, and
  `no cover - no answer from the web` - that last one recoloured from yellow, because a file the network never answered
  for is the same empty-handed file as one nobody has a picture of, and a softer colour about it was a colour that hid
  the miss. `AR-97` walks a folder neither storefront can answer for, twice: three red lines naming the three files
  with their covers asked for, then three more the next run says without asking anybody anything, and `Album art:
  3 not found` underneath both. The counts and the summary line did not move an inch - this is the naming of what they
  already meant.
- **The folder-level sentences stayed where they were, and two checks were rewritten to keep them there.** A service at
  its limit is still explained once per folder rather than once per file, because the thing worth repeating is the
  *file*, not the promise about what happens next; the red file line and the one yellow sentence are two different jobs.
  `AR-28b` and `AR-58` had been counting the phrase `at its limit` to prove the explanation is said once, and both
  per-file lines use that phrase - so both now count the explanation by its own words (`this file is left as it is`)
  and then count the red lines beside it, four each, which is the folder's misses named out loud.
- **The album name is a checkbox: `album_art_names`, default on.** A storefront names the record a cover came off in the
  same bytes it hands the cover address over in, and that name is a guess about a release, not a fact about this
  person's library - `21 (Deluxe Edition)`, a soundtrack credited to everyone who sang on it, a single tagged with the
  album it was promoted off. Off, `album_into()` returns before it opens a tag: both files get their covers, neither
  gets a name, the summary says no names were given, and the cache still holds the name the storefront gave, because it
  arrived in bytes this program already paid for. On - which is what it was before, and what it stays for anybody who
  never opens Settings - nothing about the writing changes. `AR-98` is the box off across a file with no album of its
  own and a file naming one (the second keeps `25`, and the asks stay at one search and one picture), and `AR-98b` is
  the name surviving in the cache anyway.
- **A run that was told to leave the tags alone says so before it starts**: `Album names: not written - this pass writes
  pictures and leaves the tags alone`, in the same shape as the `Subfolders:` and `Redo:` lines above it - and only when
  the box is off, because `AR-65` pins that a folder with nothing in it says exactly one line, and a notice about a
  default is not news.
- **`--art-names=on|off` is the box on the command line**, and it is a flag for the reason `--fetch-art` is one: the
  renamer is a second copy of the program that never reads `gui_config.json`. The window writes it on every child it
  starts, the parser answers it into one `album_names` that both album-art passes are handed, `--help` prints it (so
  `SH-D22`'s printed-vs-answered check moved with it, and `long_switch_names()` folds a hand's `-artnames` onto it), and
  `SH-D43` pins the whole journey - one forwarded line, one parser answer, both pass call sites given the value.

- **The box is checked where its two neighbours are checked.** `WN-A50` builds the settings window and looks: the box is
  there, it sits between *Fetch album art for files that have none* and the `Album art source:` dropdown, it opens
  ticked for an app that never had the setting and unticked for an app that says off, and its own tooltip names the
  flag it becomes at a terminal. `WN-A50b` unticks it and follows the bool - `False` on the app, one `save_config`
  asked for - then reads the entry point's own text for the rest of the journey: the default on the way in, the key on
  the way out, the box re-shown with its signals held for a settings package and for a reset (two `blockSignals`, the
  attribute before the widget), and `--art-names=` written on the renamer's command line after the `--art-source=` it
  belongs beside.

This batch draws, so the manual checklist grew by one row: Settings → the album-art block, where **Write the album name
that comes with a cover** now sits under *Fetch album art for files that have none*. Untick it, run a folder of bare
files, and the per-file lines say `cover from apple=found (61.1 KB)` with no `album "…"` after them, the summary says no
names, and the run opens with `Album names: not written - this pass writes pictures and leaves the tags alone`. The red
half of the batch is checked on the same folder: any file nobody had a picture of prints its own name and its reason, and
the next run prints them again without asking anything.











