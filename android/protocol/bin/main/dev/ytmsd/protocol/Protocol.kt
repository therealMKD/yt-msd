// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.protocol).
//
// The words both ends of a sync chain speak - the Kotlin copy of `GUI Source
// Code/yt_msd/sync/protocol.py`.
package dev.ytmsd.protocol

import kotlinx.serialization.json.JsonObject

/** The version, the commands, the statuses, and the timeouts, as a phone needs them. */
object Protocol {

    // One number, said at the door, and no negotiation: a client that names no version is an old
    // (3.0-to-3.5) client and must keep working, and a host that names no version in its answer is one
    // of those hosts.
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

    /** What a host that closed the connection without answering is called. */
    const val NO_ANSWER_WORDS = "the host closed the connection without answering"

    // -- the UDP discovery frames, which carry a "type" and not a "cmd" ------------------------

    const val TYPE_BEACON = "BEACON"
    const val TYPE_PROBE = "PROBE"
    const val TYPE_PROBE_ALL = "PROBE_ALL"
    const val TYPE_PROBE_REPLY = "PROBE_REPLY"
    const val TYPE_CHAIN_UPDATED = "CHAIN_UPDATED"
    const val TYPE_CHAIN_SYNC_REQUEST = "CHAIN_SYNC_REQUEST"

    /** "A phone is pointing its camera at this network - show the codes." */
    const val TYPE_QR_REQUEST = "QR_REQUEST"

    /** "How many chains I am about to put on my screen, or none." */
    const val TYPE_QR_REPLY = "QR_REPLY"

    val discoveryTypes: Set<String> = setOf(
        TYPE_BEACON, TYPE_PROBE, TYPE_PROBE_ALL, TYPE_PROBE_REPLY, TYPE_CHAIN_UPDATED,
        TYPE_CHAIN_SYNC_REQUEST, TYPE_QR_REQUEST, TYPE_QR_REPLY,
    )

    // -- the code a phone's camera is pointed at -------------------------------------------------

    /**
     * What a phone is asked to read instead of a four-digit code typed on a glass keyboard. A camera does
     * not know what it was pointed at, and a machine holding a QR code is a machine holding a URL, a wifi
     * key, or somebody's business card far more often than it is a machine holding a sync chain - so the
     * first thing read is a word that says which.
     */
    const val QR_PAYLOAD_PREFIX = "ytmsd-chains:"

    /** The shape of what follows the prefix. A code whose version this build does not know is refused. */
    const val QR_PAYLOAD_VERSION = 1

    /** The prefix and the version together, as they appear at the front of every code the host draws. */
    const val QR_PAYLOAD_HEAD = "ytmsd-chains:1:"

    // Inside the payload. Short keys, because a code is read off a screen by a phone standing at arm's
    // length, and every character drawn is a module a camera has to resolve.
    const val QR_HOST_IP_KEY = "ip"           // the address to open a socket on
    const val QR_HOST_PORT_KEY = "port"       // the port this machine's host answered on, which is not always 63350
    const val QR_HOST_NAME_KEY = "host"       // what to call this machine to a person holding a phone
    const val QR_CHAINS_KEY = "chains"        // the chains this code offers
    const val QR_CHAIN_CODE_KEY = "code"      // the four digits a chain is opened with
    const val QR_CHAIN_NAME_KEY = "name"      // the host's own name for it, which a phone may overrule

    /** On a `QR_REPLY`: how many chains the machine that answered is about to put on its screen. */
    const val QR_CHAIN_COUNT_KEY = "chain_count"

    /**
     * How long a phone keeps asking its network to show its codes, and how often it asks again.
     * The ask repeats because a desktop that had been minimized to the taskbar's icon answers the second
     * ask and not the first: the first is what wakes it, and it answers from a window that only just stood up.
     */
    const val QR_DISCOVERY_REQUEST_TIMEOUT_MS = 6_000L

    const val QR_DISCOVERY_REPEAT_MS = 1_200L

    /** The address that reaches every machine on the network this machine is standing on. */
    const val BROADCAST_ALL = "255.255.255.255"

    // -- shapes both ends rely on --------------------------------------------------------------

    val indexEntryKeys: List<String> = listOf("name", "size", "mtime", "sha256", "artist", "title")

    val pushIndexEntryKeys: List<String> = listOf("name", "size", "mtime", "sha256")

    // -- the numbers a connection is run with --------------------------------------------------

    const val SYNC_PORT_START = 63350
    const val SYNC_PORT_END = 63370
    const val UDP_BEACON_PORT = 63350

    const val CONNECT_TIMEOUT_MS = 3_000
    const val SOCKET_TIMEOUT_MS = 12_000
    const val INDEX_TIMEOUT_MS = 25_000

    /**
     * How long a phone waits for the answer to a `PULL_FILE` that asked for a small copy.
     * A host that makes a small copy makes it before it answers, because the `SENDING` frame promises
     * a size and a checksum and both belong to the finished file.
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
     * The version the machine on the other end says it speaks.
     * A missing key, a boolean, text that is not a number and a number that is not a version all
     * answer [VERSION]: naming no version is not announcing no protocol, it is announcing that the
     * machine is old, and old is the case that has to keep working.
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
     * The version a host named in its answer, or null when it named none - which says a 3.0-to-3.5
     * host, worth knowing before sending that host a command only newer hosts answer.
     * Reading the absence of a fact as the fact itself is not what this does.
     */
    fun answeredProtocolVersion(message: JsonObject?): Int? {
        val raw = message?.get(VERSION_KEY) ?: return null
        val value = NumberRead.whole(raw) ?: return null
        return if (value > 0) value else null
    }

    /** Is this string shaped like a sync code? Four digits, as text, never as a number. */
    fun isSyncCode(text: String): Boolean = text.length == SYNC_CODE_LENGTH && text.all { it.isDigit() }
    // -- the shape a file is sent in ---------------------------------------------------------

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
     * The profile this host will answer, out of whatever a client named.
     * A missing key, an empty string, a name that is not a profile and a name with spaces or capitals
     * in it all answer the raw file - the compatibility rule, the same one the desktop's
     * `normalize_pull_profile` follows.
     */
    fun normalizePullProfile(requested: String?): String {
        val name = (requested ?: "").trim().lowercase()
        return if (name in PULL_PROFILES) name else PULL_PROFILE_RAW
    }

    /** The `-b:a` value [profile] names. The raw file has no bitrate, and asks for none. */
    fun transcodeBitrateFor(profile: String): String = TRANSCODE_BITRATES[normalizePullProfile(profile)] ?: ""

    /**
     * What the phone calls [filename] when it is holding the [profile] copy of it: `title.mp3` at 128k
     * is `title-128k-phone.mp3`.
     * The raw file is called by its own name, because the raw file is the file.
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

    const val COPY_REV_KEY = "copy_rev"                  // on the OK answer to AUTH
    const val COPY_REV = 2                               // the conversion recipe this build runs
    const val LEGACY_COPY_REV = 1                        // every build before the cover was carried, and any host that names none
    const val INDEX_INCOMPLETE_KEY = "incomplete"        // on the OK answer to GET_INDEX

    /** The conversion revision [message] names, or [LEGACY_COPY_REV] when it names none. */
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
