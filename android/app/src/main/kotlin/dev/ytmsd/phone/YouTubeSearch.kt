// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
//
// YouTube search on the phone, with no host and no yt-dlp.
//
// The thing that talks to YouTube here is not Kotlin, it is a script (`assets/extractor.js`) run by the
// QuickJS engine. Kotlin is a generic engine and a network bridge; the *shape of a YouTube request* - the
// endpoint, the client headers, the InnerTube key, the field paths a title and a stream URL are read out
// of - lives in the script and nowhere else. That is the phone's answer to the desktop's "yt-dlp lives
// outside the program, updated by winget": when YouTube rotates its internal API, the fix is a new
// `extractor.js`, dropped in with `adb push`, not a new app version.
//
// Nothing here reaches the network on its own. Every request goes through [HttpBridge], and a check names
// the bridge it wants - the way a check names a scripted host and a fixed clock - so the whole pipeline
// runs offline against a recorded answer.
package dev.ytmsd.phone

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.define
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking


/**
 * One row a YouTube search found.
 *
 * [durationSeconds] is `0` when the answer carried no length (a live, a premiering, a search chunk that
 * omitted it); the label drops the length in that case rather than writing `0:00`.
 */
data class YouTubeHit(
    val id: String,
    val title: String,
    val channel: String,
    val durationSeconds: Int,
) {
    /** The two lines a search row shows: the title, and under it the channel and the length. */
    fun label(): String {
        val tail = buildString {
            if (channel.isNotEmpty()) append(channel)
            if (durationSeconds > 0) {
                if (isNotEmpty()) append("  ·  ")
                append(DurationWords.of(durationSeconds))
            }
        }
        return if (tail.isEmpty()) title else "$title\n$tail"
    }
}

/** The playable audio a resolve found, and the headers the phone must send with it. */
data class StreamInfo(val url: String, val headers: Map<String, String>)

/** A play order the view model publishes for the window to hand the player. */
data class StreamPlay(val url: String, val title: String, val headers: Map<String, String>)

/**
 * The phone's only way to reach YouTube: one POST, one string back.
 *
 * The headers travel as a JSON string on purpose. The bridge is handed to the script engine as a single
 * Java object; a script that built a Java `Map` from a JS object would be a script at the mercy of the
 * engine's object conversion, and a plain string is exactly the same on a phone, in a check, and in a
 * check that names a canned answer.
 */
interface HttpBridge {
    fun post(url: String, method: String, headersJson: String, body: String): String
}

/** The bridge that talks: `HttpURLConnection`, over HTTPS, with the headers the script asks for. */
class NetworkHttpBridge(
    private val connectTimeoutMs: Int = 8_000,
    private val readTimeoutMs: Int = 12_000,
) : HttpBridge {

    private val json = Json

    override fun post(url: String, method: String, headersJson: String, body: String): String {
        val headers = parseHeaders(headersJson)
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = if (method.isBlank()) "POST" else method
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            doInput = true
            doOutput = body.isNotEmpty()
            headers.forEach { (name, value) -> setRequestProperty(name, value) }
        }
        try {
            if (body.isNotEmpty()) {
                OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { it.write(body) }
            }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            if (stream == null) throw java.io.IOException("YouTube answered ${conn.responseCode}")
            return BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8))
                .use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun parseHeaders(headersJson: String): Map<String, String> {
        if (headersJson.isBlank()) return emptyMap()
        return try {
            json.parseToJsonElement(headersJson).jsonObject
                .mapNotNull { (k, v) -> v.jsonPrimitive.contentOrNull?.let { k to it } }
                .toMap()
        } catch (_: Exception) {
            emptyMap()
        }
    }
}

/** A YouTube request the phone cannot make - the words a search line is written with, not a stack trace. */

/**
 * The phone's YouTube search and resolve, driven by the extractor script.
 *
 * The script defines two functions - `ytSearch(query)` and `ytResolve(videoId)` - each returning a JSON
 * string. This runs them with the injected [bridge] visible to the script as `bridge`, and reads the JSON
 * back into [YouTubeHit]s and a [StreamInfo]. Every word about how a YouTube request is shaped is in the
 * script; this class only asks for the two things the app needs and parses what comes back.
 */
class YouTubeExtractor(private val quickJs: QuickJs) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** The search rows for [query], in the order YouTube answered them. */
    fun search(query: String): List<YouTubeHit> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val array = json.parseToJsonElement(call("ytSearch", trimmed)).jsonArray
        return array.mapNotNull { row ->
            val obj = row as? JsonObject ?: return@mapNotNull null
            val id = obj.string("id") ?: obj.string("videoId") ?: return@mapNotNull null
            YouTubeHit(
                id = id,
                title = obj.string("title").orEmpty(),
                channel = obj.string("channel").orEmpty(),
                durationSeconds = obj.string("duration")?.toIntOrNull()
                    ?: obj.intAt("duration") ?: obj.intAt("lengthSeconds") ?: 0,
            )
        }
    }

    /** The playable audio for [videoId], or nothing when the answer names no stream. */
    fun resolve(videoId: String): StreamInfo? {
        val id = videoId.trim()
        if (id.isEmpty()) return null
        val obj = json.parseToJsonElement(call("ytResolve", id)).jsonObject
        val url = obj.string("url") ?: return null
        val headers = (obj["headers"] as? JsonObject)
            ?.mapNotNull { (k, v) -> v.jsonPrimitive.contentOrNull?.let { k to it } }
            ?.toMap()
            ?: emptyMap()
        return StreamInfo(url, headers)
    }

    private fun call(function: String, argument: String): String {
        // The script's `ytSearch` / `ytResolve` take one string and return a JSON string. The argument is
        // handed over as a JSON-encoded JS string literal, so a quote in a query cannot break out of it.
        val jsArg = jsStringLiteral(argument)
        return try {
            runBlocking { quickJs.evaluate<String>("$function($jsArg)", ExtractorSource.SCRIPT_NAME) }
                .ifEmpty { "[]" }
        } catch (problem: Exception) {
            throw YouTubeUnavailable(scriptReason(problem))
        }
    }

    private fun scriptReason(problem: Exception): String {
        val message = problem.message.orEmpty()
        return if (message.contains("reach YouTube", ignoreCase = true))
            "The phone could not reach YouTube."
        else
            "The YouTube answer did not read as expected (extractor ${ExtractorSource.BUNDLED_VERSION})."
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }

    private fun JsonObject.intAt(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

    /** [value] as a JavaScript string literal, so a quote or newline in a query cannot break out. */
    private fun jsStringLiteral(value: String): String = buildString {
        append('"')
        for (ch in value) when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
        }
        append('"')
    }
}

/**
 * Where the extractor script and its version come from.
 *
 * A file in the app's own external folder wins over the bundled one, so `adb push` of a new
 * `extractor.js` (and its `extractor.version`) updates the phone's YouTube logic with no new app - the
 * desktop's winget model, on a phone. When that file is absent the app runs the copy it shipped.
 */
object ExtractorSource {

    const val SCRIPT_NAME = "extractor.js"
    const val VERSION_NAME = "extractor.version"
    const val BUNDLED_VERSION = "2026.11.30"

    /** The folder a person pushes a new extractor to. */
    fun externalDir(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "youtube").apply { mkdirs() }

    private fun externalFile(context: Context, name: String): File = File(externalDir(context), name)

    /** The script to run: the pushed one when it is there, the bundled one otherwise. */
    fun loadScript(context: Context): String {
        val external = externalFile(context, SCRIPT_NAME)
        if (external.isFile) return external.readText()
        return context.assets.open(SCRIPT_NAME).use { stream ->
            BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { it.readText() }
        }
    }

    /** The version the phone is running: the pushed stamp when it is there, the bundled one otherwise. */
    fun loadVersion(context: Context): String {
        val external = externalFile(context, VERSION_NAME)
        val text = when {
            external.isFile -> external.readText()
            else -> try {
                context.assets.open(VERSION_NAME)
                    .use { BufferedReader(InputStreamReader(it, StandardCharsets.UTF_8)).readText() }
            } catch (_: Exception) {
                BUNDLED_VERSION
            }
        }
        return text.trim().ifEmpty { BUNDLED_VERSION }
    }
}

/** The minute:second words a search row shows for a length in seconds. */
object DurationWords {
    fun of(seconds: Int): String {
        if (seconds <= 0) return ""
        return "%d:%02d".format(seconds / 60, seconds % 60)
    }
}

/** Build the phone's extractor engine from the script in [context], on a fresh QuickJS runtime. */
fun newExtractor(context: Context, bridge: HttpBridge = NetworkHttpBridge()): YouTubeExtractor =
    quickJsExtractor(ExtractorSource.loadScript(context), bridge)

/**
 * Run [script] on a fresh QuickJS runtime and hand back the extractor. QuickJS is a pure interpreter - it
 * never defines a Java class, so it runs on a phone where Rhino's bytecode codegen (`ClassLoader.defineClass`,
 * "can't load this type of class file") is forbidden. The bridge is attached as the global `bridge` the
 * script calls, and the script's top-level code defines `ytSearch` / `ytResolve`. A check uses this
 * directly with a bridge that names a recorded YouTube answer.
 */
fun quickJsExtractor(script: String, bridge: HttpBridge): YouTubeExtractor {
    val quickJs = QuickJs.create(Dispatchers.IO)
    try {
        // The one tool the script gets: `bridge.post(url, method, headersJson, body)` -> a string.
        quickJs.define("bridge") {
            function("post") { args: Array<Any?> ->
                bridge.post(
                    args[0] as String,
                    args[1] as String,
                    args[2] as String,
                    args[3] as String,
                )
            }
        }
        runBlocking { quickJs.evaluate<Unit>(script, ExtractorSource.SCRIPT_NAME) }
    } catch (problem: Exception) {
        quickJs.close()
        throw problem
    }
    return YouTubeExtractor(quickJs)
}

class YouTubeUnavailable(message: String) : Exception(message)
