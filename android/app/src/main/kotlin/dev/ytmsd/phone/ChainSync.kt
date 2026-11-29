// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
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
// phone's deletions do have are in [plan] and [run]: an empty host list deletes nothing, and a sync that
// failed to bring a file the host offers deletes nothing.
package dev.ytmsd.phone

import dev.ytmsd.protocol.Protocol
import dev.ytmsd.protocol.Transfer
import dev.ytmsd.protocol.WireClient
import java.io.File

/** One row of a host's file list, as its `GET_INDEX` answer named it. */
data class HostFile(val name: String, val size: Long, val sha256: String)

/** What a sync is about to do, worked out before any of it happens. */
data class SyncPlan(val pull: List<HostFile>, val keep: List<File>, val delete: List<File>)

/** What a sync did. */
data class SyncOutcome(
    val ok: Boolean,
    val pulled: Int,
    val deleted: Int,
    val kept: Int,
    val failed: List<String> = emptyList(),
    val words: String = "",
) {
    /** Did this chain's folder end the sync exactly as its host's list reads? */
    val fullyInSync: Boolean get() = ok && failed.isEmpty() && pulled == 0 && deleted == 0
}


/**
 * The mirror sync of one chain's folder.
 *
 * [quality] is the shape the phone keeps - the raw file, or a small copy of it - and it decides the
 * name every file is stored under, because the host answers a small copy with the phone's name for it
 * (`title-128k-phone.mp3`) and answers a raw file with its own name. Both names come from
 * [Protocol.transcodedName], the one place that shape is written on both ends.
 */
class ChainSync(private val folder: File, val quality: String = Protocol.PULL_PROFILE_RAW) {

    /**
     * What this folder has to change to read as the host's list, kept as [quality] keeps it.
     *
     * A file the host offers that is not here under that name is pulled. A file here that is not what
     * the host offers is deleted - which includes a file here at the wrong quality, so switching a
     * chain from the full copy to 128k is one sync that pulls the small copies and removes the big
     * ones, with no other step needed.
     *
     * A host that lists nothing deletes nothing. Pairing with a PC whose hosted folder was just emptied
     * is a thing that happens, and a phone that answered it by deleting its whole library did something
     * no person asked for. The desktop's own client worker has the same rule - the `not host_files`
     * path of `SyncClientWorker.sync_chain` reports and deletes nothing - and the phone copies it.
     */
    fun plan(host: List<HostFile>): SyncPlan {
        val present = folder.listFiles()?.filter { it.isFile }.orEmpty().sortedBy { it.name }
        if (host.isEmpty()) return SyncPlan(emptyList(), present, emptyList())
        val presentNames = present.map { it.name }.toSet()
        val wantedNames = host.map { Protocol.transcodedName(it.name, quality) }.toSet()
        val pull = host.filter { Protocol.transcodedName(it.name, quality) !in presentNames }
        val keep = present.filter { it.name in wantedNames }
        val delete = present.filter { it.name !in wantedNames && it.extension.lowercase() in AUDIO_SUFFIXES }
        return SyncPlan(pull, keep, delete)
    }

    /**
     * Run the sync over a connection that has already been authenticated.
     *
     * The plan is made from the host's list before a file is moved, the pulls go first, and the
     * deletions happen only once every file the host offers is on the phone. A phone that deleted its
     * copy of a file before the host's copy of it arrived has, for the length of a sync, held a library
     * that exists on neither machine.
     *
     * [progress] is called as the sync goes, with the words a card shows. Nothing in here reports to a
     * window: a sync runs on a worker thread, and the window is told on the main thread.
     */
    fun run(wire: WireClient, host: List<HostFile>, progress: (String) -> Unit = {}): SyncOutcome {
        val plan = plan(host)
        folder.mkdirs()
        var pulled = 0
        val failed = mutableListOf<String>()
        plan.pull.forEachIndexed { index, file ->
            val target = File(folder, Protocol.transcodedName(file.name, quality))
            progress("Downloading [" + (index + 1) + "/" + plan.pull.size + "] " + file.name)
            wire.stopWarm()
            try {
                val result = wire.pull(file.name, target, quality)
                if (result.ok) {
                    // The name the host answered with is the name this phone files the file under, because
                    // that is the name it looks for next time it decides whether it already holds this file.
                    // A host with no ffmpeg answers the full copy to a phone that asked for a small copy; a
                    // phone that filed those bytes under the small copy's name would read a full copy as the
                    // small copy it is missing on every sync after that - asking for the same file forever,
                    // with its storage full of the file it was trying to stop having.
                    val landed = File(folder, File(result.filename).name)
                    if (landed.path != target.path) {
                        if (landed.exists()) landed.delete()
                        target.renameTo(landed)
                    }
                    pulled++
                } else failed += file.name
            } catch (problem: Exception) {
                // A take that threw is a file the phone does not have, which is what a failed pull is.
                // It is named, and the files it is not standing between are left where they are.
                failed += file.name
            } finally {
                if (wire.isConnected) wire.startWarm()
            }
        }
        var deleted = 0
        if (failed.isEmpty()) {
            plan.delete.forEach { file ->
                progress("Removing " + file.name)
                if (file.delete()) deleted++
            }
        }
        return SyncOutcome(
            ok = failed.isEmpty(),
            pulled = pulled,
            deleted = deleted,
            kept = plan.keep.size,
            failed = failed,
            words = words(pulled, deleted, plan.keep.size, failed),
        )
    }

    /** What to say about a sync, in the desktop's own words for the same facts. */
    private fun words(pulled: Int, deleted: Int, kept: Int, failed: List<String>): String = when {
        failed.isNotEmpty() ->
            "Sync stopped - " + failed.size + " file(s) did not arrive: " +
                failed.take(3).joinToString(", ") + if (failed.size > 3) " ..." else ""
        pulled == 0 && deleted == 0 -> "Up to date - $kept file(s) on the phone."
        else -> "Synced - $pulled file(s) pulled, $deleted file(s) removed."
    }

    companion object {
        /**
         * The shapes a phone can keep its files in, in the order the Settings page shows them.
         *
         * `raw` is the full copy the desktop has always sent and is the first, so a phone that has never
         * been at this Settings page sends `raw` and a host that has no ffmpeg keeps working. The small
         * copies are the host's ffmpeg's work, and a host without it answers a profile request with the
         * full copy, so asking for one is never a failure.
         */
        val QUALITIES = listOf(Protocol.PULL_PROFILE_RAW, Protocol.PULL_PROFILE_128K, Protocol.PULL_PROFILE_96K)

        /** The shape a chain starts with. */
        const val QUALITY_DEFAULT = Protocol.PULL_PROFILE_RAW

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
         * The files a sync is allowed to remove.
         *
         * The host's client worker removes `(".mp3", ".m4a", ".m4b", ".wav", ".ogg", ".flac")` and nothing
         * else from a chain's folder; the phone removes exactly those, so a folder a person has put their
         * own notes in keeps their own notes.
         */
        private val AUDIO_SUFFIXES = setOf("mp3", "m4a", "m4b", "wav", "ogg", "flac")

        /**
         * The lines a chain's card shows, built from the record and the folder, not from what the window
         * remembers.
         *
         * These are the desktop's client chain card's lines in the desktop's order (`_update_client_chain_status`
         * in `sync/dialogs.py`): the host and the port it answers on, the code it is opened by, the host's own
         * name for the chain when the phone calls it by another, the shape the phone keeps and the mirror it
         * keeps it in, what is in the folder, when it last finished a sync, the pause, the Wi-Fi binding, and
         * the protocol the host answered with.
         */
        fun cardRows(chain: PhoneChain, fileCount: Int, nowMillis: Long): List<String> {
            val rows = mutableListOf(
                "Host: " + chain.ip + ":" + chain.port,
                "Code: " + chain.code.ifEmpty { "not set" },
            )
            if (chain.hostChainName.isNotEmpty() && chain.hostChainName != chain.name) {
                rows += "On the host: " + chain.hostChainName
            }
            rows += qualityWords(chain.quality) + " + Mirror"
            rows += "$fileCount file(s) on the phone"
            rows += "Last Synced: " + chain.lastSyncedWords()
            chain.pauseWords(nowMillis).takeIf { it.isNotEmpty() }?.let { rows += it }
            if (chain.wifiSsid.isNotEmpty()) rows += "Wi-Fi: " + chain.wifiSsid
            rows += chain.protocolWords()
            return rows
        }
    }
}

