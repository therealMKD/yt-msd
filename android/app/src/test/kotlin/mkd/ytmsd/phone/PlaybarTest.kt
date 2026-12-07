// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The play bar, checked as the desktop's bar.
//
// The desktop's bar is painted in `yt_msd/ui/layout.py` under `# Bottom Player` and coloured in
// `yt_msd/ui/stylesheet.py`; the phone's is [Playbar]. What the desktop has - the controls, in an order, with
// tooltips, a play button bigger than the rest, a square 24 px wide with 6 px of padding under it, a groove
// 4 px thick and a handle 16 px round, a time in `M:SS`, and a press on a progress bar that means a place in
// the file - the phone's has to have, because the request was the desktop's bar on the phone.
//
// Three of these checks exist because of the shape the phone had before: a Media3 `PlayerView` whose
// controller hides itself, whose surface is a black box, and which paints a progress line inside that box for
// a file with no picture in it. A bar that appears when a file is played is not a bar.
package mkd.ytmsd.phone

import android.content.Context
import android.graphics.Color
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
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
class PlaybarTest {

    /** Every view under a view, top to bottom, left to right - the window as a tree. */
    private fun settle() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun opened(): MainActivity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

    /** A bar with no window on it. A bar is a widget, so most of what it does can be read as one. */
    private fun bar(): Playbar = Playbar(ApplicationProvider.getApplicationContext())

    @Test
    fun `the bar is on the screen before anything has been played`() {
        val activity = opened()
        settle()
        // A chain tab is where the bar is always on the screen. The YouTube tab hides its controls until a
        // search answers with results - the check for that is `the search tab's bar is hidden until a search
        // answers with results`, below - so this reads the bar on a chain, which is where the desktop's bar
        // is a bar the phone has to have, not a controller that arrives with a file.
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        settle()
        activity.showTabForTest(activity.model.tabs.value.first().key)
        settle()
        val bar = activity.window.decorView.tree().filterIsInstance<Playbar>().single()
        // The bar the desktop has is a bar the phone has to have: not a controller that arrives with a file.
        assertEquals(View.VISIBLE, bar.visibility)
        // And it sits at the bottom of the window, where a phone's thumb is.
        val column = bar.parent as LinearLayout
        assertEquals(column.childCount - 1, column.indexOfChild(bar))
    }

    @Test
    fun `the app has no Media3 player view in it at all`() {
        val activity = opened()
        settle()
        // `PlayerView`'s controller hides itself on a timer, and a bar that hides is not a bar. Its surface
        // is a black box: on a phone playing mp3s it draws the only thing that moves in a black square.
        assertTrue(activity.window.decorView.tree().filterIsInstance<PlayerView>().isEmpty())
    }

    @Test
    fun `the bar carries the desktop's controls in the desktop's order`() {
        val bar = bar()
        val row = bar.controlRow
        val controls = row.tree().filterIsInstance<GlyphButton>()
        // The phone's order: shuffle to the left of the transport, stop-after to the right - the queue's two
        // states flanking the three transport buttons, read left to right.
        assertEquals(
            listOf("Shuffle Playback (Toggle)", "Previous track", "Play / Pause", "Next track",
                PlaybackWords.stopAfterTooltips.getValue(StopAfter.OFF)),
            controls.map { it.contentDescription.toString() },
        )
        // The play button's field is drawn close around the play glyph - a 52 dp box hugging a 44 dp glyph -
        // and the transport buttons beside it carry the desktop's sizes enlarged for a thumb.
        assertEquals(52, bar.playButton.layoutParams.let { (it as LinearLayout.LayoutParams).height })
        assertEquals(45, bar.prevButton.layoutParams.let { (it as LinearLayout.LayoutParams).height })
        assertEquals(45, bar.nextButton.layoutParams.let { (it as LinearLayout.LayoutParams).height })
    }

    @Test
    fun `shuffle sits left of the transport and stop-after to its right`() {
        val bar = bar()
        val row = bar.controlRow
        val controls = row.tree().filterIsInstance<GlyphButton>()
        val order = controls.map { it.contentDescription.toString() }
        val shuffleAt = order.indexOf("Shuffle Playback (Toggle)")
        val prevAt = order.indexOf("Previous track")
        val nextAt = order.indexOf("Next track")
        val stopAt = order.indexOf(PlaybackWords.stopAfterTooltips.getValue(StopAfter.OFF))
        assertTrue("shuffle is not left of prev", shuffleAt < prevAt)
        assertTrue("stop-after is not right of next", stopAt > nextAt)
        // All five controls are in the row directly - no sub-column.
        val directChildren = (0 until row.childCount).map { row.getChildAt(it) }
        assertTrue("the controls are not all direct children of the row",
            controls.all { it in directChildren })
    }

    @Test
    fun `the volume is a number on the bar, and the dial is in the popup the number opens`() {
        val bar = bar()
        val row = bar.controlRow
        // The row carries the number, not the dial: the only slider built into the bar's layout is the
        // progress strip, and the dial belongs to the popup.
        assertTrue("the volume dial is painted into the row beside the number",
            row.tree().filterIsInstance<BarSlider>().none { it === bar.volumeDial })
        assertTrue("the number on the bar is not a press", bar.volumePercent.hasOnClickListeners())
        bar.volumePercent.performClick()
        val popup = bar.volumePopup
        assertTrue("pressing the volume number did not open the dial", popup != null && popup.isShowing)
        assertTrue("the dial opened by the number is not the bar's own dial",
            bar.volumeDial.parent != null)
        // A move of the dial is a volume on the desktop's 0-150 axis, and the number says it at once.
        var asked: Int? = null
        bar.onVolume = { asked = it }
        val dial = bar.volumeDial
        dial.layout(0, 0, 1000, 60)
        val wanted = dial.valueAt(500f)
        dial.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 500f, 30f, 0))
        assertEquals(wanted, dial.value)
        assertEquals(wanted, asked)
        assertEquals("$wanted%", bar.volumePercent.text.toString())
    }

    @Test
    fun `the bar paints with the phone's own system accent`() {
        val activity = opened()
        settle()
        val taken = android.util.TypedValue()
        assertTrue("the window's theme carries no accent to read",
            activity.theme.resolveAttribute(android.R.attr.colorAccent, taken, true))
        // The progress bar's colour, the selected tab's colour and a picked row's colour are this attribute;
        // everything the app paints with an accent reads it, and nothing ships its own idea of one.
        assertEquals("the app is painted with an accent that is not the phone's",
            taken.data and 0xFFFFFF, DesktopPalette.accent and 0xFFFFFF)
    }

    @Test
    fun `the bar's buttons carry no outlines`() {
        val bar = bar()
        for (button in listOf(bar.prevButton, bar.playButton, bar.nextButton, bar.shuffleButton, bar.stopAfterButton)) {
            // `background-color: transparent` with no `border:` line, which is `#playerBtn` read literally:
            // nothing is painted behind a play-bar button until the button is in a state.
            assertNull(button.background)
        }
    }


    @Test
    fun `the play button carries the desktop's three shapes`() {
        val bar = bar()
        bar.paintPlay(Playback.STOPPED)
        assertEquals(Glyph.PLAY, bar.playButton.glyph)
        bar.paintPlay(Playback.PLAYING)
        assertEquals(Glyph.PAUSE, bar.playButton.glyph)
        assertEquals("Play / Pause", bar.playButton.contentDescription.toString())
        bar.paintPlay(Playback.ENDED)
        assertEquals(Glyph.REPLAY, bar.playButton.glyph)
        assertEquals("Replay - play this track again from the beginning", bar.playButton.contentDescription.toString())
    }

    @Test
    fun `shuffle says on as a field and the square as the desktop's two colours`() {
        val bar = bar()
        bar.paintShuffle(true)
        assertTrue(bar.shuffleButton.active)
        bar.paintShuffle(false)
        assertEquals(false, bar.shuffleButton.active)

        // `#stopAfterBtn[stop_after_state="once"]` is the accent field with the accent's own foreground and
        // `[...="always"]` is `#E31E24` with `white`; at off the rule's `color:` is `secondary_fg`, so the
        // square rests grey.
        bar.paintStopAfter(StopAfter.OFF)
        assertEquals(false, bar.stopAfterButton.active)
        assertEquals(DesktopPalette.SECONDARY, bar.stopAfterButton.glyphColour())
        bar.paintStopAfter(StopAfter.ONCE)
        assertTrue(bar.stopAfterButton.active)
        assertEquals(DesktopPalette.accent, bar.stopAfterButton.fieldColour())
        assertEquals(DesktopPalette.accentForeground, bar.stopAfterButton.fieldForeground)
        bar.paintStopAfter(StopAfter.ALWAYS)
        assertEquals(DesktopPalette.RED, bar.stopAfterButton.fieldColour())
        assertEquals(Color.WHITE, bar.stopAfterButton.fieldForeground)
    }

    @Test
    fun `the bar reads the time in the desktop's shape`() {
        assertEquals("0:00 / 0:00", Playbar.wordsOf(0L, 0L))
        // `_format_audio_duration`: no leading zero on the minutes, one on the seconds, and hours only when
        // there are hours.
        assertEquals("1:05 / 3:12", Playbar.wordsOf(65_000L, 192_000L))
        assertEquals("1:02:05 / 1:02:05", Playbar.wordsOf(3_725_000L, 3_725_000L))
    }

    @Test
    fun `the volume is the phone's dial written on the desktop's percent axis`() {
        val bar = bar()
        // The desktop's axis is 0 to 150 because libVLC will take a stream past its own maximum. The phone's
        // stream has a maximum and its 30 percent of gain lives above it, so the phone's level is written on
        // the desktop's axis as a percent of what the phone can do.
        bar.showVolume(5, 10)
        assertEquals("50%", bar.volumePercent.text.toString())
        assertEquals(50, bar.volumeDial.value)
        bar.showVolume(0, 10)
        assertEquals("0%", bar.volumePercent.text.toString())
        assertTrue(bar.volumePercent.contentDescription.toString().contains("muted"))
        // The desktop's two thresholds, in the colours it writes them with.
        assertEquals(DesktopPalette.AMBER, DesktopPalette.volumeColour(105))
        assertEquals(DesktopPalette.RED, DesktopPalette.volumeColour(120))
        assertEquals(DesktopPalette.accent, DesktopPalette.volumeColour(100))
        // The percent box is written in `fg` and only goes amber and red at those same two places, so an
        // ordinary 80 is white and not the accent's blue - and the box is bold past 100, as `layout.py`'s
        // two inline `setStyleSheet` lines say.
        assertEquals(DesktopPalette.FOREGROUND, DesktopPalette.volumeWordsColour(80))
        assertEquals(DesktopPalette.AMBER, DesktopPalette.volumeWordsColour(105))
        assertEquals(DesktopPalette.RED, DesktopPalette.volumeWordsColour(120))
        assertEquals(DesktopPalette.FOREGROUND, bar.volumePercent.currentTextColor)
        bar.showVolume(12, 10)
        assertEquals("120%", bar.volumePercent.text.toString())
        assertEquals(DesktopPalette.RED, bar.volumePercent.currentTextColor)
        bar.showVolume(11, 10)
        assertEquals(DesktopPalette.AMBER, bar.volumePercent.currentTextColor)
        bar.showVolume(8, 10)
        assertEquals(DesktopPalette.FOREGROUND, bar.volumePercent.currentTextColor)
    }

    @Test
    fun `the progress strip seeks from where it is pressed`() {
        val bar = bar()
        // The desktop's `ClickableSlider`: a press on a progress bar is a place in the file, named before any
        // drag. The strip's own axis is the desktop's 0 to 10000.
        val strip = bar.progress
        strip.layout(0, 0, 1000, 60)
        var sought: Long? = null
        bar.onSeek = { sought = it }
        bar.showProgress(0L, 10_000L)
        val wanted = strip.valueAt(250f)
        strip.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 250f, 30f, 0))
        // The bar paints where the finger is at once, before the file is touched.
        assertEquals(wanted, strip.value)
        strip.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_UP, 250f, 30f, 0))
        // Ten thousand units on a ten second file is a millisecond a unit.
        assertEquals(wanted.toLong(), sought)
    }

    @Test
    fun `a press on a control presses it`() {
        val activity = opened()
        settle()
        val bar = activity.window.decorView.tree().filterIsInstance<Playbar>().single()
        // The bar is the window's transport: the controls are wired, and pressing play with nothing on the
        // player is a press the app hears and answers.
        assertTrue(bar.playButton.hasOnClickListeners())
        assertTrue(bar.shuffleButton.hasOnClickListeners())
        assertTrue(bar.stopAfterButton.hasOnClickListeners())
        assertTrue(bar.prevButton.hasOnClickListeners())
        assertTrue(bar.nextButton.hasOnClickListeners())
        bar.playButton.performClick()
        settle()
    }

    @Test
    fun `the bar is painted with the desktop's stylesheet and not with an Android theme`() {
        // The dark branch of `apply_theme`, in the hex the stylesheet writes.
        assertEquals(Color.parseColor("#1e1e1e"), DesktopPalette.WINDOW)
        assertEquals(Color.parseColor("#2a2a2a"), DesktopPalette.FRAME)
        assertEquals(Color.parseColor("#ffffff"), DesktopPalette.FOREGROUND)
        assertEquals(Color.parseColor("#999999"), DesktopPalette.SECONDARY)
        assertEquals(Color.parseColor("#333333"), DesktopPalette.GROOVE)
        assertEquals(Color.parseColor("#FF8C00"), DesktopPalette.AMBER)
        assertEquals(Color.parseColor("#E31E24"), DesktopPalette.RED)
        // The accent's own foreground rule, which is the line beside `accent_fg` in the stylesheet: a bright
        // accent takes black glyphs, an ordinary one takes white.
        DesktopPalette.setAccent("#FFFF00")
        assertEquals(Color.parseColor("#000000"), DesktopPalette.accentForeground)
        DesktopPalette.setAccent("#3B8ED0")
        assertNotEquals(Color.parseColor("#000000"), DesktopPalette.accentForeground)
        assertEquals(Color.parseColor("#3B8ED0"), DesktopPalette.accent)
    }

    @Test
    fun `the bar is on the screen in every state the player is in`() {
        val activity = opened()
        settle()
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        settle()
        activity.showTabForTest(activity.model.tabs.value.first().key)
        settle()
        val bar = activity.window.decorView.tree().filterIsInstance<Playbar>().single()
        for (state in listOf(
            Playback.STOPPED, Playback.GETTING_READY, Playback.PLAYING, Playback.PAUSED, Playback.ENDED,
        )) {
            bar.paintPlay(state)
            assertEquals(View.VISIBLE, bar.visibility)
        }
    }

    @Test
    fun `the search tab's bar is hidden until a search answers with results`() {
        val activity = opened()
        settle()
        val bar = activity.window.decorView.tree().filterIsInstance<Playbar>().single()
        // No chains: the player opens on the YouTube tab, which has no results yet - a bar with controls for
        // a stream that does not exist is not shown.
        assertEquals(View.GONE, bar.visibility)
        // A chain tab, with nothing played, shows the bar: the controls are on every chain tab, as they were.
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        settle()
        activity.showTabForTest(activity.model.tabs.value.first().key)
        settle()
        assertEquals(View.VISIBLE, bar.visibility)
        // Back on the search tab it goes away again until the search has answered with real hits.
        activity.showTabForTest(PlayerTabs.SEARCH_KEY)
        settle()
        assertEquals(View.GONE, bar.visibility)
        // Results in hand, the bar returns: it is the controls for the rows now on the screen.
        activity.showSearchHitsForTest(listOf("A - 3:04", "B - 2:10"))
        settle()
        assertEquals(View.VISIBLE, bar.visibility)
    }
}

/**
 * Every view under a view, top to bottom, left to right, with the view itself last. The window is read as a
 * tree because the bar is a widget standing in it, and "is the bar on the screen" is a question about the tree.
 *
 * Children belong to a `ViewGroup` and not to a `View`, which is the reason the walk is written on the group
 * and entered from a view.
 */
private fun ViewGroup.everyone(): List<View> {
    val below = ArrayList<View>()
    for (index in 0 until childCount) {
        val child = getChildAt(index)
        if (child is ViewGroup) below.addAll(child.everyone()) else below.add(child)
    }
    below.add(this)
    return below
}

private fun View.tree(): List<View> = if (this is ViewGroup) everyone() else listOf(this)


