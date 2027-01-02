// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The phone's chain sync: read the host's list, pull what is not on the phone, delete what the host
// stopped offering.
package mkd.ytmsd.phone

import dev.ytmsd.protocol.Protocol
import dev.ytmsd.protocol.Transfer
import dev.ytmsd.protocol.WireClient
import java.io.File

/** One row of a host's file list, as its `GET_INDEX` answer named it. */
data class HostFile(val name: String, val size: Long, val sha256: String)

/**
 * What a sync is about to do, worked out before any of it happens.
 * [rename] is the migration of the build that named a small copy `title-128k-phone.mp3`: each entry is
 * a file on the phone and the plain name its bytes are moving to.
 */
data class SyncPlan(
    val pull: List<HostFile>,
    val keep: List<File>,
    val delete: List<File>,
    val rename: List<Pair<File, String>> = emptyList(),
)

/** What a sync did. */
data class SyncOutcome(
    val ok: Boolean,
    val pulled: Int,
    val deleted: Int,
    val kept: Int,
    val failed: List<String> = emptyList(),
    /**
     * Whether any of it failed because this connection stopped being a connection.
     * The phone can do nothing about a host that said no, and one thing about a socket that stopped:
     * ask again.
     */
    val wireFault: Boolean = false,
    val words: String = "",
    /**
     * The files that came as full copies when the chain asked for a small copy.
     * Not kept.
     */
    val fullCopies: List<String> = emptyList(),

    /**
     * Did this sync stop itself, because a chain that keeps small copies was answered with the full
     * file?
     */
    val stoppedForShape: Boolean = false,

    /**
     * The shape the chain's folder is in when the sync ends, which the phone writes on its chain
     * record.
     * The names no longer say the shape - a full copy and a 96k copy of the same recording are both
     * `title.mp3` - so the shape the folder holds is a fact the phone has to remember.
     */
    val storedQuality: String = Protocol.PULL_PROFILE_RAW,
) {
    /** Did this chain's folder end the sync exactly as its host's list reads? */
    val fullyInSync: Boolean get() = ok && failed.isEmpty() && fullCopies.isEmpty() && pulled == 0 && deleted == 0
}



/**
 * The mirror sync of one chain's folder.
 * [quality] is the shape the chain keeps - the raw file, or a small copy of it - and it goes on the
 * `PULL_FILE` request.
 */
class ChainSync(
    private val folder: File,
    val quality: String = Protocol.PULL_PROFILE_RAW,
    val storedQuality: String? = null,
    /** Can the host on the other end of this connection be asked for a small copy at all? */
    private val hostSpeaksShapes: Boolean = true,

    /**
     * The conversion recipe the host says it runs, from `copy_rev` on its answer to `AUTH`.
     * A phone's 96k copy of a recording carries no mark of the recipe that made it, and the next
     * recipe's output is the same name in the same folder.
     */
    private val hostCopyRev: Int = Protocol.LEGACY_COPY_REV,

    /**
     * Did the host say it could not read part of this chain's folder while it was listing it? A short
     * list is not a host that stopped offering the missing tracks, and the deletions below are driven by
     * exactly one question - which names the host no longer offers.
     */
    private val hostIndexIsShort: Boolean = false,
) {

    /**
     * What this folder has to change to read as the host's list, kept as [quality] keeps it.
     * A file the host offers that is not here at [storedQuality] is pulled - under the host's own
     * name, which is the name it is looked for under next time.
     */
    fun plan(host: List<HostFile>): SyncPlan = plan(host, ChainLedger.read(folder))

    /** The same plan, read against a record the caller is holding. */
    private fun plan(host: List<HostFile>, ledger: ChainLedger): SyncPlan {
        // The music in the folder. The folder also holds this chain's own record of what it pulled, and
        // that is not a recording: it is read and written here, and nothing that rows, counts or
        // deletes files ever sees it, because none of them looks past an audio suffix.
        val present = Transfer.audioFiles(folder)
        if (host.isEmpty()) return SyncPlan(emptyList(), present, emptyList())
        val byName = present.associateBy { it.name }
        // A folder holding the first and not the second is a folder this build migrates, bytes and all.
        val filedBefore = host.associateBy(
            { phoneName(Protocol.transcodedName(it.name, quality)) },
            { phoneName(it.name) },
        )
        val wantedNames = host.map { phoneName(it.name) }.toSet()
        // The host's row for each of the phone's names. A host lists its own folder by name and its
        // names are unique, so this is one-to-one - and the row, which is a name's size and checksum,
        // is what every comparison below is made against.
        val rowsByName = host.associateBy { phoneName(it.name) }
        val rename = present.filter { it.name in filedBefore && filedBefore.getValue(it.name) !in byName }
        val renaming = rename.map { it.name }.toSet()
        val reshaped = storedQuality != null &&
            Protocol.normalizePullProfile(storedQuality) != Protocol.normalizePullProfile(quality)
        fun heldByThePhone(plain: String): File? =
            byName[plain] ?: rename.firstOrNull { filedBefore.getValue(it.name) == plain }

        // Is the file this phone holds for the host's [row] the bytes that row describes, now?
        fun holdsTheBytes(row: HostFile): Boolean {
            val plain = phoneName(row.name)
            val kept = heldByThePhone(plain) ?: return false
            val record = ledger.entry(plain)
            if (record == null) {
                // Pulled by a build that kept no record, or put here by hand.
                if (quality.isEmpty()) {
                    // A full copy is the host's file, so the host's own checksum answers the question.
                    // It is the one comparison here that reads the phone's own audio, it is paid once
                    // per file ever, and it is what keeps a chain that has always kept full copies from
                    // re-pulling its whole library the first time this build looks at it.
                    val identical = row.sha256.isNotEmpty() && kept.length() == row.size &&
                        runCatching { Transfer.sha256Hex(kept) == row.sha256.lowercase() }.getOrDefault(false)
                    if (identical) ledger.record(plain, row, kept.length(), quality, hostCopyRev)
                    return identical
                }
                // A small copy cannot be compared with the host's file at all - it is a different file
                // - so the recipe stands in for the checksum. A host running no newer recipe than the
                // copy in hand is answered by what it makes; a host naming a newer recipe is not
                // answered by anything this phone holds.
                if (hostCopyRev <= Protocol.LEGACY_COPY_REV) return kept.length() < row.size
                return false
            }
            if (Protocol.normalizePullProfile(record.quality) != Protocol.normalizePullProfile(quality)) return false
            if (quality.isNotEmpty() && Protocol.copyRevOutdated(hostCopyRev, record.copyRev)) return false
            return record.storedSize == kept.length() &&
                (row.sha256.isEmpty() || record.hostSha256 == row.sha256.lowercase()) &&
                (row.size <= 0L || record.hostSize == row.size)
        }

        val pull = host.filter { row ->
            if (reshaped) return@filter true
            !holdsTheBytes(rowsByName.getValue(phoneName(row.name)))
        }
        val keep = if (reshaped) emptyList() else present.filter {
            (it.name in wantedNames && it.name !in renaming &&
                holdsTheBytes(rowsByName.getValue(it.name))) || it.name in renaming
        }
        val delete = present.filter {
            it.name !in wantedNames && it.name !in renaming && it.extension.lowercase() in AUDIO_SUFFIXES
        }
        return SyncPlan(pull, keep, delete, rename.map { Pair(it, filedBefore.getValue(it.name)) })
    }

    /**
     * Run the sync over a connection that has already been authenticated.
     * The plan is made from the host's list before a file is moved, the renames go first, the pulls go
     * next, and the deletions go last.
     */
    fun run(
        wire: WireClient,
        host: List<HostFile>,
        progress: (String) -> Unit = {},
        onLanded: (HostFile) -> Unit = {},
    ): SyncOutcome {
        if (quality.isNotEmpty() && !hostSpeaksShapes) {
            // The chain keeps small copies and the host cannot be asked for one - a fact the phone
            // learned from the host's own answer to `AUTH`, before it asked anything.
            return SyncOutcome(
                ok = false, pulled = 0, deleted = 0, kept = 0,
                words = noSmallCopyHostWords(quality),
            )
        }
        // What this folder has pulled, read once here and written once at the end of the cycle - see
        // [ChainLedger] for why it is not rewritten after every file.
        val ledger = ChainLedger.read(folder)
        val hostByPlain = host.associateBy { phoneName(it.name) }
        val plan = plan(host, ledger)
        folder.mkdirs()
        plan.rename.forEach { (file, plain) ->
            progress("Naming " + file.name + " as " + plain)
            val moved = File(folder, plain)
            if (moved.isFile) moved.delete()
            file.renameTo(moved)
            // The bytes never changed hands, so the host's row for this recording is still the row the
            // copy was pulled under. That is worth writing down: a migration is a rename, and a renamed
            // file with no record of its own would otherwise be asked for again over the radio.
            hostByPlain[plain]?.let { ledger.record(plain, it, moved.length(), quality, hostCopyRev) }
        }
        var pulled = 0
        val failed = mutableListOf<String>()
        val fullCopies = mutableListOf<String>()
        var stoppedForShape = false
        // Whether the failures this cycle collects were the connection and not the chain. The socket
        // going away mid-folder is what a phone whose screen came down during a long pull looks like,
        // and it is the one failure worth asking for again - so it is noticed here, where the reason is
        // still known.
        var wireFault = false
        var index = 0
        while (index < plan.pull.size) {
            val file = plan.pull[index]
            if (!wire.isConnected) {
                // The socket is gone - a Cancel Sync, a PC that hung up, a phone that walked out of
                // range.
                failed += plan.pull.drop(index).map { it.name }
                wireFault = true
                break
            }
            // The host's own name, and nothing added to it.
            val target = File(folder, phoneName(file.name))
            progress("Downloading [" + (index + 1) + "/" + plan.pull.size + "] " + file.name)
            wire.stopWarm()
            try {
                val result = wire.pull(file.name, target, quality)
                if (result.ok) {
                    if (quality.isNotEmpty() && !result.isSmallCopy(quality)) {
                        // A small-copy chain answered with the file as it lies in the hosted folder -
                        // the answer of a PC with no ffmpeg, and of every install predating the small
                        // copies. And the sync stops here.
                        target.delete()
                        fullCopies += file.name
                        stoppedForShape = true
                        break
                    } else {
                        pulled++
                        // Written the moment the bytes are down and hashed, so a sync that is canceled
                        // or dropped by a radio after this file does not have to ask for it again.
                        ledger.record(phoneName(file.name), file, target.length(), quality, hostCopyRev)
                        onLanded(file)
                    }
                } else {
                    failed += file.name
                    // The host's own refusal ("File not found or not an audio file") is a no this phone
                    // cannot retry into a yes; the wire giving up under the file is the opposite, and
                    // it is worth saying so while the note is still in reach.
                    if (result.answeredOtherFile || SyncFault.connectionDropped(result.note)) wireFault = true
                }

            } catch (problem: Exception) {
                // A take that threw is a file the phone does not have, which is what a failed pull is.
                // It is named, and the files it is not standing between are left where they are.
                failed += file.name
                if (SyncFault.connectionDropped(problem)) wireFault = true
            } finally {
                if (wire.isConnected) wire.startWarm()
            }
            index++
        }
        var deleted = 0
        var leftAlone = 0
        // The two guards a deletion has, in the phone's own words at the top of this file: a host that
        // lists nothing deletes nothing, and a host that said it could not read part of its own folder
        // gets nothing deleted either - its list is short, and a track missing from a short list is not
        // a track it stopped offering.
        if (!stoppedForShape && !hostIndexIsShort) {
            plan.delete.forEach { file ->
                progress("Removing " + file.name)
                if (file.delete()) {
                    deleted++
                    ledger.forget(file.name)
                }
            }
        } else if (!stoppedForShape) {
            leftAlone = plan.delete.size
        }
        // The record is put down whether the cycle brought everything or nothing: what it says is what
        // this phone holds, and a half-finished cycle's record is the honest starting point of the next
        // one.
        if (host.isNotEmpty()) ledger.prune(host.map { phoneName(it.name) }.toSet())
        ledger.write(folder)
        return SyncOutcome(
            ok = failed.isEmpty() && !stoppedForShape,
            pulled = pulled,
            deleted = deleted,
            kept = plan.keep.size,
            failed = failed,
            wireFault = wireFault,
            words = words(pulled, deleted, plan.keep.size, failed, fullCopies, stoppedForShape, leftAlone),
            fullCopies = fullCopies,
            stoppedForShape = stoppedForShape,
            storedQuality = quality,
        )
    }

    /** What to say about a sync, in the desktop's own words for the same facts. */
    private fun words(
        pulled: Int,
        deleted: Int,
        kept: Int,
        failed: List<String>,
        fullCopies: List<String>,
        stoppedForShape: Boolean,
        leftAlone: Int,
    ): String {
        // A sync that stopped itself has one thing to say, and it is the thing the person can act on.
        // The files it did not bring are not named: nobody asked for them and nothing about them
        // happened.
        if (stoppedForShape) {
            return shapeStopWords(fullCopies.size, quality) + if (failed.isEmpty()) "" else
                "  " + failed.size + " file(s) did not arrive either."
        }
        val done = when {
            // A file that did not come down is reported, and so is everything the host stopped offering
            // - which this sync removed anyway, because the two have nothing to do with one another.
            failed.isNotEmpty() ->
                "Sync stopped - " + failed.size + " file(s) did not arrive: " +
                    failed.take(3).joinToString(", ") + (if (failed.size > 3) " ..." else "") +
                    (if (deleted > 0) "  $deleted file(s) the host stopped offering were removed." else "")
            // A sync that brought nothing it kept is not "up to date" - the files the host offers are
            // on the host and not on the phone - so the count and the shape come first, in the sentence
            // that says what happened to them.
            pulled == 0 && deleted == 0 && fullCopies.isNotEmpty() -> "Nothing was kept."
            pulled == 0 && deleted == 0 -> "Up to date - $kept file(s) on the phone."
            else -> "Synced - $pulled file(s) pulled, $deleted file(s) removed."
        }
        // Tracks the host does not name, left on the phone because the host's own list said it was
        // short. A person reading "up to date" while their PC's deleted track is still in their phone
        // needs to be told which of the two machines is the one that could not answer.
        val shortListed = if (leftAlone == 0) "" else
            "  $leftAlone file(s) were left where they are - this host could not read part of its own folder," +
                " so its list may be short."
        // A small-copy chain that was answered with full copies has to say so, and name the two things
        // the person can change: the yt-msd on the PC, and this chain's shape. Everything about it is
        // on the PC.
        return if (failed.isEmpty() && fullCopies.isNotEmpty())
            "$done ${fullCopyWords(fullCopies.size, quality)}$shortListed" else "$done$shortListed"
    }

    companion object {
        /** The sentence a small-copy chain says when a host answered with full copies. */
        fun fullCopyWords(count: Int, quality: String = Protocol.PULL_PROFILE_128K): String =
            "$count file(s) arrived as full copies, not as " + qualityWords(quality) +
                ", and the phone did not keep them. Update yt-msd on the PC, and make sure it can find " +
                "ffmpeg - a host with neither sends the file as it lies in the hosted folder. To keep the " +
                "full files on this chain, set this chain to the full copy."

        /**
         * The sentence a small-copy chain says when it stopped itself after one full copy arrived.
         * [fullCopyWords] is what a phone said when it had already spent the radio: a whole library
         * pulled, a whole library thrown away, and one sentence at the end of it.
         */
        fun shapeStopWords(count: Int, quality: String = Protocol.PULL_PROFILE_128K): String =
            "$count file(s) came as full copies, not as " + qualityWords(quality) + ", and the phone did " +
                "not keep them, so the sync stopped there instead of pulling the rest of the folder to throw " +
                "it away. Update yt-msd on the PC, and make sure it can find ffmpeg - a host with neither " +
                "sends the file as it lies in the hosted folder. To keep the full files on this chain, set " +
                "this chain to the full copy."

        /**
         * The sentence said before a pull, to a small-copy chain whose host cannot answer one.
         * A host names the protocol it speaks in its answer to `AUTH`, and one that names nothing is a
         * host from before that field existed - and so from before a phone could name a shape on a
         * `PULL_FILE` at all.
         */
        fun noSmallCopyHostWords(quality: String = Protocol.PULL_PROFILE_128K): String =
            "Nothing was pulled. This host answers without naming a protocol version, which is a yt-msd " +
                "from before a phone could ask for a small copy, so it would send the file as it lies in the " +
                "hosted folder and this chain keeps " + qualityWords(quality) + " - the phone would throw " +
                "every file away. Update yt-msd on the PC, or set this chain to the full copy."

        /**
         * The name the phone files the host's [hostName] under, at any shape.
         * The host's own name, with the folder path a hosted subfolder gives it taken off the front,
         * and with nothing added: no `-96k-phone`, no `-128k-phone`, no `-phone`.
         */
        fun phoneName(hostName: String): String = hostName.substringAfterLast('/').substringAfterLast('\\')


        /**
         * The shapes a phone can keep its files in, in the order the Settings page shows them.
         * `raw` is the full copy the desktop has always sent and is the first, so a phone that has
         * never been at this Settings page sends `raw` and a host that has no ffmpeg keeps working.
         */
        val QUALITIES = listOf(Protocol.PULL_PROFILE_RAW, Protocol.PULL_PROFILE_128K, Protocol.PULL_PROFILE_96K)

        /**
         * The shape a chain starts with: the smallest copy the wire names.
         * It was the full copy, which is the shape a phone held before a host could make a small one
         * and the shape every host answers a request it does not understand with.
         */
        const val QUALITY_DEFAULT = Protocol.PULL_PROFILE_96K

        /**
         * The shapes a chain's folder is a copy of, in the words the phone's card shows.
         * A phone mirrors its host, so the only shape a card can speak of is the host's library kept
         * in the shape the phone asked for.
         */
        fun qualityWords(quality: String): String = when (Protocol.normalizePullProfile(quality)) {
            Protocol.PULL_PROFILE_RAW -> "Full copy"
            Protocol.PULL_PROFILE_128K -> "128k copies"
            Protocol.PULL_PROFILE_96K -> "96k copies"
            else -> "Full copy"
        }

        /**
         * The bytes a list of the phone's own files is holding.
         * Read off the files and not off the host's index: the host's index names the size of the file
         * the host keeps, and a chain keeping 96k copies is holding a different, smaller file under
         * the same name.
         */
        fun bytesOf(files: List<File>): Long = files.sumOf { if (it.isFile) it.length() else 0L }

        /**
         * What one chain's folder is on this phone: how many files, and what they cost in bytes.
         * A chain with no files says no bytes.
         */
        fun fileWords(fileCount: Int, byteCount: Long): String =
            if (fileCount == 0) "0 file(s) on the phone"
            else "$fileCount file(s) on the phone - " + FileSize.words(byteCount)

        /**
         * The files a sync is allowed to remove.
         * The host's client worker removes `(".mp3", ".m4a", ".m4b", ".wav", ".ogg", ".flac")` and
         * nothing else from a chain's folder; the phone removes exactly those, so a folder a person
         * has put their own notes in keeps their own notes.
         */
        private val AUDIO_SUFFIXES = setOf("mp3", "m4a", "m4b", "wav", "ogg", "flac")

        /**
         * The host's name for a file, with its container taken off: `A2O LITE - NEON.mp3` is read `A2O
         * LITE - NEON`.
         * A list of recordings is read by a person looking for a song, and the container the song
         * happens to be in is not part of the song.
         */
        fun plainName(name: String): String {
            val dot = name.lastIndexOf('.')
            if (dot <= 0) return name
            val suffix = name.substring(dot + 1).lowercase()
            return if (suffix in AUDIO_SUFFIXES) name.substring(0, dot) else name
        }

        /**
         * The lines a chain's card shows, built from the record and the folder, not from what the window
         * remembers.
         */
        fun cardRows(
            chain: PhoneChain,
            fileCount: Int,
            byteCount: Long,
            nowMillis: Long,
            developer: Boolean,
        ): List<String> {
            val rows = mutableListOf(
                "Host: " + chain.ip + ":" + chain.port,
                "Code: " + chain.code.ifEmpty { "not set" },
            )
            if (chain.hostChainName.isNotEmpty() && chain.hostChainName != chain.name) {
                rows += "On the host: " + chain.hostChainName
            }
            rows += qualityWords(chain.quality) + " + Mirror"
            rows += fileWords(fileCount, byteCount)
            rows += "Last Synced: " + chain.lastSyncedWords()
            chain.pauseWords(nowMillis).takeIf { it.isNotEmpty() }?.let { rows += it }
            if (chain.wifiSsid.isNotEmpty()) rows += "Wi-Fi: " + chain.wifiSsid
            if (developer) rows += chain.protocolWords()
            return rows
        }
    }
}
