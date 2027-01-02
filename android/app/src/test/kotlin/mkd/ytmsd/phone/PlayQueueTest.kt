// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The rules a playing session runs on, checked on this machine.
package mkd.ytmsd.phone

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayQueueTest {

    private val names = listOf("one", "two", "three", "four", "five")

    @Test
    fun `a session starts nowhere, and a Play stands it on the track it names`() {
        val queue = PlayQueue(names)
        assertEquals(-1, queue.index)
        assertNull(queue.current())
        assertEquals(2, queue.select("three"))
        assertEquals("three", queue.current())
        assertEquals(-1, queue.select("not in the list"))
    }

    @Test
    fun `off shuffle, next walks the host's order and stops at the end of it`() {
        val queue = PlayQueue(names)
        queue.select("one")
        assertEquals(1, queue.next())
        assertEquals(2, queue.next())
        queue.select("five")
        assertNull("the last track has no track after it", queue.next())
        assertEquals("five", queue.current())
    }

    @Test
    fun `off shuffle, previous walks back and stops at the front of it`() {
        val queue = PlayQueue(names)
        queue.select("three")
        assertEquals(1, queue.previous())
        assertEquals(0, queue.previous())
        assertNull("the first track has no track before it", queue.previous())
    }

    @Test
    fun `shuffle plays every track before it repeats any, and never plays the same track twice`() {
        val queue = PlayQueue(names, Random(20261128))
        queue.select("one")
        assertTrue(queue.toggleShuffle())
        val order = mutableListOf(queue.current()!!)
        repeat(40) {
            val moved = queue.next()
            assertTrue("shuffle ran out of tracks to play", moved != null)
            order += queue.current()!!
        }
        // The first five plays are five different tracks: a shuffle that plays a track twice before it
        // has played the others is the complaint every listener makes about shuffle.
        assertEquals(5, order.take(5).distinct().size)
        // No track follows itself, at any point in the 41 plays.
        order.zip(order.drop(1)).forEach { (before, after) ->
            assertTrue("shuffle played $after straight after playing it", before != after)
        }
    }

    @Test
    fun `shuffle on a list of one track plays that track, which is the only thing it can do`() {
        val queue = PlayQueue(listOf("only"), Random(7))
        queue.select("only")
        queue.toggleShuffle()
        assertEquals(0, queue.next())
        assertEquals("only", queue.current())
    }

    @Test
    fun `under shuffle, previous walks back out of the order the shuffle made`() {
        val queue = PlayQueue(names, Random(99))
        queue.select("one")
        queue.toggleShuffle()
        val heard = mutableListOf(queue.current()!!)
        repeat(3) {
            queue.next()
            heard += queue.current()!!
        }
        // Three Previous presses retrace the last three plays, in order, and the fourth has nowhere to go.
        assertEquals(heard[2], queue.names[queue.previous()!!])
        assertEquals(heard[1], queue.names[queue.previous()!!])
        assertEquals(heard[0], queue.names[queue.previous()!!])
        assertNull(queue.previous())
        assertEquals("one", queue.current())
    }

    @Test
    fun `turning shuffle off hands the session back to the host's order`() {
        val queue = PlayQueue(names, Random(5))
        queue.select("four")
        assertTrue("shuffle has to turn on", queue.toggleShuffle())
        queue.next()
        assertFalse("shuffle has to turn off again", queue.toggleShuffle())
        // Off shuffle, Next is the track after the one playing, wherever the shuffle had been standing.
        val standing = queue.index
        assertEquals(if (standing + 1 < names.size) standing + 1 else null, queue.next())
    }
    @Test
    fun `stop after current walks off, once, always, off - and only one click at a time`() {
        val queue = PlayQueue(names)
        assertEquals(StopAfter.OFF, queue.stopAfter)
        assertEquals(StopAfter.ONCE, queue.cycleStopAfter())
        assertEquals(StopAfter.ALWAYS, queue.cycleStopAfter())
        assertEquals(StopAfter.OFF, queue.cycleStopAfter())
        assertEquals(StopAfter.ONCE, queue.cycleStopAfter())
    }

    @Test
    fun `a track ending with nothing armed advances, and never spends a state that is off`() {
        val queue = PlayQueue(names)
        queue.select("one")
        assertFalse(queue.shouldStopAfterCurrent())
        assertEquals(1, queue.next())
        assertEquals(StopAfter.OFF, queue.stopAfter)
    }

    @Test
    fun `a once stops the session after the track it was armed on, and is spent by that track`() {
        val queue = PlayQueue(names)
        queue.select("two")
        queue.cycleStopAfter()  // off -> once
        assertTrue(queue.shouldStopAfterCurrent())
        assertEquals("a once is back to off once it has been used", StopAfter.OFF, queue.stopAfter)
        assertFalse(queue.shouldStopAfterCurrent())
    }

    @Test
    fun `an always stops after every track and stays armed until it is clicked again`() {
        val queue = PlayQueue(names)
        queue.select("two")
        queue.cycleStopAfter()  // once
        queue.cycleStopAfter()  // always
        assertTrue(queue.shouldStopAfterCurrent())
        assertTrue("always is not spent by the track it stopped", queue.shouldStopAfterCurrent())
        assertTrue(queue.shouldStopAfterCurrent())
        assertEquals(StopAfter.ALWAYS, queue.stopAfter)
        queue.cycleStopAfter()  // back to off
        assertFalse(queue.shouldStopAfterCurrent())
    }

    @Test
    fun `a drive takes the square off, and what the person left on it comes back when the drive ends`() {
        val queue = PlayQueue(names)
        queue.cycleStopAfter()  // once
        queue.cycleStopAfter()  // always
        assertTrue("a drive has to be handed something to keep", queue.setAsideStopAfter())
        assertEquals(
            "the square the bar paints is the square the session honours",
            StopAfter.OFF, queue.stopAfter,
        )
        assertFalse("a square that is set aside does not stop a track", queue.shouldStopAfterCurrent())
        assertFalse("a second car does not overwrite the state the person left", queue.setAsideStopAfter())

        assertTrue(queue.putBackStopAfter())
        assertEquals(StopAfter.ALWAYS, queue.stopAfter)
        assertFalse("the drive has spent its claim on the square", queue.putBackStopAfter())
    }

    @Test
    fun `a square already off is not set aside, and a drive's square is not written over`() {
        val queue = PlayQueue(names)
        assertFalse("off has nothing to keep", queue.setAsideStopAfter())
        queue.cycleStopAfter()  // once, armed by the person in the house
        assertTrue(queue.setAsideStopAfter())
        // A window built again mid-drive writes down the state it last painted, and during a drive that
        // is off. A session that believed it would arm the very square the drive is standing aside.
        queue.restoreStopAfter(StopAfter.ALWAYS)
        assertEquals(StopAfter.OFF, queue.stopAfter)
        assertTrue(queue.putBackStopAfter())
        assertEquals("what comes back is the state the person left", StopAfter.ONCE, queue.stopAfter)
    }

    @Test
    fun `the person pressing the square during a drive ends the drive's claim on it`() {
        val queue = PlayQueue(names)
        queue.cycleStopAfter()  // once
        queue.cycleStopAfter()  // always, and left that way
        queue.setAsideStopAfter()
        // What they see is off, so the first press they make is a once - the drive's state does not
        // come back underneath a hand that has just taken the square in hand.
        assertEquals(StopAfter.ONCE, queue.cycleStopAfter())
        assertFalse("the drive does not overrule the press the person just made", queue.putBackStopAfter())
        assertEquals(StopAfter.ONCE, queue.stopAfter)
    }

    @Test
    fun `the words the phone says are the words the desktop says for the same control`() {
        assertEquals(
            "Stop after current: off - playback will advance to the next track.",
            PlaybackWords.stopAfterOff,
        )
        assertEquals("Stop after current: once - this track is the last one.", PlaybackWords.stopAfterOnce)
        assertEquals(
            "Stop after current: always - every track stops when it ends.",
            PlaybackWords.stopAfterAlways,
        )
        assertEquals("Stopped after the current track.", PlaybackWords.stoppedAfterOnce)
        assertEquals(
            "Stopped after the current track - Stop after current is still on.",
            PlaybackWords.stoppedAfterAlways,
        )
        assertEquals(PlaybackWords.stopAfterOff, PlayQueue(names).stopAfterWords())
        assertEquals(
            "Stop After Current: Once - this track is the last one, then the button returns to Off.",
            PlaybackWords.stopAfterTooltips.getValue(StopAfter.ONCE),
        )
        assertEquals(
            "Stop After Current: Off - playback advances to the next track.",
            PlaybackWords.stopAfterTooltips.getValue(StopAfter.OFF),
        )
        assertEquals(
            "Stop After Current: Always - every track stops when it ends.",
            PlaybackWords.stopAfterTooltips.getValue(StopAfter.ALWAYS),
        )
        assertEquals(listOf("Off", "Once", "Always"), StopAfter.values().map { it.label })
    }

    @Test
    fun `a queue rebuilt on a new list is a new session, and a name is how the old one is carried over`() {
        val first = PlayQueue(names)
        first.select("three")
        val rebuilt = PlayQueue(names.reversed())
        assertEquals(-1, rebuilt.index)
        rebuilt.select("three")
        assertEquals(2, rebuilt.index)
        assertEquals(1, rebuilt.previous())
        assertEquals("four", rebuilt.current())
    }

    @Test
    fun `a queue that has never started answers nothing to play, and not the last track in the list`() {
        // A bar with nothing in it pressed `Previous` and titled itself with the last row of a list it
        // had never played.
        val queue = PlayQueue(emptyList())
        assertEquals(-1, queue.index)
        assertNull(queue.current())
        assertNull("a queue with nothing in it made the last row of the list its current track",
            queue.previous())
        assertNull(queue.next())
    }

    @Test
    fun `a shuffle keeps the order it made when the list it plays out of grows`() {
        // A sync fills the tab's list a file at a time, and every file that lands reseeds the session
        // with the rows now on the screen.
        val queue = PlayQueue(listOf("a", "b", "c"))
        queue.toggleShuffle()
        queue.select("a")
        queue.select("b")
        queue.select("c")
        queue.reseed(listOf("a", "b", "c", "d"), keep = "c")
        assertEquals("the list did not grow", listOf("a", "b", "c", "d"), queue.names)
        assertEquals("the session lost the track that is playing", "c", queue.current())
        assertEquals("the file that just landed is not the only one the shuffle has left to play",
            3, queue.next() ?: -1)
    }

    @Test
    fun `the queue takes the list on the screen, and keeps standing on the track that is playing`() {
        val queue = PlayQueue(emptyList())
        queue.reseed(names)
        assertEquals("a queue built out of an empty list and never reseeded has nothing to walk", -1, queue.index)
        assertEquals("the queue did not take the list it was given", names, queue.names)
        assertEquals(0, queue.next())
        assertEquals("one", queue.current())
        assertEquals(1, queue.next())
        assertEquals(2, queue.next())
        val playing = queue.current()
        assertEquals("three", playing)

        // The list on the screen changed under it - the person moved to another tab - and the track
        // that is playing is in the new list, so the session keeps standing on it.
        queue.reseed(names.reversed(), keep = playing)
        assertEquals("the queue did not take the new list", names.reversed(), queue.names)
        assertEquals("the queue did not keep standing on the track that is playing", 2, queue.index)
        assertEquals(1, queue.previous())
        assertEquals("four", queue.current())
        assertEquals(2, queue.next())
        assertEquals(3, queue.next())
        assertEquals(4, queue.next())
        assertEquals("one", queue.current())
        assertNull("the last row walked off the end of the list", queue.next())

        // A tab with no rows is a tab with nothing to walk, and the session says so.
        queue.reseed(emptyList())
        assertEquals(-1, queue.index)
        assertNull(queue.current())
        assertNull(queue.next())
    }

    @Test
    fun `a queue given a narrowed list keeps the track that is playing, at the end of the list`() {
        val queue = PlayQueue(names)
        queue.select("three")
        assertEquals(2, queue.index)
        // A word typed into the search box took the rows down to two. The rows that are left keep the
        // numbers they had, and the track that is playing - the one the words have taken off the screen
        // - is the extra name at the end of the list, where the session has gone on standing.
        queue.reseed(listOf("five", "six"), keep = "three")
        assertEquals("the queue lost the track that is playing when the list narrowed",
            listOf("five", "six", "three"), queue.names)
        assertEquals("the queue is not standing on the track that is playing", 2, queue.index)
        assertEquals("three", queue.current())
        assertEquals("a Previous did not walk the rows that are on the screen", 1, queue.previous())
        assertEquals("six", queue.current())
        assertEquals(0, queue.previous())
        assertEquals("five", queue.current())
        assertEquals(1, queue.next())
        assertEquals(2, queue.next())
        assertNull("the standing track at the end of the list walked off its own end", queue.next())

        // A list that holds the standing track takes it on where it lies, and adds nothing to the list.
        queue.reseed(names, keep = "three")
        assertEquals("the queue lost the track that is playing when the list came back", 2, queue.index)
        assertEquals("three", queue.current())
        assertEquals("the queue kept the standing track on the end of a list that holds it", names, queue.names)

        // A list given with no track to stand on is a list with nothing standing - the tab with no
        // rows, and the tab whose file the phone has left, which the window says by giving no track to
        // keep.
        queue.reseed(listOf("five", "six"))
        assertEquals("the queue stood on a row of a list it was not given", -1, queue.index)
        assertNull(queue.current())
    }

    // -- the files a person held onto ------------------------------------------------------

    private fun track(name: String) = Track(name, 1024L, "", name)

    @Test
    fun `a held row goes on the end of the line, and wears the number of its turn`() {
        val held = ManualQueue()
        assertEquals(0, held.numberFor("chain-a", "b.mp3"))
        assertTrue(held.holdOrLetGo("chain-a", track("b.mp3")))
        assertEquals(1, held.numberFor("chain-a", "b.mp3"))
        assertTrue(held.holdOrLetGo("chain-a", track("a.mp3")))
        assertEquals("the file held first is still the file that comes up first",
            1, held.numberFor("chain-a", "b.mp3"))
        assertEquals(2, held.numberFor("chain-a", "a.mp3"))
        assertEquals("b.mp3", held.peek()?.track?.name)
    }

    @Test
    fun `holding a row again lets it go, and the numbers behind it come down by one`() {
        val held = ManualQueue()
        held.holdOrLetGo("chain-a", track("one.mp3"))
        held.holdOrLetGo("chain-a", track("two.mp3"))
        held.holdOrLetGo("chain-a", track("three.mp3"))
        assertFalse("a second hold of the same row is a let-go", held.holdOrLetGo("chain-a", track("two.mp3")))
        assertEquals(0, held.numberFor("chain-a", "two.mp3"))
        assertEquals("the line came down over the file taken out of it",
            2, held.numberFor("chain-a", "three.mp3"))
        assertEquals(listOf("one.mp3", "three.mp3"), held.files.map { it.track.name })
    }

    @Test
    fun `the same name on two chains is two files, and each wears its own turn`() {
        val held = ManualQueue()
        held.holdOrLetGo("chain-a", track("Sermon 12.mp3"))
        held.holdOrLetGo("chain-b", track("Sermon 12.mp3"))
        assertEquals(1, held.numberFor("chain-a", "Sermon 12.mp3"))
        assertEquals(2, held.numberFor("chain-b", "Sermon 12.mp3"))
        assertEquals("chain-a", held.take()?.chainKey)
        assertEquals("the other chain's file came up the line the first one left",
            1, held.numberFor("chain-b", "Sermon 12.mp3"))
    }

    @Test
    fun `the line comes off in the order it was filled, and an empty one answers nothing`() {
        val held = ManualQueue()
        assertTrue(held.isEmpty())
        assertNull(held.peek())
        assertNull(held.take())
        held.holdOrLetGo("chain-a", track("one.mp3"))
        held.holdOrLetGo("chain-a", track("two.mp3"))
        assertFalse(held.isEmpty())
        assertEquals("one.mp3", held.take()?.track?.name)
        assertEquals("two.mp3", held.take()?.track?.name)
        assertTrue("a played file is off the line, and not waiting on it", held.isEmpty())
        held.holdOrLetGo("chain-a", track("one.mp3"))
        held.clear()
        assertTrue("letting go of the playing lets go of the line with it", held.isEmpty())
    }
}
