// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd desktop system (dev.ytmsd.desktop).
//
// The Android emulator, as the harness knows it.
//
// Testing the phone app needs a phone, and a phone is an emulator, and an emulator is a machine with a life of
// its own: it is asked to boot, its boot is a log to read, it is asked to stop, and it refuses - because the
// AVD has an emulator process attached to it that a harness cannot kill. That is all in one place here, so the
// commands that use it - `emulator`, `emulator stop`, `emulator status`, and the gates that need a phone - ask
// one question and get an answer.
//
// The AVD and its system image are this project's own, built by `avd.ps1`; the emulator answers only to that
// name, so the harness cannot reach a device belonging to something else.
// NOTE ON PROVENANCE: this file was written on 2026-11-28. The harness folder it belongs to was lost from
// disk that day - untracked in git, with no copy to restore - so what is here is written again from the work
// the original did, not recovered. The missing half - launching it, telling whether it is alive, finding its
// pid, putting it down, and the record file that carries the pid across harness runs - is written below, and
// the run that measured this file is the 28 November section of
// `docs/voice-2026-11-26-android-client.md`.

package dev.ytmsd.harness

import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Where to find an emulator, and what to do with it. */
class EmulatorConfig(
    val sdkRoot: String? = sdkDir()?.absolutePath,
    val avd: String = avdName(),
    val headless: Boolean = System.getenv("YTMSD_EMULATOR_HEADLESS")?.toBoolean() ?: true,
    val logDir: String = File(File(rootDir(), "build"), "emulator").absolutePath,
    val recordFile: File = File(File(rootDir(), "build"), "emulator.json"),
    val timeoutMinutes: Int = System.getenv("YTMSD_EMULATOR_BOOT_MINUTES")?.toIntOrNull() ?: 10,
)

/**
 * The state of one AVD, read from the harness record the phone build wrote when it launched the emulator.
 *
 * `use` of this stops the emulator when the block ends, which is what a gate that started an emulator owes it.
 */
class EmulatorState(
    private val record: JsonObject?,
    private val config: EmulatorConfig = EmulatorConfig(),
) : AutoCloseable {

    private val avd = config.avd

    /** Whether this harness run is the one that started the emulator - what `close` owes it for. */
    private var launchedByUs = false

    /** Bring the emulator up, waiting for a device to appear on `adb`. */
    fun start(): JsonObject {
        val already = if (emulatorAlive()) {
            mapOf("state" to "already running", "note" to "a device is attached on adb")
        } else {
            launchedByUs = true
            val launched = launch(config)
            val deadline = System.currentTimeMillis() + config.timeoutMinutes * 60_000L
            var state = "not started"
            var device = "none"
            while (System.currentTimeMillis() < deadline) {
                Thread.sleep(5000)
                device = adbDevices().joinToString(", ").ifBlank { "none" }
                if (device != "none") {
                    state = "ready"
                    break
                }
            }
            mapOf(
                "state" to state,
                "device" to device,
                "process" to (emulatorPid() ?: "not recorded"),
                "log" to launched.logFile.absolutePath,
            )
        }
        println(
            "emulator '${config.avd}' ${already["state"]}" +
                (already["device"]?.let { " - $it" } ?: ""),
        )
        println("  (a first emulator boot pulls the images and cold boots, which is slow; the next ones fast boot)")
        note()
        return JsonObject(already)
    }

    /** Put the emulator down. */
    fun stop(): JsonObject {
        val process = emulatorPid()
        val killed = process?.let { killEmulatorProcesses(it) } ?: 0
        val state = if (emulatorAlive()) {
            "still running"
        } else {
            if (config.recordFile.exists()) {
                config.recordFile.delete()
            }
            "stopped"
        }
        println("emulator '${config.avd}' $state" + if (killed > 0) " ($killed process(es) killed)" else "")
        note()
        return JsonObject(mapOf("state" to state, "killed" to killed.toString(), "pid" to (process ?: "none")))
    }

    /** Report the emulator's state. */
    fun status(): JsonObject = JsonObject(
        mapOf(
            "avd" to config.avd,
            "headless" to config.headless.toString(),
            "record" to config.recordFile.absolutePath,
            "recorded" to (record != null).toString(),
            "recordedPid" to (record?.string("pid") ?: "none"),
            "process" to (emulatorPid() ?: "not running"),
            "devices" to adbDevices().joinToString(", ").ifBlank { "none" },
        ),
    )

    /** The line a harness run leaves in the doctor, about the machine it used. */
    fun note() {
        val pid = emulatorPid()
        val devices = adbDevices()
        val how = when {
            pid != null -> "running (pid $pid)"
            devices.isNotEmpty() -> "running (device ${devices.joinToString(", ")} on adb, started outside the harness)"
            else -> "not running"
        }
        println("  emulator ${config.avd}: $how - ${config.recordFile.absolutePath}")
    }

    /**
     * Put the emulator down when this harness run is the one that started it.
     *
     * A gate that found the emulator already running started nothing, and owes nothing: stopping a device a
     * person launched by hand, in the middle of their own session, is the harness reaching past its work.
     */
    override fun close() {
        if (launchedByUs) {
            stop()
        }
    }
}

/** Where an emulator was launched, and where its log is. */
private class Launch(val logFile: File)

/**
 * Start the emulator detached, and record its pid.
 *
 * The emulator is launched from a process the harness does not wait for and does not own: the harness command
 * answers in seconds, the emulator boots for a minute, and the process outlives the JVM that started it. That
 * is why the pid is written to [EmulatorConfig.recordFile] the moment it is known - a harness run that cannot
 * find its own emulator process cannot put it down, and an AVD with an emulator process attached to it refuses
 * to be started again.
 *
 * `-show-kernel` is in the windowed run because an AVD boots in seconds and dies with no sentence; with
 * `-no-window` there is no window to read, so the log file is the same witness.
 */
private fun launch(config: EmulatorConfig): Launch {
    val emulator = sdkBin("emulator") ?: "emulator"
    val command = mutableListOf(emulator, "-avd", config.avd, "-verbose")
    if (config.headless) {
        command += listOf("-no-window", "-no-audio", "-no-boot-anim", "-gpu", "swiftshader_indirect")
    } else {
        command += "-show-kernel"
    }
    val logs = File(config.logDir).apply { mkdirs() }
    val stamp = LocalDateTime.now().format(STAMP)
    val logFile = File(logs, "emulator-$stamp.log")
    val process = ProcessBuilder(command)
        .directory(logs)
        .redirectErrorStream(true)
        .redirectOutput(logFile)
        .start()
    writeRecord(
        config.recordFile,
        mapOf(
            "avd" to config.avd,
            "pid" to process.pid().toString(),
            "log" to logFile.absolutePath,
            "started" to stamp,
            "headless" to config.headless.toString(),
            "command" to command.joinToString(" "),
        ),
    )
    return Launch(logFile)
}

/** A device attached and answering on `adb` is an emulator that is alive. */
private fun emulatorAlive(): Boolean = adbDevices().isNotEmpty()

/**
 * The emulator's process id, as the machine knows it.
 *
 * First the harness record, when that pid is still a live process; then the process list, for an emulator
 * started by `avd.ps1`, a VS Code task, or a person at a terminal - an emulator the harness has no record of
 * is still the emulator of this AVD, and `stop` has to be able to reach it.
 */
private fun emulatorPid(): String? {
    val recorded = JsonObject.read(EmulatorConfig().recordFile)?.string("pid")
        ?.toLongOrNull()
        ?.takeIf { processAlive(it) }
        ?.toString()
    return recorded ?: emulatorPids().firstOrNull()
}

/** Every `emulator` process whose own command line names this AVD. */
private fun emulatorPids(): List<String> =
    if (isWindows()) {
        // Only single quotes in this line. A double quote inside a `-Command` string arriving from a JVM is
        // eaten by the command-line parser, and what is left is not a line PowerShell can read.
        powershell(
            "Get-CimInstance Win32_Process | Where-Object { \$_.Name -eq 'emulator.exe' " +
                "-and \$_.CommandLine -like '*-avd*' -and \$_.CommandLine -like '*${avdName()}*' } " +
                "| ForEach-Object { \$_.ProcessId }",
        ).lines().mapNotNull { it.trim().toLongOrNull() }.map { it.toString() }
    } else {
        sh("pgrep", "-f", "avd ${avdName()}").lines().mapNotNull { it.trim().toLongOrNull() }.map { it.toString() }
    }

/**
 * Put the emulator down: the recorded pid first, then every emulator process that names this AVD.
 *
 * `/T` takes the qemu children with the launcher. The settle at the end is the seconds `adb` needs to drop
 * the device: `stop` answers "stopped" or "still running" off `adb`, and a report read before the device is
 * gone is a report about a device that is not there.
 */
private fun killEmulatorProcesses(pid: String): Int {
    val recorded = pid.toLongOrNull()
    var killed = 0
    if (recorded != null && processAlive(recorded) && killProcess(recorded)) {
        killed++
    }
    emulatorPids().mapNotNull { it.toLongOrNull() }.forEach { found ->
        if (found != recorded && killProcess(found)) {
            killed++
        }
    }
    repeat(4) {
        if (!emulatorAlive()) return@repeat
        Thread.sleep(2000)
    }
    return killed
}

private fun killProcess(pid: Long): Boolean =
    if (isWindows()) {
        shQuiet("taskkill", "/F", "/T", "/PID", pid.toString())
    } else {
        shQuiet("kill", "-9", pid.toString())
    }

/**
 * The harness record, as the harness reads and writes it.
 *
 * A record is a handful of strings in a JSON object - the AVD, the pid, the log, the stamp. It is read with
 * kotlinx-serialization, the library `:protocol` frames with, and written by hand: the harness keeps no data
 * classes, and a record written by a generated serializer is a record that can drift from the file a person
 * opens to see what is holding their AVD.
 */
class JsonObject(private val values: Map<String, String>) {

    fun string(key: String): String? = values[key]

    fun keys(): Set<String> = values.keys

    /** The record in order, for the voice a command prints it in. */
    fun entries(): List<Pair<String, String>> = values.entries.map { it.key to it.value }

    fun render(): String = buildString {
        append('{')
        values.forEach { (key, value) ->
            append('"').append(escape(key)).append("\": \"").append(escape(value)).append("\", ")
        }
        if (values.isNotEmpty()) {
            setLength(length - 2)
        }
        append('}')
    }

    private fun escape(text: String): String =
        text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "").replace("\n", "\\n")

    override fun toString(): String = render()

    companion object {
        /** The record in this file, or `null` when it is not there, not readable, or not an object. */
        fun read(file: File): JsonObject? =
            runCatching {
                val element = Json.parseToJsonElement(file.readText()).jsonObject
                JsonObject(element.entries.associate { (key, value) -> key to value.jsonPrimitive.content })
            }.getOrNull()
    }
}

/** Write the harness record, making the folder it lands in. */
private fun writeRecord(file: File, values: Map<String, String>) {
    file.parentFile?.mkdirs()
    file.writeText(JsonObject(values).render())
}

/** The stamp in a log file name and in a record: `20261128-143005`. */
private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

private fun processAlive(pid: Long): Boolean =
    powershell("(Get-Process -Id $pid -ErrorAction SilentlyContinue) -ne \$null").trim().endsWith("True")

