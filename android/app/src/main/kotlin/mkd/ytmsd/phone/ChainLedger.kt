// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// What this phone pulled, and what the host looked like when it pulled it.
//
// The desktop's client decides what it already has by asking its own disk: `SyncClientWorker.sync_chain`
// compares the size the host named, and then the checksum of the file it holds, against the row the host's
// `GET_INDEX` sent for that name. A phone cannot do that with the host's row alone. A chain keeping 96k
// copies holds a different file under the same name - smaller, converted, and hashed with a checksum the
// host only ever named in the `SENDING` answer and never in the index - so the phone's one test used to be
// "there is a file here with this name, and it is smaller than the host's". That test passes for the copy the
// host made three months ago, for a copy made before the host started carrying a recording's picture into its
// small copies, and for a copy of a recording the host has since re-normalized. It asks no question at all of
// a chain keeping the full file. So tracks the host stopped offering stayed on the phone beside their
// replacements, tracks the host had changed were never brought again, and the recordings a person could see
// missing from a tab stayed missing while the folder went on calling itself up to date.
//
// So the phone writes down what it pulled, in the folder beside the files it is a record of: the host's
// checksum and size for that recording at the moment it was asked for, the number of bytes that landed, the
// shape it was asked for in, and the revision of the conversion recipe the host was running. Every one of
// those is comparable against the next `GET_INDEX` without reading the phone's own audio, which matters on a
// phone: hashing a library of four hundred files on every timed sync is a phone spending its battery to prove
// a point the record already settled.
//
// The file lives in the chain's folder, and it is not music. `Transfer.audioFiles` does not list it, the
// player does not row it, and `ChainSync`'s deletion rule - which removes exactly the audio suffixes the
// desktop's client worker removes - leaves it alone. It travels with the folder for the reason folders
// travel: cross a chain off and its record goes with its files, leaving nothing behind to be mistaken for the
// record of a chain that still exists.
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
 *
 * [hostSha256] and [hostSize] are the host's own facts about a recording at the moment it was asked for -
 * what its `GET_INDEX` row said - and they are the half that answers "has the host's file changed since I
 * took this?". [storedSize] is the half that answers "is what is on this phone still what landed?". [quality]
 * and [copyRev] are the shape and the conversion recipe those bytes were made by, which are the two things a
 * small copy's own size cannot tell a phone apart.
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
 *
 * Read afresh at the top of a sync and written once at the end of it. A sync that dies half way through loses
 * its record of the files it brought in that cycle, and the next cycle pulls those few again - the right trade
 * against rewriting a folder's whole record after every file, which on a folder of four hundred recordings is
 * four hundred rewrites of the same growing list.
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
        // Written beside its folder and moved onto it, so a phone that dies mid-write leaves behind the record
        // the last finished sync trusted rather than half a list of names.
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
         *
         * A record that cannot be read - a folder half-copied off a bad cable, a file written by a build this
         * phone has never seen - is read as no record at all. That is the safe reading: the worst a phone does
         * with an empty record is ask its host for files it already holds, and the worst it can do with a
         * record it has misread is delete files it should have kept.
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
