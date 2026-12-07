// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The phone's screen, changed under a playing app.
//
// A phone rebuilds the window it is showing whenever its screen changes - turned sideways, split on the
// screen with another app, put in dark mode, given a bigger font, a keyboard, a different language. That is
// the phone's normal behaviour, not a failure, and an app that owns its player inside the window takes the
// sound away in the middle of a track on every one of those and builds a second player behind it. This
// suite is the phone's screen changed under the app while it is playing, on Robolectric, with a player that
// counts what it was asked to do and makes no sound:
//
//   R1  the manifest hands the window the screen's *size*, and hands its words and theme back to the phone;
//   R2  a rotation leaves the window standing on the same player, unreleased, on the page it was on;
//   R3  a rotation does not start the last stream a second time;
//   R4  a screen that came back does not start it a second time either - the same flow, the same rule;
//   R5  the row, the shuffle and the square come back across a window that really is rebuilt;
//   R6  so does the page a person was standing on, and the words in its search box;
//   R7  the player goes when the person leaves the app, and not when the phone rebuilds the window;
//   R8  a window that goes away takes its reports off the player, so it stops writing a window that is gone;
//   R9  a window rebuilt on the same view-model does not replace the connection or re-arm the timer;
//   R10 the last order a person pressed is not pressed again by the window that comes back, and the next
//       press a person makes is;
//   R11 a window rebuilt for a new screen does not touch the sound it is playing - no pause, no stop, no
//       release, no second play - and leaving the app touches it only when the phone is not showing the
//       playback notification: a phone that is showing it has asked to be listened to with the app out of
//       the way, so the sound goes on and the notification is what the person presses;
//   R12 a window the phone has made short - a screen split with another app, a foldable's half, a desktop
//       window on a phone - the same window, the same player, the same track, the same row, the same shuffle
//       and the same search words, with the bar a band across the bottom and the list the rest.
//
// The player is a `CountingPlayer` handed to the window through the view model's own seam, because what is
// being measured is "was `prepare()` with `playWhenReady` called again", and no check should have to put a
// decoder, a file and a speaker on this machine to read it.
package mkd.ytmsd.phone

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RotationTest {

    /**
     * Every check starts on a phone that has never played.
     *
     * The player, the queue and the shuffle belong to the phone and not to the window - that is the whole
     * point of the checks in this suite - so a check that did not clear them would start on the sound and
     * the standing the check before it left behind.
     */
    @Before
    fun startOnAnIdlePhone() {
        PhonePlayback.resetForChecks()
    }

    /** The player a check plays through: it counts what the window asked it to do, and makes no sound. */
    private class CountingPlayer(context: Context) : PhonePlayer(context) {
        var plays = 0
        var streams = 0
        var pauses = 0
        var stops = 0
        var releases = 0
        val urls = mutableListOf<String>()

        override fun play(file: File) { plays++ }

        override fun playStream(url: String, headers: Map<String, String>, type: String) {
            streams++
            urls += url
        }

        override fun pause() { pauses++ }
        override fun stop() { stops++ }
        override fun release() { releases++ }
    }

    /** The YouTube answers a check searches and resolves, with no interpreter, no yt-dlp and no network. */
    private class CannedExtractor(context: Context) : YouTubeExtractor(context) {
        override fun search(query: String): List<YouTubeHit> = listOf(
            YouTubeHit("id-one", "Hit one", "Chan", 60),
            YouTubeHit("id-two", "Hit two", "Chan", 90),
        )

        override fun resolve(videoId: String): StreamInfo =
            StreamInfo("https://example.test/$videoId", mapOf("User-Agent" to "check"), "progressive")
    }

    /** A window, the view-model it is reading, and the player it is playing through. */
    private class Scene(
        val controller: ActivityController<MainActivity>,
        val model: SyncViewModel,
        val player: CountingPlayer,
    ) {
        val window: MainActivity get() = controller.get()

        /** The play bar on the player page, as the window laid it out. */
        fun bar(): Playbar = window.playerPage.tree().filterIsInstance<Playbar>().single()

        /** Put the YouTube tab's rows on the screen and press one - the press a person makes on a result. */
        fun playSearchRow(index: Int) {
            window.showSearchHitsForTest(listOf("Hit one", "Hit two"))
            settle()
            model.selectTab(PlayerTabs.SEARCH_KEY)
            settle()
            model.playSearchResult(index)
            assertTrue("the phone never handed the player the stream a press asked for", await { player.streams > 0 })
        }

        /** Put a chain's files on the player page, the way a phone that has synced them has them. */
        fun standOnFiles(vararg names: String) {
            window.addChainForTest("Front Room", "192.168.1.20", "1234")
            settle()
            val chain = model.chains.value.first()
            val folder = model.folderFor(chain).also { it.mkdirs() }
            names.forEach { File(folder, it).writeBytes(ByteArray(1_024)) }
            model.selectTab(chain.key)
            settle()
        }
    }

    private val scenes = mutableListOf<Scene>()

    /** The window, open, on a view-model that plays through a player this check can count. */
    private fun opened(): Scene {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val player = CountingPlayer(context)
        val model = SyncViewModel().apply {
            playerFactoryForChecks = { player }
            extractorForChecks = CannedExtractor(context)
        }
        MainActivity.modelFactoryForChecks = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return model as T
            }
        }
        val scene = Scene(
            Robolectric.buildActivity(MainActivity::class.java).setup().also { it.visible() },
            model, player,
        )
        scenes += scene
        settle()
        return scene
    }

    @After
    fun putTheWindowsAway() {
        MainActivity.modelFactoryForChecks = null
        scenes.forEach { scene -> runCatching { scene.model.shutdown() } }
        scenes.clear()
    }

    /** The manifest, from wherever a unit test's working directory happens to be. */
    private fun manifestText(): String {
        val candidates = listOf(
            "src/main/AndroidManifest.xml",
            "app/src/main/AndroidManifest.xml",
            "../src/main/AndroidManifest.xml",
        )
        val found = candidates.map(::File).firstOrNull { it.isFile }
            ?: throw AssertionError("no AndroidManifest.xml from " + File(".").absolutePath)
        return found.readText()
    }

    // -- R1 -------------------------------------------------------------------------------

    @Test
    fun `the window asks for the screen's size, and hands the rest of its changes back`() {
        val line = manifestText().lineSequence()
            .firstOrNull { it.contains("android:configChanges") }
        assertTrue("the manifest hands the window no configuration changes at all", line != null)
        val handled = line!!
            .substringAfter("android:configChanges=\"")
            .substringBefore('"')
            .split('|')
            .map { it.trim() }
        // The four the platform names for "do not rebuild this window for a change of the screen's size".
        // The rotation is not among them: the app is portrait-only, so the phone is not asked to rebuild the
        // window for a turn - it is asked not to turn the window at all (see `MainActivity.onCreate`).
        // rotation, split-screen, a foldable unfolding and the keyboard. This window is framework views laid
        // with weights in a frame that takes the insets, so a re-layout is all a new size needs from it, and
        // handling the size changes is what keeps a phone going sideways from taking the sound, the row, the
        // shuffle and the page away in the middle of a track.
        val size = listOf(
            "screenSize", "screenLayout", "smallestScreenSize", "keyboardHidden",
        )
        assertEquals("the window does not handle the screen's size changes, in the order the manifest declares: " +
            handled, size, handled)
        // The words and the theme are handed back to the phone, and the reason is that this window overrides
        // no `onConfigurationChanged`. A window that declares the language, its direction, the font size,
        // light-and-dark or the density and reacts to none of them keeps a screen it is no longer on - dp
        // metrics, insets and theme resources resolved for the screen it was built on, handed to it as a
        // *partial* update on the platform's explicit expectation that the app reacts. Asking for a rebuild
        // is the answer for a change a window has no handling for, and rebuilding is safe now: R2, R5, R7,
        // R9, R10 and R11 are the proof, and the phone that plays a track through them is the point.
        val handedBack = listOf("locale", "layoutDirection", "fontScale", "uiMode", "density")
        assertTrue(
            "the window handles changes it has no onConfigurationChanged for - a window that handles a change " +
                "it does not react to keeps the screen it was built on: " + handled,
            handled.none { it in handedBack },
        )
        // The app is built for a phone standing up, and the manifest is where it says so. The window asks the
        // same of its own accord on its first frame, because from Android 16 the manifest's portrait request
        // is advisory in a foldable's flex mode, in a freeform window and on a screen the person has set to
        // force rotation - `SCREEN_ORIENTATION_LOCKED` is the request that keeps a window where it opened.
        val asked = Regex("android:screenOrientation=\"([^\"]+)\"").find(manifestText())?.groupValues?.get(1)
        assertEquals("the manifest does not ask the phone to keep the window standing up", "portrait", asked)
    }

    // -- R2 -------------------------------------------------------------------------------

    @Test
    fun `a rotation leaves the window standing, on the same player, unreleased`() {
        val scene = opened()
        val window = scene.window
        window.syncButton.performClick()
        settle()

        scene.controller.configurationChange()
        settle()

        assertSame("a rotation destroyed the window and built another", window, scene.controller.get())
        assertEquals("a rotation put the player away in the middle of the window's life", 0, scene.player.releases)
        assertSame(
            "a rotation built a second player behind the first",
            scene.player, scene.model.playerForChecks(),
        )
        assertEquals(
            "the rotated window is not on the page the person was standing on",
            MainActivity.PAGE_SYNC, scene.window.pageKeyForChecks(),
        )
    }

    // -- R3 -------------------------------------------------------------------------------

    @Test
    fun `a rotation does not start the last stream again`() {
        val scene = opened()
        scene.playSearchRow(0)
        assertEquals(1, scene.player.streams)

        scene.controller.configurationChange()
        settle()

        assertEquals("the rotation started the stream a second time", 1, scene.player.streams)
        assertEquals("the rotation put the player away", 0, scene.player.releases)
    }

    // -- R4 -------------------------------------------------------------------------------

    @Test
    fun `a screen that came back does not start the last stream again`() {
        val scene = opened()
        scene.playSearchRow(0)

        // The screen going and coming back, and a switch to another app and back, are the same pair of stops
        // for the window's watchers: they are cancelled at STOP and started again at START, and every value
        // standing on a flow is handed to them again as they start.
        scene.controller.pause().stop()
        settle()
        scene.controller.start().resume()
        settle()

        assertEquals("the window coming back started the stream again", 1, scene.player.streams)
        assertEquals("the window coming back released the player", 0, scene.player.releases)
    }

    // -- R5 -------------------------------------------------------------------------------

    @Test
    fun `the row, the shuffle and the square come back across a rebuild`() {
        val scene = opened()
        scene.standOnFiles("one.mp3", "two.mp3", "three.mp3")
        val window = scene.window
        window.pressRowForTest(2)
        scene.bar().onShuffle?.invoke()
        scene.bar().onStopAfter?.invoke()
        settle()
        val names = window.queueNamesForTest()
        val index = window.queueIndexForTest()
        assertTrue("the check has nothing to stand on: $names", index >= 0)

        scene.controller.recreate()
        settle()

        val after = scene.window
        assertEquals(
            "the rebuilt window's list is not the list the person was playing out of",
            names, after.queueNamesForTest(),
        )
        assertEquals(
            "the rebuilt window lost the row the bar was standing on",
            index, after.queueIndexForTest(),
        )
        assertTrue("the rebuilt window lost the shuffle", after.shuffledForChecks())
        assertEquals("the rebuilt window lost the square's state", StopAfter.ONCE, after.stopAfterForChecks())
    }

    // -- R6 -------------------------------------------------------------------------------

    @Test
    fun `the page a person was on, and the words in its search box, come back`() {
        val scene = opened()
        scene.standOnFiles("one.mp3", "two.mp3")
        // The list's search box is the player page's own, so the words are typed there and the person then
        // goes to the Sync page - the page the rebuild has to put back on the screen.
        scene.window.searchButton.performClick()
        settle()
        scene.window.searchField.setText("one")
        settle()
        scene.window.syncButton.performClick()
        settle()

        scene.controller.recreate()
        settle()

        assertEquals(
            "the rebuilt window opened on the player page instead of the page the person was on",
            MainActivity.PAGE_SYNC, scene.window.pageKeyForChecks(),
        )
        assertEquals(
            "the rebuilt window lost the words typed into the search box",
            "one", scene.window.searchField.text.toString(),
        )
        assertEquals(View.VISIBLE, scene.window.searchRow.visibility)
    }

    // -- R7 -------------------------------------------------------------------------------

    @Test
    fun `the player goes when the person leaves the app, and not when the phone changes the screen`() {
        val scene = opened()

        // A screen change is the window re-laying itself out (R1, R2): the sound is the same sound on the
        // other side of it, so nothing is put away.
        scene.controller.configurationChange()
        settle()
        assertEquals("a screen change put the player away", 0, scene.player.releases)
        assertSame("a screen change built a second player", scene.player, scene.model.playerForChecks())

        // Leaving is the other thing, and it is the only one that puts the player away: the sound ends with
        // the app, and the decoder and the phone's audio focus go with it.
        scene.window.finish()
        settle()
        scene.controller.destroy()
        settle()
        assertTrue("leaving the app did not put the player away: " + scene.player.releases, scene.player.releases >= 1)
        assertNull("leaving the app left the player on the view-model", scene.model.playerForChecks())
    }

    // -- R8 -------------------------------------------------------------------------------

    @Test
    fun `a window that goes away takes its reports off the player`() {
        val scene = opened()
        val hooks = scene.window.openPlayerHooksForChecks()
        assertTrue("the window asked the player for no reports at all", hooks > 0)

        scene.controller.pause().stop().destroy()
        settle()

        assertEquals(
            "the window left " + hooks + " report(s) writing its views from the player",
            0, scene.window.openPlayerHooksForChecks(),
        )
    }

    // -- R9 -------------------------------------------------------------------------------

    @Test
    fun `a window rebuilt on the same view-model does not replace the connection or re-arm the timer`() {
        val scene = opened()
        val connection = scene.model.syncForChecks()
        assertNotNull("the window opened with no connection", connection)
        assertEquals(1, scene.model.initCallsForChecks)

        scene.model.init(scene.window.applicationContext)
        settle()

        assertEquals("a second window re-started the view model", 1, scene.model.initCallsForChecks)
        assertSame(
            "a second window replaced the connection and left the first one's threads running",
            connection, scene.model.syncForChecks(),
        )
    }

    // -- R10 ------------------------------------------------------------------------------

    @Test
    fun `the last stream a person pressed is not pressed again, and the next press is`() {
        val scene = opened()
        scene.playSearchRow(0)

        scene.controller.recreate()
        settle()
        assertEquals("the window that came back pressed the last order again", 1, scene.player.streams)
        assertEquals(1L, scene.window.playedStreamOrderForChecks())

        scene.model.playSearchResult(1)
        assertTrue(
            "the phone would not play the order a person pressed after the rebuild",
            await { scene.player.streams > 1 },
        )
        assertEquals(2L, scene.window.playedStreamOrderForChecks())
        assertEquals(2, scene.player.urls.size)
    }

    // -- R11 ------------------------------------------------------------------------------

    /** Put a chain's file on the player page and play it, the way a person's second tap on a row plays it. */
    private fun playRow(scene: Scene, position: Int): String {
        val window = scene.window
        window.tapClockForChecks = { 1_000L }
        window.pressRowForTest(position)
        window.tapClockForChecks = { 1_000L + RowTaps.DOUBLE_TAP_MS - 1L }
        window.pressRowForTest(position)
        settle()
        val name = window.playingNameForTest()
        assertNotNull("the two presses on the row did not play it", name)
        assertEquals("the window asked the player to play more than the one file", 1, scene.player.plays)
        return name!!
    }

    @Test
    fun `a window rebuilt for a new screen does not touch the sound it is playing`() {
        val scene = opened()
        scene.standOnFiles("one.mp3", "two.mp3")
        val window = scene.window
        val standing = playRow(scene, 1)
        val index = window.queueIndexForTest()

        // The real tear-down-and-rebuild on a configuration change. The manifest hands the phone the words
        // and the theme (R1), so a language, a font size, light-and-dark, a density - and a screen the
        // window cannot lay for - come to it as a rebuild: this window is finished, a new one is built on
        // the same view-model, and the person has pressed nothing.
        scene.controller.recreate()
        settle()

        val after = scene.window
        assertNotSame("a window rebuilt for a new screen is the same window object", window, after)
        assertFalse("the rebuilt window is not alive on the new screen", after.isFinishing)
        // The line the landscape report turns on. `onStop` runs on a window being torn down to be built
        // again, and a pause there is the app stopping a track for a person who pressed nothing - which is
        // what a phone going sideways used to do mid-track.
        assertEquals("a window rebuilt for a new screen paused the track the person was listening to",
            0, scene.player.pauses)
        assertEquals("a window rebuilt for a new screen stopped the track", 0, scene.player.stops)
        assertEquals("a window rebuilt for a new screen put the player away", 0, scene.player.releases)
        assertEquals("the rebuilt window asked the player to play the file a second time", 1, scene.player.plays)
        assertSame("the rebuilt window built a second player behind the first",
            scene.player, scene.model.playerForChecks())
        assertEquals("the rebuilt window lost the file the sound is playing", standing, after.playingNameForTest())
        assertEquals("the rebuilt window lost the row the bar stands on", index, after.queueIndexForTest())
        assertEquals("the rebuilt window left reports writing the window that went away",
            0, window.openPlayerHooksForChecks())

        // The control, in the real framework, on the same window and the same player: leaving the app is the
        // other thing, and the count that goes with it belongs to it. Both sides of the guard are real here,
        // so the check above cannot be satisfied by an `onStop` that pauses nothing at all.
        //
        // A phone that is showing the playback notification has said it wants to be listened to with the app
        // out of the way, so the sound that goes on playing is the one thing that was asked for, and the
        // window that is gone does not touch it. A phone that is not showing it has asked for nothing of that
        // kind, and its own `onStop` puts the player away - the check above this one is that case.
        scene.controller.pause().stop()
        settle()
        assertEquals(
            "leaving the app paused the track a phone with the notification on asked to keep playing",
            0,
            scene.player.pauses,
        )
    }

    // -- R12 ------------------------------------------------------------------------------

    @Test
    @Config(sdk = [34], qualifiers = "sw360dp-w800dp-h400dp-land")
    fun `a window the phone has made short keeps its window, its track, its row, its shuffle and its search words`() {
        val scene = opened()
        scene.standOnFiles("one.mp3", "two.mp3", "three.mp3")
        val window = scene.window
        // The app asked the phone to keep this window standing up, and the check puts it on a window that is
        // short rather than sideways: the shape a screen split with another app, a foldable's half and a
        // desktop window on a phone all give. The rule the window lays for itself is a height, and not a
        // direction - which is what it has to be, now the window is not asked to turn.
        assertEquals("the app did not ask the phone to keep this window standing up",
            ActivityInfo.SCREEN_ORIENTATION_LOCKED, window.requestedOrientation)
        assertTrue("the window did not open on the short screen the check put it on",
            window.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
        val standing = playRow(scene, 1)
        // The words typed into the search box are the standing file's own name, so the list left on the screen
        // is the one row the bar stands on: the shape a person gets when they type the name of the song they
        // are hearing, and the shape a rebuild has to come back in.
        window.searchButton.performClick()
        settle()
        window.searchField.setText(standing.substringBefore("."))
        settle()
        scene.bar().onShuffle?.invoke()
        settle()
        assertEquals("the bar is not standing on the file its row names", standing, window.standingForChecks())

        // The phone reports its sideways screen to the window - the change the manifest declares, which is
        // the change this window lays for itself.
        scene.controller.configurationChange()
        settle()

        val after = scene.window
        assertSame("a phone turning its screen destroyed the window the person is looking at", window, after)
        assertFalse("a phone turning its screen finished the window", after.isFinishing)
        assertEquals("turning the phone paused the track the person is listening to", 0, scene.player.pauses)
        assertEquals("turning the phone stopped the track", 0, scene.player.stops)
        assertEquals("turning the phone put the player away", 0, scene.player.releases)
        assertEquals("turning the phone asked the player to play the file again", 1, scene.player.plays)
        assertSame("turning the phone built a second player behind the first",
            scene.player, scene.model.playerForChecks())
        assertEquals("the sideways window lost the file the sound is playing", standing, after.playingNameForTest())
        assertEquals("the sideways window lost the file the bar is standing on", standing, after.standingForChecks())
        assertEquals("the sideways window lost the row the bar stands on", 0, after.queueIndexForTest())
        assertTrue("the sideways window lost the shuffle", after.shuffledForChecks())
        assertEquals("the sideways window lost the words in the search box",
            standing.substringBefore("."), after.searchField.text.toString())
        assertEquals("the sideways window's list is not showing the one file the search words leave",
            1, after.trackAdapter.count)
        assertEquals("the sideways window's list has lost its checked row", 0, after.checkedRowForChecks())

        // The shape of the bar on the sideways screen, measured in pixels with the page laid out at the
        // sideways screen's size: the bar is a band across the bottom and the list takes the rest. A
        // landscape screen is the screen where a bar that kept a portrait window's height would take the
        // whole window, so this is where the check that it does not have its teeth.
        assertTrue("the window is not on the sideways screen it opened on",
            after.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
        val sidewaysWidth = 800.dp()
        val sidewaysHeight = 400.dp()
        laidOut(after.playerPage, sidewaysWidth, sidewaysHeight)
        val barHeight = scene.bar().measuredHeight
        val listHeight = after.trackList.measuredHeight
        val newsHeight = after.statusBlock.measuredHeight
        assertTrue("the bar has no height on the sideways screen: $barHeight", barHeight > 0)
        // The duration numbers give up the line of their own to the sideways window's budget and stand at the
        // right end of the row of controls, the line the desktop itself writes them on: the third line the bar
        // would otherwise take is a row of files the person looking at the list above it does not get.
        assertSame("the sideways bar gave the duration numbers a third line of its own",
            scene.bar().controlRow, scene.bar().readoutRow.parent)

        assertTrue("the bar is not a band on the sideways screen - it took $barHeight of the $sidewaysHeight " +
            "the window is, more than a third of it", barHeight <= sidewaysHeight / 3)
        assertEquals("the bar's strip kept the 44 dp touch box a window standing up needs on the sideways " +
            "screen, where the strip is pressed along its length",
            Playbar.STRIP_BAND_DP.dp(), scene.bar().progress.measuredHeight)
        assertTrue("the two lines of news are not carried on the one row the sideways window gives them: " +
            "$newsHeight, against the 44 dp a single line of them measures in", newsHeight <= 44.dp())
        assertTrue("the list of files does not get at least as much of the sideways screen as the bar takes: " +
            "$listHeight against $barHeight", listHeight >= barHeight)
        assertTrue("the bar and the list together do not fit the sideways screen: $barHeight + $listHeight of " +
            "$sidewaysHeight", barHeight + listHeight <= sidewaysHeight)
        assertEquals("the sideways window's list is not on the screen", View.VISIBLE, after.trackList.visibility)
    }
}

/** A view laid out in a box of [width] by [height] pixels, answering with the height it took. */
private fun laidOut(view: View, width: Int, height: Int): Int {
    view.measure(
        View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
    )
    return view.measuredHeight
}

/** A phone's dp, in the pixels of the screen Robolectric has put the window on. */
private fun Int.dp(): Int =
    (this * ApplicationProvider.getApplicationContext<Context>().resources.displayMetrics.density).toInt()

/** Let the posted work run, which is the only way a Robolectric window is a window. */
private fun settle() {
    repeat(4) { shadowOf(Looper.getMainLooper()).runToEndOfTasks() }
}

/** The view model's worker is a real thread; the answers a check waits for arrive on it. */
private fun await(millis: Long = 5_000L, condition: () -> Boolean): Boolean {
    val until = System.currentTimeMillis() + millis
    while (System.currentTimeMillis() < until) {
        settle()
        if (condition()) return true
        Thread.sleep(25)
    }
    settle()
    return condition()
}

private fun View.tree(): List<View> = if (this is ViewGroup) everyone() else listOf(this)

private fun ViewGroup.everyone(): List<View> = buildList {
    add(this@everyone)
    for (index in 0 until childCount) addAll(getChildAt(index).tree())
}
