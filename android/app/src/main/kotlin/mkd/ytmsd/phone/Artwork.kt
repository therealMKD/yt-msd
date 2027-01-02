// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The web's album art, asked in the order that answers: Apple first, Deezer second, MusicBrainz last.
package mkd.ytmsd.phone

import java.net.HttpURLConnection
import java.net.URLEncoder
import java.text.Normalizer
import org.json.JSONException
import org.json.JSONObject

/** One service's answer about a recording: the two names it matched, and where the album's picture is. */
class ArtworkHit(val artist: String, val title: String, val pictureUrl: String)

/** The words a cover is searched for by: the two names the phone is certain of, in one phrase. */
internal fun searchWordsFor(query: CoverQuery): String =
    if (query.artist.isBlank()) query.title.trim() else "${query.artist.trim()} - ${query.title.trim()}"

/** The objects of a named array of a json answer, in the order the answer put them. */
internal fun objectsOf(answer: String, arrayName: String): List<JSONObject> = try {
    val items = JSONObject(answer).optJSONArray(arrayName)
    if (items == null) emptyList() else (0 until items.length()).mapNotNull { items.optJSONObject(it) }
} catch (notJson: JSONException) {
    // An answer that is not json is an answer with nothing in it: a service's error page, a login wall,
    // or a café's own welcome standing where the search should have been.
    emptyList()
}

/**
 * Apple's iTunes Search - the public search of Apple's own storefronts, asked without a key.
 * One ask answers with the recordings, and each recording arrives with the artwork of the album it is
 * on: these are storefront results, and a storefront sells a recording by its cover.
 */
object AppleMusic {

    const val HOST = "https://itunes.apple.com"

    /** How many recordings to ask for. The gate wants a few to choose between, and no more. */
    const val LIMIT = 5

    /**
     * The picture size the phone asks for, in pixels.
     * The now-playing sheet's square on the phones this app is built for is a little over 1000 device
     * pixels wide, the artwork's own source is usually 1000 to 3000, and 600 is the size the same
     * address is served at that is a cover on a phone and not a download.
     */
    const val PICTURE_SIZE = 600

    /** The size every answer names inside its own picture address. */
    private const val SERVED_SIZE = "100x100bb"

    /** The same address, at [PICTURE_SIZE]: the size written in the address is the size being asked for. */
    private const val PHONE_SIZE = "${PICTURE_SIZE}x${PICTURE_SIZE}bb"

    fun searchUrlFor(query: CoverQuery): String =
        "$HOST/search?entity=song&limit=$LIMIT&term=" + URLEncoder.encode(searchWordsFor(query), "UTF-8")

    /**
     * The address of the same picture at the phone's size.
     * Apple names the size it served inside the address it served
     * (`.../191404113868.png/100x100bb.jpg`) and answers any size written there instead.
     */
    fun pictureUrlFor(served: String): String = served.replace(SERVED_SIZE, PHONE_SIZE)

    /** The recordings an answer carried, in the order Apple ranked them, each with its album's artwork. */
    fun hitsOf(answer: String): List<ArtworkHit> = objectsOf(answer, "results").mapNotNull { hit ->
        val served = hit.optString("artworkUrl100")
        if (served.isBlank()) null
        else ArtworkHit(hit.optString("artistName"), hit.optString("trackName"), pictureUrlFor(served))
    }
}

/**
 * Deezer's public search - the second storefront, and the one with the deeper catalogue of the two.
 * It is asked after Apple and not before it: Apple answers in one ask and its artwork address is
 * already the size wanted.
 */
object Deezer {

    const val HOST = "https://api.deezer.com"

    const val LIMIT = 5

    /** The sizes Deezer names in an answer, best first: 500 px is a phone's cover, 1000 px is bytes. */
    private val PICTURE_KEYS = listOf("cover_big", "cover_xl", "cover_medium")

    fun searchUrlFor(query: CoverQuery): String =
        "$HOST/search?q=" + URLEncoder.encode(searchWordsFor(query), "UTF-8") + "&limit=$LIMIT"

    /** The recordings an answer carried, in the order Deezer ranked them, each with its album's artwork. */
    fun hitsOf(answer: String): List<ArtworkHit> = objectsOf(answer, "data").mapNotNull { row ->
        val album = row.optJSONObject("album")
        val picture = PICTURE_KEYS.firstNotNullOfOrNull { key ->
            album?.optString(key)?.takeIf(String::isNotBlank)
        }
        if (picture == null) null
        else ArtworkHit(
            row.optJSONObject("artist")?.optString("name").orEmpty(),
            row.optString("title"),
            picture,
        )
    }
}

/**
 * Whether a service's answer is about the recording the file names.
 * A search answers the words it was given and not the recording the phone means, and the two are not
 * the same thing.
 */
internal object ArtworkGate {

    /** A combining accent: the mark a é is written from once the text is pulled apart. */
    private val ACCENTS = "\\p{Mn}+".toRegex()

    /** Anything that is not a letter or a digit: punctuation, spacing, an apostrophe, a tilde, a full stop. */
    private val NOT_A_WORD = "[^a-z0-9]+".toRegex()

    /** More than one space, which is what a run of punctuation leaves behind it. */
    private val SPACES = " +".toRegex()

    /** A bracketed aside, and what is inside it: `(Live at...)`, `[2011 remaster]`, `{mono}`. */
    private val ASIDES = """\([^)]*\)|\[[^\]]*\]|\{[^}]*\}""".toRegex()

    /**
     * The words a comparison is made on: accents gone, case gone, and every mark that is not a letter or
     * a digit turned into a space - so `Céline Dion`, `Celine Dion`, and `Celine Dion!` are all `celine
     * dion`, and `L'Arc~en~Ciel` is `l arc en ciel`.
     */
    fun folded(words: String): String {
        val apart = try {
            Normalizer.normalize(words, Normalizer.Form.NFD).replace(ACCENTS, "")
        } catch (unpaired: IllegalArgumentException) {
            // NFD is there; what throws is a character pair no one meant, and losing the accent
            // comparison is not a reason to lose the cover.
            words
        }
        return apart.lowercase().replace(NOT_A_WORD, " ").trim().replace(SPACES, " ")
    }

    /**
     * [folded], with the spaces taken out too: `l arc en ciel` becomes `larcenciel`.
     * Artists are compared this way, so a name punctuated one way matches the same name punctuated
     * another.
     */
    fun packed(words: String): String = folded(words).replace(" ", "")

    /** The title a comparison is made on: [folded] with the asides and what they hold gone. */
    fun titleKey(words: String): String = folded(ASIDES.replace(words, " "))

    /** Whether an answer is about the recording [query] names. */
    fun sameRecording(query: CoverQuery, hit: ArtworkHit): Boolean {
        val asked = titleKey(query.title)
        val answered = titleKey(hit.title)
        val oneWord = asked.replace(" ", "") == answered.replace(" ", "")
        if (asked.isEmpty() || (asked != answered && !oneWord)) return false
        val artist = packed(query.artist)
        if (artist.isEmpty()) return true
        val sungBy = packed(hit.artist)
        return sungBy.isNotEmpty() && (sungBy.contains(artist) || artist.contains(sungBy))
    }

    /** The best answer about the recording [query] names, out of the ones a service sent back, or null. */
    fun bestFor(query: CoverQuery, hits: List<ArtworkHit>): ArtworkHit? =
        hits.firstOrNull { it.pictureUrl.isNotBlank() && sameRecording(query, it) }
}

/**
 * One ask of one storefront, and the picture of the answer that agrees with the recording.
 * Two asks at most, against services that do not pace their callers the way MusicBrainz does: the
 * search, and the artwork address the search itself handed back.
 */
abstract class WebAskCoverSource(
    override val name: String,
    val userAgent: String = MusicBrainz.USER_AGENT,
    private val connectMs: Int = 10_000,
    private val readMs: Int = 15_000,
    /** The asking itself, so a check can stand a whole storefront behind a table of answers. */
    private val open: (url: String, userAgent: String) -> CoverAnswer? = { url, agent ->
        openOnTheWeb(url, agent, connectMs, readMs)
    },
    private val pacingMs: Long = DEFAULT_PACING_MS,
    private val pause: (millis: Long) -> Unit = { millis -> Thread.sleep(millis) },
) : CoverSource {

    final override var outcomeForChecks: CoverOutcome = CoverOutcome.NONE
        private set

    /** The answer the last picture was taken from. A check reads this; the bar paints the bytes. */
    var matchedForChecks: ArtworkHit? = null
        private set

    /** How many asks this source has made, and when it made the last one. The gap is measured between them. */
    private var asks = 0
    private var lastAskAt = 0L
    private var rateLimited = false

    /** Where to ask about [query]. */
    abstract fun searchUrlFor(query: CoverQuery): String

    /** The recordings inside a search's answer, best first. */
    abstract fun hitsOf(answer: String): List<ArtworkHit>

    /** Where one answer's picture is. Most services put the address in the answer, at the size they serve. */
    open fun pictureUrlOf(hit: ArtworkHit): String = hit.pictureUrl

    override fun coverFor(query: CoverQuery): ByteArray? {
        outcomeForChecks = CoverOutcome.NONE
        matchedForChecks = null
        rateLimited = false
        if (!query.isAskable) {
            outcomeForChecks = CoverOutcome.NOT_ASKABLE
            return null
        }
        val search = ask(searchUrlFor(query)) ?: return finished()
        if (search.code != HttpURLConnection.HTTP_OK) return finished()
        val hit = ArtworkGate.bestFor(query, hitsOf(search.bytes?.toString(Charsets.UTF_8).orEmpty()))
            ?: return finished()
        val picture = ask(pictureUrlOf(hit)) ?: return finished()
        val bytes = if (picture.code == HttpURLConnection.HTTP_OK) picture.bytes else null
        if (bytes == null || bytes.isEmpty()) return finished()
        matchedForChecks = hit
        outcomeForChecks = CoverOutcome.FOUND
        return MusicBrainz.bytesOf(query, bytes)
    }

    /** The end of an ask with no picture in it. A service at its limit says so; a cover not there is quiet. */
    private fun finished(): ByteArray? {
        outcomeForChecks = if (rateLimited) CoverOutcome.RATE_LIMITED else CoverOutcome.NONE
        return null
    }

    private fun ask(url: String): CoverAnswer? {
        pace()
        val answer = open(url, userAgent) ?: return null
        if (MusicBrainz.isRateLimited(answer.code)) rateLimited = true
        return answer
    }

    private fun pace() {
        asks++
        if (asks > 1 && pacingMs > 0) {
            val since = System.currentTimeMillis() - lastAskAt
            if (since in 0 until pacingMs) pause(pacingMs - since)
        }
        lastAskAt = System.currentTimeMillis()
    }

    companion object {

        /** The gap one of these services is kept to, in milliseconds, between the asks of one phone. */
        const val DEFAULT_PACING_MS = 400L
    }
}

/** Apple's iTunes Search, asked for a recording's picture. */
class AppleMusicCoverSource(
    userAgent: String = MusicBrainz.USER_AGENT,
    connectMs: Int = 10_000,
    readMs: Int = 15_000,
    open: (url: String, userAgent: String) -> CoverAnswer? = { url, agent ->
        openOnTheWeb(url, agent, connectMs, readMs)
    },
    pacingMs: Long = DEFAULT_PACING_MS,
    pause: (millis: Long) -> Unit = { millis -> Thread.sleep(millis) },
) : WebAskCoverSource("apple", userAgent, connectMs, readMs, open, pacingMs, pause) {

    override fun searchUrlFor(query: CoverQuery): String = AppleMusic.searchUrlFor(query)

    override fun hitsOf(answer: String): List<ArtworkHit> = AppleMusic.hitsOf(answer)

    /** Apple hands back a 100 px address and serves the same picture at any size, so the size is rewritten. */
    override fun pictureUrlOf(hit: ArtworkHit): String = AppleMusic.pictureUrlFor(hit.pictureUrl)
}

/** Deezer's public search, asked for a recording's picture. */
class DeezerCoverSource(
    userAgent: String = MusicBrainz.USER_AGENT,
    connectMs: Int = 10_000,
    readMs: Int = 15_000,
    open: (url: String, userAgent: String) -> CoverAnswer? = { url, agent ->
        openOnTheWeb(url, agent, connectMs, readMs)
    },
    pacingMs: Long = DEFAULT_PACING_MS,
    pause: (millis: Long) -> Unit = { millis -> Thread.sleep(millis) },
) : WebAskCoverSource("deezer", userAgent, connectMs, readMs, open, pacingMs, pause) {

    override fun searchUrlFor(query: CoverQuery): String = Deezer.searchUrlFor(query)

    override fun hitsOf(answer: String): List<ArtworkHit> = Deezer.hitsOf(answer)
}

/**
 * The picture a file carries inside itself.
 * Every other source in this file is asked a question about a recording and answers with a picture it
 * found somewhere else; this one is asked about a file and answers with the picture already in it.
 */
class EmbeddedCoverSource(
    private val picture: (path: String) -> ByteArray? = ::embeddedPictureOf,
) : CoverSource {

    override val name: String get() = "embedded"

    final override var outcomeForChecks: CoverOutcome = CoverOutcome.NONE
        private set

    override fun coverFor(query: CoverQuery): ByteArray? {
        outcomeForChecks = CoverOutcome.NONE
        if (!query.namesAFile) {
            // A cover looked up for two names and no file has no file to read. Every other source in
            // the chain can answer that question of the names alone, so the ask is not refused - this
            // one source simply has nothing to say, and says it in the phone's own cover line.
            outcomeForChecks = CoverOutcome.NOT_ASKABLE
            return null
        }
        val bytes = try {
            picture(query.path)
        } catch (unreadable: Exception) {
            // A file the phone is playing is a file that can be opened, so this is a card pulled, a
            // folder cleared from under a track, or a decoder that refused the container. It is a
            // missing picture.
            null
        }
        if (bytes == null || bytes.isEmpty()) return null
        outcomeForChecks = CoverOutcome.FOUND
        return bytes
    }
}

/** The picture of a YouTube video: the thumbnail YouTube is already serving. */
object YouTubeThumbs {

    const val HOST = "https://i.ytimg.com/vi"

    /** The sizes to ask, best first. Both are the video's own shape. */
    private val PICTURE_SIZES = listOf("maxresdefault", "mqdefault")

    /** The addresses one video's picture is served at, in the order to ask them. */
    fun pictureUrlsFor(videoId: String): List<String> =
        PICTURE_SIZES.map { size -> "$HOST/${videoId.trim()}/$size.jpg" }
}

/**
 * Where the picture of a video comes from.
 * A check names one that answers from bytes it kept.
 */
fun interface ThumbSource {
    fun pictureFor(videoId: String): ByteArray?
}

/**
 * The phone's own: the thumbnail `i.ytimg.com` serves for a video id, at the biggest size that
 * answers.
 * A `404` is not an error and not an end: it is YouTube saying it never had that size for that video,
 * and the next size is asked.
 */
class YouTubeThumbSource(
    private val open: (url: String) -> CoverAnswer? = { url ->
        openImageOnTheWeb(url, CONNECT_MS, READ_MS)
    },
) : ThumbSource {

    override fun pictureFor(videoId: String): ByteArray? {
        if (videoId.isBlank()) return null
        for (url in YouTubeThumbs.pictureUrlsFor(videoId)) {
            val answer = open(url) ?: return null
            val bytes = answer.bytes
            if (answer.code == HttpURLConnection.HTTP_OK && bytes != null && bytes.isNotEmpty()) return bytes
        }
        return null
    }

    companion object {

        /** A thumbnail is one small file. Neither of these is a number to argue with. */
        const val CONNECT_MS = 8_000
        const val READ_MS = 10_000
    }
}

/** Several services, asked in order, stopped by the first one that agrees it has the picture. */
class ChainOfCoverSources(val sources: List<CoverSource>) : CoverSource {

    override var outcomeForChecks: CoverOutcome = CoverOutcome.NONE
        private set

    /** What each service answered, in the order they were asked: `apple=none deezer=found`. */
    var reportForChecks: String = ""
        private set

    override fun coverFor(query: CoverQuery): ByteArray? {
        val said = mutableListOf<String>()
        var limited = false
        for (source in sources) {
            val label = source.name.ifBlank { "source" }
            var fell = ""
            val bytes = try {
                source.coverFor(query)
            } catch (problem: Exception) {
                fell = ":${problem.javaClass.simpleName.lowercase()}"
                null
            }
            val how = if (bytes == null || bytes.isEmpty()) source.outcomeForChecks else CoverOutcome.FOUND
            said += "$label=${how.name.lowercase()}$fell"
            if (how == CoverOutcome.RATE_LIMITED) limited = true
            if (how == CoverOutcome.FOUND) {
                outcomeForChecks = CoverOutcome.FOUND
                reportForChecks = said.joinToString(" ")
                return bytes
            }
        }
        outcomeForChecks = if (limited) CoverOutcome.RATE_LIMITED else CoverOutcome.NONE
        reportForChecks = said.joinToString(" ")
        return null
    }
}

/** The services a phone asks, in the order a phone asks them. */
object CoverSources {

    /** The phone's own chain: Apple, Deezer, and MusicBrainz with the Cover Art Archive behind it. */
    fun phoneSources(userAgent: String = MusicBrainz.USER_AGENT): ChainOfCoverSources = ChainOfCoverSources(
        listOf(AppleMusicCoverSource(userAgent), DeezerCoverSource(userAgent), MusicBrainzCoverSource(userAgent)),
    )
}
