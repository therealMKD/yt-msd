// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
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
package mkd.ytmsd.phone

import android.media.MediaMetadataRetriever
import java.io.File
import java.util.LinkedHashMap

/**
 * The words a file carries about itself, and how long it plays.
 *
 * An empty artist and title is the honest answer for a file that carries no tags - a recording pulled off
 * a YouTube download often carries nothing - and a length of `0` is the answer for a file the phone has
 * never opened. [label] is the word for what a row shows, and it never invents a name: it falls back on
 * the file's own name with its extension taken off, and on the `Artist - Title` split of that name when
 * the file's name carries a title its tags do not.
 */
data class FileTags(
    val artist: String = "",
    val title: String = "",
    val durationMs: Long = 0L,
) {

    /**
     * The words a row of the player's list shows for this file.
     *
     * Tags first and the file's own name second - the rule the desktop's renamer runs by
     * (`rename_from_metadata_dialog` in `ui/dialogs.py` reads `read_metadata_tags`, and asks
     * `_split_artist_title` of the name only when no title was found). So the name is consulted only when
     * this file carries no title, and only when its name carries the ` - ` that says a name is an artist
     * and a title: a name carrying no separator has no title to lend, and a row then says what the tags -
     * and the tags only - carry.
     *
     * `ADÉLA - Ain't In LA.mp3` with an artist tag and no title tag reads `ADÉLA - Ain't In LA`, the way
     * the same file reads on the desktop's renamer, and not the artist alone.
     */
    fun label(name: String): String {
        val stem = ChainSync.plainName(name)
        val (guessArtist, guessTitle) =
            if (title.isEmpty() && stem.contains(" - ")) splitArtistTitle(stem) else "" to ""
        val shownArtist = artist.ifEmpty { guessArtist }
        val shownTitle = title.ifEmpty { guessTitle }
        return when {
            shownArtist.isNotEmpty() && shownTitle.isNotEmpty() -> "$shownArtist - $shownTitle"
            shownTitle.isNotEmpty() -> shownTitle
            shownArtist.isNotEmpty() -> shownArtist
            else -> stem
        }
    }

    /** How long the file plays, in the words the right end of a row shows. Empty when it has no length. */
    fun durationWords(): String = Clock.words(durationMs)
}

/**
 * The best-effort `Artist - Title` split of a file's name - the phone's copy of `_split_artist_title` in
 * `GUI Source Code/yt_msd/util/text.py`, which the desktop's renamer asks the same question with.
 *
 * The name is cut at its **first** ` - `, and a name carrying none has no artist in it: the whole name is
 * the title. The first, not the last, so `ADÉLA - Ain't In LA - 192k` is ADÉLA's `Ain't In LA - 192k` and
 * not `ADÉLA - Ain't In LA`'s `192k`.
 */
internal fun splitArtistTitle(stem: String): Pair<String, String> {
    val cut = stem.indexOf(" - ")
    return if (cut < 0) "" to stem.trim()
    else stem.substring(0, cut).trim() to stem.substring(cut + 3).trim()
}

/** Asking a file what it says about itself. `null` when the file will not answer. */
fun interface TagSource {
    fun read(file: File): FileTags?
}

/** The largest tag block read off the front of a file. A tag is a few tens of kilobytes. */
private const val MAX_TAG_BYTES = 512 * 1024

/** Filling a buffer from a stream. `false` when the file is shorter than the buffer. */
private fun readFully(input: java.io.InputStream, buffer: ByteArray): Boolean {
    var filled = 0
    while (filled < buffer.size) {
        val got = input.read(buffer, filled, buffer.size - filled)
        if (got < 0) return false
        filled += got
    }
    return true
}

/** A number written in the seven bits of each of four bytes, which is how a tag block is counted. */
private fun synchsafe(bytes: ByteArray, at: Int): Int =
    ((bytes[at].toInt() and 0x7F) shl 21) or ((bytes[at + 1].toInt() and 0x7F) shl 14) or
        ((bytes[at + 2].toInt() and 0x7F) shl 7) or (bytes[at + 3].toInt() and 0x7F)

/** A number written in four ordinary bytes, which is how a frame in a v2.3 tag is counted. */
private fun plainInt(bytes: ByteArray, at: Int): Int =
    ((bytes[at].toInt() and 0xFF) shl 24) or ((bytes[at + 1].toInt() and 0xFF) shl 16) or
        ((bytes[at + 2].toInt() and 0xFF) shl 8) or (bytes[at + 3].toInt() and 0xFF)

/** Undoing the ID3v2 unsynchronisation: a `00` written after a `FF` is filler, not words. */
private fun unfiltered(bytes: ByteArray): ByteArray {
    val kept = ByteArray(bytes.size)
    var n = 0
    var at = 0
    while (at < bytes.size) {
        kept[n++] = bytes[at]
        at = if (bytes[at] == 0xFF.toByte() && at + 1 < bytes.size && bytes[at + 1] == 0.toByte()) at + 2 else at + 1
    }
    return kept.copyOf(n)
}

/**
 * The words one text frame carries, read with the encoding the frame itself declares.
 *
 * A text frame is an encoding byte and the words: `0` Latin-1, `1` UTF-16 with a byte-order mark,
 * `2` UTF-16 big-endian, `3` UTF-8, and a terminator that is not part of the word.
 */
private fun textFrame(body: ByteArray): String {
    if (body.isEmpty()) return ""
    val words = when (body[0].toInt() and 0xFF) {
        0 -> String(body, 1, body.size - 1, Charsets.ISO_8859_1)
        1 -> String(body, 1, body.size - 1, Charsets.UTF_16)
        2 -> String(body, 1, body.size - 1, Charsets.UTF_16BE)
        3 -> String(body, 1, body.size - 1, Charsets.UTF_8)
        else -> return ""
    }
    return words.trimEnd('\u0000').trim()
}

/**
 * The artist and title as a file's own ID3v2 tag spells them, read from its bytes.
 *
 * `MediaMetadataRetriever` reads a v2.4 frame's words as Latin-1 whatever the frame declares: measured on the
 * phone 2026-11-30, a `TPE1` declaring UTF-8 and carrying `ADÉLA` (`03 41 44 C3 89 4C 41`) came back as
 * `ADÃ‰LA` - the same bytes read in the wrong encoding. The words a row shows are therefore read here, with
 * the encoding each frame names, and the framework is left with what it answers well: the length.
 *
 * `null` when the file carries no ID3v2 tag - an MP4, a WAV, an MP3 with only an ID3v1 block - and the caller
 * keeps the framework's answer. A tag carrying no artist frame answers with no artist, which is what the file
 * says, and an artist taken from `TPE2`/`TP2` where there is no `TPE1` is the way `read_metadata_tags` in
 * `GUI Source Code/yt_msd/util/text.py` fills an artist from an album artist.
 */
internal fun id3TextTags(file: File): FileTags? = runCatching {
    if (!file.isFile) return@runCatching null
    java.io.FileInputStream(file).use { input ->
        val head = ByteArray(10)
        if (!readFully(input, head)) return@use null
        if (head[0] != 'I'.code.toByte() || head[1] != 'D'.code.toByte() || head[2] != '3'.code.toByte()) {
            return@use null
        }
        val version = head[3].toInt() and 0xFF
        if (version !in 2..4) return@use null
        val flags = head[5].toInt() and 0xFF
        // A v2.2 header counts its tag in one byte, and pads the rest of the header to ten bytes.
        val declared = if (version == 2) (head[6].toInt() and 0xFF).coerceAtLeast(1024) else synchsafe(head, 6)
        val block = ByteArray(declared.coerceAtMost(MAX_TAG_BYTES))
        var got = 0
        while (got < block.size) {
            val n = input.read(block, got, block.size - got)
            if (n < 0) break
            got += n
        }
        // The filling an unsynchronised tag carries is filler, not words: frames are sliced by the sizes the
        // tag records - which count the words, not the filling - and each frame's bytes have the filling out.
        val frames = block.copyOf(got)
        val filled = version >= 3 && flags and 0x80 != 0
        val short = version == 2
        var at = 0
        if (!short && flags and 0x40 != 0) {
            at = if (version == 4) synchsafe(frames, 0) else synchsafe(frames, 0) + 4
        }
        var artist = ""
        var albumArtist = ""
        var title = ""
        while (at + (if (short) 6 else 12) <= frames.size) {
            val id = String(frames, at, if (short) 3 else 4, Charsets.US_ASCII)
            if (id[0] !in 'A'..'Z') break
            val size = when {
                short -> ((frames[at + 3].toInt() and 0xFF) shl 16) or
                    ((frames[at + 4].toInt() and 0xFF) shl 8) or (frames[at + 5].toInt() and 0xFF)
                version == 4 -> synchsafe(frames, at + 4)
                else -> plainInt(frames, at + 4)
            }
            // Two flag bytes, not four: the size field's plainInt would run into the frame's own words.
            val frameFlags = if (short) 0
            else ((frames[at + 8].toInt() and 0xFF) shl 8) or (frames[at + 9].toInt() and 0xFF)
            val wordsAt = at + (if (short) 6 else 10)
            if (size < 1 || wordsAt + size > frames.size) break
            var body = frames.copyOfRange(wordsAt, wordsAt + size)
            // A v2.4 frame whose flags promise a data length indicator counts those four bytes in its size.
            if (version == 4 && frameFlags and 0x1000 != 0 && body.size >= 4) body = body.copyOfRange(4, body.size)
            val words = textFrame(
                if (filled || (version == 3 && frameFlags and 0x0080 != 0)) unfiltered(body) else body,
            )
            when (id) {
                "TIT2", "TT2" -> if (title.isEmpty()) title = words
                "TPE1", "TP1" -> if (artist.isEmpty()) artist = words
                "TPE2", "TP2" -> if (albumArtist.isEmpty()) albumArtist = words
            }
            at = wordsAt + size
        }
        FileTags(artist = artist.ifEmpty { albumArtist }, title = title)
    }
}.getOrNull()

/**
 * The framework's own reader: `MediaMetadataRetriever`, the same thing the player reads a file's length from.
 *
 * It answers on a phone. On a desktop JVM under Robolectric its native calls are not there, and a file
 * nobody can read is a file with no tags and no length: the reader answers with nothing, and the row falls
 * back on the file's own name. A check that wants tags in its fixture files names a reader of its own (see
 * [SyncViewModel.tagSourceForChecks]).
 *
 * A file carrying an ID3v2 tag has its words read from its own bytes by [id3TextTags] - the framework reads a
 * v2.4 UTF-8 frame as Latin-1 and turns `ADÉLA` into `ADÃ‰LA` - and keeps the framework's length. A file with
 * no ID3v2 tag keeps the framework's answers whole.
 */
val mediaTagSource: TagSource = TagSource { file ->
    val own = id3TextTags(file)
    val framework = runCatching {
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
    when {
        own != null -> FileTags(artist = own.artist, title = own.title, durationMs = framework?.durationMs ?: 0L)
        else -> framework
    }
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

// -- the picture inside a file -----------------------------------------------------------------
//
// The person's own file is the one cover source that cannot be wrong about its own recording. A web
// search answers the two names a file carries and can answer with somebody else's album, and the bar
// paints what it is given; the bytes inside the file are the album the person bought. So they are read
// first, before the phone's cover cache is consulted and before anything is asked of the web, and the
// chain never runs for a file that already carries its cover (see `EmbeddedCoverSource` in Artwork.kt).

/** The largest ID3v2 block a picture is looked for in. A front cover is a megabyte and more. */
private const val MAX_PICTURE_BYTES = 16 * 1024 * 1024

/** `APIC`'s own number for the front of the cover, which is the picture of an album. */
private const val FRONT_COVER_TYPE = 3

/** Asking a file for the picture it carries inside it. `null` when it carries none, or will not read. */
fun interface PictureSource {
    fun read(file: File): ByteArray?
}

/**
 * The picture one `APIC` frame (a v2.2 `PIC` frame) carries: the kind of picture it says it is, and
 * the image bytes that follow its header.
 *
 * The header is four fields of three different shapes, which is why this counts them rather than
 * splitting on a byte it hopes is a separator: an encoding byte, the MIME type - Latin-1 in v2.3/v2.4
 * whatever the encoding byte says, and three bare letters (`JPG`, `PNG`) with no terminator at all in
 * v2.2 - the picture type, and a description written in the encoding the frame declares. That
 * description is the only field with an encoding of its own, and a UTF-16 one ends in two null bytes
 * instead of one, so it is walked in code units and not bytes. Everything past it is the picture, to
 * the end of the frame.
 */
private fun pictureFrame(version: Int, body: ByteArray): Pair<Int, ByteArray>? {
    if (body.size < 5) return null
    var at = 0
    var encoding = 0
    if (version == 2) {
        at = 3
    } else {
        encoding = body[0].toInt() and 0xFF
        var end = 1
        while (end < body.size && body[end] != 0.toByte()) end++
        if (end >= body.size) return null
        at = end + 1
    }
    if (at >= body.size) return null
    val pictureType = body[at].toInt() and 0xFF
    at += 1
    if (encoding == 1 || encoding == 2) {
        while (at + 1 < body.size) {
            if (body[at] == 0.toByte() && body[at + 1] == 0.toByte()) {
                at += 2
                break
            }
            at += 2
        }
    } else {
        while (at < body.size && body[at] != 0.toByte()) at++
        at++
    }
    if (at >= body.size) return null
    return pictureType to body.copyOfRange(at, body.size)
}

/**
 * The cover a file carries inside it, read out of its own ID3v2 tag.
 *
 * This walks the same tag [id3TextTags] walks, and does not share its loop for two reasons that are
 * each worth more than the forty lines they cost: a cover is read out of a block thirty-two times the
 * size the words reader will read, and a picture's body is kept whole rather than decoded to words -
 * two functions with a lambda between them would have to pass the version, the flags and the frame
 * sizes around to say what one local walk already knows.
 *
 * A front cover wins when a file carries more than one picture, because the other kinds `APIC` names
 * are the band's logo and a screenshot of a video.
 *
 * `null` when the file carries no tag or no picture - an MP4, a FLAC, an OGG, an MP3 tagged without art
 * - and the caller keeps [mediaPictureSource]'s framework answer for those containers.
 */
internal fun id3Picture(file: File): ByteArray? = runCatching {
    if (!file.isFile) return@runCatching null
    java.io.FileInputStream(file).use { input ->
        val head = ByteArray(10)
        if (!readFully(input, head)) return@use null
        if (head[0] != 'I'.code.toByte() || head[1] != 'D'.code.toByte() || head[2] != '3'.code.toByte()) {
            return@use null
        }
        val version = head[3].toInt() and 0xFF
        if (version !in 2..4) return@use null
        val flags = head[5].toInt() and 0xFF
        val declared = if (version == 2) (head[6].toInt() and 0xFF).coerceAtLeast(1024) else synchsafe(head, 6)
        val block = ByteArray(declared.coerceAtMost(MAX_PICTURE_BYTES))
        var got = 0
        while (got < block.size) {
            val n = input.read(block, got, block.size - got)
            if (n < 0) break
            got += n
        }
        val frames = block.copyOf(got)
        val filled = version >= 3 && flags and 0x80 != 0
        val short = version == 2
        var at = 0
        if (!short && flags and 0x40 != 0) {
            at = if (version == 4) synchsafe(frames, 0) else synchsafe(frames, 0) + 4
        }
        var front: ByteArray? = null
        var other: ByteArray? = null
        while (at + (if (short) 6 else 12) <= frames.size) {
            val id = String(frames, at, if (short) 3 else 4, Charsets.US_ASCII)
            if (id[0] !in 'A'..'Z') break
            val size = when {
                short -> ((frames[at + 3].toInt() and 0xFF) shl 16) or
                    ((frames[at + 4].toInt() and 0xFF) shl 8) or (frames[at + 5].toInt() and 0xFF)
                version == 4 -> synchsafe(frames, at + 4)
                else -> plainInt(frames, at + 4)
            }
            val frameFlags = if (short) 0
            else ((frames[at + 8].toInt() and 0xFF) shl 8) or (frames[at + 9].toInt() and 0xFF)
            val wordsAt = at + (if (short) 6 else 10)
            if (size < 1 || wordsAt + size > frames.size) break
            var body = frames.copyOfRange(wordsAt, wordsAt + size)
            if (version == 4 && frameFlags and 0x1000 != 0 && body.size >= 4) body = body.copyOfRange(4, body.size)
            if (filled || (version == 3 && frameFlags and 0x0080 != 0)) body = unfiltered(body)
            if (id == "APIC" || id == "PIC") {
                pictureFrame(version, body)?.let { picture ->
                    if (other == null) other = picture.second
                    if (picture.first == FRONT_COVER_TYPE) front = picture.second
                }
            }
            at = wordsAt + size
        }
        front ?: other
    }
}.getOrNull()

/**
 * The picture a file carries, out of whichever reader answers for that container.
 *
 * An ID3v2 tag is read from the file's own bytes first, for the words reader's own reason - and
 * everything else is the framework's, because `getEmbeddedPicture` answers an MP4's `covr` atom, a FLAC
 * `PICTURE` block and an OGG `METADATA_BLOCK_PICTURE`, none of which is an ID3 frame. A file carrying
 * no picture anywhere answers with nothing, which is the answer that lets the phone go and ask the web.
 *
 * The framework half is not there on a desktop JVM under Robolectric, where its native calls do not
 * exist, so a check that wants the framework's answer names its own reader (see
 * [SyncViewModel.embeddedSourceForChecks]) and a check that wants the ID3 half proved writes an `APIC`
 * frame into its own fixture file.
 */
val mediaPictureSource: PictureSource = PictureSource { file ->
    id3Picture(file) ?: runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            retriever.embeddedPicture?.takeIf { it.isNotEmpty() }
        } finally {
            runCatching { retriever.release() }
        }
    }.getOrNull()
}

/** The picture inside the file at [path]. Nothing at all when the path names nothing. */
internal fun embeddedPictureOf(path: String): ByteArray? =
    if (path.isBlank()) null else mediaPictureSource.read(File(path))
