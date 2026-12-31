// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// What the phone knows about its chains and what it is doing about them. Every decision a phone makes -
// which address to ask, which chain to name, which file to take, whether a chain's sync is allowed to run
// on a timer - lives here in plain Kotlin, and no view exists in this file: the window is a small reader
// of these flows, and this is the part that is testable without a window.
//
// The shape is the desktop's, because a person who uses both is one person. A chain is a record with a
// name, a pause, a binding and a quality; a card's Force Sync is an order and a timer's pass is a
// request; a chain's files live in one folder per chain; and nothing runs on the window's own thread,
// which is what the desktop's `SyncClientWorker` is for and what the single-thread [work] below is for.
//
// The web is asked two more things, and both are asked off the sync worker, inside the timeouts: the
// YouTube search's engine (a CPython process and not a socket, see [YouTubeExtractor], and its own thread
// in [youtubeWork]) and the album cover of the file that just started playing (see [requestCover],
// [CoverCache] and [MusicBrainzCoverSource], and [coverWork]). Neither is ever asked on the window's
// thread, and neither waits behind a chain's pull.
package mkd.ytmsd.phone

import android.content.Context
import android.util.Log
import dev.ytmsd.protocol.Lan
import dev.ytmsd.protocol.Protocol
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One row of a host's file list, and where its copy sits on this phone.
 *
 * [local] is the file this phone holds for the host's [name], and it is the host's own name: the phone
 * files a full copy and a small copy under one name, `title.mp3`, because a chain's folder is the host's
 * folder and a suffix on a copy is a second name for a recording the person can already see on the PC.
 * It is computed from [ChainSync.phoneName] rather than remembered, because the name is a rule, and a row
 * that remembered a name would be a row that could be out of date with it.
 *
 * [heldBytes] is what this phone is holding for the host's file at the moment the row was built: the
 * phone's own bytes, and `0` when the phone is not holding it at all. It is in the row, and not read by
 * the window off the disk at paint time, because a row is the list's state: a sync that got three files
 * down has three rows with bytes in them, and the list that says so is the list the window paints. A
 * window that read the disk while painting was a window that painted what it last felt like - a list that
 * fills up row by row needed the row to carry the fact.
 */
data class Track(
    val name: String,
    val size: Long,
    val sha256: String,
    val local: String,
    val heldBytes: Long = 0L,
    /**
     * What the copy on this phone says about itself: the artist and title its tags carry, and how long it
     * plays. Read by the view model when the row was built, for the same reason the bytes are in the row -
     * the window is not on the disk at paint time. A row of a file the phone is not holding carries
     * nothing, because there is nothing on this phone to read.
     */
    val tags: FileTags = FileTags(),
) {

    /** Is this track's copy on this phone right now? */
    fun isOnPhone(folder: File): Boolean = File(folder, local).isFile

    /** Is the copy on this phone, as the row that was built from the phone's folder knows it? */
    val isOnPhone: Boolean get() = heldBytes > 0L
}

/**
 * The rows in the order a person reads a list of files: the alphabet, by the name on the file.
 *
 * This is the one place a list of rows is ordered, and it is applied wherever rows are built - a chain's
 * tab, the list a sync is filling up file by file, the repaint that follows a tag read - because a row's
 * order used to be whichever order it happened to arrive in. A host's `GET_INDEX` answer came in the
 * host's order, the phone's own folder came in the phone's, and the files a chain holds that the host no
 * longer names were hung off the end of both: so one chain's tab changed order under a person's fingers
 * when a sync repainted it, and a file whose name began with "A" could sit at the bottom of the screen.
 *
 * It is the file's own name that decides the order, and not the words the file's tags make of it, because
 * the tags arrive a moment after the rows do (`warmTags`): a list that re-sorted itself while a thousand
 * files were being opened is a list whose rows moved out from under a finger already resting on one.
 *
 * Case does not decide the order, which is the rule the desktop already sorts its own index by
 * (`sorted(files, key=lambda p: p.name.lower())` in `sync/transfer.py`), and a tie is broken by the name
 * as it lies so the same two files come out the same way round every time.
 */
internal fun alphabetical(rows: List<Track>): List<Track> =
    rows.sortedWith(compareBy({ it.name.lowercase() }, { it.name }))

/** A chain a scan answered, as the Add Chain page lists it. */
data class ChainCard(val chain: FoundChain, val label: String)

/**
 * The kind of a status message, which is the colour the window paints it in - the desktop writes its sync
 * messages in three colours and the phone takes the same three: a finished sync in green, a failure in red,
 * and everything that is only information in grey.
 */
enum class StatusKind { SUCCESS, ERROR, INFO }

/**
 * The words the window shows in its status lines, and the colour they are written in.
 *
 * The status was once a plain string; a colour has to travel with the words, because the same line says a
 * sync finished, a sync failed, and "Taking …" - and only the message knows which of those it is.
 */
data class StatusMessage(val text: String, val kind: StatusKind)

class SyncViewModel : ViewModel() {

    private val work = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "yt-msd-phone").apply { isDaemon = true }
    }

    /** Whether the window has already started this view model. See [init]: the window's `onCreate` is not one. */
    private var initialized = false

    /** A check counts the times a window asked the view model to start it. The answer it expects is one. */
    internal var initCallsForChecks = 0

    /** A check reads the connection this view model is working through, and the count says it is the same one. */
    internal fun syncForChecks(): PhoneSync? = sync

    private val _chains = MutableStateFlow<List<PhoneChain>>(emptyList())
    val chains: StateFlow<List<PhoneChain>> = _chains.asStateFlow()

    private val _status = MutableStateFlow(StatusMessage("Nothing asked yet.", StatusKind.INFO))
    val status: StateFlow<StatusMessage> = _status.asStateFlow()

    /**
     * Say a thing in the status lines, and colour it by what the words are about.
     *
     * The message is given the colour the desktop gives the same kind of words - the three colours [kind]
     * stands for - and when the caller has not named a kind, [classify] reads the answer off the words,
     * so every place that says something in the app's own voice colours it the way the desktop would.
     */
    private fun setStatus(text: String, kind: StatusKind = classify(text)) {
        _status.value = StatusMessage(text, kind)
    }

    /** The colour the desktop gives a message, read off the words it is written in. */
    private fun classify(text: String): StatusKind {
        val words = text.lowercase()
        val failure = listOf(
            "fail", "not on the phone", "no chain", "is not a port", "is syncing already",
            "left as it is", "name this chain first", "type the host's address",
            "a sync code is the four digits",
        )
        val finished = listOf(
            "updated", "removed", "up to date", "downloaded", "is on the phone", "already on the phone",
        )
        return when {
            failure.any { words.contains(it) } -> StatusKind.ERROR
            finished.any { words.contains(it) } -> StatusKind.SUCCESS
            else -> StatusKind.INFO
        }
    }

    private val _tracks = MutableStateFlow<List<Track>>(emptyList())
    val tracks: StateFlow<List<Track>> = _tracks.asStateFlow()

    private val _found = MutableStateFlow<List<ChainCard>>(emptyList())
    val found: StateFlow<List<ChainCard>> = _found.asStateFlow()

    private val _interval = MutableStateFlow(ChainSettings.DEFAULT_INTERVAL_MINUTES)
    val intervalMinutes: StateFlow<Int> = _interval.asStateFlow()

    /**
     * Whether this phone shows the numbers behind its words.
     *
     * A flow and not a field the window reads, because a press of it changes what the rows, the cards and
     * the next sync line say without changing any value behind them: the window watches this and repaints
     * what it had painted from the other flows.
     */
    private val _developer = MutableStateFlow(ChainSettings.DEFAULT_DEVELOPER_MODE)
    val developerMode: StateFlow<Boolean> = _developer.asStateFlow()

    /** The chain a sync is running on right now, so its card can say so and no pass starts it twice. */
    private val _syncing = MutableStateFlow<String?>(null)
    val syncingKey: StateFlow<String?> = _syncing.asStateFlow()

    /**
     * The chains that were ordered to sync and are waiting for the phone's one sync thread, in the order they
     * were ordered.
     *
     * A phone syncs one chain at a time (see [syncChain]), so an order that arrives while a chain is pulling
     * is not refused - it waits its turn on the same worker and runs when the pull in front of it is done.
     * That is the honest answer, and it is an answer a person cannot see unless it is said: without this list
     * a second Force Sync looks like a press that did nothing at all, on a card that says nothing is syncing.
     */
    private val _queued = MutableStateFlow<List<String>>(emptyList())
    val queuedSyncs: StateFlow<List<String>> = _queued.asStateFlow()

    /**
     * The number of the current run of syncs.
     *
     * Every sync is queued under the number the phone was on when it was ordered, and a sync whose number
     * is no longer the phone's number does not start. [cancelRunningSyncs] is the only thing that moves
     * the number, which is what makes a cancel reach the chains queued behind a slow one and leave the
     * next check free to queue syncs again.
     */
    private val syncPass = java.util.concurrent.atomic.AtomicLong(0L)

    /** The chain whose list the player page is showing. The player plays one chain's files at a time. */
    private val _playing = MutableStateFlow<PhoneChain?>(null)
    val playingChain: StateFlow<PhoneChain?> = _playing.asStateFlow()

    // -- the player's tabs ---------------------------------------------------------------

    /**
     * The player's tabs: one per chain, and the YouTube search tab.
     *
     * A phone's chain list *is* the list of the machines its songs come from, so the player's tabs are the
     * chains in the order the cards are in and nothing else. A player that showed one undifferentiated
     * list across two PCs could not tell a person which machine the file they are about to Take is on, and
     * a tab strip is the shape of a chain list that fits on a phone. See [PlayerTabs].
     */
    private val _tabs = MutableStateFlow(PlayerTabs.tabsFor(emptyList()))
    val tabs: StateFlow<List<PlayerTab>> = _tabs.asStateFlow()

    /**
     * The chain tabs the person pinned with a long press, in the order they pinned them.
     *
     * The player's tabs are ordered by recency; a pinned tab overrides recency and sits at the front of the
     * strip. The pinned keys are kept so a phone restarted comes back with the same tabs pinned. See
     * [PlayerTabs.orderByRecency].
     */
    private val _pinned = MutableStateFlow<List<String>>(emptyList())
    val pinnedTabs: StateFlow<List<String>> = _pinned.asStateFlow()

    /**
     * What the player page's search field has typed. An empty string shows every row of the tab; a typed
     * string narrows the tab to the rows whose name contains it, without regard to case. See [TrackFilter].
     */
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    /** "Stop after current" left on "always" the last time this phone ran. */
    private val _stopAfterAlways = MutableStateFlow(false)
    val stopAfterAlways: StateFlow<Boolean> = _stopAfterAlways.asStateFlow()

    /**
     * Whether shuffle draws its Next out of every chain tab's files, or out of the tab it is standing on.
     *
     * Off, and off for a phone that has never been asked: the person who puts on a chain is listening to
     * that chain, so crossing into another PC's files has to be the thing they asked for. The YouTube search
     * tab is never in the pool - its rows are not files this phone is holding. See [ChainStore.shuffleAcrossTabs]
     * and [shuffleRowsAcrossTabs].
     */
    private val _shuffleAcrossTabs = MutableStateFlow(ChainSettings.DEFAULT_SHUFFLE_ACROSS_TABS)
    val shuffleAcrossTabs: StateFlow<Boolean> = _shuffleAcrossTabs.asStateFlow()

    /**
     * Whether the phone shows this app's play bar while the app is not its screen.
     *
     * On, and on for a phone that has never been asked: the strip in the shade is where a person finds the
     * Next on a phone in a pocket, and a phone that has never been told no has never been told no. It is a
     * flow because the window watches it and hands the answer to [PhonePlayback], which is the owner of the
     * sound and of the service the sound is kept alive by. See [ChainStore.playbackNotification].
     */
    private val _playbackNotification = MutableStateFlow(ChainSettings.DEFAULT_PLAYBACK_NOTIFICATION)
    val playbackNotification: StateFlow<Boolean> = _playbackNotification.asStateFlow()

    /**
     * Whether this phone keeps the album covers it fetched.
     *
     * The keeping is not the asking: a phone with this off asks for a cover the moment a file starts and
     * forgets the answer when the screen moves on, and a phone with it on is a phone that has the cover of
     * every track it has ever played - in a car, in a basement, with no signal to fetch it with. The window
     * watches this flow the way it watches the rest of the phone's answers. See [ChainStore.albumArtCache]
     * and [setAlbumArtCache].
     */
    private val _albumArtCache = MutableStateFlow(ChainSettings.DEFAULT_ALBUM_ART_CACHE)
    val albumArtCache: StateFlow<Boolean> = _albumArtCache.asStateFlow()

    /**
     * Whether this car's arrival may start this phone playing.
     *
     * Off, and off for a phone that has never been asked - the one setting on this page whose default is no,
     * because it is the only one that lets the app make a sound nobody pressed (see [ChainStore.carAutoPlay]).
     * It is a flow so the window can watch it the way it watches the rest of the phone's answers, and so the
     * switch can follow the phone's answer to its Bluetooth rather than the person's press of it.
     */
    private val _carAutoPlay = MutableStateFlow(ChainSettings.DEFAULT_CAR_AUTO_PLAY)
    val carAutoPlay: StateFlow<Boolean> = _carAutoPlay.asStateFlow()

    /**
     * Which of this phone's devices the person says is its car - its address, and "" for any device the phone
     * says is car audio. The name beside it is for the Settings page's line and nothing else.
     */
    private val _carDevice = MutableStateFlow(CarAutoPlay.ANY_CAR)
    val carDevice: StateFlow<String> = _carDevice.asStateFlow()

    private val _carDeviceName = MutableStateFlow("")
    val carDeviceName: StateFlow<String> = _carDeviceName.asStateFlow()

    /**
     * The cover of the recording the bar is standing on.
     *
     * The bytes are the Cover Art Archive's 250 px picture exactly as it arrived, and the count is the bar's
     * paint request - the same shape [streamRequest] is. A window rebuilt for a rotation repaints the cover
     * it is handed and does not ask the web for it a second time; a bar told to paint the same cover twice
     * paints the same picture.
     */
    private val _cover = MutableStateFlow<Cover?>(null)
    val cover: StateFlow<Cover?> = _cover.asStateFlow()

    /** The bytes the cover cache is holding, for the Settings page to write beside the switch. */
    private val _albumArtBytes = MutableStateFlow(0L)
    val albumArtBytes: StateFlow<Long> = _albumArtBytes.asStateFlow()

    /** How many covers those bytes are. */
    private val _albumArtCount = MutableStateFlow(0)
    val albumArtCount: StateFlow<Int> = _albumArtCount.asStateFlow()

    /**
     * Every byte of music the chains' folders are holding on this phone, across every chain.
     *
     * Published and not read on the spot, for the reason the cache's two numbers above are published: the number
     * is a walk of every chain's folder, and a Settings page that walked a disk to write a label is a window that
     * stops on a disk to write a label. [measureDataOnPhone] does the walk and puts the answer here; the window
     * paints what it finds.
     */
    private val _dataBytes = MutableStateFlow(0L)
    val dataBytes: StateFlow<Long> = _dataBytes.asStateFlow()

    /** How many files those bytes are. */
    private val _dataFiles = MutableStateFlow(0)
    val dataFiles: StateFlow<Int> = _dataFiles.asStateFlow()

    /** The covers this phone has fetched, under the artist and the title it fetched them for. */
    private var coverCache: CoverCache? = null

    /**
     * The services a cover is looked up with, built the first time one is wanted and kept from then on.
     *
     * Kept because the pacing each service is asked at is a rate, and a rate is measured between the asks of
     * one caller: a chain built afresh for every track is a chain that has forgotten it asked Apple a moment
     * ago, which is the one way a phone gets itself an answer of `429` instead of a picture.
     */
    private var coverSources: CoverSource? = null

    /**
     * The thread the web is asked on for a cover, and nothing else.
     *
     * It is deliberately not [work]. That thread is a chain's sync, a YouTube search running a CPython
     * process, and a stream address being resolved - any one of which takes seconds, and not one of which has
     * anything to do with the picture of the track a person has just pressed play on. A cover queued behind
     * them is a cover that arrives after the chorus started, which is what this thread is here to stop.
     */
    private val coverWork = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "yt-msd-cover").apply {
            isDaemon = true
            // A thread that dies with nobody listening takes the whole app down with it, and no picture is
            // worth a person's song. Whatever escapes the ask's own catching is written here and let go, so
            // the cover thread is the one thing in this app that is allowed to be wrong.
            setUncaughtExceptionHandler { _, broken ->
                Log.e(MusicBrainz.TAG, "cover ask died and was survived: $broken")
            }
        }
    }

    /**
     * The thread a folder is walked on to answer "how much is on this phone".
     *
     * It is deliberately not [work], for the cover thread's reason in a different shape: that thread is a
     * chain's sync - a pull that can run for minutes - and the number a person opens the Settings page to read
     * has nothing to do with whether the pull in front of it has finished. A measurement queued behind a sync
     * is a Settings page that says nothing until the sync is over.
     */
    private val meterWork = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "yt-msd-meter").apply {
            isDaemon = true
            setUncaughtExceptionHandler { _, broken ->
                Log.e(MusicBrainz.TAG, "data measurement died and was survived: $broken")
            }
        }
    }

    /**
     * The thread a search for chains is asked on, and nothing else.
     *
     * It is deliberately not [work], for the measurement thread's reason in the place a person notices most.
     * [work] is a chain's sync - a pull of a folder that runs for minutes - and a person who presses Scan
     * while another chain is pulling is a person who wants to know what else on the network they could add
     * right now. A search queued behind that pull answers when the pull is over, which looks exactly like a
     * Scan that does not work: the chain the person can reach by typing the address never comes up in the
     * list they pressed Scan to read. Nothing a search does is shared with a sync - [PhoneSync.scan] opens
     * its own probe sockets and reads none of the connection a sync is pulling over - so the two threads have
     * no reason to wait for one another.
     */
    private val scans = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "yt-msd-scan").apply {
            isDaemon = true
            setUncaughtExceptionHandler { _, broken ->
                Log.w("yt-msd", "chain search died and was survived: $broken")
            }
        }
    }

    /**
     * The thread a YouTube search is asked on, and the address of one of its results, and nothing else.
     *
     * It is deliberately not [work], for the chain search's reason in the one place a person finds out
     * fastest. [work] is a chain's sync - a pull of a folder that runs for minutes - and a person who types
     * into the search field while another chain is pulling is a person who wants rows to tap right now.
     * A search queued behind that pull paints "Searching YouTube ..." and paints nothing else until the
     * pull is over, and the row press below it waits the same wait: together they are exactly what a broken
     * search looks like, which is what this phone was found doing. Nothing a search does is shared with a
     * sync - [YouTubeExtractor] starts its own process and asks the radio, and reads none of the connection
     * a sync is pulling over - so the two threads have no reason to wait for one another.
     */
    private val youtubeWork = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "yt-msd-youtube").apply {
            isDaemon = true
            setUncaughtExceptionHandler { _, broken ->
                Log.w("yt-msd", "YouTube ask died and was survived: $broken")
            }
        }
    }

    /**
     * The worker a chain's sync runs on, so a check can stand a long job in front of it and ask whether
     * something a person pressed is still answered during it (see [scans] and [youtubeWork]).
     */
    internal val syncWorkerForChecks: ExecutorService get() = work

    /**
     * The addresses a search asks, when a check has named them.
     *
     * Null is the networks this phone is on, which is what a person pressing Scan is asking for. A check
     * names one address instead, for the reason written at the top of `SyncViewModelTest`: a check that
     * walked this machine's subnet would be a check that passed or failed on what is plugged into it.
     */
    internal var scanTargetsForChecks: List<String>? = null

    /**
     * The ports a search asks, when a check has named them.
     *
     * A check names the one port the host it stands in front of is listening on: a host in a check is bound to
     * a port this machine chose for it, which a search of [scanPorts] - the range a real host takes the first
     * free port upward from - would only ask by luck.
     */
    internal var scanPortsForChecks: List<Int>? = null

    /**
     * The number of the recording the bar is standing on.
     *
     * Every ask that wants to paint the bar takes the number, and paints nothing unless the number is still
     * the phone's when the answer comes back. A person who skips four tracks in four seconds has therefore
     * asked for four covers and gets the last one of them: the three whose recordings are no longer playing
     * are dropped as they reach the front of the queue - before they spend the four asks and the four seconds
     * of an old recording's cover - and are not painted over the recording anybody is hearing.
     */
    private val coverToken = java.util.concurrent.atomic.AtomicLong(0L)

    /**
     * The cover source a check injects, so the whole cover chain - the search, the releases, the picture -
     * runs offline against an answer the check wrote down. Reaching the network to learn what a JSON shape
     * means is not a check. Set it before [requestCover].
     */
    internal var coverSourceForChecks: CoverSource? = null

    /**
     * The source of a file's own picture that a check injects, so the cover inside a file can be proved
     * with bytes a check handed over rather than with a container this machine's framework cannot read.
     * Set it before [requestCover].
     */
    internal var embeddedSourceForChecks: CoverSource? = null

    /**
     * Where the picture of a video comes from. A check names one that answers from bytes it kept, which
     * is the only way the now-playing page's video picture can be proved without a phone asking YouTube.
     */
    internal var thumbSourceForChecks: ThumbSource? = null

    /**
     * Every cover the bar was told to paint, in the order the bar was told.
     *
     * The flow is the bar's answer and cannot tell a check that a second request was answered at all: a cover
     * read back out of the cache is the same cover the fetch published, and a bar painted twice with one
     * picture is a bar painted once. The list is the asking's record - one entry per answer, out of the cache
     * or out of the web - and a check that wants to know the phone answered a second time counts here.
     */
    internal val coverPublishesForChecks: MutableList<Cover> = CopyOnWriteArrayList()

    /** The tab the player page is showing. */
    private val _selectedTabKey = MutableStateFlow<String?>(null)
    val selectedTabKey: StateFlow<String?> = _selectedTabKey.asStateFlow()

    /**
     * The words the search tab shows, kept apart from [tracks] on purpose.
     *
     * The search tab is the plan's M2 and M3 - a phone asking the PC's yt-dlp to resolve a YouTube link,
     * and searching YouTube with the PC's filters - and this build ships the tab and not the feature. Its
     * rows are words and not files, and [tracks] is what every part of the player that names a file reads,
     * so they live on a flow of their own.
     */
    private val _searchRows = MutableStateFlow(SearchTab.rows)
    val searchRows: StateFlow<List<String>> = _searchRows.asStateFlow()

    /**
     * How many real hits the current [searchRows] shows.
     *
     * It is kept beside [searchRows] and not derived from them on the window's side, because the rows are
     * words and a window deciding "are there results" by reading the words is a window guessing at its own
     * status lines. The count is the number of playable rows: 0 before a search, while one is in flight, on
     * an error, and when a search answered empty; the hit count when hits arrived. The play bar on the
     * YouTube tab shows only when this is above zero.
     */
    private val _searchCount = MutableStateFlow(0)
    val searchCount: StateFlow<Int> = _searchCount.asStateFlow()

    /** The hits behind the current [searchRows], so a row press names the video its row shows. */
    private var searchHits: List<YouTubeHit> = emptyList()

    /** A search a press ordered: the newest query wins, and the rows a stale answer paints are dropped. */
    private val searchToken = java.util.concurrent.atomic.AtomicLong(0L)

    /** A stream a search row asked to play, published for the window to hand the player. */
    private val _streamRequest = MutableStateFlow<StreamPlay?>(null)
    val streamRequest: StateFlow<StreamPlay?> = _streamRequest.asStateFlow()

    /** The number given to the next play order. See [StreamPlay.order]: it is what a play order is played once by. */
    private var streamOrder = 0L

    // -- the player ------------------------------------------------------------------------
    //
    // The player outlives the window that plays through it - and outlives this view model's reason for
    // existing, which is why it is kept in [PhonePlayback] and not here.
    //
    // The player has always been the window's - built in its `onCreate`, released in its `onDestroy` - and a
    // phone's window is not a thing that lasts as long as the music does: the phone destroys a window to
    // change its screen, its language, its font, its keyboard and its share of the screen, and a player
    // inside that window goes with it. It became this view model's, which was the right answer for a
    // rotation and the wrong answer for a shade: a view model belongs to a task, and the app is asked to go
    // on playing while its window is off the screen, in another app's foreground, with the phone locked.
    //
    // So the player is the process's, and these are the doors the windows come through: a window asks for
    // the player here, the phone's own media session is built on the same player, and the sound is let go
    // when the app leaves.

    /** The factory a check plays with, so a check can count what a window asked a player to do. Set it before [playerFor]. */
    internal var playerFactoryForChecks: ((Context) -> PhonePlayer)? = null

    /** The window's player: the one player this app has, made the first time a window asks for one. */
    internal fun playerFor(context: Context): PhonePlayer =
        PhonePlayback.playerFor(context, playerFactoryForChecks)

    /** Put the player away. The window presses this when it is leaving for good, and never on a configuration change. */
    internal fun releasePlayer() {
        PhonePlayback.putAway()
    }

    /** A check reads the player the windows are playing through, and null when there is none yet. */
    internal fun playerForChecks(): PhonePlayer? = PhonePlayback.playerForChecks()

    /** What the app has asked the phone's playing service to do, oldest first. */
    internal fun playbackServiceCommandsForChecks(): List<String> = PhonePlayback.serviceCommandsForChecks()


    /** The context the phone searches YouTube with. Held from [init] so the extractor can read its script. */
    private var appContext: Context? = null

    /** The extractor the phone searches YouTube with. Built on the worker the first time it is needed. */
    private var extractor: YouTubeExtractor? = null

    /**
     * The extractor a check injects, so the whole search pipeline runs offline against a named bridge -
     * the same seam a check names a scripted host and a fixed clock. Set it before [init].
     */
    internal var extractorForChecks: YouTubeExtractor? = null

    /** The host's list per chain, from the last time this phone read that chain's list. */
    private val _hostLists = MutableStateFlow<Map<String, List<HostFile>>>(emptyMap())

    private var store: ChainStore? = null
    private var sync: PhoneSync? = null
    private var timer: ScheduledFuture<*>? = null

    /**
     * The phone's own reason to stay awake, held while a chain's sync is asking a host for files.
     *
     * A sync is the one thing this app does that cannot survive the phone going to sleep - a socket does not
     * buffer while a CPU does - and a person who puts the phone down mid-library means the library to keep
     * coming. See [SyncKeepAwake] for why this is a wake lock and not a foreground service.
     */
    private var keepAwake: SyncKeepAwake? = null

    /** Whether a sync is holding this phone awake right now. A check reads this; the person reads nothing. */
    internal fun keepingAwakeForChecks(): Boolean = keepAwake?.isHeld == true

    /**
     * Every sync cycle this view model ordered, in the order it ordered them, by chain key.
     *
     * A check's only other way to tell a chain that was asked once from a chain whose connection dropped and
     * was asked again is to read the status line and hope it caught the sentence, which is a check that
     * depends on which of the two voices wrote the line last. This is the same fact with no timing in it.
     */
    private val syncOrders = CopyOnWriteArrayList<String>()
    internal fun syncOrdersForChecks(): List<String> = syncOrders

    /**
     * When the last timed pass went out, and when this view model started.
     *
     * The interval's timer is a thread in this process, and a phone that has been sitting in a pocket with
     * this app in the background does not run it - the pass that was due at eleven is running at noon, when
     * the person lifts the phone, if it runs at all. The two numbers together are what makes a pass that is
     * genuinely overdue run the moment the window comes back, and a pass that is not overdue stay off the
     * radio ([autoSyncPassIfOverdue]).
     */
    private var lastAutoPassAt = 0L
    private var startedAt = 0L

    /**
     * The tags the phone has read off its own files, kept between the rows that name them.
     *
     * A file is asked once, and the answer is kept for as long as the file's bytes are the same, so a tab
     * switch over a thousand files is a thousand remembered answers and not a thousand opens.
     */
    private var tagCache: TagCache? = null

    /**
     * The reader the rows are built with, named by a check that wants files with tags in them.
     *
     * The framework's reader is `MediaMetadataRetriever`, and it answers on a phone. A check on this machine
     * has MP3s that are a length of bytes and nothing else, so a check names the reader its fixture files
     * answer with - the same seam a check names a host and a clock. Set it before [init].
     */
    internal var tagSourceForChecks: TagSource? = null

    /**
     * The chains this phone follows, and the files it is holding for them.
     *
     * Both go on the screen as the window starts, the way the desktop's chain cards are on the screen the
     * moment it opens: a chain this phone has synced with is on the screen before any scanning, and the
     * files a chain pulled are playable the moment the app opens. A window that said "Nothing asked yet"
     * about a phone with forty files on it would be a window lying about what it can do.
     */
    fun init(context: Context) {
        // Once. The window calls this from its `onCreate`, and a phone's `onCreate` is not one: the window is
        // created again whenever the phone rebuilds it. A view model that re-ran this on every one of those
        // would replace `sync` with a fresh connection and leave the previous one's socket and reader thread
        // running with nothing owning them, and would re-arm the sync timer on top of the one already armed.
        if (initialized) return
        initialized = true
        initCallsForChecks++
        appContext = context
        store = ChainStore(context)
        sync = PhoneSync(context) { message -> setStatus(message) }
        tagCache = TagCache(sourceOf = { tagSourceForChecks ?: mediaTagSource })
        coverCache = CoverCache(File(context.filesDir, CoverCache.FOLDER_NAME))
        // The phone's leave to stay awake while a chain is pulling, asked once here and taken up only by a
        // sync that is actually running (see [SyncKeepAwake]).
        keepAwake = SyncKeepAwake(context)
        startedAt = System.currentTimeMillis()
        _chains.value = store!!.all()
        _interval.value = store!!.intervalMinutes()
        _developer.value = store!!.developerMode()
        _pinned.value = store!!.pinnedTabs()
        _stopAfterAlways.value = store!!.stopAfterAlways()
        _shuffleAcrossTabs.value = store!!.shuffleAcrossTabs()
        _playbackNotification.value = store!!.playbackNotification()
        _albumArtCache.value = store!!.albumArtCache()
        _carAutoPlay.value = store!!.carAutoPlay()
        _carDevice.value = store!!.carDevice()
        _carDeviceName.value = store!!.carDeviceName()
        publishAlbumArtReadout()
        // The phone's own numbers, walked off the disk before the window is asked to paint them. The walk is on
        // its own thread and the answer arrives on the two flows, so the first paint of a Settings page is the
        // last walk's answer at worst and not a window stopped on a folder of four hundred files.
        measureDataOnPhone()
        // No shape is seeded here. Every chain on the phone carries its own shape on its own record - the
        // size one PC's folder is on this phone is that chain's business, and the Add Chain page asks for
        // it when the chain is made.
        setStatus(when {

            _chains.value.isNotEmpty() ->
                _chains.value.size.toString() + " chain(s). Force Sync on a card, or leave it to " +
                    ChainSettings.words(_interval.value) + "."
            filesOnPhone().isNotEmpty() ->
                filesOnPhone().size.toString() + " file(s) on the phone. Add a chain to take more."
            else -> "Nothing asked yet. Add a chain to start."
        })
        publishTabs()
        armAutoSync(_interval.value, announce = false)
    }

    /**
     * Put what is already on the phone on the player, before anybody has asked a host for anything.
     *
     * A phone with forty files on it is a phone that plays forty files the moment the app opens - the
     * rows are the files, and a row whose copy is on the phone needs no host to play it. The host's own
     * list replaces them as soon as a chain has been asked, and a row built from a file names that file
     * and nothing else.
     */
    private fun localRows(chain: PhoneChain): List<Track> {
        val phone = sync ?: return emptyList()
        return phone.localFiles(chain).map { file ->
            Track(file.name, file.length(), "", file.name, file.length(), tagsIn(file))
        }
    }

    /** What the copy on this phone says about itself - asked of the reader once per file, then kept. */
    private fun tagsIn(file: File): FileTags = tagCache?.tagsFor(file) ?: FileTags()

    // -- the tabs, and what each one shows -------------------------------------------------

    /**
     * The tabs, in the order the cards are in, with the choice the person last made kept.
     *
     * A chain added is a tab added, and a chain crossed off is a tab gone: the tabs are not a list this
     * program maintains beside the chains, they are the chains. A tab that went away with its chain leaves
     * the player on the tab at the front of the strip, which is the same place a phone with no chains is.
     */
    private fun publishTabs() {
        val tabs = PlayerTabs.orderByRecency(_chains.value, _pinned.value)
        _tabs.value = tabs
        val chosen = _selectedTabKey.value
        if (chosen != null && tabs.any { it.key == chosen }) {
            showTabRows()
            return
        }
        _selectedTabKey.value = null
        selectTab(tabs.first().key)
    }

    /**
     * Put the player's tabs in recency order after a chain's file played.
     *
     * The chain that just played becomes the most recent, so its tab moves to the front of the strip -
     * the tab the person is looking at the moment they press play. The play is written down before the
     * tabs are laid out, so a phone restarted after a play comes back with that chain's tab first.
     */
    fun markChainPlayed(key: String) {
        val store = store ?: return
        _chains.value = store.markPlayed(key, System.currentTimeMillis())
        publishTabs()
    }

    /**
     * Pin a chain's tab with a long press, or un-pin it.
     *
     * A pinned tab comes first in the strip in the order it was pinned and recency leaves it where the
     * person put it; un-pinning hands the tab back to recency. The search tab is never pinned - it is
     * always second by rule - so a press on it does nothing.
     */
    fun togglePinned(key: String) {
        val store = store ?: return
        if (PlayerTabs.isSearch(key)) return
        val next = if (key in _pinned.value) _pinned.value - key else _pinned.value + key
        _pinned.value = store.setPinnedTabs(next)
        publishTabs()
    }

    /**
     * Narrow the tab's rows to those whose name contains [text], without regard to case, as the search
     * field types. An empty [text] shows the whole tab again.
     */
    fun setQuery(text: String) {
        _query.value = text
        showTabRows()
    }

    /**
     * Search YouTube from the phone - no host, no yt-dlp. The request shape is the extractor script; this
     * queues the ask on the phone's own YouTube thread ([youtubeWork]) and paints the rows the newest query
     * answered, so a chain pulling its folder in the background does not hold the search tab still.
     */
    fun searchYouTube(query: String) {
        val wanted = query.trim()
        val token = searchToken.incrementAndGet()
        if (wanted.isEmpty()) {
            searchHits = emptyList()
            _searchRows.value = SearchTab.prompt()
            _searchCount.value = 0
            return
        }
        _searchRows.value = listOf("Searching YouTube ...")
        _searchCount.value = 0
        setStatus("Searching YouTube for \"$wanted\" ...")
        youtubeWork.submit {
            val hits = try {
                ensureExtractor().search(wanted)
            } catch (problem: Exception) {
                val words = problem.message ?: "The phone could not reach YouTube."
                if (token == searchToken.get()) {
                    searchHits = emptyList()
                    _searchRows.value = listOf(words)
                    _searchCount.value = 0
                    setStatus(words, StatusKind.ERROR)
                }
                return@submit
            }
            // A newer search has been ordered since this one ran; its rows are the rows on the screen.
            if (token != searchToken.get()) return@submit
            searchHits = hits
            _searchRows.value = if (hits.isEmpty()) SearchTab.noResults() else hits.map { it.label() }
            _searchCount.value = hits.size
            setStatus(
                if (hits.isEmpty()) "No YouTube results for \"$wanted\"."
                else "${hits.size} result(s) for \"$wanted\". Tap a row to play it.",
                if (hits.isEmpty()) StatusKind.INFO else StatusKind.SUCCESS,
            )
        }
    }

    /**
     * A check seam: put [rows] on the search tab as real hits, the count included, exactly as a completed
     * search publishes them. [searchHits] is filled with matching placeholder hits so a row press has
     * something to name; no extractor runs and no network is asked.
     */
    internal fun setSearchRowsForTest(rows: List<String>) {
        searchHits = List(rows.size) { YouTubeHit("test-$it", "test-$it", "", 0) }
        _searchRows.value = rows
        _searchCount.value = rows.size
    }

    /**
     * Play the [index]th search row. The stream is resolved on the phone's own YouTube thread
     * ([youtubeWork]) - the same thread the search ran on, and not the one a chain is pulling over - and
     * handed to the window as a [streamRequest]; the signed URL travels in that value and is never written
     * on a status line or a log.
     */
    fun playSearchResult(index: Int) {
        val hit = searchHits.getOrNull(index) ?: return
        setStatus("Loading \"${hit.title}\" ...")
        youtubeWork.submit {
            val stream = try {
                ensureExtractor().resolve(hit.id)
            } catch (problem: Exception) {
                setStatus(problem.message ?: "The phone could not reach YouTube.", StatusKind.ERROR)
                return@submit
            }
            if (stream == null) {
                setStatus("That result has no playable audio.", StatusKind.ERROR)
                return@submit
            }
            _streamRequest.value = StreamPlay(
                stream.url, hit.title, stream.headers, stream.type,
                // The number is what a window plays this one by, once. See [StreamPlay.order].
                ++streamOrder,
                // And the id travels with the order, because the video's picture is fetched by it and the
                // window is the half that stands the sheet on the stream (see [requestVideoCover]).
                hit.id,
            )
        }
    }

    /**
     * The extractor, built on the worker the first time YouTube is asked for. A check's injected extractor
     * wins over the phone's own, so the search pipeline is testable with a bridge that names a canned answer.
     */
    private fun ensureExtractor(): YouTubeExtractor {
        extractorForChecks?.let { return it }
        extractor?.let { return it }
        val context = appContext ?: throw YouTubeUnavailable("The phone is not ready to search YouTube.")
        return newExtractor(context).also { extractor = it }
    }

    /**
     * "Stop after current" left on "always".
     *
     * Stored before the square repaints, for the interval's reason: a phone put on "always" and restarted
     * comes back on "always", and the square says so the moment the bar paints. A press that moved the
     * square off "always" writes the state off, so the phone does not come back stopping tracks the person
     * stopped asking it to stop on.
     */
    fun setStopAfterAlways(on: Boolean) {
        val store = store ?: return
        _stopAfterAlways.value = store.setStopAfterAlways(on)
    }

    /**
     * Shuffle across the chain tabs, or keep it inside the tab it is on.
     *
     * Written down before it is announced, for the interval's reason: it is the phone's answer and not a
     * session's, so a phone put one way and restarted shuffles that way. It is on the Settings page and not
     * on a chain's card because it is one phone's rule about its own tabs - a card's press would be one PC's
     * answer to a question about all of them.
     */
    fun setShuffleAcrossTabs(on: Boolean) {
        val store = store ?: return
        val wanted = store.setShuffleAcrossTabs(on)
        _shuffleAcrossTabs.value = wanted
        setStatus("Shuffle across tabs " + ChainSettings.shuffleAcrossWords(wanted) + ".")
    }

    /**
     * Show the phone's own play bar for this app, or keep the app out of the shade.
     *
     * Written down before it is announced, for the interval's reason: it is the phone's answer and not a
     * session's, so a phone put one way and restarted comes back that way.
     *
     * It is the bar and not the playing. The sound goes on with the window off the screen because the phone
     * lets a process running the audio kind of foreground service make a sound (see [PlaybackService]), this
     * app runs that service whenever it is playing, and a tick that stopped the sound would be a tick that
     * stopped the music for a person who asked to not be shown a notification.
     */
    fun setPlaybackNotification(on: Boolean) {
        val store = store ?: return
        val wanted = store.setPlaybackNotification(on)
        _playbackNotification.value = wanted
        setStatus("Playback notification " + ChainSettings.playbackWords(wanted) + ".")
    }

    /**
     * Keep the album covers this phone fetched, or fetch them and forget them.
     *
     * Written down before it is announced, for the interval's reason: it is the phone's answer and not a
     * session's, so a phone told to keep covers keeps them across a restart.
     *
     * It is the keeping, and not the asking. The asking belongs to the track that just started, and a switch
     * that stopped asking would be a switch that took the picture off a bar in a room with a signal. The
     * covers already kept go with the switch: a person who has said covers are not worth keeping does not
     * want the ones this phone already kept, and the bytes they were taking up are the number the Settings
     * page writes beside the switch (see [CoverCache.clear]).
     */
    fun setAlbumArtCache(on: Boolean) {
        val store = store ?: return
        val wanted = store.setAlbumArtCache(on)
        _albumArtCache.value = wanted
        if (!wanted) coverCache?.clear()
        publishAlbumArtReadout()
        setStatus("Album art " + ChainSettings.albumArtWords(wanted) + ".")
    }

    /**
     * Let this car's arrival start this phone playing, or keep the app from playing until it is pressed.
     *
     * Written down before it is announced, for the interval's reason. What the answer means is not this view
     * model's to act on: the app's Bluetooth is heard by the phone's play bar for this app (see
     * [PlaybackService]), and the playing is started by the owner of the sound (see
     * [PhonePlayback.carAudioConnected]), which reads the setting off the store the moment the car arrives.
     */
    fun setCarAutoPlay(on: Boolean) {
        val store = store ?: return
        val wanted = store.setCarAutoPlay(on)
        _carAutoPlay.value = wanted
        setStatus("Car play " + ChainSettings.carPlayWords(wanted) + ".")
    }

    /**
     * Which of this phone's devices is its car. An empty [address] puts it back to any device the phone says is
     * car audio - the answer of a person who has one car, or who cannot tell their head unit from their earbuds
     * on a list of names.
     */
    fun setCarDevice(address: String, name: String) {
        val store = store ?: return
        val chosen = store.setCarDevice(address, name)
        _carDevice.value = chosen
        _carDeviceName.value = store.carDeviceName()
    }

    /**
     * The audio devices this phone is paired with, for the Settings page to offer as its car.
     *
     * Read when the page is built and not kept in a flow: it is a question asked of the phone's Bluetooth at
     * the moment a person is looking at the list, and a device a person has unpaired since the app opened is a
     * device they are not going to pick.
     */
    fun carDevices(): List<CarDevice> {
        val context = appContext ?: return emptyList()
        return CarAudio(context, {}).pairedAudioDevices()
    }

    /** The cache's two numbers, put on the flows the Settings page writes beside the switch. */
    private fun publishAlbumArtReadout() {
        val cache = coverCache ?: return
        _albumArtBytes.value = cache.bytesUsed()
        _albumArtCount.value = cache.coverCount()
    }

    /** What the kept covers are, in the words the Settings page writes beside the switch. */
    internal fun albumArtWordsForChecks(): String = coverCache?.wordsForReadout() ?: "No covers cached."

    /**
     * Walk the folders the app's chains have files in and publish what this phone is holding: how many files,
     * and how many bytes.
     *
     * The walk happens on [meterWork] and the answer arrives on the two flows, so the Settings page can be
     * opened and painted before a folder of four hundred files has been read - and painted again a moment later
     * when the walk is done, from the watcher that reads those flows.
     *
     * The folders are the ones on the disk and not the ones still on the cards. A chain crossed off leaves its
     * files where they are, on purpose, and a phone whose total forgot them is a phone whose total does not
     * match what the phone says about its own room (see [PhoneSync.chainFolders]).
     */
    fun measureDataOnPhone() {
        val phone = sync ?: return
        meterWork.submit {
            val files = phone.chainFolders().flatMap { phone.filesIn(it) }
            _dataFiles.value = files.size
            _dataBytes.value = ChainSync.bytesOf(files)
        }
    }

    /** The total, in the words the Settings page writes under its switches. */
    fun dataWords(): String = ChainSettings.dataWords(_dataFiles.value, _dataBytes.value)

    /**
     * A check's way of publishing a total it already has, without a folder to walk.
     *
     * The two numbers the Settings page paints come off a disk walk, and a check that is asking what the page
     * does with a number is not a check that needs a disk to have one in it.
     */
    internal fun publishDataReadoutForChecks(files: Int, bytes: Long) {
        _dataFiles.value = files
        _dataBytes.value = bytes
    }

    /**
     * Put the cover of [track] on the bar, out of the cache when the cache has it and out of the web when the
     * cache does not - and put nothing on the bar for a recording the person has already moved past.
     *
     * The call is the desktop's pattern, the tag reading's exactly: the window hands over a path and a thread
     * that is not the window's does the asking, so the bar's paint never waits on a web server.
     *
     * The asking runs on [coverWork] and not on [work], for the reason written there: a picture asked for the
     * moment a track started should not be queued behind a chain's sync or a YouTube search, and did exactly
     * that until a person said the covers lag behind. And the asking is dropped when it is no longer about
     * the recording being heard ([coverToken]), because the ask that waits out its turn for a track nobody is
     * listening to is the exact reason the cover of the track somebody *is* listening to is late.
     *
     * The keeping is the phone's answer, the asking is not. A phone with the keeping off and a signal shows
     * the cover of the track it is playing and forgets it; a phone with the keeping off and no signal shows
     * nothing. A phone with the keeping on shows the cover it fetched for that track years ago, in a room
     * with no signal, and pays nothing for it.
     *
     * The bar is emptied first, here, on the window's own thread. The picture of the recording a person has
     * moved off is a wrong picture on the recording they have moved to, and it stays on the bar for exactly as
     * long as the new recording's cover takes to be found - a read of the phone's own files when the cover was
     * kept, a walk up three services when it was not. A moment of the note is honest. A moment of somebody
     * else's album is a lie about what is playing.
     */
    fun requestCover(track: File) {
        // The number of this recording is taken, the bar is cleared, and only then is the ask queued - so
        // there is no instant in which the bar still wears the recording that just stopped.
        val token = coverToken.incrementAndGet()
        _cover.value = null
        coverAsk(track, publish = true, token = token)
    }

    /**
     * The next recording's cover, asked now and kept, and never painted.
     *
     * The queue's next file is already known, so the ask that the bar is going to want in a minute can run
     * while the current recording's picture is already on it. This is what makes a cover be there the moment
     * a person presses Next instead of a moment after it: the ask has already happened, and the cache answers
     * it off the phone's own files.
     *
     * It is never dropped for being old. The next recording having been skipped past is not news - the
     * recording it was fetched for is still a recording this phone may well play - and an answer that only
     * the bar's standing could make use of would be an answer thrown away for nothing.
     */
    fun prefetchCover(track: File) = coverAsk(track, publish = false, token = coverToken.get())

    /**
     * Take the bar's picture away, and stop an ask already on its way from painting over what comes next.
     *
     * The number is moved first and the bar emptied second, for [requestCover]'s reason in the same order:
     * an ask that is already running carries the picture of the recording it was made for, and a bar that
     * is not on that recording any more must not be moved onto it.
     */
    fun clearCover() {
        coverToken.incrementAndGet()
        _cover.value = null
    }

    /**
     * Put the picture of a YouTube video on the bar: the thumbnail YouTube is already serving for it.
     *
     * A search row is not a file the phone holds and has no tags to look a cover up by, so none of the
     * three questions the chain asks apply to it. What it has is an id, and the id is the whole address of
     * the video's own frame (see [YouTubeThumbs]) - no search to be wrong about, no gate to pass, and no
     * pacing to keep, because the picture is not an answer to a question about the video's title.
     *
     * The bar is emptied on the window's thread before the ask is queued, exactly as [requestCover]
     * empties it. A video that starts wearing the album cover of the chain file that just stopped is a
     * wrong picture on the screen for as long as the thumbnail takes to arrive, and the sheet's words
     * already say what is playing, so the picture is the only thing lying.
     *
     * A thumbnail is not kept in the cover cache, and not counted beside the album-art switch: that
     * cache and that number are the web pictures this phone fetched for a *recording*, and a video is
     * not a recording with a name to find its cover by.
     */
    fun requestVideoCover(videoId: String, title: String) {
        val token = coverToken.incrementAndGet()
        _cover.value = null
        val id = videoId.trim()
        if (id.isEmpty()) return
        coverWork.execute {
            if (token != coverToken.get()) return@execute
            val source = thumbSourceForChecks ?: YouTubeThumbSource()
            val bytes = try {
                source.pictureFor(id)
            } catch (broken: Throwable) {
                // Throwable and not Exception, for the cover thread's standing reason: a missing picture
                // is not a reason for the app a person is listening to to stop.
                Log.w(MusicBrainz.TAG, "the thumbnail of $id failed to arrive: $broken")
                null
            }
            Log.i(MusicBrainz.TAG, MusicBrainz.videoLogLine(id, bytes != null))
            if (bytes != null && bytes.isNotEmpty() && token == coverToken.get()) {
                publishCover(Cover(bytes, "", title))
            }
        }
    }

    /**
     * The ask both of the two above are: [publish] says whether the bar is told what came back, and [token] is
     * the number of the recording the ask was made for.
     *
     * The number is taken by the caller and not here, because the ask that wants the bar is the one that moves
     * the bar's number forward - and an ask that only warms the cache is not allowed to move the bar's number
     * out from under the recording the bar is standing on.
     */
    private fun coverAsk(track: File, publish: Boolean, token: Long) {
        val appContext = appContext ?: return
        val keeping = _albumArtCache.value
        coverWork.execute {
            val cache = coverCache ?: CoverCache(File(appContext.filesDir, CoverCache.FOLDER_NAME)).also {
                coverCache = it
            }
            val names = coverNamesOf(track)
            val artist = names.first
            val title = names.second
            val query = CoverQuery(artist, title, track.absolutePath)
            // The picture inside the file itself, asked before the phone's own cache and before the web.
            // It is the one answer that cannot be about another recording, the one that costs no radio and
            // no second, and the one a person who bought their music already paid for - which is why a file
            // that carries its cover is never asked of a storefront (see [EmbeddedCoverSource]).
            //
            // It is deliberately not kept in the cover cache. The cache is the phone's answer to "the web
            // was asked about this recording once", its numbers are written beside the switch that says
            // whether to keep web pictures, and a file's own cover is already kept - inside the file.
            val own = try {
                (embeddedSourceForChecks ?: EmbeddedCoverSource()).coverFor(query)
            } catch (broken: Throwable) {
                Log.w(MusicBrainz.TAG, "the cover inside ${track.name} could not be read: $broken")
                null
            }
            if (own != null && own.isNotEmpty()) {
                Log.i(MusicBrainz.TAG, MusicBrainz.logLine(query, true) + " (embedded=found)")
                // A web answer kept for this recording is redundant from here on, and is taken out: the
                // picture the phone fetched once is now the same picture twice on the phone, counted on the
                // line beside a switch about fetching covers the file does not need. Nothing else notices
                // this - the cache has no reason to look inside the audio of a chain - so this is where the
                // space a season of pictureless copies cost gets handed back, one recording at a time.
                if (cache.drop(artist, title, track.name) > 0L) publishAlbumArtReadout()
                if (publish && token == coverToken.get()) publishCover(Cover(own, artist, title))
                return@execute
            }
            if (title.isBlank()) {
                // The file names no recording to ask a cover about. Said out loud, because a bar that draws
                // its placeholder and writes nothing is a bar a person has to believe.
                Log.i(MusicBrainz.TAG, MusicBrainz.noNameLine(track.name))
                return@execute
            }
            val known = cache.coverFor(artist, title, track.name)
            if (known != null) {
                publishAlbumArtReadout()
                // Out of the phone's own files, so the answer costs nothing and the bar is painted as the
                // recording starts - unless the recording has been left behind on the way here, in which case
                // the bar is standing on another recording's picture and must not be moved off it by this one.
                if (publish && token == coverToken.get()) publishCover(known)
                return@execute
            }
            if (publish && token != coverToken.get()) {
                // The person has moved on, and this ask is for the recording they moved away from. It is
                // dropped before the web is asked at all: the asks it would spend are the asks the recording
                // this person is now hearing would have to wait behind, and that queue is the lag itself.
                Log.i(MusicBrainz.TAG, MusicBrainz.stoppedLine(track.name))
                return@execute
            }
            // The asking. Apple first, and it answers in one ask; Deezer next; MusicBrainz and the Cover Art
            // Archive last, because that chain is four asks spaced a second apart (see [CoverSources]).
            val source = coverSourceForChecks ?: coverSources
                ?: CoverSources.phoneSources().also { coverSources = it }
            val found = try {
                source.coverFor(query)
            } catch (broken: Throwable) {
                // Throwable and not Exception, because a service that cannot even build itself - a pattern this
                // engine will not compile, a class it cannot load - says so with an Error rather than an
                // Exception, and a missing picture is not a reason for the app a person is listening to to
                // stop. The asking is the only place in the ask that touches the outside world's code at all.
                Log.w(MusicBrainz.TAG, "cover fetch of ${track.name} failed: $broken")
                null
            }
            // The one line this ask writes, and it names how the ask ended and not only that it ended. "No
            // cover" out of a recording nobody has ever put a picture on, "no cover" out of a service saying
            // it is at its limit, and "no cover" out of a file that named nothing are three different news -
            // and with three services asked in a row, the line names which of them had which reason, because
            // that is the sentence that ends an argument about why one particular track has no picture.
            val how = when (source) {
                is ChainOfCoverSources -> " (${source.reportForChecks})"
                else -> " (${source.outcomeForChecks.name.lowercase()})"
            }
            Log.i(MusicBrainz.TAG, MusicBrainz.logLine(query, found != null) + how)
            if (found == null) {
                // The bar is told something even so, so that it says which recording it could not find a
                // picture for instead of going on painting the one before it. A prefetch has no bar to tell.
                if (publish && token == coverToken.get()) publishCover(Cover(artist = artist, title = title))
                return@execute
            }
            val kept = if (keeping) cache.putCover(artist, title, found, track.name) else null
            if (kept != null) publishAlbumArtReadout()
            if (publish && token == coverToken.get()) publishCover(kept ?: Cover(found, artist, title))
        }
    }

    /**
     * The cover the bar paints next, named by what it is the cover of.
     *
     * The pair of words goes with the bytes so the bar's own words - the cover pane's label and the a11y
     * announcement - name the recording the picture is of and not the file it came from.
     */
    private fun publishCover(cover: Cover?) {
        val artistWords = artistWords(cover?.artist.orEmpty())
        val titleWords = nameWords(cover?.title.orEmpty())
        val published = cover?.withWords(artistWords, titleWords)
            ?: Cover(artist = artistWords, title = titleWords)
        _cover.value = published
        coverPublishesForChecks.add(published)
    }

    /**
     * The artist and the title a cover is looked up for: the recording's tags when the file carries them,
     * and the name a downloader wrote when it does not.
     *
     * A tag is a lookup, so the read is the same one the bar's line and the playback notification read -
     * one tag read per track a phone plays, whichever way the cover's answer goes (see [TagCache]).
     *
     * A name is what a downloader left when it wrote no tags, and it is a shape a downloader keeps to.
     * `01 - Yesterday.mp3` is the title with the track number in front of it, so a name is cut at the first
     * ` - ` it carries and the part after it is what is asked about. An empty name asks about nothing,
     * and the bar says so.
     */
    private fun coverNamesOf(track: File): Pair<String, String> {
        val tags = tagsIn(track)
        val artist = tags.artist.trim()
        val title = tags.title.trim().ifEmpty {
            val stem = track.name.substringBeforeLast('.')
            val cut = stem.indexOf(" - ")
            if (cut >= 0) stem.substring(cut + 3) else stem
        }
        return artist to title
    }

    /** A recording's artist, in the words the bar writes, when it has no artist to write. */
    private fun artistWords(artist: String) = artist.ifBlank { "Unknown artist" }

    /** A recording's title, in the words the bar writes, when it has no title to write. */
    private fun nameWords(title: String) = title.ifBlank { "Unknown title" }

    /**
     * Every chain tab's files as one shuffle pool, in the order the tabs are in.
     *
     * Three rules live here. The tabs are taken in the order the strip shows them, so a pool is the strip's
     * order and not the order the chains were added. The YouTube search tab is left out - its rows are the
     * words a search answered with, and a shuffle that picked one would be a shuffle with a Next that asks
     * an extractor. And the rows are the rows the tab shows, the search field's narrowing included: a person
     * who typed `beatles` and presses Next is asking for a beatles out of the pool, not for a file their
     * screen is hiding.
     */
    fun shuffleRowsAcrossTabs(): List<PoolRow> =
        _tabs.value.filterNot { PlayerTabs.isSearch(it.key) }.flatMap { tab ->
            val chain = PlayerTabs.chainFor(tab.key, _chains.value) ?: return@flatMap emptyList()
            applyQuery(rowsFor(chain)).map { PoolRow(tab.key, it) }
        }

    /**
     * Show the tab named [key].
     *
     * The chain a tab names is read back out of the store and not out of the window's own copy, for the
     * same reason [refreshPlaying] reads the store: the shape a chain keeps is written on the record, and a
     * list built from a snapshot of a chain names files the next sync is not going to pull.
     */
    fun selectTab(key: String) {
        val tabs = _tabs.value
        if (tabs.none { it.key == key }) return
        val chain = if (PlayerTabs.isSearch(key)) null else store?.find(key) ?: return
        _selectedTabKey.value = key
        _playing.value = chain
        showTabRows()
    }

    /** The rows of the tab showing. The search tab's words are on [searchRows] and not here. */
    private fun showTabRows() {
        val key = _selectedTabKey.value ?: return
        val chain = PlayerTabs.chainFor(key, _chains.value)
        _tracks.value = chain?.let { applyQuery(rowsFor(it)) } ?: emptyList()
        // The tags of the rows being painted are read off the window's thread. The rows go on the screen
        // first, with whatever has been read before - the name a row shows is the file's own name until the
        // tags arrive - and the rows come back with their lengths the moment the reading is done. A tab
        // switch over a thousand files is a thousand opens, and a window that opened a thousand files before
        // it drew a list is a window that drew nothing for a second.
        if (chain != null) warmTags(chain, key)
    }

    /** Narrow a tab's rows to those the search field's query matches, by the name the row shows. */
    private fun applyQuery(rows: List<Track>): List<Track> {
        val text = _query.value
        if (text.isEmpty()) return rows
        return rows.filter {
            TrackFilter.matches(it.tags.label(it.name), text) || TrackFilter.matches(it.name, text)
        }
    }

    private fun warmTags(chain: PhoneChain, key: String) {
        work.submit {
            val folder = folderFor(chain)
            filesForChain(chain).forEach { tagsIn(File(folder, it.name)) }
            // The rows are published again only for the tab that is still the tab being looked at: a phone
            // that finished reading one chain's files after the person moved on has no business repainting
            // the list they are not on.
            if (_selectedTabKey.value == key) {
                _tracks.value = applyQuery(rowsFor(chain))
            }
        }
    }

    /**
     * The rows of one chain's tab: the files on this phone for this chain, only.
     *
     * The user asked for tabs that show what the phone can play, not the host's full catalog. A row whose
     * copy is not on the phone is a row that says "this exists on the PC" and does nothing for the
     * listener pressing it — no play, no take that isn't a download. The player is the phone's, and the
     * phone's files are the rows.
     *
     * When no host list has been read for this chain, the rows are the phone's own files (a fresh
     * install, a chain whose first sync has not finished). When a host list exists, every file the phone
     * holds is a row (including legacy-suffixed files the next sync will rename).
     *
     * Either way the rows are in the alphabet (see [alphabetical]): the host's order is not a thing a
     * person chose, and it is not the order the phone's own folder hands them over in either.
     */
    private fun rowsFor(chain: PhoneChain): List<Track> {
        val host = _hostLists.value[chain.key].orEmpty()
        if (host.isEmpty()) return localRows(chain)
        val wanted = host.map { ChainSync.phoneName(it.name) }
        val named = (host.map { it.name } + wanted).toSet()
        val folder = folderFor(chain)
        val rows = host.mapIndexed { position, file ->
            val local = wanted[position]
            val held = File(folder, local)
            Track(
                file.name, file.size, file.sha256, local,
                if (held.isFile) held.length() else 0L,
                if (held.isFile) tagsIn(held) else FileTags(),
            )
        }.filter { it.isOnPhone }
        val extras = localRows(chain).filter { it.name !in named }
        // Sorted once, over the whole list, instead of the host's rows keeping the host's own order with
        // the files the phone holds that the host does not name hanging off the end of them. The alphabet
        // is the rule now, whichever list the rows came out of (see [alphabetical]).
        return alphabetical(rows + extras)
    }

    /** The audio files a chain's folder holds - what its card counts, and what a row's bytes are read from. */
    fun filesForChain(chain: PhoneChain): List<File> = sync?.localFiles(chain) ?: emptyList()

    /**
     * The room a chain's own files are taking up on this phone.
     *
     * Asked apart from the count because the card's question about deleting a chain is asked of both
     * numbers: a chain holding three tracks of a live album and a chain holding three minutes of a ringtone
     * are not the same thing to give back.
     */
    fun bytesForChain(chain: PhoneChain): Long = ChainSync.bytesOf(filesForChain(chain))

    /** Every file the app is holding, across every chain's folder. */
    fun filesOnPhone(): List<File> {
        val phone = sync ?: return emptyList()
        return (store?.all() ?: emptyList()).flatMap { phone.localFiles(it) }.sortedBy { it.name }
    }

    /** The folder a chain's files live in. One folder per chain, as the desktop keeps one per chain. */
    fun folderFor(chain: PhoneChain): File = sync?.folderFor(chain) ?: File(".")

    // -- Add Chain ------------------------------------------------------------------------

    /**
     * Look for chains, and put what answers on the Add Chain page.
     *
     * An empty [code] asks for the chains a host is willing to be found by; a typed [code] asks one host
     * to answer for one chain. The two are the desktop's Add-Chain dialog's two states, and
     * [PhoneSync.scan] carries the difference down to the probe. A scan that finds nothing leaves the
     * list as it was - a person typing an address by hand is a person who expects what they typed to
     * still be in the box.
     *
     * The asking runs on [scans] and not on [work], so that a person who presses Scan while a chain is
     * pulling gets their answer during the pull and not after it (see [scans]). The status line it writes is
     * the one voice the four pages share, so a sync in the middle of a folder hears about the search for as
     * long as its own next file takes to land.
     */
    fun scanForChains(code: String = "") {
        val wanted = code.trim()
        setStatus(if (wanted.isEmpty())
            "Scanning for visible chains ..."
        else
            "Scanning for chain $wanted ...")
        scans.submit {
            val phone = sync ?: return@submit
            val (found, words) = phone.scan(
                scanTargetsForChecks ?: Lan.candidateTargets(),
                scanPortsForChecks ?: scanPorts(),
                wanted,
            )
            _found.value = found.map { card -> ChainCard(card, card.name.ifEmpty { "chain " + card.code }) }
            setStatus(words)
            Log.i("yt-msd", "scan(\"$wanted\"): ${found.size} chain(s)")
        }
    }

    /** The ports a chain can be answering on: the range a host takes the first free port upward from. */
    fun scanPorts(): List<Int> = (Protocol.SYNC_PORT_START..Protocol.SYNC_PORT_END).toList()

    /**
     * Write down a chain the person named, and sync it once, straight away.
     *
     * No pairing dance: a phone with a chain is a phone that syncs it, and a chain whose first sync
     * failed says so on its card with the host's own reason, which is the whole user-facing behaviour
     * the desktop's Add-Chain dialog has when the person presses Connect. [port] is the port a scan
     * answered on when a scan found this chain - the Add Chain page fills it from the chain found - and
     * the port a host listens on by default when the address was typed by hand.
     *
     * [quality] is the shape this chain keeps its files in, chosen on the Add Chain page at the same
     * moment the chain is named: a chain is a PC's folder on this phone, and how big the phone keeps
     * that folder is a question about this folder, not about the phone - one chain is a podcast at 96k
     * and the next is an album collection at the full copy. The desktop keeps the same choice on its own
     * chain record, and a chain that named no shape keeps the full copy, which is what every host
     * answers and what every phone before the small copies held.
     */
    fun addChain(
        name: String,
        ip: String,
        code: String,
        port: Int = Protocol.SYNC_PORT_START,
        quality: String = ChainSync.QUALITY_DEFAULT,
    ) {

        val chainName = name.trim()
        val address = ip.trim()
        val wanted = code.trim()
        if (chainName.isEmpty()) {
            setStatus("Name this chain first. Its name is the title of its card.")
            return
        }
        if (address.isEmpty()) {
            setStatus("Type the host's address - an IP like 192.168.1.20, or press Scan and press the chain.")
            return
        }
        if (port !in 1..65535) {
            setStatus("$port is not a port number. A host's port is the number beside its address.")
            return
        }
        if (!Protocol.isSyncCode(wanted)) {
            setStatus("A sync code is the four digits the host shows on its chain card. " +
                "Press Scan for the chains this host is willing to be found by.")
            return
        }
        val chain = PhoneChain(
            ip = address,
            port = port,
            code = wanted,
            name = chainName,
            quality = Protocol.normalizePullProfile(quality),
            lastSeen = System.currentTimeMillis(),
        )
        val store = store ?: return
        _chains.value = store.save(chain)
        _found.value = emptyList()
        // A chain added is a tab added, before its first sync answers - a person who typed a chain and
        // pressed Connect has a tab the moment the card appears, and the sync that press ordered fills it.
        publishTabs()
        setStatus("Chain $chainName added at $address:$port, keeping " +
            ChainSync.qualityWords(chain.quality) + ". Syncing it now.")
        syncChain(chain, manual = true)
    }




    // -- syncing a chain ------------------------------------------------------------------

    private val beats = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "yt-msd-phone-timer").apply { isDaemon = true }
    }

    /**
     * Bring one chain's folder on this phone to read as its host's list.
     *
     * [manual] is the difference between a press and a timer. The desktop's card's Sync Now
     * (`_sync_single_client_chain`) checks nothing at all - a press is an order - and its timed pass
     * (`_auto_sync_client_chains`) reads every gate before it starts a chain, skips the chains that fail
     * one, and tells the card why. The phone copies both, and [SyncGate] is the same two gates in the
     * same order: a pause, then a Wi-Fi binding.
     *
     * One chain at a time, on the phone's one worker thread. A phone with three chains on a timer does
     * not open three sockets at once, and the reason is the desktop's own reason for one thread per
     * chain: a sync is a queue of file pulls, and two of them competing for one radio are slower than
     * either.
     *
     * An order that arrives while another chain holds the worker is not refused: it waits its turn on that
     * same worker, and says so on the note [queuedSyncWords] writes - which is the only way a person who has
     * just pressed Force Sync on a second card learns that the press was heard and is not wasted. The chain
     * that holds the worker is the one [syncingKey] names, so the card that says syncing is the card that is
     * pulling, and the waiting chains are named nowhere but the note until their own turn comes.
     *
     * A sync carries the number of the pass it was queued in, and [cancelRunningSyncs] moves that
     * number, so a chain sitting in the queue behind a cancel does not start.
     */
    fun syncChain(chain: PhoneChain, manual: Boolean) {
        val phone = sync ?: return
        val store = store ?: return
        val title = chain.name.ifEmpty { chain.hostChainName.ifEmpty { chain.code } }
        if (_syncing.value == chain.key) {
            setStatus("$title is syncing already. One chain at a time on a phone.")
            return
        }
        if (_queued.value.contains(chain.key)) {
            // The press a person is most likely to repeat. Saying the same words the note on the page says is
            // the answer that the second press was heard the first time, and that it is not being run twice.
            setStatus(queuedSyncWords().orEmpty())
            return
        }
        if (!manual) {
            val skip = SyncGate.reasonToSkip(chain, System.currentTimeMillis(), phone.currentSsid())
            if (skip != null) {
                setStatus("Skipped $title - " + skip)
                return
            }
        }
        val pass = syncPass.get()
        // One chain at a time, so an order that comes in while the worker is busy waits its turn behind the
        // order in front of it. The chain that has the worker keeps the flag - so the card that spins is the
        // card that is pulling - and this one goes on the note until its own turn comes, which is the moment
        // the two swap.
        val waiting = _syncing.value != null || _queued.value.isNotEmpty()
        if (waiting) _queued.value = _queued.value + chain.key else _syncing.value = chain.key
        setStatus(if (waiting)
            queuedSyncWords().orEmpty()
        else
            "Syncing $title" + syncingFrom(chain.address) + " ...")
        work.submit {
            if (pass != syncPass.get()) {
                // A cancel came between this chain's place in the queue and its turn. It does not start,
                // and it says nothing: the person pressed Cancel, and Cancel is what answered - and Cancel
                // took the whole note with it, so there is nothing left here to put right.
                //
                // Nothing left, that is, unless the cancel and this cycle wrote the note at the same moment:
                // the press put this chain's name on the note, and the worker came round to this cycle before
                // the cancel's clearing of the note landed. A name standing here afterwards is a card that
                // says "queued" over a sync that is never going to run, and every Force Sync on that card is
                // then answered with the note instead of with a sync - so a chain a cancel passed over takes
                // its own name off the note on its way out, whichever of the two writes landed first.
                _queued.value = _queued.value - chain.key
                return@submit
            }
            if (store.find(chain.key) == null) {
                // The chain was crossed off between its order and its turn. A person who deleted a chain that
                // was waiting is a person who did not want its files, and a cycle that ran anyway would write
                // the record back and put the card up again.
                _queued.value = _queued.value - chain.key
                Log.i("yt-msd", "sync ${chain.key}: skipped, the chain was deleted while it waited")
                return@submit
            }
            if (waiting) {
                // This chain's turn has come: its card becomes the card that says syncing, and the line the
                // person has been watching becomes the sync's own again. The flag moves before the note is
                // shortened, so the repaint the note's own flow starts reads the sync that has just begun and
                // not the one that has just ended.
                _syncing.value = chain.key
                setStatus("Syncing $title" + syncingFrom(chain.address) + " ...")
            }
            _queued.value = _queued.value - chain.key
            // The phone's own reason to stay awake, held for exactly as long as this cycle is asking a host
            // for files (see [SyncKeepAwake]). A person who starts a library and puts the phone in a pocket
            // means it; a sync that stops because the phone took its radio to sleep is a sync that silently
            // failed, and the person finds out twenty minutes later.
            val awake = keepAwake
            awake?.begin()
            try {
                // The sync's two voices, built once because a cycle that has to be ordered twice says the
                // same two things both times.
                //
                // A progress line is the sync's voice. Once a cancel has answered, the sync has no voice:
                // "Downloading [8/8]" said over a "Sync canceled" is a screen that says the press did not
                // work, to a person who watched the press happen.
                val progress: (String) -> Unit =
                    { message -> if (pass == syncPass.get()) setStatus(message) }
                // Every file a sync keeps lands on the file page the moment it lands, because the file page
                // is a list of the files on the phone and a person watching a sync of a hundred files is a
                // person watching a list. The host's list of this sync is read by now, so the rows are the
                // host's rows with the phone's own bytes under them.
                val landed: (HostFile) -> Unit = {
                    _hostLists.value = _hostLists.value + (chain.key to phone.lastHostFiles)
                    refreshPlaying()
                }
                // Whether this failure is the wire and not the chain, which is the one kind a re-ask can
                // fix. `wireFault` is what the cycle said when it knew; the words are what is left when the
                // failure happened before a cycle could - opening a connection, reading a list.
                fun worthAskingAgain(result: SyncOutcome) =
                    !result.ok && (result.wireFault || SyncFault.connectionDropped(result.words))

                var outcome = phone.syncChain(chain, onProgress = progress, onLanded = landed)
                syncOrders += chain.key
                var attempt = 1
                while (attempt < SYNC_ATTEMPTS && pass == syncPass.get() && worthAskingAgain(outcome)) {
                    attempt++
                    Log.i("yt-msd", "sync ${chain.key}: the connection to the host stopped; ordering " +
                        "attempt $attempt of $SYNC_ATTEMPTS")
                    setStatus(retrySyncWords(title, attempt), StatusKind.INFO)
                    runCatching { Thread.sleep(RETRY_PAUSE_MS) }
                    if (pass != syncPass.get()) break
                    outcome = phone.syncChain(chain, onProgress = progress, onLanded = landed)
                    syncOrders += chain.key
                }
                // The record this cycle started with is as old as the cycle. A person who changed the
                // quality, paused the chain, or bound it to a network while the cycle was running
                // changed the stored chain; writing this older copy over the top of it would undo what
                // they did - which is how a phone that paused a chain, and left the phone alone for the
                // cycle to finish, found the card saying the chain was not paused and kept the full
                // copy. A cycle owns the fields a cycle learns. The rest of the record is whatever the
                // chain is when the cycle says it is done.
                val current = store.find(chain.key) ?: chain

                val synced = current.copy(
                    hostChainName = phone.openedChainName.ifEmpty { current.hostChainName },
                    protocolVersion = phone.openedVersion ?: current.protocolVersion,
                    lastSynced = if (outcome.ok) System.currentTimeMillis() else current.lastSynced,
                    lastSeen = System.currentTimeMillis(),
                    // The shape the folder is in is a fact this cycle learned, and only a cycle that
                    // finished every file of it gets to write it: a sync that stopped with half the files
                    // pulled left the folder a mix of shapes, and a chain that wrote down the shape it
                    // asked for would tell the next sync that the mix is what it is keeping.
                    storedQuality = if (outcome.ok) outcome.storedQuality else current.storedQuality,
                )
                _chains.value = store.save(synced)
                if (outcome.ok) showChain(synced, phone.lastHostFiles)
                if (pass == syncPass.get()) {
                    setStatus(
                        outcome.words + " - " + title + hostTail(chain.address) +
                            if (outcome.ok) "" else "  Nothing was deleted.",
                        if (outcome.ok) StatusKind.SUCCESS else StatusKind.ERROR,
                    )
                } else {
                    // The sync ran to an answer after the press, on a socket the press closed. Its words
                    // do not go on the screen; they go in the log, where the number of files it got down
                    // before the socket went is the thing worth knowing about a canceled sync.
                    Log.i("yt-msd", "sync ${synced.key}: canceled mid-pull, pulled=" + outcome.pulled)
                }
                Log.i("yt-msd", "sync ${synced.key}: ok=" + outcome.ok + " pulled=" + outcome.pulled +
                    " deleted=" + outcome.deleted + " failed=" + outcome.failed.size +
                    " wireFault=" + outcome.wireFault)
            } catch (problem: Exception) {
                if (pass != syncPass.get()) {
                    // Cancel Sync hung up the socket this pull was reading. The file it was reading did not
                    // arrive, nothing was deleted, and the words the person needs are the words the press
                    // answered with - a socket error is a word about this phone's plumbing, said to a person
                    // who just told the plumbing to stop.
                    Log.i("yt-msd", "sync ${chain.key}: canceled with a file in mid-pull")
                } else {
                    setStatus(
                        "Syncing $title stopped: " + (problem.message ?: problem.javaClass.simpleName) +
                            "  Nothing was deleted.",
                        StatusKind.ERROR,
                    )
                }
                Log.w("yt-msd", "sync ${chain.key} stopped: ${problem.message}")
            } finally {
                // The phone may go back to sleep: the wake lock is held for the asking and not a moment
                // past it, whatever the cycle did - every file, half of them, or none of them.
                awake?.end()
                // A sync a cancel skipped over must not clear the flag of a sync a person ordered after
                // the cancel.
                if (pass == syncPass.get()) _syncing.value = null
                // Whatever this cycle did to the phone's folders - pulled, deleted, stopped with half of it
                // arrived - the card's numbers and the Settings page's total are the folders as they stand now,
                // so they are walked again off the disk rather than guessed at from the cycle's own counts.
                measureDataOnPhone()
            }
        }
    }

    /**
     * The two places a sync says which machine it is talking to, and the answer for a phone that is not in
     * developer mode: nothing.
     *
     * A person following a sync on a phone reads the chain's name, and the card under their finger already
     * names the machine its songs come from; an address in the middle of a sentence about files is the app
     * reciting its own socket. It comes back with developer mode, where the number a chain's card does not
     * carry and a support answer needs is exactly the thing being looked for.
     */
    private fun syncingFrom(address: String): String =
        if (developerMode.value) " from $address" else ""

    private fun hostTail(address: String): String =
        if (developerMode.value) " ($address)" else ""

    /**
     * The note the Sync page shows about the chains waiting for the phone's one sync thread, or null when
     * nothing is waiting.
     *
     * A line of its own on the page, and not the status line, because the status line is the sync's own voice:
     * it says something new with every file that lands, so a note written there is gone inside a second -
     * which is the exact moment a person watching two chains wants to know which one is next.
     */
    fun queuedSyncWords(): String? =
        queuedWords(cardTitle(_syncing.value), _queued.value.mapNotNull { key -> cardTitle(key) })

    /**
     * The name a chain's card is titled with, for a sentence that has to say which chain it means - and null
     * for a key the cards no longer hold, which is a chain that was crossed off while it was syncing.
     */
    private fun cardTitle(key: String?): String? = key?.let { wanted ->
        _chains.value.firstOrNull { it.key == wanted }
            ?.let { chain -> chain.name.ifEmpty { chain.hostChainName.ifEmpty { chain.code } } }
    }

    /**
     * Stop the syncs running and queued, until the next sync check.
     *
     * A Force Sync on a chain whose host is answering slowly, and a timed pass that queued a sync for
     * every chain the phone follows, are work a person can want off in the middle of them - the PC is a
     * laptop across the room, the phone is about to leave the Wi-Fi it is on, the person is going out.
     * The press stops a running pull by hanging up the socket it is reading (a phone cannot unreceive the
     * bytes it is being sent, and it can refuse the next ones), and it drops every chain sitting in the
     * worker's queue by moving the number a queued sync is checked against.
     *
     * It is not a pause. [pauseSync] gates the timed passes and lets a Force Sync through; this is the
     * other thing - it stops what is running now, and it stops nothing after the next check. The next
     * timed pass is queued under a new number and reads its gates as it always did, and so does the next
     * Force Sync. A chain's pause, binding and interval are untouched.
     */
    fun cancelRunningSyncs() {
        syncPass.incrementAndGet()
        _syncing.value = null
        // Every chain that was waiting its turn is waiting on a number that is no longer the phone's number,
        // so it is taken off the note here as well as off the worker: the person said stop, and a page still
        // naming a chain that is not going to run is a page arguing with them.
        _queued.value = emptyList()
        // The one way to stop a pull in the middle of a file is to stop the socket it is reading, and a
        // pull that lost its socket is a file that did not arrive - which is the one outcome that leaves
        // nothing deleted and the chain's folder exactly as it was.
        sync?.close()
        setStatus("Sync canceled. Nothing the phone had queued is going to run. The next sync " +
            "check, and any Force Sync, start again.")
    }

    /** A card's Force Sync. It runs through no gate, as the desktop's card's press runs through none. */
    fun forceSync(chain: PhoneChain) {
        syncChain(store?.find(chain.key) ?: chain, manual = true)
    }

    /**
     * Order every chain this phone follows to sync, now, in the order its cards are in.
     *
     * The desktop has this on every card's row and on its toolbar; a phone's cards are already one press
     * each, and the press that reaches them is the header's - so the header's press carries both jobs, and
     * the Sync page carries the button ([allChainsSyncWords] is what either of them says). A press is an
     * order, so this reads no gate: a chain's pause and its Wi-Fi binding hold the timer back and nothing
     * a person asked for, which is the rule `SyncGate` was written from and the same rule a card's Force
     * Sync runs by.
     *
     * The chains are ordered in the order the cards are in, on the phone's one sync thread, one after
     * another: four chains are four folders brought up to date, not four sockets fighting over one radio.
     * The chains a press already has running or queued are named in [allChainsSyncWords] rather than
     * ordered twice.
     *
     * Returns how many chains this press ordered, which is what a check reads and what the page says.
     */
    fun forceSyncAllChains(): Int {
        val store = store ?: return 0
        val cards = _chains.value
        if (cards.isEmpty()) {
            setStatus("This phone follows no chains yet. Add a chain to sync it.")
            return 0
        }
        val already = cards.filter { it.key == _syncing.value || _queued.value.contains(it.key) }
        val ordered = cards - already.toSet()
        ordered.forEach { chain -> syncChain(store.find(chain.key) ?: chain, manual = true) }
        setStatus(allChainsSyncWords(ordered.size, already.size))
        Log.i("yt-msd", "every chain ordered: started=" + ordered.map { it.name } +
            " already running or queued=" + already.map { it.name })
        return ordered.size
    }

    /**
     * One timed pass over every chain.
     *
     * Public because it is the thing a check reads: the timer below calls nothing else. A pass that
     * finds a paused chain, a chain bound to a network this phone is not on, or a chain already syncing
     * leaves that chain alone and says why, and goes on to the next - the desktop's pass does the same,
     * and a phone that stopped a pass at the first paused chain would leave the rest of a person's PCs
     * unsynced until the pause ended.
     */
    fun autoSyncPass(now: Long = System.currentTimeMillis()) {
        val phone = sync ?: return
        // Written before the pass is handed out and not after it finishes: a pass that queues four chains
        // takes an hour, and the next one is due by the interval from when this one started, not from when
        // the last folder came down.
        lastAutoPassAt = now
        val ssid = phone.currentSsid()
        _chains.value.forEach { chain ->
            if (_syncing.value == chain.key) return@forEach
            // A pass that queued a chain and ran again before that chain's turn came would queue it twice, and
            // the person would wait for the same folder twice in a row.
            if (_queued.value.contains(chain.key)) return@forEach
            val skip = SyncGate.reasonToSkip(chain, now, ssid)
            if (skip != null) {
                setStatus("Skipped " + chain.name.ifEmpty { chain.code } + " - " + skip)
                return@forEach
            }
            syncChain(chain, manual = false)
        }
    }

    /**
     * Run a timed pass now, if the pass this phone's interval promised is overdue.
     *
     * The interval is a thread inside this process, and Android does not promise a backgrounded app its
     * threads: a phone that went into a pocket at eleven with an hour's interval does not run the noon pass
     * at noon - it runs it when the phone decides to give this app its threads back, which may be when the
     * person lifts the phone, and may be an hour after that. This is the part that is in the app's own
     * hands: the moment the window is back on screen, a pass that is genuinely late runs, and a pass that is
     * not stays off the radio.
     *
     * A pass that never ran is measured from this view model's own start and not from nothing at all, so a
     * phone that just opened is not "overdue" - the first pass the interval arms is already coming, three
     * seconds after the window paints. Nothing runs over a chain that is already syncing or queued, and
     * every chain still passes its own gates here exactly as it does on the timer, so a chain bound to the
     * office Wi-Fi is still skipped on the kitchen sofa.
     *
     * Returns whether a pass ran, which is what a check reads.
     */
    fun autoSyncPassIfOverdue(now: Long = System.currentTimeMillis()): Boolean {
        val minutes = _interval.value
        if (minutes <= 0) return false
        if (_syncing.value != null || _queued.value.isNotEmpty()) return false
        val since = if (lastAutoPassAt > 0L) now - lastAutoPassAt else now - startedAt
        if (since < minutes * 60_000L) return false
        autoSyncPass(now)
        return true
    }

    /**
     * Run a pass every [minutes] minutes, or stop the timer when [minutes] is zero.
     *
     * Zero is the setting the desktop's spin box does not have and a phone needs: the interval is the
     * phone's, and a person who wants to be the one who decides when the radio wakes sets it to nothing.
     *
     * The timer runs while the app is running, and stops with it. A phone app that syncs after the
     * person has left it needs a foreground service, a notification, and a reason in that notification;
     * this app has none of those, and says so on its own status line rather than implying that a chain
     * is being kept up to date with the app shut.
     */
    fun armAutoSync(minutes: Int, announce: Boolean = true) {
        timer?.cancel(true)
        timer = null
        val store = store ?: return
        val bounded = store.setIntervalMinutes(minutes)
        _interval.value = bounded
        if (bounded <= 0) {
            if (announce) setStatus("Auto sync is off - " + ChainSettings.words(bounded) + ".")
            return
        }
        timer = beats.scheduleAtFixedRate(
            { autoSyncPass() },
            FIRST_PASS_DELAY_MILLIS,
            bounded * 60_000L,
            TimeUnit.MILLISECONDS,
        )
        if (announce) setStatus("Auto sync is on - " + ChainSettings.words(bounded) + ", while the app is open.")
    }


    // -- what a card offers ---------------------------------------------------------------

    /**
     * Pause a chain's timed syncs.
     *
     * [seconds] is the desktop's own set of durations - 30 minutes to 1 week, and -1 for "until I say
     * otherwise" - and it is stored the desktop's way, as a wall-clock end time with -1 meaning forever
     * (`paused_until` in `GUI Source Code/yt_msd/sync/config.py`). A pause stored as a countdown is a
     * pause that runs out while the phone is in a pocket, and a pause that runs out is a sync the person
     * did not ask for.
     */
    fun pauseSync(chain: PhoneChain, seconds: Int) {
        val store = store ?: return
        val until = if (seconds < 0) ChainStore.PAUSED_FOREVER else System.currentTimeMillis() + seconds * 1000L
        val paused = store.save((store.find(chain.key) ?: chain).copy(pausedUntil = until))
        _chains.value = paused
        setStatus("Sync paused for " + chain.name.ifEmpty { chain.code } + ": " +
            paused.first { it.key == chain.key }.pauseWords(System.currentTimeMillis()) +
            ". Force Sync on the card runs through a pause.")
    }

    /** End a pause. The desktop's card says "Resume Sync" when a chain is paused, and means it. */
    fun resumeSync(chain: PhoneChain) {
        val store = store ?: return
        _chains.value = store.save((store.find(chain.key) ?: chain).copy(pausedUntil = 0L))
        setStatus("Sync resumed for " + chain.name.ifEmpty { chain.code } + ".")
    }

    /**
     * Bind a chain's timed syncs to a Wi-Fi network.
     *
     * [ssid] is the name the phone read for the network it was standing on at the moment of the press - the
     * card's Wi-Fi press offers that one and no other, so the phone is never asked to prove a name a person
     * typed from memory ([WifiBind] holds the ask, and offers nothing at all when the phone has not said a
     * name). An empty [ssid] is no network at all, which is what a bound chain's `Unbind Wi-Fi` press writes,
     * and puts the chain back on syncing anywhere. [SyncGate] treats a phone that cannot read its own network
     * as a gate it cannot pass, saying so. The desktop binds the same way (`wifi_ssid` on its chain record) and
     * gates the same way (`_chain_can_sync_now`), and gates nothing on a press.
     */
    fun bindWifi(chain: PhoneChain, ssid: String) {
        val store = store ?: return
        val binding = ssid.trim()
        val bound = store.save((store.find(chain.key) ?: chain).copy(wifiSsid = binding))
        _chains.value = bound
        setStatus(if (binding.isEmpty())
            "Wi-Fi binding cleared for " + chain.name.ifEmpty { chain.code } + " - it syncs on any network."
        else
            "Chain " + chain.name.ifEmpty { chain.code } + " now syncs on $binding only. Force Sync " +
                "on the card runs on any network.")
    }

    /**
     * Change the shape a chain keeps its files in, and say what the next sync will do about it.
     *
     * The switch is not a rename of what is on the phone. A full copy and a 96k copy are the same name on
     * this phone now, so the chain's record is what knows the difference, and the next sync reads it: it
     * pulls the folder again in the shape the chain has just been set to, landing each file on top of the
     * copy of the other shape, and it removes the files of the shape the chain has stopped keeping.
     * [ChainSync.plan] is that rule, and it needs no help from here.
     */
    fun setQuality(chain: PhoneChain, quality: String) {
        val store = store ?: return
        val wanted = Protocol.normalizePullProfile(quality)
        _chains.value = store.save((store.find(chain.key) ?: chain).copy(quality = wanted))
        setStatus("Chain " + chain.name.ifEmpty { chain.code } + " keeps " +
            ChainSync.qualityWords(wanted) + ". Force Sync pulls the folder again in that shape.")
        refreshPlaying()
    }

    /**
     * Cross a chain off, and take the files it pulled off the phone with it.
     *
     * The desktop's `_delete_chain` leaves its chain folders exactly where they are, and this phone used to
     * copy that sentence word for word. It was the wrong copy. On a PC the folder a chain was copied into
     * is a folder a person can open, play from, and delete by hand; on a phone the copy lives inside the
     * app's own storage, the player lists the chains still on the cards and nothing else, and there is no
     * file manager in the app - so a chain crossed off left its recordings on the phone with no door left
     * anywhere in the app to reach them, and the only way to get the room back was to clear the app's data,
     * every chain with every chain's. Deleting the chain is the door, and the card's confirmation says what
     * it is about to do before it asks.
     *
     * The record goes at once, so the card is off the screen on the press. The folder goes on the worker,
     * the way every folder this app touches goes on the worker: it is the app's own folder, but it can hold
     * a person's whole chain, and a window that stops to delete it is a window that stopped. The phone's
     * total is re-walked behind the delete, so the number the Settings page is repainted with is the number
     * after the files came off.
     */
    fun deleteChain(chain: PhoneChain) {
        val store = store ?: return
        val remaining = store.remove(chain.key)
        _chains.value = remaining
        _hostLists.value = _hostLists.value - chain.key
        // A chain that was waiting its turn is crossed off with the rest of them, and its turn does not run.
        _queued.value = _queued.value - chain.key
        if (sync?.connectedKey == chain.key) sync?.close()
        if (_playing.value?.key == chain.key) {
            _playing.value = null
            _tracks.value = emptyList()
        }
        // Its tab goes with it, and the player moves to the tab at the front of the strip - which is the
        // YouTube search tab when this was the phone's only chain.
        publishTabs()
        val words = chain.name.ifEmpty { chain.code }
        work.submit {
            val gone = sync?.deleteChainFiles(chain, remaining) ?: 0
            setStatus("Chain $words deleted, and its $gone file(s) came off the phone.")
            // Behind the delete, and so off the folders as they now are: the chain's folder is one fewer
            // folder walked, and a chain whose name was another chain's name is the case where the folder
            // the total was standing on belongs to a chain still on the cards and was left alone.
            measureDataOnPhone()
        }
    }

    // -- the player's list ----------------------------------------------------------------

    /**
     * Put a chain's host list on the player, in the shape that chain keeps.
     *
     * The list the sync pulled is published either way, so the chain's tab is the folder as it now stands the
     * moment the person presses it. What the sync does not get to do is move the player: the chain that just
     * synced is not the chain the person is listening to. A phone whose person pressed a tab is a phone whose
     * person chose a tab, and a timed pass - or a Force Sync pressed on the Sync page, the other page in the
     * app - that filled the player page with another machine's folder in the middle of a shuffle took the list
     * out from under the bar that was walking it. The bar's Next is then a file of a folder the screen is not
     * showing, its Previous is a track the shuffle has already played, and the row it was standing on is gone.
     *
     * The one case a sync still chooses the tab is the case where the player has no chain to show: nothing
     * chosen yet, and the YouTube search tab, which is what a phone with no chain on the screen is showing.
     * The files of a chain that has just finished its first sync are otherwise on the phone and nowhere to
     * press them.
     */
    private fun showChain(chain: PhoneChain, host: List<HostFile>) {
        _hostLists.value = _hostLists.value + (chain.key to host)
        publishTabs()
        val shown = _playing.value
        if (shown == null || shown.key == chain.key) selectTab(chain.key)
    }

    /**
     * Rebuild the player's rows from the chain it is showing and the shape that chain keeps.
     *
     * The record is read back out of the store and not taken from the window's own copy: a card's row is a
     * snapshot of a chain from the moment the window drew it, and a shape change writes a new record, so a
     * rebuild that used the snapshot would rename nothing and the list would go on naming files the next
     * sync is not going to pull.
     */
    private fun refreshPlaying() {
        val shown = _playing.value ?: return
        val chain = store?.find(shown.key) ?: shown
        _playing.value = chain
        _tracks.value = rowsFor(chain)
    }

    /** The chain the player is showing. Null before any chain has synced. */
    fun playingChainOrNull(): PhoneChain? = _playing.value

    /**
     * Take one file the host offers, and hand the arrived file to [onTaken] to play.
     *
     * This is the phone's `Take`, and it is the only press on the player page. The desktop's player has
     * a file list and a bar, and a phone's list is a host's list - so the one press that gets a track
     * onto a phone gets it onto the phone *and* starts it, which is what a person pressing it wants, and
     * is why there is no second press beside it.
     *
     * A file already on the phone is played without asking the host for it again. That is not an
     * optimisation: a chain keeping 128k copies that pulled them on a sync has them under the name a
     * take would write them under, and a phone that re-pulled to play a file it has is a phone using
     * its radio to do nothing.
     */
    fun take(track: Track, onTaken: (Boolean, String, File) -> Unit = { _, _, _ -> }) {
        val chain = _playing.value
        if (chain == null) {
            setStatus("There is no chain on the player. Sync one first.")
            return
        }
        val folder = folderFor(chain)
        val target = File(folder, track.local)
        if (target.isFile) {
            setStatus("${track.name} is already on the phone.")
            onTaken(true, _status.value.text, target)
            return
        }
        val phone = sync ?: return
        setStatus("Taking ${track.name} as ${track.local} ...")
        work.submit {
            val (arrived, note, file) = phone.take(chain, HostFile(track.name, track.size, track.sha256))
            setStatus(note)
            Log.i("yt-msd", "take ${track.name}: ok=$arrived $note")
            onTaken(arrived, note, file)
        }
    }

    /**
     * Where a track's copy lives on this phone, in the shape the chain being played keeps it.
     *
     * The chain showing is the first place the file is looked for, and it is where it lies for every press that
     * comes off the tab's own rows. The second look is for the session standing on a file of a chain the window
     * has moved off: the bar's Play puts that file on the player again - a finished track replayed from the
     * top, a paused one taken up - and the tab pressed since then has no such file in its folder. Answering
     * `not on the phone yet` about it was a lie: the bytes are on the phone, they are in another chain's
     * folder, and the chain that is holding them is the only answer there is.
     */
    fun fileFor(track: Track): File {
        val chain = _playing.value ?: return File(track.local)
        val shown = File(folderFor(chain), track.local)
        if (shown.isFile) return shown
        val home = _chains.value.firstOrNull {
            it.key != chain.key && File(folderFor(it), track.local).isFile
        } ?: return shown
        return File(folderFor(home), track.local)
    }

    /**
     * Where a track's copy lives, in the folder of the chain it belongs to and not of the chain showing.
     *
     * A shuffle that walks the whole pool stands the bar on a file of a tab other than the one it started on;
     * its bytes are in that chain's folder, and the phone has one folder per chain for the reason the desktop
     * has - two PCs' `Sermon 12.mp3` are two files.
     */
    fun fileFor(track: Track, chainKey: String): File {
        val chain = store?.find(chainKey) ?: return File(track.local)
        return File(folderFor(chain), track.local)
    }

    /** The pings sent to keep the phone's one connection warm, which is what a check reads. */
    fun warmPings(): Long = sync?.warmPings() ?: 0L

    /** True when the phone is parked on a connection it is keeping warm - the state the view-model
     *  leaves the phone in when a list is on screen and nobody has pressed anything. */
    fun keepingWarm(): Boolean = sync?.keepingWarm() == true

    /**
     * The address the phone names on `AUTH`, for a check that speaks against the recorded session.
     *
     * See [PhoneSync.clientIpForChecks]: the recording is a recording of frames, and a frame that names
     * this machine's address is not the frame the recording has.
     */
    internal fun nameClientIpForChecks(address: String) {
        sync?.clientIpForChecks = address
    }

    /**
     * Hang up the phone's connection, as a host that has had enough of this session would.
     *
     * A phone keeps its connection warm after a sync, and a check whose host answers one session and then
     * closes the socket - which is what the recorded host does, having walked its recording - needs the
     * phone to pair again before the next sync is worth asking for. A person gets this by deleting the
     * chain and adding it; a check gets it here.
     */
    internal fun dropConnectionForChecks() {
        sync?.close()
    }

    /**
     * The network this phone is on, which is the only network a card's Wi-Fi press offers to bind a chain to.
     *
     * Empty is the honest answer while the phone has not let this app see its Wi-Fi, or while the phone's own
     * location is switched off - and the press says that in [WifiBind]'s words rather than putting up a box for
     * the name to be typed into, because a name typed from memory is a name the phone then fails to prove on
     * every timed sync it tries. The desktop is the same ask with an easier life: it reads its own network
     * (`get_current_wifi_ssid`) and a PC says it.
     */
    fun currentSsid(): String = sync?.currentSsid() ?: ""

    /**
     * The shapes a chain can be set to, in the order the Add Chain page and a chain's card show them.
     *
     * Per chain and nowhere else. The size a chain's folder is on a phone is a fact about the folder that
     * chain mirrors - 400 tracks of an hour at 320 kbps is 57 GB, and a chain of sermons at 96k is 4 GB -
     * so the choice is made when the chain is made, on its Add Chain page, and changed on its card. A
     * phone with one Settings row for every chain has one answer for every PC it is joined to, which is
     * not two PCs' libraries and not one phone's problem.
     */
    fun qualityChoices(): List<String> = ChainSync.QUALITIES

    /**
     * The chain's card, as it reads right now.
     *
     * The chain's folder is listed once and both of the numbers on the card come off that one listing: how many
     * files the chain has, and what those files cost this phone (see [ChainSync.bytesOf]). The card is the
     * person's own account of a PC - what it holds, how big it is here, when it last answered - and the size is
     * the number that says whether a chain is worth a Force Sync before a phone runs out of room.
     */
    fun cardRows(chain: PhoneChain): List<String> {
        val files = filesForChain(chain)
        return ChainSync.cardRows(
            chain, files.size, ChainSync.bytesOf(files), System.currentTimeMillis(), developerMode.value,
        )
    }


    /**
     * The Settings page's interval. Zero is "only when pressed".
     *
     * The number is written down before it is announced, so a phone restarted between a setting and a
     * sync starts with the interval the person set, exactly as the desktop reads `auto_sync_interval_mins`
     * from its config file at startup.
     */
    fun setInterval(minutes: Int) {
        armAutoSync(minutes)
    }

    /**
     * Developer mode's box: show this phone's own numbers, or hide them, and say which was chosen.
     *
     * Stored before it is announced, for the interval's reason: the setting is the phone's, so a phone that
     * was put into developer mode and then restarted comes back in developer mode, and the words the press
     * answered with are what the next paint of the rows, the cards and the next sync line will show.
     *
     * It is a word about how the app says things and not a request to a host: nothing here asks a PC anything,
     * closes a socket or touches a chain's record, which is why it lives on the one page the phone's own
     * settings are on and not on a chain's card, where a press would be one PC's and there would have to be
     * one box per PC for one phone.
     */
    fun setDeveloperMode(on: Boolean) {
        val store = store ?: return
        val wanted = store.setDeveloperMode(on)
        _developer.value = wanted
        setStatus("Developer mode " + ChainSettings.developerWords(wanted) + ".")
    }

    /**
     * Put the timers, the connection and the threads away.
     *
     * `onCleared` is the lifecycle's own call and is protected, so a check that ends a view-model - which is
     * what every check in `SyncViewModelTest` has to do, because a view-model holds a thread and a socket -
     * needs a way in that is not a subclass.
     */
    internal fun shutdown() {
        onCleared()
    }

    override fun onCleared() {
        timer?.cancel(true)
        timer = null
        sync?.close()
        // The player outlives every window, so this is the one place it is put away: the view model going is
        // the app going. A window that is being rebuilt for a new screen is not this, and does not press it.
        // The phone's own service and the session on the phone go with the sound (see [PhonePlayback.putAway]).
        PhonePlayback.putAway()
        work.shutdownNow()
        // The cover thread goes with it. An ask of the web that is still on its way when the app is gone has
        // nowhere left to arrive at, and a picture nobody is playing any more is not worth a socket.
        coverWork.shutdownNow()
        // The measurement thread goes the same way: a folder being walked for a label nobody is going to read
        // again is a disk being read for nothing.
        meterWork.shutdownNow()
        // And the chain search with them: a network being asked about a window that has gone is 5,000 probes
        // into nobody's answer.
        scans.shutdownNow()
        // The YouTube thread goes the same way. A search or a stream address still on its way when the app is
        // gone has no list left to arrive on and no player left to play it.
        youtubeWork.shutdownNow()
        beats.shutdownNow()
    }

    companion object {
        /** The first timed pass is a little after the window opens, not on top of it. */
        const val FIRST_PASS_DELAY_MILLIS = 3_000L

        /**
         * How many times one chain's sync cycle is ordered when the connection to its host stops.
         *
         * Two, because the failure this exists for - a phone whose radio took a nap in the middle of a file
         * (see [SyncKeepAwake]) - is fixed by the first re-ask, and a host that is genuinely off the network
         * should not be knocked on four times by every chain a person follows. A cycle that brings a folder
         * part way and drops the wire is a cycle whose next attempt reads the index, keeps what landed, and
         * pulls from where it stopped, so a retry costs the files that did not arrive and nothing else.
         */
        const val SYNC_ATTEMPTS = 2

        /**
         * How long to sit before asking again, in milliseconds.
         *
         * Long enough for a radio that dropped a connection to have picked it back up, and short enough that
         * a person watching the status line sees the second attempt start while they are still looking at the
         * first. The worker sleeps and not the phone: this thread owns no socket and no screen.
         */
        const val RETRY_PAUSE_MS = 2_000L

        /**
         * What the phone says between a sync whose connection stopped and the second try at it.
         *
         * The re-ask has to be visible, because it costs a person time, and it has to say that this is the
         * phone asking again and not the chain being broken - the difference [SyncFault] draws and the
         * difference a person acts on.
         */
        fun retrySyncWords(title: String, attempt: Int): String =
            "The connection to $title stopped. Starting $title again " +
                "(try $attempt of $SYNC_ATTEMPTS) - the files that landed stay on the phone."

        /**
         * What the phone says when every chain it follows has been ordered to sync.
         *
         * The count is the sentence, because the question the press asks is whether all of them went; a chain
         * already running or already queued is named rather than ordered twice, so a person who double-taps
         * twice does not wonder whether they started something twice.
         */
        fun allChainsSyncWords(started: Int, alreadyWaiting: Int): String {
            val ordered = when (started) {
                0 -> "No chain was free to start"
                1 -> "1 chain is syncing now"
                else -> "$started chains are syncing now, one after the other"
            }
            val waiting = when (alreadyWaiting) {
                0 -> ""
                1 -> "  1 chain was already running or queued."
                else -> "  $alreadyWaiting chains were already running or queued."
            }
            return "$ordered.$waiting"
        }

        /**
         * A pause's durations, in seconds, in the order a card lists them, with the desktop's words.
         *
         * These are the desktop's client chain card's Pause menu, in `GUI Source Code/yt_msd/sync/dialogs.py`
         * (its `durations` list), -1 included: `pause_client_chain()` turns any other duration into
         * "now + duration_seconds", so a zero-length pause is a pause that has already expired by the time
         * the card is rebuilt, and -1 is the sentinel both `pause_client_chain()` and
         * `is_client_chain_paused()` treat as "paused until the person resumes it".
         */
        val PAUSE_DURATIONS: List<Pair<String, Int>> = listOf(
            "30 Minutes" to 30 * 60,
            "1 Hour" to 1 * 3600,
            "2 Hours" to 2 * 3600,
            "5 Hours" to 5 * 3600,
            "12 Hours" to 12 * 3600,
            "24 Hours" to 24 * 3600,
            "1 Week" to 7 * 86400,
            "Forever (Until Re-enabled)" to -1,
        )

        /**
         * The note that says a chain is waiting its turn behind the chain the phone is syncing.
         *
         * The waiting chains are named, because the question a person who has just pressed Force Sync on a
         * second card is asking is whether that press was heard at all. [running] says whose sync they are
         * waiting for; it is null in the one case where the chain that was syncing has been crossed off in the
         * meantime, which is the case that has no name left to give.
         */
        fun queuedWords(running: String?, waiting: List<String>): String? {
            if (waiting.isEmpty()) return null
            val who = when (waiting.size) {
                1 -> waiting.first()
                2 -> waiting.joinToString(" and ")
                else -> waiting.dropLast(1).joinToString(", ") + " and " + waiting.last()
            }
            val waits =
                if (waiting.size == 1) "is queued to sync - it starts" else "are queued to sync - each starts"
            val ahead = if (running == null) "the chain that is syncing finishes" else "$running finishes"
            return "$who $waits as soon as $ahead."
        }
    }
}
