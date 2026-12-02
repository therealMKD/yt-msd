# 2026-12-02 — the phone-copy cache gets a lifetime: cleared at the start, cleared at the close, swept while open

`GUI Source Code/yt-msd-gui/phone-copies` was measured on this desk at **584 files and 1.39 GB**, having grown
from 476 files and 1.08 GB in the four days between two measurements of it. Nothing in the program had ever
deleted a byte of it.

The folder is the cache of the small copies a host converts for phones (`128k` and `96k` MP3s made by ffmpeg
from the MP3s in a hosted folder, so a chain that syncs on a schedule pays one conversion per recording and not
one per sync). It is keyed on the source's stem, size and mtime, which is why it only ever grows:

| what happened in the library | what the cache did |
|---|---|
| a recording was re-downloaded, re-normalised or re-tagged | a new stamp, so a new entry, and the old one stayed |
| a chain was moved from 128k to 96k | a second shape of every file in the hosted folder |
| a chain was deleted | the hosted folder's tracks went, the conversions of them stayed |
| a conversion was interrupted | its `.part` stayed |
| the app closed, and started again | nothing. A `clear_phone_copies()` exists in `sync/transcode.py` and had no caller anywhere in the program |

It is derived data — every file in it is a conversion of a file that is in a hosted folder, and making one again
is a ffmpeg run and not a loss — so the window now owns its lifetime, in three places, and the checks
`PW51`-`PW57`, `WN-P1`-`WN-P9` and `SH-D16`-`SH-D18` are what proves each of them.

## The three rules

| when | what runs | where it is wired |
|---|---|---|
| on the way in | every entry thrown away, before the host server takes a single connection | `_deferred_sync_startup`'s background thread in `yt_msd/ui/bootstrap.py`, on the `QTimer.singleShot(150, …)` the sync services start on |
| on the way out | every entry thrown away, after the LAN services stop | `shutdown_for_exit` in `yt-msd-gui.pyw`, reached by `closeEvent` and by the entry block after `app.exec()` |
| while open | entries nobody has asked for in `PHONE_COPY_IDLE_SECONDS` (1800 s) thrown away, every `PHONE_COPY_SWEEP_INTERVAL_MS` (300 s) | `phone_copy_sweep_timer`, started with the sync timers and stopped with them |

A phone sync runs at about a track a second with the pool that converts in parallel, so a re-conversion at
startup costs seconds — which is why a start is allowed to arrive with nothing cached, and why `PW53` is a check
that a conversion made now of a recording dated months ago is *not* swept: the sweep measures touches, not dates.


## Age is the last touch, and the touch is written without the lock

`cache_path_for` stamps the **source's** mtime and size into the entry's name, so a conversion made this minute
of a recording downloaded last month is named `…-128k-1690000000-8192.mp3`. A sweep that read dates off the disk
would delete a conversion the second after it was made. So `transcode._LAST_USE` records the touch,
`last_touch_for(path)` is the later of that record and the file's own mtime, and a touch is written at every point
an entry is handed over: the cache-hit return of `phone_copy`, the publish of a fresh conversion, and both paths
of the prefetch that fills a whole folder on the first profile pull of a chain.

`_note_use` is called from **inside** `_CACHE_LOCK` on the cache-hit path, and `_CACHE_LOCK` is not reentrant — a
locked touch would be one thread taking the same lock twice, which is a sync that never answers. The touch table
is therefore written and read lock-free: a dict item assignment and a `dict.get` are each one CPython bytecode, so
they cannot interleave into a torn value, and the most a sweep can do against a touch racing it is notice that
entry one round later. `PW54` and `PW55` are the pair that proves the touch works: an entry dated an hour ago is
taken by a sweep, and the same entry, after a pull has reused it, is left by a sweep asked to delete everything.

## A sweep deletes the files the cache wrote, and nothing else

`is_cache_entry(name)` reads the four trailing parts of the name `cache_path_for` writes — source stem, profile,
source mtime, source size — and a file that does not carry all four is not deleted at any age, by the sweep or by
the clear. `WN-P2` found this rule working on its first run: a `.part` whose name did not carry the shape survived
the clear, and the check was rewritten to say that a cache-shaped `.part` goes and a file the cache did not write
stays. The cache folder is one a person can point anywhere they like; a clear of a cache has never been a clear of
somebody's library. `PW56` names the shapes the guard is for: a real cache entry, a real `.part`, the name
`cache_path_for` writes for a real recording (all accepted), and a recording, an old-shape conversion and a
stranger's `.part` (all refused).

## The close clear runs on the thread that is closing the window

`SH-D16` reads the lines of `shutdown_for_exit` and requires the clear to come after the `udp_beacon` /
`sync_host_server` stop loop — nothing is serving those files any more by the time they are deleted. `SH-D17`
requires it not to be handed to a thread: `shutdown_for_exit` returns to `app.quit()`, `app.exec()` returns, the
entry block calls `shutdown_for_exit` a second time (the `_shutdown_done` gate makes that a no-op), `sys.exit()`
follows, and the interpreter takes its daemon threads with it. A clear left to a worker is a clear whose files
stay exactly where they are. Deleting a gigabyte of small files is a folder of unlinks, and it is the last thing a
closing yt-msd does. `SH-D18` keeps `phone_copy_sweep_timer` in the list of timers shutdown stops, and `WN-P5`
keeps a sweep that is already running from being started again by the next tick.

## The window's schedule, the cache's rule

`PHONE_COPY_IDLE_SECONDS` (1800) and `PHONE_COPY_SWEEP_INTERVAL_MS` (300000) are deliberately in different

## What moved where

| file | what changed |
|---|---|
| `GUI Source Code/yt_msd/sync/transcode.py` | `PHONE_COPY_IDLE_SECONDS`, `_CACHE_SUFFIXES`, `_LAST_USE`, `_note_use`, `last_touch_for`, `is_cache_entry`, `sweep_phone_copies`; touches on the hit and publish paths of `phone_copy` and of the prefetch's `_convert_one`; `clear_phone_copies` filters by name and empties the touch table |
| `GUI Source Code/yt_msd/ui/bootstrap.py` | `PHONE_COPY_SWEEP_INTERVAL_MS`, `phone_copy_sweep_timer`, and the four handlers `_phone_copy_cache_root`, `_reset_phone_copy_cache_for_start`, `_clear_phone_copies_for_exit`, `_sweep_phone_copies_now` |
| `GUI Source Code/yt-msd-gui.pyw` | the exit clear in `shutdown_for_exit` after the LAN services stop, and the sweep timer in the list of timers stopped |
| `GUI Test Suite/probe_phone_wire.py` | `PW51`-`PW57` (50 → 57) — the cache's semantics, needing no conversion and no ffmpeg |
| `GUI Test Suite/probe_windows.py` | `WN-P1`-`WN-P9` (362 → 371) — the window's own handlers, driven on a fixture cache folder |
| `GUI Test Suite/probe_shell.py` | `SH-D16`-`SH-D18` (75 → 78) — where the clear sits in the shutdown's own lines |
| `GUI Test Suite/run_suite.py` | expected counts, and the gate at 1484 |

The golden session fixture `fixtures/protocol/phone_session.json` is untouched and `PW37`'s frame-for-frame
comparison is unchanged: nothing on the wire moved. A phone cannot see this folder, and `docs/sync-protocol.md`'s
`PULL_FILE` section says nothing about how long a host keeps a copy it has made — so this is not a protocol
change and is not written as one.

## Run

| check | result |
|---|---|
| `probe_phone_wire.py` | **57 / 57** |
| `probe_windows.py` | **371 / 371** |
| `probe_shell.py` | **78 / 78** |
| the gate, `run_suite.py --machine` | **1484 / 1484, exit 0** |
| the live cache | 584 files and 1.39 GB on this desk today, gone the first time yt-msd is closed, and gone again the next time it is opened |

modules. The idle window is the cache's own rule — half an hour is the phone's rhythm: a phone working through a
library pulls a file every couple of seconds, and a copy nobody has asked for in thirty minutes is a copy the phone
already holds. The tick is the window's, well inside the window, so a copy is gone within ten minutes of going
idle. `WN-P6` requires the tick inside the window; `WN-P8` requires the window to call the cache's sweep with no
idle window of its own invented beside it; `WN-P4` requires the sweep to run on a worker thread — it is deletes
over a folder on a disk that may be spinning, on a machine that is also playing audio — and proves it by thread
identity rather than by reading the source.
