// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The sound, and the session it is playing in, in the one place that is not a window.
package mkd.ytmsd.phone

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import java.io.File
import kotlin.random.Random

/**
 * How long after a car's audio came up the app will put its own sound back once, in millis - see
 * [PhonePlayback.putSoundBackOnForCar].
 */
private const val CAR_ROUTE_WINDOW_MS = 2_500L

/**
 * The answers only a window has, which [PhonePlayback] asks for when it has to answer a press, and the
 * painting it hands back for a window to do.
 * A window registers itself as the stage in `onCreate` and hands itself back in `onDestroy`, the way
 * it hands back the reports it puts on the player.
 */
interface PlaybackStage {

    /** Where [track]'s file lies on this phone. The phone may not be holding it. */
    fun fileFor(track: Track): File

    /**
     * The session's number to stand on when [track] starts: its row on the tab being shown, or the
     * number the session is already standing on when the shuffle draws out of every chain tab.
     */
    fun standingFor(track: Track): Int

    /**
     * Stand the window on the session's [position]th file and play it.
     * False when the phone is not holding that file - and the window has said which file it could not
     * play by the time it answers.
     */
    fun playAt(position: Int): Boolean

    /**
     * Stand the window on a file the person held onto - the row they pressed and did not let go of -
     * and play it.
     * False when the phone is not holding that file, and the window has said which file it could not
     * play by the time it answers.
     * The default is a window that has no files of its own to stand on, which is what a check's stub of
     * a window is; the app's own window answers for real.
     */
    fun playHeld(held: HeldTrack): Boolean = false

    /**
     * The last file the person held onto has ended: the shuffle comes back, inside the chain named.
     * The chain is the one that last held file belongs to, because the files a person chose by hand are
     * one chain's or album's worth of listening, and a shuffle that carries on across every tab has
     * stopped answering what they asked for.
     */
    fun resumedShuffleOn(chainKey: String) = Unit

    /**
     * One file of the tab this window is showing, picked at random, put on the player - and the session
     * set walking that tab's rows, so the press that started something at random has a next to go to.
     * This is what a press of Play is on a phone with nothing standing and nothing held: the person is
     * looking at a tab of files and asked for sound, and which of the tab's files is the one thing they
     * did not say - so the phone picks one, out of the files the phone really holds (see [PlayPress.pick]).
     * False when the tab has no file the phone can start, and false for a window with no files of its
     * own to hand out, which is what a check's stub of a window is.
     */
    fun playRandomOfShownTab(): Boolean = false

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

    /** The bar's shuffle glyph, in the state the session is in now. */
    fun paintedShuffle(on: Boolean)
}

/**
 * The bar's Play, on a phone with nothing standing on the session.
 * The rule with no phone in it: the tab the person is looking at, and one of that tab's files at random.
 */
object PlayPress {

    /**
     * The file a press of Play starts when nothing is standing, nothing is held, and no row is checked:
     * one of [rows] that [onThePhone] says this phone can start, picked at random, and null when none of
     * them can be.
     * One of them at random, and not the first of them, because the first file of a folder is the same
     * first file on every press of the button - and a person pressing Play on a folder they have already
     * heard is not asking to hear its first file again.
     * Only a file the phone holds, because a press of Play that answers with "that file is not on the
     * phone yet" is a press that asked for sound and got an errand instead.
     */
    fun pick(rows: List<Track>, onThePhone: (Track) -> Boolean, random: Random = Random.Default): Track? =
        rows.filter(onThePhone).randomOrNull(random)
}

/** The phone's playing, owned by the process and not by the window. */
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
     * The phone's controls answer on a binder thread of their own, and the app's player is a player of
     * a thread with a message queue - a press that touches the player, paints a row, or writes a line
     * of the window is a press that belongs on the window's thread.
     */
    internal fun runOnMain(action: () -> Unit) {
        Handler(Looper.getMainLooper()).post(action)
    }

    /** "Show playback notification", as the phone was last told (see [ChainStore.playbackNotification]). */
    internal var notificationWanted: Boolean = ChainSettings.DEFAULT_PLAYBACK_NOTIFICATION

    /**
     * The folder the file that is playing lies in.
     * A chain's folder is named for the chain, and only the window has the chains; the session has the
     * names the bar walked and no way to name the folder they lie in.
     */
    private var playingFolder: File? = null

    /** The list the bar walks, and the numbers it stands on. The window reseeds it as its rows change. */
    val queue = PlayQueue(emptyList())

    /** The track standing on [queue]'s number, and the track that ended and can be replayed from the top. */
    var playingTrack: Track? = null
    var finishedTrack: Track? = null

    /**
     * The wall-clock time the phone last said a car's audio came up, and whether this app was the one
     * making sound at that moment.
     */
    private var carConnectedAt = 0L
    private var carRouteGuardArmed = false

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
     * The app leaving: let go of the sound, the session on the phone, and the service that was keeping
     * the sound alive with the window off the screen.
     * The files a person held onto go with it: an ask to hear something next is an ask of a playing, and
     * there is no playing to be next to any more.
     */
    internal fun putAway() {
        queue.held.clear()
        val held = player ?: run { stage = null; return }
        player = null
        app = null
        stage = null
        clearSessionForChecks()
        soundStopped()
        runCatching { held.release() }
    }

    /**
     * Put [file] on the player from its beginning, stand the session on [standingAt], and ask the phone
     * for the right to keep making the sound once this window is not the screen.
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
            window.say(PlaybackWords.notOnPhoneYet(track))
            return
        }
        playFile(track, file, window.standingFor(track))
    }

    /**
     * The bar's middle button, on a chain tab: replay a finished track from its top, then - when nothing
     * is standing on the session - start what the person asked for with their own hands: the files they
     * held onto, in the order they held them, then the row the window has checked, then one of the tab's
     * files at random. Then restart a player the phone has shut down, and pause or play the sound that
     * is on the player.
     */
    fun pressPlayPause() {
        finishedTrack?.let { startTrack(it); return }
        val current = playingTrack
        if (current == null) {
            // Nothing stands, so this press is an ask for something to hear - and the files the person
            // chose themselves are the files they held a row down for. They come up ahead of a checked
            // row and ahead of the tab's rows, in the order the line was filled: with nothing playing,
            // "play" is an ask of them and not of the tab the screen happens to be on.
            if (playHeldFirst()) return
            val picked = stage?.pickedTrack()
            if (picked == null) {
                // Nothing stands and no row is checked, which is a person who opened the app, looked at
                // a tab of files, and pressed Play. The tab answers - one of its own files, picked at
                // random - because the ask is "play something from here" and the only thing the press
                // does not say is which one (see [PlayPress.pick]).
                if (stage?.playRandomOfShownTab() == true) return
                stage?.say(PlaybackWords.nothingOnTab)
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
     * The bar's square, pressed: the cycle, said out loud.
     * The state is honoured when a track ends (see [trackFinished]); the press only says what the
     * square is set to now, exactly as the bar always did, and the window paints the square and writes
     * down the one state that outlives the phone.
     */
    fun pressStopAfter(): StopAfter {
        val armed = queue.cycleStopAfter()
        stage?.say(queue.stopAfterWords())
        return armed
    }

    /**
     * The track-end: honour "stop after current" first, then the files a person held onto, and move the
     * session on when neither has an answer.
     * The rule is answered with the window or without it.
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
        // A file somebody held a row down for comes up before the session's own next, and before a
        // shuffle's draw: it was chosen, and a choice outvotes an order.
        if (playHeldNext()) return
        val moved = queue.next()
        if (moved == null) {
            // The list ran out, which is a drive ending with nobody pressing Stop: the square the
            // person left armed comes back first, so the sentence about nothing coming after this one
            // is not the last thing the session did to the screen.
            putTheSquareBackFromTheCar()
            window?.say(PlaybackWords.noNext)
            return
        }
        if (window == null) {
            // No window to stand on the next row, which is not the same thing as no next row.
            startSessionTrack(moved)
            refreshSession()
            return
        }
        if (!window.playAt(moved)) {
            window.stoppedPlaying()
            soundStopped()
        }
    }

    /**
     * The next file a person held onto, put on the player in place of the session's own next.
     * Answers false when nobody is holding anything - and false, after giving the file up, when the
     * phone cannot start it: a file that is not on the phone is not a reason for a playing to stop, and
     * the session's own order carries on past it.
     * The shuffle's draw is not asked while anything is held, which is what "the shuffle waits" means:
     * a person who chose four files by hand is not asking for one of them to be drawn again between
     * them. The chain the last held file came out of is where the shuffle goes back to - those files are
     * one chain's worth of listening, and the shuffle is asked to carry on inside it.
     */
    fun playHeldNext(): Boolean {
        val wanted = queue.held.take() ?: return false
        val window = stage
        val started = if (window != null) window.playHeld(wanted) else startHeldTrack(wanted)
        if (!started) return false
        if (queue.held.isEmpty() && queue.shuffled) window?.resumedShuffleOn(wanted.chainKey)
        return true
    }

    /**
     * The files a person held onto, taken in the order they were held, until one of them goes onto the
     * player.
     * This is what a press of Play - and a car's arrival - starts when nothing is standing, because the
     * held files are the only ones on this phone somebody chose by hand: with nothing playing, "play" is
     * an ask of them and not of the tab the screen is showing or the tab a pick would draw from.
     * A held file this phone cannot start is given up exactly as it is at a track's end (see
     * [playHeldNext]), so a line of held files with one of them still at the host still ends with a
     * sound instead of a press that did nothing.
     * False when nobody is holding anything, and when nothing that is held can be started.
     */
    private fun playHeldFirst(): Boolean {
        while (!queue.held.isEmpty()) {
            if (playHeldNext()) return true
        }
        return false
    }

    /**
     * Put a held file on the player with no window to stand it on.
     * The file is looked for by the name the shuffle's pool gives it, so a file of a chain whose tab is
     * not the one the session last stood on is still found.
     */
    private fun startHeldTrack(wanted: HeldTrack): Boolean {
        val sound = player ?: return false
        val file = runningFileFor(wanted.key()) ?: return false
        queue.names.indexOf(wanted.key()).takeIf { it >= 0 }?.let { queue.selectAt(it) }
        playingTrack = wanted.track
        finishedTrack = null
        playingFolder = file.parentFile
        sound.play(file)
        namePlaying(wanted.track.name)
        soundStarted()
        return true
    }

    /**
     * Let go of the file and the decoder, and ask the phone for the notification to go with it.
     * The list keeps its rows and gives its front back: a Stop is the end of a playing, not the end of
     * a list, and the next Play is the first row of the tab again.
     */
    fun stopSound() {
        runCatching { player?.stop() }
        queue.reseed(queue.names)
        soundStopped()
    }

    /**
     * The phone's own Stop, pressed on the bar in the shade, the lock screen's controls, or a headset.
     * The sound, the notification and the service go with it.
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
     * Swiped up out of Recents: the task is gone, so the sound, the decoder and the service go with
     * it.
     * This is the rule the person set - the app is done, and its audio is done with it.
     */
    internal fun swipedAway() {
        queue.held.clear()
        val held = player ?: run { stage = null; return }
        // The drive ends with the task. There is no window left that cares about the square, but the
        // queue outlives the task - and a session left standing on "off" because a drive borrowed it is
        // a session that will tell the next window the square was never armed at all.
        putTheSquareBackFromTheCar()
        runCatching { held.release() }
        player = null
        app = null
        stage = null
        playingFolder = null
        clearSessionForChecks()
    }


    // -- the phone's own right to keep playing, and the phone's own controls ---------------

    /**
     * The sound has started, so ask the phone for the service that keeps it alive with the window off
     * the screen.
     * Only asked for when the person has asked for the notification: with the tick off the sound is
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
        // However the sound ended - the bar's Stop, the phone's own Stop, the notification's switch,
        // the app being put away - a car's drive ended with it, and the square goes back to whatever
        // the person had it on before the car came up.
        putTheSquareBackFromTheCar()
        val context = app ?: return
        serviceCommands += "stop"
        context.stopService(Intent(context, PlaybackService::class.java))
    }

    /**
     * "Show playback notification", pressed on the Settings page.
     * The sound keeps playing in the background either way - that is what the phone's audio rules make
     * possible, and a tick that stopped the sound would be a tick that stopped the music.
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
     * The press arrives on a binder thread of the session's and is posted to the app's main thread,
     * which is the thread the player belongs to.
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
     * The row a moved session lands on is a row of a window, so a press with a window open goes
     * through the window, which is what paints the row and takes the file out of the chain's folder.
     */
    internal fun sessionNext() = runOnMain {
        val window = stage
        // The notification's Next steps over the session's own order for the same reason the track-end
        // does: what the person held onto is still the thing they asked to hear next.
        if (playHeldNext()) {
            refreshSession()
            return@runOnMain
        }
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

    /**
     * A headset's single button, from a thread that is not the window's: whichever of the two the
     * sound is not doing.
     * It is the middle button's own rule - replay a finished file, fall back on the row the window has
     * checked, start one of the shown tab's files at random when neither answers, restart a player the
     * phone shut down, else pause or play - and not a new one.
     */
    internal fun sessionPlayPause() = runOnMain { pressPlayPause() }

    /**
     * A media key, from outside the app entirely: a headset's stem, a car's wheel, an assistant that
     * sends a key instead of pressing a session's control.
     */
    internal fun sessionKey(key: MediaKey) = when (key) {
        MediaKey.PLAY -> sessionPlay()
        MediaKey.PAUSE -> sessionPause()
        MediaKey.PLAY_PAUSE -> sessionPlayPause()
        MediaKey.NEXT -> sessionNext()
        MediaKey.PREVIOUS -> sessionPrevious()
        MediaKey.STOP -> sessionStopped()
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

    // -- the car ----------------------------------------------------------------------------

    /** Is this app the one making sound right now? */
    fun isMakingSound(): Boolean = player?.isMakingSound == true

    /** The phone says a Bluetooth audio device came up. */
    internal fun carAudioConnected(device: CarDevice, nowMillis: Long) = runOnMain {
        val context = app ?: return@runOnMain
        val store = ChainStore(context)
        if (!store.carAutoPlay()) return@runOnMain
        if (!CarAutoPlay.isCarAudio(device, store.carDevice())) return@runOnMain

        val playing = isMakingSound()
        carConnectedAt = nowMillis
        carRouteGuardArmed = playing
        val move = CarAutoPlay.decide(
            playing, playingTrack != null || finishedTrack != null, queue.size,
        )
        // The other half of the line [CarAudio] writes when the phone says a car came up: that one says
        // the broadcast arrived, and this one says what the app made of it. A person chasing "the car
        // never starts the music" cannot tell those two apart from the phone's screen, and the app is the
        // only one that knows which rule it answered with.
        Log.i("yt-msd", "car " + device.address + " -> " + move + " playing=" + playing +
            " queue=" + queue.size + " window=" + (stage != null))
        when (move) {
            // The phone moves media audio onto a sink as it comes up, and the player is built with
            // `USAGE_MEDIA` for that reason (see [PhonePlayer]). Re-preparing it here would be the app
            // putting a hole in a track the person was already hearing, to do a thing the phone has
            // already done.
            CarMove.KEEP_PLAYING -> Unit

            CarMove.RESUME_STANDING -> sessionPlay()

            // The row after the one the session stands on, or the front of the list when it stands on
            // the last - a person driving off is not asking for one track and silence.
            CarMove.CONTINUE_QUEUE -> startSessionTrack(
                if (queue.index + 1 < queue.size) queue.index + 1 else 0
            )

            CarMove.START_CHAIN -> if (!startForCar(context, store)) {
                stage?.say(CarAutoPlay.nothingForCarWords)
                return@runOnMain
            }
        }
        // The square is the drive's from this moment, however the drive began - including a sound the
        // phone has only just moved onto the car's speakers. A "once" the person armed in the house has
        // no business ending a folder half way into the drive, and they cannot reach the phone to
        // change it.
        holdTheSquareForTheCar()
        if (playing) return@runOnMain
        shuffleForTheCar()
        stage?.say(CarAutoPlay.startedWords)
    }

    /**
     * Stand the square off for the length of the drive, and paint it so the bar says what the session
     * will do.
     */
    private fun holdTheSquareForTheCar() {
        if (!queue.setAsideStopAfter()) return
        stage?.paintedStopAfter(queue.stopAfter)
    }

    /** The drive is over: put back the state the person left on the square, and paint it back with it. */
    private fun putTheSquareBackFromTheCar() {
        if (!queue.putBackStopAfter()) return
        stage?.paintedStopAfter(queue.stopAfter)
    }

    /**
     * The car's start, on a phone with nothing standing and no list to walk.
     * What the person held onto comes first, however the start is answered - those files are the ones
     * somebody chose. Then a window answers for the tab it is showing: the app open in the pocket is
     * still showing the tab the person last looked at, and a car is a reason to start listening there and
     * not in some other chain's folder. With no window to name a tab - the task swiped away, the app the
     * phone killed - the chain last played from answers instead, and a tab that has nothing on the phone
     * to start is answered the same way: a car is not a reason to come back with silence the phone could
     * have filled.
     */
    private fun startForCar(context: Context, store: ChainStore): Boolean =
        playHeldFirst() || stage?.playRandomOfShownTab() == true || startChainForCar(context, store)

    /**
     * Stand the session on the most recently played chain that has files on this phone, and start its
     * first one: the car's start for a phone with no window to say which tab it was on.
     */
    private fun startChainForCar(context: Context, store: ChainStore): Boolean {
        val root = File(context.filesDir, CHAINS_FOLDER)
        val withFiles = store.all()
            .sortedByDescending { it.lastPlayedAt }
            .map { chain -> chain to dev.ytmsd.protocol.Transfer.audioFiles(File(root, chain.folderName())) }
            .filter { it.second.isNotEmpty() }
        val picked = withFiles.firstOrNull() ?: return false
        val (chain, files) = picked
        val folder = File(root, chain.folderName())
        // The folder is stood on before the list is seeded, because a session with no window reads the
        // file behind a queue's name out of it (see [runningFileFor]) and has no other way of knowing
        // which chain's folder a name lies in.
        playingFolder = folder
        // The pool a car's shuffle draws out of is the person's own answer about tabs, read now: with
        // the tick on, the drive shuffles out of every chain this phone follows, and the chain last
        // played from is put at the front of the pool so the track the car starts is the one that lies
        // in the folder just stood on.
        queue.reseed(
            if (store.shuffleAcrossTabs()) {
                ShufflePool.keys(withFiles.flatMap { (rowed, rowedFiles) ->
                    rowedFiles.map { file -> PoolRow(rowed.key, Track(file.name, file.length(), "", file.name)) }
                })
            } else {
                files.map { it.name }
            }
        )
        startSessionTrack(0)
        return true
    }

    /**
     * The car's own rule, said once: what the car starts, it starts in shuffle order.
     * It is the car and not the person doing the pressing here, and a folder played in its own order
     * in a car is the same album heard the same way on every drive.
     */
    private fun shuffleForTheCar() {
        if (queue.shuffled) return
        queue.toggleShuffle()
        stage?.paintedShuffle(true)
    }

    /**
     * Put the app's own sound back, once, when the phone said the sound had nowhere to go in the moment
     * after a car came up.
     */
    internal fun putSoundBackOnForCar(nowMillis: Long) {
        if (!carRouteGuardArmed) return
        carRouteGuardArmed = false
        if (nowMillis - carConnectedAt !in 0..CAR_ROUTE_WINDOW_MS) return
        val held = player ?: return
        if (held.exo.playbackState == Player.STATE_ENDED) return
        held.resumeForCar()
    }

    // -- the phone's own play bar ------------------------------------------------------------

    /**
     * What the phone's bar says the playing is.
     * The phone takes the words off the session and not off the app's window - the shade, the lock
     * screen, a headset and an assistant have no view of ours to read.
     */
    private fun refreshSession() {
        player?.namePlaying(playingTrack?.name ?: "")
    }

    /** The file a name the session is standing on names, with no window standing anywhere. */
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
     * Say the file's name out to the phone, so the bar in the shade and the lock screen say *Lore -
     * Track 7* and not the name of the app.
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
        carConnectedAt = 0L
        carRouteGuardArmed = false
        playerFactoryForChecks = null
        serviceCommands.clear()
        clearSessionForChecks()
        queue.reseed(emptyList())
        queue.held.clear()
        if (queue.shuffled) queue.toggleShuffle()
        // Back before the square itself: a phone put back to never having played has no drive out
        // there, and a drive's hold would otherwise keep the square's own state from being put back to
        // off.
        queue.putBackStopAfter()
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
 * The player the phone's media session drives: the app's player, with the app's rules answering the
 * presses that come from the shade, the lock screen, a headset button or an assistant.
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

    /** What the phone is told this player can be asked to do. */
    override fun getAvailableCommands(): Player.Commands =
        super.getAvailableCommands().buildUpon().addAll(*THE_STEPS).build()

    /**
     * The same question, asked one command at a time.
     * A forwarding player asks the player it forwards to, which is the app's [ExoPlayer] - and that
     * player has only the one file on it, so it answers no.
     */
    override fun isCommandAvailable(command: Int): Boolean =
        THE_STEPS.any { it == command } || super.isCommandAvailable(command)

    /** The notification's Next, the lock screen's, and a headset's double press: the app's own list. */
    override fun seekToNext() {
        PhonePlayback.sessionNext()
    }

    /** The notification's Previous, and a headset's long press: the app's own list. */
    override fun seekToPrevious() {
        PhonePlayback.sessionPrevious()
    }

    /** The same step, as a controller that counts in media items asks for it. */
    override fun seekToNextMediaItem() {
        PhonePlayback.sessionNext()
    }

    /** The same step back, in the same spelling. */
    override fun seekToPreviousMediaItem() {
        PhonePlayback.sessionPrevious()
    }

    private companion object {

        /** The two steps the app takes over from the player it forwards to, in the two spellings each has. */
        val THE_STEPS = intArrayOf(
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        )
    }
}
