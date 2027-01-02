// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The app's right to keep making the sound with its window off the screen, and the phone's own
// controls for that sound.
package mkd.ytmsd.phone

import android.app.Notification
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

/** The phone's play bar for this app's sound. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null

    /** The phone's Bluetooth, while this service is the app's claim on the sound. */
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
        openSession()
        carAudio = CarAudio(this) { device ->
            PhonePlayback.carAudioConnected(device, System.currentTimeMillis())
        }.follow()
    }

    /** The session the phone's controls drive, stood up whether or not a file is on the player yet. */
    private fun openSession() {
        if (session != null) return
        val player = PhonePlayback.playerFor(this)
        val built = MediaSession.Builder(this, AppSessionPlayer(player.exo))
            .setId(SESSION_ID)
            .setSessionActivity(openWindowIntent(this))
            .build()
        session = built
        PhonePlayback.sessionForChecks = built
        addSession(built)
    }

    /**
     * The service raised to stand by, usually by [MediaKeysReceiver]: a press of a headset's stem
     * while this app has no session is the one moment the app can be reached and cannot be found.
     * Two things happen before the press is answered, and both are for the phone and not for the
     * person.
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        openSession()
        val asked = mediaKeyOf(intent)
        if (asked != null) {
            // The promise is kept quietly. A phone that will not let this app show the bar - the
            // channel's leave was refused, say - is a phone this app must not crash over: the press is
            // answered regardless, and the service goes the way the sound goes.
            runCatching { startForeground(NOTIFICATION_ID, standbyNotification()) }
            PhonePlayback.sessionKey(asked)
        }
        return super.onStartCommand(intent, flags, startId)
    }

    /**
     * The bar the phone is owed while the app is being asked to stand by, before there is a recording to
     * name: the app's own silent channel, the window behind it, and nothing else.
     */
    private fun standbyNotification(): Notification = Notification.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.ic_media_play)
        .setContentTitle(APP_NAME)
        .setContentText(CHANNEL_DESCRIPTION)
        .setContentIntent(openWindowIntent(this))
        .setOngoing(true)
        .setVisibility(Notification.VISIBILITY_PUBLIC)
        .build()

    /** The session the phone's controllers - the notification, the lock screen, a headset, an assistant - drive. */
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /**
     * The task was swiped up out of Recents.
     * The app is done, and its sound is done with it: this is the rule the person set, and the reason
     * background playback is not "play forever".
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
     * shade and not as a beep over the music, and visible on the locked screen, which is where a person
     * in headphones reaches for the controls.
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
         * The ask [MediaKeysReceiver] makes of this service: stand by, and answer this key.
         * The name is this app's own and not `android.intent.action.MEDIA_BUTTON`, because the key has
         * already been read and answered in the app's terms by [MediaKeys] - what arrives here is a
         * decision, not a key code.
         */
        const val ACTION_MEDIA_KEY = "mkd.ytmsd.phone.action.MEDIA_KEY"

        /** The key's name, spelled as [MediaKey] spells it. */
        const val EXTRA_MEDIA_KEY = "mkd.ytmsd.phone.extra.MEDIA_KEY"

        /** The app's name in its own bar - the name the phone's launcher shows, written here once. */
        private const val APP_NAME = "yt-msd"

        /**
         * The window the notification, the lock screen and the shade's controls open: this app's player,
         * brought to the front of the task it is in, so a tap lands on the playing and not on a second
         * copy of the app.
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

/**
 * The media key [intent] asks [PlaybackService] to answer, and null for every other reason the service
 * was started.
 */
internal fun mediaKeyOf(intent: Intent?): MediaKey? =
    if (intent?.action != PlaybackService.ACTION_MEDIA_KEY) null
    else intent.getStringExtra(PlaybackService.EXTRA_MEDIA_KEY)?.let { named ->
        MediaKey.values().firstOrNull { it.name == named }
    }
