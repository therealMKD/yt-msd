// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
//
// The shapes the app draws its presses in, checked as shapes.
//
// The rule the person set is a short one: a box is drawn, and so rounded, only where there is a background to
// round; the corners are the size a press is read by and not the size that makes a press look modelled in clay;
// and a thing with two sides is drawn as a phone's own settings screens draw it - a body, and a circle the
// body's own height - and not as Android's groove with a knob standing above it.
//
// These are Robolectric checks: the real window, the real framework views, the shapes read out of the drawables
// the window built, with no phone and no emulator. A screenshot shows a shape; a check holds the app to it.
package dev.ytmsd.phone

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhoneStyleTest {

    private fun opened(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().also { it.visible() }.get()

    /** Let the posted work run, which is the only way a Robolectric window is a window. */
    private fun settle() {
        repeat(4) { shadowOf(android.os.Looper.getMainLooper()).runToEndOfTasks() }
    }

    private fun View.tree(): List<View> = if (this is ViewGroup) everyone() else listOf(this)

    private fun ViewGroup.everyone(): List<View> = (0 until childCount).flatMap { getChildAt(it).tree() } + this

    /** dp, in the pixels of the window's own screen - the arithmetic [Rounded] and [ToggleSwitch] draw with. */
    private fun dp(window: MainActivity, dp: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, dp, window.resources.displayMetrics,
    ).toInt()

    /** The box a shape draws at rest: the entry that answers for no state at all. */
    private fun resting(boxes: StateListDrawable): GradientDrawable =
        (0 until boxes.stateCount).firstOrNull { boxes.getStateSet(it).isEmpty() }
            ?.let { boxes.getStateDrawable(it) as GradientDrawable }
            ?: throw AssertionError("the shape has no rest state; it has ${boxes.stateCount}")

    /** The box a shape draws in [state]'s state. */
    private fun inState(boxes: StateListDrawable, state: IntArray): GradientDrawable =
        (0 until boxes.stateCount).firstOrNull { boxes.getStateSet(it).contentEquals(state) }
            ?.let { boxes.getStateDrawable(it) as GradientDrawable }
            ?: throw AssertionError("the shape has no ${state.toList()} state; it has ${boxes.stateCount}")

    /** The colour a box is filled with. A box made with one colour carries it as a list of one. */
    private fun GradientDrawable.ink(): Int = color?.defaultColor ?: Color.TRANSPARENT

    /** The space a glyph press is drawn in, read from under its glyph. */
    private fun ghostOf(press: Button): StateListDrawable {
        val drawn = press.background
        assertTrue("the ${press.contentDescription} press is not drawn as a glyph over a space",
            drawn is LayerDrawable)
        val layers = drawn as LayerDrawable
        assertEquals("the ${press.contentDescription} press does not carry its glyph as a layer",
            2, layers.numberOfLayers)
        assertTrue("the ${press.contentDescription} press does not draw its glyph",
            layers.getDrawable(1) is GlyphDrawable)
        return layers.getDrawable(0) as StateListDrawable
    }

    // -- the box, and where a box is drawn -----------------------------------------------------

    @Test
    fun `a press with a background is drawn in a box, and its corners are a quarter off the last pass`() {
        val activity = opened()
        settle()
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        settle()
        val card = activity.syncPage.tree().filterIsInstance<Button>().first { it.text.toString() == "Force Sync" }
        val corners = dp(activity, Rounded.RADIUS_DP).toFloat()
        assertEquals("the app's corner is not the quarter that was asked off the 7.5 dp pass",
            5.625f, Rounded.RADIUS_DP, 0.01f)
        listOf(
            activity.syncButton to "the header's Sync",
            activity.addChainButton to "the header's Add Chain",
            activity.ytSearchButton to "the YouTube tab's Search",
            card to "a chain card's Force Sync",
        ).forEach { (press, named) ->
            val boxes = press.background as StateListDrawable
            val atRest = resting(boxes)
            assertEquals("$named is not drawn in a box", GradientDrawable.RECTANGLE, atRest.shape)
            assertEquals("$named is not drawn with the app's corner", corners, atRest.cornerRadius, 0.01f)
            assertNotEquals("$named has no background to round", Color.TRANSPARENT, atRest.ink())
            val pressed = inState(boxes, intArrayOf(android.R.attr.state_pressed))
            assertTrue("$named is not drawn darker under a finger",
                Color.red(pressed.ink()) < Color.red(atRest.ink()))
        }
    }

    @Test
    fun `the gear, the glass and the clear X carry their glyph and no box`() {
        val activity = opened()
        settle()
        listOf(
            activity.settingsButton to "the header's gear",
            activity.searchButton to "the tab row's glass",
            activity.searchClear to "the search field's clear X",
        ).forEach { (press, named) ->
            val ghost = ghostOf(press)
            assertEquals("$named is drawn with nothing at rest", Color.TRANSPARENT, resting(ghost).ink())
            assertEquals("$named is not washed when a keyboard stands on it",
                DesktopPalette.HOVER, inState(ghost, intArrayOf(android.R.attr.state_focused)).ink())
            assertEquals("$named is not washed under a finger",
                DesktopPalette.HOVER, inState(ghost, intArrayOf(android.R.attr.state_pressed)).ink())
        }
    }

    // -- the toggle ---------------------------------------------------------------------------

    @Test
    fun `the Settings switches are drawn as a body and a circle the body's own height`() {
        val activity = opened()
        settle()
        activity.settingsButton.performClick()
        settle()
        listOf(
            activity.developerBox to "Developer mode",
            activity.shuffleTabsBox to "Shuffle across tabs",
        ).forEach { (toggle, caption) ->
            assertTrue("$caption is not drawn as the app's own toggle", toggle is ToggleSwitch)
            val shape = toggle as ToggleSwitch
            assertEquals("$caption's circle is not the body's own height",
                shape.bodyHeightPx, shape.circleDiameterPx)
            assertEquals("$caption's body is not the app's width",
                dp(activity, ToggleSwitch.TRACK_WIDTH_DP), shape.bodyWidthPx)
            assertEquals("$caption's body is not the app's height",
                dp(activity, ToggleSwitch.TRACK_HEIGHT_DP), shape.bodyHeightPx)
            assertEquals("$caption's body is not a pill - its corners are not its own half-height",
                dp(activity, ToggleSwitch.TRACK_HEIGHT_DP / 2f), shape.bodyCornerRadiusPx)
            assertEquals("$caption's circle does not travel the width the body has over it",
                shape.bodyWidthPx - shape.circleDiameterPx, shape.travelPx)
            assertTrue("$caption's circle travels outside its body", shape.travelPx > 0)
            // The framework's groove and knob are put away, and the `ON`/`OFF` words it draws inside a body
            // with them: the circle's place is what says which side a switch is on.
            assertNull("$caption still draws the framework's groove", toggle.trackDrawable)
            assertNull("$caption still draws the framework's knob", toggle.thumbDrawable)
            assertFalse("$caption shows the framework's ON and OFF words", toggle.showText)
            // The three colours the body is drawn in, read at the three states it answers for.
            val standing = toggle.isChecked
            toggle.isChecked = false
            assertEquals("$caption's body is not the groove's grey with the setting off",
                DesktopPalette.GROOVE, shape.bodyColour())
            toggle.isChecked = true
            assertEquals("$caption's body is not the app's accent with the setting on",
                DesktopPalette.accent, shape.bodyColour())
            toggle.isChecked = standing
            toggle.isEnabled = false
            assertEquals("$caption's body is not the disabled grey with nothing to switch",
                DesktopPalette.DISABLED, shape.bodyColour())
            toggle.isEnabled = true
            // The 44 dp floor is the row's, and the body rides centred in it, the word on its middle line.
            assertEquals("$caption's row is not the 44 dp floor every press in this app stands on",
                dp(activity, 44f), toggle.layoutParams.height)
            assertEquals("$caption's word does not ride on the body's middle line",
                Gravity.CENTER_VERTICAL, toggle.gravity and Gravity.CENTER_VERTICAL)
        }
    }

    @Test
    fun `a switch drawn this way still answers with the setting it names`() {
        val activity = opened()
        settle()
        activity.settingsButton.performClick()
        settle()
        val toggle = activity.shuffleTabsBox
        val standing = toggle.isChecked
        toggle.performClick()
        settle()
        assertEquals("pressing the switch did not move it", !standing, toggle.isChecked)
        assertEquals("the switch did not ask for the other side of the setting",
            !standing, activity.model.shuffleAcrossTabs.value)
        toggle.performClick()
        settle()
        assertEquals("the switch did not come back", standing, toggle.isChecked)
        assertEquals("the setting did not come back", standing, activity.model.shuffleAcrossTabs.value)
    }
}
