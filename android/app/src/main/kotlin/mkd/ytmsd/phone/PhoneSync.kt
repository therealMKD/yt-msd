// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The phone's chain flow, in the order a chain is used: find it, open it, read its list, pull what is
// missing, delete what the host stopped offering, and say what happened.
package mkd.ytmsd.phone

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import dev.ytmsd.protocol.FrameRead
import dev.ytmsd.protocol.Lan
import dev.ytmsd.protocol.Protocol
import dev.ytmsd.protocol.WireClient
import kotlinx.serialization.json.JsonObject
import java.io.File

/** A chain a scan found: where it is, what opens it, what the host calls it, and how it answered. */
data class FoundChain(
    val ip: String,
    val port: Int,
    val code: String,
    val name: String,
    val visible: Boolean,
    val hostName: String = "",
    val protocolVersion: Int? = null,
)

/**
 * The phone's chain flow.
 * One connection at a time: the phone's radio, its battery, and the app's own simplicity all point the
 * same way.
 */
class PhoneSync(private val context: Context, private val onStatus: (String) -> Unit = {}) {

    private var client: WireClient? = null

    /**
     * The address this phone names on `AUTH`, in place of the one the socket has.
     * A phone names its own LAN address, which is what [Lan.localIp] gives it.
     */
    var clientIpForChecks: String = ""

    /** The key of the chain this phone's connection is open to, if it is open to one. */
    var connectedKey: String? = null
        private set

    /** The chain's folder. One folder per chain, as the desktop keeps one folder per chain. */
    fun folderFor(chain: PhoneChain): File = File(chainsRootFolder, chain.folderName())

    /** The folder every chain's own folder lives under, inside the app's own files. */
    private val chainsRootFolder = File(context.filesDir, "yt-msd/chains")

    /**
     * Every folder under the chains root - the folders the phone's chains have files in, whether or
     * not the phone still follows the chain that made them.
     * A crossed-off chain takes its folder with it (see [deleteChainFiles]), so in the ordinary case
     * these are the folders of the chains still on the cards.
     */
    fun chainFolders(): List<File> =
        chainsRootFolder.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name } ?: emptyList()

    /** The music files one folder holds - the same list a chain's card counts its files off. */
    fun filesIn(folder: File): List<File> = dev.ytmsd.protocol.Transfer.audioFiles(folder)

    /**
     * Take a crossed-off chain's files off the phone, and say how many files came off.
     * A chain's folder is the app's own folder, under the app's own files, made for that chain's files
     * and holding nothing the app has any other use for.
     */
    fun deleteChainFiles(chain: PhoneChain, stillFollowing: List<PhoneChain>): Int {
        val root = chainsRootFolder
        val folder = folderFor(chain)
        val folderIsAnotherChains = stillFollowing.any { folderFor(it).absolutePath == folder.absolutePath }
        if (folderIsAnotherChains || !folder.isDirectory) return 0
        if (folder.absolutePath == root.absolutePath || folder.parentFile?.absolutePath != root.absolutePath) {
            return 0
        }
        // Forced here, and not at the sentence below: `walkTopDown` is a lazy sequence, and a walk of a
        // folder this function is about to delete from under it is a walk of nothing.
        val takenOff = folder.walkTopDown().filter { it.isFile }
            .mapNotNull { file -> file.takeIf { file.delete() } }.toList()
        // The folders the files lived in, now empty, and the chain's own folder with them. A file that
        // refused to be deleted keeps its folder standing, which is the truth about a half-cleared
        // folder and not a folder the app pretends is gone.
        folder.deleteRecursively()
        // What the sentence this count feeds says came off the phone is music, and the total it comes
        // down against is music too (see [filesIn]).
        return takenOff.count { it.extension.lowercase() in dev.ytmsd.protocol.Transfer.AUDIO_SUFFIXES }
    }

    /**
     * The network this phone is on, which is what a chain's Wi-Fi binding is compared with and asked
     * for.
     * A phone reports its network's name only to an app it has let see its Wi-Fi: the nearby-devices
     * leave from Android 13, the location leave on Android 12 and older (see [WifiLeave] and the leave
     * the manifest declares).
     * Two calls can answer this question, and neither one is trusted alone. Android 12 moved the name onto
     * the network the phone is using - the Wi-Fi's own information riding on the network's capabilities -
     * and `WifiManager.getConnectionInfo()` is the call that used to answer it. Which of the two a phone
     * answers on belongs to the phone, the Android it is running and the leave it has been given, and the
     * guess that was made here once was wrong in both directions: measured on a modern phone standing on
     * a network with its Wi-Fi on, the older call named the network once the phone had been given location
     * and said `<unknown ssid>` while it had only been given the nearby-devices leave - and the newer call
     * said `<unknown ssid>` either way. So the older call is not a rung only old phones answer on, and the
     * newer one is not the rung modern phones answer on. Both are asked on every phone and the first name
     * that comes back is the answer (see [readSsid]), and what each of them said is one log line away (see
     * [ssidReadoutForChecks]) - because a sentence that blames a switch a phone has already thrown, or a
     * leave a person has already given, is worse than the press that never said anything.
     * Nothing to report is an empty name - the one answer the press and the timed gate read as no name.
     */
    fun currentSsid(): String {
        val both = readSsid()
        return both.onTheNetwork.named() ?: both.fromWifiManager.named().orEmpty()
    }

    /** The two calls' answers, kept before any tidying so [ssidReadoutForChecks] can say what each did. */
    private class SsidRead(
        val onTheNetwork: Result<String?>,
        val fromWifiManager: Result<String?>,
    )

    /** Ask both of this phone's calls for its network's name, and keep both answers. */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun readSsid(): SsidRead = SsidRead(
        onTheNetwork = runCatching {
            val manager = context.applicationContext
                .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            // The network the phone is using, and the Wi-Fi's own information riding on it: that is
            // where Android 12 put the network's name. It comes back quoted.
            val joined = manager?.activeNetwork?.let { on -> manager.getNetworkCapabilities(on) }
            (joined?.transportInfo as? WifiInfo)?.ssid
        },
        fromWifiManager = runCatching {
            // The call Android 11 and older answer with. A newer phone mostly answers it with
            // `<unknown ssid>`, but a newer phone that still honours the leave it wants for this call
            // can name the network only here, so it is asked on every phone and not only the old ones.
            (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)
                ?.connectionInfo?.ssid
        },
    )

    /**
     * A call's answer, if it is a name.
     * `<unknown ssid>`, nothing at all, and a call that would not answer at all are the same answer, and
     * that answer is no name.
     */
    private fun Result<String?>.named(): String? {
        val readable = getOrNull()?.trim()?.trim('"')?.trim().orEmpty()
        return readable.takeUnless { it.isEmpty() || it == UNKNOWN_SSID }
    }

    /**
     * What this phone answered when it was asked for its network's name, in one line.
     * The sentences a nameless press says are a person's only way of telling a permission from a switch,
     * so when a phone says nothing while it looks - to the person and to this app - like it should not,
     * the only way to find which rung refused is to make the phone say what each rung said. Written by
     * the press that reads the name (see [MainActivity.pressWifi]), read off the phone with
     * `adb logcat -s yt-msd`.
     */
    @SuppressLint("MissingPermission")
    internal fun ssidReadoutForChecks(): String {
        val both = readSsid()
        val joined = runCatching {
            val manager = context.applicationContext
                .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            manager?.activeNetwork?.let { on -> manager.getNetworkCapabilities(on) }
        }.getOrNull()
        return buildString {
            append("network=").append(if (joined == null) "none" else "there")
            append(" wifi=").append(joined?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true)
            append(" transportInfo=").append(joined?.transportInfo?.javaClass?.simpleName ?: "none")
            append(" onTheNetwork=").append(both.onTheNetwork.answered())
            append(" fromWifiManager=").append(both.fromWifiManager.answered())
        }
    }

    /** One call's answer as a log can read it, including the exception that stood in for one. */
    private fun Result<String?>.answered(): String =
        fold({ it ?: "none" }, { "error ${it.javaClass.simpleName} ${it.message}" })

    /**
     * Whether this phone's Wi-Fi is switched on at all.
     * It is the first reason a phone has no network's name to give, and the only one that is not a
     * permission, so the press that has no name to bind says which of the two it is (see
     * [WifiBind.pressFor]). A phone this app cannot ask is taken to be on, so a failure never answers a
     * person with a switch to go and find.
     */
    @Suppress("DEPRECATION")
    fun wifiIsOn(): Boolean = try {
        (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.isWifiEnabled == true
    } catch (_: Exception) {
        true
    }

    // -- finding a chain -------------------------------------------------------------------

    /** Look for chains, and report what was found in the words a card is built from. */
    fun scan(targets: List<String>, ports: List<Int>, code: String): Pair<List<FoundChain>, String> {
        val answers = Lan.scanForHosts(targets, ports, syncCode = code, stopAfter = { answer ->
            // A `HELLO` that names a chain is the answer this page is waiting for.
            FrameRead.array(answer.reply, "chains").isNotEmpty()
        })
        val found = answers.flatMap { answer ->
            FrameRead.array(answer.reply, "chains").mapNotNull { entry ->
                val chain = entry as? JsonObject ?: return@mapNotNull null
                val name = FrameRead.text(chain, "name").trim()
                val found = FrameRead.text(chain, "sync_code").trim()
                if (found.isEmpty() && name.isEmpty()) return@mapNotNull null
                FoundChain(
                    ip = answer.hostIp,
                    port = answer.port,
                    code = found.ifEmpty { code },
                    name = name.ifEmpty { found },
                    visible = FrameRead.flag(chain, "visible", true),
                    hostName = FrameRead.text(answer.reply, "host_name").trim(),
                    protocolVersion = Protocol.answeredProtocolVersion(answer.reply),
                )
            }
        }.sortedWith(compareBy({ !it.visible }, { it.port }, { it.ip }))
            // One host answers the probe sent to its own address *and* the probe sent to its subnet's
            // broadcast address, and the two answers carry the same chain - the same address, port,
            // code and name - so a scan that reached a host both ways listed that chain twice.
            .distinctBy { listOf(it.ip, it.port, it.code, it.name) }
        return found to scanWords(found, targets, ports, code)
    }

    /** What a scan found, in the desktop's own words for a scan that found nothing. */
    private fun scanWords(found: List<FoundChain>, targets: List<String>, ports: List<Int>, code: String): String {
        if (found.isEmpty())
            return "No chain is answering on " + targets.size + " address(es) x " + ports.size +
                " port(s). Check that the PC is hosting this chain with Visible ticked, that the PC and " +
                "this phone are on the same network, and that the PC is running yt-msd." +
                if (code.isNotEmpty()) " A typed code finds a chain only by that code; a visible chain " +
                    "answers under its own name." else ""
        return found.joinToString("   ") {
            it.name.ifEmpty { "chain " + it.code } + " - " + it.ip + ":" + it.port +
                " (" + if (it.visible) "visible" else "by code " + it.code + ")"
        }
    }

    // -- opening a chain, and reading its list ---------------------------------------------

    /**
     * Open [chain] and learn which chain it is.
     * `AUTH` is the one place a protocol version is named, and the host's answer is what tells this
     * phone what the other end speaks.
     */
    fun open(chain: PhoneChain): Pair<Boolean, String> {
        if (connectedKey == chain.key && client?.isConnected == true) return true to ""
        close()
        val wire = WireClient(hostIp = chain.ip, port = chain.port, syncCode = chain.code,
                              clientIp = clientIpForChecks.ifEmpty { Lan.localIp() })
        return try {
            wire.connect()
            val answer = wire.authenticate()
            if (FrameRead.status(answer) != Protocol.STATUS_OK) {
                wire.close()
                return false to FrameRead.reason(answer).ifEmpty { "the host did not answer" }
            }
            client = wire
            connectedKey = chain.key
            openedChain = chain
            openedChainName = wire.chainName
            openedVersion = wire.hostProtocolVersion
            openedCopyRev = wire.hostCopyRev
            wire.startWarm()
            true to ""
        } catch (problem: Exception) {
            wire.close()
            false to openWords(chain, problem)
        }
    }

    /**
     * The host's file list, as its `GET_INDEX` named it.
     * The long read timeout is the desktop's, for the desktop's reason: answering this means hashing
     * the whole hosted folder, which is a slow drive working and not a dead connection.
     */
    fun files(timeoutMs: Int = Protocol.INDEX_TIMEOUT_MS): Pair<List<HostFile>, String> {
        val wire = client ?: return emptyList<HostFile>() to "the phone has no chain open to ask"
        wire.stopWarm()
        try {
            val (rows, problem) = wire.index(timeoutMs)
            if (problem.isNotEmpty()) return emptyList<HostFile>() to problem
            // The same answer's other half: how many of its own files the host could not read. A list
            // that is short by that number is not a host that stopped offering them, and a sync that
            // deletes against it would delete its own files and ask for them back.
            openedIndexIsShort = wire.lastIndexUnreadable > 0
            val files = rows.map { row ->
                HostFile(
                    name = FrameRead.text(row, "name").trim(),
                    size = FrameRead.long(row, "size"),
                    sha256 = FrameRead.text(row, "sha256").trim(),
                )
            }.filter { it.name.isNotEmpty() }
            lastHostFiles = files
            return files to ""
        } catch (problem: Exception) {
            return emptyList<HostFile>() to openWords(chainOpen(), problem)
        } finally {
            if (wire.isConnected) wire.startWarm()
        }
    }

    /** The chain this connection is open to. Null when it is open to none. */
    fun chainOpen(): PhoneChain? = connectedKey?.let { key -> openedChain }

    /** The chain record [open] last succeeded for, so a file list can say whose it is. */
    var openedChain: PhoneChain? = null
        private set

    /** What the host called the chain its `AUTH` answer named. Empty before a chain has been opened. */
    var openedChainName: String = ""
        private set

    /** The protocol version the host answered with. Null is a host that named none, which says an old host. */
    var openedVersion: Int? = null
        private set

    /**
     * The conversion recipe the host named on its answer to `AUTH`, or [Protocol.LEGACY_COPY_REV] when
     * it named none - which is what a host predating the field is, and predates small copies carrying a
     * picture.
     */
    var openedCopyRev: Int = Protocol.LEGACY_COPY_REV
        private set

    /**
     * Did the last list this phone read come from a host that could not read part of its own folder? A
     * short list is the one thing that makes "the host does not name this file" mean nothing, so it
     * holds a sync's deletions and nothing else.
     */
    var openedIndexIsShort: Boolean = false
        private set

    /** The host's list from the last [files] or [syncChain], so a window can show it without asking again. */
    var lastHostFiles: List<HostFile> = emptyList()
        private set


    /** Why a chain would not open, in the words a card shows. The desktop says the same three things. */
    private fun openWords(chain: PhoneChain?, problem: Exception): String =
        "Chain " + (chain?.name?.ifEmpty { chain.code } ?: "asked for") + " - " +
            (chain?.address ?: "the address asked for") + ": " +
            (problem.message ?: problem.javaClass.simpleName) +
            ". Check that the PC is hosting this chain, that the code is right, and that this phone " +
            "can reach that address."

    // -- syncing a chain -------------------------------------------------------------------

    /**
     * Bring one chain's folder on this phone to read as the host's list, and say what happened.
     * One connection, one index, one plan, one pass of pulls, then the deletions - the shape of the
     * desktop's `SyncClientWorker.sync_chain`.
     */
    fun syncChain(
        chain: PhoneChain,
        onProgress: (String) -> Unit = {},
        onLanded: (HostFile) -> Unit = {},
    ): SyncOutcome {
        val (opened, why) = open(chain)
        if (!opened) return SyncOutcome(ok = false, pulled = 0, deleted = 0, kept = 0, words = why)
        val (host, problem) = files()
        if (problem.isNotEmpty()) {
            close()
            return SyncOutcome(ok = false, pulled = 0, deleted = 0, kept = 0, words = problem)
        }
        val wire = client
            ?: return SyncOutcome(ok = false, pulled = 0, deleted = 0, kept = 0, words = "the phone has no chain open to ask")
        onProgress("Reading " + (chain.name.ifEmpty { chain.code }) + " - " + host.size + " file(s) on the host")
        return ChainSync(
            folderFor(chain), chain.quality, chain.storedQuality,
            // A host that answered `AUTH` with no protocol version is a yt-msd from before that field
            // existed, and therefore from before a phone could name a shape on a `PULL_FILE` at all: it
            // answers every such ask with the file as it lies in its hosted folder.
            hostSpeaksShapes = openedVersion != null,
            // Which recipe the host's small copies came out of. Copies this phone holds from an older
            // one are re-pulled, because nothing else on the wire tells a phone its own folder is out
            // of date.
            hostCopyRev = openedCopyRev,
            // And whether the list the plan is about to be made from is the whole folder.
            hostIndexIsShort = openedIndexIsShort,
        ).run(wire, host, onProgress, onLanded)
    }

    /** Pull one file a host offers, into the chain folder, in the shape that chain keeps. */
    fun take(chain: PhoneChain, file: HostFile, onProgress: ((Long, Long) -> Unit)? = null): Triple<Boolean, String, File> {
        val (opened, why) = open(chain)
        if (!opened) return Triple(false, why, folderFor(chain))
        val target = File(folderFor(chain), ChainSync.phoneName(file.name))
        val first = pullOnce(file, target, chain.quality, onProgress)
        if (first.first) {
            recordPulled(chain, file, target)
            return first
        }
        if (!hostClosedTheWire(first.second)) return first

        // The half minute a person spent reading the list is exactly the half minute a host's command
        // read times out in, and a phone cannot see the host close its side.
        close()
        val (again, reason) = open(chain)
        if (!again) return Triple(false, first.second + "  " + reason, target)
        val second = pullOnce(file, target, chain.quality, onProgress)
        if (second.first) recordPulled(chain, file, target)
        return if (second.first) second else Triple(false, first.second + "  " + second.second, target)
    }

    /**
     * Write a hand-taken file into its chain's record of what the phone pulled.
     * A file a person took from the file page is the same bytes in the same place as a file a sync
     * pulled, and a record that does not know about it is a record that makes the next sync ask for it
     * all over again.
     */
    private fun recordPulled(chain: PhoneChain, file: HostFile, target: File) {
        val folder = folderFor(chain)
        val ledger = ChainLedger.read(folder)
        ledger.record(target.name, file, target.length(), chain.quality, openedCopyRev)
        ledger.write(folder)
    }

    /** One `PULL_FILE` on the connection this phone has open, with the words to show for it. */
    private fun pullOnce(
        file: HostFile,
        target: File,
        quality: String,
        onProgress: ((Long, Long) -> Unit)?,
    ): Triple<Boolean, String, File> {
        val wire = client
            ?: return Triple(false, "the phone has no chain open to ask", target)
        wire.stopWarm()
        return try {
            val arrived = wire.pull(file.name, target, quality, onProgress)
            // A chain keeping small copies that was answered with the file as the host has it keeps
            // nothing: the bytes are the file the phone asked to stop having, and under one plain name
            // they land on top of the very file the row says is the small copy.
            val cameFull = arrived.ok && quality.isNotEmpty() && !arrived.isSmallCopy(quality)
            if (cameFull) target.delete()
            Triple(arrived.ok && !cameFull,
                   arrived.note + if (cameFull) "  " + ChainSync.fullCopyWords(1, quality) else "",
                   target)
        } catch (problem: Exception) {

            Triple(false, "The host closed the connection while sending ${file.name}: " +
                (problem.message ?: problem.javaClass.simpleName), target)
        } finally {
            if (wire.isConnected) wire.startWarm()
        }
    }

    /** Did these words say the host stopped answering, which is the one failure a press can undo? */
    private fun hostClosedTheWire(words: String): Boolean =
        words.contains(Protocol.NO_ANSWER_WORDS, ignoreCase = true) ||
            words.contains("protocol down", ignoreCase = true)

    /**
     * The pings sent to keep this phone's one connection warm.
     * A warmer that sent none is a warmer that only looks like it is working, which is what a check
     * reads.
     */
    fun warmPings(): Long = client?.warmPings ?: 0L

    /**
     * True when the phone is parked on a connection it is keeping warm - the state a listed library
     * leaves the phone in, before anyone reads the pings the park sends.
     */
    fun keepingWarm(): Boolean = client?.isKeepingWarm == true

    /** The files this phone is holding for [chain], in the shape that chain keeps them. */
    fun localFiles(chain: PhoneChain): List<File> = filesIn(folderFor(chain))

    /** Put the connection away. A phone with a chain list and no open connection is the normal state. */
    fun close() {
        // The socket goes before the pings are joined: a phone that has decided to drop a connection
        // has no use for a socket left clean, and it should not spend a read timeout putting the warmer
        // away.
        client?.hangUp()
        client = null
        connectedKey = null
        openedChain = null
        openedChainName = ""
        openedVersion = null
        openedCopyRev = Protocol.LEGACY_COPY_REV
        openedIndexIsShort = false
        lastHostFiles = emptyList()
    }
}

/** The placeholder a phone reports when it has not been given a network name to report. */
private const val UNKNOWN_SSID = "<unknown ssid>"
