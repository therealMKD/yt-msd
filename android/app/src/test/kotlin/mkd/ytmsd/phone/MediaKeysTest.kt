// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
package mkd.ytmsd.phone

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The presses a phone answers from outside itself.
 * The numbers are pinned here because they are the part of this that no compiler checks: get one wrong
 * and the button simply does nothing, in a place nobody looks - a car's wheel, a headset's stem, a
 * watch.
 */
class MediaKeysTest {

    @Test
    fun `the codes android sends, from the platform this app is built against`() {
        // Read off the `android.jar` this app compiles against, and stable for years. Written out here
        // and not taken from `MediaKeys`, because a check that reads its own subject proves nothing.
        assertEquals(85, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        assertEquals(86, KeyEvent.KEYCODE_MEDIA_STOP)
        assertEquals(87, KeyEvent.KEYCODE_MEDIA_NEXT)
        assertEquals(88, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        assertEquals(89, KeyEvent.KEYCODE_MEDIA_REWIND)
        assertEquals(90, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
        assertEquals(126, KeyEvent.KEYCODE_MEDIA_PLAY)
        assertEquals(127, KeyEvent.KEYCODE_MEDIA_PAUSE)
        // ... and the 128 a person would guess from PLAY 126 / PAUSE 127 is not a play button at all.
        assertEquals(128, KeyEvent.KEYCODE_MEDIA_CLOSE)
        assertEquals(KeyEvent.ACTION_DOWN, MediaKeys.ACTION_DOWN)
        assertEquals(KeyEvent.ACTION_UP, MediaKeys.ACTION_UP)
    }

    @Test
    fun `each press is the thing the bar would have done`() {
        val down = MediaKeys.ACTION_DOWN
        assertEquals(MediaKey.PLAY_PAUSE, MediaKeys.actionOf(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, down))
        assertEquals(MediaKey.PLAY, MediaKeys.actionOf(KeyEvent.KEYCODE_MEDIA_PLAY, down))
        assertEquals(MediaKey.PAUSE, MediaKeys.actionOf(KeyEvent.KEYCODE_MEDIA_PAUSE, down))
        assertEquals(MediaKey.STOP, MediaKeys.actionOf(KeyEvent.KEYCODE_MEDIA_STOP, down))
        assertEquals(MediaKey.NEXT, MediaKeys.actionOf(KeyEvent.KEYCODE_MEDIA_NEXT, down))
        assertEquals(MediaKey.PREVIOUS, MediaKeys.actionOf(KeyEvent.KEYCODE_MEDIA_PREVIOUS, down))
    }

    @Test
    fun `the skip and rewind keys a car and a headset send instead`() {
        // This player holds one file at a time, so there is no thirty-second hop to make: a stem held
        // back wants what PREV wants, and the same going forward. A decision, and said as one here.
        val down = MediaKeys.ACTION_DOWN
        assertEquals(MediaKey.PREVIOUS, MediaKeys.actionOf(KeyEvent.KEYCODE_MEDIA_REWIND, down))
        assertEquals(MediaKey.NEXT, MediaKeys.actionOf(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, down))
    }

    @Test
    fun `the up of a press is not a second press`() {
        // A headset sends both halves. A rule that answered both walks the list twice for one press.
        val up = MediaKeys.ACTION_UP
        assertEquals(MediaKey.NEXT, MediaKeys.actionOf(KeyEvent.KEYCODE_MEDIA_NEXT, down()))
        assertNull(MediaKeys.actionOf(KeyEvent.KEYCODE_MEDIA_NEXT, up))
        assertNull(MediaKeys.actionOf(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, up))
        assertNull(MediaKeys.actionOf(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.ACTION_MULTIPLE))
    }

    @Test
    fun `a press that is not a play press is nobody's business`() {
        val down = down()
        assertNull(MediaKeys.actionOf(KeyEvent.KEYCODE_VOLUME_UP, down))
        assertNull(MediaKeys.actionOf(KeyEvent.KEYCODE_SPACE, down))
        assertNull(MediaKeys.actionOf(KeyEvent.KEYCODE_UNKNOWN, down))
    }

    private fun down() = MediaKeys.ACTION_DOWN
}
