// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The two storefronts a cover is asked of, the gate an answer is taken through, and the chain that asks them
// in order.
//
// The web is stood in for by a table of addresses, as it is for MusicBrainz (see [MusicBrainzTest]). None of
// these checks reaches the network: the answers the app has to survive are the ones a search gives when it has
// not been asked for exactly what it was asked for - a cover band first, another song by the same artist
// second, a service at its limit third - and those answers are written down here rather than hoped for from a
// server. The names in the fixtures are the ones the phone's own searches answered with, copied out of the
// real answers of both storefronts.
//
//   W1   the two search addresses carry both names, encoded once
//   W2   a recording named by no artist is searched by its title alone
//   W3   Apple's picture address is its own answer at the phone's size
//   W4   the answers are read with the artist, the title and the album's artwork
//   W5   Deezer falls back through the sizes it names
//   W6   an answer that is not json is an answer with nothing in it
//   W7   accents, case and punctuation come off before anything is compared
//   W8   the same band punctuated two ways is the same band
//   W9   another song by the same artist is not this song
//   W10  the same song by somebody else is not this song
//   W11  a remaster's aside does not make a different recording
//   W12  a longer title is a different recording
//   W13  the best answer is the first that agrees, not the first that came
//   W14  a recording named by no artist is matched on its title
//   W15  the ask is the search, then the picture the search named, and nothing else
//   W16  an answer nothing agrees with asks nothing further
//   W17  a service at its limit is left alone, and says so
//   W18  the chain asks the next service when the first has nothing, and says which had what
//   W19  the chain stops at the first service that has the picture
//   W20  a service that throws does not stop the chain
//   W21  the phone's own chain is Apple, Deezer, and MusicBrainz in that order
//   W22  the cover inside a file is the cover answered, read from the file the query names
//   W23  a source with no picture says so in the way that lets the ask go on
//   W24  a file that carries its cover is never asked of a storefront
//   W25  a video's picture is its own thumbnail, at the two sizes that are the video's shape
//   W26  a video with no frame at the best size falls to the next, and a silent web is asked once
package mkd.ytmsd.phone

import java.net.HttpURLConnection
import java.net.URLEncoder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtworkTest {

    private val picture = byteArrayOf(9, 8, 7, 6)
    private val query = CoverQuery("Adele", "Rolling in the Deep")

    /** The web a storefront check stands behind: answers out of a table, and every address it was asked. */
    private class FakeWeb(val answers: MutableMap<String, CoverAnswer?> = mutableMapOf()) {
        val asked = mutableListOf<String>()
        val agents = mutableListOf<String>()

        fun open(url: String, userAgent: String): CoverAnswer? {
            asked.add(url)
            agents.add(userAgent)
            return answers[url]
        }
    }

    /** A source with no pacing in it, so a check counts its asks instead of living through their spacing. */
    private fun apple(web: FakeWeb): WebAskCoverSource = AppleMusicCoverSource(open = web::open, pacingMs = 0L)

    private fun deezer(web: FakeWeb): WebAskCoverSource = DeezerCoverSource(open = web::open, pacingMs = 0L)

    private fun ok(body: String) = CoverAnswer(HttpURLConnection.HTTP_OK, body.toByteArray(), null)

    /** An Apple search answer, in the shape Apple answers with, holding the artist/title pairs named. */
    private fun appleBody(vararg hits: Pair<String, String>): String = hits.joinToString(
        prefix = """{"resultCount":${hits.size},"results":[""",
        postfix = "]}",
    ) { (artist, title) ->
        """{"artistName":"$artist","trackName":"$title",""" +
            """"artworkUrl100":"https://mzstatic.example/${title.replace(" ", "_")}/100x100bb.jpg"}"""
    }

    /** A Deezer search answer, in the shape Deezer answers with, holding artist/title/artwork triples. */
    private fun deezerBody(vararg hits: Triple<String, String, String>): String = hits.joinToString(
        prefix = """{"data":[""",
        postfix = "]}",
    ) { (artist, title, art) ->
        """{"title":"$title","artist":{"name":"$artist"},""" +
            """album:{"cover_big":"$art","cover_xl":"$art","cover_medium":"$art"}}"""
    }

    // -- the addresses, and the answers that come back over them ---------------------------

    @Test
    fun `the two search addresses carry both names, encoded once`() {
        val asked = CoverQuery("L'Arc~en~Ciel", "Honey")
        val encoded = URLEncoder.encode("L'Arc~en~Ciel - Honey", "UTF-8")
        assertEquals(
            "https://itunes.apple.com/search?entity=song&limit=5&term=$encoded",
            AppleMusic.searchUrlFor(asked),
        )
        assertEquals("https://api.deezer.com/search?q=$encoded&limit=5", Deezer.searchUrlFor(asked))
    }

    @Test
    fun `a recording named by no artist is searched by its title alone`() {
        val encoded = URLEncoder.encode("Yesterday", "UTF-8")
        assertEquals(
            "https://itunes.apple.com/search?entity=song&limit=5&term=$encoded",
            AppleMusic.searchUrlFor(CoverQuery("", "Yesterday")),
        )
    }

    @Test
    fun `apples picture address is its own answer at the phone size`() {
        val served = "https://is1-ssl.mzstatic.com/image/thumb/Music221/v4/eb/191404113868.png/100x100bb.jpg"
        assertEquals(
            "https://is1-ssl.mzstatic.com/image/thumb/Music221/v4/eb/191404113868.png/600x600bb.jpg",
            AppleMusic.pictureUrlFor(served),
        )
    }

    @Test
    fun `the answers are read with the artist, the title and the album s artwork`() {
        val fromApple = AppleMusic.hitsOf(appleBody("Adele" to "Rolling in the Deep"))
        assertEquals(1, fromApple.size)
        assertEquals("Adele", fromApple.first().artist)
        assertEquals("Rolling in the Deep", fromApple.first().title)
        assertTrue(
            "the artwork address is the one the phone asks, at its own size",
            fromApple.first().pictureUrl.endsWith("/600x600bb.jpg"),
        )
        val fromDeezer = Deezer.hitsOf(deezerBody(Triple("L'Arc-en-Ciel", "HONEY", "https://cdn.example/500.jpg")))
        assertEquals("L'Arc-en-Ciel", fromDeezer.single().artist)
        assertEquals("HONEY", fromDeezer.single().title)
        assertEquals("https://cdn.example/500.jpg", fromDeezer.single().pictureUrl)
    }

    @Test
    fun `deezer falls back through the sizes it names, and an answer with none is no answer`() {
        val noBig = """{"data":[{"title":"HONEY","artist":{"name":"L'Arc-en-Ciel"},""" +
            """"album":{"cover_xl":"https://cdn.example/1000.jpg"}}]}"""
        assertEquals("https://cdn.example/1000.jpg", Deezer.hitsOf(noBig).single().pictureUrl)
        val nothing = """{"data":[{"title":"HONEY","artist":{"name":"L'Arc-en-Ciel"},"album":{}}]}"""
        assertTrue("an answer with no artwork address is not an answer", Deezer.hitsOf(nothing).isEmpty())
    }

    @Test
    fun `an answer that is not json is an answer with nothing in it`() {
        assertTrue(AppleMusic.hitsOf("<html>log in to continue</html>").isEmpty())
        assertTrue(Deezer.hitsOf("").isEmpty())
    }

    // -- the gate: is this answer about the recording the file names ----------------------

    /** An answer from a storefront, at an address of its own. */
    private fun hit(artist: String, title: String, art: String = "https://cdn.example/front.jpg") =
        ArtworkHit(artist, title, art)

    @Test
    fun `accents, case and punctuation come off before anything is compared`() {
        assertEquals("celine dion", ArtworkGate.folded("Céline Dion"))
        assertEquals("celine dion", ArtworkGate.folded(" Celine  DION! "))
        assertEquals("l arc en ciel", ArtworkGate.folded("L'Arc~en~Ciel"))
        assertEquals("larcenciel", ArtworkGate.packed("L'Arc~en~Ciel"))
        assertEquals("janapkaczmarek", ArtworkGate.packed("Jan A. P. Kaczmarek"))
        assertEquals("come as you are", ArtworkGate.titleKey("Come As You Are (Remastered 2021)"))
    }

    @Test
    fun `the same band punctuated two ways is the same band`() {
        assertTrue(
            "the file says L'Arc~en~Ciel and the storefront says L'Arc-en-Ciel",
            ArtworkGate.sameRecording(CoverQuery("L'Arc~en~Ciel", "Honey"), hit("L'Arc-en-Ciel", "HONEY")),
        )
        assertTrue(
            "a collaboration answers under both names, and is still this artist",
            ArtworkGate.sameRecording(
                CoverQuery("Celine Dion", "My Heart Will Go On"),
                hit("Céline Dion & James Horner", "My Heart Will Go On (Love Theme from \"Titanic\")"),
            ),
        )
    }

    @Test
    fun `another song by the same artist is not this song`() {
        // Apple's real first answer for the file `Celine Dion - Goodbye My Love`.
        assertFalse(
            ArtworkGate.sameRecording(
                CoverQuery("Celine Dion", "Goodbye My Love"),
                hit("Céline Dion", "The Power of Love"),
            ),
        )
    }

    @Test
    fun `the same song by somebody else is not this song`() {
        // Deezer's real answers: three cover bands before L'Arc-en-Ciel itself, and a karaoke Adele.
        assertFalse(
            ArtworkGate.sameRecording(
                CoverQuery("L'Arc~en~Ciel", "Honey"),
                hit("IKEI", "Honey (Cover) [Originally Performed by L'Arc en ciel]"),
            ),
        )
        assertFalse(
            ArtworkGate.sameRecording(
                CoverQuery("Adele", "Someone Like You"),
                hit("London Vocal Academy", "Someone Like You"),
            ),
        )
    }

    @Test
    fun `a remaster s aside does not make a different recording`() {
        assertTrue(
            ArtworkGate.sameRecording(
                CoverQuery("Nirvana", "Come As You Are (Remastered 2021)"),
                hit("Nirvana", "Come As You Are (Remastered)"),
            ),
        )
        assertTrue(
            ArtworkGate.sameRecording(
                CoverQuery("L'Arc~en~Ciel", "Snowdrop"),
                hit("L'Arc-en-Ciel", "snow drop [Live]"),
            ),
        )
    }

    @Test
    fun `a longer title is a different recording`() {
        // The file `Toshio Masuda - The Beginning`, and the only thing either storefront has: another cue.
        assertFalse(
            ArtworkGate.sameRecording(
                CoverQuery("Toshio Masuda", "The Beginning"),
                hit("Toshio Masuda", "The Beginning of The Adventure"),
            ),
        )
    }

    @Test
    fun `every kind of aside comes off, braces included`() {
        // The brace arm of the aside pattern is the one Android's engine refused to compile, so it is written
        // down here where a check can hold it: `{Mono}` is a label on the recording and not a new recording.
        assertTrue(
            ArtworkGate.sameRecording(
                CoverQuery("Nirvana", "Come As You Are"),
                hit("Nirvana", "Come As You Are {Mono}"),
            ),
        )
        assertTrue(
            ArtworkGate.sameRecording(
                CoverQuery("Tommy heavenly6", "Pray"),
                hit("Tommy heavenly6", "Pray (TV Size) [Short Version]"),
            ),
        )
    }

    @Test
    fun `the best answer is the first that agrees, and not the first that came`() {
        val answers = Deezer.hitsOf(
            deezerBody(
                Triple("IKEI", "Honey (Cover)", "https://cdn.example/wrong.jpg"),
                Triple("y-s-k,", "Honey (Cover)", "https://cdn.example/wronger.jpg"),
                Triple("L'Arc-en-Ciel", "HONEY", "https://cdn.example/right.jpg"),
            ),
        )
        assertEquals(3, answers.size)
        assertEquals(
            "the band itself, out of the three cover versions put in front of it",
            "https://cdn.example/right.jpg",
            ArtworkGate.bestFor(CoverQuery("L'Arc~en~Ciel", "Honey"), answers)?.pictureUrl,
        )
    }

    @Test
    fun `a recording named by no artist is matched on its title, and an answer with no picture is skipped`() {
        assertTrue(ArtworkGate.sameRecording(CoverQuery("", "Yesterday"), hit("The Beatles", "Yesterday")))
        assertNull(
            "an answer with no artwork address in it is not an answer to take",
            ArtworkGate.bestFor(query, listOf(ArtworkHit("Adele", "Rolling in the Deep", ""))),
        )
    }

    // -- the sources, and the chain of them ------------------------------------------------

    /** Where the Apple answer above puts its picture, once the phone's own size is written into it. */
    private val applePicture = "https://mzstatic.example/Rolling_in_the_Deep/600x600bb.jpg"

    private fun bytesAnswer(bytes: ByteArray) = CoverAnswer(HttpURLConnection.HTTP_OK, bytes, null)

    @Test
    fun `the ask is the search, then the picture the search named, and nothing else`() {
        val web = FakeWeb(
            mutableMapOf(
                AppleMusic.searchUrlFor(query) to ok(appleBody("Adele" to "Rolling in the Deep")),
                applePicture to bytesAnswer(picture),
            ),
        )
        val source = apple(web)
        assertArrayEquals(picture, source.coverFor(query))
        assertEquals(listOf(AppleMusic.searchUrlFor(query), applePicture), web.asked)
        assertEquals(
            "the ask arrives named, the way the services ask to be named",
            MusicBrainz.USER_AGENT,
            web.agents.last(),
        )
        assertEquals("Rolling in the Deep", source.matchedForChecks?.title)
        assertEquals(CoverOutcome.FOUND, source.outcomeForChecks)
    }

    @Test
    fun `the asks of one storefront are spaced, and a check may stop the waiting`() {
        val waits = mutableListOf<Long>()
        val web = FakeWeb(
            mutableMapOf(
                AppleMusic.searchUrlFor(query) to ok(appleBody("Adele" to "Rolling in the Deep")),
                applePicture to bytesAnswer(picture),
            ),
        )
        val source = AppleMusicCoverSource(open = web::open, pacingMs = 500L, pause = { waits.add(it) })
        assertNotNull(source.coverFor(query))
        assertEquals("the search is asked at once; the picture waits its turn", 1, waits.size)
        assertTrue(waits.single() in 1..500L)
    }

    @Test
    fun `an answer nothing agrees with asks nothing further, and a recording named by nothing is not asked`() {
        val web = FakeWeb(mutableMapOf(AppleMusic.searchUrlFor(query) to ok(appleBody("Adele" to "Hello"))))
        val source = apple(web)
        assertNull(source.coverFor(query))
        assertEquals("the picture of another song is never fetched", 1, web.asked.size)
        assertEquals(CoverOutcome.NONE, source.outcomeForChecks)
        assertNull(source.coverFor(CoverQuery("Adele", "   ")))
        assertEquals(CoverOutcome.NOT_ASKABLE, source.outcomeForChecks)
    }

    @Test
    fun `a service at its limit is asked once, and says which news it is`() {
        val web = FakeWeb(mutableMapOf(AppleMusic.searchUrlFor(query) to CoverAnswer(503, null, null)))
        val source = apple(web)
        assertNull(source.coverFor(query))
        assertEquals("a caller at its limit is not asked again", 1, web.asked.size)
        assertEquals(CoverOutcome.RATE_LIMITED, source.outcomeForChecks)
    }

    @Test
    fun `the chain asks the next storefront when the first has nothing, and names which had what`() {
        val askedOfApple = FakeWeb(mutableMapOf(AppleMusic.searchUrlFor(query) to ok(appleBody())))
        val askedOfDeezer = FakeWeb(
            mutableMapOf(
                Deezer.searchUrlFor(query) to ok(
                    deezerBody(Triple("Adele", "Rolling in the Deep", "https://cdn.example/front.jpg")),
                ),
                "https://cdn.example/front.jpg" to bytesAnswer(picture),
            ),
        )
        val chain = ChainOfCoverSources(listOf(apple(askedOfApple), deezer(askedOfDeezer)))
        assertArrayEquals(picture, chain.coverFor(query))
        assertEquals("apple=none deezer=found", chain.reportForChecks)
        assertEquals(CoverOutcome.FOUND, chain.outcomeForChecks)
        assertEquals("Apple was asked once; Deezer twice, the search and then its picture", 1, askedOfApple.asked.size)
    }

    @Test
    fun `the chain stops at the first storefront that has the picture`() {
        val askedOfApple = FakeWeb(
            mutableMapOf(
                AppleMusic.searchUrlFor(query) to ok(appleBody("Adele" to "Rolling in the Deep")),
                applePicture to bytesAnswer(picture),
            ),
        )
        val askedOfDeezer = FakeWeb()
        val chain = ChainOfCoverSources(listOf(apple(askedOfApple), deezer(askedOfDeezer)))
        assertArrayEquals(picture, chain.coverFor(query))
        assertEquals("apple=found", chain.reportForChecks)
        assertEquals("the second storefront never heard from this phone", 0, askedOfDeezer.asked.size)
    }

    @Test
    fun `a service that throws is one that had nothing, and the next is asked anyway`() {
        val broken = object : CoverSource {
            override val name: String get() = "broken"
            override fun coverFor(query: CoverQuery): ByteArray? = throw IllegalStateException("no route to the web")
        }
        val askedOfDeezer = FakeWeb(
            mutableMapOf(
                Deezer.searchUrlFor(query) to ok(
                    deezerBody(Triple("Adele", "Rolling in the Deep", "https://cdn.example/front.jpg")),
                ),
                "https://cdn.example/front.jpg" to bytesAnswer(picture),
            ),
        )
        val chain = ChainOfCoverSources(listOf(broken, deezer(askedOfDeezer)))
        assertArrayEquals(picture, chain.coverFor(query))
        assertEquals("broken=none:illegalstateexception deezer=found", chain.reportForChecks)
    }

    @Test
    fun `a track with no cover anywhere says so once, with every service put the way it answered`() {
        val chain = ChainOfCoverSources(listOf(apple(FakeWeb()), deezer(FakeWeb())))
        assertNull(chain.coverFor(query))
        assertEquals(
            "the line the phone writes carries each service and its own reason",
            "apple=none deezer=none",
            chain.reportForChecks,
        )
        assertEquals(CoverOutcome.NONE, chain.outcomeForChecks)
    }

    @Test
    fun `the phone asks Apple, then Deezer, then MusicBrainz`() {
        assertEquals(
            "the order is the order of the answer, and MusicBrainz stays the last resort it always was",
            listOf("apple", "deezer", "musicbrainz"),
            CoverSources.phoneSources().sources.map { source -> source.name },
        )
    }

    // -- W22 to W25: the picture inside the file, and the picture of a video ---------------------

    @Test
    fun `the cover inside a file is the cover that is answered, read from the file the query names`() {
        var askedPath = ""
        val source = EmbeddedCoverSource { path ->
            askedPath = path
            picture
        }
        val file = CoverQuery("Adele", "Rolling in the Deep", "/storage/emulated/0/track.mp3")
        assertArrayEquals("the file's own picture did not arrive", picture, source.coverFor(file))
        assertEquals("a different file was read than the query named", file.path, askedPath)
        assertEquals("embedded", source.name)
        assertEquals(CoverOutcome.FOUND, source.outcomeForChecks)
    }

    @Test
    fun `a source with no picture is a source that says so and lets the ask go on`() {
        var reads = 0
        val noFile = EmbeddedCoverSource { reads++; picture }
        assertNull("a query naming no file has no file to read", noFile.coverFor(query))
        assertEquals("and it read nothing", 0, reads)
        assertEquals(CoverOutcome.NOT_ASKABLE, noFile.outcomeForChecks)

        val noPicture = EmbeddedCoverSource { null }
        assertNull(noPicture.coverFor(CoverQuery("Adele", "Rolling in the Deep", "/track.mp3")))
        assertEquals("a file with no art is not a failure, it is the reason the web is asked",
            CoverOutcome.NONE, noPicture.outcomeForChecks)

        val emptyPicture = EmbeddedCoverSource { ByteArray(0) }
        assertNull(emptyPicture.coverFor(CoverQuery("Adele", "Rolling in the Deep", "/track.mp3")))
        assertEquals(CoverOutcome.NONE, emptyPicture.outcomeForChecks)

        val unreadable = EmbeddedCoverSource { throw IllegalStateException("the file went away") }
        assertNull("a file that cannot be read is a missing picture and nothing worse",
            unreadable.coverFor(CoverQuery("Adele", "Rolling in the Deep", "/track.mp3")))
        assertEquals(CoverOutcome.NONE, unreadable.outcomeForChecks)
    }

    @Test
    fun `a file that carries its cover is never asked of a storefront, and a file that does not is asked anyway`() {
        val file = CoverQuery("Adele", "Rolling in the Deep", "/track.mp3")
        val carriesIt = ChainOfCoverSources(
            listOf(EmbeddedCoverSource { picture }, apple(FakeWeb()), deezer(FakeWeb())),
        )
        assertArrayEquals(picture, carriesIt.coverFor(file))
        assertEquals("the storefronts were not asked at all", "embedded=found", carriesIt.reportForChecks)

        val web = FakeWeb(
            mutableMapOf(
                Deezer.searchUrlFor(query) to ok(
                    deezerBody(Triple("Adele", "Rolling in the Deep", "https://cdn.example/front.jpg")),
                ),
                "https://cdn.example/front.jpg" to bytesAnswer(picture),
            ),
        )
        val carriesNone = ChainOfCoverSources(
            listOf(EmbeddedCoverSource { null }, apple(FakeWeb()), deezer(web)),
        )
        assertArrayEquals("the file's own answer came back empty, so the web is asked as it always was",
            picture, carriesNone.coverFor(file))
        assertEquals("embedded=none apple=none deezer=found", carriesNone.reportForChecks)
    }

    @Test
    fun `a video's picture is its own thumbnail, asked only at the sizes that are the video's shape`() {
        val urls = YouTubeThumbs.pictureUrlsFor("dQw4w9WgXcQ")
        assertEquals(2, urls.size)
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg", urls[0])
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg", urls[1])
        // The 4:3 sizes are the same frame with black bars already painted across the top and bottom of
        // it, and the sheet draws a bar of its own when a picture is wider than the room it is given - so
        // `hqdefault` and `sddefault` would be bars inside bars, and a smaller picture for it.
        assertEquals(
            "only the video's own shape is asked for",
            listOf("maxresdefault.jpg", "mqdefault.jpg"),
            urls.map { url -> url.substringAfterLast('/') },
        )
        assertTrue("the id is trimmed before it is put in an address", YouTubeThumbs.pictureUrlsFor("  vid  ")[0].endsWith("/vid/maxresdefault.jpg"))
    }

    @Test
    fun `a video with no frame at the best size is asked at the next, and a web that will not answer is asked once`() {
        val urls = YouTubeThumbs.pictureUrlsFor("vid")
        val asked = mutableListOf<String>()
        val table = mapOf(
            urls[0] to CoverAnswer(HttpURLConnection.HTTP_NOT_FOUND, null, null),
            urls[1] to CoverAnswer(HttpURLConnection.HTTP_OK, picture, null),
        )
        val source = YouTubeThumbSource { url ->
            asked += url
            table[url]
        }
        assertArrayEquals("the smaller frame did not arrive", picture, source.pictureFor("vid"))
        assertEquals("both sizes were asked, in order", urls, asked)

        val silent = mutableListOf<String>()
        assertNull(YouTubeThumbSource { url -> silent += url; null }.pictureFor("vid"))
        assertEquals("one ask of a web that is not there is enough", 1, silent.size)

        assertNull(
            "no address is asked for a video with no id",
            YouTubeThumbSource { throw AssertionError("asked about nothing") }.pictureFor(""),
        )
        assertNull(
            "and a frame that is not bytes is not a picture",
            YouTubeThumbSource { CoverAnswer(HttpURLConnection.HTTP_OK, ByteArray(0), null) }.pictureFor("vid"),
        )
    }
}


