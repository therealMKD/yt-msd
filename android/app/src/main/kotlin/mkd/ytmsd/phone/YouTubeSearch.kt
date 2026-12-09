// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// YouTube search and playback on the phone, driven by yt-dlp.
//
// The thing that talks to YouTube is yt-dlp, run by the CPython Chaquopy embeds in the app. Kotlin is the
// host: it starts the interpreter, calls the two functions in `python/engine.py` (`search`, `resolve`), and
// reads the JSON they return back into [YouTubeHit]s and a [StreamInfo]. Every word about how a YouTube
// request is shaped - the clients, the signature decoding, the field paths - lives in yt-dlp and the engine
// script, not here. This mirrors the desktop, which drives the same yt-dlp; on the phone it is embedded
// (Chaquopy), and updating it is an app rebuild, not a winget run.
package mkd.ytmsd.phone

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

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
                if (isNotEmpty()) append("  \u00b7  ")
                append(DurationWords.of(durationSeconds))
            }
        }
        return if (tail.isEmpty()) title else "$title\n$tail"
    }
}

/** The playable audio a resolve found, the headers the phone must send with it, and how to play it.
 *  [type] is "progressive" for a direct signed url, or "dash" for a DASH manifest the player fetches. */
data class StreamInfo(val url: String, val headers: Map<String, String>, val type: String = "progressive")

/**
 * A play order the view model publishes for the window to hand the player.
 *
 * [order] is the point: the request travels on a StateFlow, so it is not an event that is delivered once, it
 * is a value that stands there and is handed to every window that starts reading. A window that begins
 * reading - a rotation, a screen that came back, a switch back from another app - is handed the last order
 * a person pressed, and playing it means `prepare()` and `playWhenReady`: a phone whose screen turned off in
 * the middle of a stream turns back on to that stream starting again. The window plays an order whose number
 * it has not played, and remembers the number, so the standing value is a record of the last press and not a
 * press waiting to be re-run.
 */
data class StreamPlay(
    val url: String,
    val title: String,
    val headers: Map<String, String>,
    val type: String = "progressive",
    val order: Long = 0L,
    /**
     * The video this stream is the audio of, and the whole address of its picture: the thumbnail of a
     * video is served at an address made of its id and nothing else (see [YouTubeThumbs]). The row press
     * knows the id, the player does not, and the now-playing page is the one that has to paint something.
     */
    val videoId: String = "",
)

private val lenientJson = Json { ignoreUnknownKeys = true; isLenient = true }

/** The search rows a `search` answer names. A check calls this on a recorded answer with no device. */
fun parseHits(answer: String): List<YouTubeHit> =
    lenientJson.parseToJsonElement(answer.ifBlank { "[]" }).jsonArray.mapNotNull { row ->
        val obj = row as? JsonObject ?: return@mapNotNull null
        val id = obj.string("id") ?: obj.string("videoId") ?: return@mapNotNull null
        YouTubeHit(
            id = id,
            title = obj.string("title").orEmpty(),
            channel = obj.string("channel").orEmpty(),
            durationSeconds = obj.intAt("duration") ?: obj.intAt("lengthSeconds") ?: 0,
        )
    }

/** The stream a `resolve` answer names, or nothing when it names no url. A check calls this directly. */
fun parseStream(answer: String): StreamInfo? {
    val obj = lenientJson.parseToJsonElement(answer.ifBlank { "{}" }).jsonObject
    val url = obj.string("url") ?: return null
    val type = obj.string("type") ?: "progressive"
    val headers = (obj["headers"] as? JsonObject)
        ?.mapNotNull { (k, v) -> v.jsonPrimitive.contentOrNull?.let { k to it } }
        ?.toMap()
        ?: emptyMap()
    return StreamInfo(url, headers, type)
}

/**
 * The phone's YouTube search and resolve, driven by yt-dlp through Chaquopy.
 *
 * The engine script (`python/engine.py`) defines `search(query)` and `resolve(videoId)`, each returning a
 * JSON string; this starts the interpreter, calls them, and reads the JSON into [YouTubeHit]s and a
 * [StreamInfo] with [parseHits] / [parseStream].
 *
 * `open` for the same reason [PhonePlayer] is: a check names the answer a search and a resolve give, so the
 * play order a window hands the player is a check's own answer and not a call to YouTube.
 */
open class YouTubeExtractor(context: Context) {

    private val engine by lazy {
        PythonRuntime.ensure(context)
        Python.getInstance().getModule("engine")
    }

    /** The search rows for [query], in the order yt-dlp answered them. */
    open fun search(query: String): List<YouTubeHit> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        return parseHits(call("search", trimmed))
    }

    /** The playable audio for [videoId], or nothing when the answer names no stream. */
    open fun resolve(videoId: String): StreamInfo? {
        val id = videoId.trim()
        if (id.isEmpty()) return null
        return parseStream(call("resolve", id))
    }

    private fun call(function: String, argument: String): String =
        try {
            engine.callAttr(function, argument)?.toJava(String::class.java) ?: ""
        } catch (problem: Exception) {
            android.util.Log.e("ytmsd-chaquo", "engine call '$function' failed", problem)
            throw YouTubeUnavailable(engineReason(problem))
        }

    private fun engineReason(problem: Exception): String {
        val message = problem.message.orEmpty()
        return if (message.contains("reach YouTube", ignoreCase = true))
            "The phone could not reach YouTube."
        else
            "The YouTube answer did not read as expected."
    }
}

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }

private fun JsonObject.intAt(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

/** The minute:second words a search row shows for a length in seconds. */
object DurationWords {
    fun of(seconds: Int): String {
        if (seconds <= 0) return ""
        return "%d:%02d".format(seconds / 60, seconds % 60)
    }
}

/**
 * The one CPython Chaquopy starts per process.
 *
 * [ensure] is idempotent: the interpreter is started once, on the application context, and every
 * [YouTubeExtractor] shares it. Chaquopy calls are thread-safe, so the worker the view model runs the
 * search and resolve on is the right place for them.
 */
private object PythonRuntime {
    @Volatile private var started = false

    /**
     * The one CPython per process, started Chaquopy's Android way: `Python.start(AndroidPlatform(app))`.
     * Chaquopy's androidx.startup initializer is not relied on here - starting on the search worker keeps
     * the interpreter's start cost off the main thread, and it is idempotent, guarded by [started].
     */
    fun ensure(context: Context) {
        if (started) return
        synchronized(this) {
            if (started) return
            Python.start(AndroidPlatform(context.applicationContext))
            started = true
        }
    }
}

/** Build the phone's YouTube engine from [context]: the yt-dlp Chaquopy embeds. */
fun newExtractor(context: Context): YouTubeExtractor = YouTubeExtractor(context)

class YouTubeUnavailable(message: String) : Exception(message)