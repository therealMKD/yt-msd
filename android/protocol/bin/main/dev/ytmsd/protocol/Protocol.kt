// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.protocol).
//
// The words both ends of a sync chain speak - the Kotlin copy of `GUI Source Code/yt_msd/sync/protocol.py`.
// `ProtocolNamesTest` compares every name here with the Python module it mirrors, so the two copies cannot
// drift in silence. `docs/sync-protocol.md` is the prose over both.
package dev.ytmsd.protocol

import kotlinx.serialization.json.JsonObject

/** The version, the commands, the statuses, and the timeouts, as a phone needs them. */
object Protocol {

    // One number, said at the door, and no negotiation: a client that names no version is an old
    // (3.0-to-3.5) client and must keep working, and a host that names no version in its answer is one of
    // those hosts. `requestedProtocolVersion` and `answeredProtocolVersion` are the two reads, and they are
    // deliberately not the same read - see the Python module for why.
    const val VERSION = 1

    /** The versions this machine answers: dialects somebody wrote, not a range. */
    val supportedVersions: Set<Int> = setOf(VERSION)

    const val VERSION_KEY = "protocol_version"

    /** What a host calls itself to a stranger. A scan finds this word or nothing at all. */
    const val APP_NAME = "yt-msd"

    const val SYNC_CODE_LENGTH = 4

    const val SHA256_HEX_LENGTH = 64

    // -- commands a client sends ---------------------------------------------------------------

    const val CMD_HELLO = "HELLO"
    const val CMD_AUTH = "AUTH"
    const val CMD_GET_INDEX = "GET_INDEX"
    const val CMD_PULL_FILE = "PULL_FILE"
    const val CMD_PING = "PING"
    const val CMD_GET_CONFIG = "GET_CONFIG"
    const val CMD_RESTORE_REQUEST = "RESTORE_REQUEST"
    const val CMD_RESTORE_CONFIRM = "RESTORE_CONFIRM"
    const val CMD_RESTORE_CANCEL = "RESTORE_CANCEL"
    const val CMD_PUSH_REQUEST = "PUSH_REQUEST"
    const val CMD_PUSH_START = "PUSH_START"
    const val CMD_PUSH_CANCEL = "PUSH_CANCEL"
    const val CMD_PUSH_INDEX = "PUSH_INDEX"
    const val CMD_PUSH_FILE = "PUSH_FILE"
    const val CMD_PUSH_DONE = "PUSH_DONE"

    val clientCommands: Set<String> = setOf(
        CMD_HELLO, CMD_AUTH, CMD_GET_INDEX, CMD_PULL_FILE, CMD_PING, CMD_GET_CONFIG,
        CMD_RESTORE_REQUEST, CMD_RESTORE_CONFIRM, CMD_RESTORE_CANCEL,
        CMD_PUSH_REQUEST, CMD_PUSH_START, CMD_PUSH_CANCEL, CMD_PUSH_INDEX, CMD_PUSH_FILE, CMD_PUSH_DONE,
    )

    // -- statuses a host answers with ----------------------------------------------------------

    const val STATUS_OK = "OK"
    const val STATUS_ERROR = "ERROR"
    const val STATUS_SENDING = "SENDING"
    const val STATUS_PONG = "PONG"
    const val STATUS_CONFIG = "CONFIG"
    const val STATUS_CANCELLED = "CANCELLED"
    const val STATUS_WAITING_FOR_CODE = "WAITING_FOR_CODE"
    const val STATUS_CODE_ACCEPTED = "CODE_ACCEPTED"
    const val STATUS_RESTORING = "RESTORING"
    const val STATUS_RECEIVING = "RECEIVING"
    const val STATUS_SYNCED = "SYNCED"
    const val STATUS_WAITING_FOR_PUSH_CODE = "WAITING_FOR_PUSH_CODE"
    const val STATUS_PUSH_ALLOWED = "PUSH_ALLOWED"
    const val STATUS_PUSH_ACCEPTED = "PUSH_ACCEPTED"
    const val STATUS_PUSHING = "PUSHING"
    const val STATUS_RESTORE_CLOSED = "RESTORE_CLOSED"
    const val STATUS_PUSH_CLOSED = "PUSH_CLOSED"

    val hostStatuses: Set<String> = setOf(
        STATUS_OK, STATUS_ERROR, STATUS_SENDING, STATUS_PONG, STATUS_CONFIG, STATUS_CANCELLED,
        STATUS_WAITING_FOR_CODE, STATUS_CODE_ACCEPTED, STATUS_RESTORING, STATUS_RECEIVING,
        STATUS_SYNCED, STATUS_WAITING_FOR_PUSH_CODE, STATUS_PUSH_ALLOWED, STATUS_PUSH_ACCEPTED,
        STATUS_PUSHING, STATUS_RESTORE_CLOSED, STATUS_PUSH_CLOSED,
    )

    // -- the words a phone reads when the other end said nothing ---------------------------------

    /**
     * What a host that closed the connection without answering is called.
     *
     * This lives here, and not inside the client that notices it, because the phone's sync reads these
     * words to decide that a press is worth making again on a fresh connection: a name the two halves
     * share, and not a sentence one end can reword on its own without the other end reading it as
     * something else.
     */
    const val NO_ANSWER_WORDS = "the host closed the connection without answering"

    // -- the UDP discovery frames, which carry a "type" and not a "cmd" ------------------------

    const val TYPE_BEACON = "BEACON"
    const val TYPE_PROBE = "PROBE"
    const val TYPE_PROBE_ALL = "PROBE_ALL"
    const val TYPE_PROBE_REPLY = "PROBE_REPLY"
    const val TYPE_CHAIN_UPDATED = "CHAIN_UPDATED"
    const val TYPE_CHAIN_SYNC_REQUEST = "CHAIN_SYNC_REQUEST"

    val discoveryTypes: Set<String> = setOf(
        TYPE_BEACON, TYPE_PROBE, TYPE_PROBE_ALL, TYPE_PROBE_REPLY, TYPE_CHAIN_UPDATED,
        TYPE_CHAIN_SYNC_REQUEST,
    )

    // -- shapes both ends rely on --------------------------------------------------------------

    val indexEntryKeys: List<String> = listOf("name", "size", "mtime", "sha256", "artist", "title")

    val pushIndexEntryKeys: List<String> = listOf("name", "size", "mtime", "sha256")

    // -- the numbers a connection is run with --------------------------------------------------
    //
    // These are `yt_msd.sync.lan`'s, in milliseconds. A phone that gave up on a library hash after twelve
    // seconds is a phone that cannot use a big library; a phone that waits forever on a code nobody is
    // going to read is a phone sitting on a dead exchange.

    const val SYNC_PORT_START = 63350
    const val SYNC_PORT_END = 63370
    const val UDP_BEACON_PORT = 63350

    const val CONNECT_TIMEOUT_MS = 3_000
    const val SOCKET_TIMEOUT_MS = 12_000
    const val INDEX_TIMEOUT_MS = 25_000

    /**
     * How long a phone waits for the answer to a `PULL_FILE` that asked for a small copy.
     *
     * A host that makes a small copy makes it before it answers, because the `SENDING` frame promises a
     * size and a checksum and both belong to the finished file. So the wait is the conversion's, and on
     * the machine these copies were measured on a conversion of an hour-long recording runs about
     * eighteen seconds - three times the twelve seconds every other exchange is given. A phone that gave
     * up at twelve seconds was a phone that reported a working PC as a PC that would not send a file, on
     * every long recording in the chain.
     *
     * It is not longer than that by much, either, and the reason is the person holding the phone: a wait
     * is also how long a Cancel Sync, a dead chain and a wedged host take to be noticed. Three times the
     * measured conversion is a slow drive and a cold cache with room; a host that needs more than a
     * minute to answer one ask is a host the phone should say something about rather than sit on.
     */
    const val COPY_ANSWER_TIMEOUT_MS = 60_000

    const val HANDSHAKE_TIMEOUT_MS = 300_000
    const val CONFIRM_PING_INTERVAL_MS = 10_000

    const val SCAN_CONNECT_TIMEOUT_MS = 350
    const val SCAN_READ_TIMEOUT_MS = 1_500
    const val SCAN_MAX_CONCURRENCY = 128
    const val SCAN_BUDGET_MS = 14_000L
    const val SCAN_MAX_NETWORKS = 4
    const val SCAN_MAX_TARGETS = 1024

    // -- the version rules ---------------------------------------------------------------------

    /**
     * The version the machine on the other end says it speaks. A missing key, a boolean, text that is not a
     * number and a number that is not a version all answer [VERSION]: naming no version is not announcing no
     * protocol, it is announcing that the machine is old, and old is the case that has to keep working.
     */
    fun requestedProtocolVersion(message: JsonObject?): Int {
        val raw = message?.get(VERSION_KEY) ?: return VERSION
        val value = NumberRead.whole(raw) ?: return VERSION
        return if (value > 0) value else VERSION
    }

    /** Will this machine answer a client that asked for [requested]? */
    fun protocolVersionAccepted(requested: Int): Boolean = requested in supportedVersions

    /** What to tell a machine this program will not speak with - and which end needs the update. */
    fun versionRefusal(requested: Int): String {
        val wanted = if (requested > 0) requested else VERSION
        if (wanted > VERSION) {
            return "This host speaks sync protocol version $VERSION; it cannot answer version $wanted. " +
                "Update yt-msd on this machine."
        }
        return "This host speaks sync protocol version $VERSION; it no longer answers version $wanted. " +
            "Update yt-msd on the machine that asked."
    }

    /** Nothing at all if this machine should answer, or the sentence telling it not to. */
    fun versionRefusalFor(message: JsonObject?): String? {
        val requested = requestedProtocolVersion(message)
        return if (protocolVersionAccepted(requested)) null else versionRefusal(requested)
    }

    /**
     * The version a host named in its answer, or null when it named none - which says a 3.0-to-3.5 host,
     * worth knowing before sending that host a command only newer hosts answer. Reading the absence of a
     * fact as the fact itself is not what this does.
     */
    fun answeredProtocolVersion(message: JsonObject?): Int? {
        val raw = message?.get(VERSION_KEY) ?: return null
        val value = NumberRead.whole(raw) ?: return null
        return if (value > 0) value else null
    }

    /** Is this string shaped like a sync code? Four digits, as text, never as a number. */
    fun isSyncCode(text: String): Boolean = text.length == SYNC_CODE_LENGTH && text.all { it.isDigit() }
    // -- the shape a file is sent in ---------------------------------------------------------
    //
    // A phone mirroring a whole library cannot hold that library at full bitrate, so a client may ask a
    // host for the same recording small. `PULL_PROFILE_KEY` names the shape on the request and the host
    // echoes it on the answer; `transcodedName` is the name the phone gives such a file, and the name it
    // looks for when it decides whether it already holds one. The field is optional and its absence is
    // the whole story: a client that names no profile gets the file as it lies in the hosted folder,
    // which is what every build of this program has been sent, so `PROTOCOL_VERSION` does not move.
    // Mirrors `protocol.py`'s block of the same names.

    const val PULL_PROFILE_KEY = "profile"
    const val PULL_PROFILE_RAW = ""
    const val PULL_PROFILE_128K = "128k"
    const val PULL_PROFILE_96K = "96k"
    const val TRANSCODE_SUFFIX = "-phone"

    /** The small copies a host is asked to be able to make, in the order a settings box lists them. */
    val PULL_PROFILES = listOf(PULL_PROFILE_128K, PULL_PROFILE_96K)

    /** The bitrate each profile names, as ffmpeg 8.0.1 takes it (`-b:a`), measured 2026-11-29. */
    val TRANSCODE_BITRATES = mapOf(PULL_PROFILE_128K to PULL_PROFILE_128K, PULL_PROFILE_96K to PULL_PROFILE_96K)

    /**
     * The profile this host will answer, out of whatever a client named. A missing key, an empty string,
     * a name that is not a profile and a name with spaces or capitals in it all answer the raw file -
     * the compatibility rule, the same one the desktop's `normalize_pull_profile` follows.
     */
    fun normalizePullProfile(requested: String?): String {
        val name = (requested ?: "").trim().lowercase()
        return if (name in PULL_PROFILES) name else PULL_PROFILE_RAW
    }

    /** The `-b:a` value [profile] names. The raw file has no bitrate, and asks for none. */
    fun transcodeBitrateFor(profile: String): String = TRANSCODE_BITRATES[normalizePullProfile(profile)] ?: ""

    /**
     * What the phone calls [filename] when it is holding the [profile] copy of it: `title.mp3` at 128k is
     * `title-128k-phone.mp3`. The raw file is called by its own name, because the raw file is the file.
     *
     * This is in the protocol layer and not in the window because both ends must name a small copy the
     * same way: the host names the bytes it sends with it, and the phone decides what it already has by
     * looking for it.
     */
    fun transcodedName(filename: String, profile: String): String {
        val wanted = normalizePullProfile(profile)
        if (wanted.isEmpty()) return filename.substringAfterLast('/')
        val slash = filename.lastIndexOf('/')
        val name = if (slash >= 0) filename.substring(slash + 1) else filename
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val suffix = if (dot > 0) name.substring(dot).lowercase() else ".mp3"
        return "$stem-$wanted$TRANSCODE_SUFFIX${suffix.ifEmpty { ".mp3" }}"
    }

    // -- what a host's small copies are made by, and how much of its folder it could read ----------
    //
    // Two facts a host learns off its own disk and a phone cannot work out for itself.
    //
    // The first is the revision of the conversion recipe. A phone's 96k copy of a recording and the 96k
    // copy of the same recording made a month later are the same name under the same folder, and both are
    // smaller than the host's own file; the checksum a phone is handed for a small copy belongs to the
    // copy, so it matches nothing in the index. The one way a phone can learn that the copies it holds were
    // made by an older recipe is for the host to say which recipe it runs, and `AUTH` is the frame both ends
    // read before a phone decides anything about a folder.
    //
    // The second is how many files a host could not read while it was listing that folder. A list with
    // recordings missing from it is not a folder that stopped offering them, and a mirror that deletes
    // against a short list deletes recordings its host still holds - then pulls them straight back next time.
    // Mirrors `protocol.py`'s `PHONE_COPY_REV*` and `INDEX_INCOMPLETE_KEY`.

    const val COPY_REV_KEY = "copy_rev"                  // on the OK answer to AUTH
    const val COPY_REV = 2                               // the conversion recipe this build runs
    const val LEGACY_COPY_REV = 1                        // every build before the cover was carried, and any host that names none
    const val INDEX_INCOMPLETE_KEY = "incomplete"        // on the OK answer to GET_INDEX

    /**
     * The conversion revision [message] names, or [LEGACY_COPY_REV] when it names none.
     *
     * A host built before this field existed made small copies with no picture in them, and that is exactly
     * what revision 1 means - so the absence of the field has one honest reading, and a phone that read it
     * as "up to date" would go on playing covers it never fetched from the file that carries them.
     */
    fun answeredCopyRev(message: JsonObject?): Int {
        val value = message?.get(COPY_REV_KEY)?.let(NumberRead::whole) ?: return LEGACY_COPY_REV
        return if (value > 0) value else LEGACY_COPY_REV
    }

    /** Does [message] name a conversion recipe newer than the one a phone's copies were made by? */
    fun copyRevOutdated(answeredRev: Int, pulledUnderRev: Int): Boolean = answeredRev > pulledUnderRev

    /** How many of its own files a host said it could not read while it was listing a chain's folder. */
    fun indexUnreadable(message: JsonObject?): Int {
        val value = message?.get(INDEX_INCOMPLETE_KEY)?.let(NumberRead::whole) ?: return 0
        return if (value > 0) value else 0
    }


}

