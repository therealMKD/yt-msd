# Why the Christian sync died on the phone while the phone was in hand — 9 Dec 2026

The person's report was the most useful kind: *"this is a different underlying problem than android —
it fails while I'm actively in the app, with the phone on, PC on and hosting, and retrying fails the
same way."* Every explanation this ledger already had covers a sync that fails when the phone goes
quiet — Doze, the radio, the battery, a host that stopped listening. None of them explain a sync that
fails while the phone is awake, in the foreground, being watched.

## What the phone and the PC each had to say

| | |
|---|---|
| the phone's Christian chain | `pull_profile: "128k"`; 36 recordings kept, every one of them `profile: "128k"`, `pull_rev: 1`, `copy_rev: 1` |
| the hosted folder | `C:/Users/mason/Music/Christian` — 126 MP3s, 1.09 GB, so 90 recordings still to pull |
| the host answering | `%LOCALAPPDATA%\Programs\yt-msd\yt-msd-gui.exe`, built **8 Dec 20:59** — `AUTH` answered with no `copy_rev` at all when this was diagnosed, so the host a phone was talking to predates the 9 Dec host work |
| where that host publishes | `%LOCALAPPDATA%\Programs\yt-msd\phone-copies` — cleared on the way into a session and on the way out (`yt_msd/ui/bootstrap.py`), so what it holds today says nothing about that sync. What says something is the arithmetic below: nothing in it ever got asked for in time |
| what Settings allows | `normalization_threads: 30` |

So the phone was not chasing full copies. It asked for a 128k copy of every recording it was missing,
and the host could not make them faster than the phone was willing to wait — while the phone itself,
being open, kept asking for folder listings and cover art in between.

## What one conversion actually costs, measured on the failing folder

The first three recordings of the folder, converted one at a time out of an empty cache, this machine's
choco ffmpeg, three lanes for the twelve-file line (`GUI Test Suite/measure_copy_queue.py` prints all of
this):

| recording | to a 128k copy | took |
|---|---|---|
| `7eventh Time Down - God Is On The Move.mp3` | 6.8 MB → 2.8 MB | **1.64 s** |
| `Aaron Shust - My Savior My God.mp3` | 11.7 MB → 4.7 MB | **2.74 s** |
| `Andrew Ripp - Loves Got A Way.mp3` | 7.6 MB → 3.1 MB | **1.83 s** |
| twelve of them, prefetched on three lanes | 12 of 12 | **9.1 s** |

One conversion is one to three seconds; the biggest file in the folder (18.6 MB) is worth about five. And
the live install, asked the same question over a real socket while its own prefetch was running, answered a
`PULL_FILE` for that 18.6 MB recording with `SENDING` in **5.7 s** (`tmp/live_copy_timing.py`).

The phone gave up on a small-copy answer after **12 seconds** — the ordinary socket read timeout,
`Protocol.SOCKET_TIMEOUT_MS`, shared by every question on the connection. So the phone was not losing to
ffmpeg. It was losing to the queue in front of it.

## The queue, measured — and it is the whole story

The old code is gone from the tree, so `GUI Test Suite/measure_copy_queue.py` rebuilds its discipline — the
lock across the whole ffmpeg run, `-threads` straight from Settings, one worker per recording — and runs it
against the real hosted folder on this machine, asking for the first recording while the prefetch storm is
going. Then it does the same thing again against what `transcode.phone_copy` does now, with the prefetch
running over the whole folder. These are its numbers:

| | the phone's first ask | the phone's 6th / 21st / 61st ask |
|---|---|---|
| **before** — one lock across every conversion, 30 workers, `-threads 30`, 20 recordings queued | **48.32 s** | — |
| **after** — conversions run unlocked, 3 lanes, `-threads 4`, all 126 recordings queued | **1.27 s** | 1.92 / 1.93 / 1.98 s |

Around 50 seconds against a phone that gives up at 12, on the folder in the report, with only a fifth of it
queued. That is the failure. And it is why nothing ever arrived: the conversion the phone was waiting for was
never the one the host was working on, and the ones the host *was* working on were never asked for inside the
half-hour a copy is kept.

A third number worth having, and the one the old code cannot answer: today's prefetch stood down **13.7 s**
after the phone went away, with 16 of the 126 landed — 16 copies the next ask is glad of, and nothing after
them. The old `host.py` had no way to be told, so a dropped sync left a whole library converting for nobody,
and the retry started another.

## The queue — three host bugs, each of them pointing the same way

**1. One lock over the whole copy cache, held across the ffmpeg run.** `transcode.phone_copy` took
`_CACHE_LOCK` and converted *inside* it. The reason it was there is real: two chains pointed at the same
recording must not read a half-written copy, and `PULL_FILE` can only be answered after the conversion,
because `SENDING` promises a size and a sha256 and both belong to the finished file. The consequence is
that the cache was the width of one ffmpeg run — every other ask waited for the lock, so the file the
phone was *waiting for* could not overtake the files it had never asked for.

**2. A whole-library prefetch, started per connection, stopped by nothing.** The first small-copy ask of
a connection called `prefetch_phone_copies(folder)` with `min(_THREADS, len(sources))` workers — **30**
here — over **all 126 recordings**. Behind that one lock, that is ~200 seconds of conversion work pushed
in front of the phone. It was restarted on every reconnect, so a sync that retried stacked another whole
library, and nothing ever stopped one: the phone's sync was over and the host was still converting for
it. The phone being open — listings, cover art, the next ask — only added more work in front.

**3. `-threads 30` handed to a serial encoder.** `_conversion_command` passed the Settings thread count
(live, editable, 30 on this machine) to `ffmpeg -threads N`. libmp3lame encodes one block at a time, so
extra threads are bookkeeping and not speed: 30 processes, each spawning 30 threads, on a 32-thread
machine, all of them queued on one lock.

The phone's side of it was thin too: one 12-second timeout for every question on the connection, and no
way to tell *"the host answered nothing"* from *"I stopped waiting"* — which matters, because only one
of those two means the connection is still safe to use.

## What changed

### `yt_msd/sync/transcode.py`
- The cache lock now covers only the publish and the sweeps. `_run_conversion` runs ffmpeg with **no lock
  at all**; `_finish` renames the `.part` into place **under** it. `_copy_is_ready` is a lock-free stat,
  which is sound because the rename happens inside one folder, so a reader sees either no entry or a
  whole one. Two asks for the same recording still cannot read a half-written copy. (PW66: two threads,
  two recordings, both conversions shown to be running at once.)
- `_IN_FLIGHT` / `_claim` / `_finish` / `_release`: one conversion per (source, profile). A second asker
  waits for the file the first is making instead of writing a second copy of the same recording into the
  *same* `.part` path — which was already possible, because `host.py` prefetches with a thread pool and
  nothing stopped two workers choosing the same unconverted recording. (PW67)
- `_conversions_in_flight()`: `clear_phone_copies` and both sweeps leave alone the cache entry a
  conversion owns *and* the `.part` ffmpeg is writing. The app clears this cache on the way in and on the
  way out, and either clear used to be able to delete the file an ffmpeg had one second left to write —
  so the conversion failed, the answer was "the PC could not get that ready", and the cache stayed empty.
  (PW68)
- `FFMPEG_THREADS_CAP = 4` and `PREFETCH_LANES = 3` — the two things the Settings thread count is now allowed
  to become, however big it is.
- `prefetch_phone_copies(sources, profile, lanes=…, should_stop=…)`: no longer a worker per recording,
  and no longer deaf to "the phone has gone". (PW69)

### `yt_msd/sync/host.py`
- `_prefetches` / `_start_prefetch` / `_prefetch_worker`: **one** prefetch per (cache folder, profile),
  with a `threading.Event` it obeys, handed back to the connection that started it; `stop()` and every
  connection close set them. The first small-copy ask of the next connection warms what is left, not the
  whole folder again. (PW70)

### The phone
- `Protocol.COPY_ANSWER_TIMEOUT_MS = 60_000`, used only for the answer to a `PULL_FILE`. A conversion of the
  biggest file in the failing folder took 4.41 s, and `CONVERT_TIMEOUT_SECONDS` reasons that an hour-long
  recording costs about 18 s — so 60 s is three times the worst case this host plans for, and a tenth of the
  600 s the host is allowed to spend before it calls a conversion hung. Every other question on the connection
  still waits the ordinary 12 s, which is what keeps Cancel Sync and a host that has stopped answering
  responsive; only the question that involves making audio is patient.
- `WireClient.pull(..., answerTimeoutMs = …)`, applied with `withReadTimeout`.
- `answerRanOutOfTime` + `hangUp()`: when a small-copy ask runs out of patience the phone hangs up before
  asking anything else. The host's `SENDING` and bytes for that recording are still on their way, and the
  next ask's answer read would have been *that* — every remaining recording answered one ask behind, and
  after the first one `ChainSync.answeredOtherFile` decided the chain had moved on and stopped asking. A
  host that *closed* the connection is answered **without** hanging up: the read returns nothing, the
  words carry `NO_ANSWER_WORDS`, and `PhoneSync.take` turns that into a reopen and "Check that the PC is
  hosting" — which only happens if the failure comes back as an answer.
- `withReadTimeout` guards the two `soTimeout` writes: on a socket that has already gone, reading
  `soTimeout` throws `Socket is closed`, which turned "the host answered nothing" into a socket sentence.
  That is what took out `SyncViewModelTest`'s "a take that finds the host gone" check while I was in here.
- `CopyAnswerWaitTest` (4 checks): the copy wait really outlasts every ordinary command on the connection;
  a slow copy is waited for and lands; a pull that runs out of patience hangs up, and asking again works;
  a host that closed the connection is answered with the words a `take` can act on. `SmallCopyHost` grew
  `served` / `hangUp()` to make the last two reachable.

### And the part no test can fix
The host answering that sync predates all of this — the `AUTH` answer at the top shows it — and
`build_gui_exe.py all` does **not** silently reinstall: the old `%LOCALAPPDATA%\Programs\yt-msd` wins the
`PATH`, so a rebuilt installer changes nothing on the machine you built it on. So it was built and silently
installed over the running app today, and the live host was asked again:

```
port 63350, code 0420 (Christian)       -> {"status": "OK", "chain_name": "Christian", "files_count": 126,
                                             "protocol_version": 1, "copy_rev": 2}
port 63350, code 6767 (Other Playlist)  -> {"status": "OK", "chain_name": "Other Playlist", "files_count": 470,
                                             "protocol_version": 1, "copy_rev": 2}
```

Two things come out of that. The installed build is this build. And because `copy_rev` moved from nothing
(read as 1) to 2, the phone will re-ask for the 36 small copies it already holds — which is what it has to
do to trade the pictureless ones for copies carrying their own covers.

## What this does not fix
- If the phone's Christian failure was *not* the small-copy queue — its Wi-Fi band, a folder that moved,
  a chain pointing at a different drive — it will still fail. It will now fail with something much more
  specific, and copies will start landing, so the two are easy to tell apart.
- A prefetch that is told to stop finishes the recording it is already inside and publishes that copy; the
  recordings it had not started are dropped. Only a conversion that was killed outright leaves a `.part`
  behind, and the idle sweep takes it.
- The phone still gives up on one recording and keeps the sync going. That is right; it is the *folder*
  that must survive.

## How to tell, on the phone, that it is fixed
1. Phone → Christian → Sync. The first pass is slower than you will like: 90 recordings, ~2 s of the PC's
   time each, with three of them going at once. The card should count up as they land.
2. On the PC, `%LOCALAPPDATA%\Programs\yt-msd\phone-copies` should fill up with
   `<name>-128k-r2-<mtime>-<size>.mp3` while the sync runs — that is where this window tells the host to
   publish. It is cleared on the way in and on the way out of a session, so look at it *during* a sync, not
   after one. It is the clearest sign the host is publishing.
3. A second sync right after the first should be fast and report 0 pulled — the copies are cached, and the
   chain already has the bytes.
4. If it still fails: `adb logcat -d -s ytmsd:V` and the card's last line, which now distinguishes a host
   that went away from a conversion the phone stopped waiting for.

