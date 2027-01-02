// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The album covers this phone has fetched, kept under the artist and the title they were fetched for.
// The cache is the reason a cover shows at all.
package mkd.ytmsd.phone

import java.io.File
import java.security.MessageDigest

/**
 * The covers this phone is holding, in [folder].
 * [bytesFor] is the cache's answer and [write] is the cache's keeping;
 */
class CoverCache(private val folder: File) {

    /** Where this recording's cover would be kept, or null when the names cannot name a recording. */
    fun fileFor(artist: String, title: String, filenameHint: String = ""): File? =
        keyFor(artist, title, filenameHint)?.let { File(folder, "$it$SUFFIX") }

    /** The kept bytes for a recording, and null when this phone is not holding them. */
    fun bytesFor(artist: String, title: String, filenameHint: String = ""): ByteArray? {
        val file = fileFor(artist, title, filenameHint) ?: return null
        // The name guard, read on the way in as well as on the way out: a file that is not this cache's
        // own name is not opened, whatever it turns out to be.
        if (!isCacheEntry(file.name) || !file.isFile) return null
        return file.readBytes()
    }

    /** Keep a fetched cover. An empty answer is not a cover and is not kept. */
    fun write(artist: String, title: String, bytes: ByteArray, filenameHint: String = ""): Boolean {
        val file = fileFor(artist, title, filenameHint) ?: return false
        if (bytes.isEmpty()) return false
        if (!folder.mkdirs() && !folder.isDirectory) return false
        file.writeBytes(bytes)
        return true
    }

    /**
     * The kept cover for a recording, in the shape the bar paints: the bytes and the two names they were
     * kept under, so a cover that came out of the cache names its recording in the bar with no tag read.
     */
    fun coverFor(artist: String, title: String, filenameHint: String = ""): Cover? =
        bytesFor(artist, title, filenameHint)?.let { Cover(it, artist, title) }

    /** Keep a fetched cover, and answer with the cover to paint, or null when it was not kept. */
    fun putCover(artist: String, title: String, bytes: ByteArray, filenameHint: String = ""): Cover? =
        if (write(artist, title, bytes, filenameHint)) Cover(bytes, artist, title) else null

    /**
     * Take one recording's kept cover away, and say how many bytes that freed - nought when there was
     * nothing kept for it.
     */
    fun drop(artist: String, title: String, filenameHint: String = ""): Long {
        val file = fileFor(artist, title, filenameHint) ?: return 0L
        if (!isCacheEntry(file.name) || !file.isFile) return 0L
        val freed = file.length()
        return if (file.delete()) freed else 0L
    }

    /** The bytes this cache is holding. */
    fun bytesUsed(): Long = entries().sumOf { it.length() }

    /** How many covers that is. */
    fun coverCount(): Int = entries().size

    /**
     * Take the kept covers away, and say how many bytes that freed.
     * This is what turning the setting off does.
     */
    fun clear(): Long {
        var freed = 0L
        for (file in entries()) {
            freed += file.length()
            file.delete()
        }
        folder.delete()
        return freed
    }

    /** The Settings page's line beside the switch, in the app's own words for bytes. */
    fun wordsForReadout(): String = albumArtCacheLine(coverCount(), bytesUsed())

    /** This cache's own files, in a stable order. Nothing else in the folder is ever read. */
    private fun entries(): List<File> =
        folder.list()?.filter { isCacheEntry(it) }?.sorted()?.map { File(folder, it) } ?: emptyList()

    companion object {

        /** The folder under the app's own files the covers live in. */
        const val FOLDER_NAME = "album-covers"

        /** What a kept cover is written as. */
        const val SUFFIX = ".jpg"

        /**
         * The Settings page's line about the cache, from the two numbers the view model publishes.
         * Written from the numbers and not off the folder: the folder is scanned on the view model's
         * own thread, and the window paints the line with what it is handed.
         */
        fun albumArtCacheLine(covers: Int, bytes: Long): String =
            if (covers == 0) "No covers cached."
            else "$covers cover(s), " + FileSize.words(bytes) + " on this phone."

        /** The length of this cache's own key: a SHA-1, written in hex. */
        const val KEY_HEX_DIGITS = 40

        /**
         * The longest a file's own name is allowed to be when it is the name a cover is looked up by.
         * A title longer than this is a file name and not a title; a cover is looked up by the title,
         * so a name longer than this names no recording.
         */
        const val NAME_LIMIT = 48

        /**
         * The title a file's own name gives a cover: the part after the first ` - ` when a downloader
         * wrote the track number in front of the title (`01 - Yesterday.mp3`), and the name whole when
         * it did not, cut to [NAME_LIMIT].
         * Used only when the recording's tags carry no title (see [keyFor]).
         */
        fun nameWords(filenameHint: String): String {
            val stem = filenameHint.substringAfterLast('/').substringBeforeLast('.').trim()
            val cut = stem.indexOf(" - ")
            val words = if (cut >= 0) stem.substring(cut + 3) else stem
            return words.trim().take(NAME_LIMIT)
        }

        /**
         * The key a recording's cover is kept under: the artist and the title, trimmed and
         * lower-cased, in SHA-1 hex.
         * Trimmed and lower-cased so `A2O Lite` and `a2o lite ` are the same recording, which is what
         * a person who played it from two PCs is asking for.
         */
        fun keyFor(artist: String, title: String, filenameHint: String = ""): String? {
            val who = artist.trim()
            val what = title.trim().ifEmpty { nameWords(filenameHint) }
            if (who.isEmpty() || what.isEmpty()) return null
            val digest = MessageDigest.getInstance("SHA-1")
                .digest("$who\n$what".lowercase().toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        }

        /** Whether a file name is one this cache wrote - the guard every read, count and delete runs through. */
        fun isCacheEntry(name: String): Boolean =
            name.length == KEY_HEX_DIGITS + SUFFIX.length &&
                name.endsWith(SUFFIX) &&
                name.substring(0, KEY_HEX_DIGITS).all { it in '0'..'9' || it in 'a'..'f' }
    }
}

/**
 * A cover, and the recording it is the cover of: the picture's bytes, the artist, and the title.
 * The bytes are the Cover Art Archive's 250 px picture exactly as it arrived.
 */
class Cover(
    val bytes: ByteArray = ByteArray(0),
    val artist: String = "",
    val title: String = "",
) {
    /** This cover's own key, or null when its names name no recording. */
    val key: String? get() = CoverCache.keyFor(artist, title)

    /** Whether this is a picture. Words with no bytes are the bar's note, not a cover. */
    val isPicture: Boolean get() = bytes.isNotEmpty()

    /** The recording, in the words the bar writes it in. */
    val artistTitle: String get() = if (artist.isBlank()) title else "$artist - $title"

    /** This cover, named by the words the bar writes it in: the artist, and the title. */
    fun withWords(artistWords: String, titleWords: String): Cover = Cover(bytes, artistWords, titleWords)

    // Equal by the bytes and the names, so a StateFlow does not repaint a cover that has not changed.
    override fun equals(other: Any?): Boolean =
        other is Cover && bytes.contentEquals(other.bytes) && artist == other.artist && title == other.title

    override fun hashCode(): Int = (bytes.contentHashCode() * 31 + artist.hashCode()) * 31 + title.hashCode()
}
