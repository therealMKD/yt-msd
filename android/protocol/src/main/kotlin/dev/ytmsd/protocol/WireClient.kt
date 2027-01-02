// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.protocol).
//
// One connection to one host, speaking the protocol as `docs/sync-protocol.md` describes it - the
// Kotlin copy of `yt_msd.sync.wire.WireClient`.
package dev.ytmsd.protocol

import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What one `PULL_FILE` produced: whether it arrived, and what to say about it.
 * [answeredProfile] is the shape the host said it was sending - the `profile` key of its `SENDING`
 * answer, as `docs/sync-protocol.md` section 2.1 has the host echo it.
 */
data class PullResult(
    val ok: Boolean,
    val note: String,
    val filename: String,
    val answeredProfile: String = Protocol.PULL_PROFILE_RAW,
    val bytes: Long = 0L,
    /**
     * **The `SENDING` that came back named another recording than the one this ask asked for.** A file
     * transfer is a promise and a stream, and they belong to the same file only while nothing else is
     * read from the socket between them.
     */
    val answeredOtherFile: Boolean = false,
) {
    /** Did this answer send a smaller copy than the [askedProfile] asked for? */
    fun isSmallCopy(askedProfile: String): Boolean =
        answeredProfile.isNotEmpty() && answeredProfile == Protocol.normalizePullProfile(askedProfile)
}

class WireClient(
    val hostIp: String,
    val port: Int,
    val syncCode: String,
    val clientIp: String = Lan.localIp(),
    val trace: FrameTrace? = null,
) {

    private var channel: FrameChannel? = null
    private var warmer: Keepalive? = null
    private var warmPingsDone = 0L

    /**
     * Did the last answer this client took come from a read that ran out of time? `answer` folds two
     * different things into one frame on purpose - a host that is slow and a host that has gone are both
     * "no answer", and a client that hung up on a PC for hashing its library would have to pair with it
     * again for no reason.
     */
    @Volatile private var answerRanOutOfTime = false

    /** What the host calls the chain this machine was let into, as `AUTH` answered it. */
    var chainName: String = ""
        private set

    /**
     * The protocol version the host named in its answer to `AUTH`.
     * Null means it named none, which says a 3.0-to-3.5 host - worth knowing before sending that host
     * a command only newer hosts answer.
     */
    var hostProtocolVersion: Int? = null
        private set

    /**
     * The conversion recipe the host named in its answer to `AUTH`, or [Protocol.LEGACY_COPY_REV] when
     * it named none.
     */
    var hostCopyRev: Int = Protocol.LEGACY_COPY_REV
        private set

    /**
     * How many of its own files the host said it could not read while answering the last [index].
     * A short list is not a folder that stopped offering those tracks, and a mirror that deletes
     * against one deletes recordings its host still holds only to ask for them back.
     */
    var lastIndexUnreadable: Int = 0
        private set

    val isConnected: Boolean get() = channel != null

    // -- the connection -------------------------------------------------------------------

    /** Open the connection. It says nothing; [authenticate] is what says anything. */
    fun connect(): WireClient {
        val socket = Socket()
        socket.connect(InetSocketAddress(hostIp, port), Protocol.CONNECT_TIMEOUT_MS)
        socket.soTimeout = Protocol.SOCKET_TIMEOUT_MS
        channel = FrameChannel(socket)
        return this
    }

    fun close() {
        stopWarm()
        channel?.close()
        channel = null
    }

    /**
     * Hang up for good: the socket first, and the pings after it.
     * [close] stops the pings before it closes the socket, because a connection that is being kept has
     * to be left with no `PONG` unread on it.
     */
    fun hangUp() {
        val wire = channel
        val warmer = warmer
        channel = null
        this.warmer = null
        wire?.close()
        if (warmer != null) {
            warmPingsDone += warmer.sent
            warmer.stopNow()
        }
    }

    /**
     * Keep this connection warm while a person is looking at a screen.
     * A host reads the next command with a 30-second timeout and closes the connection when nothing
     * arrives - `host.py`'s own loop, `recv_json_msg(sock, timeout=30.0)` and a `break`.
     */
    fun startWarm(intervalMs: Int = Protocol.CONFIRM_PING_INTERVAL_MS) {
        val wire = channel ?: return
        if (warmer != null) return
        Keepalive(wire, intervalMs, trace).also { warmer = it }.start()
    }

    /** Put the pings away, and leave the socket clean for the next exchange to read its answer from. */
    fun stopWarm() {
        val warmer = warmer ?: return
        warmPingsDone += warmer.sent
        warmer.stop()
        this.warmer = null
    }

    /**
     * The pings this client has sent to keep itself warm.
     * A warmer that sent none is a warmer that only looks like it is working, which is what a check
     * reads.
     */
    val warmPings: Long get() = warmPingsDone + (warmer?.sent ?: 0L)

    /** True while the pings are running - the state a connection is left in when a list is on screen. */
    val isKeepingWarm: Boolean get() = warmer != null

    private fun wire(): FrameChannel =
        channel ?: throw IllegalStateException("WireClient is not connected")

    /** The next answer, with the noticing that goes with it. */
    private fun answer(): JsonObject {
        answerRanOutOfTime = false
        val frame = try {
            wire().receive(trace)
        } catch (_: SocketTimeoutException) {
            // A host that has not answered inside the time allowed is a host that is still there - a
            // slow drive hashing a library, a chain being rebuilt - and this is the one case a client
            // keeps its connection for.
            answerRanOutOfTime = true
            return noAnswer
        } catch (_: Exception) {
            // A read the socket refuses - an aborted connection, a reset - is the same host that is
            // gone, told a different way.
            close()
            return noAnswer
        }
        if (frame == null) {
            close()
            return noAnswer
        }
        return frame
    }

    /** The answer of a host that answered nothing. */
    private val noAnswer: JsonObject = buildJsonObject {
        put("status", Protocol.STATUS_ERROR)
        put("reason", Protocol.NO_ANSWER_WORDS)
    }

    /**
     * The next answer to an ask the phone made - with a keepalive's `PONG` stepped over.
     * A `PING` a warmer sent is an ask the host answers whether that warmer is still there to read the
     * answer or not.
     */
    private fun answerToAsk(): JsonObject {
        var stepped = 0
        while (true) {
            val frame = answer()
            if (FrameRead.status(frame) != Protocol.STATUS_PONG) return frame
            stepped++
            if (stepped >= MAX_STRAY_PONGS) {
                hangUp()
                return buildJsonObject {
                    put("status", Protocol.STATUS_ERROR)
                    put("reason", "the host answered $stepped frames with nothing but pings")
                }
            }
        }
    }

    /**
     * Is [sentAs] - the name a host puts on its `SENDING` answer - a name for the recording [asked]
     * asked for, in the shape [profile] asked for?
     */
    private fun answersTheAsk(sentAs: String, asked: String, profile: String): Boolean {
        val wanted = setOf(asked, baseName(asked))
        val said = listOf(sentAs, baseName(sentAs))
        if (said.any { it in wanted }) return true
        val shape = Protocol.normalizePullProfile(profile)
        if (shape.isEmpty()) return false
        val askedAsOwnCopy = setOf(untagged(asked, shape), untagged(baseName(asked), shape))
        return said.any { untagged(it, shape) in askedAsOwnCopy }
    }

    /** The last part of a hosted name: `New Folder/Song.mp3` is `Song.mp3`. */
    private fun baseName(name: String): String = name.substringAfterLast('/').substringAfterLast('\\')

    /** `Song-96k-phone.mp3` back to `Song.mp3`; a name carrying neither tag is its own. */
    private fun untagged(name: String, shape: String): String {
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val suffix = if (dot > 0) name.substring(dot) else ""
        return stem.removeSuffix(Protocol.TRANSCODE_SUFFIX).removeSuffix("-$shape") + suffix
    }

    /**
     * A frame going out, with the noticing that goes with it.
     * The other half of the same fact: a write the socket refuses - a connection the host aborted, a
     * host that hung up on a phone that stopped to read a screen - is a host that is not there.
     */
    private fun speak(frame: JsonObject) {
        try {
            wire().send(frame, trace)
        } catch (problem: Exception) {
            close()
            throw problem
        }
    }

    // -- the door, and the questions every exchange starts with ---------------------------

    /** Say which chain this is, and learn what the host calls it. */
    fun authenticate(): JsonObject {
        val frame = FrameWrite.withProtocolVersion(buildJsonObject {
            put("cmd", Protocol.CMD_AUTH)
            put("sync_code", syncCode)
            put("client_ip", clientIp)
        })
        speak(frame)
        val answer = answer()
        if (FrameRead.status(answer) == Protocol.STATUS_OK) {
            chainName = FrameRead.text(answer, "chain_name").trim()
            hostProtocolVersion = Protocol.answeredProtocolVersion(answer)
            hostCopyRev = Protocol.answeredCopyRev(answer)
        }
        return answer
    }

    /**
     * Ask for the host's file list.
     * The long timeout is the desktop client's: answering this means hashing the whole hosted folder,
     * which is a slow drive working, not a connection that has gone quiet.
     */
    fun index(timeoutMs: Int = Protocol.INDEX_TIMEOUT_MS): Pair<List<JsonObject>, String> {
        speak(buildJsonObject { put("cmd", Protocol.CMD_GET_INDEX) })
        val answer = withReadTimeout(timeoutMs) { answerToAsk() }
        if (FrameRead.status(answer) != Protocol.STATUS_OK) {
            lastIndexUnreadable = 0
            return emptyList<JsonObject>() to
                FrameRead.reason(answer).ifEmpty { "the host did not answer with a file list" }
        }
        lastIndexUnreadable = Protocol.indexUnreadable(answer)
        return FrameRead.array(answer, "files").map { it as JsonObject } to ""
    }

    /** Keep this connection warm once, and report the answer. */
    fun ping(): JsonObject {
        speak(buildJsonObject { put("cmd", Protocol.CMD_PING) })
        return answer()
    }

    /** Ask the host for its settings, and bring back what it answers. */
    fun fetchConfig(): Triple<Boolean, String, JsonObject?> {
        speak(buildJsonObject {
            put("cmd", Protocol.CMD_GET_CONFIG)
            put("sync_code", syncCode)
            put("client_ip", clientIp)
        })
        val answer = answerToAsk()
        if (FrameRead.status(answer) != Protocol.STATUS_CONFIG) {
            val reason = FrameRead.reason(answer).ifEmpty { "the host refused without a reason" }
            return Triple(false, "Settings refused by the host: $reason. Nothing here was changed.", null)
        }
        val config = FrameRead.obj(answer, "config")
        if (config == null || config.isEmpty()) {
            return Triple(false, "The host answered with no settings. Nothing here was changed.", null)
        }
        return Triple(true, "Settings received from $hostIp:$port.", config)
    }

    // -- taking a file, which is the only way a phone gets a track -------------------------

    /** Ask for one file from the host's folder, and write it here. */
    fun pull(filename: String, target: File, profile: String = Protocol.PULL_PROFILE_RAW,
             onProgress: ((Long, Long) -> Unit)? = null,
             answerTimeoutMs: Int = Protocol.COPY_ANSWER_TIMEOUT_MS): PullResult {
        speak(buildJsonObject {
            put("cmd", Protocol.CMD_PULL_FILE)
            put("filename", filename)
            if (profile.isNotEmpty()) put(Protocol.PULL_PROFILE_KEY, profile)
        })
        // The answer to this ask of the phone's own - which is not necessarily the next frame on the
        // socket, and is not necessarily about the file this ask asked for. Both are settled here, and
        // nothing that follows may read the socket again before they are.
        val answer = withReadTimeout(answerTimeoutMs) { answerToAsk() }
        if (FrameRead.status(answer) != Protocol.STATUS_SENDING) {
            // A host that ran out of the phone's patience while converting one recording has that
            // `SENDING` still on its way to this socket, and a socket that hands it over between two
            // other asks answers every remaining file one ask behind - bytes of one recording filed
            // under the name of another, every checksum passing, which is the fault `answeredOtherFile`
            // exists to notice.
            if (answerRanOutOfTime) hangUp()
            return PullResult(false,
                FrameRead.reason(answer).ifEmpty { "the host would not send $filename" }, filename)
        }
        val sentAs = FrameRead.text(answer, "filename").ifEmpty { filename }
        // **The answer has to be about the file this ask asked for.** A `SENDING` that names some other
        // recording means the phone is not reading the answer to its own ask: the socket is answering
        // one ask behind, so the frame after this one is that other file's bytes, and the frame after
        // those is the `SENDING` of the file after *that*.
        if (!answersTheAsk(sentAs, filename, profile)) {
            hangUp()
            return PullResult(
                false,
                "the host answered the ask for $filename with $sentAs",
                filename,
                Protocol.normalizePullProfile(profile),
                answeredOtherFile = true,
            )
        }
        val size = FrameRead.long(answer, "filesize", 0L)
        val promised = FrameRead.text(answer, "sha256")
        // The shape the host said it is sending. A host with the field echoes it; a host built before
        // it existed echoes nothing, and what it sends is the file as it lies in the hosted folder - so
        // an answer that echoes nothing is answered as the full copy, which is what it is.
        val answeredProfile = Protocol.normalizePullProfile(FrameRead.text(answer, Protocol.PULL_PROFILE_KEY))
        if (size <= 0 || promised.length != Protocol.SHA256_HEX_LENGTH) {
            return PullResult(false, "the host named no size or no checksum for $filename", sentAs,
                answeredProfile)
        }
        target.parentFile?.mkdirs()
        val arrived = Transfer.receive(wire().stream(), target, size, promised, onProgress)
        trace?.recordBytes(
            "recv_bytes", sentAs,
            if (target.exists()) target.length() else -1L,
            if (target.exists()) Transfer.sha256Hex(target) else "",
        )
        return PullResult(
            arrived,
            if (arrived) "$sentAs received" else "$sentAs did not arrive whole",
            sentAs,
            answeredProfile,
            if (target.exists()) target.length() else -1L,
        )
    }


    // -- keeping a connection warm while a person reads a code off a screen ----------------

    /** Run [block] with this connection kept warm. */
    fun <T> keepalive(block: () -> T, intervalMs: Int = Protocol.CONFIRM_PING_INTERVAL_MS): T {
        val keeper = Keepalive(wire(), intervalMs, trace)
        keeper.start()
        try {
            return block()
        } finally {
            keeper.stop()
        }
    }

    /**
     * A read that is allowed to take longer than usual - a whole library hash, a rebuild's shortlist, a
     * small copy still being converted.
     */
    private fun <T> withReadTimeout(timeoutMs: Int, block: () -> T): T {
        val socket = wire().socket
        val previous = try {
            socket.soTimeout
        } catch (_: Exception) {
            -1
        }
        val changed = try {
            socket.soTimeout = timeoutMs
            true
        } catch (_: Exception) {
            false
        }
        try {
            return block()
        } finally {
            if (changed && previous >= 0) {
                try {
                    socket.soTimeout = previous
                } catch (_: Exception) {
                    // A socket that has gone does not need its old timeout back.
                }
            }
        }
    }

    private companion object {

        /**
         * How many keepalive `PING` answers may be stepped over before the connection is given up on.
         * One is the most a warmer can leave behind, however it was stopped.
         */
        const val MAX_STRAY_PONGS = 8
    }
}

/**
 * Pings a host while the machine on the other end of a socket has stopped to ask a question.
 * It sleeps first and sends second on purpose: a question answered at once stops this before it has
 * sent anything, which is what keeps an ordinary exchange free of extra frames.
 */
class Keepalive(
    private val channel: FrameChannel,
    private val intervalMs: Int = Protocol.CONFIRM_PING_INTERVAL_MS,
    private val trace: FrameTrace? = null,
) {

    @Volatile private var running = false
    private var thread: Thread? = null
    private val sentCount = AtomicLong()

    /**
     * The pings that went out.
     * A keepalive that ran and sent nothing is a keepalive that only looks like it is working, which
     * is what a check reads.
     */
    val sent: Long get() = sentCount.get()

    fun start() {
        if (running) return
        running = true
        thread = Thread {
            while (running) {
                // The interval is slept in slices, and `running` is re-read at the end of every slice.
                // Sleeping the interval whole is a thread that notices a stop only when the interval is
                // over - a phone that takes ten seconds to put its pings away before asking for a file,
                // and every exchange that follows waits out that sleep.
                var slept = 0L
                while (running && slept < intervalMs) {
                    try {
                        Thread.sleep(minOf(SLEEP_SLICE_MS, (intervalMs - slept).toLong()))
                    } catch (_: InterruptedException) {
                        running = false
                    }
                    slept += SLEEP_SLICE_MS
                }
                if (!running) break
                try {
                    channel.send(buildJsonObject { put("cmd", Protocol.CMD_PING) }, trace)
                    sentCount.incrementAndGet()
                    channel.receive(trace)
                } catch (_: Exception) {
                    break
                }
            }
        }.apply { isDaemon = true; start() }
    }

    private companion object {
        /** How long one slice of the interval's sleep is. A stop is answered in this much time. */
        const val SLEEP_SLICE_MS = 100L
    }

    fun stop() {
        running = false
        thread?.join(intervalMs + 1_000L)
        thread = null
    }

    /**
     * Stop, and don't wait politely.
     * [stop] waits for the sleep/send/read pair in flight to finish, which is right on a socket that
     * is staying open: a `PONG` left unread is an answer the next exchange reads as its own.
     */
    fun stopNow() {
        running = false
        thread?.let {
            it.interrupt()
            it.join(intervalMs + 1_000L)
        }
        thread = null
    }
}
