// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
//
// What a swipe is, measured off one gesture: the travel that says a person meant it, the direction they meant
// it in, and the sideways travel that says they were dragging something instead of swiping. The play bar asks
// these while the finger is still down - the answer is what tells it to take the gesture away from its own
// buttons - so the answers are worth having on their own, and not only as much of them as a window happens to
// exercise. See SwipeGate.
package dev.ytmsd.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeGateTest {

    /**
     * The phone's own measures, written straight in as pixels: the numbers below are the dp a phone of this
     * app writes (24 dp of fall, 32 dp of forgiveness, 8 dp of slop), and a check about a rule of thumb is
     * about the numbers and not about the scaling of them.
     */
    private fun gate() = SwipeGate(riseNeededPx = 24, sideLimitPx = 32, slopPx = 8)

    @Test
    fun `a gesture that never landed is no swipe at all`() {
        assertEquals("a finger that never landed was a swipe", Swipe.NONE, gate().onUp(100f, 400f))
        assertFalse(gate().isHolding)
    }

    @Test
    fun `a press that landed and did not travel is no swipe`() {
        val measured = gate()
        measured.onDown(100f, 400f)
        assertFalse("a press that shifted by a hair was a swipe", measured.crossed(103f, 404f, Swipe.DOWN))
        assertEquals("and the press was a swipe when the finger left", Swipe.NONE, measured.onUp(103f, 404f))
    }

    @Test
    fun `a finger that fell the measure went down, and one that rose it went up`() {
        // A finger going down the window is a finger whose y grew, and the gate is answered in the phone's own
        // pixels, where that is which way down is.
        val down = gate()
        down.onDown(100f, 400f)
        assertTrue("a fall of 24 was not read as a swipe", down.crossed(100f, 424f, Swipe.DOWN))
        assertEquals(Swipe.DOWN, down.onUp(100f, 424f))
        val up = gate()
        up.onDown(100f, 400f)
        assertTrue("a rise of 24 was not read as a swipe", up.crossed(100f, 376f, Swipe.UP))
        assertEquals(Swipe.UP, up.onUp(100f, 376f))
    }

    @Test
    fun `the way the bar has somewhere to go is part of the answer`() {
        // A bar standing on the sheet has the player page below it and nothing above, so a rise is not a
        // gesture it is allowed to claim - and a bar that claimed one would eat the drag of the widget under
        // the finger and answer it with nothing.
        val measured = gate()
        measured.onDown(100f, 400f)
        assertFalse("a rise was a gesture the sheet could ask for", measured.crossed(100f, 300f, Swipe.DOWN))
        assertTrue("the same fall was not", measured.crossed(100f, 500f, Swipe.DOWN))
    }

    @Test
    fun `a drag along the strip is no swipe, however far it went`() {
        // The progress strip's seek: along the groove, and a little off it because a thumb is not a ruler. The
        // seek is the strip's and not the bar's, and the fall is what tells the two apart.
        val measured = gate()
        measured.onDown(100f, 500f)
        assertFalse("a drag along the strip was a swipe", measured.crossed(400f, 530f, Swipe.DOWN))
        assertEquals("and the drag was a swipe when the finger left", Swipe.NONE, measured.onUp(400f, 530f))
    }

    @Test
    fun `a short swipe is forgiven the slop it is given and no more`() {
        val measured = gate()
        measured.onDown(100f, 100f)
        assertTrue("a short swipe inside its forgiveness was not a swipe", measured.crossed(130f, 70f, Swipe.UP))
        assertFalse(
            "a short swipe past its forgiveness was a swipe",
            measured.crossed(135f, 70f, Swipe.UP),
        )
    }

    @Test
    fun `a long swipe down an arm's length of window is a swipe however far the thumb arced`() {
        // The person who put the sheet away from the album art. A thumb does not fall the height of a window in
        // a straight line: it swings, and by the time it reaches the controls it is a good width off the line it
        // started on. Measured against the forgiveness a short swipe is given, that arc was a drag along
        // something, so the sheet stayed open under the person's arm and closed only for the short swipe made in
        // the air just above the controls, where there is no room to swing. The forgiveness of a swipe is its
        // own fall, and so the far swipe is the swipe it was.
        val measured = gate()
        measured.onDown(180f, 120f)
        assertTrue(
            "the fall was not a swipe while the finger travelled",
            measured.crossed(232f, 420f, Swipe.DOWN),
        )
        assertEquals(
            "and the far swipe was no swipe when the finger left",
            Swipe.DOWN, measured.onUp(240f, 620f),
        )
    }

    @Test
    fun `a fall is forgiven its own fall, and a drag is forgiven no more than that`() {
        // The two sides of the same measure, at the size a whole sheet is swiped at: 300 of fall forgives a
        // thumb's swing, and the same 300 of sideways travel is a drag no matter how far it went.
        val arced = gate()
        arced.onDown(180f, 120f)
        assertTrue("a fall of 300 did not forgive a swing of 200", arced.crossed(380f, 420f, Swipe.DOWN))
        val dragged = gate()
        dragged.onDown(180f, 120f)
        assertFalse(
            "a swing of 300 was forgiven by a fall of 200",
            dragged.crossed(480f, 320f, Swipe.DOWN),
        )
    }
}
