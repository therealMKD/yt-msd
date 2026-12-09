// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The album cover from the moment a track starts to the bytes kept under the app's own files: the asking of
// the web, the keeping of the answer, the words beside the switch that says whether to keep it.
//
// The web is stood in for (see [CoverSource] and [SyncViewModel.coverSourceForChecks]). The point of these
// checks is the phone's own conduct - asked once or asked every time, kept or not kept, the numbers published
// beside the switch - and the point is not what a server answers, so the server is not brought in. The view
// model is the real one, its work thread the real one, and the cache it writes is the real cache under the
// app's own files: the checks read that folder back with their own [CoverCache] over the same folder, which
// is the way the keeping is proved and not merely asserted.
package mkd.ytmsd.phone

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The cover a track buys: the asking, the keeping, the numbers.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoverFlowTest {

    @JvmField
    @Rule
    val files = TemporaryFolder()

    /** The view model, with its thread stopped when the check is done. */
    @JvmField
    @Rule(order = 2)
    val modelRule = object : TestRule {
        override fun apply(base: Statement, description: Description): Statement =
            object : Statement() {
                override fun evaluate() {
                    model = SyncViewModel()
                    model.coverSourceForChecks = web
                    try {
                        base.evaluate()
                    } finally {
                        model.shutdown()
                    }
                }
            }
    }

    private lateinit var model: SyncViewModel

    /** The web the model is asked of: the picture it answers with, and how many times it was asked. */
    private val web = object : CoverSource {
        val asks = AtomicInteger(0)
        val asked = mutableListOf<CoverQuery>()
        var picture: (CoverQuery) -> ByteArray? = { PICTURE }

        override fun coverFor(query: CoverQuery): ByteArray? {
            asks.incrementAndGet()
            asked.add(query)
            return picture(query)
        }
    }

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    /**
     * The view model, opened the way a window opens it, on a phone that keeps covers and has kept none.
     *
     * `init` is what gives a view model its files folder and its prefs: a view model that was never opened
     * has no folder to keep a cover in, and a request made to it asks the web nothing. Every one of these
     * tests begins here so no one of them inherits the covers a previous one kept.
     */
    @Before
    fun openTheViewModel() {
        model.coverPublishesForChecks.clear()
        model.init(app())
        model.setAlbumArtCache(false)
        awaits("nothing is kept to begin with", 0) { cache().coverCount() }
        model.setAlbumArtCache(true)
        awaits("the keeping is on", true) { model.albumArtCache.value }
    }

    /** The cache the view model writes, read back by its own rules from the same folder. */
    private fun cache(): CoverCache = CoverCache(File(app().filesDir, CoverCache.FOLDER_NAME))

    /**
     * A track to start playing: a file with the name a downloader left on it, and the tags it carries.
     *
     * The tags matter to these checks more than they look to: a cover is kept under the artist and the title
     * of its recording ([CoverCache.keyFor]), and a file whose tags carry no artist is a file no cover can be
     * kept for. So a check that wants a cover kept writes the artist into the file, and a check that wants
     * the phone's own rule about a name-only recording says so by leaving the artist out.
     */
    private fun track(name: String, artist: String = DEFAULT_ARTIST, title: String? = null): File =
        files.newFile(name).apply { writeBytes(tagBytes(artist, title ?: nameOf(name))) }

    /** The title a file's name carries, the way the cache reads it: the words after the track number. */
    private fun nameOf(name: String): String =
        name.substringAfterLast('/').substringBeforeLast('.').let { stem ->
            val cut = stem.indexOf(" - ")
            if (cut >= 0) stem.substring(cut + 3) else stem
        }

    /** Start [track] playing, and take the cover the bar was told to paint. */
    private fun coverOf(track: File): Cover {
        val askedBefore = model.coverPublishesForChecks.size
        model.requestCover(track)
        awaits("the cover of ${track.name} is told to the bar", true) {
            model.coverPublishesForChecks.size > askedBefore
        }
        return model.coverPublishesForChecks.last()
    }

    /** The cover the bar was told to paint last. */
    private fun published(): Cover? = model.cover.value

    private fun tagBytes(artist: String?, title: String?): ByteArray {
        val body = ByteArrayOutputStream()
        fun frame(id: String, text: String) {
            val data = byteArrayOf(3) + text.toByteArray() + byteArrayOf(0)
            body.write(id.toByteArray())
            body.write(
                byteArrayOf(
                    (data.size shr 24).toByte(), (data.size shr 16).toByte(),
                    (data.size shr 8).toByte(), data.size.toByte(),
                ),
            )
            body.write(byteArrayOf(0, 0))
            body.write(data)
        }
        if (artist != null) frame("TPE1", artist)
        if (title != null) frame("TIT2", title)
        val bytes = body.toByteArray()
        val head = byteArrayOf(
            'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0,
            ((bytes.size shr 21) and 0x7F).toByte(),
            ((bytes.size shr 14) and 0x7F).toByte(),
            ((bytes.size shr 7) and 0x7F).toByte(),
            (bytes.size and 0x7F).toByte(),
        )
        return head + bytes + MP3
    }


    @Test
    fun `the cover the web answers with is the cover the bar is told, named by the recording`() {
        // The rule the bar exists for: a track starts, the picture the web has for it goes onto the bar,
        // and the two words that name the recording go with it, so the bar's label and its spoken words
        // say what the picture is a picture of.
        val cover = coverOf(track("01 - Yesterday.mp3"))
        assertNotNull(cover)
        assertTrue("an answer is a picture", cover!!.isPicture)
        assertArrayEquals(PICTURE, cover.bytes)
        assertEquals(DEFAULT_ARTIST, cover.artist)
        assertEquals("Yesterday", cover.title)
        assertEquals("the web is asked once for a track", 1, web.asks.get())
        awaits("the answer is kept", 1) { cache().coverCount() }
    }

    @Test
    fun `a recording the phone has a cover for is not asked of the web again`() {
        // The whole reason for the keeping, and the reason a cover shows in a room with no signal: the
        // second track is the same recording kept under the same two names, so the web is not asked a
        // second time and the bar is told the cover out of the phone's own files.
        val first = coverOf(track("01 - Yesterday.mp3"))
        val second = coverOf(track("Yesterday.mp3"))
        assertEquals("the same cover, the second time over", first, second)
        assertEquals("the cache answered, so the web was asked once", 1, web.asks.get())
        assertEquals("one cover, not two", 1, cache().coverCount())
    }

    @Test
    fun `a phone not keeping covers asks the web every time and keeps nothing`() {
        // The switch is the keeping and not the asking. A phone with the keeping off is a phone that shows
        // the cover of the track it is playing, in a room with a signal, and is a phone that has nothing
        // to show the next time the same track starts.
        model.setAlbumArtCache(false)
        assertFalse(model.albumArtCache.value)
        val one = coverOf(track("01 - One.mp3", title = "One"))
        val two = coverOf(track("01 - Two.mp3", title = "Two"))
        assertTrue("the bar is still painted", one!!.isPicture && two!!.isPicture)
        assertEquals("every track is asked of the web", 2, web.asks.get())
        assertEquals("nothing is kept", 0, cache().coverCount())
        assertEquals("no bytes are kept", 0L, cache().bytesUsed())
        assertEquals("No covers cached.", model.albumArtWordsForChecks())
    }

    @Test
    fun `turning the keeping off takes the kept covers and their numbers away`() {
        // A person who says covers are not worth keeping does not want the ones this phone already kept.
        // The bytes the switch just gave back are the number the Settings page writes beside it, so the
        // switch and the number move together.
        coverOf(track("01 - Yesterday.mp3"))
        awaits("a cover is kept", 1) { cache().coverCount() }
        model.setAlbumArtCache(false)
        assertEquals("the kept covers are gone", 0, cache().coverCount())
        assertEquals("the bytes are given back", 0L, cache().bytesUsed())
        assertEquals("the published count is zero", 0, model.albumArtCount.value)
        assertEquals("the published bytes are zero", 0L, model.albumArtBytes.value)
        assertEquals("No covers cached.", model.albumArtWordsForChecks())
    }

    @Test
    fun `a cover the web cannot answer names its recording and is kept as nothing`() {
        // A cover that is not found is not a blank square with no words on it. The bar is told the
        // recording it could not find a picture for, and the names are what the bar writes, so the
        // square the bar shows is labelled by the recording it was looked up for.
        web.picture = { null }
        val cover = coverOf(track("01 - Yesterday.mp3"))
        assertNotNull("the bar is told something, so it does not sit on the last track's cover", cover)
        assertFalse("no picture", cover!!.isPicture)
        assertEquals(DEFAULT_ARTIST, cover.artist)
        assertEquals("Yesterday", cover.title)
        assertEquals("nothing to keep, so nothing kept", 0, cache().coverCount())
    }


    @Test
    fun `a file whose tags carry the artist and the title is looked up by them`() {
        // The tags are the recording's own words and the name is what a downloader left, so the tags win
        // and the cover is looked up by the words a person put on the file.
        val cover = coverOf(track("01 - Yesterday.mp3", artist = "A2O Lite", title = "Today"))
        assertEquals("A2O Lite", cover!!.artist)
        assertEquals("Today", cover.title)
        assertEquals("the lookup is by the tags, not the name", "A2O Lite", web.asked.first().artist)
        assertEquals("the lookup is by the tags, not the name", "Today", web.asked.first().title)
        awaits("the cover is kept under the tag's two names", 1) {
            if (cache().bytesFor("A2O Lite", "Today") != null) 1 else 0
        }
    }

    @Test
    fun `a recording named by no artist is asked by the words after its track number, and kept as nothing`() {
        // Two of the phone's rules in one track. The words a cover is looked up by are the file's own words
        // when its tags carry none; and a cover is kept under the artist and the title, so a recording with
        // no artist is a recording a cover cannot be kept for - the phone asks, shows, and keeps nothing.
        coverOf(track("01 - Yesterday.mp3", artist = ""))
        assertEquals("Yesterday", web.asked.first().title)
        assertEquals("", web.asked.first().artist)
        assertEquals("the bar is named by the words it has", "Unknown artist", published()!!.artist)
        coverOf(track("Yesterday.mp3", artist = ""))
        assertEquals("the name whole is the title when there is no track number", "Yesterday", web.asked.last().title)
        assertEquals("the web is asked for both, because nothing was kept", 2, web.asks.get())
        assertEquals("and nothing is kept", 0, cache().coverCount())
    }

    @Test
    fun `the kept covers are the numbers written beside the switch`() {
        // The Settings page writes a count and a size beside the switch. Both are the cache's own numbers,
        // published by the view model - the page never counts the folder while a person reads it.
        coverOf(track("01 - Yesterday.mp3"))
        awaits("a cover is kept", 1) { model.albumArtCount.value }
        assertEquals(PICTURE.size.toLong(), model.albumArtBytes.value)
        assertEquals(
            CoverCache.albumArtCacheLine(1, PICTURE.size.toLong()),
            model.albumArtWordsForChecks(),
        )
    }

    @Test
    fun `covers of tracks that start in order are published in order`() {
        // The asks of the web are queued on the view model's own thread. Two tracks that start one after
        // the other are answered in that order, so a bar cannot be painted with the cover of a track it
        // has already moved past.
        web.picture = { PICTURE }
        assertEquals("One", coverOf(track("01 - One.mp3", title = "One"))!!.title)
        assertEquals("Two", coverOf(track("01 - Two.mp3", title = "Two"))!!.title)
        assertEquals(listOf("One", "Two"), listOf(web.asked[0].title, web.asked[1].title))
        awaits("both covers are kept", 2) { model.albumArtCount.value }
    }

    @Test
    fun `an answer the web gives is kept whole and read back whole`() {
        // The bytes the phone keeps are the bytes the web sent, with nothing added and nothing rewritten:
        // the cache is a kept answer, and a cover read back out of it paints the same picture.
        val cover = coverOf(track("01 - Yesterday.mp3"))
        awaits("a cover is kept", 1) { cache().coverCount() }
        val kept = cache().coverFor(DEFAULT_ARTIST, "Yesterday")
        assertNotNull(kept)
        assertArrayEquals(PICTURE, kept!!.bytes)
        assertEquals(cover!!.key, kept.key)
        assertEquals(cover.artistTitle, kept.artistTitle)
    }

    // -- the asking's timing: the next recording asked now, and the old one dropped -------

    @Test
    fun `the next recording s cover is fetched and kept, and never touches the bar`() {
        // The ask the bar is going to want in a minute, run while the current recording is still playing.
        // The keeping is the whole of it: by the time the bar moves to this recording the answer is already
        // on the phone, so the ask the bar itself makes is answered by the cache and not by the web.
        val file = track("01 - Yesterday.mp3")
        model.prefetchCover(file)
        awaits("the prefetch is kept", 1) { cache().coverCount() }
        assertEquals("the bar was never told", 0, model.coverPublishesForChecks.size)
        assertNull("and the bar still stands on nothing", published())
        coverOf(file)
        assertEquals("the recording's own ask was answered out of the keeping", 1, web.asks.get())
    }

    @Test
    fun `a cover that arrives after the person moved on is not painted over the recording now playing`() {
        // Two tracks that start faster than the web answers are one bar and one picture. The first ask is
        // held in the web's hands while the person moves on; when it finally answers, it answers to a bar
        // that has moved, so the bar keeps the cover of the recording it is actually standing on.
        val movedPast = track("01 - One.mp3", title = "One")
        val standing = track("01 - Two.mp3", title = "Two")
        val inTheWebsHands = CountDownLatch(1)
        val letThrough = CountDownLatch(1)
        model.coverSourceForChecks = object : CoverSource {
            override val name: String get() = "slow"
            override fun coverFor(query: CoverQuery): ByteArray? {
                if (query.title == "One") {
                    inTheWebsHands.countDown()
                    letThrough.await(10, TimeUnit.SECONDS)
                }
                return PICTURE
            }
        }
        model.requestCover(movedPast)
        assertTrue("the first ask is in the web's hands", inTheWebsHands.await(10, TimeUnit.SECONDS))
        model.requestCover(standing)
        letThrough.countDown()
        awaits("the recording standing is the one told to the bar", 1) { model.coverPublishesForChecks.size }
        assertEquals("Two", model.coverPublishesForChecks.last().title)
        Thread.sleep(400)
        assertEquals(
            "the recording that was moved past never reached the bar",
            1,
            model.coverPublishesForChecks.size,
        )
    }

    @Test
    fun `an ask waiting its turn for a recording already moved past is dropped before the web is asked`() {
        // The lag itself, and the reason it goes. Three tracks started one after the other, one thread asking
        // for their covers, and the two recordings nobody is hearing any more would spend their four asks and
        // their four seconds in the queue ahead of the one that matters. They are dropped at the front of the
        // queue instead, unasked, and the recording a person stopped on is answered at once.
        val first = track("01 - One.mp3", title = "One")
        val second = track("01 - Two.mp3", title = "Two")
        val third = track("01 - Three.mp3", title = "Three")
        val inTheWebsHands = CountDownLatch(1)
        val letThrough = CountDownLatch(1)
        val askedOfWeb = java.util.concurrent.CopyOnWriteArrayList<String>()
        model.coverSourceForChecks = object : CoverSource {
            override val name: String get() = "slow"
            override fun coverFor(query: CoverQuery): ByteArray? {
                if (query.title == "One") {
                    inTheWebsHands.countDown()
                    letThrough.await(10, TimeUnit.SECONDS)
                    // The one ask that was already in the web's hands when the person moved on: it is
                    // answered, and it is not what this check counts. What it counts is the asks still in
                    // the queue, which are the ones that must never reach the web at all.
                    return PICTURE
                }
                askedOfWeb.add(query.title)
                return PICTURE
            }
        }
        model.requestCover(first)
        assertTrue("the first ask holds the cover thread", inTheWebsHands.await(10, TimeUnit.SECONDS))
        model.requestCover(second)
        model.requestCover(third)
        letThrough.countDown()
        awaits("only the recording still standing was ever asked of the web", listOf("Three")) {
            askedOfWeb.toList()
        }
        assertEquals("and one cover reached the bar", 1, model.coverPublishesForChecks.size)
        assertEquals("Three", model.coverPublishesForChecks.last().title)
    }

    @Test
    fun `the bar is emptied the moment the phone moves to another recording`() {
        // A cover that takes a moment to find must not spend that moment wearing the album of the recording
        // that just stopped. The asking waits on however long the web takes; the clearing does not wait on it.
        val inTheWebsHands = CountDownLatch(1)
        val letThrough = CountDownLatch(1)
        web.picture = { query ->
            if (query.title == "Two") {
                inTheWebsHands.countDown()
                letThrough.await(10, TimeUnit.SECONDS)
            }
            PICTURE
        }
        model.requestCover(track("02 - Two.mp3", title = "Two"))
        assertTrue("the first recording's ask is in the web's hands", inTheWebsHands.await(10, TimeUnit.SECONDS))
        // The phone moves on. Whatever the first ask is doing, the bar is told it has no picture at once.
        model.requestCover(track("03 - Three.mp3", title = "Three"))
        assertNull("the bar was emptied as the phone moved, and not when an answer came", published())
        letThrough.countDown()
        awaits("the recording the phone moved to is painted when its own answer arrives", true) {
            published()?.bytes?.isNotEmpty() == true
        }
        assertEquals("and the recording it moved away from never painted the bar", "Three", published()?.title)
    }

    // -- W22 to W26: the picture inside the file, and the picture of a video ---------------------

    @Test
    fun `the cover inside the file is the cover the bar is told, and the web is never asked for it`() {
        // The person's own file is asked first, and the asking is the whole of the point: a storefront
        // answers the two names a file carries and can answer with a different pressing, while the bytes
        // inside the file are the cover of the thing being heard.
        val own = ByteArray(900) { (it % 199).toByte() }
        var askedOfTheFile = listOf<CoverQuery>()
        model.embeddedSourceForChecks = object : CoverSource {
            override val name: String get() = "embedded"
            override fun coverFor(query: CoverQuery): ByteArray? {
                askedOfTheFile += query
                return own
            }
        }
        val file = track("01 - Yesterday.mp3")
        val cover = coverOf(file)
        assertArrayEquals("the file's own cover did not reach the bar", own, cover!!.bytes)
        assertEquals("the bar names the recording the file's cover belongs to", "Yesterday", cover.title)
        assertEquals(DEFAULT_ARTIST, cover.artist)
        assertEquals("the file the person is hearing is the file that was read", file.absolutePath,
            askedOfTheFile.single().path)
        assertEquals("a file that carries its cover is never asked of the web", 0, web.asks.get())
    }

    @Test
    fun `a file's own cover is not kept in the cover cache, and does not move the number beside the switch`() {
        // The cache and its number are the web pictures this phone fetched for a recording. A file's own
        // cover is already kept - inside the file - and counting it beside a switch about fetching covers
        // off the web would be a number that does not answer the question the switch asks.
        val own = ByteArray(300) { (it % 71).toByte() }
        model.embeddedSourceForChecks = object : CoverSource {
            override fun coverFor(query: CoverQuery): ByteArray? = own
        }
        coverOf(track("01 - Yesterday.mp3"))
        assertEquals("nothing was kept", 0, cache().coverCount())
        assertEquals("No covers cached.", model.albumArtWordsForChecks())
    }

    @Test
    fun `a file found to carry its own cover takes the kept web copy of it back out of the cache`() {
        // The web is asked once, the answer is kept, and the same recording is played again - the road a
        // chain's copy takes when its host starts carrying the recording's own picture into it. The phone
        // asks the file before it asks the cache, so the second play never reaches the kept answer; and the
        // kept answer is the same JPEG the file is now holding, so the ask that finds the file's own cover
        // hands the duplicate back instead of leaving it on the phone for ever.
        val file = track("01 - Yesterday.mp3")
        coverOf(file)
        awaits("the web answer is kept", 1) { cache().coverCount() }
        val own = ByteArray(210) { (it % 101).toByte() }
        model.embeddedSourceForChecks = object : CoverSource {
            override val name: String get() = "embedded"
            override fun coverFor(query: CoverQuery): ByteArray? = own
        }
        assertArrayEquals("the file's own cover, and not the kept one", own, coverOf(file)!!.bytes)
        awaits("the kept copy of the same recording is taken back", 0) { cache().coverCount() }
        assertEquals(0L, cache().bytesUsed())
        assertEquals("No covers cached.", model.albumArtWordsForChecks())
        assertEquals("and the web was never asked again", 1, web.asks.get())
    }

    @Test
    fun `a file that carries no cover is cached and fetched exactly as it always was`() {
        // The file's own picture is asked *before* the cache, so every file without one walks the road it
        // walked before this existed: the cache answers the second play, and the web answers the first.
        model.embeddedSourceForChecks = object : CoverSource {
            override fun coverFor(query: CoverQuery): ByteArray? = null
        }
        val first = coverOf(track("01 - Yesterday.mp3"))
        val second = coverOf(track("Yesterday.mp3"))
        assertEquals("the same cover, the second time over", first, second)
        assertEquals("the cache answered, so the web was asked once", 1, web.asks.get())
        assertEquals("one cover, kept as always", 1, cache().coverCount())
    }

    @Test
    fun `the picture of a video is the thumbnail fetched for it, and no recording's cover is kept for it`() {
        val thumb = ByteArray(600) { (it % 151).toByte() }
        val askedIds = mutableListOf<String>()
        model.thumbSourceForChecks = ThumbSource { id ->
            askedIds += id
            thumb
        }
        val before = model.coverPublishesForChecks.size
        model.requestVideoCover("dQw4w9WgXcQ", "Never Gonna Give You Up")
        awaits("the video's frame reaches the bar", true) { model.coverPublishesForChecks.size > before }
        val cover = model.coverPublishesForChecks.last()
        assertArrayEquals("the video's own frame did not arrive", thumb, cover.bytes)
        assertEquals("Never Gonna Give You Up", cover.title)
        assertEquals(listOf("dQw4w9WgXcQ"), askedIds)
        assertEquals("a video's frame is not a recording's cover, so nothing is kept", 0, cache().coverCount())
    }

    @Test
    fun `a video starting takes the last recording's cover off the bar, and a cover still on its way never arrives`() {
        // The bar is emptied on the press and not on the answer, and the number moves with it: an ask that
        // is already in the web's hands carries the picture of the recording it was made for, and a bar
        // standing on a video must not be moved onto it.
        val thumb = ByteArray(420) { (it % 131).toByte() }
        model.thumbSourceForChecks = ThumbSource { thumb }
        val inTheWebsHands = CountDownLatch(1)
        val letThrough = CountDownLatch(1)
        web.picture = { query ->
            if (query.title == "Two") {
                inTheWebsHands.countDown()
                letThrough.await(10, TimeUnit.SECONDS)
            }
            PICTURE
        }
        val before = model.coverPublishesForChecks.size
        model.requestCover(track("02 - Two.mp3", title = "Two"))
        assertTrue("the recording's ask is in the web's hands", inTheWebsHands.await(10, TimeUnit.SECONDS))
        model.requestVideoCover("vid", "A row")
        assertNull("the bar was emptied as the video started", published())
        letThrough.countDown()
        // The thumbnail's ask is queued behind the recording's on the cover thread, so when the first of
        // the two reaches the bar, the other one has already made its own mind up about the bar.
        awaits("the video's frame reaches the bar", true) { model.coverPublishesForChecks.size > before }
        assertEquals("and the recording the phone moved away from never painted it", 1,
            model.coverPublishesForChecks.size - before)
        assertArrayEquals(thumb, published()?.bytes)
        assertEquals("A row", published()?.title)
    }

    /** Wait for the view model's own thread to bring [of] to [expected]. */

    private fun <T> awaits(what: String, expected: T, of: () -> T): T {
        val deadline = System.currentTimeMillis() + DEADLINE_MS
        while (System.currentTimeMillis() < deadline) {
            val value = of()
            if (value == expected) return value
            Thread.sleep(10)
        }
        error("$what: expected $expected, got ${of()}")
    }

    companion object {
        /** The artist these checks tag their files with: a cover is kept under the artist and the title. */
        private const val DEFAULT_ARTIST = "The Submit"

        /** A picture, the size an album front at the Cover Art Archive's 250 px is. */
        private val PICTURE = ByteArray(1200) { (it % 251).toByte() }

        /** The two bytes an MP3 starts with when the file carries nothing else. */
        private val MP3 = byteArrayOf(0xFF.toByte(), 0xFB.toByte())

        /** How long a check waits for the view model's own thread to answer. */
        private const val DEADLINE_MS = 12_000L
    }
}
