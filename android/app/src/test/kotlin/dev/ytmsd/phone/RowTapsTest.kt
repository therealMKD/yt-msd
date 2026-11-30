// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
//
// Which row was pressed twice, and the room two presses have to be a pair. Both are rules of the player's
// list that a protocol check cannot see: a list that plays the row a person pressed twice is the phone's
// `Take` press arrived at early, and a rule that drops a deliberate pair - because the list repainted,
// because the rule measured the row's number and not the recording on it - is a player that does not play
// the file a person pressed twice on.
package dev.ytmsd.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RowTapsTest {

    private val window = RowTaps.DOUBLE_TAP_MS

    @Test
    fun `the first press on a row is not a play, and the second press on it inside the window is`() {
        val taps = RowTaps()
        assertFalse("a first press played a track", taps.tapped("one.mp3", 1_000L))
        assertTrue("two presses on the same row inside the window did not play it",
            taps.tapped("one.mp3", 1_000L + window - 1))
    }

    @Test
    fun `a press outside the window is a first press, and the press after that is a play`() {
        val taps = RowTaps()
        taps.tapped("one.mp3", 1_000L)
        assertFalse("a press a minute after the first played a track", taps.tapped("one.mp3", 1_000L + window))
        assertTrue("the second of two deliberate presses did not play it",
            taps.tapped("one.mp3", 1_000L + window + 50L))
    }

    @Test
    fun `presses on two rows in a row are two first presses`() {
        val taps = RowTaps()
        assertFalse(taps.tapped("one.mp3", 1_000L))
        assertFalse("a press on one row and a press on the next is not a play",
            taps.tapped("two.mp3", 1_001L))
        assertTrue("two presses on the row a person is looking at did not play it",
            taps.tapped("two.mp3", 1_002L))
    }

    @Test
    fun `a list that repainted under the presses is the same list, and the pair on it still plays`() {
        // The phone's list repaints constantly: a file lands from a sync and the rows are laid out again, a
        // tab is watched again, the checked row moves. A rule keyed on the row's number threw the first press
        // away at every one of those - the double tap a person could not rely on - and a pair of presses on
        // one recording has to survive all of it. The rows are the same rows, the presses are the same
        // presses, and the pair plays.
        val taps = RowTaps()
        taps.tapped("one.mp3", 1_000L)
        assertTrue("a pair on one recording did not play it", taps.tapped("one.mp3", 1_700L))
        assertFalse("a press on the row beside it is a first press on that row", taps.tapped("two.mp3", 1_750L))
        assertFalse("a press back on the first row after a press on another is not a pair",
            taps.tapped("one.mp3", 1_800L))
    }

    @Test
    fun `a list that went away makes the next press a first press`() {
        val taps = RowTaps()
        taps.tapped("one.mp3", 1_000L)
        taps.forget()
        assertNull("a list that went away left a press remembered", taps.lastKey)
        assertFalse("a press on a list that went away played a track", taps.tapped("one.mp3", 1_010L))
    }

    @Test
    fun `a press on no row at all plays nothing`() {
        val taps = RowTaps()
        assertFalse("a press on nothing at all played a track", taps.tapped("", 1_000L))
        assertFalse("a second press on nothing at all played a track", taps.tapped("", 1_001L))
    }

    @Test
    fun `the window is a pair of deliberate presses, and not a minute`() {
        assertTrue("the double tap window is not the length of a deliberate pair of presses: $window",
            window in 300L..1_000L)
        val taps = RowTaps()
        taps.tapped("one.mp3", 1_000L)
        assertFalse("a press a full second after the first played a track", taps.tapped("one.mp3", 2_000L))
    }

    @Test
    fun `the window leaves room for a press a phone's own gesture timeout would drop`() {
        // The framework's double tap timeout is the room a *gesture* gets, where the finger never left the
        // screen. Two deliberate presses - a lift, a re-aim, and a list that repainted in between - take
        // longer than that, and a rule tighter than the phone's own gesture is the rule that dropped them.
        val phonesGestureTimeout = 300L
        assertTrue("the window is no wider than a phone's own gesture timeout, so a deliberate pair of " +
            "presses is dropped: $window", window > phonesGestureTimeout)
    }
}
