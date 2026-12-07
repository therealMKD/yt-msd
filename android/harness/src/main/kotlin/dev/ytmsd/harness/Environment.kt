// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd desktop system (dev.ytmsd.desktop).
//
// Where this project's toolchain lives, read off the machine that is running the harness.
//
// The commands in `Main.kt` and the emulator in `Emulator.kt` both need the same facts - the repo root, the
// Android SDK, the AVD this project owns, the python the desktop gate runs on, one way to run a program and
// read what it said. They are here, `internal` and not `private`, because `private` in Kotlin is file-wide:
// a helper written `private` in `Main.kt` is invisible to `Emulator.kt`, which is how the rebuilt harness
// lost its emulator half.
//
// Nothing in this file invents a path. Every fact is read from an environment variable, from
// `android/local.properties`, or from a file that exists; when a fact is not there the answer is `null` and
// the command that needed it says so, which is the voice the harness keeps everywhere else.
package dev.ytmsd.harness

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The repository root: the folder with `android/settings.gradle.kts` and `GUI Source Code` in it.
 *
 * The harness is run from `android/harness` (Gradle's `run` task works in the project dir), so the root is
 * found by walking up from the working directory and not by counting `../` - a build file that guesses the
 * depth of the module it sits in breaks the first time the module moves. `-Dytmsd.repo=<path>` names the
 * root outright on a machine that keeps the pieces further apart.
 */
internal fun rootDir(): File {
    val named = System.getProperty("ytmsd.repo")?.takeIf { it.isNotBlank() }
    if (named != null) return File(named).absoluteFile
    var dir: File? = File(System.getProperty("user.dir")).absoluteFile
    while (dir != null) {
        if (File(dir, "android/settings.gradle.kts").exists() && File(dir, "GUI Source Code").isDirectory) {
            return dir
        }
        dir = dir.parentFile
    }
    return File(System.getProperty("user.dir")).absoluteFile
}

/** The Gradle build the phone client lives in. */
internal fun androidDir(): File = File(rootDir(), "android")

/** `GUI Source Code` - the desktop suite the phone protocol is derived from. */
internal fun suiteDir(): File = File(rootDir(), "GUI Source Code")

/** The recorded Python session every Kotlin check is measured against. */
internal fun phoneFixture(): File =
    File(suiteDir(), "GUI Test Suite/fixtures/protocol/phone_session.json")

/** The debug APK `phone-scratch` installs, when it has been built. */
internal fun appApk(): File = File(buildDir("app"), "outputs/apk/debug/app-debug.apk")

/**
 * The external build directory for a module. Build output is redirected outside OneDrive
 * (see app/build.gradle.kts) to %LOCALAPPDATA%\yt-msd-build\{module}. The harness reads
 * test results, APKs, and class files from here — not from the in-tree build/ directory.
 *
 * On a non-Windows machine (CI, a Linux dev box), the redirect in build.gradle.kts uses
 * LOCALAPPDATA which does not exist; Gradle will use the default in-tree build/ directory.
 * In that case, buildDir() falls back to the in-tree path.
 */
internal fun buildDir(module: String): File {
    val localAppData = System.getenv("LOCALAPPDATA")
    if (localAppData != null && localAppData.isNotBlank()) {
        val external = File(localAppData, "yt-msd-build/$module")
        if (external.exists()) return external
    }
    // Fallback: the in-tree build directory (Linux/CI, or first build before LOCALAPPDATA dir exists)
    return File(File(androidDir(), module), "build")
}

/** The app the harness launches on a device, and the window inside it. */
internal const val PHONE_PACKAGE = "mkd.ytmsd.phone"
internal const val PHONE_ACTIVITY = "mkd.ytmsd.phone.MainActivity"

/** The tag the app logs under - `SyncViewModel` and `MainActivity` log to `ytmsd`. */
internal const val PHONE_LOG_TAG = "ytmsd"

internal fun isWindows(): Boolean = System.getProperty("os.name").lowercase().contains("windows")

/**
 * The Android SDK, from `ANDROID_HOME` (what `avd.ps1` and the VS Code tasks set), from
 * `android/local.properties` (what Android Studio writes), or from the default Windows install folder.
 */
internal fun sdkDir(): File? {
    System.getenv("ANDROID_HOME")?.takeIf { it.isNotBlank() }?.let { return File(it).absoluteFile }
    System.getenv("ANDROID_SDK_ROOT")?.takeIf { it.isNotBlank() }?.let { return File(it).absoluteFile }
    localPropertiesSdkDir()?.let { return it }
    val local = System.getenv("LOCALAPPDATA") ?: return null
    return File(File(local, "Android"), "Sdk").takeIf { it.isDirectory }
}

/** `sdk.dir=` out of `android/local.properties`, with the properties escaping (`\:` and `\\`) undone. */
private fun localPropertiesSdkDir(): File? =
    runCatching {
        val line = File(androidDir(), "local.properties").readLines()
            .firstOrNull { it.trim().startsWith("sdk.dir") }
            ?.substringAfter("=")
            ?.replace("\\\\", "\\")
            ?.replace("\\:", ":")
            ?.replace("\\=", "=")
            ?.trim()
            ?.removeSurrounding("\"")
            .takeIf { !it.isNullOrBlank() }
            ?: return null
        File(line).takeIf { it.isDirectory }
    }.getOrNull()

/**
 * One SDK tool, by the short name a command uses: `adb`, `emulator`, `sdkmanager`, `avdmanager`.
 *
 * `null` when the tool is not installed. A command that cannot find its tool says so in its own voice
 * instead of running the name off `PATH` and reading whatever answered.
 */
internal fun sdkBin(name: String): String? {
    val sdk = sdkDir() ?: return null
    val suffix = if (isWindows()) ".exe" else ""
    val batch = if (isWindows()) ".bat" else ""
    val candidates = when (name) {
        "adb" -> listOf(File(File(sdk, "platform-tools"), "adb$suffix"))
        "emulator" -> listOf(File(File(sdk, "emulator"), "emulator$suffix"))
        "sdkmanager" -> listOf(File(File(sdk, "cmdline-tools/latest/bin"), "sdkmanager$batch"))
        "avdmanager" -> listOf(File(File(sdk, "cmdline-tools/latest/bin"), "avdmanager$batch"))
        else -> emptyList()
    }
    return candidates.firstOrNull { it.exists() }?.absolutePath
        ?: runCatching {
            // An SDK installed by a package manager keeps its tools on PATH and nowhere near the folder
            // this project's own install lives in; `where`/`which` is the honest last look.
            val finder = if (isWindows()) listOf("where", name) else listOf("which", name)
            sh(*finder.toTypedArray()).lines().firstOrNull { it.isNotBlank() }?.trim()
        }.getOrNull()
}

/**
 * The AVD this project owns.
 *
 * The emulator answers only to this name, so a harness run cannot reach a device belonging to something
 * else. `YTMSD_AVD` moves it on a machine that keeps more than one; `avd.ps1` and the VS Code tasks use the
 * same name for the same reason.
 */
internal fun avdName(): String = System.getenv("YTMSD_AVD")?.takeIf { it.isNotBlank() } ?: "ytmsd_mvp"

/** The system image the AVD is built from, in the `sdkmanager` spelling of it. */
internal fun avdPackage(): String =
    System.getenv("YTMSD_AVD_PACKAGE")?.takeIf { it.isNotBlank() } ?: "system-images;android-35;google_apis;x86_64"

/** The device profile the AVD is shaped as. */
internal fun avdDevice(): String = System.getenv("YTMSD_AVD_DEVICE")?.takeIf { it.isNotBlank() } ?: "pixel_6"

/** The API level named in [avdPackage] - `system-images;android-35;...` is API 35. */
internal fun avdApiLevel(): String =
    avdPackage().split(";").getOrNull(1)?.removePrefix("android-") ?: "35"

/** Where the AVD records live: `ANDROID_AVD_HOME`, or the `~/.android/avd` the emulator defaults to. */
internal fun avdHome(): File =
    File(
        System.getenv("ANDROID_AVD_HOME")?.takeIf { it.isNotBlank() }
            ?: File(File(System.getProperty("user.home"), ".android"), "avd").absolutePath
    ).absoluteFile

/** The `.ini` that says an AVD of this name exists. */
internal fun avdIniFile(): File = File(avdHome(), "${avdName()}.ini")

/** The `config.ini` inside the AVD folder the `.ini` points at. */
internal fun avdConfigFile(): File? {
    val pointer = runCatching { avdIniFile().readLines().firstOrNull { it.startsWith("path=") }?.substringAfter("=") }
        .getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?.let { File(it).absoluteFile }
    val folder = pointer ?: File(avdHome(), "${avdName()}.avd")
    return File(folder, "config.ini").takeIf { it.exists() }
}

/**
 * The system image folder named by the AVD's own `image.sysdir.1`, when the image is on disk.
 *
 * An AVD whose image is missing boots as "the emulator process has crashed" with no sentence saying the
 * image is not installed, so this is worth a line in `doctor`.
 */
internal fun avdSystemImage(): File? {
    val sysdir = avdConfigFile()?.let { config ->
        runCatching {
            config.readLines().firstOrNull { it.startsWith("image.sysdir.1") }?.substringAfter("=")?.trim()
        }.getOrNull()
    } ?: return null
    val sdk = sdkDir() ?: return null
    return File(sdk, sysdir).takeIf { it.isDirectory }
}

/** Every folder under one SDK subfolder, as names - what `doctor` reports for `platforms` and friends. */
internal fun sdkPackages(subfolder: String): List<String> {
    val sdk = sdkDir() ?: return emptyList()
    return runCatching {
        File(sdk, subfolder).listFiles()?.filter { it.isDirectory }?.map { it.name }?.sorted() ?: emptyList()
    }.getOrDefault(emptyList())
}

/** The devices `adb` says are attached and answering. */
internal fun adbDevices(): List<String> =
    adbLines().filter { "\tdevice" in it || it.endsWith(" device") }.map { it.substringBefore("\t").trim() }

/** Every line `adb devices` printed after its header. */
internal fun adbLines(): List<String> =
    sh(adbBin(), "devices").lines().drop(1).filter { it.isNotBlank() && !it.startsWith("*") }

/** `adb`, found in the SDK or off PATH, and a name that at least reads as a tool when it is not there. */
internal fun adbBin(): String = sdkBin("adb") ?: "adb"

/**
 * Run one program, read everything it said, and answer with the text. Empty text when it could not start.
 *
 * stdout and stderr are merged on purpose: the Android tools write their complaints to stderr, and a
 * harness that reads only stdout reports a silent success where a tool said "Package not found".
 *
 * The reading runs on its own thread and the waiting runs after it, in that order. `waitFor` first and the
 * pipe drained after is a deadlock the moment a tool prints more than the OS pipe buffer holds - measured on
 * 2026-11-28 with `adb logcat -d -v brief -s ytmsd:V ActivityTaskManager:V`, which answers in 80 ms with a
 * console on its stdout and never exits with a pipe on its stdout while its parent waits: the child blocks
 * writing, the parent blocks waiting for the child, and only a harness that reads while it waits comes back.
 * The timeout is the thread's, so a tool that never closes its output is given up on and named.
 */
internal fun sh(vararg command: String): String = readProcess(command.toList(), 3L)

/** Run one program with its output drained on a thread, and answer with everything it said. */
internal fun readProcess(command: List<String>, minutes: Long): String =
    runCatching {
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        var text = ""
        val reader = Thread { text = String(process.inputStream.readBytes(), Charsets.UTF_8) }
        reader.isDaemon = true
        reader.start()
        reader.join(TimeUnit.MINUTES.toMillis(minutes))
        if (reader.isAlive) {
            process.destroy()
            reader.join(5000)
            return@runCatching "${command.joinToString(" ")} - timed out after $minutes minute(s)"
        }
        process.waitFor(30, TimeUnit.SECONDS)
        text
    }.getOrDefault("")

/** Run one program quietly - no output printed, only "did it work". */
internal fun shQuiet(vararg command: String): Boolean =
    runCatching {
        val process = ProcessBuilder(command.toList()).redirectErrorStream(true).start()
        process.inputStream.readBytes()
        process.waitFor(3, TimeUnit.MINUTES) && process.exitValue() == 0
    }.getOrDefault(false)

/**
 * One PowerShell line, for the two things only the OS can answer: is this pid alive, and what command line
 * is this process running.
 *
 * Only single quotes in the line, and the output drained by [readProcess]: see [emulatorPids] for what a
 * double quote does to a `-Command` string arriving from a JVM.
 */
internal fun powershell(command: String): String =
    readProcess(listOf("powershell", "-NoProfile", "-NonInteractive", "-Command", command), 1L)

/**
 * The python to run the desktop gate with, as a command name, when one answers.
 *
 * `null` means there is no python on PATH; the gate is python, and the command that needs it says so.
 */
internal fun pythonCommand(): String {
    for (candidate in listOf("python", "py", "python3")) {
        if (sh(candidate, "--version").contains("Python")) return candidate
    }
    return ""
}

/** The version string a program reports, from the first line that carries one. */
internal fun versionLine(vararg command: String): String =
    sh(*command).lines().firstOrNull { it.isNotBlank() }?.trim() ?: "not answering"
