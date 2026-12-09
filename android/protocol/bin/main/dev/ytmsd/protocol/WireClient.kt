// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.protocol).
//
// One connection to one host, speaking the protocol as `docs/sync-protocol.md` describes it - the Kotlin
// copy of `yt_msd.sync.wire.WireClient`. Every method is one exchange, returns what the host answered, and
// leaves the decisions about what to do next to the caller: a phone makes those decisions in its own
// windows, and this moves files and asks questions and answers with what the host said, and nothing else.
//
// `restore`, `restoreRequest` and the push family are not here yet. A phone's M1 is scan, pair, list, pull,
// play; a rebuild and a push are the next features, and they are the ones the protocol document already
// describes and the desktop suite already records.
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
 *
 * [answeredProfile] is the shape the host said it was sending - the `profile` key of its `SENDING`
 * answer, as `docs/sync-protocol.md` section 2.1 has the host echo it. It is the only way a client can
 * tell a small copy from a full copy: the size and the checksum it is given are the host's own numbers
 * for whatever it is sending, and a host built before the shape existed answers a request that named one
 * with the file as it lies in the hosted folder, key for key as it always answered. [bytes] is the size
 * that landed, so a caller can say the same thing in numbers.
 */
data class PullResult(
    val ok: Boolean,
    val note: String,
    val filename: String,
    val answeredProfile: String = Protocol.PULL_PROFILE_RAW,
    val bytes: Long = 0L,
    /**
     * **The `SENDING` that came back named another recording than the one this ask asked for.**
     *
     * A file transfer is a promise and a stream, and they belong to the same file only while nothing else
     * is read from the socket between them. When something is read out of turn - a keepalive's `PONG` left
     * unread on the socket by a warmer that was stopped after its `PING` was already sent, say - every
     * answer of a folder comes back one ask behind, so each file is checked against the promise made for
     * the file before it and *passes*, because the promise and the bytes are a matched pair; they are just
     * a matched pair for a different recording. So an answer is checked against the ask it answers, and
     * this says when they are not the same file. Nothing of it is written; the connection is put away.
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
     * Did the last answer this client took come from a read that ran out of time?
     *
     * `answer` folds two different things into one frame on purpose - a host that is slow and a host that
     * has gone are both "no answer", and a client that hung up on a PC for hashing its library would have
     * to pair with it again for no reason. `pull` is the one place the two are not the same: a host that
     * closed up shop has nothing left to deliver, while a host that is still converting one recording has
     * that `SENDING` on its way to a socket the phone has already moved on from. A late `SENDING` read
     * between two other asks answers every remaining file one ask behind, so a timed-out pull puts its
     * socket away and a closed one leaves it where it is.
     */
    @Volatile private var answerRanOutOfTime = false

    /** What the host calls the chain this machine was let into, as `AUTH` answered it. */
    var chainName: String = ""
        private set

    /** The protocol version the host named in its answer to `AUTH`. Null means it named none, which says a
     *  3.0-to-3.5 host - worth knowing before sending that host a command only newer hosts answer. */
    var hostProtocolVersion: Int? = null
        private set

    /**
     * The conversion recipe the host named in its answer to `AUTH`, or [Protocol.LEGACY_COPY_REV] when it
     * named none.
     *
     * A phone keeps a small copy under the host's plain name, and the copy of a recording made by one recipe
     * is indistinguishable from the copy of it made by the next: same name, same folder, both smaller than
     * the host's file, and the checksum that came with either belongs to the copy and matches nothing in the
     * index. So this is the one way a phone can learn that the copies it holds are older than the host's way
     * of making them - which, as of 9 Dec 2026, is the difference between a file that carries its own cover
     * and one that makes the phone go and fetch a picture of itself.
     */
    var hostCopyRev: Int = Protocol.LEGACY_COPY_REV
        private set

    /**
     * How many of its own files the host said it could not read while answering the last [index].
     *
     * A short list is not a folder that stopped offering those tracks, and a mirror that deletes against one
     * deletes recordings its host still holds only to ask for them back. A caller that deletes compares this
     * with zero.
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
     *
     * [close] stops the pings before it closes the socket, because a connection that is being kept has to be
     * left with no `PONG` unread on it. A connection being thrown away has nothing to be clean for, and a
     * warmer parked reading a socket nobody is answering makes the thread join take the socket's read timeout
     * - twelve seconds to put away a connection the phone has already decided to drop, which is a phone that
     * takes twelve seconds to answer a person who pressed Cancel Sync.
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
     *
     * A host reads the next command with a 30-second timeout and closes the connection when nothing arrives -
     * `host.py`'s own loop, `recv_json_msg(sock, timeout=30.0)` and a `break`. A phone that has listed 458
     * files and left them on screen while somebody reads them is exactly that, every time, and the phone
     * cannot see the connection go: the next ask writes into a socket nobody is reading. The protocol's answer
     * is a `PING` every 10 seconds, and this runs the same [Keepalive] the desktop runs.
     *
     * It is not running during a file transfer and must not be: a `PING` in the middle of a transfer is bytes
     * the host reads as its next frame. [stopWarm] is what puts it away before an ask, and it joins the thread
     * so no `PONG` is left unread on a socket about to read its next answer.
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

    /** The pings this client has sent to keep itself warm. A warmer that sent none is a warmer that only
     *  looks like it is working, which is what a check reads. */
    val warmPings: Long get() = warmPingsDone + (warmer?.sent ?: 0L)

    /** True while the pings are running - the state a connection is left in when a list is on screen. */
    val isKeepingWarm: Boolean get() = warmer != null

    private fun wire(): FrameChannel =
        channel ?: throw IllegalStateException("WireClient is not connected")

    /**
     * The next answer, with the noticing that goes with it.
     *
     * A frame that is nothing at all is a host that has closed this connection - the clean-close shape
     * `Frames.read` returns null for, which is exactly what a phone gets when it asks a host 40 seconds after
     * the list landed on its screen and the host's 30-second command read hung up. A client that kept that
     * connection would spend its next ask writing into a socket nobody is reading, and report the host as
     * refusing a file it never saw. So the connection is put away here, and every ask after it says the true
     * thing: there is no connection to ask with.
     */
    private fun answer(): JsonObject {
        answerRanOutOfTime = false
        val frame = try {
            wire().receive(trace)
        } catch (_: SocketTimeoutException) {
            // A host that has not answered inside the time allowed is a host that is still there - a slow
            // drive hashing a library, a chain being rebuilt - and this is the one case a client keeps its
            // connection for. The desktop client reads a timeout as no answer and carries on; a phone that
            // hung up on a host for being slow would have to pair with it again for no reason. The flag is
            // what lets `pull` make the opposite call for a file, where a late answer is a hazard.
            answerRanOutOfTime = true
            return noAnswer
        } catch (_: Exception) {
            // A read the socket refuses - an aborted connection, a reset - is the same host that is gone,
            // told a different way.
            close()
            return noAnswer
        }
        if (frame == null) {
            close()
            return noAnswer
        }
        return frame
    }

    /**
     * The answer of a host that answered nothing.
     *
     * A frame of nothing at all and a host that has gone away have to be told apart by the client, because
     * the words a person reads are made from this frame: "the host would not send song.mp3" is something a
     * host said, and a host that closed the connection said nothing at all - which is the difference
     * between a person checking the code they typed and checking the PC.
     */
    private val noAnswer: JsonObject = buildJsonObject {
        put("status", Protocol.STATUS_ERROR)
        put("reason", Protocol.NO_ANSWER_WORDS)
    }

    /**
     * The next answer to an ask the phone made - with a keepalive's `PONG` stepped over.
     *
     * A `PING` a warmer sent is an ask the host answers whether that warmer is still there to read the
     * answer or not. [stopWarm] asks a warmer to finish the frame it is in the middle of and then stand
     * down, which is the right thing to do to a thread that is reading a socket - and it leaves the host
     * entitled to answer a frame nobody is asking for any more. That `PONG` sits on the socket until the
     * next ask reads it, and a phone that takes the next frame for its answer is then one frame behind for
     * the rest of the connection: every file of a folder is checked against the promise made for the file
     * before it, and passes. So a `PONG` read where an answer was asked for is not an answer, and the phone
     * reads again.
     *
     * A `PONG` only, and only a few of them: anything else is the answer whatever it says, and a host that
     * answers nothing but pings gets its connection put away rather than an endless read.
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
     * Is [sentAs] - the name a host puts on its `SENDING` answer - a name for the recording [asked] asked
     * for, in the shape [profile] asked for?
     *
     * Both ends name a small copy the same way (`docs/sync-protocol.md` section 2.1), but which name comes
     * back depends on how old the host is: a host that knows the shape answers with the copy's own name
     * (`title-96k-phone.mp3`), a host that does not answers with the file it was given (`title.mp3`), and a
     * hosted folder can hold a file that already carries the tag of a copy made before the tag existed. All
     * of those are the same recording: the check is about the recording, not the spelling.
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
     *
     * The other half of the same fact: a write the socket refuses - a connection the host aborted, a host that
     * hung up on a phone that stopped to read a screen - is a host that is not there. A client that kept this
     * connection would go on writing into a socket nobody is reading, and would say every time that the host
     * refused a file it never saw. So the connection is put away and the complaint goes back up to be said.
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

    /**
     * Say which chain this is, and learn what the host calls it.
     *
     * `AUTH` is the first thing a client that wants anything says, and this names the protocol version in the
     * same breath - the only place in the exchange a version is named, and enough for both ends to know what
     * the other speaks before a single file is offered. A host that turns this away answers once and lets the
     * connection go, so the answer is read once and nothing after it is attempted.
     */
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
     * Ask for the host's file list. The long timeout is the desktop client's: answering this means hashing
     * the whole hosted folder, which is a slow drive working, not a connection that has gone quiet.
     *
     * The answer also says how many of the host's own files it could not read, and that lands in
     * [lastIndexUnreadable] for the caller to weigh before it deletes anything: a list with tracks missing
     * from it is a short list, not a host that stopped offering them.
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

    /**
     * Ask for one file from the host's folder, and write it here.
     *
     * The host answers `SENDING` with the size and the checksum it is about to send, and the bytes follow that
     * answer on the same socket - so the size and checksum that decide whether the file arrived come from the
     * host's answer and not from the index that named the file. A host is reading its own disk at the moment
     * it answers, and a file can have changed between the two.
     *
     * Nothing is written at [target] until every byte is down and the checksum matches: the bytes land in a
     * `.tmp_sync` beside it, and only a file that hashes to what was promised takes the name. A phone that
     * ends up with a half file with a track's name on it is a phone whose library lies to it.
     */
    /**
     * Ask for one file from the host's folder, and write it here.
     *
     * The host answers `SENDING` with the size and the checksum it is about to send, and the bytes follow
     * that answer on the same socket - so the size and checksum that decide whether the file arrived come
     * from the host's answer and not from the index that named the file. A host is reading its own disk at
     * the moment it answers, and a file can have changed between the two.
     *
     * Nothing is written at [target] until every byte is down and the checksum matches: the bytes land in a
     * `.tmp_sync` beside it, and only a file that hashes to what was promised takes the name. A phone that
     * ends up with a half file with a track's name on it is a phone whose library lies to it.
     *
     * [profile] is the shape asked for - the raw file, or one of the small copies
     * [Protocol.PULL_PROFILES] names - and it is named on the request only when one is asked for. That is
     * the compatibility rule of `docs/sync-protocol.md` section 2.1 in the frame itself: the request a
     * client with no profile sends is the request every build of this program has sent, so a host built
     * before the field existed answers it exactly as it always answered it, and the protocol version does
     * not move. A host that does have the field answers with the size, the checksum and the name of the
     * small copy it has already finished writing, and the name it answers with is the phone's name for the
     * file (`title-128k-phone.mp3`), so [PullResult.filename] is that answer and not the name asked for -
     * the name a phone files it under and looks for next time.
     */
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
        //
        // The read is given [answerTimeoutMs] rather than the connection's twelve seconds because a host
        // that makes a small copy makes it before it can honestly answer: `SENDING` promises a size and a
        // checksum, and both belong to the finished file. Measured on 2026-11-29, an hour-long recording
        // takes about eighteen seconds to convert - and a phone that called that a refusal was a phone
        // that dropped a working sync every long recording, then reconnected and asked again.
        val answer = withReadTimeout(answerTimeoutMs) { answerToAsk() }
        if (FrameRead.status(answer) != Protocol.STATUS_SENDING) {
            // A host that ran out of the phone's patience while converting one recording has that
            // `SENDING` still on its way to this socket, and a socket that hands it over between two
            // other asks answers every remaining file one ask behind - bytes of one recording filed
            // under the name of another, every checksum passing, which is the fault `answeredOtherFile`
            // exists to notice. So an ask that ran out of time puts the connection away: the next sync
            // finds the host on a fresh socket, with that copy now sitting in its cache. A host that
            // closed the connection instead of being slow has nothing left to deliver, and that socket
            // is left exactly where it was - `PhoneSync.take` already reopens that one, and the words it
            // answers a person with are made from the reason this returns.
            if (answerRanOutOfTime) hangUp()
            return PullResult(false,
                FrameRead.reason(answer).ifEmpty { "the host would not send $filename" }, filename)
        }
        val sentAs = FrameRead.text(answer, "filename").ifEmpty { filename }
        // **The answer has to be about the file this ask asked for.** A `SENDING` that names some other
        // recording means the phone is not reading the answer to its own ask: the socket is answering one
        // ask behind, so the frame after this one is that other file's bytes, and the frame after those is
        // the `SENDING` of the file after *that*. Reading on files every remaining file of a folder under
        // the name of the file before it, and every checksum matches, because the bytes and the promise
        // they were checked against come from the same frame. So the answer is bound to the ask here: the
        // socket is put away before a byte of the answer can be read, and the caller is told it was
        // answered the wrong file - which is a fault of the connection, and worth asking again for.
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
        // The shape the host said it is sending. A host with the field echoes it; a host built before it
        // existed echoes nothing, and what it sends is the file as it lies in the hosted folder - so an
        // answer that echoes nothing is answered as the full copy, which is what it is.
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

    /**
     * Run [block] with this connection kept warm.
     *
     * A host reads the next command with a 30-second timeout, so a client that parks to show a box - a phone
     * waiting for somebody to read a four-character code off another screen - would find its connection
     * closed and its exchange reported as a failure before anybody had answered. Nothing else may touch the
     * socket while this runs: a `PING` sent in the middle of a file transfer is bytes the host reads as its
     * next frame.
     */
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
     *
     * The socket options are touched defensively, and that is not shyness: a connection the host has
     * already closed is a connection this client is about to read once more and then report. Asking a
     * dead socket what its read timeout was used to throw `Socket is closed` out of here, which turned
     * "the host answered nothing" - words `PhoneSync` turns into a reopen, and a reopen into the sentence
     * a person can act on - into an exception about a socket, said out loud as if the socket were the
     * thing that mattered. It is not. The ask is what matters, and the ask is still asked.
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
         *
         * One is the most a warmer can leave behind, however it was stopped. The room to be wrong about
         * that is not a second or a third, but a handful: a connection that answers nothing but pings is
         * not a connection that is going to answer a file, and reading it is a phone that never finishes.
         */
        const val MAX_STRAY_PONGS = 8
    }
}

/**
 * Pings a host while the machine on the other end of a socket has stopped to ask a question.
 *
 * It sleeps first and sends second on purpose: a question answered at once stops this before it has sent
 * anything, which is what keeps an ordinary exchange free of extra frames. It stops reading as soon as the
 * host stops answering, because writing on into a connection nobody is reading is a way to make a lost
 * connection look like a slow one. [stop] waits for the send/read pair in flight to finish - stopping short
 * leaves a `PONG` unread on a socket its exchange is about to read its next answer from. The interval is
 * slept in slices, so a keepalive parked in its sleep is put away in the time of one slice, not in the
 * seconds left in a ten-second interval.
 */
class Keepalive(
    private val channel: FrameChannel,
    private val intervalMs: Int = Protocol.CONFIRM_PING_INTERVAL_MS,
    private val trace: FrameTrace? = null,
) {

    @Volatile private var running = false
    private var thread: Thread? = null
    private val sentCount = AtomicLong()

    /** The pings that went out. A keepalive that ran and sent nothing is a keepalive that only looks like
     *  it is working, which is what a check reads. */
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
     *
     * [stop] waits for the sleep/send/read pair in flight to finish, which is right on a socket that is
     * staying open: a `PONG` left unread is an answer the next exchange reads as its own. A socket that has
     * been closed has nothing to leave clean, and a ten-second sleep is a phone that takes ten seconds to
     * hang up - ten seconds a person who pressed Cancel Sync waits, and ten seconds the next chain in the
     * queue waits before its own sync can start.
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

