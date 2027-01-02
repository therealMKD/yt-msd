// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The chains this phone follows, kept on the phone, with the two gates the desktop keeps over its
// client chains - a pause and a Wi-Fi binding - and the interval the phone syncs on.
package mkd.ytmsd.phone

import android.content.Context
import dev.ytmsd.protocol.Protocol
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One chain this phone follows.
 * [name] is this phone's name for the chain - what its card is titled, and what the person typed when
 * the chain was added.
 */
data class PhoneChain(
    val ip: String,
    val port: Int,
    val code: String,
    val name: String,
    val hostChainName: String = "",
    val quality: String = Protocol.PULL_PROFILE_RAW,
    /**
     * The shape the files in this chain's folder are in, as the last finished sync left them, and null
     * on a chain this build has never finished a sync on.
     * Kept apart from [quality] because the two are not the same fact: [quality] is what the chain
     * asks the host for, and this is what the phone is holding.
     */
    val storedQuality: String? = null,
    val pausedUntil: Long = 0L,
    val wifiSsid: String = "",
    val lastSynced: Long = 0L,
    val protocolVersion: Int? = null,
    val lastSeen: Long = 0L,
    /**
     * The wall-clock time a track from this chain last started playing on this phone, in millis, and
     * zero for a chain whose files the phone has never played.
     */
    val lastPlayedAt: Long = 0L,
) {
    /** The address, in the words a window prints. */
    val address: String get() = "$ip:$port"

    /** The one key a chain is known by. One code on two machines is two chains, so the address is in it. */
    val key: String get() = "$ip:$port:$code"

    /** The app's own folder for this chain's files - one folder per chain, as the desktop's is. */
    /** The folder this chain's files live in. */
    fun folderName(): String = name.ifEmpty { hostChainName.ifEmpty { code } }
        .replace(FolderNameChars, "_").ifEmpty { code }

    /** Is this chain's sync paused right now? -1 is forever, a future time is a timed pause. */
    fun isPausedAt(nowMillis: Long): Boolean = pausedUntil == ChainStore.PAUSED_FOREVER || pausedUntil > nowMillis

    /** The pause in the words a card shows, mirroring the desktop's "Paused until …" / "Paused Forever". */
    fun pauseWords(nowMillis: Long): String = when {
        pausedUntil == ChainStore.PAUSED_FOREVER -> "Paused forever"
        pausedUntil > nowMillis -> "Paused until " + ClockWords.time(pausedUntil)
        else -> ""
    }

    /** When this chain last finished a sync, in the words a card shows. Zero is "never". */
    fun lastSyncedWords(): String = if (lastSynced <= 0L) "never" else ClockWords.time(lastSynced)

    /** The copy this phone keeps, in the words a card shows. */
    fun qualityWords(): String = ChainSync.qualityWords(quality)

    /** The host's protocol, in the words a card shows. */
    fun protocolWords(): String = when {
        protocolVersion == null -> "Sync host: " + ip
        protocolVersion == Protocol.VERSION -> "Host protocol: " + protocolVersion
        protocolVersion < Protocol.VERSION ->
            "Host protocol: $protocolVersion - older than this phone's " + Protocol.VERSION
        else -> "Host protocol: $protocolVersion - newer than this phone's " + Protocol.VERSION
    }

    private companion object {
        /**
         * The characters a chain's folder name is built from: letters and numbers of any script, the
         * dot, the space and the dash a person types in a name.
         * Letters, and not `A-Za-z`.
         */
        val FolderNameChars = Regex("[^\\p{L}\\p{N}._ -]")
    }
}

/** The words the desktop's cards use for the same facts, in the shape a phone can print. */
object ClockWords {
    /** A wall-clock time, short enough for a card. The desktop's `Last Synced` line is the same idea. */
    fun time(millis: Long): String =
        java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("MMM d yyyy h:mm a"))
}


/**
 * The two gates a timed sync passes through, in the desktop's order.
 * `GUI Source Code/yt-msd-gui.pyw`'s `_chain_can_sync_now` reads a paused chain and a chain bound to
 * another network, and skips it;
 */
object SyncGate {

    /** Can this chain's timed sync run right now, and if not, what to say about it on its card. */
    fun reasonToSkip(chain: PhoneChain, nowMillis: Long, currentSsid: String): String? = when {
        chain.isPausedAt(nowMillis) -> chain.pauseWords(nowMillis)
        chain.wifiSsid.isNotEmpty() && !ssidMatches(chain.wifiSsid, currentSsid) ->
            if (currentSsid.isBlank())
                "Wi-Fi: " + chain.wifiSsid + " - the phone cannot read this network's name"
            else
                "Wi-Fi: " + chain.wifiSsid + " - the phone is on " + currentSsid
        else -> null
    }

    /** The desktop compares bindings case-insensitively; a phone reads its SSID from a phone, so same. */
    fun ssidMatches(bound: String, current: String): Boolean =
        bound.isNotBlank() && bound.trim().equals(current.trim(), ignoreCase = true)
}

/** The phone's own list of chains. */
class ChainStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val legacy = context.getSharedPreferences(LEGACY_PREFERENCES, Context.MODE_PRIVATE)

    /** Every chain this phone follows, the newest one first. */
    fun all(): List<PhoneChain> = read()

    /**
     * Write a chain down.
     * The newest goes first, and a chain already written down is updated in place rather than
     * duplicated - a phone that syncs with the same PC forty times a day is a phone with a chain list
     * nobody can read - and the list is kept short for the same reason.
     */
    fun save(chain: PhoneChain): List<PhoneChain> {
        val records = read().toMutableList()
        records.removeAll { it.key == chain.key }
        records.add(0, chain)
        write(records.take(MAX_CHAINS))
        return read()
    }

    /**
     * Cross a chain off.
     * The record goes, and the phone is left with no reason to ask that host again. The files it
     * pulled are not this function's business - they are the view model's, and they go with the chain
     * (see `SyncViewModel.deleteChain` and `PhoneSync.deleteChainFiles`).
     */
    fun remove(key: String): List<PhoneChain> {
        val records = read().filterNot { it.key == key }
        write(records)
        return records
    }

    /** The chain a card is about, read back from the store - the store is the truth, not the card. */
    fun find(key: String): PhoneChain? = read().firstOrNull { it.key == key }

    /** How often the phone asks its chains to sync, in minutes. Zero is "only when pressed". */
    fun intervalMinutes(): Int = prefs.getInt(KEY_INTERVAL, ChainSettings.DEFAULT_INTERVAL_MINUTES)

    fun setIntervalMinutes(minutes: Int): Int {
        val bounded = minutes.coerceIn(ChainSettings.MIN_INTERVAL_MINUTES, ChainSettings.MAX_INTERVAL_MINUTES)
        prefs.edit().putInt(KEY_INTERVAL, bounded).apply()
        return bounded
    }

    /**
     * Whether this phone shows the numbers behind its own words.
     * Read rather than remembered, like the interval: a person who set it on a phone that then died in
     * a pocket gets the same app back, and a phone that has never been asked has never shown them.
     */
    fun developerMode(): Boolean =
        prefs.getBoolean(KEY_DEVELOPER_MODE, ChainSettings.DEFAULT_DEVELOPER_MODE)

    /** Written down before it is announced, for the same reason the interval is. */
    fun setDeveloperMode(on: Boolean): Boolean {
        prefs.edit().putBoolean(KEY_DEVELOPER_MODE, on).apply()
        return on
    }

    /**
     * Whether "stop after current" was left on "always" the last time this phone ran.
     * The one state of the square that outlives a session: "once" is spent on the track it was set on
     * and has no current track to be spent on at startup, and "off" is the state a phone never asked
     * is in.
     */
    fun stopAfterAlways(): Boolean = prefs.getBoolean(KEY_STOP_AFTER_ALWAYS, false)

    fun setStopAfterAlways(on: Boolean): Boolean {
        prefs.edit().putBoolean(KEY_STOP_AFTER_ALWAYS, on).apply()
        return on
    }

    /** Whether shuffle is allowed to pick a file out of any chain tab, or only out of the tab it is on. */
    fun shuffleAcrossTabs(): Boolean =
        prefs.getBoolean(KEY_SHUFFLE_ACROSS_TABS, ChainSettings.DEFAULT_SHUFFLE_ACROSS_TABS)

    fun setShuffleAcrossTabs(on: Boolean): Boolean {
        prefs.edit().putBoolean(KEY_SHUFFLE_ACROSS_TABS, on).apply()
        return on
    }

    /**
     * Whether this phone shows the phone's own play bar for this app while the app is not its screen.
     * On is the answer of a phone that has been asked, because a bar in the shade is the app putting
     * itself where the phone keeps its sounds, and a phone that has never been asked has never been
     * told it may.
     */
    fun playbackNotification(): Boolean =
        prefs.getBoolean(KEY_PLAYBACK_NOTIFICATION, ChainSettings.DEFAULT_PLAYBACK_NOTIFICATION)

    fun setPlaybackNotification(on: Boolean): Boolean {
        prefs.edit().putBoolean(KEY_PLAYBACK_NOTIFICATION, on).apply()
        return on
    }

    /**
     * Whether this phone keeps the album covers it fetched.
     * On is the answer of a phone that has never been asked, because a cover the phone has fetched for
     * a track it has played is a cover the phone should have for that track the next time - in a car,
     * in a basement, on a plane, with no signal to fetch it with.
     */
    fun albumArtCache(): Boolean =
        prefs.getBoolean(KEY_ALBUM_ART_CACHE, ChainSettings.DEFAULT_ALBUM_ART_CACHE)

    fun setAlbumArtCache(on: Boolean): Boolean {
        prefs.edit().putBoolean(KEY_ALBUM_ART_CACHE, on).apply()
        return on
    }

    /**
     * Whether this car's arrival may start this phone playing.
     * Off is the answer of a phone that has never been asked, for the reason the play bar's switch is
     * the other way round: the bar is where a person looks for the Next of music they are already
     * hearing, and this is a phone making a sound nobody pressed.
     */
    fun carAutoPlay(): Boolean = prefs.getBoolean(KEY_CAR_AUTO_PLAY, ChainSettings.DEFAULT_CAR_AUTO_PLAY)

    fun setCarAutoPlay(on: Boolean): Boolean {
        prefs.edit().putBoolean(KEY_CAR_AUTO_PLAY, on).apply()
        return on
    }

    /**
     * Which of this phone's devices the person says is its car, as the device's address, and "" for a
     * phone that has not been asked to pick.
     */
    fun carDevice(): String = prefs.getString(KEY_CAR_DEVICE, CarAutoPlay.ANY_CAR).orEmpty()

    /** The picked device's name, as it was when it was picked. "" with no device picked. */
    fun carDeviceName(): String = prefs.getString(KEY_CAR_DEVICE_NAME, "").orEmpty()

    /** Write the picked car - address and name together. An empty [address] puts the picking back to any car. */
    fun setCarDevice(address: String, name: String): String {
        prefs.edit()
            .putString(KEY_CAR_DEVICE, address)
            .putString(KEY_CAR_DEVICE_NAME, if (address.isEmpty()) "" else name)
            .apply()
        return address
    }

    /** The order the person dragged the player's tabs into, as the tab keys in that order. */
    fun tabOrder(): List<String> {
        val text = prefs.getString(KEY_TAB_ORDER, null)
        if (text.isNullOrEmpty()) return emptyList()
        val parsed = try {
            Json.parseToJsonElement(text)
        } catch (_: Exception) {
            return emptyList()
        }
        val entries = parsed as? JsonArray ?: return emptyList()
        return entries.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
    }

    fun setTabOrder(keys: List<String>): List<String> {
        val array = JsonArray(keys.map { JsonPrimitive(it) })
        prefs.edit().putString(KEY_TAB_ORDER, array.toString()).apply()
        return keys
    }

    /**
     * The chain tabs the person pinned with a long press, in the order they pinned them.
     * The player's tabs are ordered by recency; a pinned tab is a tab the person locked so recency
     * does not move it, and the pinned tabs sit at the front of the strip in the order they were
     * pinned.
     */
    fun pinnedTabs(): List<String> {
        val text = prefs.getString(KEY_PINNED_TABS, null)
        if (text.isNullOrEmpty()) return emptyList()
        val parsed = try {
            Json.parseToJsonElement(text)
        } catch (_: Exception) {
            return emptyList()
        }
        val entries = parsed as? JsonArray ?: return emptyList()
        return entries.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
    }

    /** Write the pinned tabs down, in the order they are pinned. See [pinnedTabs]. */
    fun setPinnedTabs(keys: List<String>): List<String> {
        val array = JsonArray(keys.map { JsonPrimitive(it) })
        prefs.edit().putString(KEY_PINNED_TABS, array.toString()).apply()
        return keys
    }

    /**
     * Note that a chain's file just started playing, so the tabs can be ordered by how recently each
     * chain was played.
     * The record is updated in place and the list's order left as it is; the tab strip reads the
     * recency off the records, not off the order they are written in.
     */
    fun markPlayed(key: String, atMillis: Long): List<PhoneChain> {
        val records = read().map { if (it.key == key) it.copy(lastPlayedAt = atMillis) else it }
        write(records)
        return records
    }

    /** Forget every chain. */
    fun clear() {
        prefs.edit().remove(KEY_CHAINS).apply()
    }

    // -- the store ------------------------------------------------------------------------

    private fun read(): List<PhoneChain> {
        val text = prefs.getString(KEY_CHAINS, null)
        if (text.isNullOrEmpty()) return legacyRecords()
        val parsed = try {
            Json.parseToJsonElement(text)
        } catch (_: Exception) {
            return emptyList()
        }
        val entries = parsed as? JsonArray ?: return emptyList()
        return entries.mapNotNull { record(it as? JsonObject) }
    }

    /** The chains a build before this one wrote down, read as chains. */
    private fun legacyRecords(): List<PhoneChain> {
        val text = legacy.getString(LEGACY_KEY, null)
        if (text.isNullOrEmpty()) return emptyList()
        val parsed = try {
            Json.parseToJsonElement(text)
        } catch (_: Exception) {
            return emptyList()
        }
        val entries = parsed as? JsonArray ?: return emptyList()
        val moved = entries.mapNotNull { entry ->
            record(entry as? JsonObject)?.let { it.copy(name = it.hostChainName) }
        }
        if (moved.isNotEmpty()) write(moved)
        return moved
    }

    private fun record(entry: JsonObject?): PhoneChain? {
        val record = entry ?: return null
        val ip = text(record[KEY_IP]) ?: return null
        val port = number(record[KEY_PORT]) ?: return null
        return PhoneChain(
            ip = ip,
            port = port.toInt(),
            code = text(record[KEY_CODE]).orEmpty(),
            name = text(record[KEY_NAME]).orEmpty(),
            hostChainName = text(record[KEY_HOST_CHAIN]).orEmpty(),
            quality = Protocol.normalizePullProfile(text(record[KEY_QUALITY])),
            storedQuality = text(record[KEY_STORED_QUALITY])?.let { Protocol.normalizePullProfile(it) },
            pausedUntil = number(record[KEY_PAUSED]) ?: 0L,
            wifiSsid = text(record[KEY_WIFI]).orEmpty(),
            lastSynced = number(record[KEY_LAST_SYNCED]) ?: 0L,
            protocolVersion = number(record[KEY_VERSION])?.toInt(),
            lastSeen = number(record[KEY_SEEN]) ?: 0L,
            lastPlayedAt = number(record[KEY_LAST_PLAYED]) ?: 0L,
        )
    }

    private fun write(chains: List<PhoneChain>) {
        val array = JsonArray(chains.map { chain ->
            JsonObject(
                mapOf<String, JsonElement>(
                    KEY_IP to JsonPrimitive(chain.ip),
                    KEY_PORT to JsonPrimitive(chain.port),
                    KEY_CODE to JsonPrimitive(chain.code),
                    KEY_NAME to JsonPrimitive(chain.name),
                    KEY_HOST_CHAIN to JsonPrimitive(chain.hostChainName),
                    KEY_QUALITY to JsonPrimitive(chain.quality),
                    KEY_STORED_QUALITY to (chain.storedQuality?.let { JsonPrimitive(it) } ?: JsonNull),
                    KEY_PAUSED to JsonPrimitive(chain.pausedUntil),
                    KEY_WIFI to JsonPrimitive(chain.wifiSsid),
                    KEY_LAST_SYNCED to JsonPrimitive(chain.lastSynced),
                    KEY_VERSION to (chain.protocolVersion?.let { JsonPrimitive(it) } ?: JsonNull),
                    KEY_SEEN to JsonPrimitive(chain.lastSeen),
                    KEY_LAST_PLAYED to JsonPrimitive(chain.lastPlayedAt),
                ),
            )
        })
        prefs.edit().putString(KEY_CHAINS, array.toString()).apply()
    }

    private fun text(element: JsonElement?): String? =
        (element as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun number(element: JsonElement?): Long? =
        (element as? JsonPrimitive)?.let { it.content.trim().toLongOrNull() }

    companion object {
        /** The preferences file. Named for the app, so a reset of the app's settings is a reset of this. */
        const val PREFERENCES = "ytmsd-chains"

        /** The preferences file the build before chains used. Read, and never written to. */
        const val LEGACY_PREFERENCES = "ytmsd-hosts"

        const val KEY_CHAINS = "chains"
        const val LEGACY_KEY = "hosts"
        const val KEY_INTERVAL = "auto_sync_interval_mins"

        /**
         * Developer mode, in the same file the chains are in.
         * It is a word about how this phone says things and not a field of a chain: one answer per
         * phone, and every chain's card, row and sync line follow it.
         */
        const val KEY_DEVELOPER_MODE = "developer_mode"

        /** "Stop after current" left on "always" - the square's one state that outlives a session. */
        const val KEY_STOP_AFTER_ALWAYS = "stop_after_always"

        /** Shuffle picking out of every chain tab, or only out of the tab it is standing on. */
        const val KEY_SHUFFLE_ACROSS_TABS = "shuffle_across_tabs"

        /** The phone's own play bar for this app, shown while the app is not the phone's screen. */
        const val KEY_PLAYBACK_NOTIFICATION = "playback_notification"

        /**
         * Whether this phone keeps the album covers it has fetched.
         * One answer per phone, kept with the rest of the phone's answers, read rather than
         * remembered.
         */
        const val KEY_ALBUM_ART_CACHE = "album_art_cache"

        /**
         * Whether a car's arrival may start this phone playing.
         * One answer per phone, read when the car arrives rather than remembered, and off for a phone
         * that has never been asked.
         */
        const val KEY_CAR_AUTO_PLAY = "car_auto_play"

        /** The picked car, as its address - the only fact the app matches a connection against. */
        const val KEY_CAR_DEVICE = "car_device"

        /** The picked car's name, for the Settings page's line and nothing else. */
        const val KEY_CAR_DEVICE_NAME = "car_device_name"

        /** The player's tab order, as the tab keys in the order the person dragged them into. */
        const val KEY_TAB_ORDER = "tab_order"

        /** The player's tab keys the person pinned with a long press, in the order they pinned them. */
        const val KEY_PINNED_TABS = "pinned_tabs"

        /** The wall-clock time a chain's file last played on this phone, in millis. */
        const val KEY_LAST_PLAYED = "lastPlayedAt"

        const val KEY_IP = "ip"
        const val KEY_PORT = "port"
        const val KEY_CODE = "code"
        const val KEY_NAME = "name"
        const val KEY_HOST_CHAIN = "hostChain"
        const val KEY_QUALITY = "quality"
        const val KEY_STORED_QUALITY = "storedQuality"
        const val KEY_PAUSED = "pausedUntil"
        const val KEY_WIFI = "wifiSsid"
        const val KEY_LAST_SYNCED = "lastSynced"
        const val KEY_VERSION = "version"
        const val KEY_SEEN = "seen"

        /** How many chains a phone follows. Ten is more than a person has PCs. */
        const val MAX_CHAINS = 10

        /** What `PhoneChain.pausedUntil` holds when a chain is paused until the person says otherwise. */
        const val PAUSED_FOREVER = -1L
    }
}

/** The phone's own settings, in the one place the Settings page writes. */
object ChainSettings {
    const val DEFAULT_INTERVAL_MINUTES = 30
    const val MIN_INTERVAL_MINUTES = 0
    const val MAX_INTERVAL_MINUTES = 1440

    /** The state a phone that has never been asked for developer mode is in. */
    const val DEFAULT_DEVELOPER_MODE = false

    /**
     * The state a phone that has never been asked about shuffling across tabs is in - off, so a shuffle
     * stays in the chain tab the person is on until they say otherwise.
     */
    const val DEFAULT_SHUFFLE_ACROSS_TABS = false

    /**
     * The state a phone that has never been asked about the phone's own play bar is in - on, so a phone
     * that is playing has the phone's own controls where the phone keeps them.
     */
    const val DEFAULT_PLAYBACK_NOTIFICATION = true

    /**
     * The state a phone that has never been asked about keeping covers is in - on, because a cover
     * fetched for a track this phone has played is a cover this phone should have next time, and a phone
     * that has never been told covers are not worth keeping has never been told that.
     */
    const val DEFAULT_ALBUM_ART_CACHE = true

    /**
     * The state a phone that has never been asked about a car starting its playing is in - off.
     * The opposite of the play bar's default, and deliberately: the bar is the phone's own controls
     * for music a person is already hearing, and this is the app making a sound nobody pressed.
     */
    const val DEFAULT_CAR_AUTO_PLAY = false

    /** The interval in the words the Settings page and the status line use. */
    fun words(minutes: Int): String =
        if (minutes <= 0) "only when pressed" else "every $minutes minute(s)"

    /** Developer mode in the words the Settings page and the status line use. */
    fun developerWords(on: Boolean): String = if (on) "On" else "Off"

    /** Shuffle across tabs in the words the Settings page and the status line use. */
    fun shuffleAcrossWords(on: Boolean): String = if (on) "on" else "off"

    /** The phone's play bar in the words the Settings page and the status line use. */
    fun playbackWords(on: Boolean): String = if (on) "shown" else "hidden"

    /** The kept covers in the words the Settings page and the status line use. */
    fun albumArtWords(on: Boolean): String = if (on) "kept" else "not kept"

    /**
     * Whether a car may start this phone playing, in the words the Settings page's summary line uses.
     * The line says it as "Car play on" / "Car play off", the same shape as "Shuffle across tabs on":
     * the sentence names the setting, and this answers it.
     */
    fun carPlayWords(on: Boolean): String = if (on) "on" else "off"

    /**
     * What the chains have put on this phone, as one total, in the words the Settings page writes.
     * [files] and [bytes] are the sum of every chain's own folder, measured off the phone's disk by
     * the view model (see [SyncViewModel.measureDataOnPhone]) - the files this phone is holding, and
     * the bytes they cost it.
     */
    fun dataWords(files: Int, bytes: Long): String =
        if (files == 0) "No music on this phone yet."
        else "Music on this phone: $files file(s), " + FileSize.words(bytes) + "."
}
