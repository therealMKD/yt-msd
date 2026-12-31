// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The press of a button this app has no screen for.
//
// A headset's stem, a car's wheel and a phone's wired headset jack all send the same broadcast,
// `android.intent.action.MEDIA_BUTTON`, to whoever the phone chooses - and while this app has a media
// session, the phone sends the press to the session and this receiver is not consulted at all. This is for
// the other moment: the press that arrives when the app has no session, which is every press before the
// first file and the press after the sound was put away.
//
// The receiver's whole job is to move the press somewhere it can be answered with the app's rules. It does
// not hold a player, does not start a file, and does not decide anything: [MediaKeys] says which of the app's
// six asks a key code is (and says no to the rest), and [PlaybackService] stands by and answers it through
// the same five rules the notification's controls go through (see [PhonePlayback.sessionKey]).
//
// It is the app's own receiver and not `androidx.media3.session.MediaButtonReceiver` for two reasons. The
// framework's receiver resolves the service by asking the package manager to search the manifest for a
// service carrying a Media3 action, which means the service has to be reachable by a search - and this app's
// service is deliberately not reachable by anyone but this app. And when that search comes back empty, its
// receiver throws, in this app's process, on a press made in a car.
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
        // The person's own switch about this app appearing in the phone's shade. Off means the app is not in
        // the shade at all: no service, no session, and so no headset button either (see
        // `PhonePlayback.soundStarted` and `ChainStore.playbackNotification`). Raising the service over an off
        // switch would be the app putting a bar in the shade the person asked it not to put there, in answer
        // to a button that same switch already said this app does not answer.
        if (!ChainStore(context).playbackNotification()) return
        val asked = Intent(context, PlaybackService::class.java)
            .setAction(PlaybackService.ACTION_MEDIA_KEY)
            .putExtra(PlaybackService.EXTRA_MEDIA_KEY, key.name)
        try {
            ContextCompat.startForegroundService(context, asked)
        } catch (willNotRun: IllegalStateException) {
            // Android 12 and later will not let an app that is nowhere on the screen raise a foreground
            // service to itself, and a media button pressed while this app has never been started is exactly
            // that moment. There is nothing to do about it and nothing to say about it - the person pressed a
            // button on a phone whose app is not running, and the app they pressed is the app that is not
            // running. Media3's own receiver catches the same exception, for the same reason.
        }
    }

    /**
     * The key the phone put on this broadcast, and null for a media-button broadcast that carries none.
     *
     * The typed spelling of this read arrived with Android 13; below it the framework's untyped read is the
     * only one there is, and it is what every app that has ever answered a media button has used.
     */
    private fun Intent.keyEvent(): KeyEvent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(Intent.EXTRA_KEY_EVENT)
        }
}