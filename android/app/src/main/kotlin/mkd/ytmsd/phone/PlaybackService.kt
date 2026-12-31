// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The app's right to keep making the sound with its window off the screen, and the phone's own controls
// for that sound.
//
// From Android 11 a phone stops the audio of an app whose window is not the screen, and from Android 14 it
// refuses an audio app's foreground service unless that app has an active media session. So the app needs
// the two together, and they are this service: a session (see [MediaSession]) built on the app's own player
// (see [PhonePlayback.playerFor] and [AppSessionPlayer]), which gives the phone the play bar in the shade,
// the controls on the lock screen, the headset buttons and the assistant; and the foreground notification
// that says "this app is playing", which is what keeps the process alive while it is doing that.
//
// The session stands up whether or not a file is on the player, and the service answers a media key that
// arrives with nothing playing (see [onStartCommand]) - which is the difference between a phone that can be
// asked to start this app's sound and a phone that can only be asked to pause it.
//
// The service does not own the playing. The sound, the queue and the rules live in [PhonePlayback]; this is
// the phone-facing shell that hands them to the system, and the shell that takes the sound away when the
// task is swiped out of Recents - the rule the person set, that swiping the app away ends its audio.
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

/**
 * The phone's play bar for this app's sound.
 *
 * [onGetSession] answers with the session the app is holding, [onStartCommand] is the phone asking the app to
 * stand by and answer a key, [onTaskRemoved] is the swipe out of Recents, and the notification the phone
 * shows is made by [DefaultMediaNotificationProvider] out of what the app's player says it can do - which is
 * why the presses of that notification are answered by [AppSessionPlayer] with the app's own rules, and the
 * name under the controls is the name the app gave the file.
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
        openSession()
        carAudio = CarAudio(this) { device ->
            PhonePlayback.carAudioConnected(device, System.currentTimeMillis())
        }.follow()
    }

    /**
     * The session the phone's controls drive, stood up whether or not a file is on the player yet.
     *
     * It used to be built only when a player already existed, which meant it existed only after a person had
     * already pressed a row: the phone's Play had nothing to press, a headset's button went nowhere, and an
     * assistant asking for the app's sound was told that this app cannot do that yet. [PhonePlayback.playerFor]
     * makes the app's one player if it is not standing yet and hands back the very one every window is told
     * about, so the session is built on the player the first file goes onto rather than beside it, and the
     * phone has controls from the moment this service is standing.
     *
     * It is a function and not a line in [onCreate] because the service is also asked to stand by with a key
     * press riding on it (see [onStartCommand]) - and the session has to be there before the press is
     * answered, not after it.
     */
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
     * The service raised to stand by, usually by [MediaKeysReceiver]: a press of a headset's stem while this
     * app has no session is the one moment the app can be reached and cannot be found.
     *
     * Two things happen before the press is answered, and both are for the phone and not for the person.
     *
     * The session first, for the reason above. Then the notification the phone was promised: a service raised
     * from the background with `startForegroundService` is a service that has to show a notification within
     * seconds or be killed, and the session's own bar is not posted until something is playing - so a press
     * that found nothing loaded would take the process down with it. [standbyNotification] is that promise,
     * and the session's real bar replaces it at the same id the moment there is a recording to name.
     *
     * What the press is answered *by* is not here: [PhonePlayback.sessionKey] routes it to the five rules the
     * notification's controls already go through.
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        openSession()
        val asked = mediaKeyOf(intent)
        if (asked != null) {
            // The promise is kept quietly. A phone that will not let this app show the bar - the channel's
            // leave was refused, say - is a phone this app must not crash over: the press is answered
            // regardless, and the service goes the way the sound goes.
            runCatching { startForeground(NOTIFICATION_ID, standbyNotification()) }
            PhonePlayback.sessionKey(asked)
        }
        return super.onStartCommand(intent, flags, startId)
    }

    /**
     * The bar the phone is owed while the app is being asked to stand by, before there is a recording to
     * name: the app's own silent channel, the window behind it, and nothing else. The session's own bar -
     * made by [DefaultMediaNotificationProvider] out of what the player says - replaces it at this very id as
     * soon as a file is on the player, so a person who looks at the shade after a press that played something
     * sees the recording and not this line.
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
         * The ask [MediaKeysReceiver] makes of this service: stand by, and answer this key. The name is this
         * app's own and not `android.intent.action.MEDIA_BUTTON`, because the key has already been read and
         * answered in the app's terms by [MediaKeys] - what arrives here is a decision, not a key code.
         */
        const val ACTION_MEDIA_KEY = "mkd.ytmsd.phone.action.MEDIA_KEY"

        /** The key's name, spelled as [MediaKey] spells it. */
        const val EXTRA_MEDIA_KEY = "mkd.ytmsd.phone.extra.MEDIA_KEY"

        /** The app's name in its own bar - the name the phone's launcher shows, written here once. */
        private const val APP_NAME = "yt-msd"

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

/**
 * The media key [intent] asks [PlaybackService] to answer, and null for every other reason the service was
 * started.
 *
 * Out of the service and beside the constants it reads, so that the ask [MediaKeysReceiver] writes and the
 * answer this service reads can be put next to each other in a check - which is the only way to find out
 * that one of them changed its spelling, since a key that arrives unnamed is a key that does nothing, in a
 * car, in the dark.
 */
internal fun mediaKeyOf(intent: Intent?): MediaKey? =
    if (intent?.action != PlaybackService.ACTION_MEDIA_KEY) null
    else intent.getStringExtra(PlaybackService.EXTRA_MEDIA_KEY)?.let { named ->
        MediaKey.values().firstOrNull { it.name == named }
    }

