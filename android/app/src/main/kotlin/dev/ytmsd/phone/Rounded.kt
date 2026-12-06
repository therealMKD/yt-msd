// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
//
// The shape every press in the app is drawn with.
//
// The desktop rounds its buttons. `QPushButton { ... border-radius: 4px }` (`ui/stylesheet.py:114-119`) is a
// box about 28 px tall with 4 px of corner on it - 14 percent of the box it rounds. The phone's shortest legal
// press is 44 dp, and 14 percent of it is 6 dp.
//
// A box is drawn, and so rounded, only where there is a background to round. The presses that carry a glyph and
// not a word - the gear, the magnifying glass, the clear X - have no box at all, as they had none before this
// file existed. The phone's `Widget.Material.Button` reads as a rectangle to an eye looking for the press it is
// about to make, because the framework rounds it by 2 dp.
//
// The shape is drawn here, for every press in the app. Only the box, its corners, the space its caption is
// drawn in, the height the box is drawn at, and the space a press keeps from the press beside it are
// invented. The fill is the colour the live theme paints a button with, read out of `colorButtonNormal`, so
// no press changes colour because it changed shape; the captions, their sizes, their tooltips, their
// `contentDescription`s and their glyph sizes are the pages' own and untouched.
//
// The states the theme's own selector drew are all drawn: the box at rest, the box under a finger, a box a
// keyboard focus is standing on, and a disabled box. The shape is a `StateListDrawable` of `GradientDrawable`s,
// which is the one way a rounded box keeps working as a press: the framework selects the state, the corners are
// in every one of them, and the outline the elevation shadow is cut from is the rounded box, so the shadow
// rounds with it.
package dev.ytmsd.phone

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
 *
 * The presses with a background - the header's Sync, Cancel Sync and Add Chain, a chain card's presses, the
 * Add Chain page's Scan, Connect and Save, and the YouTube Search - are drawn by [round]. The presses that are
 * a glyph and no word - the gear, the magnifying glass, the clear X - are drawn by [glyphOnly]: the glyph, the
 * space it is pressed in, and no box around it.
 */
object Rounded {

    /**
     * The corners every press with a background is drawn with, in dp.
     *
     * The desktop's 4 px travel with the box they round: its button is about 28 px tall, so a corner is 14
     * percent of the box it rounds. The first pass here scaled the 4 px up by the box's height - the phone's
     * 44 dp floor - and drew 10 dp, which is 23 percent of a 44 dp press and reads on a phone as a press
     * modelled in clay. A quarter off that was 7.5 dp. A quarter off 7.5 is 5.625 dp: 12.8 percent of a
     * 44 dp press, a shade under the desktop's own 14 percent, which is the proportion this file was written
     * to keep.
     *
     * The bar's presses and the tabs keep their own smaller radii - 4 dp and 8 dp on the 34 dp and 40 dp boxes
     * they are - because they are painted as the bar and the tab strip, in the desktop's own shapes, and they
     * were rounded before this file existed.
     *
     * The box these corners ride on is now [PRESS_HEIGHT_DP] dp tall, which puts the same corner at 15.6
     * percent of it - a shade over the desktop's 14 percent, and closer to it than the 44 dp box this file
     * first drew on was.
     */
    const val RADIUS_DP = 5.625f

    /**
     * The space above and below a press's caption, in dp.
     *
     * The framework's `Widget.Material.Button` paints a press with 10 dp above and below its words - measured
     * on this app's own window, where the header's Sync press reads `paddingTop` 10 and `paddingBottom` 10 -
     * and a 16 sp caption in that space is what the person read as a fat press. The ask was a tenth of that
     * space; 5 dp is a tenth rounded to the dp the rest of the app is drawn in, and it is the same 5 dp the
     * bar's presses keep around their glyphs.
     */
    const val CAPTION_PAD_DP = 5f

    /**
     * The height a press with a caption is drawn at, in dp.
     *
     * The padding alone changes nothing: the framework's own `minHeight` is 48 dp, so a press whose padding
     * shrinks is measured by its minimum and not by its words, and the box stays 48 dp tall - measured here,
     * a 16 sp caption in 5 dp of padding comes to 31 dp, inside a 48 dp box. The height is therefore named
     * here as 36 dp: below the phone's 44 dp accessibility floor, which is the person's call, and the size
     * the bar's own presses read at on this screen.
     *
     * `includeFontPadding` is taken off the captioned presses for the same reason - the framework adds the
     * font's own leading above and below the glyphs on top of any padding, and a box that has its height
     * named has to be drawn without it.
     */
    const val PRESS_HEIGHT_DP = 36f

    /**
     * The space a press keeps from the press beside it, in dp.
     *
     * A `LinearLayout` lays its children edge to edge. Measured on this app's window, a chain card's Force
     * Sync press ended at x=88 and its Pause Sync press began at x=88 - the boxes touch, and the pair reads
     * as one wide press. The person asked for 6 dp between the presses; with the padding around the captions
     * taken down, that is the space that says where one press ends and the next begins.
     */
    const val GAP_DP = 6f

    /**
     * The space beside a press's caption, in dp.
     *
     * [round] used to keep whatever the framework's `Widget.Material.Button` puts beside a caption, and the
     * person read the sync page's presses - Force Sync, Pause Sync, Bind Wi-Fi, Add Chain, Cancel Sync - as
     * letters with almost nothing on either side of them. It is now named here: 20 dp, which is the width of
     * a thumb's edge, and which keeps a card's three presses on one screen (measured at 16 sp: Force Sync,
     * Pause Sync and Bind Wi-Fi with 20 dp beside each and [GAP_DP] between them come to about 400 dp,
     * inside a Pixel 6a's 411 dp, so the row still reads as one row and does not have to be scrolled to be
     * read - which is the row this was asked for).
     *
     * A press that is a glyph and no word takes its own [android.view.View.setPadding] off - the gear, the
     * magnifying glass - and a glyph has no letters to crowd, so nothing here is asked of it.
     */
    const val CAPTION_SIDE_PAD_DP = 20f

    /**
     * The presses on the Sync page, as a fraction of the presses everywhere else.
     *
     * A chain's card carries three presses in one row that has to be read at a glance - Force Sync, Pause
     * Sync, Bind Wi-Fi - and the page above them carries two more, Cancel Sync and Add Chain. The person who
     * uses the phone asked for that page's presses to be a quarter smaller, so a card's row is one row read
     * without hunting across it and the screen holds more than two chains.
     *
     * It is one number, and everything a small press is drawn from is that number times the app's own: the
     * caption [SYNC_TEXT_SP], the height [SYNC_PRESS_HEIGHT_DP], the space above and below the words
     * [SYNC_CAPTION_PAD_DP], and the space beside them [SYNC_CAPTION_SIDE_PAD_DP]. Nothing else in the app
     * takes it - the player's bar, the tabs, the Settings page's Save and the Add Chain page's Scan and
     * Connect are still drawn at the size they have always been drawn.
     */
    const val SYNC_PRESS_SCALE = 0.75f

    /** A Sync page press's caption, in sp: [TEXT_SP] at [SYNC_PRESS_SCALE]. */
    const val SYNC_TEXT_SP = 12f

    /** The height a Sync page press is drawn at, in dp: [PRESS_HEIGHT_DP] at [SYNC_PRESS_SCALE]. */
    const val SYNC_PRESS_HEIGHT_DP = 27f

    /** The space above and below a Sync page press's caption, in dp: [CAPTION_PAD_DP] at [SYNC_PRESS_SCALE]. */
    const val SYNC_CAPTION_PAD_DP = 3.75f

    /**
     * The space beside a Sync page press's caption, in dp: [CAPTION_SIDE_PAD_DP] at [SYNC_PRESS_SCALE].
     *
     * The room beside the words goes down with everything else, and a card's row of three presses is the reason
     * it can: at [SYNC_TEXT_SP] with 15 dp beside each caption and two [GAP_DP] between the presses, the row
     * that used to run to the edge of the screen is a row a phone reads without scrolling it.
     */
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
     *
     * Read out of the theme and not written down here, so the presses keep the colours the window has always
     * had - the dark theme's grey under `Theme_Material_NoActionBar`, and whatever a light rebuild paints -
     * and only their corners are the app's own. A theme answers the attribute with a colour of its own, with
     * the id of one, or with a reference to another attribute; the id is read out of the resources it lives
     * in, and anything the arithmetic below cannot read comes back as the framework's own grey.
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
            // The order the framework picks them in: the finger first, then a press with nothing to press,
            // then a keyboard focus standing on it, then the box at rest.
            addState(intArrayOf(android.R.attr.state_pressed), box(context, pressed))
            addState(intArrayOf(-android.R.attr.state_enabled), box(context, DesktopPalette.DISABLED))
            addState(intArrayOf(android.R.attr.state_focused), box(context, rest, BORDER_DP, DesktopPalette.accent))
            addState(intArrayOf(), box(context, rest))
        }
    }

    /**
     * The box a press drawn as a glyph is drawn in: no box, and nothing around the glyph.
     *
     * The gear, the magnifying glass and the clear X carry a glyph and no word, and a box is drawn only where
     * there is a background to round. There is none to round here, so the box is transparent in every state and
     * carries no border in any of them - the shape the phone had before this file existed, the framework's grey
     * box taken away. The finger puts a wash of the desktop's `btn_hover` in the space, which is the one answer
     * a press with no box has that says where it is standing, and the keyboard focus asks for the same wash.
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

    /**
     * The glyph, in the space it is pressed in, with no box around it.
     *
     * The glyph rides in the button's *background*, and not as a compound drawable: a compound drawable with no
     * caption beside it draws in the box's upper band, which is why the magnifying glass was painted as a
     * background in the first place - measured on the emulator, the glass rose above the tab captions it shares
     * its row with. A [LayerDrawable] keeps that, with the transparent press space underneath the glyph.
     */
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
     * The press with a caption on the Sync page: the same box, the same corners and the same shape, drawn at
     * [SYNC_PRESS_SCALE] - the height, the space in it, and the space beside the words all a quarter smaller.
     *
     * The caption's own size is the page's to set, and the page sets it to [SYNC_TEXT_SP]; a box drawn this
     * small around a caption left at [TEXT_SP] would be a box with the words hanging off its sides, which is
     * the one way this pair of functions can be used wrongly.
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
     * The press that is its word and no box: the box is taken away, and with it the elevation the framework
     * animates for a box that is no longer drawn.
     *
     * [round] is what every press in this app is given as it is made, so a press that is asked to lose its box
     * loses it after that and keeps everything else - the caption, the space it is drawn in, the height it is
     * drawn at, the touch box, the `contentDescription`, the press. A box is drawn where there is a background
     * to round, and this press has none.
     */
    fun boxless(button: Button) {
        button.background = null
        button.stateListAnimator = null
    }

    /**
     * The row or column a press is laid out in, given the space it asks for around its presses.
     *
     * The space is given as a margin on every child after the lane's first, which is the only way a
     * `LinearLayout` will keep it: the framework has no spacing on a `LinearLayout` - `setHorizontalSpacing`
     * belongs to `TableLayout` and `GridLayout`, not here - and a margin on a press is thrown away by a page
     * that adds it with the layout parameters it names. The margin is therefore put on the children from the
     * lane, once, after the last of them is in, so the lane's first child keeps the lane's own edge and
     * nothing is added after its last.
     */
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
