// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The play bar, the now-playing sheet it lifts into, the cover painted on it, and the album art line
// in Settings - on a real window.
package mkd.ytmsd.phone

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.core.view.children
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A phone's own window, in the shape a real phone gives the app - 411 dp wide and 891 dp tall. */
private const val PHONE_WINDOW = "w411dp-h891dp-port"

/**
 * A phone laid sideways - the window that cannot pay for a line of the bar's, and the window a person
 * sees the now-playing sheet in too.
 */
private const val LAND_WINDOW = "w891dp-h411dp-land"

/**
 * One of the big phones: the 6.9-inch flagship shape - 440 dp across its narrower edge and 956 dp up
 * its taller one.
 * The window the person asked for smaller now-playing controls on, and the window the app's own
 * measures for a big phone are written against (see [Playbar.BIG_PHONE_SMALL_WIDTH_DP]).
 */
private const val BIG_WINDOW = "sw440dp-w440dp-h956dp-port"

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NowPlayingTest {

    @Before
    fun startOnAnIdlePhone() {
        PhonePlayback.resetForChecks()
    }

    @After
    fun putTheWindowsAway() {
        MainActivity.modelFactoryForChecks = null
        scenes.forEach { scene -> runCatching { scene.model.shutdown() } }
        scenes.clear()
    }

    private val scenes = mutableListOf<Scene>()


    @JvmField
    @Rule
    val files = TemporaryFolder()

    /** The folder this check's audio files live in. */
    private val dir get() = files.root

    /** A window, the view-model it reads, and the covers it is told to ask the web for. */
    private class Scene(
        val controller: ActivityController<MainActivity>,
        val model: SyncViewModel,
    ) {
        val window: MainActivity get() = controller.get()

        /** The bar the window is showing, wherever it is standing. */
        fun bar(): Playbar = window.playbarForChecks()

        /** Every bar in the window, so a check can say there is one and not two. */
        fun bars(): List<Playbar> = window.window.decorView.viewTree().filterIsInstance<Playbar>()

        /** The square the picture goes on, its placeholder, and the label beside it. */
        fun coverSquare(): ImageView = bar().albumCover
        fun coverNote(): View = bar().coverMissing

    }

    /** The player a check plays through: it takes what the window hands it and makes no sound. */
    private class SilentPlayer(context: Context) : PhonePlayer(context) {
        var streams = 0
        override fun play(file: File) { streams++ }
        override fun playStream(url: String, headers: Map<String, String>, type: String) { streams++ }
        override fun pause() {}
        override fun stop() {}
    }

    /** The window, open, on a view-model of its own: no sound, no network, covers from a stub. */
    private fun opened(): Scene {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val player = SilentPlayer(context)
        val model = SyncViewModel().apply {
            playerFactoryForChecks = { player }
            extractorForChecks = CannedExtractor(context)
            coverSourceForChecks = object : CoverSource {
                override fun coverFor(query: CoverQuery): ByteArray? =
                    byteArrayOf(1, 2, 3)
            }
        }
        MainActivity.modelFactoryForChecks = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return model as T
            }
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup().also { it.visible() }
        val scene = Scene(controller, model)
        scenes += scene
        settleWindow()
        return scene
    }

    /**
     * The window rebuilt the way the phone rebuilds it: the window writes the state it is asked for,
     * the window is thrown away, and the state it wrote is the state the new window is handed.
     * The check does not write the saved bundle by hand.
     */
    private fun rebuild(scene: Scene): Scene {
        scene.controller.recreate()
        settleWindow()
        return scene
    }

    /** The YouTube answers a window searches with, with no interpreter and no network. */
    private class CannedExtractor(context: Context) : YouTubeExtractor(context) {
        override fun search(query: String): List<YouTubeHit> = emptyList()

        override fun resolve(videoId: String): StreamInfo =
            StreamInfo("https://example.test/$videoId", emptyMap(), "progressive")
    }


    // -- N1 to N4: one bar, moved into the sheet and back out of it ----------------------

    @Test
    fun `one bar stands on the player page, and no sheet is showing`() {
        val scene = opened()
        assertEquals(MainActivity.PAGE_PLAYER, scene.window.pageKeyForChecks())
        assertFalse("the window is not showing a sheet", scene.window.isNowPlayingForChecks())
        assertEquals("one bar in the window", 1, scene.bars().size)
        assertSame("the bar stands on the player page", scene.window.playerPage, scene.bar().parent)
        assertTrue("the bar is on the player page", scene.window.playerPage.viewTree().contains(scene.bar()))
    }

    @Test
    fun `opening the sheet moves that bar into it, and does not copy it`() {
        val scene = opened()
        val bar = scene.bar()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        assertSame("the same bar, not a second one", bar, scene.bar())
        assertEquals("still one bar in the window", 1, scene.bars().size)
        assertTrue("the bar has moved into the sheet", scene.window.nowPlayingSheet!!.viewTree().contains(bar))
        assertSame("the sheet holds the bar directly", scene.window.nowPlayingSheet, bar.parent)
        assertEquals(MainActivity.PAGE_NOW_PLAYING, scene.window.pageKeyForChecks())
        // The player page is not taken off: the sheet rides above it in the window's frame, and a page
        // taken off under a sheet is a page that has to be rebuilt when the sheet goes, which is the
        // way a bar ends up with two homes. What the sheet's form asks for is the bar, and the page
        // keeps its place.
        assertSame("the sheet rides on the player page", scene.window.playerPage.parent, scene.window.nowPlayingSheet!!.parent)
        assertEquals("the player page is still there under the sheet", View.VISIBLE, scene.window.playerPage.visibility)
    }

    @Test
    fun `closing the sheet moves the bar back, and the window's page with it`() {
        val scene = opened()
        val bar = scene.bar()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        scene.window.closeNowPlayingForChecks()
        settleWindow()
        letSheetTravel()
        assertSame("the same bar all the way", bar, scene.bar())
        assertEquals("still one bar in the window", 1, scene.bars().size)
        assertTrue("the bar is back on the player page", scene.window.playerPage.viewTree().contains(bar))
        assertFalse("no sheet showing", scene.window.isNowPlayingForChecks())
        assertEquals(MainActivity.PAGE_PLAYER, scene.window.pageKeyForChecks())
        assertEquals("the player page is showing again", View.VISIBLE, scene.window.playerPage.visibility)
    }

    @Test
    fun `the back button closes the sheet, as the close button does`() {
        val scene = opened()
        val bar = scene.bar()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        scene.window.pressBackForChecks()
        settleWindow()
        letSheetTravel()
        assertFalse("the sheet is closed", scene.window.isNowPlayingForChecks())
        assertEquals(MainActivity.PAGE_PLAYER, scene.window.pageKeyForChecks())
        assertTrue("the bar is back on the player page", scene.window.playerPage.viewTree().contains(bar))
        assertEquals("still one bar in the window", 1, scene.bars().size)
    }

    @Test
    fun `the sheet is asked down the window when it is put away, and up it when it is called back`() {
        // A sheet that is put away travels: the window asks the layer to cross the window, and the bar
        // it carries goes back to the player page only once it has got there - the ask is over at once,
        // so the back press, another swipe and the way back in are all answered while the layer is
        // still moving.
        val scene = opened()
        val bar = scene.bar()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        val sheet = scene.window.nowPlayingSheet!!
        sheet.laidAcrossTheWindow()
        scene.window.closeNowPlayingForChecks()
        settleWindow()
        assertEquals(
            "the sheet was asked down the whole height of the window it fills",
            0f to sheet.height.toFloat(), scene.window.lastSheetTravelForChecks,
        )
        assertEquals("and it is away once that travel is done", View.GONE, sheet.visibility)
        assertSame("and the bar it carries is back on the player page", scene.window.playerPage, bar.parent)
        assertEquals("the layer stands at the bottom again, where a sheet comes back from",
            0f, sheet.translationY, 0f,
        )
        scene.window.showNowPlayingForChecks()
        settleWindow()
        assertEquals(
            "and called back, it was asked up the same distance it was asked down",
            sheet.height.toFloat() to 0f, scene.window.lastSheetTravelForChecks,
        )
        assertEquals("standing on the sheet again", View.VISIBLE, sheet.visibility)
        assertSame("the same bar, in the sheet", sheet, bar.parent)
        assertEquals("still one bar in the window", 1, scene.bars().size)
    }

    @Test
    fun `a swipe down asks the sheet to travel down the window, and not to vanish off it`() {
        // The way the sheet is really put away: a swipe. The ask the person makes is answered with a
        // travel the length of the window, and not with a layer that is simply not there any more.
        val scene = opened()
        val bar = scene.bar()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        bar.laidAcrossScreen()
        val sheet = scene.window.nowPlayingSheet!!
        sheet.laidAcrossTheWindow()
        swipeDownOnSheet(scene, bar.upNextReadout.centreIn(bar))
        assertFalse("the swipe put the sheet away", scene.window.isNowPlayingForChecks())
        assertEquals(
            "and the sheet was asked down the window, which is what a person sees going",
            0f to sheet.height.toFloat(), scene.window.lastSheetTravelForChecks,
        )
    }

    // -- N5, N6: the page a rebuilt window opens on ---------------------------------------

    @Test
    fun `a window rebuilt with the sheet saved opens on the sheet, with the bar in it`() {
        val scene = opened()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        rebuild(scene)
        // The page a rebuilt window stands on is put back after the flows have painted the lists it is
        // put back onto, so the sheet arrives a moment after the window is open.
        assertTrue("the window opens on the sheet", awaitWindow { scene.window.isNowPlayingForChecks() })
        assertEquals(MainActivity.PAGE_NOW_PLAYING, scene.window.pageKeyForChecks())
        assertEquals("one bar", 1, scene.bars().size)
        assertTrue("and that bar is in the sheet", scene.window.nowPlayingSheet!!.viewTree().contains(scene.bar()))
    }

    @Test
    fun `a window rebuilt with nothing saved opens on the player page`() {
        val scene = opened()
        rebuild(scene)
        assertTrue("the window opens on the player page", awaitWindow { scene.window.pageKeyForChecks() == MainActivity.PAGE_PLAYER })
        assertFalse("and with no sheet showing", scene.window.isNowPlayingForChecks())
        assertEquals("one bar in the window", 1, scene.bars().size)
        assertSame("the bar stands on the player page", scene.window.playerPage, scene.bar().parent)
    }

    // -- N7, N8: the cover painted on the bar ---------------------------------------------

    @Test
    fun `the cover is the largest square the sheet can pay for, and not a crop of it`() {
        // A cover is a square, and the sheet cannot promise one: the picture takes whatever height the
        // window has left after the readouts, the controls and the strip, and standing up that is a
        // tall rectangle.
        val scene = opened()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        val pane = scene.bar().coverPane
        val square = scene.coverSquare()
        val exactly = View.MeasureSpec::makeMeasureSpec
        // A phone standing up: 411 dp of width, and far more height than width.
        pane.measure(exactly(1000, View.MeasureSpec.EXACTLY), exactly(1800, View.MeasureSpec.EXACTLY))
        assertEquals("the cover keeps its own width", 1000, square.measuredWidth)
        assertEquals("and takes no more height than its width", 1000, square.measuredHeight)
        // The same sheet on a phone lying sideways: the width is not the short edge, so the height is.
        pane.measure(exactly(1800, View.MeasureSpec.EXACTLY), exactly(600, View.MeasureSpec.EXACTLY))
        assertEquals("a short sheet squares on its height", 600, square.measuredWidth)
        assertEquals("and gives the rest of its width back", 600, square.measuredHeight)
        assertEquals(
            "the whole picture is drawn, so nothing is cut off to make the box",
            ImageView.ScaleType.FIT_CENTER,
            square.scaleType,
        )
    }

    @Test
    fun `the bar paints the cover the phone has for the track it is playing`() {
        val scene = opened()
        scene.bar().showCover(picture())
        assertTrue("the square painted", awaitWindow { scene.coverSquare().drawable is BitmapDrawable })
        assertTrue("the bar is painting a cover", scene.window.checkPlaybarIsPaintingAcoverForChecks())
        val painted = scene.coverSquare().drawable
        assertTrue("the square carries a bitmap", painted is BitmapDrawable)
        assertEquals("the whole picture arrived", 2, (painted as BitmapDrawable).bitmap.width)
        assertEquals("the whole picture arrived", 3, painted.bitmap.height)
        assertEquals("no note under a picture", View.GONE, scene.coverNote().visibility)
    }

    @Test
    fun `no picture is the bar's own note, and bytes that do not decode are the same note`() {
        // The pane does not switch two widgets to say it has no picture: the note sits behind the image
        // and shows when there is nothing on top of it. Bytes that a decoder will not take are no
        // picture, and they leave the note showing rather than a square that painted half a picture.
        val scene = opened()
        scene.bar().showCover(picture())
        assertTrue("the square painted first", awaitWindow { scene.coverSquare().drawable is BitmapDrawable })
        assertEquals("and the note is out of the way", View.GONE, scene.coverNote().visibility)
        scene.bar().showCover(null)
        assertTrue("the note came back", awaitWindow { scene.coverNote().visibility == View.VISIBLE })
        // The framework's own `setImageBitmap(null)` is a `BitmapDrawable` carrying no bitmap, so the
        // square's answer to "is a picture on you" is the drawable's bitmap and not the drawable: a
        // square with a drawable that has no picture in it is a square showing the note.
        assertNull("and nothing is on the square", (scene.coverSquare().drawable as? BitmapDrawable)?.bitmap)
        scene.bar().showCover(byteArrayOf(1, 2, 3))
        assertTrue("bytes a decoder will not take leave the note showing", awaitWindow { scene.coverNote().visibility == View.VISIBLE })
        assertNull("and paint nothing on the square", (scene.coverSquare().drawable as? BitmapDrawable)?.bitmap)
    }

    // -- N8c, N8d: the picture of a YouTube video, and the bars it comes with ---------------

    /** A video's frame: 16:9, which is the shape no square pane can be filled with. */
    private fun widePicture(): ByteArray {
        val bitmap = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb(30, 120, 200))
        val out = ByteArrayOutputStream()
        assertTrue("the frame was made", bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
        return out.toByteArray()
    }

    @Test
    fun `a picture wider than the square is fitted into it whole, with a bar above it and a bar below it`() {
        // A YouTube video's thumbnail is the video's own frame, and the frame is 16:9 while the sheet's
        // square is a square. Filling the square from a wide picture would cut the left and right of
        // the video off and call it a fit; stretching it would make the singer wide.
        val scene = opened()
        scene.bar().showCover(widePicture())
        assertTrue("the frame is on the square", awaitWindow { scene.coverSquare().drawable is BitmapDrawable })
        val square = scene.coverSquare()
        val exactly = View.MeasureSpec::makeMeasureSpec
        square.measure(exactly(1000, View.MeasureSpec.EXACTLY), exactly(1000, View.MeasureSpec.EXACTLY))
        square.layout(0, 0, 1000, 1000)
        // Where the picture lands is the view's own scaling of the picture's rectangle - the framework
        // leaves the drawable at its own size and hands the canvas a matrix, so the rectangle the
        // matrix moves is the place a person sees the video, and the air the matrix leaves out is the
        // two bars.
        val landed = RectF(0f, 0f, 320f, 180f)
        square.imageMatrix.mapRect(landed)
        assertEquals("the whole frame is drawn from the left edge of the square: nothing was cut off",
            0.0, landed.left.toDouble(), 0.5)
        assertEquals("and across the square's whole width", 1000.0, landed.right.toDouble(), 0.5)
        val tall = landed.height().toDouble()
        assertTrue("the frame keeps its own shape instead of filling the height it was offered: $tall",
            tall in 560.0..565.0)
        assertTrue("so the sheet keeps a bar above the picture: ${landed.top}", landed.top > 1.0)
        assertEquals("and a bar the same size below it",
            landed.top.toDouble(), 1000.0 - landed.bottom.toDouble(), 0.5)
        // And the air is the sheet's, not a stretched part of the picture: the frame's own colour is
        // only where the frame was put.
        val painted = Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888)
        square.draw(Canvas(painted))
        // `getPixel` hands back the colour with the alpha the drawing put on it, and `Color.rgb` hands
        // back the colour with an alpha of its own: what is compared is the colour, which is the bottom
        // three bytes.
        val frame = Color.rgb(30, 120, 200) and 0xFFFFFF
        assertEquals("the middle of the square is the frame", frame, painted.getPixel(500, 500) and 0xFFFFFF)
        assertTrue("the air above it is not the frame, but the sheet's own bar",
            painted.getPixel(500, 60) and 0xFFFFFF != frame)
        assertTrue("and the air below it is another", painted.getPixel(500, 940) and 0xFFFFFF != frame)
    }

    @Test
    fun `a YouTube row that starts is played with its own thumbnail on the square, not a record's cover`() {
        // The row a person pressed has no file and no tags, so it has nothing to look a cover up by -
        // but it has an id, and the id is the address of the video's own frame. The play order carries
        // the id to the window, and the window asks for the picture with it.
        val scene = opened()
        val thumb = widePicture()
        val askedIds = mutableListOf<String>()
        scene.model.thumbSourceForChecks = ThumbSource { id ->
            askedIds += id
            thumb
        }
        scene.bar().showCover(picture())
        assertTrue("a record's cover is on the square first",
            awaitWindow { scene.coverSquare().drawable is BitmapDrawable })

        scene.window.showSearchHitsForTest(listOf("Hit one", "Hit two"))
        settleWindow()
        scene.model.selectTab(PlayerTabs.SEARCH_KEY)
        settleWindow()
        scene.model.playSearchResult(1)

        assertTrue("the video's own frame never reached the square", awaitWindow {
            (scene.coverSquare().drawable as? BitmapDrawable)?.bitmap?.width == 320
        })
        assertEquals("the row pressed is not the video asked about", listOf("test-1"), askedIds)
        assertEquals("and the two words are out of the way under a picture",
            View.GONE, scene.coverNote().visibility)
    }

    // -- N9, N10: the Settings page's switch and the words beside it ---------------------
    @Test
    fun `the settings page shows the switch and the words beside it, as the view model publishes them`() {
        val scene = opened()
        scene.window.showSettingsForChecks()
        settleWindow()
        assertTrue("the switch is on the page", scene.window.checkAlbumArtSettingIsShownForChecks())
        assertEquals("a phone that has kept nothing says so", "No covers cached.", scene.window.albumArtLineWordsForChecks())
        scene.model.setAlbumArtCache(false)
        settleWindow()
        assertFalse("the switch shows the state the view model published", scene.window.shownAlbumArt())
        assertTrue(scene.window.checkAlbumArtSettingIsShownForChecks())
        assertEquals("No covers cached.", scene.window.albumArtLineWordsForChecks())
    }

    @Test
    fun `keeping a cover moves the words beside the switch to the count and size that keeping published`() {
        val scene = opened()
        scene.window.showSettingsForChecks()
        settleWindow()
        scene.model.requestCover(track("01 - Yesterday.mp3"))
        assertTrue("the cover is kept", awaitWindow { scene.model.albumArtCount.value == 1 })
        settleWindow()
        assertEquals(
            CoverCache.albumArtCacheLine(1, 3L),
            scene.window.albumArtLineWordsForChecks(),
        )
        assertTrue("the switch and its words agree", scene.window.checkAlbumArtSettingIsShownForChecks())
        scene.model.setAlbumArtCache(false)
        settleWindow()
        assertEquals("the kept covers went with the switch", "No covers cached.", scene.window.albumArtLineWordsForChecks())
        assertTrue(scene.window.checkAlbumArtSettingIsShownForChecks())
    }

    // -- N11: the Settings page's total for the phone's own music --------------------------

    @Test
    fun `the settings page's total line is the phone's music total, and it follows what the view model publishes`() {
        val scene = opened()
        scene.window.showSettingsForChecks()
        settleWindow()
        // A phone with nothing in its chain folders says so in words, and does not offer a zero to read.
        assertEquals("a phone with no music on it says so",
            ChainSettings.dataWords(0, 0L), scene.window.dataLineWordsForChecks())
        // The number the page writes is the number the view model published, and the page never walks a
        // folder to write it - so a check hands the view model the pair a walk would have produced, and
        // asks the page what it is standing now (see [SyncViewModel.measureDataOnPhone]).
        scene.model.publishDataReadoutForChecks(417, 4_900_000_000L)
        assertTrue("the page never painted the total it was given: " + scene.window.dataLineWordsForChecks(),
            awaitWindow {
                scene.window.dataLineWordsForChecks() == ChainSettings.dataWords(417, 4_900_000_000L)
            })
        assertEquals("Music on this phone: 417 file(s), 4.90 GB.", scene.window.dataLineWordsForChecks())
    }

    /** A real picture, made here: a 2 x 3 PNG a decoder will take. */
    private fun picture(): ByteArray {
        val bitmap = Bitmap.createBitmap(2, 3, Bitmap.Config.ARGB_8888)
        bitmap.setPixel(0, 0, Color.rgb(200, 30, 30))
        val out = ByteArrayOutputStream()
        assertTrue("the picture was made", bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
        return out.toByteArray()
    }

    /** A file to ask a cover for: an MP3 carrying the two tags a cover is kept under. */
    private fun track(name: String, artist: String? = DEFAULT_ARTIST, title: String? = null): File =
        File(File(dir, "tracks").also { it.mkdirs() }, name).apply {
            writeBytes(tagBytes(artist, title ?: nameOf(name)))
        }

    /** The title a file's own name carries, the way the phone reads it: the words after the track number. */
    private fun nameOf(name: String): String =
        name.substringBeforeLast('.').let { stem ->
            val cut = stem.indexOf(" - ")
            if (cut >= 0) stem.substring(cut + 3) else stem
        }

    /** An MP3 whose ID3v2.3 tag carries [artist] and [title], over the two bytes a file starts with. */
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
        return head + bytes + byteArrayOf(0xFF.toByte(), 0xFB.toByte())
    }

    // -- How the sheet is opened and put away: a press in the bar's blank air opens it, the bar takes
    // no gesture there at all, and the strip's own drags stay its own. The window is the one under test
    // - the bar asks, the window moves it, and the band of controls is where the thumb is.

    @Test
    fun `a press in the bar's blank air opens the sheet, and the bar goes back the way it came`() {
        val scene = opened()
        val bar = scene.bar()
        assertFalse("the window is not showing a sheet before the press", scene.window.isNowPlayingForChecks())
        // The invisible press the band's blank air carries: the same question a thumb in the space
        // between two controls asks the view. Where the space actually is, and that a control does not
        // answer a press in it, are the checks under this one - this one is about the window moving the
        // bar when the press asks.
        bar.openSheetButton.performClick()
        settleWindow()
        assertTrue("the press in the bar's blank air did not open the sheet", scene.window.isNowPlayingForChecks())
        assertEquals("the same bar, moved into the sheet", 1, scene.bars().size)
        assertSame("the sheet holds the bar directly", scene.window.nowPlayingSheet, bar.parent)
        // Closed the way the sheet's swipe down closes it: the bar is back on the player page.
        scene.window.closeNowPlayingForChecks()
        settleWindow()
        letSheetTravel()
        assertFalse("the sheet is closed", scene.window.isNowPlayingForChecks())
        assertSame("the bar is back on the player page", scene.window.playerPage, bar.parent)
    }

    @Test
    fun `the band's blank air carries the invisible open, under the row of controls`() {
        val scene = opened()
        val bar = scene.bar()
        assertSame("the invisible open is in the band the controls ride in",
            bar.controlsAndReadout, bar.openSheetButton.parent)
        assertTrue(
            "and it lies under the row, so a control still answers a press on itself",
            bar.controlsAndReadout.indexOfChild(bar.openSheetButton) <
                bar.controlsAndReadout.indexOfChild(bar.controlRow),
        )
        assertNull("it is invisible: a band with a painted panel in it is not blank air",
            bar.openSheetButton.background)
        assertEquals("and it says what a press on it opens",
            "Now playing - press to open", bar.openSheetButton.contentDescription?.toString())
        // Its height is named and not `MATCH_PARENT`: a child that asks to match a wrapping parent's
        // height is measured against the room that parent's parent offered, and the bar under the list
        // of files would grow to the whole page the moment the invisible open was laid under its
        // controls.
        val density = bar.resources.displayMetrics.density
        val air = bar.openSheetButton.layoutParams as android.widget.FrameLayout.LayoutParams
        assertEquals("the bar's open is as tall as the band it lies in, and no taller",
            (Playbar.BAR_PLAY_DP * density).toInt() - (Playbar.ROW_OVERHANG_DP * density).toInt(), air.height)
        scene.window.showNowPlayingForChecks()
        settleWindow()
        assertEquals("and the sheet's open is as tall as the sheet's band",
            (Playbar.NOW_PLAYING_PLAY_DP * density).toInt() - (Playbar.ROW_OVERHANG_DP * density).toInt(),
            (bar.openSheetButton.layoutParams as android.widget.FrameLayout.LayoutParams).height)
    }

    @Test
    @Config(sdk = [34], qualifiers = PHONE_WINDOW)
    fun `a touch in the band's blank air reaches the open, and presses no control of the transport`() {
        val scene = opened()
        val bar = scene.bar()
        bar.laidAcrossScreen()
        var plays = 0
        bar.onPlayPause = { plays++ }
        assertFalse("the window is not showing a sheet before the press", scene.window.isNowPlayingForChecks())
        // The air the row keeps between its controls: the row's weighted spacer, which is the one place
        // in the band that belongs to no button. The row's own midpoint is not that place - the play
        // button is built to land on the bar's middle - so the blank air is looked for where it is, and
        // not where it might be.
        val air = (0 until bar.controlRow.childCount)
            .map { bar.controlRow.getChildAt(it) }
            .first { !it.isClickable && it !== bar.volumePercent }
        assertTrue("the row's blank air has a width a thumb can land in", air.width > 0)
        val (x, y) = air.centreIn(bar)
        bar.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, x, y, 0))
        bar.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_UP, x, y, 0))
        settleWindow()
        assertTrue("a press in the band's blank air did not open the sheet", scene.window.isNowPlayingForChecks())
        assertNull("and the press opened no volume dial", bar.volumePopup)
        assertEquals("and the press was taken by no control of the transport", 0, plays)
    }

    @Test
    fun `a swipe up on the bar asks for nothing - the sheet is opened by a press`() {
        val scene = opened()
        val bar = scene.bar()
        bar.laidAcrossScreen()
        // A bar at the bottom of the window no longer claims a swipe up: the strip's drag and the
        // dial's drag travel the same way, and a bar that took the gesture would answer them with a
        // sheet. The direction is left to the widgets under the finger, and the sheet comes from the
        // band's invisible press.
        val (x, y) = bar.progressRow.centreIn(bar)
        val rise = 40f * bar.resources.displayMetrics.density
        bar.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, x, y, 0))
        bar.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_MOVE, x, y - rise, 0))
        bar.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_UP, x, y - rise, 0))
        settleWindow()
        assertFalse("a swipe up on the bar opened a sheet", scene.window.isNowPlayingForChecks())
        assertSame("and the bar never left the player page", scene.window.playerPage, bar.parent)
    }

    @Test
    fun `a sideways drag on the strip seeks the track and asks for no sheet`() {
        val scene = opened()
        val bar = scene.bar()
        bar.laidAcrossScreen()
        bar.progressRow.layout(0, 0, bar.width, 60)
        bar.progress.layout(0, 0, bar.width - 120, 60)
        bar.showProgress(0L, 10_000L)
        var seeked: Long? = null
        bar.onSeek = { played -> seeked = played }
        // The press lands a quarter along the groove, so the drag the check asks about travels along
        // the groove and not off the end of it - a head parked at the last pixel of the strip is a seek
        // of the whole file, and the check is about a drag that seeks, not about the end of a file.
        val x = bar.width / 4f
        val y = 30f
        val shove = 40f * bar.resources.displayMetrics.density
        bar.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, x, y, 0))
        bar.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_MOVE, x + shove, y, 0))
        bar.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_UP, x + shove, y, 0))
        settleWindow()
        assertTrue(
            "a sideways drag on the strip did not seek the track: $seeked of 10000",
            seeked != null && seeked!! > 0 && seeked!! < 10_000L,
        )
        assertFalse("and a sideways drag on the strip is not a swipe into the sheet", scene.window.isNowPlayingForChecks())
    }

    @Test
    fun `the sheet's rows are the up-next line, the cover, the track and album, the controls, the modes, the readout, and the strip`() {
        val scene = opened()
        val bar = scene.bar()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        // The order is the bar's own column: the sheet is the frame the bar is standing in, and the
        // bar's rows are inside it. A check that asked the sheet about the bar's rows would read six
        // -1s and call them an order.
        val at = listOf(
            bar.upNextReadout, bar.coverPane, bar.trackReadout, bar.controlsAndReadout, bar.extrasRow,
            bar.readoutRow, bar.progressRow,
        ).map { bar.indexOfChild(it) }
        assertTrue("the up-next line is the very top of the sheet: $at", at[0] < at[1])
        assertTrue("the picture is under it and above the recording's name: $at", at[1] < at[2])
        assertTrue("the name, and the album under it, are above the controls: $at", at[2] < at[3])
        assertTrue("the modes and volume come under the controls: $at", at[3] < at[4])
        assertTrue("the duration numbers come under those: $at", at[4] < at[5])
        assertTrue("and the strip comes last, under the numbers it is named by: $at", at[5] < at[6])
    }

    @Test
    @Config(sdk = [34], qualifiers = PHONE_WINDOW)
    fun `the duration readout stands above the strip it names, in the bar and in the sheet`() {
        val scene = opened()
        val bar = scene.bar()
        // The bar as it rides at the bottom of a window that has room for a line of its own: the
        // desktop writes its `0:00 / 0:00` on the line above the progress slider, and the phone keeps
        // that order - the numbers on their own line, the groove on the line under them.
        assertSame("the numbers stand on a line of their own", bar.readoutRow, bar.timeLabel.parent)
        assertSame("and that line is the bar's own, under the controls and not in the row of them",
            bar, bar.readoutRow.parent)
        assertTrue(
            "the strip's row carries the groove and nothing else",
            bar.progressRow.indexOfChild(bar.progress) >= 0 && bar.progressRow.indexOfChild(bar.timeLabel) < 0,
        )
        assertTrue("and the numbers' line is the line above the strip",
            bar.indexOfChild(bar.readoutRow) < bar.indexOfChild(bar.progressRow))
        assertFalse("the controls' band carries no numbers of its own", bar.controlsAndReadout.contains(bar.timeLabel))
        scene.window.showNowPlayingForChecks()
        settleWindow()
        assertTrue("and the sheet keeps the same order",
            bar.indexOfChild(bar.readoutRow) < bar.indexOfChild(bar.progressRow))
    }

    @Test
    fun `the sheet's volume dial takes the whole width the modes leave it, and is drawn smaller than its row`() {
        val scene = opened()
        val bar = scene.bar()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        val line = bar.extrasRow
        val dial = bar.volumeDial
        val density = bar.resources.displayMetrics.density
        // The line reads left to right as the person asked for it: the volume leads - the number, and
        // the dial that takes the rest of the width - and the queue's two modes follow it at the line's
        // right end.
        assertTrue(
            "the volume leads the line and the two modes come after it: ${line.names()}",
            line.indexOfChild(bar.volumePercent) < line.indexOfChild(dial) &&
                line.indexOfChild(dial) < line.indexOfChild(bar.shuffleButton) &&
                line.indexOfChild(bar.shuffleButton) < line.indexOfChild(bar.stopAfterButton),
        )
        // The two weighted spacers that used to flank the dial are gone, and this is the check that
        // keeps them gone.
        val weighted = line.children.count {
            (it.layoutParams as android.widget.LinearLayout.LayoutParams).weight > 0f
        }
        assertEquals("the dial is the only weighted member of the line", 1, weighted)
        val ink = dial.layoutParams as android.widget.LinearLayout.LayoutParams
        assertEquals("the dial takes the width the line has left to it", 0, ink.width)
        assertEquals("and takes all of it", 1f, ink.weight, 0f)
        assertEquals(
            "the row it rides in is the touch floor, and no taller for the sake of a bigger handle",
            (Playbar.NOW_PLAYING_VOLUME_DP * density).toInt(), ink.height,
        )
        assertEquals(
            "the groove is a finger's 8 dp - thinner than the row it was drawn in before",
            (Playbar.NOW_PLAYING_VOLUME_GROOVE_DP * density).toInt(), dial.grooveHeightPx,
        )
        assertEquals(
            "and the blob is the 17 dp it is drawn at - half the 34 dp it was, on a groove that did not move",
            (Playbar.NOW_PLAYING_VOLUME_HANDLE_DP * density).toInt(), dial.handlePx,
        )
        assertTrue(
            "and it is small enough for the groove to show either side of it: $dial",
            dial.handlePx * 2 < ink.height,
        )
        // The two modes the person asked for are still there at the sizes the sheet draws them,
        // unpushed by the dial that now takes the rest of the line.
        assertEquals(
            "the shuffle keeps its sheet box",
            (Playbar.NOW_PLAYING_SHUFFLE_DP * density).toInt(), bar.shuffleButton.layoutParams.width,
        )
        assertEquals(
            "and so does the square",
            (Playbar.NOW_PLAYING_STOP_DP * density).toInt(), bar.stopAfterButton.layoutParams.width,
        )
    }

    @Test
    fun `the sheet's two modes keep the touch floor, with half the field they used to carry and the glyphs they had`() {
        // The person asked for the shuffle and the square to be smaller, and for the glyphs to stay the
        // size they are.
        val scene = opened()
        val bar = scene.bar()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        bar.laidAcrossScreen()
        val density = bar.resources.displayMetrics.density
        // The boxes these two controls were laid out in before the person asked for smaller ones of them.
        val was = listOf(
            Triple("the shuffle", bar.shuffleButton, 66f),
            Triple("the square", bar.stopAfterButton, 60f),
        )
        for ((name, button, wasBoxDp) in was) {
            val drawn = button.inkPx()
            val room = (button.width - drawn) / 2f
            val wasRoom = (wasBoxDp * density - drawn) / 2f
            assertEquals(
                "$name keeps the phone's 44 dp floor, so a thumb still lands on it",
                (Playbar.MIN_TOUCH_DP * density).toInt(), button.width,
            )
            assertTrue(
                "$name's field is its glyph with half the padding it used to carry: $room of $wasRoom",
                room <= wasRoom * 0.5f + 1f,
            )
            assertTrue(
                "and $name still wears a field around its glyph, and is not a bare glyph: $room",
                room > 0f,
            )
        }
        // The glyphs are drawn at the size they were: the sheet's modes take the bar's ink half again,
        // and this is untouched by the boxes coming in - a tighter field, the same glyph inside it.
        assertEquals(
            "the shuffle's glyph is drawn at the sheet's own fraction of its ink",
            Playbar.NOW_PLAYING_MODE_FRACTION, bar.shuffleButton.fraction, 0f,
        )
        assertEquals(
            "and so is the square's",
            Playbar.NOW_PLAYING_MODE_FRACTION, bar.stopAfterButton.fraction, 0f,
        )
    }

    @Test
    @Config(sdk = [34], qualifiers = PHONE_WINDOW)
    fun `the sheet's transport keeps its boxes on an ordinary phone`() {
        val scene = opened()
        val bar = scene.bar()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        val density = bar.resources.displayMetrics.density
        assertEquals("the play button keeps the box the sheet was built at",
            (Playbar.NOW_PLAYING_PLAY_DP * density).toInt(), bar.playButton.layoutParams.width)
        assertEquals("and so does the button beside it",
            (Playbar.NOW_PLAYING_PREV_DP * density).toInt(), bar.prevButton.layoutParams.width)
        assertEquals("and so does the other one",
            (Playbar.NOW_PLAYING_PREV_DP * density).toInt(), bar.nextButton.layoutParams.width)
        assertEquals("and the glyph is drawn at the sheet's own fraction of its ink",
            Playbar.NOW_PLAYING_TRANSPORT_FRACTION, bar.playButton.fraction, 0f)
    }

    @Test
    @Config(sdk = [34], qualifiers = BIG_WINDOW)
    fun `the sheet's transport comes in a little on a big phone`() {
        // The sheet's boxes were chosen on a phone of six and a half inches, and on the big ones the
        // person read them as too large. They come in - the fields, the glyphs inside them, and the air
        // under the row they ride in - and the queue's two modes do not, because those are already at
        // the phone's touch floor.
        val scene = opened()
        val bar = scene.bar()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        val density = bar.resources.displayMetrics.density
        val shrink = Playbar.BIG_PHONE_SHEET_SCALE
        // The boxes are rounded to the dp first, exactly as the bar rounds them, and then taken to
        // pixels the way the bar's own `dp` does - a check that rounded once would disagree with the
        // bar about a dp on a phone whose density is not a whole number.
        val playBox = (Playbar.NOW_PLAYING_PLAY_DP * shrink).roundToInt()
        val prevBox = (Playbar.NOW_PLAYING_PREV_DP * shrink).roundToInt()
        assertEquals("the play button's field is the sheet's box shrunk for this phone",
            (playBox * density).toInt(), bar.playButton.layoutParams.width)
        assertEquals("and so is the button beside it",
            (prevBox * density).toInt(), bar.prevButton.layoutParams.width)
        assertEquals("and so is the other one",
            (prevBox * density).toInt(), bar.nextButton.layoutParams.width)
        assertEquals("the glyph comes in with its field, so the button is smaller and not the glyph",
            Playbar.NOW_PLAYING_TRANSPORT_FRACTION * shrink, bar.playButton.fraction, 0f)
        assertEquals("and the band the row rides in follows the row down",
            (playBox * density).toInt() - (Playbar.ROW_OVERHANG_DP * density).toInt(),
            (bar.openSheetButton.layoutParams as android.widget.FrameLayout.LayoutParams).height)
        assertEquals("the shuffle keeps the touch floor on this phone as on every other",
            (Playbar.NOW_PLAYING_SHUFFLE_DP * density).toInt(), bar.shuffleButton.layoutParams.width)
        assertEquals("and so does the square",
            (Playbar.NOW_PLAYING_STOP_DP * density).toInt(), bar.stopAfterButton.layoutParams.width)

        // And the bar under the list of files is the bar it always was.
        scene.window.closeNowPlayingForChecks()
        settleWindow()
        assertEquals("the bar under the list of files is drawn at the boxes it has always had",
            (Playbar.BAR_PLAY_DP * density).toInt(), bar.playButton.layoutParams.width)
        assertEquals("and its glyphs are drawn at the size they have always been drawn",
            1f, bar.playButton.fraction, 0f)
    }

    @Test
    fun `the bar on the player page hides the volume, and its dial is the popup's size`() {
        val scene = opened()
        val bar = scene.bar()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        scene.window.closeNowPlayingForChecks()
        settleWindow()
        letSheetTravel()
        val density = bar.resources.displayMetrics.density
        assertEquals("the volume line is away with the cover", View.GONE, bar.extrasRow.visibility)
        assertEquals(
            "the groove is the popup's 6 dp",
            (Playbar.VOLUME_GROOVE_DP * density).toInt(), bar.volumeDial.grooveHeightPx,
        )
        assertEquals(
            "and the handle the popup's 28 dp",
            (Playbar.VOLUME_HANDLE_DP * density).toInt(), bar.volumeDial.handlePx,
        )
    }

    @Test
    fun `a swipe down on the sheet, from the play button, puts it away`() {
        val scene = opened()
        val bar = scene.bar()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        bar.laidAcrossScreen()
        assertTrue("the sheet is open before the swipe", scene.window.isNowPlayingForChecks())
        val (x, y) = bar.playButton.centreIn(bar)
        val fall = 40f * bar.resources.displayMetrics.density
        bar.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, x, y, 0))
        bar.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_MOVE, x, y + fall, 0))
        bar.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_UP, x, y + fall, 0))
        settleWindow()
        assertFalse("a swipe down did not put the sheet away", scene.window.isNowPlayingForChecks())
        assertSame("and the bar is back on the player page", scene.window.playerPage, bar.parent)
    }

    /** A swipe down handed to the sheet, and not to the bar - the way a finger hands it. */
    private fun swipeDownOnSheet(
        scene: Scene,
        where: Pair<Float, Float>,
        fallDp: Float = 60f,
        arcDp: Float = 0f,
    ) {
        val sheet = scene.window.nowPlayingSheet!!
        val density = scene.bar().resources.displayMetrics.density
        val fall = fallDp * density
        val landed = where.first + arcDp * density to where.second + fall
        val down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, where.first, where.second, 0)
        val took = sheet.dispatchTouchEvent(down)
        down.recycle()
        assertTrue(
            "the sheet's own views took the press that began the swipe, so the phone sends it the rest",
            took,
        )
        val move = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_MOVE, landed.first, landed.second, 0)
        val moved = sheet.dispatchTouchEvent(move)
        move.recycle()
        assertTrue(
            "the bar kept the swipe after handing out its own cancel - a swipe it put down here is never answered",
            moved,
        )
        val up = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_UP, landed.first, landed.second, 0)
        sheet.dispatchTouchEvent(up)
        up.recycle()
        settleWindow()
    }

    @Test
    fun `a swipe down on the sheet, from the picture, puts it away`() {
        // The place a person actually swipes from, and the place that never worked. Nothing over the
        // picture is a control - the pane, the note, and the square itself all refuse a press - so
        // nothing took the press that begins a gesture, the phone sent the rest of the swipe to nobody,
        // and the sheet sat there open.
        val scene = opened()
        val bar = scene.bar()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        bar.laidAcrossScreen()
        assertTrue("the sheet is open before the swipe", scene.window.isNowPlayingForChecks())
        val (x, y) = bar.coverPane.centreIn(bar)
        assertTrue("and the picture is a pane a swipe can start in: $x, $y", y > 0f)
        swipeDownOnSheet(scene, x to y)
        assertFalse(
            "a swipe down from the picture did not put the sheet away",
            scene.window.isNowPlayingForChecks(),
        )
        assertSame("and the bar is back on the player page", scene.window.playerPage, bar.parent)
    }

    @Test
    fun `a swipe down the whole sheet, from the picture, puts it away however far the thumb swung`() {
        // The same press, taken the way an arm takes it. A person who means to put the sheet away from
        // the picture falls the height of the picture, and a thumb that falls that far falls it in a
        // swing: it is a good width off the line it started on long before it reaches the controls.
        val scene = opened()
        val bar = scene.bar()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        bar.laidAcrossScreen()
        assertTrue("the sheet is open before the swipe", scene.window.isNowPlayingForChecks())
        val (x, y) = bar.coverPane.centreIn(bar)
        swipeDownOnSheet(scene, x to y, fallDp = 160f, arcDp = 60f)
        assertFalse(
            "a long swipe down from the picture did not put the sheet away",
            scene.window.isNowPlayingForChecks(),
        )
        assertSame("and the bar is back on the player page", scene.window.playerPage, bar.parent)
    }

    @Test
    fun `a swipe down on the sheet, from the line above the picture, puts it away`() {
        // The very top of the sheet, above the picture: a line of words, and the air beside it.
        val scene = opened()
        val bar = scene.bar()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        bar.laidAcrossScreen()
        assertTrue("the sheet is open before the swipe", scene.window.isNowPlayingForChecks())
        swipeDownOnSheet(scene, bar.upNextReadout.centreIn(bar))
        assertFalse(
            "a swipe down from the line above the picture did not put the sheet away",
            scene.window.isNowPlayingForChecks(),
        )
    }

    @Test
    fun `a bar that is not the sheet takes no press in its own air`() {
        // The other half of the rule, and the half that keeps the player page working. A bar riding
        // under the list of files is opened by a press in its air and not by a swipe, and the drags
        // under a thumb there - the strip's seek, the dial's volume - belong to the strip and the dial.
        val scene = opened()
        val bar = scene.bar()
        bar.laidAcrossScreen()
        val (x, y) = bar.readoutRow.centreIn(bar)
        val down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, x, y, 0)
        val took = bar.onTouchEvent(down)
        down.recycle()
        assertFalse("a press in the collapsed bar's air is not the bar's to take", took)
    }

    @Test
    fun `a swipe up on the sheet is left where it landed - the sheet stays open`() {
        val scene = opened()
        val bar = scene.bar()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        bar.laidAcrossScreen()
        val (x, y) = bar.playButton.centreIn(bar)
        val rise = 40f * bar.resources.displayMetrics.density
        bar.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, x, y, 0))
        bar.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_MOVE, x, y - rise, 0))
        bar.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_UP, x, y - rise, 0))
        settleWindow()
        assertTrue("a swipe up is not the way a sheet closes", scene.window.isNowPlayingForChecks())
    }

    @Test
    fun `a press on the play button is a press, and not a way into the sheet`() {
        val scene = opened()
        val bar = scene.bar()
        bar.laidAcrossScreen()
        var plays = 0
        bar.onPlayPause = { plays++ }
        val (x, y) = bar.playButton.centreIn(bar)
        bar.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, x, y, 0))
        bar.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_UP, x, y, 0))
        settleWindow()
        assertEquals("the play button pressed", 1, plays)
        assertFalse("and a press on a button is not a swipe into the sheet", scene.window.isNowPlayingForChecks())
    }

    @Test
    fun `a downward drag on the strip is a seek, and not a sheet`() {
        val scene = opened()
        val bar = scene.bar()
        bar.laidAcrossScreen()
        bar.progressRow.layout(0, 0, bar.width, 60)
        bar.progress.layout(0, 0, bar.width - 120, 60)
        bar.showProgress(0L, 10_000L)
        var seeked: Long? = null
        bar.onSeek = { played -> seeked = played }
        val x = bar.width / 4f
        val y = 30f
        val shove = 40f * bar.resources.displayMetrics.density
        bar.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, x, y, 0))
        bar.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_MOVE, x + shove, y + shove, 0))
        bar.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_UP, x + shove, y + shove, 0))
        settleWindow()
        assertTrue("the drag along the strip sought the track: $seeked of 10000",
            seeked != null && seeked!! > 0 && seeked!! < 10_000L)
        assertFalse("and the bar did not answer it with a sheet", scene.window.isNowPlayingForChecks())
    }

    // -- The sheet's two readout lines: what is playing, and what comes after it. The words are the
    // list's own - the same rule that writes the left end of every row - and the second of them has no
    // answer to give while the shuffle is on, which is the thing the line says instead of a guess.

    /** A chain with these files on the phone, its tab on the screen, and the session drawing out of it. */
    private fun chainOnThePhone(scene: Scene, vararg names: String) {
        scene.window.addChainForTest("Front Room", "192.168.1.20", "1234")
        settleWindow()
        val chain = scene.model.chains.value.first { it.name == "Front Room" }
        val folder = scene.model.folderFor(chain).also { it.mkdirs() }
        names.forEach { File(folder, it).writeBytes(ByteArray(1_024)) }
        scene.window.pressTabForTest("Front Room")
        settleWindow()
    }

    /** The sheet's lines of readout, as the person on the sheet reads them. */
    private fun readouts(bar: Playbar): Pair<String, String> =
        bar.nowPlayingLine.text.toString() to bar.upNextLine.text.toString()

    @Test
    @Config(sdk = [34], qualifiers = PHONE_WINDOW)
    fun `the sheet names the recording it stands on under the picture, and the track after it above it`() {
        val scene = opened()
        chainOnThePhone(scene, "Adele - Someone Like You.mp3", "Tommy heavenly6 - Pray.mp3")
        scene.window.pressRowForTest(0)
        settleWindow()
        val bar = scene.bar()
        assertEquals("both lines are away while the bar is the bar, and the list of files is naming itself",
            View.GONE, bar.upNextReadout.visibility)
        assertEquals(View.GONE, bar.trackReadout.visibility)
        scene.window.showNowPlayingForChecks()
        settleWindow()
        // The line about what is coming leads the sheet from the top. The recording's own name rides
        // under the picture it is wearing, which is where a person looking at what they are hearing
        // looks - and the picture pays for the line out of its own height.
        assertEquals("the up-next line is the first thing in the sheet's column",
            0, bar.indexOfChild(bar.upNextReadout))
        assertEquals("and it is on the screen", View.VISIBLE, bar.upNextReadout.visibility)
        assertSame("the up-next line travels in a block of its own", bar.upNextReadout, bar.upNextLine.parent)
        assertEquals("the recording's name is the row directly under the picture",
            bar.indexOfChild(bar.coverPane) + 1, bar.indexOfChild(bar.trackReadout))
        assertEquals("and it is on the screen", View.VISIBLE, bar.trackReadout.visibility)
        assertSame("the name rides in the block under the picture", bar.trackReadout, bar.nowPlayingLine.parent)
        assertEquals(
            "Now playing: Adele - Someone Like You" to "Up next: Tommy heavenly6 - Pray",
            readouts(bar),
        )
        scene.window.closeNowPlayingForChecks()
        settleWindow()
        letSheetTravel()
        assertEquals("and away again with the sheet", View.GONE, bar.upNextReadout.visibility)
        assertEquals("both of them", View.GONE, bar.trackReadout.visibility)
    }

    @Test
    @Config(sdk = [34], qualifiers = PHONE_WINDOW)
    fun `the up next line says the shuffle is on, because a shuffle has not picked its next track yet`() {
        val scene = opened()
        chainOnThePhone(scene, "Adele - Someone Like You.mp3", "Tommy heavenly6 - Pray.mp3")
        scene.window.pressRowForTest(0)
        settleWindow()
        val bar = scene.bar()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        assertEquals("Up next: Tommy heavenly6 - Pray", readouts(bar).second)
        // The press of the sheet's own shuffle button. A shuffle's next is one of the tracks not played
        // yet, chosen at the moment this one ends, so the sheet that named a track a second ago cannot
        // name one now - and says the reason instead.
        bar.shuffleButton.performClick()
        settleWindow()
        assertEquals("the sheet went on naming a track this shuffle had not picked",
            PlaybackWords.upNextShuffle, readouts(bar).second)
        assertEquals("and still named the track it is standing on",
            "Now playing: Adele - Someone Like You", readouts(bar).first)
        bar.shuffleButton.performClick()
        settleWindow()
        assertEquals("the line named the next track again the moment the shuffle was turned off",
            "Up next: Tommy heavenly6 - Pray", readouts(bar).second)
    }

    @Test
    @Config(sdk = [34], qualifiers = PHONE_WINDOW)
    fun `the sheet says it is playing nothing while it is playing nothing`() {
        val scene = opened()
        chainOnThePhone(scene, "Adele - Someone Like You.mp3")
        val bar = scene.bar()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        assertEquals(PlaybackWords.nowPlayingNothing, readouts(bar).first)
        assertEquals("the one file the phone is holding is the one that would play",
            "Up next: Adele - Someone Like You", readouts(bar).second)
    }

    @Test
    @Config(sdk = [34], qualifiers = LAND_WINDOW)
    fun `a window the phone has laid sideways keeps both readout lines on the sheet`() {
        val scene = opened()
        chainOnThePhone(scene, "Adele - Someone Like You.mp3", "Tommy heavenly6 - Pray.mp3")
        scene.window.pressRowForTest(0)
        settleWindow()
        val bar = scene.bar()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        // A window the phone has laid sideways takes the duration numbers' own line back off the bar -
        // that is the sideways window's check in RotationTest - and these two stay.
        assertEquals(View.VISIBLE, bar.upNextReadout.visibility)
        assertEquals(View.VISIBLE, bar.trackReadout.visibility)
        assertSame("the lines are the bar's own column, and not the row of controls",
            bar, bar.upNextReadout.parent)
        assertSame("both of them", bar, bar.trackReadout.parent)
        assertEquals(
            "Now playing: Adele - Someone Like You" to "Up next: Tommy heavenly6 - Pray",
            readouts(bar),
        )
    }

    // -- The album the recording came off, written under its name and only when the file says what it
    // came off; and the row a thumb held down, which joins the line of files the person asked to hear
    // next and wears the number of its turn while it waits there.

    @Test
    @Config(sdk = [34], qualifiers = PHONE_WINDOW)
    fun `the sheet writes the album under the recording's name, and leaves the line out when none is named`() {
        val scene = opened()
        chainOnThePhone(scene, "Adele - Someone Like You.mp3")
        scene.window.pressRowForTest(0)
        settleWindow()
        val bar = scene.bar()
        scene.window.showNowPlayingForChecks()
        settleWindow()
        assertSame("the album rides under the recording's name, in the block under the picture",
            bar.trackReadout, bar.albumLine.parent)
        assertEquals("and under the name, and not beside it",
            bar.trackReadout.indexOfChild(bar.nowPlayingLine) + 1, bar.trackReadout.indexOfChild(bar.albumLine))
        assertEquals("a file whose tags name no album has no line to put up",
            View.GONE, bar.albumLine.visibility)
        // The same sheet, painted for a file whose tags do name one.
        bar.showAlbum("21")
        assertEquals("21", bar.albumLine.text.toString())
        assertEquals(View.VISIBLE, bar.albumLine.visibility)
        bar.showAlbum("")
        assertEquals("and nothing to say takes the line back off the sheet, so the picture keeps the room",
            View.GONE, bar.albumLine.visibility)
    }

    @Test
    @Config(sdk = [34], qualifiers = PHONE_WINDOW)
    fun `the collapsed bar says the recording it is hearing, over the controls it belongs to`() {
        val scene = opened()
        chainOnThePhone(scene, "Adele - Someone Like You.mp3", "Tommy heavenly6 - Pray.mp3")
        scene.window.pressRowForTest(0)
        settleWindow()
        val bar = scene.bar()
        // While the bar is the bar it says what it is hearing: the artist and the title in the words the
        // rows of the list themselves use, and nothing beside them. The album, the next track and the
        // "Now playing:" of it all belong to the sheet.
        assertEquals("the bar does not say the recording it is hearing",
            "Adele - Someone Like You", bar.barTrackLine.text.toString())
        assertEquals("and the line is not said under the recording's picture",
            View.GONE, bar.trackReadout.visibility)
        // It is the first thing the collapsed bar actually shows, and it rides directly over the row of
        // controls it belongs to - the readout is above the compressed play bar and not tucked under it.
        val shown = (0 until bar.childCount).map { bar.getChildAt(it) }.filter { it.visibility != View.GONE }
        assertSame("the bar's readout is not the first thing the bar shows", bar.barTrackLine, shown.first())
        assertEquals("and it rides directly over the controls",
            bar.indexOfChild(bar.barTrackLine) + 1, bar.indexOfChild(bar.controlsAndReadout))
        assertSame("both of them the bar's own column", bar, bar.barTrackLine.parent)
        // The sheet says the same recording its own way, and the bar's line is not stood up beside it.
        scene.window.showNowPlayingForChecks()
        settleWindow()
        assertEquals("the line is away while the sheet is on", View.GONE, bar.barTrackLine.visibility)
        assertEquals("and the sheet still says it off the picture",
            "Now playing: Adele - Someone Like You", readouts(bar).first)
        scene.window.closeNowPlayingForChecks()
        settleWindow()
        assertEquals("and the bar says it again on the way back",
            View.VISIBLE, bar.barTrackLine.visibility)
    }

    @Test
    @Config(sdk = [34], qualifiers = PHONE_WINDOW)
    fun `the bar says nothing over its controls while it is hearing nothing`() {
        val scene = opened()
        chainOnThePhone(scene, "Adele - Someone Like You.mp3")
        settleWindow()
        val bar = scene.bar()
        // A line that says nothing takes a line away from the strip, so it is not put up: this is the
        // same rule a file with no album tag is laid out by (see Playbar.showAlbum).
        assertEquals("a bar hearing nothing has a line to put up",
            View.GONE, bar.barTrackLine.visibility)
        scene.window.pressRowForTest(0)
        settleWindow()
        assertEquals("and it says the recording the moment it is hearing one",
            "Adele - Someone Like You", bar.barTrackLine.text.toString())
    }

    @Test
    @Config(sdk = [34], qualifiers = LAND_WINDOW)
    fun `a window the phone has made short leaves the bar's line back off, as it leaves the numbers' line`() {
        val scene = opened()
        chainOnThePhone(scene, "Adele - Someone Like You.mp3")
        settleWindow()
        val bar = scene.bar()
        // The precondition, in the window's own words: a sideways window takes the duration numbers' line
        // of its own back off the bar and hands the room to the list of files.
        assertSame("the sideways window kept the duration numbers on a line of their own",
            bar.controlRow, bar.readoutRow.parent)
        scene.window.pressRowForTest(0)
        settleWindow()
        assertEquals("the sideways bar took a row off the list of files to say what it is hearing",
            View.GONE, bar.barTrackLine.visibility)
    }

    @Test
    @Config(sdk = [34], qualifiers = PHONE_WINDOW)
    fun `a held row joins the queue and wears its turn, and holding it again lets it go`() {
        val scene = opened()
        // The list is the alphabet by file name, so the rows under the held ones are named here in the
        // order the phone puts them on the screen.
        chainOnThePhone(
            scene,
            "Adele - Someone Like You.mp3",
            "Kishi Bashi - Stay.mp3",
            "Tommy heavenly6 - Pray.mp3",
        )
        val window = scene.window
        val bar = scene.bar()
        assertEquals("no row wears a number before anything has been held", 0, window.queueNumberForTest(1))
        window.holdRowForTest(1)
        assertEquals("the row held is the one that comes up next", 1, window.queueNumberForTest(1))
        window.holdRowForTest(2)
        assertEquals("the file held first is still the file that comes up first",
            1, window.queueNumberForTest(1))
        assertEquals(2, window.queueNumberForTest(2))
        // The turn is painted at the row's left edge, and said out loud with the rest of the row.
        val row = window.rowViewForTest(2)
        val badge = row.findViewById<TextView>(TrackRowAdapter.QUEUE_ID)
        assertEquals(View.VISIBLE, badge.visibility)
        assertEquals("2", badge.text.toString())
        assertTrue("the row says its turn to a person hearing it: ${row.contentDescription}",
            row.contentDescription.toString().contains("2 in the queue"))
        // The line above the picture answers the queue: what comes next is the file that was held, and
        // not whatever a shuffle would have drawn.
        scene.window.showNowPlayingForChecks()
        settleWindow()
        assertEquals("Up next: Kishi Bashi - Stay - a track you held.", readouts(bar).second)
        // Holding the row a second time is the press that takes the ask back, and the rows behind it
        // come up the line it left.
        window.holdRowForTest(1)
        assertEquals(0, window.queueNumberForTest(1))
        assertEquals("the row behind came up the line the held file left", 1, window.queueNumberForTest(2))
        assertEquals(
            View.GONE,
            window.rowViewForTest(1).findViewById<TextView>(TrackRowAdapter.QUEUE_ID).visibility,
        )
        assertEquals("Up next: Tommy heavenly6 - Pray - a track you held.", readouts(bar).second)
    }

    // -- a press of Play with nothing queued: the tab on the screen answers, at random. -------------

    @Test
    @Config(sdk = [34], qualifiers = PHONE_WINDOW)
    fun `a press of Play with nothing queued starts one of the shown tab's own files`() {
        val scene = opened()
        chainOnThePhone(
            scene,
            "Adele - Someone Like You.mp3",
            "Kishi Bashi - Stay.mp3",
            "Tommy heavenly6 - Pray.mp3",
        )
        val window = scene.window
        assertNull("the app came open with a track standing", PhonePlayback.playingTrack)
        assertTrue("a fresh tab leaves a row checked for the press to fall back on",
            window.checkedRowForChecks() < 0)

        scene.bar().playButton.performClick()
        settleWindow()

        val started = PhonePlayback.playingTrack?.name
        assertTrue("the press of Play started nothing", started != null)
        assertTrue(
            "Play started a file that is not one of the tab's own: $started",
            started in listOf(
                "Adele - Someone Like You.mp3",
                "Kishi Bashi - Stay.mp3",
                "Tommy heavenly6 - Pray.mp3",
            ),
        )
        // The press picked which file, not which list: the session still walks this tab's rows, so the
        // bar's Next and this track's ending have somewhere to go - and the row the pick landed on is
        // the row the list now shows checked.
        assertEquals(
            "the session walks something other than the tab's rows: ${PhonePlayback.queue.names}",
            setOf("Adele - Someone Like You.mp3", "Kishi Bashi - Stay.mp3", "Tommy heavenly6 - Pray.mp3"),
            PhonePlayback.queue.names.toSet(),
        )
        assertTrue("the row the pick started is not the row the list checks",
            window.checkedRowForChecks() >= 0)
    }

    @Test
    @Config(sdk = [34], qualifiers = PHONE_WINDOW)
    fun `a press of Play on a tab with nothing on the phone says so, and starts nothing`() {
        val scene = opened()
        scene.window.addChainForTest("Front Room", "192.168.1.20", "1234")
        settleWindow()
        scene.window.pressTabForTest("Front Room")
        settleWindow()

        scene.bar().playButton.performClick()
        settleWindow()

        assertNull("a tab with no files on the phone started something", PhonePlayback.playingTrack)
        assertEquals(PlaybackWords.nothingOnTab, scene.window.playerLine.text.toString())
    }

    @Test
    @Config(sdk = [34], qualifiers = PHONE_WINDOW)
    fun `a press of Play with nothing queued plays the held files before it picks one at random`() {
        val scene = opened()
        chainOnThePhone(
            scene,
            "Adele - Someone Like You.mp3",
            "Kishi Bashi - Stay.mp3",
            "Tommy heavenly6 - Pray.mp3",
        )
        val window = scene.window
        window.holdRowForTest(1)
        window.holdRowForTest(2)
        assertEquals(2, PhonePlayback.queue.held.files.size)
        assertNull("the app came open with a track standing", PhonePlayback.playingTrack)

        scene.bar().playButton.performClick()
        settleWindow()

        // The line is answered in the order it was filled, and the file that went onto the player came
        // off the line it was waiting on: a pick out of the tab's rows would have left the line whole.
        assertEquals("Kishi Bashi - Stay.mp3", PhonePlayback.playingTrack?.name)
        assertEquals(
            "the press left the held line alone, so it did not play the held file: " +
                PhonePlayback.queue.held.files,
            listOf("Tommy heavenly6 - Pray.mp3"),
            PhonePlayback.queue.held.files.map { it.track.name },
        )
        // And the line goes on being answered, one held file at a time, ahead of the tab's own order.
        window.pressNextForTest()
        settleWindow()
        assertEquals("Tommy heavenly6 - Pray.mp3", PhonePlayback.playingTrack?.name)
        assertTrue("the held line still has a file waiting", PhonePlayback.queue.held.isEmpty())
    }

    /** The centre of a control, in the coordinate space of the bar it is standing in. */
    private fun View.centreIn(bar: Playbar): Pair<Float, Float> {
        var x = left + width / 2f
        var y = top + height / 2f
        var node: View = this
        while (node !== bar && node.parent is View) {
            val over = node.parent as View
            x += over.left
            y += over.top
            node = over
        }
        return x to y
    }

    /** Whether a view is standing inside another, at any depth. */
    private fun View.contains(target: View): Boolean {
        if (this === target) return true
        if (this !is android.view.ViewGroup) return false
        for (child in children) if (child.contains(target)) return true
        return false
    }

    /** The children of a row, named as far as the eye can tell them apart. */
    private fun android.view.ViewGroup.names(): String =
        children.joinToString(" ") { it.javaClass.simpleName.ifEmpty { "spacer" } }
}

/** Let the posted work run, which is the only way a Robolectric window is a window. */
private fun settleWindow() {
    repeat(4) { shadowOf(Looper.getMainLooper()).runToEndOfTasks() }
}

/** Let the sheet's travel run out. */
private fun letSheetTravel() {
    var left = (MainActivity.SHEET_TRAVEL_MS * 1.3f).toLong()
    while (left > 0) {
        shadowOf(Looper.getMainLooper()).idleFor(60, TimeUnit.MILLISECONDS)
        settleWindow()
        left -= 60
    }
}

/** The sheet measured and laid out across a phone screen: a layer with no height has nowhere to travel to. */
private fun View.laidAcrossTheWindow() {
    val metrics = resources.displayMetrics
    measure(
        View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY),
    )
    layout(0, 0, metrics.widthPixels, metrics.heightPixels)
}

/** The view model's worker is a real thread; the answers a check waits for arrive on it. */
private fun awaitWindow(millis: Long = 5_000L, condition: () -> Boolean): Boolean {
    val until = System.currentTimeMillis() + millis
    while (System.currentTimeMillis() < until) {
        settleWindow()
        if (condition()) return true
        Thread.sleep(25)
    }
    settleWindow()
    return condition()
}

private fun View.viewTree(): List<View> = if (this is ViewGroup) allChildren() else listOf(this)
private fun ViewGroup.allChildren(): List<View> = buildList {
    add(this@allChildren)
    for (index in 0 until childCount) addAll(getChildAt(index).viewTree())
}

/** The bar measured and laid out across a phone screen, so a gesture in it has somewhere to land. */
private fun Playbar.laidAcrossScreen() {
    val metrics = resources.displayMetrics
    val width = metrics.widthPixels
    val height = metrics.heightPixels
    measure(
        View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
    )
    layout(0, 0, width, height)
}

/** The artist the files these checks write are tagged with: a cover is kept under an artist and a title. */
private const val DEFAULT_ARTIST = "The Submit"
