// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The widgets the play bar is built from, each a reading of a desktop rule - or, for the last of them, of a
// phone's need.
//
//   [GlyphButton]     - `QPushButton#playerBtn` / `#playerPlayBtn` / `#stopAfterBtn`: `background-color:
//                       transparent`, no `border:` line at all, `border-radius: 6px` (8 on the play button),
//                       `padding: 0`, the glyph in `fg`, and a field of the accent only when the control is in a
//                       state (`[active="true"]`, `[stop_after_state="once"|"always"]`). An ordinary Android
//                       `Button` cannot do this - its Material background is a painted field in every state -
//                       which is the outline this bar does not have.
//   [BarSlider]       - `QSlider`'s groove, sub-page and handle (`height: 4px`, `16px` round handle, the fill in
//                       the accent) plus the click-to-seek `ClickableSlider` puts on the progress bar: a press
//                       puts the value where the pointer landed, before any drag.
//   [SquareImageView] - the desktop's `QLabel#albumCover`, which is a square: `setPixmap` of a square cover into
//                       a square label. The phone's sheet gives a picture whatever room the window has left, and
//                       the room left is a tall one - so this widget is the one that keeps the picture square.
package mkd.ytmsd.phone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView

/** A play-bar button: a glyph, no outline, a colour when it is in a state. */
@SuppressLint("ViewConstructor")
class GlyphButton(
    context: Context,
    /** The shape it paints. The play button's value moves: play, pause, replay. */
    var glyph: Glyph,
    /** The desktop's own tooltip for the control - also what the phone's accessibility reads out. */
    val tooltip: String,
    private val glyphSizePx: Int,
    private val radiusPx: Int,
    /** The desktop's `padding: 0 0 6px 0` on the square, which lifts its glyph off the bottom of its box. */
    private val bottomPaddingPx: Int = 0,
    /** The field the control wears when it is in a state - the accent, or the square's amber and red. */
    var fieldColour: () -> Int = { DesktopPalette.accent },
) : View(context) {

    /** The accent field behind the glyph - the desktop's `[active="true"]`. */
    var active = false
        set(value) {
            field = value
            invalidate()
        }

    /** The colour the glyph wears at rest: `color: {fg}`, except the square, whose rule says `secondary_fg`. */
    var atRestColour: Int = DesktopPalette.FOREGROUND
        set(value) {
            field = value
            invalidate()
        }

    /**
     * The colour the glyph wears on a field. `[active="true"]` and `[stop_after_state="once"]` say
     * `color: {accent_fg}`; `[stop_after_state="always"]` says `color: white`, on a red that is not an accent
     * and does not go through the accent's brightness rule.
     */
    var fieldForeground: Int = DesktopPalette.accentForeground
        set(value) {
            field = value
            invalidate()
        }

    /**
     * How large the ink is drawn, as a fraction of the size the widget was built at.
     *
     * A bar's button is two sizes: the box, which the bar lays out in dp, and the glyph inside it, which this
     * widget draws at the ink size it was constructed with. The now-playing form needs the same controls drawn
     * larger, in boxes that are larger too (see [Playbar.expanded]) - and a widget that cannot be told how big
     * to draw its ink is a widget whose enlarged box is a wide field around an unchanged glyph.
     *
     * 1f is the size the widget was built at. The collapsed bar never touches this, so its glyphs are the
     * desktop's sizes with the phone's quarter added, exactly as they were.
     */
    var fraction: Float = 1f
        set(value) {
            field = value
            invalidate()
        }

    /**
     * The size the glyph is drawn at, in pixels: the ink this widget was built with, at the [fraction] it is
     * asked to draw it. The field the button paints fills its box, so the room a control leaves between its
     * glyph and the edge of that field - how tightly the field sits on the glyph, which is what a person reads
     * as the size of the button - is only knowable from here.
     */
    fun inkPx(): Float = glyphSizePx * fraction

    private var pressed = false

    init {
        isClickable = true
        isFocusable = true
        tooltipText = tooltip
        contentDescription = tooltip
    }

    /** A bar with nothing on it is a bar with greyed glyphs - `QPushButton:disabled`, `#555555`. */
    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        invalidate()
    }

    /** The glyph's colour: the field's own `color:` on a field, the button's resting `color:` on nothing. */
    fun glyphColour(): Int = if (active) fieldForeground else atRestColour

    override fun onDraw(canvas: Canvas) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val box = RectF(0f, 0f, width.toFloat(), height.toFloat())
        // The field's corners are drawn at the same fraction as the ink, so a button drawn twice as large is a
        // button drawn twice as large and not a button with a glyph enlarged inside its original field.
        val corner = radiusPx * fraction
        if (active) {
            paint.color = fieldColour()
            canvas.drawRoundRect(box, corner, corner, paint)
        } else if (pressed) {
            paint.color = DesktopPalette.HOVER
            canvas.drawRoundRect(box, corner, corner, paint)
        }
        val size = inkPx()
        val left = (width - size) / 2f
        val top = (height - bottomPaddingPx - size) / 2f
        canvas.save()
        canvas.translate(left, top)
        Glyph.draw(canvas, glyph, if (isEnabled) glyphColour() else DesktopPalette.DISABLED, size)
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pressed = true; invalidate() }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { pressed = false; invalidate() }
        }
        return super.onTouchEvent(event)
    }
}


/**
 * A groove, a fill, and a round handle: the desktop's slider, painted.
 *
 * [seekable] is the `ClickableSlider` half. A seek bar takes its value from where the pointer lands - press,
 * not only drag - because a person aiming at a point in a file wants that point, and a bar that moves only
 * while a finger is dragged along it ignores the press that already named it.
 */
@SuppressLint("ViewConstructor")
class BarSlider(
    context: Context,
    var maximum: Int = 10000,
    val seekable: Boolean = true,
    /**
     * The slider's ink: the groove's thickness and the handle's diameter, both in pixels.
     *
     * Settable, because the same dial is drawn at two sizes - the size a 411 dp bar's popup has, and the size a
     * sheet a person works at arm's length has. The ink is the size of the thing, so a form that is bigger has
     * to be able to say so about the groove and the handle and not only about the box they are laid out in.
     */
    var grooveHeightPx: Int,
    var handlePx: Int,
    private val fillColour: () -> Int = { DesktopPalette.accent },
) : View(context) {

    /** Where the slider stands, 0 to [maximum]. */
    var value: Int = 0
        set(v) {
            field = v.coerceIn(0, maximum)
            invalidate()
        }

    /** What a press or a drag asks for: a place in a file on the progress bar, a volume on the dial. */
    var onValueChanged: ((Int) -> Unit)? = null

    /** A scrub that began, and one that let go. A file is not seeked on every move of a finger. */
    var onScrubStart: (() -> Unit)? = null
    var onScrubFinish: ((Int) -> Unit)? = null

    init { isClickable = true }

    /**
     * A slider is a groove and a handle, and it is exactly as tall as its handle wants to be.
     *
     * A custom view measured WRAP_CONTENT takes the height the parent offers (Android's `getDefaultSize`),
     * which on a phone means the whole row: the bar's volume dial filled the window's bottom third on the
     * first run for exactly that reason. The desktop's bar does not have that problem - a `QSlider` knows its
     * own height - so this widget is told its height is the handle's, and a bar that names a height gets it.
     */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolveSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(handlePx, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val pad = handlePx / 2f
        val groove = RectF(pad, (height - grooveHeightPx) / 2f, width - pad, (height + grooveHeightPx) / 2f)
        paint.color = DesktopPalette.GROOVE
        canvas.drawRoundRect(groove, grooveHeightPx / 2f, grooveHeightPx / 2f, paint)
        val fraction = if (maximum == 0) 0f else value.toFloat() / maximum
        paint.color = fillColour()
        if (fraction > 0f) {
            val filled = RectF(groove.left, groove.top, groove.left + groove.width() * fraction, groove.bottom)
            canvas.drawRoundRect(filled, grooveHeightPx / 2f, grooveHeightPx / 2f, paint)
        }
        canvas.drawCircle(groove.left + groove.width() * fraction, height / 2f, handlePx / 2f, paint)
    }

    /** The value a press at [x] means, the way `QStyle.sliderValueFromPosition` reads a slider. */
    fun valueAt(x: Float): Int {
        val pad = handlePx / 2f
        val track = (width - handlePx).coerceAtLeast(1)
        return ((x - pad).coerceIn(0f, track.toFloat()) / track * maximum).toInt()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!seekable || maximum == 0) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onScrubStart?.invoke()
                value = valueAt(event.x)
                onValueChanged?.invoke(value)
            }
            MotionEvent.ACTION_MOVE -> {
                value = valueAt(event.x)
                onValueChanged?.invoke(value)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> onScrubFinish?.invoke(value)
        }
        return true
    }
}

/**
 * An `ImageView` that is a square: of the two edges it is offered it takes the shorter, and uses it for both.
 *
 * An album cover is a square, and the desktop draws it as one - `QLabel#albumCover` is a square label with a
 * square pixmap in it. The phone's now-playing sheet cannot promise a square to a picture: the sheet gives the
 * cover pane whatever height the window has left after the readouts, the controls and the strip have been paid,
 * and on a phone standing up that is a tall rectangle - some 411 dp wide and some 700 dp tall.
 *
 * An ordinary `ImageView` filling that rectangle with `CENTER_CROP` scales the square up until it covers the
 * tall box, and the box's own edges then take the left and right of the cover away: a person sees the middle
 * third of the artwork blown up to the height of the window, which is what they called zooming. So the view
 * keeps itself square, the pane puts it in the middle of the room it is given, and every pixel of the artwork
 * is on the screen - the whole cover, at the largest square the window can pay for.
 */
class SquareImageView(context: Context) : ImageView(context) {

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val offered = minOf(
            MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec),
        )
        if (offered <= 0) {
            // Nothing was offered: nothing to square, and a view with no side draws nothing either way.
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val side = MeasureSpec.makeMeasureSpec(offered, MeasureSpec.EXACTLY)
        super.onMeasure(side, side)
    }
}

