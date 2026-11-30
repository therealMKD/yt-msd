// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
//
// What a file says about itself. A person looking at a list of songs reads the names the tags carry -
// "A2O LITE - NEON" - and not the name the host's index wrote down for the file ("A2O LITE - NEON.mp3"),
// and a list that can say how long a recording is says it at the right end of the row, where the eye
// finishes the line. Both are in the file already: an MP3 carries its artist, its title and its length.
//
// They are read once per file and remembered, the way the phone's own byte counts are carried in the row
// (see [Track.heldBytes]): the window is not allowed to go looking at the disk while it paints, because a
// list is a value and a window that paints what it last felt like cannot be told about a file that just
// landed. So the view model asks the question when it builds the row, on its own thread, and the answer
// rides in the row.
package dev.ytmsd.phone

import android.media.MediaMetadataRetriever
import java.io.File
import java.util.LinkedHashMap

/**
 * The words a file carries about itself, and how long it plays.
 *
 * An empty artist and title is the honest answer for a file that carries no tags - a recording pulled off
 * a YouTube download often carries nothing - and a length of `0` is the answer for a file the phone has
 * never opened. [label] is the word for what a row shows, and it never invents a name: it falls back on
 * the file's own name with its extension taken off.
 */
data class FileTags(
    val artist: String = "",
    val title: String = "",
    val durationMs: Long = 0L,
) {

    /** The words a row of the player's list shows for this file. */
    fun label(name: String): String = when {
        artist.isNotEmpty() && title.isNotEmpty() -> "$artist - $title"
        title.isNotEmpty() -> title
        artist.isNotEmpty() -> artist
        else -> ChainSync.plainName(name)
    }

    /** How long the file plays, in the words the right end of a row shows. Empty when it has no length. */
    fun durationWords(): String = Clock.words(durationMs)
}

/** Asking a file what it says about itself. `null` when the file will not answer. */
fun interface TagSource {
    fun read(file: File): FileTags?
}

/**
 * The framework's own reader: `MediaMetadataRetriever`, the same thing the player reads a file's length from.
 *
 * It answers on a phone. On a desktop JVM under Robolectric its native calls are not there, and a file
 * nobody can read is a file with no tags and no length: the reader answers with nothing, and the row falls
 * back on the file's own name. A check that wants tags in its fixture files names a reader of its own (see
 * [SyncViewModel.tagSourceForChecks]).
 */
val mediaTagSource: TagSource = TagSource { file ->
    runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            FileTags(
                artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.trim().orEmpty(),
                title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.trim().orEmpty(),
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L,
            )
        } finally {
            runCatching { retriever.release() }
        }
    }.getOrNull()
}

/**
 * The tags the phone has already read, remembered.
 *
 * A file's tags are asked for once, and the answer is kept for as long as the file is the same number of
 * bytes: a file that was replaced by the next sync is a different file and is asked again, and a file that
 * is the same is not asked twice. The remembering is bounded, because a phone's library is not a fixed
 * number of files - the oldest answer goes when the newest one arrives.
 *
 * The reader is named by a function and not fixed at the start, because the app's checks name their own
 * reader once the app is standing: a check on this machine has fixture files the framework's reader cannot
 * answer for, and a seam a check can only use before the app starts is a seam a window check cannot reach.
 */
class TagCache(private val sourceOf: () -> TagSource, private val limit: Int = LIMIT) {

    private class Entry(val bytes: Long, val tags: FileTags)

    private val kept = object : LinkedHashMap<String, Entry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>): Boolean =
            size > limit
    }

    /** What this file says, read once and kept. A file that is not there answers with nothing. */
    @Synchronized
    fun tagsFor(file: File): FileTags {
        if (!file.isFile) return FileTags()
        val bytes = file.length()
        val key = file.absolutePath
        val held = kept[key]
        if (held != null && held.bytes == bytes) return held.tags
        val read = sourceOf().read(file) ?: FileTags()
        kept[key] = Entry(bytes, read)
        return read
    }

    /** Forget every answer, which is what a phone that is about to be told about new files does. */
    fun clear() = kept.clear()

    companion object {
        /** A phone's library is thousands of files; the answers kept are a screen of screens of them. */
        const val LIMIT = 4_000
    }
}
