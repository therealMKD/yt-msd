// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The album covers this phone has fetched, kept under the artist and the title they were fetched for.
//
// The cache is the reason a cover shows at all. The picture is on the public web, the request for it takes a
// second, and a phone in a car with no signal has neither the second nor the web: a bar that asks every time a
// track starts is a bar that shows nothing on the tracks a person is actually listening to. So the picture is
// kept the first time it is fetched, and a track the phone has played before paints the moment it starts.
//
// The key is the artist and the title, and not the file. The app has no album tag to work from - a chain's
// files are named and tagged for the chain's own reasons, and nothing in the desktop writes an album name -
// so the two names a cover has to be found by are the two the app is certain of. And they are the right two:
// the same recording on two PCs, kept in two shapes (a chain's 320k copy and its 128k copy are two files with
// two sets of bytes), is one cover. A cache keyed on the file's name, its path, or its bytes would fetch the
// same picture twice, and the app has three of those things per track.
//
// There is no size limit and no expiry. A front image is fetched at the Cover Art Archive's 250 px size, which
// is some tens of kilobytes, so a thousand covers are tens of megabytes on a phone that has gigabytes, and a
// cache that threw covers away to stay under a number the person never asked for would be a cache making the
// covers not show. What the person is given instead is the setting's own answer with one switch on it - cache
// them, or do not - and the number the covers are taking up, written next to the switch, so the size of the
// thing is a number they can see and not a limit they are given. Turning the switch off clears the cache: a
// person who says "do not keep covers" is a person who does not want the ones already kept either.
//
// The name guard is the copy cache's rule, kept here for the same reason (see
// docs/voice-2026-12-02-phone-copy-cache.md): clearing the covers is a delete, and a delete that runs over a
// folder by pattern can reach a file the app did not make. Only files this cache named are ever opened,
// written, counted, or deleted, and a name this cache did not write is not this cache's business.
package mkd.ytmsd.phone

import java.io.File
import java.security.MessageDigest

/**
 * The covers this phone is holding, in [folder].
 *
 * [bytesFor] is the cache's answer and [write] is the cache's keeping; [bytesUsed] and [coverCount] are the
 * number the Settings page writes beside the switch; [clear] is what turning the switch off does; and [drop]
 * takes one recording's kept cover back the moment the file itself turns out to carry its own picture.
 */
class CoverCache(private val folder: File) {

    /** Where this recording's cover would be kept, or null when the names cannot name a recording. */
    fun fileFor(artist: String, title: String, filenameHint: String = ""): File? =
        keyFor(artist, title, filenameHint)?.let { File(folder, "$it$SUFFIX") }

    /** The kept bytes for a recording, and null when this phone is not holding them. */
    fun bytesFor(artist: String, title: String, filenameHint: String = ""): ByteArray? {
        val file = fileFor(artist, title, filenameHint) ?: return null
        // The name guard, read on the way in as well as on the way out: a file that is not this cache's own
        // name is not opened, whatever it turns out to be.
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
     *
     * A file that carries its own picture has no further use for a web answer about the same recording:
     * the bytes are already inside the file the phone is playing, and a kept cover beside it is the same
     * picture twice on the phone - twice the space, and a bigger number on the line beside the switch
     * than the switch is asking about. [SyncViewModel.coverAsk] calls this the moment a file's own cover
     * answers, which is also the moment the phone knows the kept copy is redundant: nothing else does.
     *
     * The name guard runs here as it runs everywhere else in this class - see [clear]. A file in this
     * folder that this cache did not write is not deleted by it.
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
     *
     * This is what turning the setting off does. It deletes the files this cache named and nothing else: the
     * names are 40 hex digits and the suffix this cache writes (see [isCacheEntry]), so a file in this folder
     * that this cache did not make is not opened by it and is not deleted by it, and the folder is removed only
     * when it is empty, which is the way a folder this cache did not make keeps its own contents.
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
         *
         * Written from the numbers and not off the folder: the folder is scanned on the view model's own
         * thread, and the window paints the line with what it is handed. A window that read the folder to
         * write a label is a window that stops on a disk to write a label.
         */
        fun albumArtCacheLine(covers: Int, bytes: Long): String =
            if (covers == 0) "No covers cached."
            else "$covers cover(s), " + FileSize.words(bytes) + " on this phone."

        /** The length of this cache's own key: a SHA-1, written in hex. */
        const val KEY_HEX_DIGITS = 40

        /**
         * The longest a file's own name is allowed to be when it is the name a cover is looked up by. A title
         * longer than this is a file name and not a title; a cover is looked up by the title, so a name longer
         * than this names no recording.
         */
        const val NAME_LIMIT = 48

        /**
         * The title a file's own name gives a cover: the part after the first ` - ` when a downloader wrote the
         * track number in front of the title (`01 - Yesterday.mp3`), and the name whole when it did not, cut to
         * [NAME_LIMIT]. Used only when the recording's tags carry no title (see [keyFor]).
         */
        fun nameWords(filenameHint: String): String {
            val stem = filenameHint.substringAfterLast('/').substringBeforeLast('.').trim()
            val cut = stem.indexOf(" - ")
            val words = if (cut >= 0) stem.substring(cut + 3) else stem
            return words.trim().take(NAME_LIMIT)
        }

        /**
         * The key a recording's cover is kept under: the artist and the title, trimmed and lower-cased, in
         * SHA-1 hex. Trimmed and lower-cased so `A2O Lite` and `a2o lite ` are the same recording, which is
         * what a person who played it from two PCs is asking for.
         *
         * A cover is found by two names, so a recording named by one name is a recording no cover can be found
         * for, and is not given a key: a cache keyed on an empty name is a pile of covers sitting under a key
         * the files that have no artist will never ask for.
         *
         * The title is the recording's tag. A file whose tags carry no title is a file a downloader wrote
         * without them, and its own name is the only title this phone has; [filenameHint] is that name, read
         * through [nameWords], and it is used only when the tag is empty, so a file that was renamed keeps the
         * cover its tags bought it.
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
 *
 * The bytes are the Cover Art Archive's 250 px picture exactly as it arrived. The two names are what the
 * bar's own line is made of, and they are carried with the bytes for one reason: the bar has to name the
 * recording it is painting, both in the words it writes under the picture and in the words it says out loud,
 * and the names a cover was fetched for are the only names that are known to be the recording's - a file's
 * tags, which the bar's line is built from, are not read on the way a cover arrives, and a cover that arrives
 * out of the web for a file with no tags is a cover whose recording only the fetch knows.
 *
 * A cover with no bytes is the answer a lookup gave when it found nothing. The bar keeps the names in that
 * case, because the words it writes then are "No cover for Yesterday" and not "No cover", which is what a
 * person whose phone has no signal wants to know.
 *
 * The key is [CoverCache.keyFor] on the two names, so the cover that the bar paints is kept under the same
 * key it is read back by; see [CoverCache] for the words the key is made from.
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

