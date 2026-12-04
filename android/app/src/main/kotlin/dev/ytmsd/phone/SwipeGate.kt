// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
//
// The rule that says a swipe on the play controls is the person asking for the big view of what is playing,
// and a swipe back down is them putting it away.
//
// A bar has two jobs in the one place and they conflict: every control on it is pressed, and a press travels
// a little. A rule that calls a little travel a swipe swallows presses; a rule that calls every drag a press
// swallows the swipe. So the rule is a named thing of its own that answers questions about a gesture, and the
// bar reads its answer - the same shape the list's press pair is in [RowTaps], and for the same reason: the
// measure is the part worth checking, and it is worth checking on its own.
//
// Three numbers decide it.
//
//  - [SwipeGate.RISE_NEEDED_DP]: a swipe is a decision, and 24 dp is a decision a thumb makes deliberately.
//    The 8 dp measures the app uses elsewhere (the tap pair, a drag's threshold) are the sizes a press's jitter
//    is measured against, and a rule that opened the big view at 8 dp would open it on every press.
//  - [SwipeGate.SIDE_LIMIT_DP]: a swipe goes up. A drag along the progress strip goes sideways, and a seek
//    that opened the big view would take the strip out from under the finger seeking on it. So a gesture that
//    has wandered more than 32 dp off the line it started on is a drag, and it is not intercepted at all.
//  - [SwipeGate.SLOP_DP]: a press lands and does not travel. A gesture that moved less than the phone's own
//    touch-slop on both axes is a press, and the answer is that nothing was swiped.
package dev.ytmsd.phone

import android.util.TypedValue

/** Which way a finished swipe went. [NONE] is a press, a flick, or a drag that went sideways. */
enum class Swipe { NONE, UP, DOWN }

/**
 * The rule for one gesture on the play controls: [onDown] when the finger lands, [crossed] while it travels
 * (that is what a bar asks when it decides whether to take the gesture away from its own buttons), and [onUp]
 * when it leaves, which is where the answer is given.
 *
 * The answers are in screen pixels, because a touch is in screen pixels; [SwipeGate.forDensity] makes a gate
 * out of the dp measures, the way every other size in this app is made.
 */
class SwipeGate(val riseNeededPx: Int, val sideLimitPx: Int, val slopPx: Int) {

    private var downX = 0f
    private var downY = 0f
    private var holding = false

    /** The finger landed. This is where a new gesture starts being measured. */
    fun onDown(x: Float, y: Float) {
        downX = x
        downY = y
        holding = true
    }

    /** Nothing has landed, so nothing is being measured - a gesture that never landed is not a swipe. */
    val isHolding: Boolean get() = holding

    /**
     * Whether the finger has travelled far enough up or down, and straight enough, that this gesture is a
     * swipe and not a press. A bar asks this while the finger is still down: the answer is what tells it to
     * take the gesture away from the button under the finger, so a swipe that started on the play button is a
     * swipe and not a press on the play button.
     */
    /**
     * Whether the finger has travelled far enough up or down, and straight enough, that this gesture is a
     * swipe and not a press. A bar asks this while the finger is still down: the answer is what tells it to
     * take the gesture away from the button under the finger, so a swipe that started on the play button is a
     * swipe and not a press on the play button.
     *
     * [wanted] is the direction the bar has somewhere to go, and it is not decoration. A bar at the bottom of
     * the player page has a sheet above it and nothing below; a bar standing on the sheet has the player page
     * below it and nothing above. A swipe the way the bar cannot go is answered [Swipe.NONE] by [onUp] anyway,
     * and a bar that takes a gesture it is only going to answer [Swipe.NONE] to is a bar that has eaten the
     * gesture of the widget under the finger: the downward seek on the strip of a bar that is already a sheet,
     * and a dial's drag under a thumb, both vanish into the bar and come back as nothing - which is what a
     * person feels as a swipe that does not do anything. Left where they landed, the same drags do what the
     * widget under the finger does. With [wanted] null the question is only whether the travel is a swipe.
     */
    fun crossed(x: Float, y: Float, wanted: Swipe? = null): Boolean {
        if (!holding) return false
        if (isTap(x, y)) return false
        if (straight(downY - y) < riseNeededPx) return false
        if (straight(x - downX) > sideLimitPx) return false
        return wanted == null || wanted == wayOf(y)
    }

    /** The direction the finger stands in now, measured from where it landed. */
    private fun wayOf(y: Float): Swipe = if (downY - y > 0f) Swipe.UP else Swipe.DOWN

    /**
     * The finger left. One answer per landing: [onUp] spends the gesture, so a lifted finger that is followed
     * by nothing answers [Swipe.NONE] and cannot answer twice.
     */
    fun onUp(x: Float, y: Float): Swipe {
        if (!holding) return Swipe.NONE
        holding = false
        if (isTap(x, y)) return Swipe.NONE
        if (straight(downY - y) < riseNeededPx) return Swipe.NONE
        if (straight(x - downX) > sideLimitPx) return Swipe.NONE
        return if (downY - y > 0f) Swipe.UP else Swipe.DOWN
    }

    /** A press's jitter, on both axes at once. */
    fun isTap(x: Float, y: Float): Boolean =
        straight(downY - y) <= slopPx && straight(x - downX) <= slopPx

    private fun straight(value: Float): Float = if (value < 0f) -value else value

    companion object {

        /** How far up a swipe has to go. A decision, and not a press's jitter. */
        const val RISE_NEEDED_DP = 24

        /** How far off the line it started on a swipe may wander. Past this it is a drag. */
        const val SIDE_LIMIT_DP = 32

        /** The travel that is a press landing and not a finger moving. */
        const val SLOP_DP = 8

        /** The rule a bar of this screen runs. */
        fun forMetrics(metrics: android.util.DisplayMetrics): SwipeGate = SwipeGate(
            riseNeededPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, RISE_NEEDED_DP.toFloat(), metrics)
                .toInt(),
            sideLimitPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, SIDE_LIMIT_DP.toFloat(), metrics)
                .toInt(),
            slopPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, SLOP_DP.toFloat(), metrics).toInt(),
        )
    }
}
