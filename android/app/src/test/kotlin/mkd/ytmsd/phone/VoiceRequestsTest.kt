// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
package mkd.ytmsd.phone

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a person says, and the file on the phone it comes to.
 *
 * The scores and the order of preference are the whole of the rule, so they are said outright here rather
 * than being left to be seen from the window: the same words on the same rows have to come to the same file
 * every time, which is the one thing a person can learn.
 */
class VoiceRequestsTest {

    private val study = "192.168.1.5:846:abcd"

    /** A row of a chain this phone is holding, or of one it is not when [held] is `0`. */
    private fun track(name: String, artist: String = "", title: String = "", held: Long = 1234L) =
        Track(
            name, size = 1L, sha256 = "", local = name, heldBytes = held,
            tags = FileTags(artist = artist, title = title),
        )

    /** Two chains' rows and the tabs that show them, the way the strip holds them. */
    private val rows = mapOf(
        study to listOf(
            track("Neon.mp3"),
            track("Neon (Live From Tokyo).mp3"),
            track("ADÉLA - Ain't In LA.mp3"),
            track("Still.mp3", artist = "Adéla"),
            track("NotTakenYet.mp3", held = 0L),
        ),
        "192.168.1.9:846:eeff" to listOf(track("Sermon 12.mp3")),
    )

    private val tabs = listOf(
        PlayerTab(study, "Sunday Sermons"),
        PlayerTab("192.168.1.9:846:eeff", "Study PC"),
        PlayerTab(PlayerTabs.SEARCH_KEY, "Search", isSearch = true),
    )

    private val collections = VoiceCollections.forTabs(tabs) { rows[it].orEmpty() }

    @Test
    fun `the words as this rule reads them`() {
        // The extension, the separator, the apostrophe and the case are noise a person does not say out loud.
        assertEquals("adéla ain t in la mp3", VoiceResolver.normalize("ADÉLA - Ain't In LA.mp3"))
        assertEquals("neon live from tokyo", VoiceResolver.normalize("  Neon   (Live from Tokyo)!! "))
        assertEquals("", VoiceResolver.normalize(" - "))
    }

    @Test
    fun `the scores, best to worst`() {
        assertEquals(VoiceResolver.EXACT, VoiceResolver.score("still", "still"))
        assertEquals(VoiceResolver.STARTS, VoiceResolver.score("neon", "neon live from tokyo"))
        assertEquals(VoiceResolver.CARRIES, VoiceResolver.score("ain t in la", "adéla ain t in la mp3"))
        assertEquals(VoiceResolver.WORDS, VoiceResolver.score("tokyo neon", "neon live from tokyo"))
        assertEquals(VoiceResolver.SOME, VoiceResolver.score("tokyo nowhere", "neon live from tokyo"))
        assertEquals(0, VoiceResolver.score("neon", "still"))
        assertEquals(0, VoiceResolver.score("", "still"))
        assertEquals(0, VoiceResolver.score("neon", ""))
    }

    @Test
    fun `a recording named by its stem, its tags, and its words said backwards`() {
        assertEquals("Neon.mp3", picked("neon"))
        assertEquals("ADÉLA - Ain't In LA.mp3", picked("ain't in la"))
        assertEquals("Still.mp3", picked("still"))
        assertEquals("Neon (Live From Tokyo).mp3", picked("tokyo neon"))
    }

    @Test
    fun `a tie is broken by the shorter name, and never by the order the rows came in`() {
        assertEquals("Neon.mp3", picked("neon"))
        val reversed = VoiceResolver.choose("neon", collections.reversed()) as VoiceChoice.Recording
        assertEquals("Neon.mp3", reversed.ref.name)
    }

    @Test
    fun `a collection named exactly wins the recording of the same name`() {
        val named = VoiceResolver.choose("sunday sermons", collections) as VoiceChoice.Named
        assertEquals("Sunday Sermons", named.collection.label)
        assertEquals(study, named.collection.chainKey)
        assertTrue(!named.collection.isArtist)
    }

    @Test
    fun `one artist's files across the phone are a thing a person can name`() {
        val named = VoiceResolver.choose("adéla", collections) as VoiceChoice.Named
        assertTrue(named.collection.isArtist)
        assertEquals("Adéla", named.collection.label)
        // Both the file that carries the tag and the one whose name is already artist - title.
        assertEquals(
            setOf("Still.mp3", "ADÉLA - Ain't In LA.mp3"),
            named.collection.refs.map { it.name }.toSet(),
        )
        assertEquals(null, named.collection.chainKey)
    }

    @Test
    fun `a row the phone does not hold is not offered, because a voice has no double tap`() {
        assertEquals(VoiceChoice.Nothing, VoiceResolver.choose("not taken yet", collections))
        assertTrue(rows.getValue(study).any { !it.isOnPhone })
    }

    @Test
    fun `the search tab is not a collection, because it holds no files`() {
        assertEquals(listOf("Sunday Sermons", "Study PC", "Adéla"), collections.map { it.label })
    }

    @Test
    fun `words that answer nothing say so, rather than playing a guess`() {
        assertEquals(VoiceChoice.Nothing, VoiceResolver.choose("a band nobody has", collections))
    }

    @Test
    fun `a link round trips, and a chain key survives it`() {
        val play = VoiceLinks.render(VoiceRequest.PlayWords("Neon (Live)", shuffle = true))
        assertTrue(play.startsWith("ytmsd://play?words="))
        assertTrue("the space is written escaped, not left bare: $play", "%20" in play)
        assertEquals(VoiceRequest.PlayWords("Neon (Live)", true), VoiceLinks.parse(play))

        val show = VoiceLinks.render(VoiceRequest.ShowCollection(study))
        assertEquals(VoiceRequest.ShowCollection(study), VoiceLinks.parse(show))

        val named = VoiceLinks.render(VoiceRequest.PlayCollection("worship", shuffle = false))
        assertEquals(VoiceRequest.PlayCollection("worship", false), VoiceLinks.parse(named))

        // A link that came from somewhere else, written the way a person would write it.
        assertEquals(VoiceRequest.Search("aunt mary"), VoiceLinks.parse("ytmsd://search?words=aunt+mary"))
        assertEquals(
            VoiceRequest.Transport(VoiceTransport.NEXT),
            VoiceLinks.parse("ytmsd://transport?action=next"),
        )
        assertEquals(VoiceRequest.Shuffle(false), VoiceLinks.parse("ytmsd://shuffle?on=0"))
        assertEquals(VoiceRequest.Shuffle(true), VoiceLinks.parse("ytmsd://shuffle?on=yes"))
        assertEquals(VoiceRequest.NowPlaying, VoiceLinks.parse("ytmsd://nowplaying"))
        assertEquals(
            VoiceRequest.PlayWords("neon", null),
            VoiceLinks.parse("ytmsd://play?words=neon"),
        )
        // A link written in the lower case a voice or a shortcut tends to write: the words are kept exactly
        // as they arrived, because whose files `adéla` is is the resolver's question and not the link's.
        assertEquals(
            VoiceRequest.PlayCollection("adéla", true),
            VoiceLinks.parse("ytmsd://collection?name=ad%C3%A9la&shuffle=1"),
        )
    }

    @Test
    fun `a link that is not this app's business is no ask at all`() {
        assertNull(VoiceLinks.parse(null))
        assertNull(VoiceLinks.parse(""))
        assertNull(VoiceLinks.parse("   "))
        assertNull(VoiceLinks.parse("https://example.com/play"))
        assertNull(VoiceLinks.parse("ytmsd://"))
        assertNull(VoiceLinks.parse("ytmsd://play"))
        assertNull(VoiceLinks.parse("ytmsd://nothinghere"))
        assertNull(VoiceLinks.parse("ytmsd://transport?action=flip"))
        assertNull(VoiceLinks.parse("ytmsd://shuffle"))
        // The host is read either way, as a link's host is; the scheme is matched exactly as this app's.
        assertEquals(VoiceRequest.PlayWords("neon", null), VoiceLinks.parse("ytmsd://PLAY?words=neon"))
        assertNull(VoiceLinks.parse("YTMSD://play?words=neon"))
    }

    @Test
    fun `a link written by hand, with no slashes after the scheme, is the same ask`() {
        // A person putting an ask into their launcher's own shortcut app types the shortest thing that works,
        // and `ytmsd:play?words=neon` is that. Refusing it would be a rule about URIs and not about people.
        assertEquals(VoiceRequest.PlayWords("neon", null), VoiceLinks.parse("ytmsd:play?words=neon"))
        assertEquals(VoiceRequest.NowPlaying, VoiceLinks.parse("ytmsd:nowplaying"))
        assertEquals(VoiceRequest.ShowCollection(study), VoiceLinks.parse("ytmsd:show?name=$study"))
        // And the refusals above are still refusals without their slashes.
        assertNull(VoiceLinks.parse("ytmsd:"))
        assertNull(VoiceLinks.parse("ytmsd:nothinghere"))
        assertNull(VoiceLinks.parse("ytmsd:transport?action=flip"))
    }

    @Test
    fun `the whole phone is the one collection a person can ask for without naming a thing`() {
        val all = VoiceCollections.everything(collections)!!
        assertEquals(VoiceCollections.EVERYTHING, all.key)
        assertTrue("the whole phone is not one artist's files", !all.isArtist)
        // Every held file of both chains, in the order the tabs are in: the row the phone has not taken is
        // not offered, and the artist collections are the same files a second time and so are not added.
        assertEquals(
            listOf(
                "Neon.mp3", "Neon (Live From Tokyo).mp3", "ADÉLA - Ain't In LA.mp3", "Still.mp3",
                "Sermon 12.mp3",
            ),
            all.refs.map { it.name },
        )
        assertNull(
            "a phone holding nothing has an everything made of nothing",
            VoiceCollections.everything(emptyList()),
        )
    }

    /** The recording the words come to, so the answers above can be read as names and not as types. */
    private fun picked(words: String): String =
        (VoiceResolver.choose(words, collections) as VoiceChoice.Recording).ref.name

    // -- the shapes the app writes down for other people to copy ------------------------------------

    /** The placeholders the written shapes carry, filled with words this check knows an answer to. */
    private val fill = mapOf(
        "<name>" to "neon",
        "<set>" to "adéla",
        "<tab>" to "sunday sermons",
        "<words>" to "aunt mary",
        "<action>" to "next",
        "<1 or 0>" to "1",
    )

    @Test
    fun `every ask the app writes down is a link it answers, and every link it answers is written down`() {
        val asks = VoiceAsks.asks()
        assertTrue("the app answers nothing, which cannot be right", asks.isNotEmpty())
        for (ask in asks) {
            assertTrue("an ask with no words beside it: ${ask.shape}", ask.does.isNotBlank())
            assertTrue("a shape that is not a link of this app's: ${ask.shape}", ask.shape.startsWith("ytmsd://"))
            val written = fill.entries.fold(ask.shape) { link, (said, word) -> link.replace(said, word) }
            assertTrue(
                "a placeholder this check has no word for, so the page shows a link nobody can fill in: $written",
                '<' !in written && '>' !in written,
            )
            // Filled in, a shape on the page has to be a link the app answers. A placeholder that drifted from
            // the parser's names is a Settings page full of links that do nothing, and a person finds that out
            // by making a shortcut from the page and pressing it.
            assertTrue(
                "the app writes down an ask it does not answer: $written",
                VoiceLinks.parse(written) != null,
            )
        }
        // Nothing the parser answers is missing from the page, and nothing on the page is beyond the parser.
        val verbs = asks.map { it.shape.substringAfter("ytmsd://").substringBefore('?').substringBefore('/') }
        assertEquals(VoiceLinks.VERBS.toSet(), verbs.toSet())
    }

    @Test
    fun `every ask the launcher offers is a link this app answers, sent to this app's own window`() {
        val xml = File(sourceRoot(), "src/main/res/xml/shortcuts.xml").readText()
        val links = Regex("""android:data="([^"]+)"""").findAll(xml).map { it.groupValues[1] }.toList()
        assertTrue("the launcher offers nothing", links.isNotEmpty())
        for (link in links) {
            val unescaped = link.replace("&amp;", "&")
            assertTrue(
                "a shortcut the app would read and put down without a word: $unescaped",
                VoiceLinks.parse(unescaped) != null,
            )
        }
        // Every one of them lands on this app's window, and nowhere else in it.
        assertEquals(
            listOf("mkd.ytmsd.phone.MainActivity"),
            Regex("""android:targetClass="([^"]+)"""").findAll(xml).map { it.groupValues[1] }.distinct().toList(),
        )
        assertEquals(
            listOf("mkd.ytmsd.phone"),
            Regex("""android:targetPackage="([^"]+)"""").findAll(xml).map { it.groupValues[1] }.distinct().toList(),
        )
        // And the manifest names the file, or none of it is ever shown to anybody.
        val manifest = File(sourceRoot(), "src/main/AndroidManifest.xml").readText()
        assertTrue(
            "the manifest does not point the launcher at the shortcuts",
            "android:name=\"android.app.shortcuts\"" in manifest && "@xml/shortcuts" in manifest,
        )
    }

    /**
     * This module's own folder, from wherever the check happens to be run - Gradle puts a check's working
     * folder here and an editor usually puts it at the top of the tree, and a check that quietly skipped
     * reading a file because of that would be a check that passed on nothing.
     */
    private fun sourceRoot(): String {
        var folder: File? = File("").absoluteFile
        while (folder != null) {
            for (candidate in listOf("", "android/app")) {
                val root = File(folder, candidate)
                if (File(root, "src/main/AndroidManifest.xml").isFile) return root.absolutePath
            }
            folder = folder.parentFile
        }
        throw AssertionError("this module's source was not found above ${File("").absolutePath}")
    }
}
