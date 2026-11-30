# Build Performance Notes

## Why builds are fast now (2026-11-29)

The project lives under OneDrive. OneDrive's file-sync engine intercepts every
file-system notification in its watched tree, adds I/O latency (upload checks,
file locks), and corrupts incremental-build state. This is what caused the
7-minute build times and forced all the Gradle accelerations to be disabled.

**The fix:** Build output is redirected to `%LOCALAPPDATA%\yt-msd-build\{module}`,
which is outside OneDrive. With output out of OneDrive's reach, the accelerations
work safely:

| Setting | Value | Why safe now |
|---------|-------|--------------|
| `kotlin.incremental` | `true` | `.kotlin/build-history.bin` is in `%LOCALAPPDATA%`, not OneDrive |
| `org.gradle.caching` | `true` | Build cache is in `GRADLE_USER_HOME/caches/`, not OneDrive |
| `org.gradle.parallel` | `true` | :protocol, :app, :harness build concurrently |
| `org.gradle.workers.max` | `4` | More parallelism within tasks |
| `kotlin.compiler.execution.strategy` | `daemon` | Kotlin compiler runs in its own JVM, frees AGP tasks |
| `org.gradle.vfs.watch` | **`false`** | Source files ARE still under OneDrive; notifications unreliable |
| `org.gradle.jvmargs` | `-Xmx2560m` | AGP 8.13 + Kotlin 2.0.21 daemon need room |

## Key paths

```
%LOCALAPPDATA%\yt-msd-build\
├── gradle-home\          ← GRADLE_USER_HOME (caches, daemon logs, wrapper dists)
├── app\                  ← :app build output (APK, test-results, intermediates)
├── protocol\             ← :protocol build output (classes, test-results)
└── harness\              ← :harness build output (jar, classes)
```

## Where GRADLE_USER_HOME is set

Every invocation point must set `GRADLE_USER_HOME` to
`%LOCALAPPDATA%\yt-msd-build\gradle-home`:

- `.vscode/settings.json` → `terminal.integrated.env.windows.GRADLE_USER_HOME`
- `.vscode/tasks.json` → each task's `options.env.GRADLE_USER_HOME`
- `build_dir_cython/android_desktop_suite.ps1` → `function Gradle($task)`
- `build_dir_cython/android_build.ps1` → before `Push-Location`
- `build_dir_cython/protocol_test.ps1` → before `Push-Location`
- `android/harness/.../Main.kt` → `fun gradle(...)` sets it in child env
- `build_dir_cython/tmp/compile-now.ps1` → inline env

## Adding a new module

1. Add `include(":newmodule")` to `android/settings.gradle.kts`.
2. In `android/newmodule/build.gradle.kts`, add the buildDir redirect:
   ```kotlin
   val buildRoot = File(System.getenv("LOCALAPPDATA")
       ?: error("LOCALAPPDATA not set — cannot redirect build output out of OneDrive"))
       .resolve("yt-msd-build/newmodule")
   layout.buildDirectory.set(buildRoot)
   ```
3. If the harness reads the module's output (test results, artifacts), use
   `buildDir("newmodule")` from `Environment.kt`.
4. If a PS1 script reads the module's output, add the same
   `%LOCALAPPDATA%\yt-msd-build\newmodule` path with a fallback.

## Troubleshooting: "builds are slow again"

1. Check `GRADLE_USER_HOME` is set and points outside OneDrive.
2. Check `layout.buildDirectory` is set in each module's `build.gradle.kts`.
3. Check that `%LOCALAPPDATA%\yt-msd-build\` exists and has the module subdirs.
4. Run `gradlew --status` to see if the daemon is healthy.
5. Run `gradlew help --scan` (Build Scan) to see which task is slow.
6. Check OneDrive is not consuming the `%LOCALAPPDATA%` tree (it is not, by default).

## Expected timings (30 Kotlin source files, AGP 8.13, Kotlin 2.0.21)

| Scenario | Before | After (expected) |
|----------|--------|-----------------|
| Cold full build (`:app:assembleDebug`) | ~7 min | ~60-90 s |
| Incremental (1 file changed) | ~6 min | ~15-25 s |
| `:protocol:test` only | ~4 min | ~10-15 s |
| Desktop gate (the 10 python probes, 1465 checks) | ~7 min | ~40 s (see the gate section below) |

| `gradlew help` (sync only) | ~30 s | ~5-10 s |

## The one rule that must not be broken

**Never put build output back under the OneDrive tree.** If a `build/` folder
appears inside `android/app/` or `android/protocol/`, a `layout.buildDirectory`
redirect has been removed and builds will slow to 7 minutes again.

## The seven-minute test suite (2026-11-30)

`:app:testDebugUnitTest` took 7 min 39 s for 120 checks. Robolectric was not the cost - the activity checks
ran in seconds. The time sat in two suite classes, measured from the JUnit XML:

| Suite | Before | The shape of it |
|-------|--------|-----------------|
| `SyncViewModelTest` | 360 s | test times quantized at 10.1 s, 20.2 s, 30.2 s |
| `ChainSyncTest` | 80 s | same quantization, softer |

Those are the keepalive's multiples. `Keepalive.stop()` - the polite put-away every ask runs before it
speaks - set `running=false` and joined, while the warmer thread slept the whole ten-second interval and
noticed the stop only at the end of the sleep. Every `stopWarm()` cost a full interval, and every exchange
behind a parked phone paid for it. `tmp/jstack*.txt` from 2026-11-29 names the same block at
`ChainSync.run` and `PhoneSync.pullOnce`.

**The fix, in `WireClient.Keepalive`:** sleep the interval in 100 ms slices and re-read `running` at the
end of every slice. A polite stop is answered in one slice; the wire promise is untouched - the thread is
never interrupted, so a `PONG` is still never left unread on a socket about to read its next answer. The
phone's Cancel Sync and the next chain in the queue stop waiting ten seconds for a warmer that had nothing
to say.

**The fork, in `app/build.gradle.kts`:** `maxParallelForks` = cores/8 (4 on this machine) with 1280 m per
fork. A Robolectric fork costs a few seconds to warm; four forks run the suite classes at once. The
scripted hosts bind port 0 and the fixtures live in temp directories, so forks cannot collide.

**The checks that own the promises, 2026-11-30:** `KeepaliveTest` (`:protocol`) measures the warmer on a
short interval - a PING lands within one interval, and a polite stop answers in less than half an interval;
`ParkedWarmTest` (`:app`, Robolectric) parks a short-interval warmer in the sandbox, from the main thread
and from a worker thread. `SyncViewModelTest`'s warm check now reads what the view-model promises - the
phone left parked on a warm connection - and leaves the protocol's ten-second ping clock to the two checks
that can run it short.

| Scenario | Before | After (measured 2026-11-30) |
|----------|--------|-----------------------------|
| `SyncViewModelTest` | 360 s | 20 s |
| `ChainSyncTest` | 80 s | 1.2 s |
| `:app:testDebugUnitTest` (122 checks) | 7 min 39 s wall | 28 s wall, with `:protocol:test` (18 checks) in the same invocation |



The gate is ten python scripts and 1465 checks in `GUI Source Code/GUI Test Suite`, and it is the slow
thing a desktop wave pays for. Three places ran it, all ten scripts in a serial loop:
`build_dir_cython/run_gate.ps1` (which writes `gate-protocol.log`),
`build_dir_cython/android_desktop_suite.ps1 -Task gate` (the VS Code default test task), and this
project's own harness, `android/harness/.../Main.kt`'s `desktop` command - which also slept 2 s between
probes, because `probe_sync.py`'s `SY-P14` fails when it opens its host socket onto the teardown of the
probe before it. Measured 2026-11-30: `playback` 18.7 s, `sync` 27.6 s, `windows` 4.9 s, the other seven
under 2 s each - 61 script-seconds of work, which on a OneDrive tree with AV scanning and one core per
script is the seven minutes.

**The fix:** `GUI Source Code/GUI Test Suite/run_suite.py` starts all ten at once and prints one line per
script, the counts, the seconds, the answer, and the total. The probes touch nothing each other touches -
each copies the entry point to a module of its own name, keeps its fixtures in a folder of its own, binds
loopback sockets on port 0, and stands `winreg` in with a mock - so they cannot interfere, except for
`sync`, `phone_wire` and `windows`, which all bind loopback sockets in the 63350-63370 sync range and are
given a lock between themselves. A script that fails with the other nine on the machine is run again with
all of them finished, which is the run that separates a check the load broke from a check that is broken.

| Scenario | Before | After (measured 2026-11-30) |
|----------|--------|---------------------------|
| `run_suite.py` (whole gate, 1465 checks) | ~7 min serial | 37 s wall (61 script-seconds) |
| `gradlew :harness:run --args=desktop` | ~7 min + 20 s of settle sleeps | 57 s wall, gate included |
| `run_gate.ps1` (writes `gate-protocol.log`) | ~7 min | 29 s, same log lines |

Nothing about the checks changed: same scripts, same order of checks, same exit codes, same
`GATE <script> exit=<code> checks=<n>` log lines. `-P`/`--only` naming runs one probe alone; `--jobs 4`
leaves cores for the rest of the machine; `--serial` runs the ten the old way, which is how the numbers
above were compared. Documented in `GUI Test Suite/Test Suite README.md`, section 'Running it at once'.
