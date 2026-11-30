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
asserts the other chain keeps its own shape.

