// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// What a file's own tag says, read from its bytes.
package mkd.ytmsd.phone

import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Test

class TagsTest {

    @JvmField
    @Rule
    val files = TemporaryFolder()

    /** Four bytes carrying a number in their seven low bits each, the way a tag block counts itself. */
    private fun synchsafe(n: Int): ByteArray = byteArrayOf(
        ((n shr 21) and 0x7F).toByte(),
        ((n shr 14) and 0x7F).toByte(),
        ((n shr 7) and 0x7F).toByte(),
        (n and 0x7F).toByte(),
    )

    /** Four ordinary big-endian bytes, the way a frame in a v2.3 tag counts itself. */
    private fun plain(n: Int): ByteArray = byteArrayOf(
        (n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte(),
    )

    /** A v2.3 or v2.4 tag: the ten-byte header, then each frame with its two flag bytes. */
    private fun tag(
        version: Int,
        frames: List<Triple<String, ByteArray, Int>>,
        unsync: Boolean = false,
        flags: Int = 0,
    ): ByteArray {
        val body = ByteArrayOutputStream()
        for ((id, data, frameFlags) in frames) {
            body.write(id.toByteArray())
            body.write(if (version == 4) synchsafe(data.size) else plain(data.size))
            body.write(byteArrayOf((frameFlags shr 8).toByte(), (frameFlags and 0xFF).toByte()))
            body.write(data)
        }
        val bytes = body.toByteArray()
        val head = byteArrayOf(
            'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), version.toByte(), 0,
            ((if (unsync) 0x80 else 0) or flags).toByte(),
        )
        return head + synchsafe(bytes.size) + bytes
    }

    /** A v2.2 tag: a ten-byte header carrying its size in one byte, three-letter frame ids, no flags. */
    private fun tag22(frames: List<Pair<String, ByteArray>>): ByteArray {
        val body = ByteArrayOutputStream()
        for ((id, data) in frames) {
            body.write(id.toByteArray())
            body.write(byteArrayOf((data.size shr 16).toByte(), (data.size shr 8).toByte(), data.size.toByte()))
            body.write(data)
        }
        val bytes = body.toByteArray()
        val head = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 2, 0, 0, bytes.size.toByte())
        return head + ByteArray(3) + bytes
    }

    private fun utf8(text: String): ByteArray = byteArrayOf(3) + text.toByteArray() + 0

    private fun latin1(text: String): ByteArray =
        byteArrayOf(0) + text.toByteArray(Charsets.ISO_8859_1) + 0

    private fun utf16(text: String): ByteArray =
        byteArrayOf(1, 0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE) + byteArrayOf(0, 0)

    private fun fileOf(name: String, bytes: ByteArray): File =
        File(files.newFolder(), name).apply { writeBytes(bytes) }

    @Test
    fun `a v23 tag's album frame is read with the artist and the title`() {
        val file = fileOf(
            "tagged.mp3",
            tag(
                3,
                listOf(
                    Triple("TPE1", utf8("ADÉLA"), 0),
                    Triple("TIT2", utf8("Ain't In LA"), 0),
                    Triple("TALB", utf8("ADÉLA"), 0),
                ),
            ),
        )
        val tags = id3TextTags(file)!!
        assertEquals("ADÉLA", tags.artist)
        assertEquals("Ain't In LA", tags.title)
        assertEquals("ADÉLA", tags.album)
    }

    @Test
    fun `a v22 tag's album frame is read, and a tag that names no album says nothing`() {
        val named = fileOf("tagged.mp3", tag22(listOf("TT2" to utf16("MałGoś"), "TAL" to utf16("Mountains"))))
        assertEquals("Mountains", id3TextTags(named)!!.album)
        val silent = fileOf("plain.mp3", tag22(listOf("TT2" to utf16("MałGoś"))))
        assertEquals("a file that does not say what album it came off says nothing, and says nothing badly",
            "", id3TextTags(silent)!!.album)
    }

    @Test
    fun `a v24 tag's UTF-8 words are read as the letters they mean`() {
        // The phone's own copy of `ADÉLA - Ain't In LA.mp3` carries this artist frame: 03 41 44 C3 89 4C 41 00.
        val artist = byteArrayOf(3, 0x41, 0x44, 0xC3.toByte(), 0x89.toByte(), 0x4C, 0x41, 0)
        val file = fileOf(
            "tagged.mp3",
            tag(4, listOf(Triple("TPE1", artist, 0), Triple("TIT2", utf8("Ain't In LA"), 0))),
        )
        val tags = id3TextTags(file)!!
        assertEquals("ADÉLA", tags.artist)
        assertEquals("Ain't In LA", tags.title)
        // The trap these bytes fall into - the framework's Latin-1 answer, printed on the phone as `ADÃ‰LA`.
        assertEquals("ADÃLA", String(artist, 1, 6, Charsets.ISO_8859_1))
    }

    @Test
    fun `a v23 tag's UTF-16 words are read with the byte-order mark`() {
        val file = fileOf(
            "tagged.mp3",
            tag(3, listOf(Triple("TPE1", utf16("ADÉLA"), 0), Triple("TIT2", utf16("Ain't In LA"), 0))),
        )
        val tags = id3TextTags(file)!!
        assertEquals("ADÉLA", tags.artist)
        assertEquals("Ain't In LA", tags.title)
    }

    @Test
    fun `a Latin-1 tag is read as Latin-1`() {
        val file = fileOf(
            "tagged.mp3",
            tag(3, listOf(Triple("TPE1", latin1("ADÉLA"), 0), Triple("TIT2", latin1("Marijuana"), 0))),
        )
        val tags = id3TextTags(file)!!
        assertEquals("ADÉLA", tags.artist)
        assertEquals("Marijuana", tags.title)
    }

    @Test
    fun `a v22 tag with three-letter frame ids is read`() {
        val file = fileOf("tagged.mp3", tag22(listOf("TP1" to latin1("ADÉLA"), "TT2" to utf16("MałGoś"))))
        val tags = id3TextTags(file)!!
        assertEquals("ADÉLA", tags.artist)
        assertEquals("MałGoś", tags.title)
    }

    @Test
    fun `a v24 frame carrying a data length indicator is read past it`() {
        // The frame flag promises four bytes counting the words before them.
        val data = synchsafe(utf8("ADÉLA").size) + utf8("ADÉLA")
        val file = fileOf("tagged.mp3", tag(4, listOf(Triple("TPE1", data, 0x1000))))
        assertEquals("ADÉLA", id3TextTags(file)!!.artist)
    }

    @Test
    fun `an unsynchronised tag is read with its filler taken out`() {
        // `aÿb` in Latin-1 is 61 FF 62; unsynchronisation writes a 00 after the FF.
        val filled = byteArrayOf(0, 0x61, 0xFF.toByte(), 0, 0x62)
        val file = fileOf("tagged.mp3", tag(3, listOf(Triple("TPE1", filled, 0)), unsync = true))
        assertEquals("aÿb", id3TextTags(file)!!.artist)
    }

    @Test
    fun `an album artist stands in for an artist the file does not name`() {
        val file = fileOf(
            "tagged.mp3",
            tag(3, listOf(Triple("TPE2", latin1("ADÉLA"), 0), Triple("TIT2", latin1("Marijuana"), 0))),
        )
        assertEquals("ADÉLA", id3TextTags(file)!!.artist)
    }

    @Test
    fun `a tag behind an extended header is read past it`() {
        val frames = tag(3, listOf(Triple("TPE1", latin1("ADÉLA"), 0)))
        val body = frames.copyOfRange(10, frames.size)
        val extended = plain(4) + ByteArray(4) // a v2.3 extended header counts itself out
        val head = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0x40)
        val file = fileOf("tagged.mp3", head + synchsafe(extended.size + body.size) + extended + body)
        assertEquals("ADÉLA", id3TextTags(file)!!.artist)
    }

    @Test
    fun `a file carrying no tag is a file whose words come from elsewhere`() {
        val file = fileOf("plain.mp3", byteArrayOf(0xFF.toByte(), 0xFB.toByte()) + ByteArray(64))
        assertNull(id3TextTags(file))
    }

    @Test
    fun `a tag carrying no words leaves the row the file's own name`() {
        val file = fileOf("tagged.mp3", tag(4, listOf(Triple("TCON", utf8("Other"), 0))))
        val tags = id3TextTags(file)!!
        assertEquals("", tags.artist)
        assertEquals("", tags.title)
        assertEquals(0L, tags.durationMs)
        assertEquals("ADÉLA - Marijuana", tags.label("ADÉLA - Marijuana.mp3"))
    }

    @Test
    fun `the words read from a file's own bytes follow the renamer's rule`() {
        // An artist tag and no title tag: the renamer asks the name for the title, and the row says both.
        val file = fileOf("tagged.mp3", tag(4, listOf(Triple("TPE1", utf8("ADÉLA"), 0))))
        val tags = mediaTagSource.read(file)!!
        assertEquals("ADÉLA", tags.artist)
        assertEquals("", tags.title)
        assertEquals("ADÉLA - Ain't In LA", tags.label("ADÉLA - Ain't In LA.mp3"))
        // What the framework's Latin-1 answer would have shown on the row, from these very bytes.
        assertEquals("ADÃ‰LA - Ain't In LA", FileTags("ADÃ‰LA", "Ain't In LA").label("ADÉLA - Ain't In LA.mp3"))
    }

    // -- The picture inside the file, which is the cover the phone uses before it asks anyone ------

    /** The bytes a cover is written as in these checks: any bytes at all, since nothing decodes them. */
    private val cover: ByteArray = ByteArray(400) { (it % 251).toByte() }

    /**
     * An `APIC` frame's body: the encoding the description is written in, the MIME type, the kind of
     * picture, the description, and then the picture itself to the end of the frame.
     */
    private fun apic(
        kind: Int,
        bytes: ByteArray = cover,
        mime: String = "image/jpeg",
        description: String = "",
        encoding: Int = 0,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(encoding)
        out.write(mime.toByteArray(Charsets.ISO_8859_1))
        out.write(0)
        out.write(kind)
        if (encoding == 1 || encoding == 2) {
            out.write(description.toByteArray(Charsets.UTF_16LE))
            out.write(byteArrayOf(0, 0))
        } else {
            out.write(description.toByteArray(Charsets.ISO_8859_1))
            out.write(0)
        }
        out.write(bytes)
        return out.toByteArray()
    }

    /** A v2.2 `PIC` frame's body: three letters of image format, the kind, a Latin-1 description, the bytes. */
    private fun pic(kind: Int, bytes: ByteArray = cover, description: String = ""): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("JPG".toByteArray(Charsets.US_ASCII))
        out.write(kind)
        out.write(description.toByteArray(Charsets.ISO_8859_1))
        out.write(0)
        out.write(bytes)
        return out.toByteArray()
    }

    @Test
    fun `a cover written into a tag is read out of it, whole and unchanged`() {
        val file = fileOf(
            "with-art.mp3",
            tag(3, listOf(Triple("TPE1", latin1("ADÉLA"), 0), Triple("APIC", apic(3), 0))),
        )
        assertArrayEquals("the picture the file carries is not the picture that came back", cover, id3Picture(file))
    }

    @Test
    fun `a cover written the way this program writes one is read back whole`() {
        // The desktop's own `write_art` (in `audio/artwork.py`) writes exactly this shape: an ID3v2.3
        // tag, a UTF-8 encoding byte, `image/jpeg`, the kind of the front of the cover, and a
        // description of nothing at all.
        val file = fileOf("desktop-written.mp3", tag(3, listOf(Triple("APIC", apic(3, encoding = 3), 0))))
        assertArrayEquals("the cover the desktop writes is not the cover the phone reads", cover, id3Picture(file))
    }

    @Test
    fun `the front of the cover is the picture taken when a tag carries more than one`() {
        // A band's logo and a screenshot of a video are pictures too, and `APIC` says which is which: 3
        // is the front of the cover, which is the picture of an album, and the bar paints that one.
        val front = ByteArray(300) { (it % 97).toByte() }
        val logo = ByteArray(220) { (it % 31).toByte() }
        val file = fileOf(
            "two-pictures.mp3",
            tag(4, listOf(Triple("APIC", apic(6, logo), 0), Triple("APIC", apic(3, front), 0))),
        )
        assertArrayEquals("a kind that is not the front was taken instead", front, id3Picture(file))
    }

    @Test
    fun `a UTF-16 description is walked past, and not painted as the top of the picture`() {
        // Two null bytes end a UTF-16 description and one ends a Latin-1 one, which is why the reader
        // counts code units here instead of bytes: cut one byte short, and the picture starts a byte
        // late.
        val file = fileOf(
            "described.mp3",
            tag(4, listOf(Triple("APIC", apic(3, description = "The front", encoding = 1), 0))),
        )
        assertArrayEquals(cover, id3Picture(file))
    }

    @Test
    fun `a v22 PIC frame names its image format in three letters and stops there`() {
        val file = fileOf("old-tag.mp3", tag22(listOf("PIC" to pic(3, description = "Front"))))
        assertArrayEquals(cover, id3Picture(file))
    }

    @Test
    fun `a tagged file with no picture has no picture of its own, and a file with no tag has none`() {
        val words = fileOf("words-only.mp3", tag(4, listOf(Triple("TIT2", utf8("Yesterday"), 0))))
        assertNull("a tag of words alone is not a picture", id3Picture(words))
        val bare = fileOf("plain.mp3", byteArrayOf(0xFF.toByte(), 0xFB.toByte()) + ByteArray(64))
        assertNull("a file with no tag at all is not a picture either", id3Picture(bare))
        assertNull("and no file, at no path, answers with a picture", id3Picture(File(files.root, "nope.mp3")))
    }

    @Test
    fun `the picture inside a file is asked of the reader that answers for that container`() {
        // The ID3 half is read from the bytes here; an MP4, a FLAC or an OGG is the framework's, and
        // its native calls do not exist on this machine's JVM - which is exactly the case the phone's
        // own chain steps over, and the reason a check names its own source (see SyncViewModel).
        val file = fileOf(
            "with-art.mp3",
            tag(4, listOf(Triple("APIC", apic(3), 0), Triple("TIT2", utf8("Yesterday"), 0))),
        )
        assertArrayEquals("the framework was asked first for a file this reader knows", cover, mediaPictureSource.read(file))
        assertNull(
            "a file with nothing in it answers with nothing, which is what sends the phone to the web",
            mediaPictureSource.read(fileOf("bare.mp3", tag(4, listOf(Triple("TIT2", utf8("Yesterday"), 0))))),
        )
        assertNull("and a path that names nothing is not read at all", embeddedPictureOf(""))
    }
}
