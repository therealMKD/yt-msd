// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
//
// The sound, and the session it is playing in, in the one place that is not a window.
//
// A phone destroys the window it is showing whenever it likes - to change its screen, its language, its
// font, its keyboard, its share of the screen - and from Android 11 it stops the audio of an app whose
// window is not on the screen at all, unless that app is running a foreground service of the audio kind.
// So the player, the queue, the file that is playing, the file that finished, the "stop after current"
// that is armed, and the rule "a track ended: play the next one, or stop" cannot live in a window. They
// live here, in the one owner the process has. The window is a reader of it: it paints from these fields,
// writes its presses into them, and hands [PhonePlayback] the answers only a window has - the row a person
// has checked, the folder a chain's file lies in, the line the words are written on.
//
// It is `PhonePlayback` and not `Playback` because the play bar's own state enum already owns that word
// (see [Playback] in `MainActivity.kt`), and an app with two things named `Playback` in one package is an
// app whose next reader cannot tell the sound from the button that paints it.
package dev.ytmsd.phone

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import java.io.File

/**
 * The answers only a window has, which [PhonePlayback] asks for when it has to answer a press, and the
 * painting it hands back for a window to do.
 *
 * A window registers itself as the stage in `onCreate` and hands itself back in `onDestroy`, the way it
 * hands back the reports it puts on the player. A window that is *stopped* - the person went to another
 * app, the shade came down, the phone was locked - is not registered away: it is alive, its views are
 * alive, and the session keeps advancing through it. A window that is *finished* - the task swiped away -
 * takes the sound with it, which is the rule the person set: swipe the app away and the sound goes.
 */
interface PlaybackStage {

    /** Where [track]'s file lies on this phone. The phone may not be holding it. */
    fun fileFor(track: Track): File

    /**
     * The session's number to stand on when [track] starts: its row on the tab being shown, or the number
     * the session is already standing on when the shuffle draws out of every chain tab.
     */
    fun standingFor(track: Track): Int

    /**
     * Stand the window on the session's [position]th file and play it. False when the phone is not holding
     * that file - and the window has said which file it could not play by the time it answers.
     */
    fun playAt(position: Int): Boolean

    /** The row the window has checked, which the bar's Play falls back on when nothing is playing. */
    fun pickedTrack(): Track?

    /** A sentence on the window's player line. */
    fun say(words: String)

    /** The window's line for the playing having ended on a file this phone cannot play. */
    fun stoppedPlaying()

    /** A file went onto the player: the row, the bar's strip, the phone's volume, the tab's recency. */
    fun startedPaint(track: Track)

    /** The session moved onto another file: the list's checked row. */
    fun movedPaint()

    /** The bar's square, in the state the session spent. */
    fun paintedStopAfter(state: StopAfter)
}

/**
 * The phone's playing, owned by the process and not by the window.
 *
 * The window's presses (see [pressPlayPause], [pressStopAfter], [startTrackFile]) and the phone's own
 * presses - the play bar in the shade, the lock screen's controls, a headset button, an assistant - all
 * arrive here, and the same rules answer all of them. The window is the only thing that comes and goes;
 * the player, the queue and the file standing on the queue's number do not.
 */
@OptIn(UnstableApi::class)
object PhonePlayback {

    /** The id the phone's own media session carries, and the id the checks read it back by. */
    const val SESSION_ID = "yt-msd-playback"

    /** The seam a check plays through, handed in by the view model's field of the same name. */
    internal var playerFactoryForChecks: ((Context) -> PhonePlayer)? = null

    /** The sound, which outlives every window. Created the first time a file is asked to play. */
    private var player: PhonePlayer? = null

    /** An application context to start and stop the phone's service with. */
    private var app: Context? = null

    /** The window showing the session, or null for the phone with no window looking at it. */
    internal var stage: PlaybackStage? = null

    /**
     * Post [action] on the app's main thread.
     *
     * The phone's controls answer on a binder thread of their own, and the app's player is a player of a
     * thread with a message queue - a press that touches the player, paints a row, or writes a line of the
     * window is a press that belongs on the window's thread. A press that arrives from the phone is posted
     * here before it touches anything.
     */
    internal fun runOnMain(action: () -> Unit) {
        Handler(Looper.getMainLooper()).post(action)
    }

    /** "Show playback notification", as the phone was last told (see [ChainStore.playbackNotification]). */
    internal var notificationWanted: Boolean = ChainSettings.DEFAULT_PLAYBACK_NOTIFICATION

    /**
     * The folder the file that is playing lies in.
     *
     * A chain's folder is named for the chain, and only the window has the chains; the session has the names
     * the bar walked and no way to name the folder they lie in. So the folder the last file was taken out of
     * is kept here, and it is what the phone's own presses - the shade's Next, a headset's double press -
     * read the next file out of when the window is gone.
     */
    private var playingFolder: File? = null

    /** The list the bar walks, and the numbers it stands on. The window reseeds it as its rows change. */
    val queue = PlayQueue(emptyList())

    /** The track standing on [queue]'s number, and the track that ended and can be replayed from the top. */
    var playingTrack: Track? = null
    var finishedTrack: Track? = null

    /** What the app has asked the phone's service to do, oldest first - the checks read it back. */
    internal val serviceCommands = mutableListOf<String>()

    /** The sound, made once and kept: the same player every window is told about (see [MainActivity.player]). */
    fun playerFor(context: Context, factory: ((Context) -> PhonePlayer)? = null): PhonePlayer {
        player?.let { return it }
        val made = (factory ?: playerFactoryForChecks ?: { PhonePlayer(it) })(context.applicationContext)
        player = made
        app = context.applicationContext
        return made
    }

    /** The sound as it stands, for a check that wants to know whether the decoder was let go. */
    internal fun playerForChecks(): PhonePlayer? = player

    /** The player the phone's media session is built on: null until a file has been asked to play. */
    internal fun sessionPlayer(): PhonePlayer? = player

    /**
     * The app leaving: let go of the sound, the session on the phone, and the service that was keeping the
     * sound alive with the window off the screen.
     */
    internal fun putAway() {
        val held = player ?: run { stage = null; return }
        player = null
        app = null
        stage = null
        clearSessionForChecks()
        soundStopped()
        runCatching { held.release() }
    }

    /**
     * Put [file] on the player from its beginning, stand the session on [standingAt], and ask the phone for
     * the right to keep making the sound once this window is not the screen.
     */
    fun playFile(track: Track, file: File, standingAt: Int) {
        val held = player ?: return
        queue.selectAt(standingAt)
        playingTrack = track
        finishedTrack = null
        playingFolder = file.parentFile
        stage?.startedPaint(track)
        held.play(file)
        namePlaying(track.name)
        soundStarted()
    }

    /** Put [track]'s own file on the player from its beginning, standing where this window stands it. */
    fun startTrack(track: Track) {
        val window = stage ?: return
        val file = window.fileFor(track)
        if (!file.isFile) {
            window.say("${track.name} is not on the phone yet - double-tap its row to take it.")
            return
        }
        playFile(track, file, window.standingFor(track))
    }

    /**
     * The bar's middle button, on a chain tab: replay a finished track from its top, fall back on the row
     * the window has checked when nothing is standing on the session, restart a player the phone has shut
     * down, and pause or play the sound that is on the player.
     */
    fun pressPlayPause() {
        finishedTrack?.let { startTrack(it); return }
        val current = playingTrack
        if (current == null) {
            val picked = stage?.pickedTrack()
            if (picked == null) {
                stage?.say(PlaybackWords.nothingPlaying)
                return
            }
            startTrack(picked)
            return
        }
        val held = player ?: return
        if (held.exo.playbackState == Player.STATE_IDLE) {
            startTrack(current)
            return
        }
        if (held.exo.isPlaying) held.pause() else held.exo.playWhenReady = true
        soundStarted()
    }

    /**
     * The bar's square, pressed: the cycle, said out loud. The state is honoured when a track ends (see
     * [trackFinished]); the press only says what the square is set to now, exactly as the bar always did,
     * and the window paints the square and writes down the one state that outlives the phone.
     */
    fun pressStopAfter(): StopAfter {
        val armed = queue.cycleStopAfter()
        stage?.say(queue.stopAfterWords())
        return armed
    }

    /**
     * The track-end: honour "stop after current" first, and move the session on when it is not armed.
     *
     * The rule is answered with the window or without it. With no window the sound keeps playing to the end
     * of the file and the session moves on; the queue is the process's, so the walking of the list does not
     * need a screen. A "once" spent with no window looking spends itself all the same, and the bar's square
     * is painted from here so the next window paints the state the session is in.
     */
    fun trackFinished() {
        val finished = playingTrack ?: return
        finishedTrack = finished
        val window = stage
        val armed = queue.stopAfter
        if (queue.shouldStopAfterCurrent()) {
            window?.paintedStopAfter(queue.stopAfter)
            window?.say(if (armed == StopAfter.ALWAYS) PlaybackWords.stoppedAfterAlways
            else PlaybackWords.stoppedAfterOnce)
            stopSound()
            return
        }
        val moved = queue.next()
        if (moved == null) {
            window?.say(PlaybackWords.noNext)
            return
        }
        if (window == null) {
            soundStopped()
            return
        }
        if (!window.playAt(moved)) {
            window.stoppedPlaying()
            soundStopped()
        }
    }

    /**
     * Let go of the file and the decoder, and ask the phone for the notification to go with it.
     *
     * The list keeps its rows and gives its front back: a Stop is the end of a playing, not the end of a
     * list, and the next Play is the first row of the tab again.
     */
    fun stopSound() {
        runCatching { player?.stop() }
        queue.reseed(queue.names)
        soundStopped()
    }

    /**
     * The phone's own Stop, pressed on the bar in the shade, the lock screen's controls, or a headset.
     *
     * The sound, the notification and the service go with it. The row the person was standing on stays where
     * it was standing - a Stop is not a move to another file - and the bar says who stopped the playing,
     * which is the sentence a person needs when the music stopped and they did not press anything.
     */
    internal fun sessionStopped() {
        runOnMain {
            stopSound()
            playingTrack?.let { finishedTrack = it }
            playingTrack = null
            val window = stage
            if (window != null) {
                queue.reseed(queue.names)
                window.movedPaint()
                window.say(STOPPED_BY_PHONE)
            }
            refreshSession()
        }
    }

    /** What the window's player line says when the phone's own bar stopped the playing. */
    const val STOPPED_BY_PHONE = "Play pressed stop - the app is not playing on the phone right now."

    /**
     * Swiped up out of Recents: the task is gone, so the sound, the decoder and the service go with it.
     * This is the rule the person set - the app is done, and its audio is done with it.
     */
    internal fun swipedAway() {
        val held = player ?: run { stage = null; return }
        runCatching { held.release() }
        player = null
        app = null
        stage = null
        playingFolder = null
        clearSessionForChecks()
    }


    // -- the phone's own right to keep playing, and the phone's own controls ---------------

    /**
     * The sound has started, so ask the phone for the service that keeps it alive with the window off the
     * screen. Only asked for when the person has asked for the notification: with the tick off the sound is
     * the window's, the window is what is playing it, and the app shows nothing in the shade.
     */
    fun soundStarted() {
        val context = app ?: return
        if (!notificationWanted) return
        serviceCommands += "start"
        ContextCompat.startForegroundService(context, Intent(context, PlaybackService::class.java))
    }

    /** The sound has stopped, so the service and its notification go with it. */
    internal fun soundStopped() {
        val context = app ?: return
        serviceCommands += "stop"
        context.stopService(Intent(context, PlaybackService::class.java))
    }

    /**
     * "Show playback notification", pressed on the Settings page.
     *
     * The sound keeps playing in the background either way - that is what the phone's audio rules make
     * possible, and a tick that stopped the sound would be a tick that stopped the music. What the tick
     * chooses is whether the phone shows the controls: off writes the setting off, takes the notification
     * down, and stops the service that was holding the sound open.
     */
    fun setNotificationWanted(context: Context?, on: Boolean) {
        notificationWanted = on
        val held = app ?: context ?: return
        app = held
        if (!on) {
            soundStopped()
            return
        }
        if (player?.exo?.isPlaying == true) soundStarted()
    }

    // -- the presses that come from outside the window --------------------------------------

    /**
     * The notification, the lock screen, a headset button: Play.
     *
     * The press arrives on a binder thread of the session's and is posted to the app's main thread, which is
     * the thread the player belongs to.
     */
    internal fun sessionPlay() = runOnMain {
        val held = player ?: return@runOnMain
        if (playingTrack == null && finishedTrack == null) {
            pressPlayPause()
            return@runOnMain
        }
        if (held.exo.playbackState == Player.STATE_IDLE) {
            playingTrack?.let { startTrack(it) }
            return@runOnMain
        }
        held.exo.playWhenReady = true
        soundStarted()
    }

    /** The notification, the lock screen, a headset button: Pause. */
    internal fun sessionPause() = runOnMain { player?.pause() }

    /**
     * The notification's Next, and a headset's double press: the same rule the bar's Next follows.
     *
     * The row a moved session lands on is a row of a window, so a press with a window open goes through the
     * window, which is what paints the row and takes the file out of the chain's folder. With no window the
     * session is still the process's, the queue is still walked, and the file lies where it lay - so the
     * sound is put on the next file here, and a person walking out of a room with the phone in their pocket
     * walks the list and not just the one track.
     */
    internal fun sessionNext() = runOnMain {
        val window = stage
        val moved = queue.next()
        if (moved == null) {
            window?.say(PlaybackWords.noNext)
            return@runOnMain
        }
        if (window == null) startSessionTrack(moved) else playThroughWindow(moved)
        refreshSession()
    }

    /** The notification's Previous: the same rule the bar's Previous follows. */
    internal fun sessionPrevious() = runOnMain {
        val window = stage
        val moved = queue.previous()
        if (moved == null) {
            window?.say(PlaybackWords.noPrevious)
            return@runOnMain
        }
        if (window == null) startSessionTrack(moved) else playThroughWindow(moved)
        refreshSession()
    }

    /** Stand the window on the session's [position]th file, and paint the row it lands on. */
    private fun playThroughWindow(position: Int) {
        val window = stage ?: return
        if (!window.playAt(position)) window.stoppedPlaying() else window.movedPaint()
    }

    /** Put the session's [position]th file on the player, with no window to stand it on. */
    private fun startSessionTrack(position: Int) {
        val held = player ?: return
        val named = queue.names.getOrNull(position) ?: return
        val file = runningFileFor(named) ?: run {
            stopSound()
            return
        }
        queue.selectAt(position)
        playingTrack = Track(named, 0L, "", named)
        finishedTrack = null
        playingFolder = file.parentFile
        held.play(file)
        namePlaying(ShufflePool.nameOf(named))
        soundStarted()
    }

    // -- the phone's own play bar ------------------------------------------------------------

    /**
     * What the phone's bar says the playing is.
     *
     * The phone takes the words off the session and not off the app's window - the shade, the lock screen, a
     * headset and an assistant have no view of ours to read. A file that was named is a file with its name
     * under the controls; a session that stopped is a session that says so, and the bar goes blank with it.
     */
    private fun refreshSession() {
        player?.namePlaying(playingTrack?.name ?: "")
    }

    /**
     * The file a name the session is standing on names, with no window standing anywhere.
     *
     * The folder the file that was playing lies in is kept for exactly this moment: the names the bar walked
     * are the names of that folder's tab, so a shuffle's Next with the screen off is a step along the row
     * the person was looking at. A name whose file is not in that folder is looked for among the chain
     * folders the app has, because a shuffle that crossed tabs crossed into another PC's folder, and a
     * chain's folder is named for the chain and not for the file. A file that is nowhere is a file the app
     * does not play, and stops.
     */
    private fun runningFileFor(named: String): File? {
        val context = app ?: return null
        val fileName = ShufflePool.nameOf(named)
        playingFolder?.let { folder -> File(folder, fileName).takeIf { it.isFile } }?.let { return it }
        return File(context.filesDir, CHAINS_FOLDER).listFiles()
            ?.asSequence()
            ?.filter { it.isDirectory }
            ?.map { File(it, fileName) }
            ?.firstOrNull { it.isFile }
    }

    /**
     * Say the file's name out to the phone, so the bar in the shade and the lock screen say *Lore - Track 7*
     * and not the name of the app.
     *
     * The phone's controls take the words off the session and not off our window - the shade, the lock
     * screen, a headset and an assistant have no view of ours to read.
     */
    private fun namePlaying(name: String) {
        player?.namePlaying(name)
    }

    // -- for the checks ---------------------------------------------------------------------

    /** Put the process's playing back to a phone that has never played, with nothing asked of the service. */
    internal fun resetForChecks() {
        player?.let { runCatching { it.release() } }
        player = null
        app = null
        stage = null
        playingFolder = null
        playingTrack = null
        finishedTrack = null
        playerFactoryForChecks = null
        serviceCommands.clear()
        clearSessionForChecks()
        queue.reseed(emptyList())
        if (queue.shuffled) queue.toggleShuffle()
        queue.restoreStopAfter(StopAfter.OFF)
        notificationWanted = ChainSettings.DEFAULT_PLAYBACK_NOTIFICATION
    }

    /** The service the checks say the app has asked for, in the order it was asked for. */
    internal fun serviceCommandsForChecks(): List<String> = serviceCommands.toList()

    /** "Show playback notification", as the process has it. */
    internal fun notificationWantedForChecks(): Boolean = notificationWanted

    /** Where the app keeps a chain's files, under its own files folder, as the phone's sync keeps them. */
    private const val CHAINS_FOLDER = "yt-msd/chains"

    /** The session the phone is holding, for the check that wants to read the controls back. */
    internal var sessionForChecks: MediaSession? = null

    private fun clearSessionForChecks() {
        sessionForChecks = null
    }
}

/**
 * The player the phone's media session drives: the app's player, with the app's rules answering the presses
 * that come from the shade, the lock screen, a headset button or an assistant.
 *
 * A forwarding player is what the media session wants and what the app has: every reading a control does -
 * the state, the name under the controls, the duration - goes straight to the app's [ExoPlayer], and only
 * the presses are answered here. Each press is handed to [PhonePlayback], which is where the app's rules
 * live: the shuffle, the row, the stop-after-current, the notification and the service. A press that came
 * from the shade is a press that moves the same list and paints the same row as the same press on the bar.
 *
 * Next and Previous are the bar's, and stay the bar's. The app's player holds one file at a time and the
 * list it walks is the process's list; the media session of the media3 this app is built on offers the two
 * to a player only through an interface that build does not have, so the arrows that walk the chain are the
 * app's arrows, and the phone's bar gets the controls the app's player really has.
 *
 * The session answers on a binder thread of its own. Every answer here is posted to the app's main thread
 * by [PhonePlayback.runOnMain], which is where the player, the row and the window's line belong.
 */
@OptIn(UnstableApi::class)
internal class AppSessionPlayer(private val inner: ExoPlayer) : ForwardingPlayer(inner) {

    /** The app's Play: the bar's rule, from a thread that is not the window's. */
    override fun play() {
        PhonePlayback.sessionPlay()
    }

    /** The app's Pause. */
    override fun pause() {
        PhonePlayback.sessionPause()
    }

    /** The phone's Stop, which is the app's Stop at once - the sound, the row, and the service. */
    override fun stop() {
        PhonePlayback.sessionStopped()
    }
}



