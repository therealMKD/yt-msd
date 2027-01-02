// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The press of a button this app has no screen for.
package mkd.ytmsd.phone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.KeyEvent
import androidx.core.content.ContextCompat

/** The phone's media button, handed to [PlaybackService] as the app's own ask. */
class MediaKeysReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pressed = intent.keyEvent() ?: return
        val key = MediaKeys.actionOf(pressed.keyCode, pressed.action) ?: return
        // The person's own switch about this app appearing in the phone's shade. Off means the app is
        // not in the shade at all: no service, no session, and so no headset button either (see
        // `PhonePlayback.soundStarted` and `ChainStore.playbackNotification`).
        if (!ChainStore(context).playbackNotification()) return
        val asked = Intent(context, PlaybackService::class.java)
            .setAction(PlaybackService.ACTION_MEDIA_KEY)
            .putExtra(PlaybackService.EXTRA_MEDIA_KEY, key.name)
        try {
            ContextCompat.startForegroundService(context, asked)
        } catch (willNotRun: IllegalStateException) {
            // Android 12 and later will not let an app that is nowhere on the screen raise a foreground
            // service to itself, and a media button pressed while this app has never been started is
            // exactly that moment.
        }
    }

    /**
     * The key the phone put on this broadcast, and null for a media-button broadcast that carries
     * none.
     * The typed spelling of this read arrived with Android 13; below it the framework's untyped read
     * is the only one there is, and it is what every app that has ever answered a media button has
     * used.
     */
    private fun Intent.keyEvent(): KeyEvent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(Intent.EXTRA_KEY_EVENT)
        }
}