// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// Which row was tapped, and how soon after the last tap.
package mkd.ytmsd.phone

/**
 * The taps a person makes on a list of rows.
 * [tapped] answers whether the tap it was told about is the second tap on the **same row** inside the
 * double tap window, and remembers it either way: every tap stands on a row, and only the second one
 * plays it.
 */
class RowTaps(private val doubleTapMs: Long = DOUBLE_TAP_MS) {

    /** The row the last tap landed on, and when it landed. `null` is no tap yet. */
    var lastKey: String? = null
        private set
    var lastTapMs: Long = 0L
        private set

    /**
     * Is the tap on [key] the second tap on the same row, inside the window? The tap is remembered
     * either way, so the press after two that did not match is a first press.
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
         * A phone's own double tap timeout is 300 ms (`ViewConfiguration.getDoubleTapTimeout`) - the
         * time the framework gives a *gesture*, where the finger never left the screen.
         */
        const val DOUBLE_TAP_MS = 800L
    }
}
