// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// What this phone pulled, and what the host looked like when it pulled it.
package mkd.ytmsd.phone

import dev.ytmsd.protocol.FrameRead
import dev.ytmsd.protocol.PhoneJson
import dev.ytmsd.protocol.Protocol
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import java.io.File

/**
 * What this phone remembers about one file it pulled.
 * [hostSha256] and [hostSize] are the host's own facts about a recording at the moment it was asked
 * for - what its `GET_INDEX` row said - and they are the half that answers "has the host's file
 * changed since I took this?".
 */
data class PulledRecord(
    val hostSha256: String,
    val hostSize: Long,
    val storedSize: Long,
    val quality: String,
    val copyRev: Int,
)

/**
 * One chain folder's record of what it pulled.
 * Read afresh at the top of a sync and written once at the end of it.
 */
class ChainLedger(private val records: MutableMap<String, PulledRecord>) {

    /** The record of the phone's own [name] for a host's file, or null when this build never pulled it. */
    fun entry(name: String): PulledRecord? = records[name]

    /** Remember [host] as pulled into the phone's [name], at [storedSize] bytes, in this shape and recipe. */
    fun record(name: String, host: HostFile, storedSize: Long, quality: String, copyRev: Int) {
        records[name] = PulledRecord(
            hostSha256 = host.sha256.lowercase(),
            hostSize = host.size,
            storedSize = storedSize,
            quality = Protocol.normalizePullProfile(quality),
            copyRev = copyRev,
        )
    }

    /** Stop remembering [name] - the file it was the record of is off the phone. */
    fun forget(name: String) {
        records.remove(name)
    }

    /** Drop every record of a name the host no longer offers, so the record cannot outlive its files. */
    fun prune(wanted: Set<String>) {
        records.keys.filterNot { it in wanted }.forEach { records.remove(it) }
    }

    /** How many recordings this folder has a record of. A check reads this; a sync never needs it. */
    fun size(): Int = records.size

    /** Put the record down beside the files it records. A record that cannot be written costs a re-pull. */
    fun write(folder: File) {
        val body = buildJsonObject {
            put(RECORDS_KEY, buildJsonArray {
                records.toSortedMap().forEach { (name, kept) ->
                    add(buildJsonObject {
                        put(NAME_KEY, JsonPrimitive(name))
                        put(HOST_SHA_KEY, JsonPrimitive(kept.hostSha256))
                        put(HOST_SIZE_KEY, JsonPrimitive(kept.hostSize))
                        put(STORED_SIZE_KEY, JsonPrimitive(kept.storedSize))
                        put(QUALITY_KEY, JsonPrimitive(kept.quality))
                        put(COPY_REV_KEY, JsonPrimitive(kept.copyRev))
                    })
                }
            })
        }
        // Written beside its folder and moved onto it, so a phone that dies mid-write leaves behind the
        // record the last finished sync trusted rather than half a list of names.
        val temporary = File(folder, FILE_NAME + ".tmp_sync")
        val target = File(folder, FILE_NAME)
        runCatching {
            folder.mkdirs()
            temporary.writeText(body.toString())
            if (target.exists()) target.delete()
            temporary.renameTo(target)
        }
    }

    companion object {
        /** The record's name. It begins with a dot and is not an audio suffix, so nothing else sees it. */
        const val FILE_NAME = ".ytmsd-sync.json"

        private const val RECORDS_KEY = "pulled"
        private const val NAME_KEY = "name"
        private const val HOST_SHA_KEY = "host_sha256"
        private const val HOST_SIZE_KEY = "host_size"
        private const val STORED_SIZE_KEY = "stored_size"
        private const val QUALITY_KEY = "quality"
        private const val COPY_REV_KEY = "copy_rev"

        /**
         * The record [folder] holds, or an empty one.
         * A record that cannot be read - a folder half-copied off a bad cable, a file written by a
         * build this phone has never seen - is read as no record at all.
         */
        fun read(folder: File): ChainLedger {
            val kept = mutableMapOf<String, PulledRecord>()
            val text = runCatching { File(folder, FILE_NAME).readText() }.getOrNull() ?: return ChainLedger(kept)
            val rows = runCatching { PhoneJson.parseToJsonElement(text) }
                .getOrNull()?.let { (it as? JsonObject)?.get(RECORDS_KEY) as? JsonArray } ?: return ChainLedger(kept)
            rows.mapNotNull { it as? JsonObject }.forEach { row ->
                val name = FrameRead.text(row, NAME_KEY)
                if (name.isEmpty()) return@forEach
                kept[name] = PulledRecord(
                    hostSha256 = FrameRead.text(row, HOST_SHA_KEY).lowercase(),
                    hostSize = FrameRead.long(row, HOST_SIZE_KEY, 0L),
                    storedSize = FrameRead.long(row, STORED_SIZE_KEY, 0L),
                    quality = Protocol.normalizePullProfile(FrameRead.text(row, QUALITY_KEY)),
                    copyRev = FrameRead.int(row, COPY_REV_KEY, Protocol.LEGACY_COPY_REV),
                )
            }
            return ChainLedger(kept)
        }
    }
}
