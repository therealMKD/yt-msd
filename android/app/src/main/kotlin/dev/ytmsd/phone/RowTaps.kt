// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
//
// Which row was tapped, and how soon after the last tap. The player list's rows are picked on: a single
// tap stands on a row so the bar's presses and `Take` have something to work on, and a second tap on the
// same row is the press that means "play this" - which is the one job `Take` has, so a double tap goes to
// exactly the same place the `Take` button goes.
//
// The rule is here and not in the window because a window check that wanted to prove it would have to
// drive the phone's real gesture timing, and a rule this short is worth reading on its own.
package dev.ytmsd.phone

/**
 * The taps a person makes on a list of rows.
 *
 * [tapped] answers whether the tap it was told about is the second tap on the same row inside the double
 * tap window, and remembers it either way: every tap stands on the row, and only the second one plays it.
 */
class RowTaps(private val doubleTapMs: Long = DOUBLE_TAP_MS) {

    /** The row the last tap landed on, and when it landed. `-1` is no tap yet. */
    var lastPosition: Int = -1
        private set
    var lastTapMs: Long = 0L
        private set

    fun tapped(position: Int, nowMillis: Long): Boolean {
        val twice = position >= 0 && position == lastPosition &&
            nowMillis - lastTapMs in 0 until doubleTapMs
        lastPosition = position
        lastTapMs = nowMillis
        return twice
    }

    /** The rows moved under the person's finger. A tap on a list that changed is a first tap on a row,
     *  and not the second half of a tap made on a row that is not there any more. */
    fun forget() {
        lastPosition = -1
        lastTapMs = 0L
    }

    companion object {
        /**
         * How long a second tap has to arrive within.
         *
         * A phone's own double tap timeout is 300 ms (`ViewConfiguration.getDoubleTapTimeout`), and a
         * deliberate "press twice to play" is a press a person makes while looking at the row, so it is
         * given the room two deliberate presses take. Past a second it is two presses, not a gesture.
         */
        const val DOUBLE_TAP_MS = 500L
    }
}
