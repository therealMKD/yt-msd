// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd desktop system (dev.ytmsd.desktop).
//
// The harness: the commands a desktop run of the phone client goes through, in one place.
//
// A gate, a voice run, a doctor line, an emulator, an AVD. Each command does its work, prints what it found
// in a fixed voice, and ends with the `RESULT: pass|fail - what ran` line a caller parses.
//
// NOTE ON PROVENANCE: this file was written again on 2026-11-28 after the original `Main.kt` was lost from
// disk with the rest of this folder (it was untracked in git, and nothing in the repo is tracked that calls
// it, so there was nothing to restore it from). The command surface, the RESULT line and the checks are the
// same work the original did; the comments here are written again, not recovered. The rebuild names the
// tasks this build really has (`:protocol:test`, not a `testDebugUnitTest` on a plain Kotlin/JVM module;
// `mkd.ytmsd.phone`, the app's own package) and runs the desktop gate the desktop suite really has - the ten
// probes in `GUI Source Code/GUI Test Suite`, the same list `build_dir_cython/android_desktop_suite.ps1`
// runs. That script is and stays ground truth over this work; where the two disagree, it is right. The run
// that measured this file is the 28 November section of `docs/voice-2026-11-26-android-client.md`.
//
// It is compiled and measured now, not written and left: `:harness` is in `android/settings.gradle.kts`,
// `:harness:compileKotlin` is BUILD SUCCESSFUL on the JDK 21 this machine has, every command in `help` was run
// here on 2026-11-28, and the counts each one reported - 45 protocol and app tests, 2 handshake tests, 29 app
// checks, 1454 gate checks - are the counts in that 28 November section.
package dev.ytmsd.harness

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** The commands, in the order `help` prints them. */
private val commands = listOf(
    "help" to "this list",
    "doctor [avd]" to "report what is installed and runnable; `doctor avd` checks only the AVD",
    "avd" to "build this project's Android AVD",
    "wire" to "the protocol wire tests - :protocol, and the app's checks over it",
    "sync" to "the handshake test against the scripted host",
    "desktop [probe.py]" to "the whole desktop gate, eleven probes at once; name probes to run those alone",
    "check" to "every Android unit test",
    "emulator [stop|status]" to "start the emulator, put it down, report it",
    "phone-scratch" to "launch the phone app on the device for a scratch probe - the first device adb lists",
    "push [start] [--no-build]" to "build the debug APK and install it on every device on adb at once; " +
        "`start` opens the window on each, `--no-build` installs the APK as it stands",
)

fun main(args: Array<String>) {
    when (args.firstOrNull() ?: "help") {
        "help" -> {
            commands.forEach { (command, note) -> println("$command - $note") }
            println("RESULT: pass - help")
        }
        "doctor" -> doctor(if ("avd" in args) "avd" else null)
        "avd" -> avd()
        "wire" -> wire()
        "sync" -> sync()
        "desktop" -> desktop(args)
        "check" -> check()
        "emulator" -> emulator(args)
        "phone-scratch" -> phoneScratch()
        "push" -> push(args)
        else -> {
            println("no such command: ${args.joinToString(" ")}")
            commands.forEach { (command, note) -> println("$command - $note") }
            println("RESULT: fail - no such command")
        }
    }
}

/**
 * `:protocol` is plain Kotlin/JVM, so its tests are `:protocol:test`; `:app` is an Android module, so its
 * unit checks are `:app:testDebugUnitTest`. A harness that names one task for both modules reports a test
 * run that Gradle refused to start.
 */
private fun wire() =
    report(
        "protocol wire tests",
        gradle(":protocol:test", ":app:testDebugUnitTest"),
        reportDir("protocol", "test"),
        reportDir("app", "testDebugUnitTest"),
    )

/** The M1 acceptance check: the Kotlin client against the host recorded out of the Python session. */
private fun sync() =
    report(
        "sync handshake",
        gradle(":protocol:test", "--tests", "dev.ytmsd.protocol.PhoneSessionTest"),
        reportDir("protocol", "test"),
    )

private fun check() =
    report("android unit tests", gradle(":app:testDebugUnitTest"), reportDir("app", "testDebugUnitTest"))

/**
 * The voice every test command ends with: what ran, how many tests, and the line a caller parses.
 *
 * `ran == null` means the build itself never ran, which is a failure of its own kind - the tests were not
 * run, so nothing was learned.
 *
 * A non-zero exit is the same failure and must be answered as one, and this is the reason: the report folders
 * Gradle writes are left behind by an earlier run, so a `:app:testDebugUnitTest` that died - a locked
 * `test-results/.../binary/output.bin`, a compile error, a device that went away - leaves last run's XML
 * files exactly where they were. Counting them answers `RESULT: pass - android unit tests, 41 test(s)` about
 * a run that did not happen, which is the green this project cannot use. The exit code is read first, and the
 * counting is only trusted when the build said it finished.
 */
private fun report(label: String, ran: Int?, vararg reportDirs: File) {
    if (ran != 0) {
        println(
            if (ran == null) "$label - the Android build is not runnable"
            else "$label - the test command exited $ran; the report folders are the last run's, so nothing here is measured",
        )
        println("RESULT: fail - $label")
        return
    }
    val (tests, failures, skipped) = countReports(*reportDirs)
    if (tests == 0) {
        println("$label found no test to run")
        println("RESULT: fail - $label")
        return
    }
    if (failures > 0) {
        println("$label failed - $tests test(s), $failures failure(s)")
        println("RESULT: fail - $label")
        return
    }
    println("$label passed - $tests test(s)${if (skipped > 0) ", $skipped skipped" else ""}")
    println("RESULT: pass - $label")
}

/**
 * The test counts Gradle wrote for these report folders.
 *
 * A folder with no XML in it is read as zero tests, which `report` answers as a failure: a test run that
 * reported nothing is a test run that tested nothing, and it is not a pass.
 */
private fun countReports(vararg dirs: File): Triple<Int, Int, Int> {
    var tests = 0
    var failures = 0
    var skipped = 0
    dirs.forEach { dir ->
        dir.walkTopDown().filter { it.isFile && it.name.endsWith(".xml") }.forEach { file ->
            val text = runCatching { file.readText() }.getOrDefault("")
            tests += intAttr(text, "tests")
            failures += intAttr(text, "failures") + intAttr(text, "errors")
            skipped += intAttr(text, "skipped")
        }
    }
    return Triple(tests, failures, skipped)
}

private fun intAttr(text: String, name: String): Int =
    Regex("""<testsuite[^>]*\b$name="(\d+)""").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0

private fun reportDir(module: String, task: String): File =
    File(buildDir(module), "test-results/$task")


// One Gradle run, the shell command, and the desktop gate.

/**
 * Run Gradle over the Android build, answering with its exit code, or `null` when Gradle could not start.
 *
 * `--tests` filters are handed straight to Gradle, so a test class name Gradle does not accept is Gradle's
 * complaint to read, not this harness's guess about it. The SDK is named in the child's environment because
 * the Android Gradle Plugin wants `ANDROID_HOME`, and a harness started from a shell that has it is not the
 * same as a harness started by a scheduled task, an IDE, or a CI runner that does not.
 */
private fun gradle(vararg tasks: String): Int? {
    val android = androidDir()
    val gradlew = File(android, if (isWindows()) "gradlew.bat" else "gradlew")
    if (!gradlew.exists()) {
        println("no Gradle wrapper in ${android.absolutePath}")
        return null
    }
    val environment = mutableMapOf<String, String>()
    sdkDir()?.let {
        environment["ANDROID_HOME"] = it.absolutePath
        environment["ANDROID_SDK_ROOT"] = it.absolutePath
    }
    // BUILD PERFORMANCE: GRADLE_USER_HOME outside OneDrive (see gradle.properties header).
    val localAppData = System.getenv("LOCALAPPDATA")
    if (localAppData != null && localAppData.isNotBlank()) {
        environment["GRADLE_USER_HOME"] = File(localAppData, "yt-msd-build/gradle-home").absolutePath
    }
    return run(
        listOf(gradlew.absolutePath) + tasks + listOf("--console=plain", "--no-daemon"),
        android,
        30L,
        environment,
    )
}

/** Run one command, print what it said, and answer with its exit code, or `null` when it could not start. */
private fun run(command: List<String>, workingDir: File, minutes: Long): Int? =
    run(command, workingDir, minutes, null)

private fun run(
    command: List<String>,
    workingDir: File,
    minutes: Long,
    environment: Map<String, String>?,
): Int? {
    val output = runAndCapture(command, workingDir, minutes, environment) ?: return null
    output.first.lineSequence().filter { it.isNotBlank() }.forEach { println("  $it") }
    return output.second
}

/** Run one command, and answer with its output and exit code, or `null` when it could not start. */
private fun runAndCapture(
    command: List<String>,
    workingDir: File,
    minutes: Long,
    environment: Map<String, String>? = null,
): Pair<String, Int>? =
    runCatching {
        val builder = ProcessBuilder(command).directory(workingDir).redirectErrorStream(true)
        environment?.forEach { (key, value) -> builder.environment()[key] = value }
        val process = builder.start()
        // Drained on a thread while it runs, and only then waited for. See [sh]: `adb logcat -d` and a long
        // Gradle report both outwrite a pipe, and a harness that waits before it reads deadlocks on them.
        var text = ""
        val reader = Thread { text = String(process.inputStream.readBytes(), Charsets.UTF_8) }
        reader.isDaemon = true
        reader.start()
        reader.join(TimeUnit.MINUTES.toMillis(minutes))
        if (reader.isAlive) {
            process.destroy()
            reader.join(5000)
            println("  ${command.joinToString(" ")} - timed out after $minutes minute(s)")
            return null
        }
        process.waitFor(30, TimeUnit.SECONDS)
        text to process.exitValue()
    }.getOrNull()

/**
 * Run one command with a typed-in answer, and answer with its exit code.
 *
 * `sdkmanager --licenses` and `avdmanager create avd` are interactive batch files: they sit at a prompt, and
 * the harness is not a terminal. The input is written and then closed, which is the "y" a person would type
 * and the Enter that ends it.
 */
private fun runWithInput(
    command: List<String>,
    workingDir: File,
    minutes: Long,
    input: String,
): Int? =
    runCatching {
        val process = ProcessBuilder(command).directory(workingDir).redirectErrorStream(true).start()
        process.outputStream.use { it.write(input.toByteArray()) }
        val text = String(process.inputStream.readBytes(), Charsets.UTF_8)
        text.lineSequence().filter { it.isNotBlank() }.toList().takeLast(20).forEach { println("  $it") }
        if (!process.waitFor(minutes, TimeUnit.MINUTES)) {
            process.destroy()
            println("  ${command.joinToString(" ")} - timed out after $minutes minute(s)")
            return null
        }
        process.exitValue()
    }.getOrNull()

/**
 * A `sdkmanager`/`avdmanager` argument, wrapped in literal quotes.
 *
 * Both tools are `.bat` files, so the harness runs them through `cmd /c`, and `cmd` reads a semicolon as a
 * separator: `system-images;android-35;google_apis;x86_64` reaches the tool as three arguments. The quotes
 * are the only thing between this project and the "Package system-images not found" answer a setup script hit
 * and recorded on 27 Nov 2026.
 */
private fun quoted(argument: String): String = "\"$argument\""

/** A `.bat` from the SDK, run the way a batch file has to be run. */
private fun batch(tool: String, vararg arguments: String): List<String> = listOf("cmd", "/c", tool) + arguments


/**
 * The desktop gate: the eleven probes the desktop suite is made of, run by the runner the suite owns -
 * `python "GUI Test Suite/run_suite.py"` from `GUI Source Code`, which starts all eleven at once and prints
 * one `GATE <probe> exit=<code> checks=<n>` line per probe and a `GATE TOTAL CHECKS = ...` line at the end.
 *
 * The probes are the gate the phone protocol is derived from, so a harness that runs the phone's checks and
 * not them has proved the copy and not the original. `desktop probe_sync.py` runs one probe: the whole gate
 * is 1577 checks (measured 2026-12-08), and a change in one module has one probe that owns it.
 *
 * BUILD PERFORMANCE: one probe per process, eleven processes at once. They touch nothing each other touches -
 * each copies the entry point to a module of its own name (`yt_msd_under_test.py`,
 * `yt_msd_sync_under_test.py`, ...), keeps its fixtures in a folder of its own (`copy/sync_fixture/`, ...),
 * binds loopback sockets on port 0 and stands the registry in with a mock - so the gate takes as long as its
 * slowest probe (measured 2026-11-30: `probe_sync.py` at 28 s) instead of as long as all eleven, which is the
 * several minutes this command used to take. The 2 s settle this function used to sleep between probes - the
 * gap `probe_sync.py`'s `SY-P14` needed while the socket the previous probe opened was being torn down - is
 * gone with the serial loop: nothing is torn down by a probe that ran before, because nothing runs before.
 */
private val gateProbes = listOf(
    "probe_playback.py",
    "probe_sync.py",
    "probe_phone_wire.py",
    "probe_windows.py",
    "probe_shell.py",
    "probe_export.py",
    "probe_trace.py",
    "probe_local_pane.py",
    "check_glyphs.py",
    "probe_tuning_seam.py",
    "probe_artwork.py",
)

private fun desktop(args: Array<String>) {
    val label = "desktop gate"
    val suite = suiteDir()
    if (!File(suite, "GUI Test Suite/run_suite.py").exists()) {
        println("not a yt-msd desktop source root: $suite")
        println("RESULT: fail - $label")
        return
    }
    val python = pythonCommand()
    if (python.isBlank()) {
        println("no python - `python --version` must answer; the desktop gate is python")
        println("RESULT: fail - $label")
        return
    }
    val named = args.filter { it.endsWith(".py") }
    val unknown = named.filter { it !in gateProbes }
    if (unknown.isNotEmpty()) {
        println("no such gate probe: ${unknown.joinToString(", ")}")
        println("the gate is: ${gateProbes.joinToString(", ")}")
        println("RESULT: fail - $label")
        return
    }
    // One run of the runner, the whole gate with it and the named probes alone with it; `--machine` for the
    // lines this prints, so a gate that started eleven processes reports each one the way the serial loop did.
    val command = mutableListOf(python, "GUI Test Suite/run_suite.py", "--machine")
    if (named.isNotEmpty()) command.addAll(listOf("--only") + named)
    println("$label - ${(named.ifEmpty { gateProbes }).size} probe(s) at once, " +
        "python ${versionLine(python, "--version")}")
    // The whole gate on one machine doing other things: the runner caps each probe at 20 minutes, and this
    // waits over that, because a harness that gives up at 25 minutes on a 20-minute cap reports a timeout
    // as a gate that passed nothing.
    val out = runAndCapture(command, suite, 25L)
    if (out == null) {
        println("  the python run could not start")
        println("RESULT: fail - $label")
        return
    }
    out.first.lineSequence().filter { it.isNotBlank() }.forEach { println("  $it") }
    // The runner's own total, and the probe counts summed by hand when a run ended before it printed one.
    val checks = Regex("""GATE TOTAL CHECKS = (\d+)""").find(out.first)?.groupValues?.get(1)?.toIntOrNull()
        ?: checksPassed(out.first)
    if (out.second != 0 || checks == 0) {
        println("$label failed - exit ${out.second}, $checks checks")
        println("RESULT: fail - $label")
        return
    }
    println("$label passed - ${(named.ifEmpty { gateProbes }).size} probe(s), $checks checks")
    println("RESULT: pass - $label")
}


// The doctor line - what is installed, what is runnable, and what a command is going to need.

/** One doctor line: a label padded to a fixed column, then what was found. */
private fun note(label: String, value: String) {
    println("  ${label.padEnd(14)} $value")
}

private fun doctor(only: String?) {
    val label = if (only == "avd") "doctor avd" else "doctor"
    val missing = mutableListOf<String>()
    val sdk = sdkDir()
    note("root", rootDir().absolutePath)
    note("android", androidDir().absolutePath)
    note("suite", suiteDir().absolutePath)
    note(
        "android sdk",
        sdk?.absolutePath ?: "not found - ANDROID_HOME, ANDROID_SDK_ROOT, or sdk.dir in android/local.properties",
    )
    if (sdk == null) missing += "the Android SDK - build_dir_cython/android_setup.ps1 installs it"
    if (only == null) toolchainNotes(missing)
    avdNotes(missing)
    deviceNotes(missing)
    missing.forEach { note("MISSING", it) }
    println(if (missing.isEmpty()) "RESULT: pass - $label" else "RESULT: fail - $label")
}

private fun toolchainNotes(missing: MutableList<String>) {
    note("java", "${System.getProperty("java.version")} in ${System.getProperty("java.home")}")
    note("JAVA_HOME", System.getenv("JAVA_HOME") ?: "not set - the Android tools need it")
    val gradlew = File(androidDir(), if (isWindows()) "gradlew.bat" else "gradlew")
    note("gradle", "wrapper ${gradleWrapperVersion()} at ${gradlew.absolutePath}")
    if (!gradlew.exists()) {
        missing += "the Gradle wrapper - gradle wrapper --gradle-version 8.14.8 in android/"
    }
    val python = pythonCommand()
    note("python", if (python.isBlank()) "not found - the desktop gate is python" else versionLine(python, "--version"))
    if (python.isBlank()) missing += "python on PATH - the desktop gate is python"
    val probes = File(suiteDir(), "GUI Test Suite/probe_sync.py")
    note("gate probes", if (probes.exists()) "${gateProbes.size} in ${File(suiteDir(), "GUI Test Suite").absolutePath}" else "not found")
    if (!probes.exists()) missing += "the gate probes - GUI Source Code/GUI Test Suite"
    note("fixture", phoneFixture().absolutePath)
    if (!phoneFixture().exists()) missing += "the recorded session - ${phoneFixture().absolutePath}"
    val apk = appApk()
    note("debug APK", if (apk.exists()) "${apk.length()} bytes" else "not built - :app:assembleDebug writes it")
}

private fun avdNotes(missing: MutableList<String>) {
    val ini = avdIniFile()
    note("avd", "${avdName()} at ${ini.absolutePath}")
    if (!ini.exists()) {
        missing += "the AVD '${avdName()}' - the harness builds it with `avd`"
        return
    }
    val image = avdSystemImage()
    note("avd image", image?.absolutePath ?: "${avdPackage()} - not installed")
    if (image == null) missing += "the system image '${avdPackage()}' - sdkmanager installs it"
    val emulator = sdkBin("emulator")
    note("emulator", emulator ?: "not installed")
    if (emulator == null) {
        missing += "the emulator - sdkmanager emulator"
    } else {
        val accel = sh(emulator, "-accel-check")
        val line = accel.lines().map { it.trim() }.firstOrNull { it.contains("usable") }
        note(
            "accelerator",
            if (line != null && !line.contains("not")) "usable - $line"
            else "not usable - ${accel.lines().filter { it.isNotBlank() }.joinToString(" / ")}",
        )
    }
    note(
        "sdk packages",
        "platforms " + sdkPackages("platforms").joinToString(", ").ifBlank { "none" } +
            " - build-tools " + sdkPackages("build-tools").joinToString(", ").ifBlank { "none" },
    )
}

private fun deviceNotes(missing: MutableList<String>) {
    val adb = sdkBin("adb")
    note("adb", adb ?: "not installed")
    if (adb == null) missing += "platform-tools (adb) - sdkmanager platform-tools"
    note("devices", adbDevices().joinToString(", ").ifBlank { "none attached" })
    val config = EmulatorConfig()
    note(
        "record",
        config.recordFile.absolutePath +
            (if (config.recordFile.exists()) "" else " - no emulator started by the harness"),
    )
    EmulatorState(JsonObject.read(config.recordFile), config).note()
}

/** The Gradle the wrapper names, read out of the wrapper's own properties file. */
private fun gradleWrapperVersion(): String =
    runCatching {
        File(androidDir(), "gradle/wrapper/gradle-wrapper.properties")
            .readLines()
            .firstOrNull { it.startsWith("distributionUrl") }
            ?.substringAfter("=")
            ?.substringAfterLast('/')
            ?.substringBefore("-bin.zip")
            ?.substringBefore("-all.zip")
            ?: "unknown"
    }.getOrDefault("unknown") ?: "unknown"

// The AVD, the emulator, and the app on a device.

/**
 * Build this project's AVD: the packages it needs, then the AVD itself.
 *
 * The AVD is named, the image is named, and the device profile is named, all of them this project's own
 * (`avd.ps1` built `ytmsd_mvp` from `system-images;android-35;google_apis;x86_64` as `pixel_6`, and
 * `Emulator.kt` answers only to that name). An AVD a person made by hand in Device Manager is a different
 * machine with a different screen, and a run on it proves a phone this project does not have.
 */
private fun avd() {
    val label = "avd ${avdName()}"
    val sdk = sdkDir()
    if (sdk == null) {
        println("no Android SDK - ANDROID_HOME, ANDROID_SDK_ROOT, or sdk.dir in android/local.properties")
        println("RESULT: fail - $label")
        return
    }
    val avdmanager = sdkBin("avdmanager")
    if (avdmanager == null) {
        println("no avdmanager under $sdk - sdkmanager \"cmdline-tools;latest\" installs it")
        println("RESULT: fail - $label")
        return
    }
    val sdkmanager = sdkBin("sdkmanager")
    val required = listOf("platform-tools", "emulator", avdPackage())
    val absent = required.filterNot { sdkPackageInstalled(sdk, it) }
    if (absent.isNotEmpty()) {
        if (sdkmanager == null) {
            println("no sdkmanager under $sdk - cannot install ${absent.joinToString(", ")}")
            println("RESULT: fail - $label")
            return
        }
        println("installing ${absent.joinToString(", ")} into $sdk - the system image is the big download")
        val licensed = runWithInput(
            batch(sdkmanager, "--licenses", "--sdk_root=${sdk.absolutePath}"),
            sdk,
            15L,
            "y\n".repeat(80),
        )
        if (licensed == null) {
            println("sdkmanager --licenses - could not start")
            println("RESULT: fail - $label")
            return
        }
        val installed = runWithInput(
            batch(sdkmanager, *absent.map { quoted(it) }.toTypedArray(), "--sdk_root=${sdk.absolutePath}"),
            sdk,
            60L,
            "y\n".repeat(20),
        )
        if (installed == null || installed != 0) {
            println("sdkmanager - exit ${installed ?: "could not start"}")
            println("RESULT: fail - $label")
            return
        }
    }
    val ini = avdIniFile()
    val create = batch(
        avdmanager,
        "create", "avd",
        "-n", avdName(),
        "-k", quoted(avdPackage()),
        "-d", avdDevice(),
        "--force",
    )
    if (ini.exists()) {
        println("avd '${avdName()}' already exists at ${ini.absolutePath}")
        println("  to build it again: ${create.joinToString(" ")}")
        avdNotes(mutableListOf())
        println("RESULT: pass - $label")
        return
    }
    val built = runWithInput(create, sdk, 10L, "no\n")
    if (built == null || built != 0) {
        println("avdmanager create avd - exit ${built ?: "could not start"}")
        println("RESULT: fail - $label")
        return
    }
    if (!ini.exists()) {
        println("avdmanager answered 0 and left no ${ini.absolutePath}")
        println("RESULT: fail - $label")
        return
    }
    println("avd '${avdName()}' built from ${avdPackage()} as ${avdDevice()} at ${ini.absolutePath}")
    println("  start it with `emulator` - a first boot cold boots and is slow, the next ones fast boot")
    println("RESULT: pass - $label")
}

/** Is this `sdkmanager` package name installed under this SDK, as the folder it unpacks to. */
private fun sdkPackageInstalled(sdk: File, spec: String): Boolean {
    val parts = spec.split(";")
    return when (parts.first()) {
        "platform-tools" -> File(sdk, "platform-tools").isDirectory
        "emulator" -> File(sdk, "emulator").isDirectory
        "cmdline-tools" -> File(sdk, "cmdline-tools").isDirectory
        "platforms" -> File(sdk, "platforms/${parts.getOrNull(1).orEmpty()}").isDirectory
        "build-tools" -> File(sdk, "build-tools/${parts.getOrNull(1).orEmpty()}").isDirectory
        "system-images" -> File(sdk, "system-images/" + parts.drop(1).joinToString("/")).isDirectory
        else -> false
    }
}

/**
 * The `N` in the `N / N checks passed` line a gate probe ends with, from the last one printed.
 *
 * `check_glyphs.py` names what it counted in that line - `14 / 14 glyph checks passed` - so the word between
 * the number and `checks` is part of the voice, not something to assume away. A probe read as zero checks is a
 * probe whose work this harness did not see, and the total it reports is a total short of that work.
 */
private fun checksPassed(text: String): Int =
    text.lineSequence().mapNotNull { line ->
        Regex("""(\d+)\s*/\s*(\d+)\s+(?:\w+\s+)*checks passed""").find(line)?.groupValues?.get(1)?.toIntOrNull()
    }.lastOrNull() ?: 0

/** `emulator` starts the AVD and waits for a device, `emulator stop` puts it down, `emulator status` reads it. */
private fun emulator(args: Array<String>) {
    val config = EmulatorConfig()
    val state = EmulatorState(JsonObject.read(config.recordFile), config)
    val verb = args.getOrNull(1) ?: "start"
    val report = when (verb) {
        "stop" -> state.stop()
        "status" -> state.status()
        "start" -> state.start()
        else -> null
    }
    if (report == null) {
        println("no such emulator command: ${args.drop(1).joinToString(" ")} - start, stop, status")
        println("RESULT: fail - emulator $verb")
        return
    }
    report.entries().forEach { (key, value) -> println("  $key - $value") }
    val how = report.string("state") ?: if (adbDevices().isNotEmpty()) "running" else "no device attached"
    println("RESULT: ${if (emulatorDidIt(verb, how)) "pass" else "fail"} - emulator $verb - $how")
}

/**
 * The rule the two commands that change the emulator answer by.
 *
 * `start` is not done when the process exists; it is done when a device answers on `adb`, which is the
 * difference between "the emulator window opened" and "there is a phone to test on". `stop` is not done when
 * the kill command returned; it is done when the device is gone.
 */
private fun emulatorDidIt(verb: String, how: String): Boolean = when (verb) {
    "start" -> how == "ready" || how == "already running"
    "stop" -> how == "stopped"
    else -> true
}

/**
 * Launch the phone app on the device for a scratch probe.
 *
 * This is the manual pass the voice note records - the app installed, its window opened, its own log lines
 * read back - in one command, because the pass is the same four `adb` calls every time and the last of them
 * is the only evidence.
 */
private fun phoneScratch() {
    val label = "phone scratch probe"
    val adb = sdkBin("adb")
    if (adb == null) {
        println("no adb under the Android SDK - sdkmanager platform-tools installs it")
        println("RESULT: fail - $label")
        return
    }
    val devices = adbDevices()
    if (devices.isEmpty()) {
        println("no device on adb - `emulator` starts one, `emulator status` says what is attached")
        println("RESULT: fail - $label")
        return
    }
    val device = devices.first()
    println(
        "device $device" +
            if (devices.size > 1) " - ${devices.joinToString(", ")} attached, the probe names the first" else "",
    )
    val apk = appApk()
    if (!apk.exists()) {
        println("no debug APK at ${apk.absolutePath} - `:app:assembleDebug` writes it")
        println("RESULT: fail - $label")
        return
    }
    println("apk ${apk.absolutePath} - ${apk.length()} bytes")
    val installed = run(listOf(adb, "-s", device, "install", "-r", "-t", apk.absolutePath), rootDir(), 5L)
    // The buffer is cleared before the window is opened, so what comes back after it is this launch's, and
    // not the history of every launch this emulator has made since it booted.
    sh(adb, "-s", device, "logcat", "-c")
    val started = run(
        listOf(adb, "-s", device, "shell", "am", "start", "-W", "-n", "$PHONE_PACKAGE/$PHONE_ACTIVITY"),
        rootDir(),
        3L,
    )
    val pid = sh(adb, "-s", device, "shell", "pidof", PHONE_PACKAGE)
        .lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    println("app ${if (pid.isBlank()) "is not running" else "running as pid $pid"}")
    val filters = listOf("$PHONE_LOG_TAG:V", "ActivityTaskManager:V")
    println("logcat -s ${filters.joinToString(" ")}")
    val dump = sh(adb, "-s", device, "logcat", "-d", "-v", "brief", "-s", *filters.toTypedArray()).lines()
    val own = dump.filter { it.contains("/$PHONE_LOG_TAG") }
    val window = dump.filter { it.contains("START ") || it.contains("Displayed ") }
    println("  the app's own $PHONE_LOG_TAG lines - ${own.size}")
    own.takeLast(8).forEach { println("  $it") }
    if (own.isEmpty()) {
        println("  no $PHONE_LOG_TAG line this launch - the app writes its own tag on a pairing, a play, a volume move")
    }
    window.takeLast(4).forEach { println("  $it") }
    val ok = installed == 0 && started == 0 && pid.isNotBlank() && window.isNotEmpty()
    println("RESULT: ${if (ok) "pass" else "fail"} - $label")
}

/**
 * Put the app on every device that is attached, all at once.
 *
 * `phone-scratch` names one device - the first `adb` lists - because a scratch probe reads one window. A
 * phone plugged in beside a running emulator is the second device, and the third, and the fourth, and the
 * same build has to be in front of both hands. `adb` takes one device per command line (`-s <serial>`), so
 * one install per device is what "at once" is made of: a phone whose pairing prompt nobody has tapped is
 * not a reason for the emulator's install to wait, and a device that answers late does not hold back the
 * report of the ones that answered.
 *
 * The APK is built first, because "push the app" is a sentence about the code that is on disk now, and a
 * push that installed the last APK that happened to be built answers with a green line about a build the
 * phone never got. `--no-build` is the short way, for a tree built a moment ago.
 */
private fun push(args: Array<String>) {
    val label = "push"
    val adb = sdkBin("adb")
    if (adb == null) {
        println("no adb under the Android SDK - sdkmanager platform-tools installs it")
        println("RESULT: fail - $label")
        return
    }
    val devices = adbDevices().sorted()
    // A device that is attached and not answering is a device a person has to answer on. A phone shows as
    // `unauthorized` until "Allow USB debugging" is tapped on its own screen, and a push that named only
    // the devices it installed on reads as a push that installed on all of them.
    val silent = adbLines()
        .map { it.substringBefore("\t").trim() to it.substringAfter("\t", "no state").trim() }
        .filter { it.first.isNotBlank() && it.second != "device" }
    if (devices.isEmpty()) {
        silent.forEach { (serial, state) -> println("device $serial - $state") }
        println("no device answering on adb - `emulator` starts one, and a phone needs USB debugging accepted on its screen")
        println("RESULT: fail - $label")
        return
    }
    val built = if ("--no-build" in args) 0 else gradle(":app:assembleDebug")
    if (built != 0) {
        println("the debug APK was not built - exit ${built ?: "the Android build is not runnable"}")
        println("RESULT: fail - $label")
        return
    }
    val apk = appApk()
    if (!apk.exists()) {
        println("no debug APK at ${apk.absolutePath}")
        println("RESULT: fail - $label")
        return
    }
    val openWindow = "start" in args
    println(
        "apk ${apk.absolutePath} - ${apk.length()} bytes - ${devices.size} device(s) at once" +
            if (openWindow) ", the window opened on each" else "",
    )
    silent.forEach { (serial, state) -> println("device $serial - $state - installed on nothing") }
    val runs = ConcurrentHashMap<String, DeviceRun>()
    devices.map { device ->
        Thread {
            val run = DeviceRun()
            runs[device] = run
            val installed = installOn(adb, device, apk)
            run.ok = installed.first
            run.note = installed.second
            if (openWindow && installed.first) {
                val window = openWindowOn(adb, device)
                run.ok = window.first
                run.note = "${installed.second}, ${window.second}"
            }
        }.apply { isDaemon = true; start() }
    }.forEach { it.join(TimeUnit.MINUTES.toMillis(10)) }
    var failed = 0
    devices.forEach { device ->
        val run = runs[device] ?: DeviceRun().apply {
            ok = false
            note = "no answer - the install thread had not finished in 10 minute(s)"
        }
        if (!run.ok) failed++
        println("device $device - ${run.note}")
    }
    println(
        "RESULT: ${if (failed == 0) "pass" else "fail"} - $label - ${devices.size} device(s)" +
            if (failed > 0) ", $failed failed" else "",
    )
}

/** One device's push, written by that device's own thread and read after the threads are joined. */
private class DeviceRun(var ok: Boolean = false, var note: String = "")

/**
 * Install the debug APK on one device: `adb install -r -t`, the reinstall that keeps the app's own data.
 *
 * A phone that already has this app from somewhere else - the Play Store, a build signed with another key -
 * answers `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, and the answer to that is an uninstall first. This harness
 * prints that command and does not run it: `adb uninstall mkd.ytmsd.phone` takes the app's data with it,
 * which on this app is the saved hosts and the chain it paired with. Taking a phone's pairing down is a
 * person's decision, and not a side effect of a push.
 */
private fun installOn(adb: String, device: String, apk: File): Pair<Boolean, String> {
    val out = runAndCapture(listOf(adb, "-s", device, "install", "-r", "-t", apk.absolutePath), rootDir(), 5L)
        ?: return false to "adb install -r -t - the command could not start"
    val said = out.first.lines().map { it.trim() }.filter { it.isNotBlank() }
    if (out.second == 0) return true to "installed"
    val line = said.firstOrNull { "INSTALL_FAILED" in it } ?: said.lastOrNull() ?: "adb install -r -t exited ${out.second}"
    val over = "INSTALL_FAILED_UPDATE_INCOMPATIBLE" in line || "signatures do not match" in line
    return false to line +
        if (over) " - adb -s $device uninstall $PHONE_PACKAGE clears it, with the phone's saved hosts" else ""
}

/** Open the phone window on one device, and answer with the pid `pidof` gives back. */
private fun openWindowOn(adb: String, device: String): Pair<Boolean, String> {
    val started = runAndCapture(
        listOf(adb, "-s", device, "shell", "am", "start", "-W", "-n", "$PHONE_PACKAGE/$PHONE_ACTIVITY"),
        rootDir(),
        3L,
    ) ?: return false to "am start - the command could not start"
    val pid = sh(adb, "-s", device, "shell", "pidof", PHONE_PACKAGE)
        .lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    val status = started.first.lines().map { it.trim() }.firstOrNull { it.startsWith("Status:") } ?: "Status unread"
    return (started.second == 0 && pid.isNotBlank()) to
        (if (pid.isNotBlank()) "window opened as pid $pid" else "window did not open - $status")
}

