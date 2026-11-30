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
| `gradlew help` (sync only) | ~30 s | ~5-10 s |

## The one rule that must not be broken

**Never put build output back under the OneDrive tree.** If a `build/` folder
appears inside `android/app/` or `android/protocol/`, a `layout.buildDirectory`
redirect has been removed and builds will slow to 7 minutes again.