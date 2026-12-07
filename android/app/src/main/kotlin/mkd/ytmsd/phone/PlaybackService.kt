// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The app's right to keep making the sound with its window off the screen, and the phone's own controls
// for that sound.
//
// From Android 11 a phone stops the audio of an app whose window is not the screen, and from Android 14 it
// refuses an audio app's foreground service unless that app has an active media session. So the app needs
// the two together, and they are this service: a session (see [MediaSession]) built on the app's own player
// (see [PhonePlayback.sessionPlayer] and [AppSessionPlayer]), which gives the phone the play bar in the shade,
// the controls on the lock screen, the headset buttons and the assistant; and the foreground notification
// that says "this app is playing", which is what keeps the process alive while it is doing that.
//
// The service does not own the playing. The sound, the queue and the rules live in [PhonePlayback]; this is
// the phone-facing shell that hands them to the system, and the shell that takes the sound away when the
// task is swiped out of Recents - the rule the person set, that swiping the app away ends its audio.
package mkd.ytmsd.phone

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.VisibleForTesting
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * The phone's play bar for this app's sound.
 *
 * [onGetSession] answers with the session the app is holding, [onTaskRemoved] is the swipe out of Recents,
 * and the notification the phone shows is made by [DefaultMediaNotificationProvider] out of what the app's
 * player says it can do - which is why the presses of that notification are answered by [AppSessionPlayer]
 * with the app's own rules, and the name under the controls is the name the app gave the file.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null

    /**
     * The phone's Bluetooth, while this service is the app's claim on the sound.
     *
     * Started here and closed in [onDestroy] for the reason the person set: the app plays for a car only when
     * they left it open in the background playing, and this service's life is exactly that - it is started when
     * a file goes onto the player and stopped when the sound is put away, and [onTaskRemoved] ends it with the
     * swipe out of Recents. So the app hears a car's arrival for as long as it is allowed to be making sound,
     * and for no moment longer. Nothing waits for a car in a service of its own, and nothing is woken by a
     * boot, a screen or a broadcast.
     */
    private var carAudio: AutoCloseable? = null

    override fun onCreate() {
        openChannel()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setNotificationId(NOTIFICATION_ID)
                .setChannelId(CHANNEL_ID)
                .build()
        )
        super.onCreate()
        val player = PhonePlayback.sessionPlayer() ?: return
        val built = MediaSession.Builder(this, AppSessionPlayer(player.exo))
            .setId(SESSION_ID)
            .setSessionActivity(openWindowIntent(this))
            .build()
        session = built
        PhonePlayback.sessionForChecks = built
        addSession(built)
        carAudio = CarAudio(this) { device ->
            PhonePlayback.carAudioConnected(device, System.currentTimeMillis())
        }.follow()
    }

    /** The session the phone's controllers - the notification, the lock screen, a headset, an assistant - drive. */
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /**
     * The task was swiped up out of Recents. The app is done, and its sound is done with it: this is the
     * rule the person set, and the reason background playback is not "play forever".
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        PhonePlayback.swipedAway()
        session?.let { removeSession(it) }
        session = null
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        carAudio?.close()
        carAudio = null
        session?.let {
            removeSession(it)
            runCatching { it.release() }
        }
        session = null
        PhonePlayback.sessionForChecks = null
        super.onDestroy()
    }

    /**
     * The channel the playing is announced on: low importance, so it is heard as the silent head of the
     * shade and not as a beep over the music, and visible on the locked screen, which is where a person in
     * headphones reaches for the controls.
     */
    private fun openChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW).apply {
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                setShowBadge(false)
                description = CHANNEL_DESCRIPTION
            }
        )
    }

    companion object {

        /** The session's id, which is the app's own id. */
        const val SESSION_ID = PhonePlayback.SESSION_ID

        /** The channel the playing is announced on. */
        const val CHANNEL_ID = "yt-msd-playback"

        /** The channel's name, as the phone's own Settings lists it. */
        const val CHANNEL_NAME = "yt-msd playback"

        /** The channel's sentence, as the phone's own Settings shows it. */
        const val CHANNEL_DESCRIPTION = "The recording yt-msd is playing, and the controls for it."

        /** The notification's id. */
        const val NOTIFICATION_ID = 7_001

        /**
         * The window the notification, the lock screen and the shade's controls open: this app's player,
         * brought to the front of the task it is in, so a tap lands on the playing and not on a second copy
         * of the app.
         */
        @VisibleForTesting
        fun openWindowIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}

