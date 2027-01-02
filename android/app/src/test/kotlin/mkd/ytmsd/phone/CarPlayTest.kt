// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// What the app does when a car's audio comes up, on a phone that has no car in it.
package mkd.ytmsd.phone

import android.content.Context
import android.os.Looper
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import androidx.test.core.app.ApplicationProvider

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CarPlayTest {

    /** A head unit that says what car audio says, and a pair of earbuds that says only that it is audio. */
    private val car = CarDevice(
        "11:22:33:44:55:66", "Front Room",
        CarAutoPlay.MAJOR_AUDIO_VIDEO, CarAutoPlay.AUDIO_VIDEO_CAR_AUDIO,
    )
    private val earbuds = CarDevice("AA:BB:CC:DD:EE:FF", "Buds", CarAutoPlay.MAJOR_AUDIO_VIDEO, 1024)

    /** The player a check plays through: it counts the files it was given, and makes no sound. */
    private class CountingPlayer(context: Context) : PhonePlayer(context) {
        val played = mutableListOf<String>()
        var resumes = 0
        var sounding = false

        override val isMakingSound: Boolean get() = sounding
        override fun play(file: File) { played += file.name }
        override fun resumeForCar() { resumes++ }
    }

    /** A window that writes down what the session asked it to paint, and hands out the files of one folder. */
    private class RecordingStage : PlaybackStage {
        val said = mutableListOf<String>()
        val shuffled = mutableListOf<Boolean>()

        /** The rows this window was asked to play, and the square's states as the session painted them. */
        val rows = mutableListOf<Int>()
        val squares = mutableListOf<StopAfter>()
        var folder: File = File(".")

        override fun fileFor(track: Track): File = File(folder, track.name)
        override fun standingFor(track: Track): Int = 0
        override fun playAt(position: Int): Boolean {
            rows += position
            return true
        }
        override fun pickedTrack(): Track? = null

        /** Whether this window has a file of its own tab the car could start, and how often it was asked. */
        var canStartTabFile = false
        var tabStarts = 0
        override fun playRandomOfShownTab(): Boolean {
            tabStarts++
            return canStartTabFile
        }

        /** Whether this window can start a file a person held onto, and how often it was asked to. */
        var canPlayHeld = false
        var heldStarts = 0
        override fun playHeld(held: HeldTrack): Boolean {
            heldStarts++
            return canPlayHeld
        }

        override fun say(words: String) { said += words }
        override fun stoppedPlaying() {}
        override fun startedPaint(track: Track) {}
        override fun movedPaint() {}
        override fun paintedStopAfter(state: StopAfter) { squares += state }
        override fun paintedShuffle(on: Boolean) { shuffled += on }
    }

    /** Every check starts on a phone that has never played, and a store that has never been asked. */
    @Before
    fun startOnAnIdlePhone() {
        PhonePlayback.resetForChecks()
    }

    /** Let the main looper run what the car's arrival handed it - [PhonePlayback] posts to it. */
    private fun settle() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    /**
     * A phone with a player, and the chains written down with their files on the disk under them.
     * The files are put where the phone's own sync puts them - one folder per chain, under the app's
     * chains root - because the car's start finds the chain's folder the same way, off the chain's
     * record and not off a window.
     */
    private fun phoneWith(vararg chains: Pair<String, List<String>>): Pair<CountingPlayer, ChainStore> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val player = CountingPlayer(context)
        PhonePlayback.playerFor(context) { player }
        val store = ChainStore(context)
        chains.forEachIndexed { at, (name, files) ->
            val chain = PhoneChain(ip = "192.168.1.${20 + at}", port = 8771, code = "123$at", name = name)
            store.save(chain)
            val folder = File(File(context.filesDir, CHAINS), chain.folderName()).apply { mkdirs() }
            files.forEach { File(folder, it).writeBytes(ByteArray(16)) }
        }
        return player to store
    }

    private fun chainFolder(name: String): File {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return File(File(context.filesDir, CHAINS), name)
    }

    private fun track(name: String) = Track(name, 0L, "", name)

    private companion object {
        const val CHAINS = "yt-msd/chains"
    }

    @Test
    fun `an app nobody left open plays nothing for a car, however the switch stands`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ChainStore(context).setCarAutoPlay(true)
        // No file has ever been asked to play, so the process has no player and no service: the app is
        // not open in the background, and the rule the person set is that a car cannot start a music
        // player that is not there.
        PhonePlayback.carAudioConnected(car, 1_000L)
        settle()
        assertNull("the car built a player the person never asked for", PhonePlayback.sessionPlayer())
        assertFalse("the car turned shuffle on for nobody", PhonePlayback.queue.shuffled)
    }

    @Test
    fun `the switch off means the car starts nothing`() {
        val (player, store) = phoneWith("Front Room" to listOf("one.mp3", "two.mp3"))
        store.setCarAutoPlay(false)

        PhonePlayback.carAudioConnected(car, 1_000L)
        settle()

        assertEquals("a phone that was not asked started a file", emptyList<String>(), player.played)
        assertFalse(PhonePlayback.queue.shuffled)
    }

    @Test
    fun `a car starts the chain last played from, in shuffle order`() {
        val (player, store) = phoneWith(
            "Study Room" to listOf("a.mp3", "b.mp3"),
            "Front Room" to listOf("c.mp3", "d.mp3"),
        )
        store.setCarAutoPlay(true)
        store.markPlayed(store.all().first { it.name == "Front Room" }.key, 500L)

        PhonePlayback.carAudioConnected(car, 1_000L)
        settle()

        assertEquals("the car started the wrong chain's folder", listOf("c.mp3"), player.played)
        assertEquals(listOf("c.mp3", "d.mp3"), PhonePlayback.queue.names)
        assertEquals("c.mp3", PhonePlayback.playingTrack?.name)
        assertTrue("the car did not start in shuffle order", PhonePlayback.queue.shuffled)
    }

    @Test
    fun `the tab a window is showing is what the car starts, and not the chain last played from`() {
        val (player, store) = phoneWith(
            "Study Room" to listOf("s-one.mp3", "s-two.mp3"),
            "Front Room" to listOf("f-one.mp3"),
        )
        store.setCarAutoPlay(true)
        // "Study Room" is the chain last played from, which is the answer a phone with no window gives.
        // This check is about a window answering for the tab it is showing instead of that chain.
        store.markPlayed(store.all().first { it.name == "Study Room" }.key, 500L)
        val window = RecordingStage().apply {
            folder = chainFolder("Front Room")
            canStartTabFile = true
        }
        PhonePlayback.stage = window

        PhonePlayback.carAudioConnected(car, 1_000L)
        settle()

        assertEquals("the car did not ask the tab the window is showing for a file", 1, window.tabStarts)
        assertEquals("the car started a chain's folder behind the window's back", emptyList<String>(), player.played)
        assertTrue("the car did not start in shuffle order", PhonePlayback.queue.shuffled)
        assertTrue("the window was not told what the car did",
            window.said.any { it == CarAutoPlay.startedWords })
    }

    @Test
    fun `a shown tab with nothing to start leaves the car to the chain last played from`() {
        val (player, store) = phoneWith(
            "Study Room" to listOf("s-one.mp3", "s-two.mp3"),
            "Front Room" to listOf("f-one.mp3"),
        )
        store.setCarAutoPlay(true)
        store.markPlayed(store.all().first { it.name == "Study Room" }.key, 500L)
        // A tab with no file the phone can start - the search tab, or a chain whose files are all still
        // at the host - is not a reason for a car to be answered with silence the phone could fill.
        val window = RecordingStage().apply { folder = chainFolder("Front Room") }
        PhonePlayback.stage = window

        PhonePlayback.carAudioConnected(car, 1_000L)
        settle()

        assertEquals("the car did not ask the shown tab before falling back", 1, window.tabStarts)
        assertEquals("the car did not fall back to the chain last played from",
            listOf("s-one.mp3"), player.played)
    }

    @Test
    fun `a file a person held onto is what the car starts, ahead of the tab and of the chain`() {
        val (player, store) = phoneWith(
            "Study Room" to listOf("s-one.mp3", "s-two.mp3"),
            "Front Room" to listOf("f-one.mp3"),
        )
        store.setCarAutoPlay(true)
        store.markPlayed(store.all().first { it.name == "Study Room" }.key, 500L)
        val window = RecordingStage().apply {
            folder = chainFolder("Front Room")
            canStartTabFile = true
            canPlayHeld = true
        }
        PhonePlayback.stage = window
        PhonePlayback.queue.held.holdOrLetGo("front-room", track("f-one.mp3"))

        PhonePlayback.carAudioConnected(car, 1_000L)
        settle()

        // The held line is the one set of files on this phone somebody chose by hand, so a car starts
        // the front of it - ahead of the tab the window is showing, and ahead of the chain the car would
        // otherwise have gone to.
        assertEquals("the car did not start the held file", 1, window.heldStarts)
        assertEquals("the car picked a tab file over the file a person chose", 0, window.tabStarts)
        assertEquals("the car started a chain's folder over the held file", emptyList<String>(), player.played)
        assertEquals(
            "the held file never came off the line it was waiting on", emptyList<String>(),
            PhonePlayback.queue.held.files.map { it.track.name },
        )
        assertTrue("the car did not start the drive in shuffle order", PhonePlayback.queue.shuffled)
    }

    @Test
    fun `earbuds start nothing, and the device a person picked starts it anyway`() {
        val (player, store) = phoneWith("Front Room" to listOf("one.mp3"))
        store.setCarAutoPlay(true)

        PhonePlayback.carAudioConnected(earbuds, 1_000L)
        settle()
        assertEquals("a pair of earbuds is not a car", emptyList<String>(), player.played)

        // The picking is what a bad advertisement is answered with: a person who says which device is
        // their car is not overruled by that car's own class of device.
        store.setCarDevice(earbuds.address, earbuds.name)
        PhonePlayback.carAudioConnected(earbuds, 2_000L)
        settle()
        assertEquals(listOf("one.mp3"), player.played)

        // And the picking narrows the waiting: a second device that calls itself car audio is not the
        // device the person stood on, and does not get to start the music either.
        PhonePlayback.carAudioConnected(car, 3_000L)
        settle()
        assertEquals(listOf("one.mp3"), player.played)
    }

    @Test
    fun `a chain crossed off is not a car's chain, whatever its folder is still doing on the disk`() {
        val (player, store) = phoneWith(
            "Old House" to listOf("left-behind.mp3"),
            "Front Room" to listOf("one.mp3"),
        )
        store.setCarAutoPlay(true)
        val gone = store.all().first { it.name == "Old House" }
        store.markPlayed(gone.key, 9_000L)
        store.remove(gone.key)
        assertTrue("the deleted chain's files are still on the phone", File(chainFolder("Old House"), "left-behind.mp3").isFile)

        PhonePlayback.carAudioConnected(car, 1_000L)
        settle()

        assertEquals("the car played a chain this phone no longer follows", listOf("one.mp3"), player.played)
    }

    @Test
    fun `a chain with no files on the phone is not what a car starts`() {
        val (player, store) = phoneWith(
            "Empty Room" to emptyList(),
            "Front Room" to listOf("one.mp3"),
        )
        store.setCarAutoPlay(true)
        store.markPlayed(store.all().first { it.name == "Empty Room" }.key, 9_000L)

        PhonePlayback.carAudioConnected(car, 1_000L)
        settle()

        assertEquals(listOf("one.mp3"), player.played)
    }

    @Test
    fun `a session on hold is started again by the car, in shuffle order`() {
        val (player, store) = phoneWith("Front Room" to listOf("one.mp3", "two.mp3"))
        store.setCarAutoPlay(true)
        val window = RecordingStage().apply { folder = chainFolder("Front Room") }
        PhonePlayback.stage = window
        PhonePlayback.queue.reseed(listOf("one.mp3", "two.mp3"))
        PhonePlayback.playFile(track("one.mp3"), File(window.folder, "one.mp3"), 0)
        // The person paused it in the house and the app is still open in the background: the track
        // stands, and no sound is coming out. That is the case the switch exists for.
        player.sounding = false

        PhonePlayback.carAudioConnected(car, 1_000L)
        settle()

        assertEquals("the car did not start the standing track again", listOf("one.mp3", "one.mp3"), player.played)
        assertTrue("the car did not start in shuffle order", PhonePlayback.queue.shuffled)
        assertEquals("the bar was not told the shuffle moved", listOf(true), window.shuffled)
        assertTrue("the window was not told what happened", window.said.any { it.contains("shuffle") })
    }

    @Test
    fun `sound already playing is left exactly as it is - no restart, no shuffle, no words`() {
        val (player, store) = phoneWith("Front Room" to listOf("one.mp3", "two.mp3"))
        store.setCarAutoPlay(true)
        val window = RecordingStage().apply { folder = chainFolder("Front Room") }
        PhonePlayback.stage = window
        PhonePlayback.queue.reseed(listOf("one.mp3", "two.mp3"))
        PhonePlayback.playFile(track("one.mp3"), File(window.folder, "one.mp3"), 0)
        player.sounding = true
        val playedBefore = player.played.toList()

        // The phone moves audio of the media kind onto the car itself. Everything the app could do here
        // is a hole in a track the person was already hearing, so the whole of the right answer is to
        // do nothing.
        PhonePlayback.carAudioConnected(car, 1_000L)
        settle()

        assertEquals("the app put a file back on the player it was already playing", playedBefore, player.played)
        assertEquals(0, player.resumes)
        assertFalse("the car turned the shuffle over on music the person was hearing", PhonePlayback.queue.shuffled)
        assertEquals(emptyList<Boolean>(), window.shuffled)
        assertEquals(emptyList<String>(), window.said)
    }

    @Test
    fun `the phone's own route change over a playing session gets its sound put back, once`() {
        val (player, store) = phoneWith("Front Room" to listOf("one.mp3"))
        store.setCarAutoPlay(true)
        PhonePlayback.queue.reseed(listOf("one.mp3"))
        PhonePlayback.playFile(track("one.mp3"), File(chainFolder("Front Room"), "one.mp3"), 0)
        player.sounding = true

        PhonePlayback.carAudioConnected(car, 1_000L)
        settle()

        // The phone said, on the way, that the sound had nowhere to go. It was the car arriving, and
        // the app was the one making the sound - so the app asks for the stream back.
        PhonePlayback.putSoundBackOnForCar(1_200L)
        assertEquals(1, player.resumes)
        PhonePlayback.putSoundBackOnForCar(1_400L)
        assertEquals("the guard was allowed to fight the phone twice", 1, player.resumes)
    }

    @Test
    fun `the sound is not put back for a pause the person made, nor for a car from a minute ago`() {
        val (player, store) = phoneWith("Front Room" to listOf("one.mp3"))
        store.setCarAutoPlay(true)
        PhonePlayback.queue.reseed(listOf("one.mp3"))
        PhonePlayback.playFile(track("one.mp3"), File(chainFolder("Front Room"), "one.mp3"), 0)

        // The person paused it in the house: the app was not making sound when the car came up, so a
        // pause the phone reports afterwards is the person's own pause and not the route.
        player.sounding = false
        PhonePlayback.carAudioConnected(car, 1_000L)
        settle()
        PhonePlayback.putSoundBackOnForCar(1_200L)
        assertEquals("the app put the sound back over a pause the person made", 0, player.resumes)

        // A minute on, with the car up and the sound going: the moment the route is worth arguing about
        // has passed, and a pause now is a press of a button.
        player.sounding = true
        PhonePlayback.carAudioConnected(car, 2_000L)
        settle()
        PhonePlayback.putSoundBackOnForCar(62_000L)
        assertEquals("the app fought the phone outside the moment after the car", 0, player.resumes)
    }

    @Test
    fun `a track ending with no window on the screen plays the next row instead of falling silent`() {
        val (player, _) = phoneWith("Front Room" to listOf("one.mp3", "two.mp3"))
        PhonePlayback.stage = null
        PhonePlayback.queue.reseed(listOf("one.mp3", "two.mp3"))
        PhonePlayback.playFile(track("one.mp3"), File(chainFolder("Front Room"), "one.mp3"), 0)

        // The screen is gone and the shade is not open: the session is the process's, and a folder
        // played in a car with the screen off is the same folder played anywhere else.
        PhonePlayback.trackFinished()
        settle()

        assertEquals(listOf("one.mp3", "two.mp3"), player.played)
        assertEquals("two.mp3", PhonePlayback.playingTrack?.name)
        assertFalse(
            "the session took the phone's play bar down after one track",
            PhonePlayback.serviceCommands.contains("stop"),
        )
    }

    @Test
    fun `stop after current is honoured with no window looking, and spends its once`() {
        val (player, _) = phoneWith("Front Room" to listOf("one.mp3", "two.mp3"))
        PhonePlayback.stage = null
        PhonePlayback.queue.reseed(listOf("one.mp3", "two.mp3"))
        PhonePlayback.queue.restoreStopAfter(StopAfter.ONCE)
        PhonePlayback.playFile(track("one.mp3"), File(chainFolder("Front Room"), "one.mp3"), 0)

        PhonePlayback.trackFinished()
        settle()

        assertEquals("an armed Once was not spent by a track ending with no window", listOf("one.mp3"), player.played)
        assertEquals(StopAfter.OFF, PhonePlayback.queue.stopAfter)
        assertTrue(
            "a session that stopped of its own accord left the phone's play bar up",
            PhonePlayback.serviceCommands.contains("stop"),
        )
    }

    @Test
    fun `a phone that shuffles across its tabs shuffles the drive across them too`() {
        val (player, store) = phoneWith(
            "Study Room" to listOf("s-one.mp3"),
            "Front Room" to listOf("f-one.mp3", "f-two.mp3"),
        )
        store.setCarAutoPlay(true)
        store.setShuffleAcrossTabs(true)
        val front = store.all().first { it.name == "Front Room" }
        store.markPlayed(front.key, 500L)

        PhonePlayback.carAudioConnected(car, 1_000L)
        settle()

        // "Shuffle across tabs" is the person's answer about what a shuffle draws out of, and the car
        // is shuffling - so the drive shuffles out of every chain, with the chain last played from at
        // the front of the pool so the first track lies in the folder the session was stood on.
        assertEquals(listOf("f-one.mp3"), player.played)
        assertTrue(PhonePlayback.queue.shuffled)
        assertEquals(3, PhonePlayback.queue.names.size)
        assertTrue(PhonePlayback.queue.names.all { it.contains(ShufflePool.SEPARATOR) })
        assertEquals(front.key, ShufflePool.chainOf(PhonePlayback.queue.names.first()))
    }

    @Test
    fun `the phone's answer about its car is written down and read back`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = ChainStore(context)
        assertFalse("a phone that has never been asked will play for a car", store.carAutoPlay())
        assertEquals("a phone that has never been asked waits for any car", CarAutoPlay.ANY_CAR, store.carDevice())
        assertEquals("", store.carDeviceName())

        store.setCarAutoPlay(true)
        store.setCarDevice(earbuds.address, earbuds.name)
        // Read back out of a fresh store: the answer is the phone's and not this window's, and the
        // car's arrival is answered by the process - which may not have a window at all.
        val again = ChainStore(context)
        assertTrue(again.carAutoPlay())
        assertEquals(earbuds.address, again.carDevice())
        assertEquals(earbuds.name, again.carDeviceName())

        // "Any car audio" puts the picking back, and takes the remembered name with it - so the
        // Settings page's line cannot say it waits for a car the person has just stopped naming.
        again.setCarDevice(CarAutoPlay.ANY_CAR, "Front Room")
        assertEquals(CarAutoPlay.ANY_CAR, ChainStore(context).carDevice())
        assertEquals("", ChainStore(context).carDeviceName())
    }

    @Test
    fun `a drive does not stop after one track, and the square comes back when the sound is put away`() {
        val (player, store) = phoneWith("Front Room" to listOf("one.mp3", "two.mp3"))
        store.setCarAutoPlay(true)
        val window = RecordingStage().apply { folder = chainFolder("Front Room") }
        PhonePlayback.stage = window
        PhonePlayback.queue.reseed(listOf("one.mp3", "two.mp3"))
        PhonePlayback.queue.restoreStopAfter(StopAfter.ONCE)
        PhonePlayback.playFile(track("one.mp3"), File(window.folder, "one.mp3"), 0)
        player.sounding = false

        PhonePlayback.carAudioConnected(car, 1_000L)
        settle()

        assertEquals("the bar's square did not go off for the drive", listOf(StopAfter.OFF), window.squares)
        assertEquals(
            "the session was still standing on a square the drive had taken off",
            StopAfter.OFF, PhonePlayback.queue.stopAfter,
        )

        // A track ends in the drive. A "once" armed before the person left the house is not what ends a
        // folder in a car, and a "once" that was never spent is still there to be given back.
        PhonePlayback.trackFinished()
        settle()
        assertEquals("the drive stopped after one track", listOf(1), window.rows)

        PhonePlayback.stopSound()
        settle()
        assertEquals(
            "the square the person had the app on did not come back",
            StopAfter.ONCE, PhonePlayback.queue.stopAfter,
        )
        assertEquals(listOf(StopAfter.OFF, StopAfter.ONCE), window.squares)
    }

    @Test
    fun `music the car only re-routed still plays the folder out, and the square comes back when the list ends`() {
        val (player, store) = phoneWith("Front Room" to listOf("one.mp3", "two.mp3"))
        store.setCarAutoPlay(true)
        // No window: a drive is the process's, and the screen is in a pocket.
        PhonePlayback.stage = null
        PhonePlayback.queue.reseed(listOf("one.mp3", "two.mp3"))
        PhonePlayback.queue.restoreStopAfter(StopAfter.ALWAYS)
        PhonePlayback.playFile(track("one.mp3"), File(chainFolder("Front Room"), "one.mp3"), 0)
        player.sounding = true  // the person was already hearing it, out of the phone's own speakers

        PhonePlayback.carAudioConnected(car, 1_000L)
        settle()

        // The phone moved the sound onto the car and the app left the player alone - but the square is
        // the drive's from now, because an "always" armed at the end of last evening is not a person
        // asking for one track and silence half way into the drive.
        assertFalse("the car turned a re-route into a shuffle", PhonePlayback.queue.shuffled)
        assertEquals(StopAfter.OFF, PhonePlayback.queue.stopAfter)

        PhonePlayback.trackFinished()
        settle()
        assertEquals(
            "an always armed in the house ended a folder in the car",
            listOf("one.mp3", "two.mp3"), player.played,
        )

        // The last track ends with nothing after it, and nobody presses Stop: the drive is over all the
        // same, and so is the car's claim on the square.
        PhonePlayback.trackFinished()
        settle()
        assertEquals(
            "the square the person left on always never came back",
            StopAfter.ALWAYS, PhonePlayback.queue.stopAfter,
        )
    }

    @Test
    fun `a square the person moves during a drive is left exactly where they left it`() {
        val (player, store) = phoneWith("Front Room" to listOf("one.mp3"))
        store.setCarAutoPlay(true)
        PhonePlayback.stage = null
        PhonePlayback.queue.reseed(listOf("one.mp3"))
        PhonePlayback.queue.restoreStopAfter(StopAfter.ALWAYS)
        PhonePlayback.playFile(track("one.mp3"), File(chainFolder("Front Room"), "one.mp3"), 0)
        player.sounding = true

        PhonePlayback.carAudioConnected(car, 1_000L)
        settle()
        assertEquals(StopAfter.OFF, PhonePlayback.queue.stopAfter)

        // The person stops at the shops and takes the square in hand. The drive does not get to put its
        // own "always" back over the press they have just made.
        assertEquals(StopAfter.ONCE, PhonePlayback.pressStopAfter())
        PhonePlayback.stopSound()
        settle()
        assertEquals(StopAfter.ONCE, PhonePlayback.queue.stopAfter)
    }

    @Test
    fun `the square comes back when the task is swiped away`() {
        val (player, store) = phoneWith("Front Room" to listOf("one.mp3"))
        store.setCarAutoPlay(true)
        PhonePlayback.stage = null
        PhonePlayback.queue.reseed(listOf("one.mp3"))
        PhonePlayback.queue.restoreStopAfter(StopAfter.ALWAYS)
        PhonePlayback.playFile(track("one.mp3"), File(chainFolder("Front Room"), "one.mp3"), 0)
        player.sounding = true

        PhonePlayback.carAudioConnected(car, 1_000L)
        settle()
        assertEquals(StopAfter.OFF, PhonePlayback.queue.stopAfter)

        // The task is gone, and with it the window, the sound and the drive. The queue is the process's
        // and outlives them, so it goes back to what the person had it on rather than to what the drive
        // borrowed.
        PhonePlayback.swipedAway()
        assertEquals(
            "the session outlived the task standing on a state a drive had borrowed",
            StopAfter.ALWAYS, PhonePlayback.queue.stopAfter,
        )
    }

    @Test
    fun `taking the play bar down ends the drive, and the drive's hold with it`() {
        val (player, store) = phoneWith("Front Room" to listOf("one.mp3"))
        store.setCarAutoPlay(true)
        PhonePlayback.stage = null
        PhonePlayback.queue.reseed(listOf("one.mp3"))
        PhonePlayback.queue.restoreStopAfter(StopAfter.ALWAYS)
        PhonePlayback.playFile(track("one.mp3"), File(chainFolder("Front Room"), "one.mp3"), 0)
        player.sounding = true

        PhonePlayback.carAudioConnected(car, 1_000L)
        settle()
        assertEquals(StopAfter.OFF, PhonePlayback.queue.stopAfter)

        // The notification's switch is one of the ways the sound is put away, and the phone stops the
        // audio of an app that has taken its claim down - so this ends the drive too, square and all.
        PhonePlayback.setNotificationWanted(null, false)
        assertEquals(StopAfter.ALWAYS, PhonePlayback.queue.stopAfter)
    }

    @Test
    fun `a list the car sets walking is a drive too, and its once is not spent on the way`() {
        val (player, store) = phoneWith("Front Room" to listOf("one.mp3", "two.mp3"))
        store.setCarAutoPlay(true)
        PhonePlayback.stage = null
        PhonePlayback.queue.reseed(listOf("one.mp3", "two.mp3"))
        PhonePlayback.queue.restoreStopAfter(StopAfter.ONCE)
        // Nothing is standing and no sound is coming out, but the list is where the person left it: the
        // car sets that list walking again, and a walk is a drive.
        PhonePlayback.carAudioConnected(car, 1_000L)
        settle()

        assertEquals("the car did not start the list walking", listOf("one.mp3"), player.played)
        assertEquals(StopAfter.OFF, PhonePlayback.queue.stopAfter)
        PhonePlayback.trackFinished()
        settle()
        assertEquals(
            "the walk stopped after one track",
            listOf("one.mp3", "two.mp3"), player.played,
        )

        PhonePlayback.stopSound()
        settle()
        assertEquals(StopAfter.ONCE, PhonePlayback.queue.stopAfter)
    }

    @Test
    fun `a square already off is not borrowed, and a bar that did not change is not painted at`() {
        val (player, store) = phoneWith("Front Room" to listOf("one.mp3"))
        store.setCarAutoPlay(true)
        val window = RecordingStage().apply { folder = chainFolder("Front Room") }
        PhonePlayback.stage = window
        PhonePlayback.queue.reseed(listOf("one.mp3"))
        PhonePlayback.playFile(track("one.mp3"), File(window.folder, "one.mp3"), 0)
        player.sounding = false

        PhonePlayback.carAudioConnected(car, 1_000L)
        settle()
        assertEquals("a drive took a square that was never given to it", emptyList<StopAfter>(), window.squares)

        PhonePlayback.stopSound()
        settle()
        assertEquals(StopAfter.OFF, PhonePlayback.queue.stopAfter)
        assertEquals(
            "a square the drive never borrowed is painted at nobody at the end either",
            emptyList<StopAfter>(), window.squares,
        )
    }
}
