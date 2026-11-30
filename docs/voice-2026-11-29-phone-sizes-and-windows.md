# 2026-11-29 — the phone's file sizes are per chain, and a conversion is invisible (measured)

Three things were said about the phone after the host learned to make small copies: the PC pops a window
for every file it converts; the file-size choice is one setting for the whole phone; and a chain's folder
ends up with the full file *and* the `-96k-phone` file beside it. All three are fixed, and the rule each
fix follows is below.

## The window on the PC

`yt_msd/sync/transcode.py` runs ffmpeg per conversion, and it did not ask for the window to be hidden.
The package already has the answer — `yt_msd/subproc.py::_hidden_window_kwargs`, the `STARTF_USESHOWWINDOW`
plus `CREATE_NO_WINDOW (0x08000000)` pair every other ffmpeg, yt-dlp and probe call in this program
passes — and the transcoder is now one of them: `stdout=DEVNULL`, `stderr=PIPE`, no `shell=True`, and
`**_hidden_window_kwargs()`. `ffmpeg -v error` is quiet on stdout and writes progress and errors to
stderr, which is piped rather than shown, so there is nothing a window would be showing.

Check: `GUI Test Suite/probe_phone_wire.py` PW50 asks the conversion what kwargs it was called with, on a
recording of its own so the cache does not answer before the conversion runs. The suite is 50/50.

## The shape is the chain's, not the phone's

Quality (the `profile` on a `PULL_FILE`: full copy, 128k, 96k) is stored per chain in
`PhoneChain.quality`, and it is *chosen* per chain in two places:

* the Add Chain page asks it when the chain is made (`SyncViewModel.addChain(name, ip, code, port, quality)`,
  `MainActivity.pickQualityForNewChain`), and
* each chain's card carries the three shapes, marked at the one it is on, and a press writes that chain's
  record (`SyncViewModel.setQuality`).

The universal row is gone from the Settings page, as is `SyncViewModel.setQualityAll` — one press setting
every chain the phone is joined to is one answer to two PCs' questions. Settings is the sync interval, and
nothing else. `ChainSync.run` and `PhoneSync.take` read `chain.quality`, so nothing else needed to change
to honour it.

## A chain that asked for small copies keeps small copies

`ChainSync.run` pulls to the small copy's name. When the host answers with the file as it lies in the
hosted folder — a PC with no ffmpeg, or an install predating the transcoder — the phone now deletes what
landed and files nothing, and says, on the card:

> Nothing was kept. 126 file(s) arrived as full copies, not as 96k copies, and the phone did not keep
> them. Update yt-msd on the PC, and make sure it can find ffmpeg - a host with neither sends the file as
> it lies in the hosted folder. To keep the full files on this chain, set this chain to the full copy.

`SyncOutcome.pulled` counts files that were kept, `fullCopies` names the ones thrown away, and
`fullyInSync` is false when anything was thrown away. `PhoneSync.pullOnce` applies the same rule to a
`Take` press: the press is answered as a take that did not happen, with the same sentence, so the row
never claims a file the phone refused. The `plan`'s own deletions remove the full copies a chain was
holding before it was set to a small shape (they always did; they run when nothing failed).

A chain set to the full copy keeps files exactly as they have always been kept — the full copy is the
shape every host answers, so nothing about it can be refused.

## One name per recording: no `-96k-phone` on the phone

The phone files every copy under the name the host's own list gives it — `sermon.mp3`, not
`sermon-96k-phone.mp3` (`ChainSync.phoneName`). A chain folder is the host's folder on the phone; a suffix
on the phone's copy of a recording the person can see on the PC is a second name for one recording, and
`Protocol.transcodedName` (`title-96k-phone.mp3`) is the name for the copy inside the *host's*
`phone_copies` folder, which is the host's business and is unchanged.

Because a full copy and a 96k copy now share a name, the shape is carried on the chain record as
`PhoneChain.storedQuality` — "the shape the files in this folder are in", written by a sync that finished
every file of it (`SyncOutcome.storedQuality`). `ChainSync.plan` reads it: a chain whose shape changed pulls
its whole folder again, and each pull lands on top of the copy of the shape it is replacing. A record with
no shape written on it (the build that used suffixes) is worked out from the bytes instead — a file as big
as the host's file is the host's full copy, and a small copy is smaller — and the suffixed files it finds
are **renamed** to the plain name, not re-pulled: `SyncPlan.rename`, so a phone migrating from the
suffixed build moves its library and uses no radio.

## The file page fills up while the sync runs

`ChainSync.run` grew `onLanded`, called once for every file the phone kept; `PhoneSync.syncChain` passes it
through, and `SyncViewModel` answers it by publishing the host's list for that chain and refreshing the
player's rows. The list on the player page is a list of the files on the phone, so it now updates per file —
`the player's rows fill up as files there, and not when the sync is over` checks the sequence, not the
end state.

## The Take button is gone, and the Sync page has a Cancel Sync

`Take` was the button under the player's list that pressed "the row the list happened to have checked".
A row pressed twice already does exactly that, on the row a person is pointing at (`RowTaps`,
`pressTake`), so the button is removed and the double press is the only press that takes and plays. A row's
words changed with it: "…is not on the phone yet — double-tap its row to take it."

The Sync page's header is `Cancel Sync`, then `Add Chain`. `SyncViewModel.cancelRunningSyncs()` moves the
number every queued sync is checked against (chains sitting in the worker's queue behind a slow host do not
start) and hangs up the socket an in-flight pull is reading (a pull that lost its socket is a file that did
not arrive, which is the outcome that deletes nothing). It clears the card's "syncing" flag and says so; it
is not a pause — the next timed check, and the next Force Sync, run as they always did. A sync that died
because its pass number moved says nothing: the press already answered, and a socket error said to a person
who just ordered the socket closed is plumbing talk.

`WireClient.hangUp()` is what makes the press answer at once. `WireClient.close()` stops the pings *before*
it closes the socket, because a connection being kept must be left with no `PONG` unread; a connection being
thrown away has nothing to leave clean, and a warmer parked in its ten-second sleep — or in a read on a
socket nobody is answering — makes a hang-up take ten to twelve seconds. `hangUp` closes the socket first and
interrupts the warmer, so a chain switch and a Cancel Sync are answered in the same beat.

## Checks run on 2026-11-29

| check | result |
| --- | --- |
| `GUI Test Suite/probe_phone_wire.py` | 50 / 50, including PW50 (hidden window) and PW42-PW49 (the small copies) |
| `:app:testDebugUnitTest` (all 8 suites) | 85 tests, 0 failures — `ChainSyncTest` 6, `SyncPageTest` 16, `SyncViewModelTest` 18, `PlayerTabsTest` 6, `PlayQueueTest` 16, `RowTapsTest` 6, `PlaybarTest` 12, `PhonePlayerTest` 5 |
| `:protocol:test` | 17 tests, 0 failures (`LiveHostTest` and `LiveTranscodeTest` skip themselves with no host named, as designed) |
| `LiveTranscodeTest` against a live host | PASSED — `tmp/phone_probe.py` on 127.0.0.1, chain 7301; the 128k pull arrived smaller than the hosted file, and the host's phone-copy folder recorded one conversion (`probe song 192-128k-…mp3`), made with no window on the host's screen |
| host rebuild | `python build_gui_exe.py pyd` then `exe` → `GUI Source Code/yt-msd-gui/yt-msd-gui.exe` carrying the hidden-window transcode |

`ChainSyncTest`'s changed expectations, in the words the checks now hold the app to: a chain keeping 128k
that is answered with the host's file keeps *nothing* (`landed.isEmpty()`, `pulled == 0`,
`fullCopies == the host's names`, `fullyInSync == false`), and the card's sentence says
"did not keep them". `SyncPageTest`'s Settings check asserts the three shape presses are **not** on the
Settings page and **are** on the chain's card, and a new check presses a shape on one of two cards and
asserts the other chain keeps its own shape. *(Those three checks look for shape `Button`s; the card and
the Add Chain page answer with a shape `Spinner` — see "Developer mode, off" below.)*

## A row carries the bytes the phone is holding

`Track` has `heldBytes`, and the player's list paints from it. The window used to read the disk while it
painted a row — "is `files/…/title.mp3` there, and how big" — and a list is not a disk, it is a value: a
list of rows whose names and sizes have not changed is the *same value*, and a StateFlow does not send a
value that has not changed. A sync that got eight files down changed nothing about the host's list, so the
list was never sent again, so a window that painted from the disk painted eight files' worth of "not on the
phone" over a phone that had them. A row that carries the bytes the phone was holding when the row was
built is a row that *changes* when a file lands, which is the only way a list fills up row by row.
`ChainSync.run`'s `onLanded` publishes the rows on every file, and the row's `heldBytes` is the phone's own
number — `FileSize.words(heldBytes) + " on the phone"`, and `FileSize.isFullCopyOf` gets the host's number
from `track.size`. The words are in the row on a phone in developer mode, and off it on a phone that is not
— see "Developer mode, off" below; `heldBytes` is in the row either way, because the take's answer is built
from it and not from the label.

## A sync whose socket is gone stops where it stands

`ChainSync.run` checks `wire.isConnected` before each pull. A socket that is not there answers every ask
with a throw, and a loop that walks the remaining hundred files asking for them calls every one a failure
in the time it takes to fail — a sync that reports a hundred missing files is a sync describing one Cancel
press badly. The files past the dead socket are named once (`failed += the rest`) and the sync stops;
`ChainSyncTest`'s `a sync whose socket is gone stops where it stands, and names the files it stopped
without` asserts the host was asked for **one** file, the landed folder is the one file, and the two it
stopped without are named.

A canceled sync also loses its voice: `syncChain`'s `onProgress` writes the status line only while its pass
number is the current one, so `Downloading [8/8]` cannot be said over a `Sync canceled.` A mid-pull cancel
that came to an answer (files pulled, socket closed) keeps its numbers in the log —
`sync <chain>: canceled mid-pull, pulled=n` — and off the screen.

## The phone, on an emulator, against a host on this desk

`tmp/run_phone_host.py` hosts `tmp/host-run/library` on `127.0.0.1:63351` with chain code `9142`, making the
small copies with the same `transcode.py` the desktop uses; the emulator reaches it as `10.0.2.2:63351`.
`tmp/avd.ps1` drives the app on `emulator-5554` (`dump` / `tap` / `type` / `clearbox` / `shot` / `files` /
`log`), which is how the presses below were pressed and the screens below were read.

- A chain added at **96k copies** pulled the host's four recordings as `song one.mp3` (144,866 bytes),
  `song two.mp3` (108,817), `song three.mp3` (84,680), `song four.mp3` (60,857) — 30 % of the hosted
  482,786 / 362,622 / 282,165 / 202,753, under the host's own names, with no `-96k-phone` on any of them.
  The host's own phone-copy folder keeps its own names (`song one-96k-1796002466-482786.mp3`), byte for byte
  the same files.
- Cancel Sync pressed at `Downloading [3/8] long take 12.mp3`: the host sent two files more and then the
  connection closed (`[done] 127.0.0.1 after 15.9s`); the phone's folder ended with the six plain names it
  had got down, with no part-file and no `.tmp_sync` left; the card kept `6 file(s) on the phone` and its
  old `Last Synced`; the status line read `Sync canceled.` and stayed that way. The log says
  `ok=false pulled=2 … failed=6` for that sync — the files it stopped without, named once.
- A sync of eight new files, watched on the chain's own tab: `long take 45.mp3 - not on the phone
  (1.6 MB on the host)` and `long take 46.mp3 - not on the phone (1.6 MB on the host)` at
  `Downloading [7/8] long take 45.mp3`, and both `(480 KB on the phone)` six seconds later.
- The card's own shape presses are the chain's: the card went `128k copies + Mirror` →
  `96k copies + Mirror`, and only that chain's record moved.
- The player's tabs are the chains plus `YouTube search`; no `Take` button is anywhere on any page.
- The host made every one of those copies with **no window on the host's screen** (`-nostdin` on the
  calls, `CREATE_NO_WINDOW` in `transcode.run_transcode`).

`:app:testDebugUnitTest` on the build those screens came off is **95 tests, 0 failures** —
`ChainSyncTest` 13, `SyncViewModelTest` 21, `SyncPageTest` 16, `PlayQueueTest` 16, `PlaybarTest` 12,
`PlayerTabsTest` 6, `RowTapsTest` 6, `PhonePlayerTest` 5 — and `:protocol:test` is **17 tests, 0
failures**. `ChainSyncTest`'s new check is the dead socket one; `SyncViewModelTest`'s live-list check
now reads the rows themselves (`isOnPhone`, `heldBytes`) and not the disk under them, which is the
difference between a check on a list and a check on a folder.

## Developer mode, off

The row's bytes, the address a sync asked and the protocol a host answered with are the numbers **behind**
the app's words. A phone in front of a person who is picking a song out of a list has no business reading
them out — the same three things a desktop's log carries and a support answer asks for. So they are behind
one setting, **off for a phone that has never been asked for them**: `ChainSettings.DEFAULT_DEVELOPER_MODE`,
`ChainStore.developerMode()` reading `developer_mode` out of the same preferences file the chains are in,
`SyncViewModel.developerMode` as a flow, and one `CheckBox` on the Settings page under the interval — the
phone's own answer, in the one place the phone's own settings are, pressed like every other control there.

| the plain app | the same window with developer mode on |
|---|---|
| `one.mp3` | `one.mp3  (480 KB on the phone)` |
| `long take 45.mp3  - not on the phone` | `long take 45.mp3  - not on the phone  (1.6 MB on the host)` |
| `Syncing Front Room ...` | `Syncing Front Room from 10.0.2.2:63351 ...` |
| `Up to date - 2 file(s) on the phone. - Front Room` | `... - Front Room (10.0.2.2:63351)` |
| a card ending at `Last Synced: 15:04:11` | the same card, last line `Host protocol: 1` |

`SyncViewModel.syncingFrom` and `hostTail` are the two places the address is said; `ChainSync.cardRows`'s
`developer` flag is the protocol line; `MainActivity.showTracks` reads `model.developerMode` once per paint,
so every row on the screen is standing on the same side of the setting. The press is wired the way the
interval is — `setDeveloperMode` writes the store *before* it announces, `init` reads it back, and the
window watches the flow and repaints the cards and the rows, because a press of it changes what they **say**
and nothing behind them, so no other flow moves to tell the window to draw them again.

**What stays put, on purpose.** The card's `Host: <ip>:<port>` line is a row the person typed, and a card
for a chain that has stopped answering is a card that has to say which machine stopped. The Add Chain
echo — `Chain Front Room added at <ip>:<port>, keeping Full copy.` — is what the press wrote, echoed back.
And a failed sync's words, `Chain Front Room - <ip>:<port>: No answer from the host. Check that the PC is
hosting…`, keep the address because the address is the thing the sentence tells a person to check. The
setting hides the app reciting its own plumbing, not the facts a person can act on.

**One box, not one per chain** — byte counts say nothing a person can press about a folder, which is why
they are not a chain's setting the shape is; and the protocol line is per host, so a box per card would be
one phone's answer asked twice of two PCs. The phone answers once.

Two checks on the row's bytes came with it: `SyncViewModelTest`'s
`developer mode is off, written down, read back by the next start, and moves the numbers the sync says`
(off at start, the sync line with no address, the card with no protocol line; on, all three back; read back
by a second `init` on the same phone), and `SyncPageTest`'s
`the plain app says no numbers, and its Settings tick puts them back on the rows and the cards` (the row,
the card, the tick and the model agreeing, both ways). The card check
`a card reads its own rows, in the desktop's order` no longer ends at `rows.last().contains("1")`: with
the setting off the card's last line is its `Last Synced:`, and with it on it is `chain.protocolWords()`.
A side effect of splitting the row's tail into named pieces: the full-copy row's
`(480 KB on the phone, the host's full copy` had no closing parenthesis, because Kotlin read
`"…" + if (full) ", the host's full copy" else "" + ")"` with the `")"` inside the `else`.

**The state of the suite, said plainly.** Four window checks in `SyncPageTest` — `a chain's every control…`,
`Add Chain carries a name…`, `the shape pressed on a card…` and the shape line at the end of the Settings
check — are red at `HEAD`, before any of this: they look for `"Full copy" / "128k copies" / "96k copies"`
among the page's `Button`s, and both the card and the Add Chain page have carried that choice as a `Spinner`
since the shape moved onto the card. They are not this change's to fix; they read a `Spinner` as a `Button`.

