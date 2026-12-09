// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The phone's chain sync: read the host's list, pull what is not on the phone, delete what the host
// stopped offering. That is the desktop's Mirror chain, and it is the only kind of chain a phone has.
//
// The reason it is always Mirror is written on the card the person reads - "Mirror (files the host
// stops offering are deleted)" - and the reason is the phone's own storage rather than a taste: a phone
// mirroring a 400-track library at 320 kbps is 57 GB on a device that also holds photos, so a phone's
// copies are the host's files kept small (see [quality] below, and the profile on the wire at
// `docs/sync-protocol.md` section 2.1), and keeping a superset forever is not something a phone can do.
//
// The desktop's `deletion_confirm_limit` is not here, and that is a decision rather than an oversight.
// That guard exists because a desktop's Mirror chain points at a folder a person keeps their own
// recordings in, and the number of files about to go is a question worth asking in that folder. A
// phone's chain folder holds only files this app pulled from that chain - `filesDir/yt-msd/chains/
// <chain>`, which nothing else writes into, and which is the same app-owned folder `android/README.md`
// has always named - and every deletion below is a file that arrived over this wire. The two guards a
// phone's deletions do have are in [plan] and [run]: an empty host list deletes nothing, and a host that said
// it could not read part of its own folder - so its list is missing tracks it still holds - deletes nothing.
// A file that failed to come down is not a guard, because a file that failed is still a name on the host's
// list, and the removals below only ever touch names the host has stopped naming.
package mkd.ytmsd.phone

import dev.ytmsd.protocol.Protocol
import dev.ytmsd.protocol.Transfer
import dev.ytmsd.protocol.WireClient
import java.io.File

/** One row of a host's file list, as its `GET_INDEX` answer named it. */
data class HostFile(val name: String, val size: Long, val sha256: String)

/**
 * What a sync is about to do, worked out before any of it happens.
 *
 * [rename] is the migration of the build that named a small copy `title-128k-phone.mp3`: each entry is a
 * file on the phone and the plain name its bytes are moving to. The bytes are the same bytes, so they
 * move and are not pulled again.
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
     *
     * The phone can do nothing about a host that said no, and one thing about a socket that stopped: ask
     * again. The two come back through the same `failed` list, so the cycle that watched them fail says
     * which one it was while it still knows - and `SyncViewModel`'s retry reads this instead of guessing
     * at a failure from the words a card is shown.
     */
    val wireFault: Boolean = false,
    val words: String = "",
    /**
     * The files that came as full copies when the chain asked for a small copy.
     *
     * Not kept. A chain that asked for 96k copies and is answered with the file as it lies in the hosted
     * folder is answered by a PC that cannot make the copy the chain asked for, and the phone's answer is
     * to hold the shape it asked for and nothing else: the bytes are thrown away at the door, and the
     * person is told in [words]. A phone that kept them has two files for every recording - the full one
     * and the small one - on a device whose whole reason for asking was that it cannot hold the full one.
     *
     * This is not a failure of the wire: the file arrived, whole, hashed, playable. It is a fact about the
     * PC, and the only person who can act on it is the one standing at that PC.
     */
    val fullCopies: List<String> = emptyList(),

    /**
     * Did this sync stop itself, because a chain that keeps small copies was answered with the full file?
     *
     * The first answer of that kind is a fact about the PC and not about the file: the host either has no
     * ffmpeg, or is old enough to have no `profile` on `PULL_FILE`, and either way every file after it is
     * the same answer. So the phone stops at the first one instead of pulling a person's whole library over
     * a radio to delete it at the door - which is what one chain did for as long as nobody read the sentence
     * at the end of it: 126 files, 1.05 GB, every one of them thrown away, and then "Nothing was kept."
     *
     * A sync that stopped this way is not `ok`, which is what keeps the chain's record from writing down a
     * shape its folder does not hold and from calling the chain synced.
     */
    val stoppedForShape: Boolean = false,

    /**
     * The shape the chain's folder is in when the sync ends, which the phone writes on its chain record.
     *
     * The names no longer say the shape - a full copy and a 96k copy of the same recording are both
     * `title.mp3` - so the shape the folder holds is a fact the phone has to remember. It is the fact the
     * next [plan] reads to know whether the files it is holding are the shape the chain is keeping, and
     * the reason a chain switched from the full copy to 96k pulls its whole folder again instead of
     * agreeing that `title.mp3` is already there.
     */
    val storedQuality: String = Protocol.PULL_PROFILE_RAW,
) {
    /** Did this chain's folder end the sync exactly as its host's list reads? */
    val fullyInSync: Boolean get() = ok && failed.isEmpty() && fullCopies.isEmpty() && pulled == 0 && deleted == 0
}



/**
 * The mirror sync of one chain's folder.
 *
 * [quality] is the shape the chain keeps - the raw file, or a small copy of it - and it goes on the
 * `PULL_FILE` request. It does not decide the name the file is stored under: the phone files every copy
 * under the name the host's own list gives it, so a chain's folder reads as the host's folder, and
 * `title.mp3` at 96k is `title.mp3`. A suffix on the phone's copy of a file the person can see on the PC
 * is a second name for one recording, and the person asked for the one name.
 *
 * [storedQuality] is the shape the folder is in right now, read off the chain record
 * ([SyncOutcome.storedQuality] is what writes it), and null is a chain this build has never finished a
 * sync on - a phone whose record predates the shape being a fact of its own. With the names plain, that
 * is the only way this phone can tell the full copy it is holding from the 96k copy it is holding, and
 * therefore the only way a chain switched from one shape to the other knows it has work to do. A chain
 * with no shape recorded works out what it is holding from the bytes, and renames the copies the old
 * build filed under a suffix.
 */
class ChainSync(
    private val folder: File,
    val quality: String = Protocol.PULL_PROFILE_RAW,
    val storedQuality: String? = null,
    /**
     * Can the host on the other end of this connection be asked for a small copy at all?
     *
     * A host says so itself, without being asked: the answer to `AUTH` names the protocol it speaks, and a
     * host that names none is a yt-msd from before that field existed - and so from before a phone could
     * name a shape on a `PULL_FILE`. Such a host answers every ask for a small copy with the file as it lies
     * in its hosted folder, which is the one answer a small-copy chain cannot keep.
     *
     * It is passed in rather than discovered here because it is a fact about a connection and not about a
     * folder, and because the answer is already in hand before a sync asks anything of a PC. A chain that
     * keeps small copies on such a host is told at the top of the sync, in [SyncOutcome.words], with nothing
     * pulled and nothing deleted - which is the same news as [SyncOutcome.stoppedForShape], learned from the
     * door instead of learned from one file of a person's library per sync.
     */
    private val hostSpeaksShapes: Boolean = true,

    /**
     * The conversion recipe the host says it runs, from `copy_rev` on its answer to `AUTH`.
     *
     * A phone's 96k copy of a recording carries no mark of the recipe that made it, and the next recipe's
     * output is the same name in the same folder. This is what tells a phone that the copies it holds came
     * out of a host that did not yet put a recording's own picture into its small copies, and therefore that
     * the files it is holding are the ones that make the phone go and fetch a cover of themselves.
     */
    private val hostCopyRev: Int = Protocol.LEGACY_COPY_REV,

    /**
     * Did the host say it could not read part of this chain's folder while it was listing it?
     *
     * A short list is not a host that stopped offering the missing tracks, and the deletions below are driven
     * by exactly one question - which names the host no longer offers. So a short list holds the deletions and
     * not the pulls: a phone that deleted against it would delete recordings its host still holds, then ask
     * for them straight back.
     */
    private val hostIndexIsShort: Boolean = false,
) {

    /**
     * What this folder has to change to read as the host's list, kept as [quality] keeps it.
     *
     * A file the host offers that is not here at [storedQuality] is pulled - under the host's own name,
     * which is the name it is looked for under next time. A file here that the host does not name is
     * deleted. A chain whose shape has changed pulls its whole folder again, because a full copy and a
     * 96k copy are the same name now, and a pull lands on top of the file it is replacing.
     *
     * "Is this file here?" is asked of the folder's own record of what it pulled, not of the file's name and
     * size alone (see [ChainLedger]). That is the phone's shape of the desktop's size-then-checksum test, and
     * it is what makes a chain notice the three things a name and a size cannot tell it: that the host's copy
     * of a recording has since changed, that the copy in hand is bytes the phone itself no longer has, and
     * that the host now converts recordings differently from the recipe this copy came out of.
     *
     * A copy this phone filed under the old suffixed name (`title-128k-phone.mp3`) is renamed, not
     * re-pulled: the bytes are already the shape the chain is keeping, and a phone that re-downloaded a
     * library to change a name on it would be a phone using a person's radio to do nothing.
     *
     * A host that lists nothing deletes nothing. Pairing with a PC whose hosted folder was just emptied
     * is a thing that happens, and a phone that answered it by deleting its whole library did something
     * no person asked for. The desktop's own client worker has the same rule - the `not host_files`
     * path of `SyncClientWorker.sync_chain` reports and deletes nothing - and the phone copies it.
     */
    fun plan(host: List<HostFile>): SyncPlan = plan(host, ChainLedger.read(folder))

    /**
     * The same plan, read against a record the caller is holding.
     *
     * The record is an argument because [run] carries one through a whole sync, adding to it as files land,
     * and because settling a full copy this phone has no record of means reading that file's own checksum - a
     * fact worth writing into the record the moment it is learned, so one file is never hashed twice for the
     * same reason.
     */
    private fun plan(host: List<HostFile>, ledger: ChainLedger): SyncPlan {
        // The music in the folder. The folder also holds this chain's own record of what it pulled, and that
        // is not a recording: it is read and written here, and nothing that rows, counts or deletes files ever
        // sees it, because none of them looks past an audio suffix.
        val present = Transfer.audioFiles(folder)
        if (host.isEmpty()) return SyncPlan(emptyList(), present, emptyList())
        val byName = present.associateBy { it.name }
        // The name this phone used to file a host's file under, and the plain name it files it under now.
        // A folder holding the first and not the second is a folder this build migrates, bytes and all.
        val filedBefore = host.associateBy(
            { phoneName(Protocol.transcodedName(it.name, quality)) },
            { phoneName(it.name) },
        )
        val wantedNames = host.map { phoneName(it.name) }.toSet()
        // The host's row for each of the phone's names. A host lists its own folder by name and its names are
        // unique, so this is one-to-one - and the row, which is a name's size and checksum, is what every
        // comparison below is made against.
        val rowsByName = host.associateBy { phoneName(it.name) }
        val rename = present.filter { it.name in filedBefore && filedBefore.getValue(it.name) !in byName }
        val renaming = rename.map { it.name }.toSet()
        val reshaped = storedQuality != null &&
            Protocol.normalizePullProfile(storedQuality) != Protocol.normalizePullProfile(quality)
        fun heldByThePhone(plain: String): File? =
            byName[plain] ?: rename.firstOrNull { filedBefore.getValue(it.name) == plain }

        // Is the file this phone holds for the host's [row] the bytes that row describes, now?
        //
        // This is the phone's version of the desktop client's size-then-checksum test in
        // `SyncClientWorker.sync_chain`, made against what this phone wrote down when it pulled the file
        // rather than against the host's file, which the phone is not holding. Every promise the record made
        // has to still hold - the host's checksum and size for that recording, the number of bytes that
        // landed, the shape and the recipe those bytes came out of - or the phone asks again. The test this
        // replaces, "there is a file of this name here and it is smaller than the host's", passed for a copy
        // of a recording no matter how stale, which is why a chain could sit for months on files its host had
        // long since changed and call that up to date.
        fun holdsTheBytes(row: HostFile): Boolean {
            val plain = phoneName(row.name)
            val kept = heldByThePhone(plain) ?: return false
            val record = ledger.entry(plain)
            if (record == null) {
                // Pulled by a build that kept no record, or put here by hand.
                if (quality.isEmpty()) {
                    // A full copy is the host's file, so the host's own checksum answers the question. It is
                    // the one comparison here that reads the phone's own audio, it is paid once per file ever,
                    // and it is what keeps a chain that has always kept full copies from re-pulling its whole
                    // library the first time this build looks at it.
                    val identical = row.sha256.isNotEmpty() && kept.length() == row.size &&
                        runCatching { Transfer.sha256Hex(kept) == row.sha256.lowercase() }.getOrDefault(false)
                    if (identical) ledger.record(plain, row, kept.length(), quality, hostCopyRev)
                    return identical
                }
                // A small copy cannot be compared with the host's file at all - it is a different file - so the
                // recipe stands in for the checksum. A host running no newer recipe than the copy in hand is
                // answered by what it makes; a host naming a newer recipe is not answered by anything this
                // phone holds. A host that names no recipe is a host from before that field existed, and so is
                // the copy on the phone - for those two, the size test is still the honest one.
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
     *
     * The plan is made from the host's list before a file is moved, the renames go first, the pulls go
     * next, and the deletions go last. The deletions are last for the reason they are also independent of
     * whether the pulls went well: a deletion is only ever a file the host does not name at all, so no file
     * this sync was trying to bring is a candidate, and no folder is ever left holding less than it started
     * with plus what arrived.
     *
     * [progress] is called as the sync goes, with the words a card shows, and [onLanded] is called once
     * for every file the phone has kept. The window's file list is built from the files on the phone, so
     * a person watching a sync watches a list fill up row by row instead of a list that changes when the
     * sync is over. Nothing in here reports to a window: a sync runs on a worker thread, and the window
     * is told on the main thread.
     */
    fun run(
        wire: WireClient,
        host: List<HostFile>,
        progress: (String) -> Unit = {},
        onLanded: (HostFile) -> Unit = {},
    ): SyncOutcome {
        if (quality.isNotEmpty() && !hostSpeaksShapes) {
            // The chain keeps small copies and the host cannot be asked for one - a fact the phone learned
            // from the host's own answer to `AUTH`, before it asked anything. Every file the host offers is
            // the same answer, and every one of them is a file the phone would delete at the door, so the
            // folder is left on the PC, the radio is left alone, and the person is told the two things they
            // can change. Nothing here is a failure of the wire, so nothing is deleted and the chain's
            // record keeps the shape its folder is really holding.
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
            // The bytes never changed hands, so the host's row for this recording is still the row the copy was
            // pulled under. That is worth writing down: a migration is a rename, and a renamed file with no
            // record of its own would otherwise be asked for again over the radio.
            hostByPlain[plain]?.let { ledger.record(plain, it, moved.length(), quality, hostCopyRev) }
        }
        var pulled = 0
        val failed = mutableListOf<String>()
        val fullCopies = mutableListOf<String>()
        var stoppedForShape = false
        // Whether the failures this cycle collects were the connection and not the chain. The socket going
        // away mid-folder is what a phone whose screen came down during a long pull looks like, and it is
        // the one failure worth asking for again - so it is noticed here, where the reason is still known.
        var wireFault = false
        var index = 0
        while (index < plan.pull.size) {
            val file = plan.pull[index]
            if (!wire.isConnected) {
                // The socket is gone - a Cancel Sync, a PC that hung up, a phone that walked out of range.
                // The files after this one are not coming over a socket that is not there, and a loop that
                // asks for them anyway calls every one of them a failure in the time it takes to fail: a
                // sync that says a hundred files are missing is a sync that is describing the one thing
                // that happened, badly. They are named, once, and the sync stops.
                failed += plan.pull.drop(index).map { it.name }
                wireFault = true
                break
            }
            // The host's own name, and nothing added to it. The host's `SENDING` answer names the copy it
            // made (`title-96k-phone.mp3`), which is that copy's name in the host's own phone-copy folder
            // and no name this phone has a use for: the bytes land on the plain name, which is the name
            // the phone looks for next time, the name its rows print, and the name the person sees on the
            // PC beside the file the copy was made from.
            val target = File(folder, phoneName(file.name))
            progress("Downloading [" + (index + 1) + "/" + plan.pull.size + "] " + file.name)
            wire.stopWarm()
            try {
                val result = wire.pull(file.name, target, quality)
                if (result.ok) {
                    if (quality.isNotEmpty() && !result.isSmallCopy(quality)) {
                        // A small-copy chain answered with the file as it lies in the hosted folder - the
                        // answer of a PC with no ffmpeg, and of every install predating the small copies.
                        // The bytes go straight back out of the phone: the chain asked for the small shape
                        // precisely because it cannot hold the big one, and under one plain name the full
                        // copy lands on top of the very file the row says is the small one. The name is
                        // kept for the card's sentence, which is the only thing on the phone that can say
                        // why the recording the person sees on the PC is not on the phone.
                        //
                        // And the sync stops here. The answer is a fact about the PC and not about this
                        // file, so every file after it is the same answer, and a phone that asked for a
                        // small copy because it cannot hold a big one has just spent a radio pulling one
                        // file it could not keep. It stops, says so in one sentence, and leaves the rest of
                        // the folder on the PC where the person can see it.
                        target.delete()
                        fullCopies += file.name
                        stoppedForShape = true
                        break
                    } else {
                        pulled++
                        // Written the moment the bytes are down and hashed, so a sync that is canceled or
                        // dropped by a radio after this file does not have to ask for it again.
                        ledger.record(phoneName(file.name), file, target.length(), quality, hostCopyRev)
                        onLanded(file)
                    }
                } else {
                    failed += file.name
                    // The host's own refusal ("File not found or not an audio file") is a no this phone
                    // cannot retry into a yes; the wire giving up under the file is the opposite, and it
                    // is worth saying so while the note is still in reach.
                    //
                    // And a `SENDING` that named a different recording than the one asked for is neither.
                    // It is the wire answering one ask behind: the bytes that landed were another file's,
                    // they were written under the name that answer promised, and every checksum the phone
                    // could run on them passed, because the promise and the bytes were a matched pair for
                    // that other recording. So the row on the phone's page names one track and the file
                    // behind it plays another, and the recording this ask was for is not on the phone under
                    // any name. The connection is already put away by the time this is read, so the rest of
                    // the folder is accounted for the way a socket that went away mid-folder is - and the
                    // ask again that follows this outcome finds the host on a fresh connection, which is
                    // the only way the recording that was skipped over ever gets asked for.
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
        // The two guards a deletion has, in the phone's own words at the top of this file: a host that lists
        // nothing deletes nothing, and a host that said it could not read part of its own folder gets nothing
        // deleted either - its list is short, and a track missing from a short list is not a track it stopped
        // offering. What a file that failed to arrive has to do with the tracks a host has stopped offering is
        // nothing at all: a file that failed to come down is still a name on the host's list, so it is not a
        // candidate for deletion here. Withholding every removal until a whole folder came down is what left a
        // person's phone holding tracks its PC had deleted, for as long as one stubborn file stayed stubborn.
        //
        // A sync that stopped because the host cannot make the shape this chain keeps is the one failure that
        // still holds the deletions: that sync never worked through the folder at all.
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
        // The record is put down whether the cycle brought everything or nothing: what it says is what this
        // phone holds, and a half-finished cycle's record is the honest starting point of the next one.
        //
        // The names it keeps are the names the host offers - and only when it offered any. A host that listed
        // nothing deletes no files ([plan] says so, and the person's library stays on the phone), so a record
        // emptied against a nothing-list would be a record of files the folder is still holding, and every one
        // of them would come back over the radio the moment the host started answering again.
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
        // A sync that stopped itself has one thing to say, and it is the thing the person can act on. The
        // files it did not bring are not named: nobody asked for them and nothing about them happened.
        if (stoppedForShape) {
            return shapeStopWords(fullCopies.size, quality) + if (failed.isEmpty()) "" else
                "  " + failed.size + " file(s) did not arrive either."
        }
        val done = when {
            // A file that did not come down is reported, and so is everything the host stopped offering -
            // which this sync removed anyway, because the two have nothing to do with one another.
            failed.isNotEmpty() ->
                "Sync stopped - " + failed.size + " file(s) did not arrive: " +
                    failed.take(3).joinToString(", ") + (if (failed.size > 3) " ..." else "") +
                    (if (deleted > 0) "  $deleted file(s) the host stopped offering were removed." else "")
            // A sync that brought nothing it kept is not "up to date" - the files the host offers are on
            // the host and not on the phone - so the count and the shape come first, in the sentence that
            // says what happened to them.
            pulled == 0 && deleted == 0 && fullCopies.isNotEmpty() -> "Nothing was kept."
            pulled == 0 && deleted == 0 -> "Up to date - $kept file(s) on the phone."
            else -> "Synced - $pulled file(s) pulled, $deleted file(s) removed."
        }
        // Tracks the host does not name, left on the phone because the host's own list said it was short. A
        // person reading "up to date" while their PC's deleted track is still in their phone needs to be told
        // which of the two machines is the one that could not answer.
        val shortListed = if (leftAlone == 0) "" else
            "  $leftAlone file(s) were left where they are - this host could not read part of its own folder," +
                " so its list may be short."
        // A small-copy chain that was answered with full copies has to say so, and name the two things the
        // person can change: the yt-msd on the PC, and this chain's shape. Everything about it is on the PC.
        return if (failed.isEmpty() && fullCopies.isNotEmpty())
            "$done ${fullCopyWords(fullCopies.size, quality)}$shortListed" else "$done$shortListed"
    }

    companion object {
        /**
         * The sentence a small-copy chain says when a host answered with full copies.
         *
         * The phone asked for one shape and got another, and everything the person can do about it is on
         * the PC: an install old enough to have no `profile` on `PULL_FILE` answers a request that named a
         * shape with the file as it lies in the hosted folder, and a host with no ffmpeg answers the same
         * way. Both answers are a full copy, both are fixable at the PC, and neither is something a phone
         * can do anything about - so the words name the shape, the number of files, the fact that the
         * bytes were thrown away, and the two fixes.
         */
        fun fullCopyWords(count: Int, quality: String = Protocol.PULL_PROFILE_128K): String =
            "$count file(s) arrived as full copies, not as " + qualityWords(quality) +
                ", and the phone did not keep them. Update yt-msd on the PC, and make sure it can find " +
                "ffmpeg - a host with neither sends the file as it lies in the hosted folder. To keep the " +
                "full files on this chain, set this chain to the full copy."

        /**
         * The sentence a small-copy chain says when it stopped itself after one full copy arrived.
         *
         * [fullCopyWords] is what a phone said when it had already spent the radio: a whole library pulled,
         * a whole library thrown away, and one sentence at the end of it. This is the same fact learned from
         * one file, so the sentence is the fact, the reason the phone stopped, and the same two fixes - and
         * it says what the phone did with the files it has not asked for, which is nothing.
         */
        fun shapeStopWords(count: Int, quality: String = Protocol.PULL_PROFILE_128K): String =
            "$count file(s) came as full copies, not as " + qualityWords(quality) + ", and the phone did " +
                "not keep them, so the sync stopped there instead of pulling the rest of the folder to throw " +
                "it away. Update yt-msd on the PC, and make sure it can find ffmpeg - a host with neither " +
                "sends the file as it lies in the hosted folder. To keep the full files on this chain, set " +
                "this chain to the full copy."

        /**
         * The sentence said before a pull, to a small-copy chain whose host cannot answer one.
         *
         * A host names the protocol it speaks in its answer to `AUTH`, and one that names nothing is a host
         * from before that field existed - and so from before a phone could name a shape on a `PULL_FILE` at
         * all. That is known from the door of the exchange, with no bytes moved, and it is known a folder at
         * a time: 126 files a person can see on the PC, none of which the phone could keep. Saying it before
         * the first pull saves the radio, the PC's ffmpeg-less quiet, and the person's belief in the app.
         */
        fun noSmallCopyHostWords(quality: String = Protocol.PULL_PROFILE_128K): String =
            "Nothing was pulled. This host answers without naming a protocol version, which is a yt-msd " +
                "from before a phone could ask for a small copy, so it would send the file as it lies in the " +
                "hosted folder and this chain keeps " + qualityWords(quality) + " - the phone would throw " +
                "every file away. Update yt-msd on the PC, or set this chain to the full copy."

        /**
         * The name the phone files the host's [hostName] under, at any shape.
         *
         * The host's own name, with the folder path a hosted subfolder gives it taken off the front, and
         * with nothing added: no `-96k-phone`, no `-128k-phone`, no `-phone`. The host names the small copy
         * it writes in its own phone-copy folder with [Protocol.transcodedName]; that name belongs to the
         * host's folder, and a phone that copied it onto its own files gave one recording two names, which
         * is what a person reading a chain folder and the hosted folder beside it was asking to be fixed.
         */
        fun phoneName(hostName: String): String = hostName.substringAfterLast('/').substringAfterLast('\\')


        /**
         * The shapes a phone can keep its files in, in the order the Settings page shows them.
         *
         * `raw` is the full copy the desktop has always sent and is the first, so a phone that has never
         * been at this Settings page sends `raw` and a host that has no ffmpeg keeps working. The small
         * copies are the host's ffmpeg's work, and a host without it answers a profile request with the
         * full copy, so asking for one is never a failure.
         */
        val QUALITIES = listOf(Protocol.PULL_PROFILE_RAW, Protocol.PULL_PROFILE_128K, Protocol.PULL_PROFILE_96K)

        /**
         * The shape a chain starts with: the smallest copy the wire names.
         *
         * It was the full copy, which is the shape a phone held before a host could make a small one and the
         * shape every host answers a request it does not understand with. A phone is the machine that runs
         * short of room - the whole reason the shapes exist - so a chain a person makes without looking at
         * the dropdown is a chain that asked for the smallest copy and gets it. The dropdown on the Add Chain
         * page is left in the order the wire names the shapes, so the full copy is still the first line a
         * person can choose; it is only no longer the line the page is standing on.
         *
         * A host that cannot make a small copy does not make this a trap: the phone learns that from the
         * host's own answer to `AUTH` and says so before it pulls anything (see [hostSpeaksShapes]).
         */
        const val QUALITY_DEFAULT = Protocol.PULL_PROFILE_96K

        /**
         * The shapes a chain's folder is a copy of, in the words the phone's card shows.
         *
         * A phone mirrors its host, so the only shape a card can speak of is the host's library kept in the
         * shape the phone asked for. The desktop's card says "Mirror + full" because a desktop chain has a
         * Deletion Mode to choose; a phone has no such choice, and its card says "Mirror" in the same place.
         */
        fun qualityWords(quality: String): String = when (Protocol.normalizePullProfile(quality)) {
            Protocol.PULL_PROFILE_RAW -> "Full copy"
            Protocol.PULL_PROFILE_128K -> "128k copies"
            Protocol.PULL_PROFILE_96K -> "96k copies"
            else -> "Full copy"
        }

        /**
         * The bytes a list of the phone's own files is holding.
         *
         * Read off the files and not off the host's index: the host's index names the size of the file the host
         * keeps, and a chain keeping 96k copies is holding a different, smaller file under the same name. The
         * number a person is asking for when they ask how big a chain is is the number of bytes this phone spent
         * - which is the same number the space watchdog has to have room under (see [run]).
         */
        fun bytesOf(files: List<File>): Long = files.sumOf { if (it.isFile) it.length() else 0L }

        /**
         * What one chain's folder is on this phone: how many files, and what they cost in bytes.
         *
         * A chain with no files says no bytes. "0 file(s) on the phone - 0 bytes" is two ways of saying the same
         * nothing, and the second of them is a number a person reads as a fact about the phone's room.
         */
        fun fileWords(fileCount: Int, byteCount: Long): String =
            if (fileCount == 0) "0 file(s) on the phone"
            else "$fileCount file(s) on the phone - " + FileSize.words(byteCount)

        /**
         * The files a sync is allowed to remove.
         *
         * The host's client worker removes `(".mp3", ".m4a", ".m4b", ".wav", ".ogg", ".flac")` and nothing
         * else from a chain's folder; the phone removes exactly those, so a folder a person has put their
         * own notes in keeps their own notes.
         */
        private val AUDIO_SUFFIXES = setOf("mp3", "m4a", "m4b", "wav", "ogg", "flac")

        /**
         * The host's name for a file, with its container taken off: `A2O LITE - NEON.mp3` is read
         * `A2O LITE - NEON`.
         *
         * A list of recordings is read by a person looking for a song, and the container the song happens to
         * be in is not part of the song. This is the name a row falls back on when a file carries no tags of
         * its own - the tag itself is the first answer (see [FileTags.label]) - and a name that is not an
         * audio file's name is left exactly as the host wrote it.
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
         *
         * These are the desktop's client chain card's lines in the desktop's order (`_update_client_chain_status`
         * in `sync/dialogs.py`): the host and the port it answers on, the code it is opened by, the host's own
         * name for the chain when the phone calls it by another, the shape the phone keeps and the mirror it
         * keeps it in, what is in the folder and what it weighs on this phone, when it last finished a sync,
         * the pause, the Wi-Fi binding, and the protocol the host answered with.
         *
         * `developer` asks whether this phone shows the last of those. The protocol line is the one line on
         * a card that is a number the phone learned from a host rather than a thing the phone wrote down - a
         * version the phone has no way to ask about while it plays, and one that says nothing to a person
         * choosing a song - so it is shown only to a phone in developer mode, and the card ends with the pause
         * and the Wi-Fi binding for everyone else. The card keeps the host and port above it either way: that
         * line is what a person types when they add the chain, and a card for a chain that stopped answering
         * has to say which machine stopped.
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

