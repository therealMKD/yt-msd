// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// Which row was tapped, and how soon after the last tap. The player list's rows are picked on: a single
// tap stands on a row so the bar's presses and `Take` have something to work on, and a second tap on the
// same row is the press that means "play this" - which is the one job `Take` has, so a double tap goes to
// exactly the same place the `Take` button goes.
//
// The rule is here and not in the window because a window check that wanted to prove it would have to
// drive the phone's real gesture timing, and a rule this short is worth reading on its own.
package mkd.ytmsd.phone

/**
 * The taps a person makes on a list of rows.
 *
 * [tapped] answers whether the tap it was told about is the second tap on the **same row** inside the
 * double tap window, and remembers it either way: every tap stands on a row, and only the second one plays
 * it.
 *
 * The row is named by what is on it - the file the row is - and not by the number of the row, because a
 * phone's list moves under a person's fingers constantly and the number is not the row: the list repaints
 * when a file lands, when a sync finishes, when the tabs are laid out again, when the checked row moves.
 * A rule written on row numbers throws away the first half of a deliberate pair of presses every time any
 * of that happens, which is the "double tap is extremely unreliable" this rule exists to end. Named by the
 * file, the pair survives a repaint of the same list and dies exactly when it should - when the second
 * press lands on a different recording.
 */
class RowTaps(private val doubleTapMs: Long = DOUBLE_TAP_MS) {

    /** The row the last tap landed on, and when it landed. `null` is no tap yet. */
    var lastKey: String? = null
        private set
    var lastTapMs: Long = 0L
        private set

    /**
     * Is the tap on [key] the second tap on the same row, inside the window?
     *
     * The tap is remembered either way, so the press after two that did not match is a first press.
     */
    fun tapped(key: String, nowMillis: Long): Boolean {
        val twice = key.isNotEmpty() && key == lastKey &&
            nowMillis - lastTapMs in 0 until doubleTapMs
        lastKey = key
        lastTapMs = nowMillis
        return twice
    }

    /** The rows are gone - a tab that shows no list, a chain crossed off. The next press is a first press. */
    fun forget() {
        lastKey = null
        lastTapMs = 0L
    }

    companion object {
        /**
         * How long a second tap has to arrive within.
         *
         * A phone's own double tap timeout is 300 ms (`ViewConfiguration.getDoubleTapTimeout`) - the time
         * the framework gives a *gesture*, where the finger never left the screen. A deliberate "press this
         * twice" is two presses a person makes while looking at a row, with a lift, a re-aim and a list
         * that repaints under the second one, so the rule that decides it is given the room two deliberate
         * presses take. Past a second it is two presses with a thought between them, and not a play.
         */
        const val DOUBLE_TAP_MS = 800L
    }
}
