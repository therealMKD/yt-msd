// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The shape every press in the app is drawn with. The desktop rounds its buttons.
package mkd.ytmsd.phone

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.widget.Button
import android.widget.LinearLayout

/**
 * The app's button shape: the desktop's rounded box, drawn from the desktop's own values.
 * The presses with a background - the header's Sync, Cancel Sync and Add Chain, a chain card's
 * presses, the Add Chain page's Scan, Connect and Save, and the YouTube Search - are drawn by [round].
 */
object Rounded {

    /**
     * The corners every press with a background is drawn with, in dp.
     * The desktop's 4 px travel with the box they round: its button is about 28 px tall, so a corner
     * is 14 percent of the box it rounds.
     */
    const val RADIUS_DP = 5.625f

    /** The space above and below a press's caption, in dp. */
    const val CAPTION_PAD_DP = 5f

    /** The height a press with a caption is drawn at, in dp. */
    const val PRESS_HEIGHT_DP = 36f

    /**
     * The space a press keeps from the press beside it, in dp.
     * A `LinearLayout` lays its children edge to edge.
     */
    const val GAP_DP = 6f

    /** The space beside a press's caption, in dp. */
    const val CAPTION_SIDE_PAD_DP = 20f

    /**
     * The presses on the Sync page, as a fraction of the presses everywhere else.
     * A chain's card carries three presses in one row that has to be read at a glance - Force Sync,
     * Pause Sync, Bind Wi-Fi - and the page above them carries two more, Cancel Sync and Add Chain.
     */
    const val SYNC_PRESS_SCALE = 0.75f

    /** A Sync page press's caption, in sp: [TEXT_SP] at [SYNC_PRESS_SCALE]. */
    const val SYNC_TEXT_SP = 12f

    /** The height a Sync page press is drawn at, in dp: [PRESS_HEIGHT_DP] at [SYNC_PRESS_SCALE]. */
    const val SYNC_PRESS_HEIGHT_DP = 27f

    /** The space above and below a Sync page press's caption, in dp: [CAPTION_PAD_DP] at [SYNC_PRESS_SCALE]. */
    const val SYNC_CAPTION_PAD_DP = 3.75f

    /** The space beside a Sync page press's caption, in dp: [CAPTION_SIDE_PAD_DP] at [SYNC_PRESS_SCALE]. */
    const val SYNC_CAPTION_SIDE_PAD_DP = 15f

    /** The caption size every press with a word is drawn at, in sp - the pages' own size, named here. */
    const val TEXT_SP = 16f

    /** A border, in dp, the box a focused press wears. */
    private const val BORDER_DP = 1f

    /** dp, in the pixels of the screen this view is being drawn on. */
    private fun px(context: Context, dp: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, dp, context.resources.displayMetrics,
    ).toInt()

    /**
     * The colour the live theme paints a button's box with.
     * Read out of the theme and not written down here, so the presses keep the colours the window has
     * always had - the dark theme's grey under `Theme_Material_NoActionBar`, and whatever a light
     * rebuild paints - and only their corners are the app's own.
     */
    private fun fillColour(context: Context): Int {
        val value = TypedValue()
        if (!context.theme.resolveAttribute(android.R.attr.colorButtonNormal, value, true)) return FALLBACK
        if (value.resourceId != 0) {
            return runCatching { context.getColor(value.resourceId) }.getOrDefault(FALLBACK)
        }
        return when (value.type) {
            TypedValue.TYPE_INT_COLOR_ARGB8, TypedValue.TYPE_INT_COLOR_RGB8,
            TypedValue.TYPE_INT_COLOR_ARGB4, TypedValue.TYPE_INT_COLOR_RGB4,
            -> value.data
            else -> FALLBACK
        }
    }

    /** The grey the framework's own Material button is painted with, for the day the theme names none. */
    private val FALLBACK: Int = 0xFF5A5A5A.toInt()

    /** A colour with [alpha] of its own, the arithmetic `ColorUtils.setAlphaComponent` does. */
    private fun withAlpha(colour: Int, alpha: Int): Int = (colour and 0x00FFFFFF) or (alpha shl 24)

    /** A colour moved [amount] of the way to black, the arithmetic `ColorUtils.blendARGB` does. */
    private fun darker(colour: Int, amount: Float): Int = withAlpha(
        Color.rgb(
            (Color.red(colour) * (1f - amount)).toInt(),
            (Color.green(colour) * (1f - amount)).toInt(),
            (Color.blue(colour) * (1f - amount)).toInt(),
        ),
        Color.alpha(colour),
    )

    /** A box in the app's shape: filled, and bordered when a border is asked for. */
    private fun box(context: Context, fill: Int, borderDp: Float = 0f, borderColour: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            cornerRadius = px(context, RADIUS_DP).toFloat()
            if (borderDp > 0f) setStroke(px(context, borderDp), borderColour)
        }



    /** The box a press with a caption is drawn in: the theme's fill, rounded, in every state. */
    private fun boxes(context: Context): StateListDrawable {
        val rest = fillColour(context)
        val pressed = darker(rest, 0.30f)
        return StateListDrawable().apply {
            // The order the framework picks them in: the finger first, then a press with nothing to
            // press, then a keyboard focus standing on it, then the box at rest.
            addState(intArrayOf(android.R.attr.state_pressed), box(context, pressed))
            addState(intArrayOf(-android.R.attr.state_enabled), box(context, DesktopPalette.DISABLED))
            addState(intArrayOf(android.R.attr.state_focused), box(context, rest, BORDER_DP, DesktopPalette.accent))
            addState(intArrayOf(), box(context, rest))
        }
    }

    /**
     * The box a press drawn as a glyph is drawn in: no box, and nothing around the glyph.
     * The gear, the magnifying glass and the clear X carry a glyph and no word, and a box is drawn
     * only where there is a background to round.
     */
    private fun ghostBoxes(context: Context): StateListDrawable {
        val wash = DesktopPalette.HOVER
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), box(context, wash))
            addState(intArrayOf(-android.R.attr.state_enabled), box(context, Color.TRANSPARENT))
            addState(intArrayOf(android.R.attr.state_focused), box(context, wash))
            addState(intArrayOf(), box(context, Color.TRANSPARENT))
        }
    }

    /** The glyph, in the space it is pressed in, with no box around it. */
    fun glyphOnly(button: Button, glyph: Glyph, sizePx: Int): Drawable = LayerDrawable(arrayOf(
        ghostBoxes(button.context),
        GlyphDrawable(glyph, DesktopPalette.FOREGROUND, sizePx),
    ))

    /**
     * The press with a caption, in the app's shape: the box, the space its caption is drawn in, and the
     * height the box is drawn at.
     */
    fun round(button: Button) = at(button, PRESS_HEIGHT_DP, CAPTION_PAD_DP, CAPTION_SIDE_PAD_DP)

    /**
     * The press with a caption on the Sync page: the same box, the same corners and the same shape,
     * drawn at [SYNC_PRESS_SCALE] - the height, the space in it, and the space beside the words all a
     * quarter smaller.
     */
    fun roundSync(button: Button) = at(button, SYNC_PRESS_HEIGHT_DP, SYNC_CAPTION_PAD_DP, SYNC_CAPTION_SIDE_PAD_DP)

    /** The one box-drawing both of the above are: the press, its height, and its padding, all in dp. */
    private fun at(button: Button, heightDp: Float, edgeDp: Float, sideDp: Float) {
        button.background = boxes(button.context)
        button.minHeight = px(button.context, heightDp)
        button.includeFontPadding = false
        val edge = px(button.context, edgeDp)
        val side = px(button.context, sideDp)
        button.setPadding(side, edge, side, edge)
    }

    /**
     * The press that is its word and no box: the box is taken away, and with it the elevation the
     * framework animates for a box that is no longer drawn.
     */
    fun boxless(button: Button) {
        button.background = null
        button.stateListAnimator = null
    }

    /** The row or column a press is laid out in, given the space it asks for around its presses. */
    fun spaced(lane: LinearLayout) {
        val gap = px(lane.context, GAP_DP)
        val stacked = lane.orientation == LinearLayout.VERTICAL
        for (index in 1 until lane.childCount) {
            val params = lane.getChildAt(index).layoutParams as? LinearLayout.LayoutParams ?: continue
            if (stacked) params.topMargin += gap else params.marginStart += gap
        }
        lane.requestLayout()
    }
}
