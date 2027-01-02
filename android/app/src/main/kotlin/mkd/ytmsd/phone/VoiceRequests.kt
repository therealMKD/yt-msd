// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// What a person asks a phone for in words, and what the phone does with it.
package mkd.ytmsd.phone

import java.net.URLDecoder
import java.net.URLEncoder

/** Something asked of the playing that is already there, rather than a thing to go and find. */
enum class VoiceTransport {
    PLAY,
    PAUSE,
    NEXT,
    PREVIOUS,
    STOP,
}

/** A request that arrived from outside the window. */
sealed class VoiceRequest {

    /**
     * Play the recording the words name.
     * [shuffle] is the person's "on shuffle" - null means they did not say, and the session's own
     * shuffle is left exactly where the person left it.
     */
    data class PlayWords(val words: String, val shuffle: Boolean?) : VoiceRequest()

    /** Play the named collection - a chain tab's library, or one artist's files - from its first row. */
    data class PlayCollection(val name: String, val shuffle: Boolean?) : VoiceRequest()

    /** Stand on the collection and show it, and play nothing. */
    data class ShowCollection(val key: String) : VoiceRequest()

    /** Put the words to YouTube on the search tab, and leave the pick of a row to the person. */
    data class Search(val words: String) : VoiceRequest()

    /** The bar's own presses, sent from outside the window. */
    data class Transport(val action: VoiceTransport) : VoiceRequest()

    /** Turn the session's shuffle over, or stand it where the person asked. */
    data class Shuffle(val on: Boolean) : VoiceRequest()

    /** Ask what this phone is playing, and answer in the window's own words. */
    object NowPlaying : VoiceRequest()
}

/** The link a request travels in, read and written by hand - see the note on `android.net.Uri` above. */
object VoiceLinks {

    /** The scheme this app answers. Its own, so another app's link is never read as an ask of this one. */
    const val SCHEME = "ytmsd"

    const val PLAY = "play"
    const val COLLECTION = "collection"
    const val SHOW = "show"
    const val SEARCH = "search"
    const val TRANSPORT = "transport"
    const val SHUFFLE = "shuffle"
    const val NOW_PLAYING = "nowplaying"

    private const val WORDS = "words"
    private const val NAME = "name"
    private const val ACTION = "action"
    private const val ON = "on"
    private const val SHUFFLE_KEY = "shuffle"

    /** Every verb this app answers, in the order the app says them. */
    val VERBS = listOf(PLAY, COLLECTION, SHOW, SEARCH, TRANSPORT, SHUFFLE, NOW_PLAYING)

    /**
     * The request [raw] carries, or null for a link that is not this app's business - including the null
     * a window is handed when nothing linked to it, which is how an ordinary launch says nothing at all.
     */
    fun parse(raw: String?): VoiceRequest? {
        val trimmed = raw?.trim().orEmpty()
        // The slashes a link's shape usually carries are the framework's, not this app's: a person
        // writing a shortcut out by hand writes `ytmsd:play?words=neon`, and a rule that needed the two
        // of them would be a rule that refused the one shape a person is most likely to type.
        val rest = when {
            trimmed.startsWith("$SCHEME://") -> trimmed.removePrefix("$SCHEME://")
            trimmed.startsWith("$SCHEME:") -> trimmed.removePrefix("$SCHEME:")
            else -> null
        } ?: return null
        if (rest.isEmpty()) return null
        val head = rest.substringBefore('?')
        val query = queryOf(rest.substringAfter('?', ""))
        val host = head.substringBefore('/').lowercase()
        // A chain key is `ip:port:code` and carries no slash, so everything past the host is the key.
        val tail = if (head.contains('/')) head.substringAfter('/') else ""
        val shuffle = boolOf(query[SHUFFLE_KEY])
        return when (host) {
            PLAY -> query[WORDS]?.takeIf { it.isNotBlank() }?.let { VoiceRequest.PlayWords(it, shuffle) }
            COLLECTION ->
                query[NAME]?.takeIf { it.isNotBlank() }?.let { VoiceRequest.PlayCollection(it, shuffle) }
            SEARCH -> query[WORDS]?.takeIf { it.isNotBlank() }?.let { VoiceRequest.Search(it) }
            SHOW -> (query[NAME]?.takeIf { it.isNotBlank() } ?: tail.takeIf { it.isNotEmpty() })
                ?.let { VoiceRequest.ShowCollection(it) }
            TRANSPORT -> query[ACTION]?.let { action ->
                VoiceTransport.values().firstOrNull { it.name.lowercase() == action.lowercase() }
                    ?.let { VoiceRequest.Transport(it) }
            }
            SHUFFLE -> boolOf(query[ON])?.let { VoiceRequest.Shuffle(it) }
            NOW_PLAYING -> VoiceRequest.NowPlaying
            else -> null
        }
    }

    /** The link that carries [request] - what a shortcut, a widget or a future function hands over. */
    fun render(request: VoiceRequest): String = when (request) {
        is VoiceRequest.PlayWords ->
            "$SCHEME://$PLAY?$WORDS=${encode(request.words)}${shuffleTail(request.shuffle)}"
        is VoiceRequest.PlayCollection ->
            "$SCHEME://$COLLECTION?$NAME=${encode(request.name)}${shuffleTail(request.shuffle)}"
        is VoiceRequest.ShowCollection -> "$SCHEME://$SHOW?$NAME=${encode(request.key)}"
        is VoiceRequest.Search -> "$SCHEME://$SEARCH?$WORDS=${encode(request.words)}"
        is VoiceRequest.Transport -> "$SCHEME://$TRANSPORT?$ACTION=${request.action.name.lowercase()}"
        is VoiceRequest.Shuffle -> "$SCHEME://$SHUFFLE?$ON=${if (request.on) 1 else 0}"
        VoiceRequest.NowPlaying -> "$SCHEME://$NOW_PLAYING"
    }

    /** A link's query as words, decoded. A pair carrying no `=` is a key with an empty value. */
    private fun queryOf(query: String): Map<String, String> {
        if (query.isEmpty()) return emptyMap()
        return query.split('&').mapNotNull { pair ->
            val key = pair.substringBefore('=').decode()
            if (key.isEmpty()) null else key to pair.substringAfter('=', "").decode()
        }.toMap()
    }

    /** `1`/`true`/`yes`/`on` for on, `0`/`false`/`no`/`off` for off, and null for a person who did not say. */
    private fun boolOf(words: String?): Boolean? = when (words?.trim()?.lowercase()) {
        "1", "true", "yes", "on" -> true
        "0", "false", "no", "off" -> false
        else -> null
    }

    private fun String.decode(): String =
        runCatching { URLDecoder.decode(this, "UTF-8") }.getOrDefault(this)

    private fun shuffleTail(shuffle: Boolean?): String = when (shuffle) {
        null -> ""
        else -> "&$SHUFFLE_KEY=${if (shuffle) 1 else 0}"
    }

    /** A value for a link. `URLEncoder` writes a space as `+`, and `%20` is what a link shows instead. */
    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}

/**
 * One recording a person might name, inside the collection it was found in.
 * The chain travels with it because the same recording name can exist on two PCs - `Sermon 12.mp3` on
 * the study PC and on that PC's twin - and an answer that named only the file would not say whose
 * folder to stand on.
 */
data class VoiceRef(val chainKey: String, val name: String, val words: String)

/** A thing a person can name out loud: one PC's library, or one artist's files across the phone. */
data class VoiceCollection(val key: String, val label: String, val refs: List<VoiceRef>) {

    /** One artist's files, gathered across the chains, rather than one chain's library. */
    val isArtist: Boolean get() = key.startsWith(VoiceCollections.ARTIST_PREFIX)

    /** The chain a collection belongs to, and null for the artist collections that cross them. */
    val chainKey: String? get() = if (isArtist) null else key
}

/** The artist a file says it belongs to, and how the file said it. */
data class VoiceArtist(val name: String, val tagged: Boolean)

/** The collections this phone can actually name, built out of the tabs and the rows it is holding. */
object VoiceCollections {

    /** What an artist collection's key carries in front of the artist. No chain key starts that way. */
    const val ARTIST_PREFIX = "artist:"

    /**
     * The key a person asks the whole phone with, and the words the phone answers it in.
     * No chain key and no artist key can be this: a chain key is `ip:port:code`, and an artist key
     * carries [ARTIST_PREFIX] in front of the artist.
     */
    const val EVERYTHING = "everything"
    const val EVERYTHING_LABEL = "every tab"

    /**
     * The chain tabs as collections, in the order the strip shows them, then the artists.
     * Three rules.
     */
    fun forTabs(tabs: List<PlayerTab>, rowsOf: (chainKey: String) -> List<Track>): List<VoiceCollection> {
        val chains = tabs.filterNot { it.isSearch }
            .map { tab -> tab to rowsOf(tab.key).filter { it.isOnPhone } }
        val libraries = chains.map { (tab, rows) ->
            VoiceCollection(tab.key, tab.label, rows.map { VoiceRef(tab.key, it.name, wordsOf(it)) })
        }
        val owned = chains.flatMap { (tab, rows) ->
            rows.mapNotNull { row ->
                artistOf(row)?.let { artist -> artist to VoiceRef(tab.key, row.name, wordsOf(row)) }
            }
        }
        val artists = owned.groupBy({ VoiceResolver.normalize(it.first.name) }, { it }).map { (said, pairs) ->
            // One artist, however many ways the files spell it: `Adéla` in a tag and `ADÉLA` at the
            // front of a name are one person's files, and two collections a quarter apart is a person
            // choosing between spellings out loud.
            val spelling = pairs.map { it.first }.sortedWith(
                compareByDescending<VoiceArtist> { it.tagged }
                    .thenBy { it.name.length }
                    .thenBy { it.name }
            ).first()
            VoiceCollection(ARTIST_PREFIX + said, spelling.name, pairs.map { it.second }.distinct())
        }.sortedBy { VoiceResolver.normalize(it.label) }
        return libraries + artists
    }

    /**
     * Every chain's held files as the one collection a person calls [EVERYTHING], or null when the phone
     * is holding nothing at all - which is a sync that has not run rather than a wrong name.
     */
    fun everything(collections: List<VoiceCollection>): VoiceCollection? {
        val refs = collections.filterNot { it.isArtist }.flatMap { it.refs }
        return if (refs.isEmpty()) null else VoiceCollection(EVERYTHING, EVERYTHING_LABEL, refs)
    }

    /**
     * The artist this file says it belongs to, or null when the file does not say.
     * The tag first, because a tag is the file's own answer.
     */
    fun artistOf(track: Track): VoiceArtist? {
        val tagged = track.tags.artist.trim()
        if (tagged.isNotEmpty()) return VoiceArtist(tagged, tagged = true)
        val stem = ChainSync.plainName(track.name)
        if (track.tags.title.isNotEmpty() || !stem.contains(" - ")) return null
        val named = stem.substringBefore(" - ").trim()
        return if (named.isEmpty()) null else VoiceArtist(named, tagged = false)
    }

    /** Everything the recording answers to: its name, its name without the extension, and its tags. */
    fun wordsOf(track: Track): String = listOf(
        track.name, ChainSync.plainName(track.name), track.tags.artist, track.tags.title,
        track.tags.label(track.name),
    ).filter { it.isNotBlank() }.joinToString(" ")
}

/** What the words came to. */
sealed class VoiceChoice {

    /** One recording. The collection it came out of says which chain's folder to stand on. */
    data class Recording(val collection: VoiceCollection, val ref: VoiceRef, val score: Int) : VoiceChoice()

    /** A named set of them - a chain's library, or one artist's files. */
    data class Named(val collection: VoiceCollection, val score: Int) : VoiceChoice()

    /** Nothing on this phone answers. The caller says so out loud rather than playing a guess. */
    object Nothing : VoiceChoice()
}

/** The words a person says, and the thing on this phone they mean. */
object VoiceResolver {

    /** A name that is the words and nothing else. */
    const val EXACT = 100

    /** A name that begins with the words - "neon" answering "Neon (Live)". */
    const val STARTS = 80

    /** A name that carries the words somewhere in it. */
    const val CARRIES = 60

    /** Every word said turns up in the name, in any order - the way a person says a title backwards. */
    const val WORDS = 40

    /** One word of several turns up. Kept, so a near miss is nearer than nothing. */
    const val SOME = 10

    /**
     * The words as this rule reads them: lower case, every character that is not a letter or a digit a
     * space, runs of spaces one space, nothing at either end.
     */
    fun normalize(words: String): String = buildString {
        var space = false
        for (character in words.lowercase()) {
            if (character.isLetterOrDigit()) {
                if (isNotEmpty() && space) append(' ')
                append(character)
                space = false
            } else if (isNotEmpty()) {
                space = true
            }
        }
    }

    /** How well [against] answers [words], both already [normalize]d. Zero answers nothing. */
    fun score(words: String, against: String): Int {
        if (words.isEmpty() || against.isEmpty()) return 0
        return when {
            against == words -> EXACT
            against.startsWith("$words ") -> STARTS
            against.contains(words) -> CARRIES
            else -> {
                val said = words.split(' ').toSet()
                val here = against.split(' ').toSet()
                when {
                    said.all { it in here } -> WORDS
                    said.any { it in here } -> SOME
                    else -> 0
                }
            }
        }
    }

    /**
     * The thing [words] names, out of [collections].
     * A collection named exactly is the better answer, because "play the worship playlist" over a file
     * called `Worship.mp3` is a person playing their playlist and not that one file.
     */
    fun choose(words: String, collections: List<VoiceCollection>): VoiceChoice {
        val said = normalize(words)
        if (said.isEmpty()) return VoiceChoice.Nothing
        var named: VoiceChoice.Named? = null
        var picked: VoiceChoice.Recording? = null
        for (collection in collections) {
            val onLabel = score(said, normalize(collection.label))
            if (onLabel == EXACT) return VoiceChoice.Named(collection, onLabel)
            val bestLabel = named?.let { normalize(it.collection.label) } ?: ""
            if (wins(onLabel, named?.score ?: 0, normalize(collection.label), bestLabel)) {
                named = VoiceChoice.Named(collection, onLabel)
            }
            for (ref in collection.refs) {
                val onRef = score(said, normalize(ref.words))
                val bestName = picked?.let { normalize(it.ref.name) } ?: ""
                if (wins(onRef, picked?.score ?: 0, normalize(ref.name), bestName)) {
                    picked = VoiceChoice.Recording(collection, ref, onRef)
                }
            }
        }
        picked?.takeIf { it.score > 0 }?.let { return it }
        named?.takeIf { it.score > 0 }?.let { return it }
        return VoiceChoice.Nothing
    }

    /** Does [score] beat `best`, taking the shorter and then the alphabet when it only ties? */
    private fun wins(score: Int, best: Int, words: String, bestWords: String): Boolean {
        if (score <= 0 || score < best) return false
        if (score > best) return true
        if (bestWords.isEmpty()) return words.isNotEmpty()
        return words.length < bestWords.length || (words.length == bestWords.length && words < bestWords)
    }
}

/**
 * What the phone says about an ask, in the window's own voice.
 * A press on the bar is felt; an ask from outside the window is only heard.
 */
object VoiceWords {

    /** The one recording that was found, and the collection it came out of. */
    fun playingWords(recording: String, from: String): String = "Playing $recording from $from."

    /** A named set: its first row, or a shuffle's first draw, is what starts. */
    fun namedWords(label: String, shuffle: Boolean): String =
        if (shuffle) "Playing $label on shuffle." else "Playing $label from the top."

    /** The words answered nothing on this phone, so the phone's own YouTube search takes them. */
    fun nothingWords(words: String): String =
        "Nothing on the phone answers to \"$words\" - searching YouTube instead."

    /** Words the person pointed at YouTube on purpose. */
    fun searchingWords(words: String): String = "Searching YouTube for \"$words\". Tap a row to play it."

    /** A named set the phone holds no files of, which is a sync that has not run rather than a wrong name. */
    fun emptyWords(label: String): String = "Nothing from $label is on the phone yet - sync it first."

    /** Words that name no collection at all, which is not the same as a collection with nothing in it. */
    fun nothingNamedWords(name: String): String = "Nothing on the phone is called \"$name\"."

    /** A tab the strip does not have. Only a chain's tab has a tab; an artist's files do not. */
    fun noTabWords(name: String): String = "There is no tab for \"$name\"."

    /**
     * The middle button, said out loud.
     * The only transport ask the window has no sentence of its own for: the file that starts names
     * itself on the line, and the app has always said who stopped the playing.
     */
    val pausedWords = "Paused."

    /** A tab stood in front of the person, which is the whole of what the ask asked for. */
    fun shownWords(label: String): String = "Showing $label."

    /** What this phone is playing, in the now-playing sheet's own two sentences. */
    fun nowPlayingWords(what: String, upNext: String): String =
        PlaybackWords.nowPlayingWords(what) + " " + PlaybackWords.upNextWords(upNext)

    /** Shuffle, in the words the shuffle's own press says it in. */
    fun shuffleWords(shuffled: Boolean, acrossTabs: Boolean): String =
        PlaybackWords.shuffleWords(shuffled, acrossTabs)

    /** A row the phone answered with and does not actually hold, which the person needs to hear. */
    val notOnPhoneWords = "That recording is not on the phone yet - press its row to take it."
}

/**
 * The asks this app answers from outside itself, written down in one place.
 * Every way of asking is a link, and every link is read by [VoiceLinks] - a launcher shortcut, a press
 * in another app, the phone's own assistant today, and whatever the phone's own function-calling turns
 * out to want tomorrow.
 */
object VoiceAsks {

    /** One thing a person can ask, in the shape they write it and the words the app does it in. */
    data class Ask(val shape: String, val does: String)

    /** Every ask, in the order the app says them. */
    fun asks(): List<Ask> = listOf(
        Ask(
            "ytmsd://play?words=<name>",
            "play the recording those words come to - or the phone's own YouTube search, when nothing here answers",
        ),
        Ask("ytmsd://play?words=<name>&shuffle=1", "the same, with the session put on shuffle first"),
        Ask(
            "ytmsd://collection?name=<set>",
            "a whole named set - one tab's library, one artist's files across the phone, or `everything` " +
                "for every file this phone is holding - from its first row",
        ),
        Ask("ytmsd://show?name=<tab>", "a tab, put in front of the person, with the sound left where it was"),
        Ask("ytmsd://search?words=<words>", "the YouTube search, with the words typed in and nothing played"),
        Ask(
            "ytmsd://transport?action=<action>",
            "play, pause, next, previous or stop - the play bar's own presses, from outside the bar",
        ),
        Ask("ytmsd://shuffle?on=<1 or 0>", "shuffle on or off, which is the bar's square and nothing else"),
        Ask("ytmsd://nowplaying", "what this phone is playing and what comes next, said out loud"),
    )

    /** Every ask as one line of the Settings page: its shape, and what pressing it would do. */
    fun shapes(): String = asks().joinToString("\n") { it.shape }

    /** The asks as sentences, for a page or a screen reader that has room for them. */
    fun sentences(): String = asks().joinToString("\n") { "${it.shape} - ${it.does}" }
}