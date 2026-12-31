// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The press of a button this app has no screen for, arriving as a broadcast and leaving as an ask.
//
// `MediaKeysTest` proves the rule about key codes. This proves the two ends of it meeting: that the receiver
// puts the key on an ask of the app's own service, that the service's own reader reads that same ask back as
// the same key, and that a press the app has no business answering - a button up, a button that is not the
// app's, a phone whose person turned this app's bar off - starts no service at all. A key that arrives
// unnamed is a headset button that does nothing in a car, which is the one failure nobody would be able to
// see the cause of.
package mkd.ytmsd.phone

import android.app.Application
import android.content.Intent
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaKeysReceiverTest {

    private val phone: Application get() = ApplicationProvider.getApplicationContext()

    /**
     * The press, as the phone holds it.
     *
     * `KeyEvent`'s five-number constructor takes the action before the key code, which is not the order the
     * names of its own arguments suggest to a reader - and a press that quietly arrived as a different button
     * is a check that proves nothing about the button it says it pressed. So the press is looked at on its way
     * out, and the check says so if the framework ever moves them again.
     */
    private fun pressOf(keyCode: Int, keyAction: Int): KeyEvent =
        KeyEvent(0L, 0L, keyAction, keyCode, 0).also { pressed ->
            assertEquals("the key did not arrive as the key asked for", keyCode, pressed.keyCode)
            assertEquals("the action did not arrive as the action asked for", keyAction, pressed.action)
        }

    /** The phone's media-button broadcast, the way a headset's stem or a car's wheel sends it. */
    private fun pressed(keyCode: Int, keyAction: Int = MediaKeys.ACTION_DOWN): Intent =
        Intent(Intent.ACTION_MEDIA_BUTTON)
            .putExtra(Intent.EXTRA_KEY_EVENT, pressOf(keyCode, keyAction))

    /** The press, handed to the receiver the phone hands it. */
    private fun receive(keyCode: Int, keyAction: Int = MediaKeys.ACTION_DOWN) =
        MediaKeysReceiver().onReceive(phone, pressed(keyCode, keyAction))

    /** The service this app asked to stand by, and null when it asked nothing. */
    private fun asked(): Intent? = shadowOf(phone).nextStartedService

    @Test
    fun `a headset's next is an ask of this app's own service, spelled the way the service reads it`() {
        receive(KeyEvent.KEYCODE_MEDIA_NEXT)
        val asked = asked()
        assertEquals(
            "the press did not raise this app's service", PlaybackService.ACTION_MEDIA_KEY, asked?.action,
        )
        // Named outright, and not searched for: the service is exported to nobody but this app, so a receiver
        // that went asking the package manager for it (which is what Media3's own receiver does) finds
        // nothing and throws, in this app's process, on a press made in a car.
        assertEquals("mkd.ytmsd.phone", asked?.component?.packageName)
        assertEquals(PlaybackService::class.java.name, asked?.component?.className)
        // The handoff, both ends of it: the key the receiver wrote is the key the service reads back.
        assertEquals(MediaKey.NEXT, mediaKeyOf(asked))
        assertEquals(MediaKey.NEXT.name, asked?.getStringExtra(PlaybackService.EXTRA_MEDIA_KEY))
    }

    @Test
    fun `every button the app answers arrives as the ask it answers`() {
        val pressed = listOf(
            KeyEvent.KEYCODE_MEDIA_PLAY to MediaKey.PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE to MediaKey.PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to MediaKey.PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_NEXT to MediaKey.NEXT,
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD to MediaKey.NEXT,
            KeyEvent.KEYCODE_MEDIA_PREVIOUS to MediaKey.PREVIOUS,
            KeyEvent.KEYCODE_MEDIA_REWIND to MediaKey.PREVIOUS,
            KeyEvent.KEYCODE_MEDIA_STOP to MediaKey.STOP,
        )
        for ((code, key) in pressed) {
            receive(code)
            assertEquals("button $code did not arrive as $key", key, mediaKeyOf(asked()))
        }
    }

    @Test
    fun `a button lifted, a button that is not the app's, and a bar the person switched off all start nothing`() {
        // A headset sends a press down and a press up, and a receiver that answered both walks the list twice
        // for one press of one button.
        receive(KeyEvent.KEYCODE_MEDIA_NEXT, MediaKeys.ACTION_UP)
        assertNull("the receiver answered a button being let go", asked())
        // A volume key is the phone's and not this app's; its own rules already answer it.
        receive(KeyEvent.KEYCODE_VOLUME_UP)
        assertNull("the receiver answered the phone's own volume", asked())
        receive(KeyEvent.KEYCODE_MEDIA_CLOSE)
        assertNull("the receiver answered a key the app has no rule for", asked())
        // And with the person's own switch off, this app is not in the shade - no service, no session, and so
        // no headset button either. Raising one over an off switch would be the app putting a bar back where
        // the person asked it not to put one.
        ChainStore(phone).setPlaybackNotification(false)
        receive(KeyEvent.KEYCODE_MEDIA_NEXT)
        assertNull("the receiver raised a service over the person's off switch", asked())
    }
}
