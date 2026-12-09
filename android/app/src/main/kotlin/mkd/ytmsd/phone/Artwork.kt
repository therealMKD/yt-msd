// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The web's album art, asked in the order that answers: Apple first, Deezer second, MusicBrainz last.
//
// A file starts playing, the phone knows its artist and its title, and it wants the square picture of the
// recording. The chain this app used to run - search MusicBrainz for the recording, look the recording up for
// its releases, ask the Cover Art Archive for the front of the first release, follow its redirect - is four
// asks of a service that paces its callers at one a second, and it ends at a database of releases somebody
// documented. `L'Arc~en~Ciel - Honey` is a recording MusicBrainz knows well enough; the first release of the
// first recording its search ranked simply had no pictures on it, and the bar drew its placeholder on a track
// everybody in the world has a picture of. The phone's own log said `no cover` on every one of those tracks
// and never once said why.
//
// Two other services answer the same question in one ask, and their catalogues are the ones a person's files
// come from:
//
//   Apple's iTunes Search - `itunes.apple.com/search?entity=song&term=...`. No key, no account, no OAuth: it
//       is the public search Apple's own storefronts are built on. Every hit carries `artworkUrl100`, the
//       album's artwork served at 100 px under an address that says so in it - and the same address serves the
//       same artwork at the size asked for, so `100x100bb` in it becomes `600x600bb` and the picture arrives
//       square, at the size a phone's cover pane is.
//   Deezer's public search - `api.deezer.com/search?q=...`. Also keyless, and every hit carries its album's
//       artwork at three sizes, of which the phone takes the 500 px one.
//
// Neither is hijacked. They are the public search endpoints of two storefronts, they answer without a key and
// without a token, and what they ask in return is to be named and not hammered - so the phone sends the same
// named User-Agent MusicBrainz asks for, asks at most one search and one picture of each service for each
// recording, keeps what it fetched under the recording's own two names, and never asks the web for a recording
// it has a picture of. That is the same courtesy the app already keeps to MusicBrainz's one-ask-a-second, and
// it costs less: the answer is one ask instead of four, which is why the picture is on the bar before a person
// notices it is not.
//
// Spotify is not in this file, and the reason is not shyness. Its Web API will hand back the same
// `i.scdn.co` artwork, but only to a caller holding an OAuth token built from a secret shipped inside the
// APK, and its developer terms forbid keeping the images it returns or showing them outside a Spotify product
// - which is precisely what an offline cover cache is. (`open.spotify.com/oembed` does answer a track's
// thumbnail with no key at all; it is how a web page embeds a song and is not offered as something to build
// on, so it is left alone.) MusicBrainz and the Cover Art Archive stay in the chain as the last ask: their
// pictures are community-documented and freely licensed, and they are the ones with the art for the releases
// the storefronts never sold.
//
// What all three share is the gate in [ArtworkGate], and the gate is the reason the answers are trustworthy.
// A search service answers a question it was not exactly asked: for `Celine Dion - Goodbye My Love` Apple
// answers with Céline Dion and Deezer answers with Céline Dion, and neither of them has the song - the first
// hit is "The Power of Love", the next is "Goodbye's (The Saddest Word)". A phone that painted its first hit
// would hang another recording's cover on this one and write this one's name underneath it. So an answer is
// taken only when it is about the recording the file names - the artist has to be the file's artist, and the
// title has to be the file's title once the asides come off it (`snow drop (ray mix)` and `snow drop` are one
// recording; `The Beginning` and `The Beginning of The Adventure` are not). When no answer passes, the phone
// asks the next service and then draws its placeholder - which is the truth, and a wrong cover is not.
package mkd.ytmsd.phone

import java.net.HttpURLConnection
import java.net.URLEncoder
import java.text.Normalizer
import org.json.JSONException
import org.json.JSONObject

/** One service's answer about a recording: the two names it matched, and where the album's picture is. */
class ArtworkHit(val artist: String, val title: String, val pictureUrl: String)

/**
 * The words a cover is searched for by: the two names the phone is certain of, in one phrase.
 *
 * The same shape for every service, because it is the shape that worked on every one of them: these searches
 * tokenize `Adele - Rolling in the Deep` into the artist and the song without being told which is which, and
 * a phone that sent the two names apart to each of them would be three URL shapes to keep correct instead of
 * one.
 */
internal fun searchWordsFor(query: CoverQuery): String =
    if (query.artist.isBlank()) query.title.trim() else "${query.artist.trim()} - ${query.title.trim()}"

/** The objects of a named array of a json answer, in the order the answer put them. */
internal fun objectsOf(answer: String, arrayName: String): List<JSONObject> = try {
    val items = JSONObject(answer).optJSONArray(arrayName)
    if (items == null) emptyList() else (0 until items.length()).mapNotNull { items.optJSONObject(it) }
} catch (notJson: JSONException) {
    // An answer that is not json is an answer with nothing in it: a service's error page, a login wall, or a
    // café's own welcome standing where the search should have been.
    emptyList()
}

/**
 * Apple's iTunes Search - the public search of Apple's own storefronts, asked without a key.
 *
 * One ask answers with the recordings, and each recording arrives with the artwork of the album it is on:
 * these are storefront results, and a storefront sells a recording by its cover.
 */
object AppleMusic {

    const val HOST = "https://itunes.apple.com"

    /** How many recordings to ask for. The gate wants a few to choose between, and no more. */
    const val LIMIT = 5

    /**
     * The picture size the phone asks for, in pixels. The now-playing sheet's square on the phones this app is
     * built for is a little over 1000 device pixels wide, the artwork's own source is usually 1000 to 3000,
     * and 600 is the size the same address is served at that is a cover on a phone and not a download.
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
     *
     * Apple names the size it served inside the address it served (`.../191404113868.png/100x100bb.jpg`) and
     * answers any size written there instead. Nothing else in the address moves, and the CDN replies with the
     * same artwork larger - the picture a storefront shows a person browsing, at the size they asked for.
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
 *
 * It is asked after Apple and not before it: Apple answers in one ask and its artwork address is already the
 * size wanted. Deezer is what the phone reaches for when Apple has nothing to say about a track - which for
 * the files this app plays means Japanese pressings, soundtracks, and the rest of what a person's own folder
 * holds that a US storefront has never listed.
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
 *
 * A search answers the words it was given and not the recording the phone means, and the two are not the same
 * thing. `Celine Dion - Goodbye My Love` brings back Céline Dion four times over with three different songs
 * and no "Goodbye My Love" among them; `L'Arc~en~Ciel - Honey` brings back four cover bands before it brings
 * back L'Arc-en-Ciel; `Adele - Someone Like You` brings back Adele and then Van Morrison, Noah Kahan and Ice
 * Nine Kills. The first answer is not the safest answer, and a wrong cover under a named recording is worse
 * than no cover at all - the bar has already told the person what it is playing, and a picture of something
 * else contradicts it.
 *
 * So two things have to hold, and they hold in the plain way, with no score to tune and no threshold to
 * guess at:
 *
 *   the **artist** is the file's artist, once the punctuation and the accents are off both names - which is
 *       what makes `L'Arc~en~Ciel` and `L'Arc-en-Ciel` one band and `Jan A.P. Kaczmarek` and
 *       `Jan A. P. Kaczmarek` one person. A collaboration answers under `Artist & Somebody`, so the names are
 *       allowed to stand inside one another; a cover band's name does not stand inside anybody's.
 *   the **title** is the file's title, once the asides are off both - `(Remastered 2021)`, `[Official
 *       Video]`, `- radio edit`. The asides come off because they are the same recording wearing a label, and
 *       they are not stripped from the middle of a name, which is why `The Beginning` and `The Beginning of
 *       The Adventure` stay two recordings and the phone paints no cover rather than the wrong one.
 *
 * A file whose tags carry no artist is matched on its title alone, the way MusicBrainz has always been asked
 * about it: the search's own ranking is the only opinion about who sang it that this phone then has.
 */
internal object ArtworkGate {

    /** A combining accent: the mark a é is written from once the text is pulled apart. */
    private val ACCENTS = "\\p{Mn}+".toRegex()

    /** Anything that is not a letter or a digit: punctuation, spacing, an apostrophe, a tilde, a full stop. */
    private val NOT_A_WORD = "[^a-z0-9]+".toRegex()

    /** More than one space, which is what a run of punctuation leaves behind it. */
    private val SPACES = " +".toRegex()

    /**
     * A bracketed aside, and what is inside it: `(Live at ...)`, `[2011 remaster]`, `{mono}`.
     *
     * Every brace is escaped, the closing ones included, because the two engines that read this line are not
     * the same engine: the JVM the unit tests run on lets a lone `}` through, and the ICU engine Android
     * compiles patterns with calls it a syntax error and throws on the first person to play a track. A pattern
     * only one of the two will take is a crash no check on the desktop can see coming, which is precisely how
     * this one got to a phone.
     */
    private val ASIDES = """\([^)]*\)|\[[^\]]*\]|\{[^}]*\}""".toRegex()

    /**
     * The words a comparison is made on: accents gone, case gone, and every mark that is not a letter or a
     * digit turned into a space - so `Céline Dion`, `Celine Dion`, and `Celine  Dion!` are all
     * `celine dion`, and `L'Arc~en~Ciel` is `l arc en ciel`.
     */
    fun folded(words: String): String {
        val apart = try {
            Normalizer.normalize(words, Normalizer.Form.NFD).replace(ACCENTS, "")
        } catch (unpaired: IllegalArgumentException) {
            // NFD is there; what throws is a character pair no one meant, and losing the accent comparison is
            // not a reason to lose the cover.
            words
        }
        return apart.lowercase().replace(NOT_A_WORD, " ").trim().replace(SPACES, " ")
    }

    /** [folded], with the spaces taken out too: `l arc en ciel` becomes `larcenciel`. Artists are compared
     *  this way, so a name punctuated one way matches the same name punctuated another. */
    fun packed(words: String): String = folded(words).replace(" ", "")

    /** The title a comparison is made on: [folded] with the asides and what they hold gone. */
    fun titleKey(words: String): String = folded(ASIDES.replace(words, " "))

    /**
     * Whether an answer is about the recording [query] names.
     *
     * The title is compared with its spacing removed as well as kept, because the space in `snow drop` is not
     * part of the recording: the person's file says `Snowdrop`, the storefront says `snow drop`, and a phone
     * that could not see past the space would say it had never heard of the song. Removing the spaces costs
     * nothing that matters, either - `The Beginning` and `The Beginning of The Adventure` are still two
     * different sets of letters, and the gate still says so.
     */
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
 *
 * Two asks at most, against services that do not pace their callers the way MusicBrainz does: the search, and
 * the artwork address the search itself handed back. [pacingMs] is kept between asks of *this service* across
 * the tracks a person skips through, measured from when it was last asked rather than from the start of this
 * lookup - a limit a service states is a rate, and a phone that fetches the next recording's picture while
 * the current one plays is a phone that makes four asks inside one second if nothing spaces them.
 *
 * Every answer that is not a picture leaves null, and null is the bar's placeholder: nothing to say about a
 * service that has no such recording, and nothing to retry. Only a service that says "come back later" sets
 * an outcome worth a person's attention, and [ChainOfCoverSources] keeps even that to itself, because one
 * storefront being full says nothing about the next.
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
 *
 * Every other source in this file is asked a question about a recording and answers with a picture it
 * found somewhere else; this one is asked about a file and answers with the picture already in it. That
 * ordering is the whole of its claim on being first: a storefront answers the two names a file carries
 * and can answer with a different pressing, a different year, or another artist's best-of, and the bar
 * paints whatever arrives. The bytes inside the person's own file are the cover of the thing they are
 * listening to, they cost no radio and no second, and there is nothing to get wrong about them.
 *
 * The reading itself is [picture] so a check can stand a fixture file's bytes behind a path (see
 * [embeddedPictureOf] in `Tags.kt` for the phone's own reader, which walks an ID3v2 `APIC` frame by hand
 * and leaves the rest of the containers to the framework). A file with no picture is not a failure: it is
 * the reason there is a web chain at all, and it is answered [CoverOutcome.NONE] so the ask goes on.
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
            // A cover looked up for two names and no file has no file to read. Every other source in the
            // chain can answer that question of the names alone, so the ask is not refused - this one
            // source simply has nothing to say, and says it in the phone's own cover line.
            outcomeForChecks = CoverOutcome.NOT_ASKABLE
            return null
        }
        val bytes = try {
            picture(query.path)
        } catch (unreadable: Exception) {
            // A file the phone is playing is a file that can be opened, so this is a card pulled, a folder
            // cleared from under a track, or a decoder that refused the container. It is a missing picture.
            null
        }
        if (bytes == null || bytes.isEmpty()) return null
        outcomeForChecks = CoverOutcome.FOUND
        return bytes
    }
}

/**
 * The picture of a YouTube video: the thumbnail YouTube is already serving.
 *
 * A stream the phone plays off YouTube has a picture sitting beside it on the same content CDN, and the
 * address of that picture is made of the video's own id and nothing else - no search to gate, no service
 * to pace, no chance of a wrong album, because the frame is the video's own first frame and not the
 * answer to a question about its title.
 *
 * Two sizes are asked, in this order, and both are the video's own 16:9 shape:
 *
 *   `maxresdefault` - 1280x720, the frame the video was made of, and `404` for the videos YouTube never
 *       had a high-resolution frame for;
 *   `mqdefault` - 320x210, which answers for every video.
 *
 * The 4:3 sizes are deliberately not in the list. `hqdefault` and `sddefault` are the same frame with
 * black bars already painted across the top and bottom of it, and the phone's now-playing sheet draws
 * its own bars when a picture is wider than the room it is given - so a 4:3 answer is bars inside bars,
 * a smaller picture, and a frame that was not asked for.
 */
object YouTubeThumbs {

    const val HOST = "https://i.ytimg.com/vi"

    /** The sizes to ask, best first. Both are the video's own shape. */
    private val PICTURE_SIZES = listOf("maxresdefault", "mqdefault")

    /** The addresses one video's picture is served at, in the order to ask them. */
    fun pictureUrlsFor(videoId: String): List<String> =
        PICTURE_SIZES.map { size -> "$HOST/${videoId.trim()}/$size.jpg" }
}

/**
 * Where the picture of a video comes from. A check names one that answers from bytes it kept.
 */
fun interface ThumbSource {
    fun pictureFor(videoId: String): ByteArray?
}

/**
 * The phone's own: the thumbnail `i.ytimg.com` serves for a video id, at the biggest size that answers.
 *
 * A `404` is not an error and not an end: it is YouTube saying it never had that size for that video, and
 * the next size is asked. An ask that cannot be made at all - no signal, a CDN that will not answer -
 * ends the search, because a phone out of range of the radio is not going to reach the next address
 * either, and the bar draws its placeholder for a picture that is not there.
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

/**
 * Several services, asked in order, stopped by the first one that agrees it has the picture.
 *
 * The order is the order of the answer, not of the paperwork: the storefronts first because each answers in
 * one ask and their catalogues are the ones a person's files were bought from, MusicBrainz and the Cover Art
 * Archive last because they are four asks, paced a second apart, of a community database - and still worth
 * asking, because they are the ones with the art of the releases no storefront ever sold.
 *
 * What the chain keeps for the phone's one cover line is [reportForChecks]: a track with no picture is three
 * services that each had their own reason, and "no cover" written over all three of them is the sentence that
 * tells a person nothing they could not see. A service that throws is asked no more of than a service that
 * answers with nothing, and the next one is asked regardless - the phone is a player and not a monitor.
 */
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

    /**
     * The phone's own chain: Apple, Deezer, and MusicBrainz with the Cover Art Archive behind it.
     *
     * Built once and kept (see [SyncViewModel.coverSourcesForChecks]): the pacing each source is kept to is
     * measured across the recordings a person plays, and a chain built afresh for every track is a chain that
     * has forgotten how recently it last asked.
     */
    fun phoneSources(userAgent: String = MusicBrainz.USER_AGENT): ChainOfCoverSources = ChainOfCoverSources(
        listOf(AppleMusicCoverSource(userAgent), DeezerCoverSource(userAgent), MusicBrainzCoverSource(userAgent)),
    )
}




