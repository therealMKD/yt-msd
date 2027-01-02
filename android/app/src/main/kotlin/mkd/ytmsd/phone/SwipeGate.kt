// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The rule that says a swipe on the play controls is the person asking for the big view of what is
// playing, and a swipe back down is them putting it away.
package mkd.ytmsd.phone

import android.util.TypedValue

/** Which way a finished swipe went. [NONE] is a press, a flick, or a drag that went sideways. */
enum class Swipe { NONE, UP, DOWN }

/**
 * The rule for one gesture on the play controls: [onDown] when the finger lands, [crossed] while it
 * travels (that is what a bar asks when it decides whether to take the gesture away from its own
 * buttons), and [onUp] when it leaves, which is where the answer is given.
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
     * Whether the finger has travelled far enough up or down, and straight enough, that this gesture is
     * a swipe and not a press.
     */
    /**
     * Whether the finger has travelled far enough up or down, and straight enough, that this gesture
     * is a swipe and not a press.
     * [wanted] is the direction the bar has somewhere to go, and it is not decoration.
     */
    fun crossed(x: Float, y: Float, wanted: Swipe? = null): Boolean {
        if (!holding) return false
        if (isTap(x, y)) return false
        if (straight(downY - y) < riseNeededPx) return false
        if (wanderedOff(x, y)) return false
        return wanted == null || wanted == wayOf(y)
    }

    /** The direction the finger stands in now, measured from where it landed. */
    private fun wayOf(y: Float): Swipe = if (downY - y > 0f) Swipe.UP else Swipe.DOWN

    /**
     * The finger left.
     * One answer per landing: [onUp] spends the gesture, so a lifted finger that is followed by
     * nothing answers [Swipe.NONE] and cannot answer twice.
     */
    fun onUp(x: Float, y: Float): Swipe {
        if (!holding) return Swipe.NONE
        holding = false
        if (isTap(x, y)) return Swipe.NONE
        if (straight(downY - y) < riseNeededPx) return Swipe.NONE
        if (wanderedOff(x, y)) return Swipe.NONE
        return if (downY - y > 0f) Swipe.UP else Swipe.DOWN
    }

    /** A press's jitter, on both axes at once. */
    fun isTap(x: Float, y: Float): Boolean =
        straight(downY - y) <= slopPx && straight(x - downX) <= slopPx

    /**
     * Whether the finger has gone too far off the line it started on for this to be a swipe.
     * [sideLimitPx] is the room a gesture is forgiven for nothing: a press lands crooked, a thumb
     * arrives at an angle, and a short swipe is mostly slop.
     */
    private fun wanderedOff(x: Float, y: Float): Boolean =
        straight(x - downX) > maxOf(sideLimitPx.toFloat(), straight(downY - y))

    private fun straight(value: Float): Float = if (value < 0f) -value else value

    companion object {

        /** How far up a swipe has to go. A decision, and not a press's jitter. */
        const val RISE_NEEDED_DP = 24

        /**
         * The room a gesture is forgiven for wandering off the line it started on, whatever it does: a
         * press lands crooked and a short swipe is all slop.
         * A longer swipe is forgiven its own fall on top of this, because a thumb crosses a window in
         * an arc - see [wanderedOff].
         */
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
