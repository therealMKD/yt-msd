// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// Where the phone finds an album cover: the public web's two music services, asked in order.
//
// The app has no album tag to work from, so it does not ask a file what album it is on. It asks the two names
// it is certain of - the artist and the title, which is the pair every row of the player names itself by -
// and lets the web answer which release they belong to. The chain is three questions:
//
//     1. MusicBrainz: which recording is this artist's this title?  (a search)
//     2. MusicBrainz: which releases is that recording on?          (a lookup with inc=releases)
//     3. Cover Art Archive: the front picture of that release, at 250 px.
//
// Three recordings and three releases of each are tried, in the order the search ranked them, and then the
// phone has no cover for the track and says so by drawing its own placeholder. That is the whole of the
// ambition: the phone is not a tag editor and not a music database, it is a player that would like the picture
// of the thing it is playing.
//
// Two rules the services state and this code obeys. MusicBrainz asks for a meaningful User-Agent naming the
// app, and answers 503 to a caller that comes too fast, which is why every cover request runs on the view
// model's one worker thread, one at a time, inside the timeouts. The Cover Art Archive's front endpoints do
// not answer with a picture: they answer with a redirect to archive.org, over a different scheme (https to
// http) than a Java connection follows by itself, so the redirect is read out of the `Location` header and
// asked again, by hand, up to [MAX_HOPS] times.
//
// The parsing functions and the URL builders are `internal` and take strings, because the answers these
// services give are fixed and can be kept in a check. A check that has to reach the network to know what a
// JSON shape means is a check that fails when a service is down, on a build machine that has no business
// asking a music database anything.
package mkd.ytmsd.phone

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONException
import org.json.JSONObject

/** What the phone asks a cover for: the two names it knows the recording by, and the file it is the cover of. */
class CoverQuery(val artist: String, val title: String, val path: String = "") {

    /**
     * The title is the ask. A cover is best found by two names, and a good many of the files this phone plays
     * carry a title and no artist - a downloader's name, an album ripped without one - and a phone that refused
     * those files asked about a recording it has the words for and found none. MusicBrainz answers a
     * `recording:` search on its own, so the name that is there is asked, and the name that is not is left out.
     */
    val isAskable: Boolean get() = title.isNotBlank()

    /**
     * Whether a source can be answered from the file itself rather than from the two names.
     *
     * Only the phone's own file knows its own bytes: a search service is asked about a recording by its
     * names and cannot be asked about a file at all, so a source that reads the file has nothing to do
     * when no file was named ([EmbeddedCoverSource]).
     */
    val namesAFile: Boolean get() = path.isNotBlank()
}

/**
 * Where album covers come from. A check names one that answers from a fixture it kept.
 *
 * A source is asked one question and answers with a picture or with nothing. The two names beside it are for
 * the phone's own log and for the person reading it over a cable: [name] says which service a line is about,
 * and [outcomeForChecks] says why a service that gave no picture gave no picture - which is the difference
 * between a recording nobody ever photographed and a service that has told this app to come back later.
 */
interface CoverSource {

    /** What this service is called in the phone's own cover line. Empty is a source with no service behind
     *  it, which is what a check's stub is. */
    val name: String get() = ""

    /** The front cover of this recording, in image bytes, or null when there is no cover to be had. */
    fun coverFor(query: CoverQuery): ByteArray?

    /** How the last ask ended. A source that has nothing to say about it is a source that found nothing. */
    val outcomeForChecks: CoverOutcome get() = CoverOutcome.NONE
}

/** The MusicBrainz web service, in the two calls a cover needs. */
object MusicBrainz {

    /**
     * The name every cover ask arrives with: this app, its build, and an address the people who run the
     * services can reach. MusicBrainz asks for it in words, and answers 503 to a caller that arrives unnamed.
     */
    const val USER_AGENT = "yt-msd-phone/3.5 (https://github.com/therealMKD/yt-msd)"

    /** The word this app writes its cover lines under, in the phone's own log and in its tags. */
    const val TAG = "yt-msd-cover"

    /** The answer that says "ask again later": the web's own, and MusicBrainz's when it is at its limit. */
    const val RATE_LIMITED = 429
    const val SERVICE_UNAVAILABLE = 503

    /** Whether a code says the service is at its limit, and an app that asks again is only in the way. */
    fun isRateLimited(code: Int): Boolean = code == RATE_LIMITED || code == SERVICE_UNAVAILABLE

    /** This app, named for a build, in the shape the web's music services ask to be named in. */
    fun userAgentFor(version: String): String = "yt-msd-phone/$version (https://github.com/therealMKD/yt-msd)"

    /** The name this app arrives with when a build's number is not to hand. */
    fun withUserAgent(version: String): String = userAgentFor(version)

    /** The line the phone writes about a cover it looked for: the recording, and the answer it got. */
    fun logLine(artist: String, title: String, found: Boolean): String =
        "$TAG: ${artist.trim()} - ${title.trim()}: ${if (found) "cover" else "no cover"}"

    fun logLine(query: CoverQuery, found: Boolean): String = logLine(query.artist, query.title, found)

    /**
     * The line the phone writes about the picture of a video: the video, and whether its thumbnail
     * arrived. Named apart from [logLine] because a video is not a recording with two names to write:
     * its picture is its own frame, fetched by its own id (see [YouTubeThumbs]).
     */
    fun videoLogLine(videoId: String, found: Boolean): String =
        "$TAG: video $videoId: ${if (found) "thumbnail" else "no thumbnail"}"

    /** The tag a cover answer is written as, in the words the phone writes its tags in. */
    fun tagWords(artist: String, title: String, found: Boolean): String =
        "#" + (if (found) "cover" else "no-cover") + ": ${artist.trim()} - ${title.trim()}"

    fun tagWords(query: CoverQuery, found: Boolean): String = tagWords(query.artist, query.title, found)

    /**
     * The bytes a cover answer carries, and null when the answer is not a cover: an ask that named no
     * recording, an answer with nothing in it. A cover is a picture, so the empty answer a service gives
     * when it has nothing to say is not one.
     */
    fun bytesOf(query: CoverQuery, bytes: ByteArray?): ByteArray? =
        if (!query.isAskable || bytes == null || bytes.isEmpty()) null else bytes

    /**
     * The search service.
     *
     * This used to be `ws/1`, and the v1 search service is gone: `musicbrainz.org/ws/1/recording/?query=`
     * answers `410 Gone`, which is neither a redirect, nor a picture, nor "ask again later" - it is an answer
     * a cover lookup has nothing to do with, so every cover ask died on its first hop and every bar drew its
     * placeholder. The phone's own log said exactly that, on every track, forever: `no cover`.
     *
     * The search and the lookup are therefore both the v2 web service, which answers a
     * `recording/?fmt=json&query=` search with the same `recordings` array the search parser already reads and
     * answers `recording/<id>?fmt=json&inc=releases` with the releases of it. One host, one version, and the
     * pacing the service states covers both asks the same way it always did.
     */
    const val SEARCH_HOST = "https://musicbrainz.org/ws/2"

    /** The lookup service, which is where a recording's releases are read. */
    const val LOOKUP_HOST = "https://musicbrainz.org/ws/2"

    /** How many of the search's ranked answers are tried, and how many releases of each of them. */
    const val RECORDING_TRIES = 3
    const val RELEASE_TRIES = 3

    /**
     * The gap between one ask of MusicBrainz and the next, in milliseconds.
     *
     * The service's own published limit is one request a second, and it answers a caller over that limit with
     * 503 - "you are at the limit, come back later". A cover is four asks at least and ten at most, so a chain
     * asked as fast as a thread can ask it is a chain that spends its first second well and its second in 503s,
     * which is a bar with no picture on a phone with a signal and a full database of covers behind the answer.
     * The asks are spaced by the limit the service states.
     */
    const val PACING_MS = 1_100

    /** The line this phone writes when a track names no recording it can ask a cover for. */
    fun noNameLine(trackName: String): String = "no cover for $trackName - the file names no recording to ask about"

    /**
     * The line this phone writes when it gave up asking for a cover because the person has moved on.
     *
     * It is written because the alternative is silence: a bar with no picture and a log with nothing in it is
     * a person left wondering whether the phone looked at all. It looked, and the recording it looked for is
     * no longer the recording anybody is hearing.
     */
    fun stoppedLine(trackName: String): String = "stopped asking for a cover of $trackName - the phone has moved on"

    /**
     * The search's own words: the names the file carries, quoted, on the fields that carry them.
     *
     * The artist clause is left out when the file carries no artist - `recording:"Yesterday"` on its own is a
     * search MusicBrainz answers, and an empty `artist:""` is a clause that matches nothing and answers the
     * search with nothing.
     */
    fun queryFor(query: CoverQuery): String = buildString {
        if (query.artist.isNotBlank()) append("artist:\"${query.artist.trim()}\" ")
        append("recording:\"${query.title.trim()}\"")
    }

    fun searchUrlFor(query: CoverQuery): String =
        "$SEARCH_HOST/recording/?fmt=json&limit=$RECORDING_TRIES&query=" + encode(queryFor(query))

    fun recordingLookupUrlFor(musicBrainzId: String): String =
        "$LOOKUP_HOST/recording/$musicBrainzId?fmt=json&inc=releases"

    private fun encode(words: String): String = URLEncoder.encode(words, "UTF-8")
}

/** The Cover Art Archive, which has the pictures MusicBrainz's releases point at. */
object CoverArt {

    const val HOST = "https://coverartarchive.org"

    /** The Archive's 250 px size: a phone's cover pane is a few hundred pixels wide, and the Archive's 1200 px
     *  picture is a picture for a desktop, and bytes a phone has no use for. */
    const val SIZE = 250

    /** The front picture of a release. The Archive answers this with a redirect, and not with bytes. */
    fun frontUrlFor(releaseMbid: String): String = "$HOST/release/$releaseMbid/front-$SIZE"

    /** The Archive's own listing of a release's pictures, with the sizes it can serve. */
    fun listingUrlFor(releaseMbid: String): String = "$HOST/release/$releaseMbid"
}

/** The recordings a search answered with, in the order it ranked them. */
internal fun recordingsOf(searchJson: String): List<String> = try {
    val hits = JSONObject(searchJson).optJSONArray("recordings")
    hits?.let { items ->
        (0 until items.length()).mapNotNull { items.optJSONObject(it) }
            .mapNotNull { it.optString("id").takeIf(String::isNotBlank) }
    } ?: emptyList()
} catch (bad: JSONException) {
    emptyList()
}

/** The releases a recording lookup names, in the order MusicBrainz lists them. */
internal fun releaseIdsOf(lookupJson: String): List<String> = try {
    val releases = JSONObject(lookupJson).opt("releases")
    // A lookup answers with `releases` as an object carrying a `release` array; a search answers with
    // `releases` as the array itself. Both are read, because both are answers this code asks for.
    val listed = when (releases) {
        is JSONObject -> releases.optJSONArray("release")
        is org.json.JSONArray -> releases
        else -> null
    }
    listed?.let { items ->
        (0 until items.length()).mapNotNull { items.optJSONObject(it) }
            .mapNotNull { it.optString("id").takeIf(String::isNotBlank) }
    } ?: emptyList()
} catch (bad: JSONException) {
    emptyList()
}

/**
 * The 250 px picture of the front image in an Archive listing.
 *
 * The Archive marks its front picture with `front: true`, and its types with `Front`; a listing with neither
 * marking is a listing whose first picture is the only picture it has, and is used as the front - the way a
 * person who has one cover for an album means that cover to be the front of it.
 */
internal fun frontThumbOf(coversJson: String): String? = try {
    val images = JSONObject(coversJson).optJSONArray("images")
    val listed = images?.let { items -> (0 until items.length()).mapNotNull { items.optJSONObject(it) } }
    val front = listed?.firstOrNull { it.optBoolean("front") }
        ?: listed?.firstOrNull { item ->
            val types = item.optJSONArray("types")
            types != null && (0 until types.length()).map { types.optString(it) }.contains("Front")
        }
        ?: listed?.firstOrNull()
    val thumbs = front?.optJSONObject("thumbnails")
    thumbs?.optString("250")?.takeIf(String::isNotBlank)
        // `small` is the Archive's deprecated name for the same 250 px picture; a listing written in the old
        // names has the picture this app wants under it.
        ?: thumbs?.optString("small")?.takeIf(String::isNotBlank)
        ?: front?.optString("image")?.takeIf(String::isNotBlank)
} catch (bad: JSONException) {
    null
}

/**
 * One answer from the web, in the shape the cover chain works in: the code, the bytes it carried, and the
 * address an answer that points elsewhere points at.
 *
 * An answer is kept this way so the chain can be walked with no connection in it: the code the Cover Art
 * Archive answers its front address with, the scheme change it answers with, and the code that says "ask
 * again later" are all read out of this, so a check can stand a whole web behind a cover lookup.
 */
class CoverAnswer(val code: Int, val bytes: ByteArray?, val location: String?)

/** How a cover ask ended. The words the phone writes its cover lines in are made from these. */
enum class CoverOutcome { FOUND, NONE, RATE_LIMITED, NOT_ASKABLE }

/**
 * One ask of the web, on the phone's own connection, answered as a [CoverAnswer]. Redirects are not followed
 * here: [MusicBrainzCoverSource] walks them, so the scheme change the Cover Art Archive answers with is seen
 * and not swallowed. An ask that cannot be made at all - no signal, an address that will not answer - is a
 * null, which is the same non-event the bar draws its placeholder for.
 */
internal fun openOnTheWeb(url: String, userAgent: String, connectMs: Int, readMs: Int): CoverAnswer? = try {
    val conn = URL(url).openConnection() as HttpURLConnection
    conn.requestMethod = "GET"
    conn.setRequestProperty("User-Agent", userAgent)
    conn.setRequestProperty("Accept", "application/json")
    conn.instanceFollowRedirects = false
    conn.connectTimeout = connectMs
    conn.readTimeout = readMs
    val code = conn.responseCode
    val payload = if (code in 300..399) null else runCatching { conn.inputStream.readBytes() }.getOrNull()
    val location = conn.getHeaderField("Location")
    conn.disconnect()
    CoverAnswer(code, payload, location)
} catch (web: Exception) {
    null
}

/**
 * One ask of the web for a picture rather than for words.
 *
 * [openOnTheWeb] asks to be answered with json, which is the right thing to say to a search service and
 * the wrong thing to say to a picture CDN. The timeouts and the named User-Agent are the same. The one
 * difference beyond the `Accept` line is that redirects are followed: a thumbnail is served from a CDN
 * that moves its hosts about behind one address, and a picture answer that arrives at a different
 * address is still the same picture - unlike a Cover Art Archive front address, whose hop is read by
 * hand because it hops between two schemes a connection will not follow itself.
 */
internal fun openImageOnTheWeb(url: String, connectMs: Int, readMs: Int): CoverAnswer? = try {
    val conn = URL(url).openConnection() as HttpURLConnection
    conn.requestMethod = "GET"
    conn.setRequestProperty("User-Agent", MusicBrainz.USER_AGENT)
    conn.setRequestProperty("Accept", "image/*")
    conn.instanceFollowRedirects = true
    conn.connectTimeout = connectMs
    conn.readTimeout = readMs
    val code = conn.responseCode
    val payload = if (code in 300..399) null else runCatching { conn.inputStream.readBytes() }.getOrNull()
    val location = conn.getHeaderField("Location")
    conn.disconnect()
    CoverAnswer(code, payload, location)
} catch (web: Exception) {
    null
}

/**
 * The public web's answer, in the three questions above.
 *
 * Every answer that is not a picture is a null, and a null is the bar drawing its placeholder: a track whose
 * artist is not in MusicBrainz, a release with no pictures on it, a phone out of range of the radio, a service
 * that answered 503 - all of them are the same non-event, and none of them is a thing to tell a person who is
 * listening to music. The app does not report a failed cover, in the way it does not report a failed warm ping.
 *
 * [userAgent] is the string MusicBrainz asks a caller to name itself with. It carries this app's name, its
 * build's version, and the project's address, because the ask is that a service under load can reach the people
 * making the calls.
 */
class MusicBrainzCoverSource(
    val userAgent: String = MusicBrainz.USER_AGENT,
    private val connectMs: Int = 10_000,
    private val readMs: Int = 15_000,
    /** The asking itself, so a check can stand in for the web; see [openOnTheWeb]. */
    private val open: (url: String, userAgent: String) -> CoverAnswer? = { url, agent ->
        openOnTheWeb(url, agent, connectMs, readMs)
    },
    /** The gap between one ask and the next. A check sets it to nothing; a phone keeps the service's limit. */
    private val pacingMs: Int = MusicBrainz.PACING_MS,
    /** The waiting itself, so a check can count the gaps without living through them. */
    private val pause: (millis: Long) -> Unit = { millis -> Thread.sleep(millis) },
) : CoverSource {

    /** The word the phone's cover line calls this service by, when three of them were asked in order. */
    override val name: String get() = "musicbrainz"

    /**
     * How the last ask ended. A check reads this; the bar reads the cover. It is here because "there is no
     * cover for this recording" and "the service is at its limit" both leave the bar with no picture, and
     * only one of them means the phone should stop asking.
     */
    override var outcomeForChecks: CoverOutcome = CoverOutcome.NONE
        private set

    /** Whether the last ask was answered with "ask again later". */
    private var rateLimited = false

    /** How many asks of the web the cover now being looked up has made. The gap is between them. */
    private var asks = 0

    /**
     * The service's own limit, kept between the asks of one cover.
     *
     * The first ask of a cover needs no gap before it; every ask after it is separated from the one before by
     * [pacingMs], which is the one-second limit MusicBrainz states. A check that counts the gaps sets
     * [pacingMs] to nothing and passes a [pause] of its own.
     */
    private fun pace() {
        asks++
        if (asks > 1 && pacingMs > 0) pause(pacingMs.toLong())
    }

    override fun coverFor(query: CoverQuery): ByteArray? {
        rateLimited = false
        asks = 0
        if (!query.isAskable) {
            outcomeForChecks = CoverOutcome.NOT_ASKABLE
            return null
        }
        val search = text(MusicBrainz.searchUrlFor(query)) ?: return finished()
        for (recordingId in recordingsOf(search).take(MusicBrainz.RECORDING_TRIES)) {
            if (rateLimited) return finished()
            val lookup = text(MusicBrainz.recordingLookupUrlFor(recordingId)) ?: continue
            for (release in releaseIdsOf(lookup).take(MusicBrainz.RELEASE_TRIES)) {
                if (rateLimited) return finished()
                // The front endpoint answers with a redirect, which [bytes] walks. A release with no front
                // picture answers 404, and the listing says what the release has instead.
                val direct = bytes(CoverArt.frontUrlFor(release))
                if (direct != null && direct.isNotEmpty()) {
                    outcomeForChecks = CoverOutcome.FOUND
                    return MusicBrainz.bytesOf(query, direct)
                }
                val listing = text(CoverArt.listingUrlFor(release)) ?: continue
                val picture = frontThumbOf(listing) ?: continue
                val kept = bytes(picture)
                if (kept != null && kept.isNotEmpty()) {
                    outcomeForChecks = CoverOutcome.FOUND
                    return MusicBrainz.bytesOf(query, kept)
                }
            }
        }
        return finished()
    }

    /** The end of an ask that found no picture: a service at its limit says so, a cover not there is quiet. */
    private fun finished(): ByteArray? {
        outcomeForChecks = if (rateLimited) CoverOutcome.RATE_LIMITED else CoverOutcome.NONE
        return null
    }

    private fun text(url: String): String? = bytes(url)?.toString(Charsets.UTF_8)

    /**
     * The bytes at an address, and null when it cannot be asked, is not answered with the address's own
     * answer, is answered with "ask again later", or cannot be read.
     *
     * Redirects are walked here, by hand and not left to the connection: the Cover Art Archive answers from
     * https with a redirect to an http address at archive.org, and a Java connection will not cross that
     * scheme on its own, which leaves a caller holding a 307 and no picture. [MAX_HOPS] is the guard against
     * an answer that keeps pointing - a phone's radio is not a maze to be walked around.
     */
    private fun bytes(url: String): ByteArray? {
        var at = url
        var hop = 0
        while (hop++ <= MAX_HOPS) {
            pace()
            val answer = open(at, userAgent) ?: return null
            if (answer.code in 300..399) {
                val next = answer.location
                if (next.isNullOrBlank()) return null
                // A `Location` is often a bare path, so it is read against the address that answered it.
                at = URL(URL(at), next).toString()
                continue
            }
            // A service at its limit is answered once and not asked again: an app that keeps calling a
            // server that has told it to come back later is what makes the server say it to everyone.
            if (MusicBrainz.isRateLimited(answer.code)) {
                rateLimited = true
                return null
            }
            return if (answer.code == HttpURLConnection.HTTP_OK) answer.bytes else null
        }
        return null
    }

    companion object {

        /** The most redirects one answer is allowed to point through. */
        const val MAX_HOPS = 5

        /** The gap this source keeps between its asks, as built by a phone that passes nothing. */
        const val DEFAULT_PACING_MS = MusicBrainz.PACING_MS

        /**
         * The name this app calls the web's music services with, in the shape they ask to be named in: the app,
         * the build, and an address the people who run the services can reach.
         */
        fun userAgentFor(version: String): String =
            "yt-msd-phone/$version (https://github.com/therealMKD/yt-msd)"
    }
}


