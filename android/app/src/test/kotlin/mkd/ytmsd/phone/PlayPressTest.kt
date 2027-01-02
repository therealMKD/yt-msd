// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// What a press of Play starts when nothing is standing: one of the tab's own files, at random.
package mkd.ytmsd.phone

import kotlin.random.Random
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [PlayPress]'s rule, driven with two lists of rows and forty seeds - no phone, no window, no disk. */
class PlayPressTest {

    private fun track(name: String) = Track(name, 0L, "", name)

    private val rows = listOf("a.mp3", "b.mp3", "c.mp3", "d.mp3").map { track(it) }

    private val everyRowOnThePhone = { _: Track -> true }

    @Test
    fun `a press of Play picks one of the tab's own files`() {
        for (seed in 0L until 40L) {
            val picked = PlayPress.pick(rows, everyRowOnThePhone, Random(seed))
            assertTrue("a pick outside the tab's rows: $picked", picked != null && picked in rows)
        }
    }

    @Test
    fun `the pick is not the same file every press`() {
        // The whole reason the pick is random: the first file of a folder is the same first file on every
        // press, and a person pressing Play on a folder they have heard is not asking for its top row.
        val picked = (0L until 40L).map { PlayPress.pick(rows, everyRowOnThePhone, Random(it))!!.name }.toSet()
        assertTrue("forty presses started only ${picked}", picked.size > 1)
    }

    @Test
    fun `a row whose file is not on the phone is never picked`() {
        // Two of the four rows are copies this phone holds. A press of Play that picked one of the other
        // two would answer "play something" with an errand to go and take a file.
        val held = setOf("b.mp3", "d.mp3")
        val started = (0L until 40L).map { PlayPress.pick(rows, { it.name in held }, Random(it))!!.name }.toSet()
        assertTrue("a press started a file the phone does not hold: $started", held.containsAll(started))
        assertTrue("only ${started} of the two held files ever came up", started.size > 1)
    }

    @Test
    fun `a tab with nothing the phone can start has nothing to pick`() {
        assertNull(PlayPress.pick(rows, { false }, Random(0)))
        assertNull("a tab with no rows at all", PlayPress.pick(emptyList(), everyRowOnThePhone, Random(0)))
    }
}
