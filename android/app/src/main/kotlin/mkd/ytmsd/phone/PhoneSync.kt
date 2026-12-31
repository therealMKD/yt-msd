// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The phone's chain flow, in the order a chain is used: find it, open it, read its list, pull what is
// missing, delete what the host stopped offering, and say what happened.
//
// Nothing in here speaks to a socket. The frames, the timeouts, the scan and the file transfer are the
// protocol library's (`android/protocol/src/main/kotlin/dev/ytmsd/protocol/`), which mirrors
// `GUI Source Code/yt_msd/sync/` name for name and is checked against it by
// `android/protocol/src/test/kotlin/dev/ytmsd/protocol/ProtocolNamesTest.kt`. What lives here is the
// phone's own behaviour - the gates a chain's sync passes through, one chain at a time, on one thread,
// and the words a card is built from.
//
// Every method here blocks, and is called from a worker thread (see `MainActivity`'s worker): a LAN
// call on an Android UI thread stalls the window, and a stalled window is an "Application Not
// Responding" dialog a desktop has no equivalent of. The desktop's client worker keeps one thread per
// chain (see `SyncClientWorker` in `GUI Source Code/yt_msd/sync/sync_client.py`); a phone has one
// thread and one socket, and syncs its chains one after another.
package mkd.ytmsd.phone

import android.content.Context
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
 *
 * One connection at a time: the phone's radio, its battery, and the app's own simplicity all point the
 * same way. A chain's files are read, pulled and mirrored inside one call - [syncChain] - which is the
 * shape of the desktop's `SyncClientWorker.sync_chain`, and it keeps its connection warm while it works
 * and stops the warm loop around each file, as the desktop's client does, because a host reads its next
 * command with a 30-second timeout and closes the connection when nothing arrives.
 */
class PhoneSync(private val context: Context, private val onStatus: (String) -> Unit = {}) {

    private var client: WireClient? = null

    /**
     * The address this phone names on `AUTH`, in place of the one the socket has.
     *
     * A phone names its own LAN address, which is what [Lan.localIp] gives it. A check on this machine names
     * the address the recorded session was made from: the acceptance recording is a recording of frames, and
     * an `AUTH` that names a different address is a different frame, so a check that let the phone name its
     * own address would be a check that fails for the address of the machine it happens to run on.
     */
    var clientIpForChecks: String = ""

    /** The key of the chain this phone's connection is open to, if it is open to one. */
    var connectedKey: String? = null
        private set

    /** The chain's folder. One folder per chain, as the desktop keeps one folder per chain. */
    fun folderFor(chain: PhoneChain): File = File(chainsRootFolder, chain.folderName())

    /**
     * The folder every chain's own folder lives under, inside the app's own files.
     *
     * Named apart from [folderFor] because the folders under it are what answers "what has this app spent the
     * phone's room on": the chain folders live under it, and nothing the app counts as music lives anywhere
     * else (the covers it fetches live beside them, under their own folder, and are counted by their own switch).
     */
    private val chainsRootFolder = File(context.filesDir, "yt-msd/chains")

    /**
     * Every folder under the chains root - the folders the phone's chains have files in, whether or not the
     * phone still follows the chain that made them.
     *
     * A crossed-off chain takes its folder with it (see [deleteChainFiles]), so in the ordinary case these
     * are the folders of the chains still on the cards. They are still read off the disk rather than off the
     * chain list because the number they answer is the phone's own room: a folder a killed delete left
     * behind, or a folder an older build left behind when leaving files behind was the rule, is taking that
     * room up whether or not anything still calls it playable. A total that read only the chains still on the
     * cards would be a total a person could not square with what the phone's own storage screen says.
     */
    fun chainFolders(): List<File> =
        chainsRootFolder.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name } ?: emptyList()

    /** The music files one folder holds - the same list a chain's card counts its files off. */
    fun filesIn(folder: File): List<File> = dev.ytmsd.protocol.Transfer.audioFiles(folder)

    /**
     * Take a crossed-off chain's files off the phone, and say how many files came off.
     *
     * A chain's folder is the app's own folder, under the app's own files, made for that chain's files and
     * holding nothing the app has any other use for. So a chain crossed off and its recordings left behind
     * is not a keeping, it is a leak: the player lists the chains still on the cards, and a folder whose
     * chain is gone has no door left in this app through which its files could be played or cleared.
     * Deleting the chain is the door.
     *
     * The folder is named for the chain's *name*, though, and not for the chain: two chains that carry the
     * same name are filed in one folder, and the recordings of a chain this phone still follows are not
     * this one's to take. So the folder is only touched when no chain still on the cards claims it, and the
     * chain's own folder is never the chains root itself - which a chain named `.` would otherwise be, and
     * which would be every chain's folder at once.
     *
     * Everything under that folder goes with it, and nothing above it: the chains root keeps its own
     * contents, and every other chain keeps whatever it is holding.
     */
    fun deleteChainFiles(chain: PhoneChain, stillFollowing: List<PhoneChain>): Int {
        val root = chainsRootFolder
        val folder = folderFor(chain)
        val folderIsAnotherChains = stillFollowing.any { folderFor(it).absolutePath == folder.absolutePath }
        if (folderIsAnotherChains || !folder.isDirectory) return 0
        if (folder.absolutePath == root.absolutePath || folder.parentFile?.absolutePath != root.absolutePath) {
            return 0
        }
        // Forced here, and not at the sentence below: `walkTopDown` is a lazy sequence, and a walk of a folder
        // this function is about to delete from under it is a walk of nothing.
        val takenOff = folder.walkTopDown().filter { it.isFile }
            .mapNotNull { file -> file.takeIf { file.delete() } }.toList()
        // The folders the files lived in, now empty, and the chain's own folder with them. A file that
        // refused to be deleted keeps its folder standing, which is the truth about a half-cleared folder
        // and not a folder the app pretends is gone.
        folder.deleteRecursively()
        // What the sentence this count feeds says came off the phone is music, and the total it comes down
        // against is music too (see [filesIn]). The chain's own record of what it pulled comes off with the
        // rest of the folder - nothing else could use it - but it is not a recording, and counting it would
        // make the card say one more file left the phone than the phone's own music total just lost.
        return takenOff.count { it.extension.lowercase() in dev.ytmsd.protocol.Transfer.AUDIO_SUFFIXES }
    }

    /**
     * The network this phone is on, which is what a chain's Wi-Fi binding is compared with and asked for.
     *
     * A phone reports its network's name only to an app it has let see its Wi-Fi. This app asks for that leave
     * on the press of a card's Wi-Fi press and never on its own opening (see `WifiBind` and
     * `MainActivity.wifiLeave`), and a phone whose own location is switched off says nothing even after it has
     * been given - so this is empty more often than a person expects, and it is read afresh on every press,
     * because the phone's Settings can change the answer under a window standing on the Sync page. Empty is
     * read by [SyncGate] as "cannot prove the binding", which stops a timed sync and says why, and it is why a
     * card offers a binding only for a name the phone has actually said. A press of a card's Force Sync ignores
     * the gate, as the desktop's card does.
     */
    fun currentSsid(): String {
        val name = try {
            (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)
                ?.connectionInfo?.ssid
        } catch (_: SecurityException) {
            null
        } catch (_: Exception) {
            null
        }
        val readable = name.orEmpty().trim('"')
        return if (readable.isEmpty() || readable == UNKNOWN_SSID) "" else readable
    }

    // -- finding a chain -------------------------------------------------------------------

    /**
     * Look for chains, and report what was found in the words a card is built from.
     *
     * An empty [code] means "the chains I can see": the probe carries no code, and a host answers with
     * its visible chains only - a private chain is named to no untargeted search at all, which is what
     * `hello_reply` in `GUI Source Code/yt_msd/sync/host.py` says and what `SY-E19` and `SY-E20` in
     * `GUI Source Code/GUI Test Suite/test_sync_harness.py` record. A typed [code] means "open this
     * chain": the probe carries the code, a host hosting that chain answers with its name, and a host
     * not hosting it answers `Sync code 1234 not found on host`, which is the sentence the Add Chain
     * page shows. A private chain is named back to a search that already carried its code, because the
     * code is what that phone would have to know to sync anyway.
     *
     * The addresses come from [Lan.candidateTargets] - the /24s this phone is on, under the same budget
     * the desktop's scan spends - and a phone cannot send a broadcast, so this is a list of addresses
     * rather than the network itself. A scan that finds nothing is the common answer on a network with a
     * firewall, a VPN, a guest network or an AP-isolation hotspot, and the words say what to check.
     *
     * The search ends the moment the network has answered with a chain, rather than when it has asked every
     * address on every port it is allowed to ask: 254 addresses across the 21 ports a host can be on is 5,334
     * probes, and a phone that spends all of them has been scanning for its whole fourteen-second budget after
     * the second it found the PC. [Lan.scanForHosts] holds the rule, and what still gets asked is every address
     * on the port a host takes by default - which is the sweep that finds a PC in the first place.
     */
    fun scan(targets: List<String>, ports: List<Int>, code: String): Pair<List<FoundChain>, String> {
        val answers = Lan.scanForHosts(targets, ports, syncCode = code, stopAfter = { answer ->
            // A `HELLO` that names a chain is the answer this page is waiting for. One that answers with no
            // chain is not: a PC hosting only private chains, or none at all, says so in the same frame, and a
            // search that stopped at the first of those would never ask the second machine on the network -
            // which is the one the person is looking for, on the port above, because something else had 63350.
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
            // broadcast address, and the two answers carry the same chain - the same address, port, code and
            // name - so a scan that reached a host both ways listed that chain twice. A chain is named by
            // those four, and a list that named one chain once is the list a person reads.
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
     *
     * `AUTH` is the one place a protocol version is named, and the host's answer is what tells this
     * phone what the other end speaks. The version is kept on the chain record, as the desktop keeps it
     * on its chain record, because a chain answered by an older host is a chain this phone must not
     * send a newer command to.
     *
     * The connection is left warm on success. A chain's card shows a list a person reads, and a host
     * closes a connection it has heard nothing about for 30 seconds; a phone that reconnected every
     * time it wanted one file would be reconnecting for every file.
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
     *
     * The long read timeout is the desktop's, for the desktop's reason: answering this means hashing the
     * whole hosted folder, which is a slow drive working and not a dead connection. The warm loop is
     * stopped for the length of the ask, because a `PING` in the middle of an exchange is bytes the host
     * reads as its next frame.
     */
    fun files(timeoutMs: Int = Protocol.INDEX_TIMEOUT_MS): Pair<List<HostFile>, String> {
        val wire = client ?: return emptyList<HostFile>() to "the phone has no chain open to ask"
        wire.stopWarm()
        try {
            val (rows, problem) = wire.index(timeoutMs)
            if (problem.isNotEmpty()) return emptyList<HostFile>() to problem
            // The same answer's other half: how many of its own files the host could not read. A list that is
            // short by that number is not a host that stopped offering them, and a sync that deletes against it
            // would delete its own files and ask for them back.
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
     * The conversion recipe the host named on its answer to `AUTH`, or [Protocol.LEGACY_COPY_REV] when it
     * named none - which is what a host predating the field is, and predates small copies carrying a picture.
     */
    var openedCopyRev: Int = Protocol.LEGACY_COPY_REV
        private set

    /**
     * Did the last list this phone read come from a host that could not read part of its own folder?
     *
     * A short list is the one thing that makes "the host does not name this file" mean nothing, so it holds
     * a sync's deletions and nothing else.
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
     *
     * One connection, one index, one plan, one pass of pulls, then the deletions - the shape of the
     * desktop's `SyncClientWorker.sync_chain`. A sync that cannot read the host's list deletes nothing,
     * and a sync that could not bring a file the host offers deletes nothing: [ChainSync.run] holds the
     * deletions until every file has arrived, which is the order a mirror has to have.
     *
     * The connection is left open and warm when the sync ends in files on the phone, because the page
     * that opens after a sync shows that chain's list, and a list a person reads is a list the host
     * must still be connected to.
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
            // answers every such ask with the file as it lies in its hosted folder. The sync is told so it
            // can say so before the first byte of a person's library is pulled for the bin.
            hostSpeaksShapes = openedVersion != null,
            // Which recipe the host's small copies came out of. Copies this phone holds from an older one are
            // re-pulled, because nothing else on the wire tells a phone its own folder is out of date.
            hostCopyRev = openedCopyRev,
            // And whether the list the plan is about to be made from is the whole folder.
            hostIndexIsShort = openedIndexIsShort,
        ).run(wire, host, onProgress, onLanded)
    }

    /**
     * Pull one file a host offers, into the chain folder, in the shape that chain keeps.
     *
     * The file lands under the name the host's own list gives it - `title.mp3`, with no shape in it -
     * which is the same rule [ChainSync.plan] decides a mirror by, so a file taken by hand and a file
     * taken by a sync are the same file with the same name, and a chain that already holds one does not
     * pull it twice. The name the host's `SENDING` answer gives the copy it made (`title-128k-phone.mp3`)
     * is that copy's name in the host's own phone-copy folder, and the phone has no use for a second name
     * for a file the person can already see on the PC.
     */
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

        // The half minute a person spent reading the list is exactly the half minute a host's command read
        // times out in, and a phone cannot see the host close its side. So the socket the press was made on
        // is thrown away, the chain is opened again, and the file is asked for once more: a host that is
        // hosting still takes the press, and a host that has gone answers in seconds with the words a
        // person can act on, which is the second press a person was going to make anyway.
        close()
        val (again, reason) = open(chain)
        if (!again) return Triple(false, first.second + "  " + reason, target)
        val second = pullOnce(file, target, chain.quality, onProgress)
        if (second.first) recordPulled(chain, file, target)
        return if (second.first) second else Triple(false, first.second + "  " + second.second, target)
    }

    /**
     * Write a hand-taken file into its chain's record of what the phone pulled.
     *
     * A file a person took from the file page is the same bytes in the same place as a file a sync pulled, and
     * a record that does not know about it is a record that makes the next sync ask for it all over again.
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
            // A chain keeping small copies that was answered with the file as the host has it keeps nothing:
            // the bytes are the file the phone asked to stop having, and under one plain name they land on
            // top of the very file the row says is the small copy. The words are the two fixes - the yt-msd
            // on the PC, and this chain's shape - and the press is answered as a take that did not happen,
            // because the phone is not left holding a file its row says it has.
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

    /** The pings sent to keep this phone's one connection warm. A warmer that sent none is a warmer that
     *  only looks like it is working, which is what a check reads. */
    fun warmPings(): Long = client?.warmPings ?: 0L

    /** True when the phone is parked on a connection it is keeping warm - the state a listed library
     *  leaves the phone in, before anyone reads the pings the park sends. */
    fun keepingWarm(): Boolean = client?.isKeepingWarm == true

    /** The files this phone is holding for [chain], in the shape that chain keeps them. */
    fun localFiles(chain: PhoneChain): List<File> = filesIn(folderFor(chain))

    /** Put the connection away. A phone with a chain list and no open connection is the normal state. */
    fun close() {
        // The socket goes before the pings are joined: a phone that has decided to drop a connection has no
        // use for a socket left clean, and it should not spend a read timeout putting the warmer away.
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

