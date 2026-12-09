# 2026-12-09 — a phone that starts a sync finishes it: the recipe in the cache name, the wake kept, the wire asked twice, and a press that orders every chain

Three things were asked for at once: the covers that are in the library should be on the phone; there should be one
press that starts every chain whether or not that chain's timer is set; and a phone that starts a sync at midnight,
with its screen off, should not lose files, lose the folder, or lose the connection.

## 1. The covers were being served out of the host's own cache, pictureless

The art pass landed on 8 Dec and `PHONE_COPY_REV` went from 1 to 2, and a phone whose library showed a cover still
showed none for the synced files. The copies were being made correctly — a recording whose own `APIC` frame is in
the source is carried into the `96k` and `128k` copy the host writes — and then the phone was handed a different
file. The conversion cache was the cause, and it was invisible to `copy_rev` alone:

| | |
|---|---|
| what a cache entry is named for today | `song-96k-r2-1700000000-7341123.mp3` — the stem, the profile, `recipe_tag`, the source's mtime and size |
| what it was named for before today | `song-96k-1700000000-7341123.mp3` — no recipe at all |
| why that is the bug | the *shape* of a copy changes with the recipe and its **source does not**: the pictureless copy and the copy with the cover in it were the same name, in the same folder, from the same source stamp |

So the fix is in the name, not in the revision. `sync/transcode.py` now writes `recipe_tag` — `r` plus
`PHONE_COPY_REV`, so `r2` — into every entry it writes, reads it back with `entry_recipe` (an old name with no tag
reads as `LEGACY_PHONE_COPY_REV`), and `drop_phone_copies_from_other_recipes` clears entries made by a recipe this
host no longer runs when a session starts and on every idle sweep. `is_cache_entry` still reads the old shape,
because a file the host no longer serves has to still be recognisable as a file the host is allowed to delete.
`docs/sync-protocol.md`'s "What a small copy is, and when the host makes one" tells the whole story to anyone
writing a phone. The checks are `PW62`-`PW65` in `GUI Test Suite/phone-wire/`, and `PW33` was rewritten to say what
is now true — that a phone can be told to re-pull, and that the host answers a re-ask with the new bytes.

## 2. A press that orders every chain, whatever the gates say

There are now three presses that start a sync, and they say three different things because they are three
different requests:

| the press | what it does | what the phone says |
|---|---|---|
| a chain card's `Sync Now` | that one chain, through every gate — its schedule, its pause, a pass already queued | *unchanged from before* |
| the Sync page's `Now` | cancels a pass still waiting to run and starts a whole pass now | `Ordered a sync of every chain now` |
| the Sync page's `Sync All` | every chain on the phone ordered despite every gate — a paused chain, a chain that synced four minutes ago | `2 chains are syncing now, one after the other.` — or, one waiting at most: `1 chain is syncing now. Another one will start when it finishes.` |
| the header's `Sync`, pressed twice inside 600 ms | opens the Sync page **and** orders every chain | the same words as `Sync All` |

A press is an order, so it reads no gate; only the phone's own timer is a gate, and it can always be cancelled.
The two presses that order a whole pass order every chain *at once*, onto the phone's one-worker queue — one after
the other, because the wire takes one chain at a time — which is why a phone whose first chain is asking for a
password still gets its other folders. A second press of the header's `Sync` is one press, not a pair: the pair is
A press is an order, so it reads no gate; only the phone's own timer is a gate, and it can always be cancelled.
The two presses that order a whole pass order every chain *at once*, onto the phone's one-worker queue — one after
the other, because the wire takes one chain at a time — which is why a phone whose first chain is asking for a
password still gets its other folders. A second press of the header's `Sync` is one press, not a pair: the pair is
spent when it orders the chains, and the pause the pair stepped over is still a pause — the press that lifts a
pause is a card's `Resume`.

## 3. The phone's screen going off is not a reason to stop

`PowerManager.WAKE_LOCK` is now in the manifest, and a sync holds a full wake lock for as long as it is running.
It is reference-counted across the whole phone rather than per chain, because the queue and the `Now` and
`Sync All` presses can have three chains running at once — the lock is held from the moment the first of them
starts and let go when the last of them is done, on every path out of a sync. It is scoped to the app's own
process and it is not an alarm (`SCHEDULE_EXACT_ALARM` needs a permission the app does not ask for and a setting a
person has to find); it holds nothing while no sync is running, and it never gets in a sync's way — a phone that
cannot be given the lock still syncs.

Holding the phone awake does not stop a wifi router from dropping a connection at 3 am, which is the second thing
that goes wrong. A sync failure now says *which kind* it was, and the phone treats them differently:

| what the failure said | what the phone does |
|---|---|
| the connection gave out — refused, gone, reset, timed out, died or stopped mid-file | asks the host once more |
| the host answered and refused — host absent, the folder gone, a file it will not copy, no room on the phone, the wire out of sequence | reports it and stops, and stays in line for the next pass |
| a chain cancelled, or the phone itself out of memory | never asked again |

A second ask is only worth a phone making if the host would answer it with something different: a router that
dropped a connection at file four of forty is gone by the time the phone asks again, while every reason the host
gave a refusal at midnight is still true at 3 am. The phone asks the host once more and then stops; it does not
retry a folder it never reached (that is the next pass's job, on the schedule), and it does not ask twice about a
host that is off.

Finally, a phone whose screen was off past its interval, and woke at 7:15 with an app that last synced at
midnight, does not wait until 1 am tomorrow: `autoSyncPassIfOverdue` runs the pass it would have run, once the
phone is ready again.

## 4. The checks that came with it

| where | what is proven |
|---|---|
| `SyncFaultTest` (6) | which words are the wire giving out and which are the host refusing, a fault wrapped inside another exception, nothing at all to go on |
| `ChainSyncTest` (+1) | a host that stops answering partway through a folder is a wire fault; a file it refuses to convert is not |
| `SyncViewModelTest` (+4) | a wire fault is asked once more and a refusal is not; `Sync All` orders every chain on the phone and the paused chain with them, and does not order a chain already running; a phone that wakes overdue runs the pass and a phone that wakes early does not; the wake lock is held while a sync is running and gone when it stops |
| `SyncPageTest` (+1) | one press on the header's `Sync` opens the page and orders nothing; a second inside the window orders every chain and leaves the page open; a third is a single press again |
| `SyncPageTest` (+1) | one press on the header's `Sync` opens the page and orders nothing; a second inside the window orders every chain and leaves the page open; a third is a single press again |
| `phone-wire/` `PW62`-`PW65` | the recipe in the name, the old names still read as cache entries, entries from a recipe no longer run cleared on sweep and at startup, a converted copy whose bytes carry the recording's own cover |

## 5. What ran, measured on this desk on 9 Dec 2026

| what ran | what it said |
|---|---|
| `python "GUI Test Suite/probe_phone_wire.py"` | **65 / 65 checks passed**, `PW62`-`PW65` among them |
| `gradlew :app:testDebugUnitTest` (all 24 suites) | **378 checks, 0 failures** — `SyncViewModelTest` 44, `SyncPageTest` 23, `ChainSyncTest` 25, `SyncFaultTest` 6 (new) |
| `gradlew :app:assembleDebug` | `BUILD SUCCESSFUL`; the debug APK is `4.0.111` |
| `yt-msd: Harness Phone Scratch` on `2A071JEGR20336` | install `Success`, `dumpsys package mkd.ytmsd.phone` reads `versionName=4.0.111`, the window opened cold |

One thing worth knowing about `phone-scratch`: with the app already on screen, `am start` reports `Warning:
Activity not started, intent has been delivered to currently running top-most instance`, the harness reads no pid
for the launch it just asked for and prints `RESULT: fail - phone scratch probe` **over a good install**. Force
stopping the app and starting the activity again answers `Status: ok` with a real pid, and the phone is on the new
build either way.


