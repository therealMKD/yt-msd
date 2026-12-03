// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
//
// The app's one toggle, drawn as a phone's own settings screens draw a thing with two sides.
//
// The framework's `Switch` is a groove with a knob standing above it: the knob is taller than the groove, the
// groove is thin, and both are painted with the theme's accent - which is the shape that makes a screen of
// Android switches read as Android's, and the look the person asked to be away from. The shape asked for is the
// one every phone's own settings page uses: a body, and a circle the body's own height, the circle standing at
// one end of the body and at the other end when the thing is on, the body the app's accent when it is and the
// groove's grey when it is not.
//
// The framework cannot be asked for that shape. Putting a knob *inside* its body is the setting
// `setThumbTrack`, and `setThumbTrack`, `setThumb` and `setTrack` are not in the public API - `javap` on
// `android-36`'s `android.jar` answers `setThumbDrawable`, `setTrackDrawable` and `setSplitTrack`, and no
// thumb-track - and with only the public API a knob is drawn travelling the whole width of a groove and ending
// outside it. So the shape is drawn here, on the framework's own widget: [ToggleSwitch] is a `Switch`, it keeps
// its label, its press, its checked state, its `Switch` accessibility class and the watcher that puts a tick
// where the model ended up, it draws no framework groove and no framework knob (both are put away, which is
// public API), and it draws the body and the circle named below in their place.
package dev.ytmsd.phone

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.TypedValue
import android.view.Gravity
import android.view.animation.DecelerateInterpolator
import android.widget.Switch
import kotlin.math.abs

/**
 * The app's toggle: a body, and a circle the body's own height.
 *
 * Built the way the app's bar and tab strip are built - a framework view, painted from [DesktopPalette], with
 * nothing new asked of the platform and nothing new added to the window beside this one class.
 */
class ToggleSwitch(context: Context) : Switch(context) {

    companion object {
        /** The body's width, in dp. */
        const val TRACK_WIDTH_DP = 51f

        /**
         * The body's height, in dp - and the circle's diameter, which is the same number.
         *
         * The circle is the body's size and not a size of its own: it fills the body from its top edge to its
         * bottom edge, which is the thing that says a toggle is drawn and not themed. The framework's knob is
         * taller than its groove; this pair has no taller and no shorter.
         */
        const val TRACK_HEIGHT_DP = 27f

        /** The gap between the word that names the setting and the body it names, in dp. */
        const val LABEL_GAP_DP = 12f

        /** The time a switch's shape takes to move from one side to the other, in ms. */
        const val SLIDE_MS = 150L
    }

    /** dp, in the pixels of the screen this view is being drawn on. */
    private fun px(dp: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, dp, context.resources.displayMetrics,
    ).toInt()

    /** The body's width - the width a check reads the shape at. */
    val bodyWidthPx: Int = px(TRACK_WIDTH_DP)

    /** The body's height - the height a check reads the shape at. */
    val bodyHeightPx: Int = px(TRACK_HEIGHT_DP)

    /** The circle's diameter: the body's height, by the rule written above. */
    val circleDiameterPx: Int = bodyHeightPx

    /** The body's corners: the body's own half-height, so its ends are round. */
    val bodyCornerRadiusPx: Int = px(TRACK_HEIGHT_DP / 2f)

    /** How far the circle travels: the body's width over the circle, which is the whole of a toggle's travel. */
    val travelPx: Int = bodyWidthPx - circleDiameterPx

    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    /** Where the circle is standing: 0 at the body's off end, 1 at its on end. */
    private var progress = 0f

    /**
     * The colour the body is drawn in: the app's accent with the setting on, the groove's grey with it off,
     * and the desktop's disabled grey with nothing to switch.
     *
     * The accent is the app's accent - the colour the bar, the tabs and the volume dial are painted with - and
     * not the theme's, so a switch that is on is the same colour as the thing it has just switched on.
     */
    fun bodyColour(): Int = when {
        !isEnabled -> DesktopPalette.DISABLED
        isChecked -> DesktopPalette.accent
        else -> DesktopPalette.GROOVE
    }

    init {
        // The framework's own shape is put away: no groove, no knob, and no `ON`/`OFF` word inside a body that
        // is drawn here. The press, the checked state, the watcher and the accessibility class stay the
        // framework's, so a switch drawn this way is pressed, read and answered exactly as the framework's is.
        setTrackDrawable(null)
        setThumbDrawable(null)
        showText = false
        textOn = ""
        textOff = ""
        switchPadding = 0
        thumbTextPadding = 0
        // The body's height is the shape's. The switch is not a press with a caption and is not drawn at the
        // 36 dp those are ([Rounded.PRESS_HEIGHT_DP]); the 44 dp it rides in is the row the page gives it, and
        // the body is centred in that row.
        minHeight = bodyHeightPx
        // A `TextView` puts its text at the top of the space it is given; the word naming the setting rides on
        // the body's middle line instead.
        gravity = Gravity.CENTER_VERTICAL
    }

    /** The text's own padding, plus the body and the gap beside it: the room the label is measured in. */
    override fun getCompoundPaddingRight(): Int =
        super.getCompoundPaddingRight() + bodyWidthPx + px(LABEL_GAP_DP)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // The label is measured with the room the body takes, which [getCompoundPaddingRight] adds; the height
        // is asked for on its own - the body's height, the view's minimum, or the word, whichever is tallest.
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        setMeasuredDimension(
            measuredWidth,
            resolveSize(maxOf(measuredHeight, bodyHeightPx, getSuggestedMinimumHeight()), heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val right = (width - paddingRight).toFloat()
        val left = right - bodyWidthPx
        val top = paddingTop + ((height - paddingTop - paddingBottom - bodyHeightPx) / 2f)
        bodyPaint.color = bodyColour()
        canvas.drawRoundRect(left, top, right, top + bodyHeightPx,
            bodyCornerRadiusPx.toFloat(), bodyCornerRadiusPx.toFloat(), bodyPaint)
        val edge = left + travelPx * progress
        canvas.drawOval(edge, top, edge + circleDiameterPx, top + circleDiameterPx, circlePaint)
        // The word the switch carries for the setting, drawn by the framework.
        super.onDraw(canvas)
    }

    override fun setChecked(checked: Boolean) {
        if (checked == isChecked) return
        super.setChecked(checked)
        slideTo(checked)
    }

    /** Move the circle to the side [checked] names, the way a toggle's circle is moved. */
    private fun slideTo(checked: Boolean) {
        val from = progress
        val to = if (checked) 1f else 0f
        if (from == to) return
        // A switch built already in the state it is drawn in - the state read from the setting when the page
        // is made - is drawn standing there. The circle is only moved by a press, which is the only time the
        // move is worth seeing.
        if (!isAttachedToWindow) {
            progress = to
            invalidate()
            return
        }
        ValueAnimator.ofFloat(from, to).apply {
            duration = SLIDE_MS * abs(to - from).toLong()
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }
}
