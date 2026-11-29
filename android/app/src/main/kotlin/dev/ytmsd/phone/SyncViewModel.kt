// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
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
package dev.ytmsd.phone

import android.content.Context
import android.util.Log
import dev.ytmsd.protocol.Lan
import dev.ytmsd.protocol.Protocol
import java.io.File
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
 * [local] is the file this phone holds for the host's [name] - the host's own name for a chain keeping
 * the full copy, `title-128k-phone.mp3` for a chain keeping 128k - which is why it is computed from
 * [Protocol.transcodedName] rather than remembered: the name is a rule, and a row that remembered a name
 * would be a row that could be out of date with it.
 */
data class Track(val name: String, val size: Long, val sha256: String, val local: String) {

    /** Is this track's copy on this phone right now? */
    fun isOnPhone(folder: File): Boolean = File(folder, local).isFile
}

/** A chain a scan answered, as the Add Chain page lists it. */
data class ChainCard(val chain: FoundChain, val label: String)

class SyncViewModel : ViewModel() {

    private val work = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "yt-msd-phone").apply { isDaemon = true }
    }

    private val _chains = MutableStateFlow<List<PhoneChain>>(emptyList())
    val chains: StateFlow<List<PhoneChain>> = _chains.asStateFlow()

    private val _status = MutableStateFlow("Nothing asked yet.")
    val status: StateFlow<String> = _status.asStateFlow()

    private val _tracks = MutableStateFlow<List<Track>>(emptyList())
    val tracks: StateFlow<List<Track>> = _tracks.asStateFlow()

    private val _found = MutableStateFlow<List<ChainCard>>(emptyList())
    val found: StateFlow<List<ChainCard>> = _found.asStateFlow()

    private val _interval = MutableStateFlow(ChainSettings.DEFAULT_INTERVAL_MINUTES)
    val intervalMinutes: StateFlow<Int> = _interval.asStateFlow()

    /** The chain a sync is running on right now, so its card can say so and no pass starts it twice. */
    private val _syncing = MutableStateFlow<String?>(null)
    val syncingKey: StateFlow<String?> = _syncing.asStateFlow()

    /** The chain whose list the player page is showing. The player plays one chain's files at a time. */
    private val _playing = MutableStateFlow<PhoneChain?>(null)
    val playingChain: StateFlow<PhoneChain?> = _playing.asStateFlow()

    private var store: ChainStore? = null
    private var sync: PhoneSync? = null
    private var timer: ScheduledFuture<*>? = null

    /**
     * The chains this phone follows, and the files it is holding for them.
     *
     * Both go on the screen as the window starts, the way the desktop's chain cards are on the screen the
     * moment it opens: a chain this phone has synced with is on the screen before any scanning, and the
     * files a chain pulled are playable the moment the app opens. A window that said "Nothing asked yet"
     * about a phone with forty files on it would be a window lying about what it can do.
     */
    fun init(context: Context) {
        store = ChainStore(context)
        sync = PhoneSync(context) { message -> _status.value = message }
        _chains.value = store!!.all()
        _interval.value = store!!.intervalMinutes()
        // The shape a new chain starts with is the shape the chains already on the phone are keeping, so a
        // phone that has been keeping 128k copies does not add a chain that pulls full files.
        defaultQuality = _chains.value.firstOrNull()?.quality ?: Protocol.PULL_PROFILE_RAW
        _status.value = when {
            _chains.value.isNotEmpty() ->
                _chains.value.size.toString() + " chain(s). Force Sync on a card, or leave it to " +
                    ChainSettings.words(_interval.value) + "."
            filesOnPhone().isNotEmpty() ->
                filesOnPhone().size.toString() + " file(s) on the phone. Add a chain to take more."
            else -> "Nothing asked yet. Add a chain to start."
        }
        showLocalFiles(_chains.value.firstOrNull())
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
    private fun showLocalFiles(chain: PhoneChain?) {
        val phone = sync ?: return
        chain ?: return
        _playing.value = chain
        _tracks.value = phone.localFiles(chain).map { file ->
            Track(file.name, file.length(), "", file.name)
        }
    }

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
     */
    fun scanForChains(code: String = "") {
        val wanted = code.trim()
        _status.value = if (wanted.isEmpty())
            "Scanning for visible chains ..."
        else
            "Scanning for chain $wanted ..."
        work.submit {
            val phone = sync ?: return@submit
            val (found, words) = phone.scan(Lan.candidateTargets(), scanPorts(), wanted)
            _found.value = found.map { card -> ChainCard(card, card.name.ifEmpty { "chain " + card.code }) }
            _status.value = words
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
     */
    fun addChain(name: String, ip: String, code: String, port: Int = Protocol.SYNC_PORT_START) {
        val chainName = name.trim()
        val address = ip.trim()
        val wanted = code.trim()
        if (chainName.isEmpty()) {
            _status.value = "Name this chain first. Its name is the title of its card."
            return
        }
        if (address.isEmpty()) {
            _status.value = "Type the host's address - an IP like 192.168.1.20, or press Scan and press the chain."
            return
        }
        if (port !in 1..65535) {
            _status.value = "$port is not a port number. A host's port is the number beside its address."
            return
        }
        if (!Protocol.isSyncCode(wanted)) {
            _status.value = "A sync code is the four digits the host shows on its chain card. " +
                "Press Scan for the chains this host is willing to be found by."
            return
        }
        val chain = PhoneChain(
            ip = address,
            port = port,
            code = wanted,
            name = chainName,
            quality = defaultQuality,
            lastSeen = System.currentTimeMillis(),
        )
        val store = store ?: return
        _chains.value = store.save(chain)
        _found.value = emptyList()
        _status.value = "Chain $chainName added at $address:$port. Syncing it now."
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
     */
    fun syncChain(chain: PhoneChain, manual: Boolean) {
        val phone = sync ?: return
        val store = store ?: return
        val title = chain.name.ifEmpty { chain.hostChainName.ifEmpty { chain.code } }
        if (_syncing.value == chain.key) {
            _status.value = "$title is syncing already. One chain at a time on a phone."
            return
        }
        if (!manual) {
            val skip = SyncGate.reasonToSkip(chain, System.currentTimeMillis(), phone.currentSsid())
            if (skip != null) {
                _status.value = "Skipped $title - " + skip
                return
            }
        }
        _syncing.value = chain.key
        _status.value = "Syncing $title from " + chain.address + " ..."
        work.submit {
            try {
                val outcome = phone.syncChain(chain) { message -> _status.value = message }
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
                )
                _chains.value = store.save(synced)
                if (outcome.ok) showChain(synced, phone.lastHostFiles)
                _status.value = outcome.words + " - " + title + " (" + chain.address + ")" +
                    if (outcome.ok) "" else "  Nothing was deleted."
                Log.i("yt-msd", "sync ${synced.key}: ok=" + outcome.ok + " pulled=" + outcome.pulled +
                    " deleted=" + outcome.deleted + " failed=" + outcome.failed.size)
            } catch (problem: Exception) {
                _status.value = "Syncing $title stopped: " + (problem.message ?: problem.javaClass.simpleName) +
                    "  Nothing was deleted."
                Log.w("yt-msd", "sync ${chain.key} stopped: ${problem.message}")
            } finally {
                _syncing.value = null
            }
        }
    }

    /** A card's Force Sync. It runs through no gate, as the desktop's card's press runs through none. */
    fun forceSync(chain: PhoneChain) {
        syncChain(store?.find(chain.key) ?: chain, manual = true)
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
    fun autoSyncPass() {
        val phone = sync ?: return
        val now = System.currentTimeMillis()
        val ssid = phone.currentSsid()
        _chains.value.forEach { chain ->
            if (_syncing.value == chain.key) return@forEach
            val skip = SyncGate.reasonToSkip(chain, now, ssid)
            if (skip != null) {
                _status.value = "Skipped " + chain.name.ifEmpty { chain.code } + " - " + skip
                return@forEach
            }
            syncChain(chain, manual = false)
        }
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
            if (announce) _status.value = "Auto sync is off - " + ChainSettings.words(bounded) + "."
            return
        }
        timer = beats.scheduleAtFixedRate(
            { autoSyncPass() },
            FIRST_PASS_DELAY_MILLIS,
            bounded * 60_000L,
            TimeUnit.MILLISECONDS,
        )
        if (announce) _status.value = "Auto sync is on - " + ChainSettings.words(bounded) + ", while the app is open."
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
        _status.value = "Sync paused for " + chain.name.ifEmpty { chain.code } + ": " +
            paused.first { it.key == chain.key }.pauseWords(System.currentTimeMillis()) +
            ". Force Sync on the card runs through a pause."
    }

    /** End a pause. The desktop's card says "Resume Sync" when a chain is paused, and means it. */
    fun resumeSync(chain: PhoneChain) {
        val store = store ?: return
        _chains.value = store.save((store.find(chain.key) ?: chain).copy(pausedUntil = 0L))
        _status.value = "Sync resumed for " + chain.name.ifEmpty { chain.code } + "."
    }

    /**
     * Bind a chain's timed syncs to a Wi-Fi network.
     *
     * [ssid] is typed by the person, with the name this phone can read prefilled in the page's box when
     * the phone will say it. An app that reads a network name without a location permission reads a
     * placeholder, and a music player that asks for the phone's location is an app a person says no to -
     * so the binding is typed, and [SyncGate] treats a phone that cannot read its network as a gate it
     * cannot pass, saying so on the card. The desktop binds the same way (`wifi_ssid` on its chain
     * record) and gates the same way (`_chain_can_sync_now`), and gates nothing on a press.
     */
    fun bindWifi(chain: PhoneChain, ssid: String) {
        val store = store ?: return
        val binding = ssid.trim()
        val bound = store.save((store.find(chain.key) ?: chain).copy(wifiSsid = binding))
        _chains.value = bound
        _status.value = if (binding.isEmpty())
            "Wi-Fi binding cleared for " + chain.name.ifEmpty { chain.code } + " - it syncs on any network."
        else
            "Chain " + chain.name.ifEmpty { chain.code } + " now syncs on $binding only. Force Sync " +
                "on the card runs on any network."
    }

    /**
     * Change the shape a chain keeps its files in, and say what the next sync will do about it.
     *
     * The switch is not a rename of what is on the phone: the small copies arrive on the next sync, and
     * the copies of the other shape go with them, because a chain's folder holds the shape the chain
     * keeps and not both. [ChainSync.plan] is the rule, and it needs no help from here.
     */
    fun setQuality(chain: PhoneChain, quality: String) {
        val store = store ?: return
        val wanted = Protocol.normalizePullProfile(quality)
        _chains.value = store.save((store.find(chain.key) ?: chain).copy(quality = wanted))
        _status.value = "Chain " + chain.name.ifEmpty { chain.code } + " keeps " +
            ChainSync.qualityWords(wanted) + ". Force Sync pulls them and removes the rest."
        refreshPlaying()
    }

    /**
     * Cross a chain off. Its files stay on the phone, as the desktop's `_delete_chain` says in its own
     * confirmation: a person who has changed their mind about a PC has not said anything about the
     * recordings they are listening to.
     */
    fun deleteChain(chain: PhoneChain) {
        val store = store ?: return
        _chains.value = store.remove(chain.key)
        if (sync?.connectedKey == chain.key) sync?.close()
        if (_playing.value?.key == chain.key) {
            _playing.value = null
            _tracks.value = emptyList()
        }
        _status.value = "Chain " + chain.name.ifEmpty { chain.code } + " deleted. Its files stay on the " +
            "phone - take them off the player first if you want them gone."
    }

    // -- the player's list ----------------------------------------------------------------

    /**
     * Put a chain's host list on the player, in the shape that chain keeps.
     *
     * The player plays one chain at a time, and the chain it plays is the one that last synced: a phone
     * whose cards are four PCs and whose player is a fifth list is a phone whose player is not showing
     * the thing the person just synced.
     */
    private fun showChain(chain: PhoneChain, host: List<HostFile>) {
        lastHost = host
        _playing.value = chain
        _tracks.value = host.map { file ->
            Track(file.name, file.size, file.sha256, Protocol.transcodedName(file.name, chain.quality))
        }
    }

    /** The host's list the player is showing, so a quality change can re-name its rows. */
    private var lastHost: List<HostFile> = emptyList()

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
        _tracks.value = lastHost.map { file ->
            Track(file.name, file.size, file.sha256, Protocol.transcodedName(file.name, chain.quality))
        }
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
            _status.value = "There is no chain on the player. Sync one first."
            return
        }
        val folder = folderFor(chain)
        val target = File(folder, track.local)
        if (target.isFile) {
            _status.value = "${track.name} is already on the phone."
            onTaken(true, _status.value, target)
            return
        }
        val phone = sync ?: return
        _status.value = "Taking ${track.name} as ${track.local} ..."
        work.submit {
            val (arrived, note, file) = phone.take(chain, HostFile(track.name, track.size, track.sha256))
            _status.value = note
            Log.i("yt-msd", "take ${track.name}: ok=$arrived $note")
            onTaken(arrived, note, file)
        }
    }

    /** Where a track's copy lives on this phone, in the shape the chain being played keeps it. */
    fun fileFor(track: Track): File {
        val chain = _playing.value ?: return File(track.local)
        return File(folderFor(chain), track.local)
    }

    /** The pings sent to keep the phone's one connection warm, which is what a check reads. */
    fun warmPings(): Long = sync?.warmPings() ?: 0L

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
     * The network this phone is on, in the words a chain's binding is typed from.
     *
     * Empty is the honest answer on the Android versions that will not tell an app without a location
     * permission what network it is on, and the Wi-Fi box says so: a binding typed by a person who knows
     * their network's name is a binding that works on every version, which is the desktop's
     * `get_current_wifi_ssid` situation with a phone's permissions added.
     */
    fun currentSsid(): String = sync?.currentSsid() ?: ""

    /**
     * The shape every chain keeps its files in, from the Settings page.
     *
     * It is written on every chain, and a chain keeps the shape it is written with: the desktop's quality
     * choices are per chain (`deletion_mode` and the chain's own settings live on its record), and a phone
     * with one Settings page and no per-chain quality box has one answer, which is the shape for all of
     * them. The chains' own [PhoneChain.quality] field stays per chain so a build that grows a per-chain
     * box has somewhere to write, and a new chain inherits the shape the Settings page is set to.
     */
    fun setQualityAll(quality: String) {
        val store = store ?: return
        val wanted = Protocol.normalizePullProfile(quality)
        defaultQuality = wanted
        // Written in the opposite order on purpose: `ChainStore.save` puts the chain it writes at the head
        // of the list, so a pass that walked the cards in order moved each chain to the front as it went and
        // the whole list came back reversed - a person pressing 128k in Settings had their chain cards
        // shuffled under them for no reason.
        store.all().reversed().forEach { chain -> store.save(chain.copy(quality = wanted)) }
        _chains.value = store.all()
        _status.value = "Chains keep " + ChainSync.qualityWords(wanted) + ". Force Sync pulls that " +
            "shape and removes the rest."
        refreshPlaying()
    }

    /** The shape new chains start with - the Settings page's, which is the full copy until it is not. */
    fun qualityDefault(): String = defaultQuality

    private var defaultQuality: String = Protocol.PULL_PROFILE_RAW

    /** The chains, as their cards read right now. */
    fun cardRows(chain: PhoneChain): List<String> =
        ChainSync.cardRows(chain, folderFor(chain).listFiles()?.size ?: 0, System.currentTimeMillis())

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
        work.shutdownNow()
        beats.shutdownNow()
    }

    companion object {
        /** The first timed pass is a little after the window opens, not on top of it. */
        const val FIRST_PASS_DELAY_MILLIS = 3_000L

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
    }
}
