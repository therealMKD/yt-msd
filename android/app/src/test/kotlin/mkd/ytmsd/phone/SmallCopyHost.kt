// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone, checks).
//
// A host that makes the small copies a phone asks for, so the phone's side of the small copies can be
// checked without a PC. The recording (`ScriptedHost`) is the host this program's wire was recorded from -
// a host that answers every `PULL_FILE` with the file as it lies in the hosted folder and echoes no shape
// in its `SENDING`, which is the installed desktop a phone was found paired with. That host proves what a
// phone does with a full copy it did not ask for. This one proves the other half: a host that answers
// `profile` with `profile`, with the copy's own name on the answer, and with fewer bytes than the file it
// was made from - which is what `yt_msd/sync/transcode.py` answers on a PC that can find ffmpeg, and the
// answer the phone files under the host's plain name.
//
// The bytes are not audio. A check here is about the name and the size a file lands under, and the
// checksum a host promises is computed from the bytes that go out, so the phone's own "arrived whole"
// rule is exercised exactly as it is on a real file.
package mkd.ytmsd.phone

import dev.ytmsd.protocol.FrameChannel
import dev.ytmsd.protocol.FrameRead
import dev.ytmsd.protocol.Protocol
import dev.ytmsd.protocol.Transfer
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A host that transcodes, on a loopback port of its own.
 *
 * [smallBytesFor] is the size this host says a small copy is, per shape, so a check can tell a copy from
 * the file by the number of bytes the phone ended up holding.
 */
class SmallCopyHost(
    private val library: File,
    private val syncCode: String = "7301",
    private val chainName: String = "Transcoding Host",
    private val smallBytesFor: Map<String, Long> = mapOf(
        Protocol.PULL_PROFILE_128K to 3_600L,
        Protocol.PULL_PROFILE_96K to 2_700L,
    ),
    /**
     * How long this host takes to answer a `PULL_FILE` with bytes.
     *
     * A PC with a music library on a spinning drive, a phone on the far side of the house on 2.4 GHz, and a
     * hundred files in a sync are a file landing every so often and not every file at once. A check that
     * the file page fills up as files land is a check about the time between two landings, and a host that
     * answers a two-kilobyte file in no time at all has no such time in it.
     */
    private val sendDelayMs: Long = 0L,

    /**
     * Does this host answer a `profile` with that profile?
     *
     * Turned off, it answers every `PULL_FILE` with the file as it lies in the hosted folder and echoes no
     * shape - which is what a PC with no ffmpeg answers, and what every install predating the small copies
     * answers. [ChainSync]'s stop at the first such answer is a check about a folder, so the host that gives
     * that answer has to have a folder of files to answer with, which the recording does not.
     */
    private val transcodes: Boolean = true,

    /**
     * What this host names the protocol it speaks, on its answer to `AUTH`. Null is nothing at all, which is
     * what a yt-msd from before the protocol was ever named on the wire answers - a host that cannot be
     * asked for a small copy at all, and says so without meaning to.
     */
    private val protocolVersion: String? = Protocol.VERSION.toString(),

    /**
     * What this host says its small copies are made by, on its answer to `AUTH`. Null is nothing at all - a
     * host from before the field existed, which is what a phone reads as the legacy recipe.
     *
     * Read when a phone authenticates, and so changeable between one connection and the next: that is the
     * whole of what a check needs to stand for the PC being updated - the same folder, the same files, and a
     * conversion recipe the phone's own copies did not come out of.
     */
    var copyRev: Int? = null,

    /**
     * How many of its own files this host says it could not read when it lists its folder.
     *
     * A real host answers this number when a recording will not stat or will not hash - a drive that went to
     * sleep, a file another program has open. A check uses it to prove what a phone does with a list that is
     * short: the tracks a short list leaves out are not tracks the host stopped offering.
     */
    private val indexUnreadable: Int = 0,
) {

    private val server = ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 8)
    }

    val port: Int get() = server.localPort

    /** Every `PULL_FILE` this host was asked, in the order it was asked - what a check reads. */
    val asked = CopyOnWriteArrayList<JsonObject>()

    /** Every `SENDING` answer this host sent, so a check can name the shape and the name it answered. */
    val answered = CopyOnWriteArrayList<JsonObject>()

    /**
     * The names this host will not send.
     *
     * A file is refused the way a real PC refuses it - an `ERROR` answer and no bytes - which is what a
     * recording on a drive that has gone to sleep, or one another program has open, gets a phone to. A check
     * adds a name here to stand for one file that will not come over, and to see what the sync does with the
     * rest of the folder while it sits there.
     */
    val refuses = CopyOnWriteArrayList<String>()

    /**
     * Answer an ask for the first of these names with the second - the name, the size, the checksum and
     * the bytes of a different recording, in the shape that was asked for.
     *
     * A phone that reads one frame out of turn does exactly this to itself for the rest of a folder: it is
     * told the bytes coming next are `one.mp3`, they are the bytes of `two.mp3`, the checksum matches, and
     * the file is filed under the name it was promised. A check for that has to be answered that way.
     */
    val answersAs = CopyOnWriteArrayList<Pair<String, String>>()

    /**
     * Send a `PONG` on the socket ahead of the answer to an ask for one of these names.
     *
     * That is what a warmer that was stopped after its `PING` was already sent leaves behind: a frame the
     * host was entitled to answer, sitting unread in front of the answer a phone is about to ask for. Each
     * name answers once.
     */
    val pingsBefore = CopyOnWriteArrayList<String>()

    /**
     * Cut this connection off [dropAfterFiles] files into a folder - once, and then back to answering.
     *
     * A phone whose radio went to sleep in the middle of a library does not get sent a reason. It stops being
     * answered. A host that sends the first file of a folder and then hangs up on the phone is the closest
     * thing a check can stand the phone's Wi-Fi down beside, and the reason it hangs up once is that a phone
     * which asks again has to find its host there to ask it to.
     */
    var dropAfterFiles: Int = 0
    private var sentSinceDrop = 0

    private var thread: Thread? = null
    @Volatile private var running = true

    /**
     * The connection this host is answering right now, so a check can put it away.
     *
     * [hangUp] stands for the half minute a person spends reading a list - the half minute a real host's
     * command read times out in, after which it closes the connection it was reading from and keeps
     * listening. A phone cannot see any of that happen, so a check has to make it happen to see what the
     * phone says about it.
     */
    @Volatile private var served: Socket? = null

    /** Close the connection this host is answering, and go on answering whoever asks next. */
    fun hangUp() {
        try {
            served?.close()
        } catch (_: Exception) {
            // A connection already gone is a connection already hung up on.
        }
    }

    fun start() {
        thread = Thread {
            while (running) {
                val socket = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                try {
                    // One thread per connection, the way a real host answers. A PC that is in the middle of
                    // sending a phone its folder still answers "are you a yt-msd?" on another socket - and a
                    // check that wants to see what a person's Scan puts on its page while a sync is pulling
                    // needs a host that does the same, rather than one whose backlog holds the probe.
                    Thread {
                        try {
                            serve(socket)
                        } catch (_: Exception) {
                            // A phone that hung up mid-exchange is a phone whose check fails on what it got.
                        }
                    }.apply { isDaemon = true; start() }
                } catch (_: Exception) {
                    // The accept loop has nothing to hand over, which is a host that is stopping.
                }
            }
        }.apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        try {
            server.close()
        } catch (_: Exception) {
            // A server already closed is a server already stopped.
        }
        thread?.interrupt()
    }

    // -- the answers ------------------------------------------------------------------------

    /** The host's list, as its `GET_INDEX` answers it: its own names, sizes and checksums. */
    private fun indexAnswer(): JsonObject {
        val files = Transfer.audioFiles(library).map { file ->
            buildJsonObject {
                put("name", file.name)
                put("size", file.length())
                put("mtime", file.lastModified() / 1000.0)
                put("sha256", Transfer.sha256Hex(file))
            }
        }
        return buildJsonObject {
            put("status", Protocol.STATUS_OK)
            put("files", JsonArray(files))
            put(Protocol.INDEX_INCOMPLETE_KEY, indexUnreadable)
        }
    }

    private fun serve(socket: Socket) {
        served = socket
        val channel = FrameChannel(socket)
        while (true) {
            val frame = channel.receive() ?: break
            when (FrameRead.command(frame)) {
                // The answer to "are you a yt-msd, and what do you host there?" - the frame a phone's Scan
                // sends before it has any chain to name. A host that answers it is a host a Scan can put on a
                // page, which is what a check about what a person sees in the Scan list needs.
                Protocol.CMD_HELLO -> channel.send(buildJsonObject {
                    put("status", Protocol.STATUS_OK)
                    put("host_name", chainName)
                    put("chains", JsonArray(listOf(buildJsonObject {
                        put("name", chainName)
                        put("sync_code", syncCode)
                        put("visible", true)
                    })))
                })
                Protocol.CMD_AUTH -> channel.send(buildJsonObject {
                    put("status", Protocol.STATUS_OK)
                    put("chain_name", chainName)
                    // A host that names no protocol version of itself says so by not saying it: the key is
                    // absent, which is what the phone reads as "this PC is older than the small copies".
                    protocolVersion?.let { put(Protocol.VERSION_KEY, it) }
                    // And the same for the recipe its small copies come out of: absent is the legacy recipe,
                    // which is what every host predating the field actually runs.
                    copyRev?.let { put(Protocol.COPY_REV_KEY, it) }
                })
                Protocol.CMD_GET_INDEX -> channel.send(indexAnswer())
                Protocol.CMD_PING -> channel.send(buildJsonObject { put("status", Protocol.STATUS_PONG) })
                Protocol.CMD_PULL_FILE -> pull(channel, frame)
                else -> channel.send(buildJsonObject {
                    put("status", Protocol.STATUS_ERROR)
                    put("reason", "this host answers no " + FrameRead.command(frame))
                })
            }
        }
        channel.close()
    }

    /**
     * Answer one `PULL_FILE`.
     *
     * A request that named a shape is answered with that shape: the copy's own name
     * (`title-96k-phone.mp3`, the name [Protocol.transcodedName] gives it on both ends), the echoed shape,
     * and the copy's bytes, as a PC with ffmpeg sends them. A request that named no shape is answered with
     * the file as it lies in the hosted folder.
     */
    private fun pull(channel: FrameChannel, frame: JsonObject) {
        asked.add(frame)
        val name = FrameRead.text(frame, "filename")
        // A `PONG` the phone has to step over before it gets this answer, as many as were put in the list
        // for this name - the frame a stopped warmer's `PING` was answered with, and nobody was left to
        // read it. Two of them queued is two of them sent, which is what a check about stepping over more
        // than one has to be answered with.
        while (pingsBefore.remove(name)) {
            channel.send(buildJsonObject { put("status", Protocol.STATUS_PONG) })
        }
        // A recording this host will not send: the answer a drive that has gone to sleep, or a file another
        // program has open, gets on a real PC - an `ERROR` and no bytes. The ask is still in [asked], which is
        // what tells a check that the phone asked once and not a hundred times.
        if (refuses.contains(name)) {
            channel.send(buildJsonObject {
                put("status", Protocol.STATUS_ERROR)
                put("reason", "not readable on host: $name")
            })
            return
        }
        // A host that cannot convert hears the ask and answers it with its own file, as a PC with no ffmpeg
        // answers it and as every install predating the small copies answers it: the ask is still there to be
        // read in [asked] - what is missing is the shape in the answer.
        val profile = if (transcodes) {
            Protocol.normalizePullProfile(FrameRead.text(frame, Protocol.PULL_PROFILE_KEY))
        } else ""
        val asWas = answersAs.firstOrNull { it.first == name }?.second ?: name
        val source = File(library, asWas)
        if (!source.isFile) {
            channel.send(buildJsonObject {
                put("status", Protocol.STATUS_ERROR)
                put("reason", "not found on host: $name")
            })
            return
        }
        val payload = if (profile.isEmpty()) source.readBytes() else smallCopyBytes(asWas, profile)
        val sentAs = if (profile.isEmpty()) asWas else Protocol.transcodedName(asWas, profile)
        val answer = buildJsonObject {
            put("status", Protocol.STATUS_SENDING)
            put("filename", sentAs)
            put("filesize", payload.size.toLong())
            put("sha256", digestOf(payload))
            if (profile.isNotEmpty()) put(Protocol.PULL_PROFILE_KEY, profile)
        }
        answered.add(answer)
        if (sendDelayMs > 0L) {
            // A PC reading a file, converting it, and handing the bytes to a radio takes time - and the time
            // between two answers is what a check about a file page filling up is a check about.
            Thread.sleep(sendDelayMs)
        }
        channel.send(answer)
        channel.sink().write(payload)
        channel.sink().flush()
        if (dropAfterFiles > 0 && ++sentSinceDrop >= dropAfterFiles) {
            // The connection goes away with a file still owed on it, which is what a phone is left holding
            // when a radio or a PC stops partway through a folder: no reason, and nothing more to read.
            dropAfterFiles = 0
            channel.close()
        }
    }

    /** The bytes this host sends for a small copy: a fixed size per shape, with the shape inside them. */
    private fun smallCopyBytes(name: String, profile: String): ByteArray {
        val size = (smallBytesFor[profile] ?: 2_048L).toInt()
        val mark = (name + profile).toByteArray()
        return ByteArray(size) { index -> if (index < mark.size) mark[index] else (index % 251).toByte() }
    }

    private fun digestOf(payload: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
}