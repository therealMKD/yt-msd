// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
//
// The shape every press in the app is drawn with.
//
// The desktop rounds its buttons. `QPushButton { ... border-radius: 4px }` (`ui/stylesheet.py:114-119`) is a
// box about 28 px tall with 4 px of corner on it, and the presses that carry a glyph and not a word - the gear,
// the magnifying glass - are `OutlinedButton`s: a transparent fill, a 1 px border, the same 4 px of corner. The
// phone's `Widget.Material.Button` is the same box with corners the framework rounds by 2 dp, which reads as a
// rectangle to an eye looking for the press it is about to make; and the phone's glyph presses had the
// framework's grey box taken away altogether, so they were shapes floating on the page with no box at all.
//
// The shape is drawn here, for every press in the app. Only the box and its corners are invented. The fill is
// the colour the live theme paints a button with, read out of `colorButtonNormal`, so no press changes colour
// because it changed shape; the captions, their sizes, their tooltips, their `contentDescription`s and their
// 44 dp touch floors are the pages' own and untouched.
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

/**
 * The app's button shape: the desktop's rounded box, drawn from the desktop's own values.
 *
 * Used by every press the app builds - the header's Sync and Cancel Sync, the gear, the magnifying glass, the
 * clear X, Add Chain, Save, Connect, Scan, the YouTube Search, and the four presses on a chain's card.
 */
object Rounded {

    /**
     * The corners every press is drawn with, in dp.
     *
     * The desktop's 4 px travel with the box they round: its button is about 28 px tall, and the phone's
     * shortest legal press is 44 dp, so the round a person sees on a desktop is 10 dp on a phone.
     *
     * The bar's presses and the tabs keep their own smaller radii - 4 dp and 8 dp on the 34 dp and 40 dp boxes
     * they are - because they are painted as the bar and the tab strip, in the desktop's own shapes, and they
     * were rounded before this file existed.
     */
    const val RADIUS_DP = 10

    /** A border, in dp, the desktop's outlined box has. */
    private const val BORDER_DP = 1

    /** dp, in the pixels of the screen this view is being drawn on. */
    private fun px(context: Context, dp: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, dp.toFloat(), context.resources.displayMetrics,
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
    private fun box(context: Context, fill: Int, borderDp: Int = 0, borderColour: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            cornerRadius = px(context, RADIUS_DP).toFloat()
            if (borderDp > 0) setStroke(px(context, borderDp), borderColour)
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
     * The box a press drawn as a glyph is drawn in: the desktop's outlined box.
     *
     * `ui/stylesheet.py` gives the bar's glyph presses a transparent fill and a 1 px border, and takes the fill
     * away from the box entirely; the phone's glyph presses had the framework's grey box cleared for the same
     * reason, and a border is what is left when the box a person asked to have taken away is taken away. The
     * finger puts a wash of the page's own foreground into the box - the desktop's `btn_hover` is the same wash
     * - and the border stays in every state.
     */
    private fun outlinedBoxes(context: Context): StateListDrawable {
        val border = withAlpha(DesktopPalette.FOREGROUND, 150)
        val wash = withAlpha(DesktopPalette.FOREGROUND, 38)
        val faint = withAlpha(DesktopPalette.FOREGROUND, 60)
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), box(context, wash, BORDER_DP, border))
            addState(intArrayOf(-android.R.attr.state_enabled), box(context, Color.TRANSPARENT, BORDER_DP, faint))
            addState(intArrayOf(android.R.attr.state_focused), box(context, Color.TRANSPARENT, 2, DesktopPalette.accent))
            addState(intArrayOf(), box(context, Color.TRANSPARENT, BORDER_DP, border))
        }
    }

    /**
     * The rounded box under a glyph press, with the glyph centred in it.
     *
     * The glyph rides in the button's *background*, and not as a compound drawable: a compound drawable with no
     * caption beside it draws in the box's upper band, which is why the magnifying glass was painted as a
     * background in the first place - measured on the emulator, the glass rose above the tab captions it shares
     * its row with. A [LayerDrawable] keeps that, with the box underneath the glyph.
     */
    fun glyphChip(button: Button, glyph: Glyph, sizePx: Int): Drawable = LayerDrawable(arrayOf(
        outlinedBoxes(button.context),
        GlyphDrawable(glyph, DesktopPalette.FOREGROUND, sizePx),
    ))

    /** The press with a caption, in the app's shape. */
    fun round(button: Button) {
        button.background = boxes(button.context)
    }
}
