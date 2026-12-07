// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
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
package mkd.ytmsd.phone

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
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
            activity.carPlayBox to "Play when the car connects",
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

    // -- the height of a press, the space in it, and the space between the presses --------------

    /** The press with [caption] written on it, found in [page]. */
    private fun buttonIn(page: View, caption: String): Button =
        page.tree().filterIsInstance<Button>().first { it.text.toString() == caption }

    /** The card the app built for the chain that [addChainForTest] named - newest first, so the first card. */
    private fun cardOf(activity: MainActivity): LinearLayout =
        activity.chainCards.getChildAt(0) as LinearLayout

    @Test
    fun `a press with a caption in it is drawn at the app's press height, in the app's space`() {
        // The person who uses the phone said the presses with words in them were too fat, and asked for the
        // space above and below the words to be a tenth of what it was. It measured 10 dp on this app's own
        // window - the framework's own inset for a button's words - so the ask is 5 dp ([Rounded.CAPTION_PAD_DP]).
        //
        // Taking the padding down alone did nothing, measured here: a press is as tall as the framework's own
        // minimum, 48 dp, whatever its words and padding come to. So the height a captioned press is drawn at
        // is named too ([Rounded.PRESS_HEIGHT_DP], 36 dp) and the font's own leading is taken off the words.
        // The ask was a tenth of the band a person sees, and the band is now 36 dp.
        val activity = opened()
        settle()
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        settle()
        val card = cardOf(activity)
        val edge = dp(activity, Rounded.CAPTION_PAD_DP)
        val side = dp(activity, Rounded.CAPTION_SIDE_PAD_DP)
        val height = dp(activity, Rounded.PRESS_HEIGHT_DP)
        assertEquals("the app's space above and below a caption is not a tenth off the 10 dp it measured",
            5f, Rounded.CAPTION_PAD_DP, 0.01f)
        // The same person, at the Sync page: Force Sync, Pause Sync and Bind Wi-Fi read as letters with
        // almost nothing on either side of them, because the space beside a caption was whatever the
        // framework's own button style happened to carry. It is named now, at 20 dp, and it is checked here
        // the way the space above and below a caption is - on the presses the person was looking at.
        assertEquals("the app's space beside a caption is not the room the person asked for",
            20f, Rounded.CAPTION_SIDE_PAD_DP, 0.01f)
        listOf(
            activity.syncButton to "the header's Sync",
            activity.ytSearchButton to "the YouTube page's Search",
            buttonIn(activity.addChainPage, "Scan") to "the Add Chain page's Scan",
            buttonIn(activity.addChainPage, "Connect") to "the Add Chain page's Connect",
            buttonIn(activity.settingsPage, "Save") to "the Settings page's Save",
        ).forEach { (press, named) ->
            assertEquals("$named does not carry the app's space above its words", edge, press.paddingTop)
            assertEquals("$named does not carry the app's space below its words", edge, press.paddingBottom)
            assertEquals("$named does not carry the app's space before its words", side, press.paddingLeft)
            assertEquals("$named does not carry the app's space after its words", side, press.paddingRight)
            assertEquals("$named is not drawn at the app's press height", height, press.minHeight)
            assertFalse("$named still carries the font's own leading above and below its words",
                press.includeFontPadding)
            // The box is drawn on it as it was - the ask was the space, and not the box.
            assertTrue("$named is not drawn in a box", press.background is StateListDrawable)
        }

        // The same person, at the Sync page a moment later: the presses there - the page's own Cancel Sync and
        // Add Chain, and a card's Force Sync, Pause Sync and Bind Wi-Fi - are a quarter smaller than the app's
        // own press, and every number a press is drawn from takes that quarter: its height, the space above and
        // below its words, the space beside them, and the words themselves. The box and its corners are the
        // app's, because the ask was the size of the press and not the shape of it.
        val syncScale = Rounded.SYNC_PRESS_SCALE
        val syncEdge = dp(activity, Rounded.SYNC_CAPTION_PAD_DP)
        val syncSide = dp(activity, Rounded.SYNC_CAPTION_SIDE_PAD_DP)
        val syncHeight = dp(activity, Rounded.SYNC_PRESS_HEIGHT_DP)
        assertEquals("the Sync page's presses are not a quarter off the app's own",
            0.75f, syncScale, 0.01f)
        assertEquals("a Sync page press is not drawn at the height the quarter gives",
            27f, Rounded.SYNC_PRESS_HEIGHT_DP, 0.01f)
        assertEquals("a Sync page press does not carry the quarter of the space above and below its words",
            3.75f, Rounded.SYNC_CAPTION_PAD_DP, 0.01f)
        assertEquals("a Sync page press does not carry the quarter of the space beside its words",
            15f, Rounded.SYNC_CAPTION_SIDE_PAD_DP, 0.01f)
        assertEquals("a Sync page press's caption is not the quarter of the app's caption",
            12f, Rounded.SYNC_TEXT_SP, 0.01f)
        assertTrue("a Sync page press is not smaller than the app's press it is a quarter off",
            syncHeight < height && syncEdge <= edge && syncSide < side)
        // A caption's size is read back in pixels, so the quarter is checked against the app's own caption on
        // this window rather than against the number written down - which is also the only way the check says
        // "a quarter smaller" on a phone whose density is not the emulator's.
        val appText = buttonIn(activity.settingsPage, "Save").textSize
        listOf(
            activity.cancelButton to "the Sync page's Cancel Sync",
            activity.addChainButton to "the Sync page's Add Chain",
            buttonIn(card, "Force Sync") to "a chain card's Force Sync",
            buttonIn(card, "Pause Sync") to "a chain card's Pause Sync",
            buttonIn(card, "Bind Wi-Fi") to "a chain card's Bind Wi-Fi",
        ).forEach { (press, named) ->
            assertEquals("$named does not carry the Sync page's space above its words", syncEdge, press.paddingTop)
            assertEquals("$named does not carry the Sync page's space below its words",
                syncEdge, press.paddingBottom)
            assertEquals("$named does not carry the Sync page's space before its words",
                syncSide, press.paddingLeft)
            assertEquals("$named does not carry the Sync page's space after its words",
                syncSide, press.paddingRight)
            assertEquals("$named is not drawn at the Sync page's press height", syncHeight, press.minHeight)
            assertEquals("$named's caption is not the quarter of the app's caption",
                appText * syncScale, press.textSize, 0.01f)
            assertFalse("$named still carries the font's own leading above and below its words",
                press.includeFontPadding)
            assertTrue("$named is not drawn in a box", press.background is StateListDrawable)
        }
        // The card's ✕ is a press and carries no box, but it is drawn at the same size as its card's other
        // presses, so a card's presses are one size and not two.
        assertEquals("the chain card's cross is not drawn at its card's press height",
            syncHeight, buttonIn(card, "\u2715").minHeight)
        assertEquals("the chain card's cross's caption is not drawn at its card's size",
            appText * syncScale, buttonIn(card, "\u2715").textSize, 0.01f)
        // The gear, the glass and the clear X are presses with a glyph and no caption. They keep the room
        // they are measured in, and the 0 padding they were drawn with.
        listOf(
            activity.settingsButton to "the header's gear",
            activity.searchButton to "the tab row's glass",
            activity.searchClear to "the search field's clear X",
        ).forEach { (press, named) ->
            assertEquals("$named is not drawn with the padding it was measured in", 0, press.paddingTop)
            assertEquals("$named is not drawn with the padding it was measured in", 0, press.paddingBottom)
        }
    }
    /**
     * The space a lane gives its members: [gap] in the lane's own direction between every member and the one
     * before it, the lane's own edge kept at its first member, and nothing added after its last.
     */
    private fun apart(lane: LinearLayout, named: String, gap: Int) {
        val stacked = lane.orientation == LinearLayout.VERTICAL
        assertTrue("$named is not laid out with more than one member in it", lane.childCount > 1)
        val first = lane.getChildAt(0).layoutParams as LinearLayout.LayoutParams
        assertEquals("$named does not keep its own edge for its first member",
            0, if (stacked) first.topMargin else first.marginStart)
        for (index in 1 until lane.childCount) {
            val child = lane.getChildAt(index)
            val previous = lane.getChildAt(index - 1)
            val params = child.layoutParams as LinearLayout.LayoutParams
            assertEquals("$named does not stand a member off the one before it",
                gap, if (stacked) params.topMargin else params.marginStart)
            assertEquals("$named does not measure the space between its members",
                gap, if (stacked) child.top - previous.bottom else child.left - previous.right)
        }
        val last = lane.getChildAt(lane.childCount - 1).layoutParams as LinearLayout.LayoutParams
        assertEquals("$named adds space after its last member",
            0, if (stacked) last.bottomMargin else last.marginEnd)
    }

    @Test
    fun `the presses in a lane stand apart from one another, and not from the lane's edges`() {
        // The presses on this app's pages were drawn touching one another - measured on this app's window, a
        // chain card's Force Sync press ended where its Pause Sync press began - and the person who uses the
        // phone asked for space between them. The space is one number ([Rounded.GAP_DP], 6 dp: the space the
        // Settings page already drew between its presses and its switch, and the space the desktop's Qt layouts
        // draw between their widgets), and [Rounded.spaced] sets it in a lane in the lane's own direction:
        // between every member and the one before it. The lane's own edge is kept, and nothing is added after
        // the lane's last member - the space is between presses, and is not a border round the lane.
        val activity = opened()
        settle()
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        activity.addChainForTest("Back Porch", "192.168.1.21", "5678")
        settle()
        val gap = dp(activity, Rounded.GAP_DP)
        assertEquals("the space between presses is not the one number the app draws with",
            6f, Rounded.GAP_DP, 0.01f)
        val card = cardOf(activity)
        // A page that is not on the screen is not laid out, so each lane is measured on the page it is on.
        apart(activity.syncButton.parent as LinearLayout, "the header", gap)
        activity.syncButton.performClick()
        settle()
        apart(activity.addChainButton.parent as LinearLayout, "the Sync page's header", gap)
        apart(buttonIn(card, "\u2715").parent as LinearLayout, "a chain card's header", gap)
        apart(buttonIn(card, "Force Sync").parent as LinearLayout, "a chain card's row of presses", gap)
        apart(activity.chainCards, "the chain cards", gap)
        activity.addChainButton.performClick()
        settle()
        apart(activity.addChainPage, "the page that adds a chain", gap)
        activity.pressTabForTest(activity.tabCaptionsForTest().first { it.contains("YouTube") })
        settle()
        apart(activity.ytSearchButton.parent as LinearLayout, "the YouTube tab's search row", gap)
    }

    @Test
    fun `the chain card's cross keeps its place as a press and carries no box`() {
        // The person who uses the phone named the cross in the chain card and asked for the space taken out
        // from around it. Its glyph is drawn with no box already; what it carried was the press's own box - the
        // framework's grey square, painted under the glyph on the card's header. The box is off the cross now
        // ([Rounded.boxless]), and nothing else about the press is touched: it is the one way to get rid of a
        // chain, so it stays pressable, stays named for a screen reader, and stays measured in the header it
        // is drawn in.
        val activity = opened()
        settle()
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        activity.syncButton.performClick()
        settle()
        val card = cardOf(activity)
        val cross = buttonIn(card, "\u2715")
        val header = cross.parent as LinearLayout
        // It is a press in the header, as it was.
        assertEquals("the chain card's cross is not named for the person who uses it",
            "Delete chain Front Room", cross.contentDescription.toString())
        assertTrue("the chain card's cross cannot be pressed", cross.isClickable)
        assertTrue("the chain card's cross is not measured in the header", cross.measuredHeight > 0)
        assertEquals("the chain card's cross is not drawn in the header it was drawn in", header, cross.parent)
        // The space around it is gone: no background, and no animation drawing one.
        assertNull("the chain card's cross is painted with a box", cross.background)
        assertNull("the chain card's cross keeps the framework's press animation", cross.stateListAnimator)
        // The header it stands in is the card's name and the cross, and the name carries no box either. A
        // Button is a TextView, so the name is counted as the text in the header that is not a press.
        assertEquals("the chain card's header does not carry one press: the cross",
            1, header.tree().filterIsInstance<Button>().size)
        val labels = header.tree().filterIsInstance<TextView>().filterNot { it is Button }
        assertEquals("the chain card's header does not carry its name beside the cross", 1, labels.size)
        assertNull("the chain card's name is painted with a box", labels.single().background)
        // The presses around it keep their boxes: the ask was the cross's box, and not the card's boxes.
        listOf("Force Sync", "Pause Sync", "Bind Wi-Fi").forEach { caption ->
            assertTrue("the chain card's $caption has lost its box",
                buttonIn(card, caption).background is StateListDrawable)
        }
        // The gear and the glass keep the drawing they are given.
        assertTrue("the header's gear has lost the glyph it is drawn with",
            activity.settingsButton.background is LayerDrawable)
        assertTrue("the tab row's glass has lost the glyph it is drawn with",
            activity.searchButton.background is LayerDrawable)
    }
}

