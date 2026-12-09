// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The album-cover cache, on a folder of this machine.
//
// The cache answers two questions, and every check here is about one of them.
//
//   The first is "is this the cover of this recording". A cover is found by two names and not by a file, so
//   the same recording played from a PC that writes `A2O Lite` and a PC that writes `a2o lite ` is the same
//   cover; a recording named by one name is not looked up at all; and a file whose tags carry no title -
//   which is the shape a YouTube downloader writes - is looked up by the words the file's own name gives it,
//   `01 - Yesterday.mp3` being the title `Yesterday` with the track number in front of it.
//
//   The second is "what is this taking up, and what is it allowed to touch". The two numbers the Settings
//   page writes beside the switch are the cache's own files counted, and the switch's off press deletes the
//   files the cache named and nothing else: the name guard is the key and the suffix the cache writes, so a
//   file in that folder that the cache did not make is not read by it, not counted by it, and not deleted by
//   it - and a folder this cache did not make keeps its own contents when its covers are taken away.
//
//   C1   the key is the two names, trimmed and lower-cased, and not the file
//   C2   a recording named by one name is not given a key, and is not asked for
//   C3   a file whose tags carry no title is looked up by its own name
//   C4   a file's own name is the words after the track number
//   C5   a name longer than a title is cut to a title, and is not used whole
//   C6   a kept cover is read back by the same two names, and names its recording
//   C7   an empty answer is not a cover and is not kept
//   C8   the cache counts the covers it is holding, and the bytes they take up
//   C9   clearing the cache frees its own bytes and leaves every file it did not write
//   C10  clearing a cache that is holding nothing frees nothing
//   C11  the name guard is a key and this cache's suffix, and nothing else
//   C12  the Settings line is made of the two numbers, and says none when there are none
//   C13  a cover with no bytes is the bar's note, and not a picture
//   C14  one recording's kept cover is taken back, and only that recording's
package mkd.ytmsd.phone

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CoverCacheTest {

    private fun folder(tag: String): File = Files.createTempDirectory(tag).toFile()

    /** A cover's bytes. A check does not need a picture, it needs bytes that are not empty. */
    private val picture = byteArrayOf(1, 2, 3, 4, 5)

    @Test
    fun `the key is the two names trimmed and lower-cased and not the file`() {
        val key = CoverCache.keyFor("A2O Lite", "Yesterday")
        assertNotNull(key)
        assertEquals(CoverCache.KEY_HEX_DIGITS, key!!.length)
        assertTrue(key.all { it in '0'..'9' || it in 'a'..'f' })
        // The same recording from two PCs is the same cover: the names are trimmed and lower-cased, so the
        // spaces and the capitals a second PC wrote are not in the key.
        assertEquals(key, CoverCache.keyFor(" a2o lite ", "YESTERDAY "))
        // And a recording is a recording: a different title, or a different artist, is a different key.
        assertNotEquals(key, CoverCache.keyFor("A2O Lite", "Today"))
        assertNotEquals(key, CoverCache.keyFor("Someone Else", "Yesterday"))
    }

    @Test
    fun `a recording named by one name is not given a key and is not asked for`() {
        assertNull(CoverCache.keyFor("", "Yesterday"))
        assertNull(CoverCache.keyFor("   ", "Yesterday"))
        assertNull(CoverCache.keyFor("A2O Lite", ""))
        // A file with no tags has a title - its own name - and still no artist, so it is not looked up.
        assertNull(CoverCache.keyFor("", "", filenameHint = "01 - Yesterday.mp3"))
        val cache = CoverCache(folder("ytmsd-cover-one-name"))
        assertNull(cache.fileFor("", "Yesterday"))
        assertNull(cache.bytesFor("A2O Lite", ""))
        assertFalse(cache.write("A2O Lite", "", picture))
        assertNull(cache.coverFor("", "Yesterday"))
    }


    @Test
    fun `a file whose tags carry no title is looked up by its own name`() {
        val byTag = CoverCache.keyFor("A2O Lite", "Yesterday")
        // A tagless file's own name is the title this phone has, so it buys the cover the title buys.
        assertEquals(byTag, CoverCache.keyFor("A2O Lite", "", filenameHint = "01 - Yesterday.mp3"))
        // A title the tags do carry wins: a file that was renamed keeps the cover its tags bought it.
        assertNotEquals(byTag, CoverCache.keyFor("A2O Lite", "Today", filenameHint = "01 - Yesterday.mp3"))
        val cache = CoverCache(folder("ytmsd-cover-name-key"))
        assertTrue(cache.write("A2O Lite", "Yesterday", picture, filenameHint = "01 - Yesterday.mp3"))
        assertArrayEquals(picture, cache.bytesFor("A2O Lite", "", filenameHint = "01 - Yesterday.mp3"))
    }

    @Test
    fun `a file's own name is the words after the track number`() {
        assertEquals("Yesterday", CoverCache.nameWords("01 - Yesterday.mp3"))
        assertEquals("Yesterday", CoverCache.nameWords("Yesterday.mp3"))
        assertEquals("Yesterday", CoverCache.nameWords("/sdcard/Music/01 - Yesterday.mp3"))
        assertEquals("Yesterday", CoverCache.nameWords("01 - Yesterday.mp4"))
        // A name with no title in it gives no title, and a cover is not looked up by nothing.
        assertEquals("", CoverCache.nameWords(""))
        assertEquals("", CoverCache.nameWords(".mp3"))
        assertNull(CoverCache.keyFor("A2O Lite", "", filenameHint = ".mp3"))
    }

    @Test
    fun `a name longer than a title is cut to a title and is not used whole`() {
        val long = "a".repeat(CoverCache.NAME_LIMIT + 20)
        assertEquals(CoverCache.NAME_LIMIT, CoverCache.nameWords(long).length)
        // The cut words are what the key is made from, so the whole name is not.
        assertEquals(
            CoverCache.keyFor("A2O Lite", "a".repeat(CoverCache.NAME_LIMIT)),
            CoverCache.keyFor("A2O Lite", "", filenameHint = long),
        )
    }

    @Test
    fun `a kept cover is read back by the same two names and names its recording`() {
        val cache = CoverCache(folder("ytmsd-cover-keep"))
        assertTrue(cache.write("A2O Lite", "Yesterday", picture))
        assertArrayEquals(picture, cache.bytesFor("a2o lite ", "Yesterday"))
        val cover = cache.coverFor("A2O Lite", "Yesterday")
        assertNotNull(cover)
        assertTrue(cover!!.isPicture)
        assertEquals("A2O Lite - Yesterday", cover.artistTitle)
        assertEquals(cache.fileFor("A2O Lite", "Yesterday")?.name, cover.key + CoverCache.SUFFIX)
        // The keeping answers with the cover to paint, so the bar has its words with its bytes.
        val kept = cache.putCover("A2O Lite", "Today", picture)
        assertNotNull(kept)
        assertTrue(kept!!.isPicture)
        assertEquals("A2O Lite - Today", kept.artistTitle)
    }

    @Test
    fun `an empty answer is not a cover and is not kept`() {
        val cache = CoverCache(folder("ytmsd-cover-empty"))
        assertFalse(cache.write("A2O Lite", "Yesterday", ByteArray(0)))
        assertNull(cache.putCover("A2O Lite", "Yesterday", ByteArray(0)))
        assertNull(cache.bytesFor("A2O Lite", "Yesterday"))
        assertEquals(0, cache.coverCount())
        assertEquals(0L, cache.bytesUsed())
    }

    @Test
    fun `the cache counts the covers it is holding and the bytes they take up`() {
        val cache = CoverCache(folder("ytmsd-cover-count"))
        assertEquals(0, cache.coverCount())
        assertEquals(0L, cache.bytesUsed())
        assertTrue(cache.write("A2O Lite", "One", ByteArray(3)))
        assertTrue(cache.write("A2O Lite", "Two", ByteArray(4)))
        assertEquals(2, cache.coverCount())
        assertEquals(7L, cache.bytesUsed())
        assertEquals(CoverCache.albumArtCacheLine(2, 7L), cache.wordsForReadout())
    }

    @Test
    fun `clearing the cache frees its own bytes and leaves every file it did not write`() {
        val root = folder("ytmsd-cover-clear")
        val cache = CoverCache(root)
        cache.write("A2O Lite", "One", ByteArray(3))
        cache.write("A2O Lite", "Two", ByteArray(4))
        // A file that is not this cache's at all, and a file that is this cache's key with another suffix.
        val foreign = File(root, "keepme.txt").apply { writeBytes(byteArrayOf(1, 1, 1, 1, 1)) }
        val almostAKey = File(root, "0".repeat(CoverCache.KEY_HEX_DIGITS) + ".txt")
            .apply { writeBytes(byteArrayOf(9)) }
        assertEquals(7L, cache.clear())
        assertEquals(0, cache.coverCount())
        assertEquals(0L, cache.bytesUsed())
        assertTrue(foreign.exists())
        assertTrue(almostAKey.exists())
        // A folder this cache did not make keeps its own contents, and its own name.
        assertTrue(root.exists())
    }

    @Test
    fun `clearing a cache that is holding nothing frees nothing`() {
        val root = folder("ytmsd-cover-clear-empty")
        val cache = CoverCache(root)
        assertEquals(0L, cache.clear())
        assertEquals(0, cache.coverCount())
        assertEquals("No covers cached.", cache.wordsForReadout())
        // The folder is not made by a clearing, so a phone that has never fetched a cover has no folder.
        assertFalse(root.exists())
    }

    @Test
    fun `one recording's kept cover is taken back and only that recording's`() {
        // A chain's copy of a recording arrives carrying its own cover, and from that moment a web answer
        // about the same recording is the same picture twice on the phone. Taking it back is the whole of
        // the reclaiming, and it is asked for by the two names - so taking one recording's cover back must
        // leave every other recording's alone, and leave anything the cache did not write alone as well.
        val root = folder("ytmsd-cover-drop")
        val cache = CoverCache(root)
        cache.write("A2O Lite", "Yesterday", ByteArray(3))
        cache.write("A2O Lite", "Today", ByteArray(4))
        val foreign = File(root, "keepme.txt").apply { writeBytes(byteArrayOf(1, 1, 1, 1, 1)) }
        assertEquals("the kept cover's own bytes, and nobody else's", 3L, cache.drop("A2O Lite", "Yesterday"))
        assertNull("the same two names, spelled the second PC's way, find nothing now",
            cache.bytesFor("a2o lite ", "yesterday"))
        assertEquals("the other recording is still kept", 1, cache.coverCount())
        assertEquals(4L, cache.bytesUsed())
        assertTrue("a file this cache did not write is not this cache to delete", foreign.exists())
        // Asking twice is not twice the freeing: the second asking finds nothing kept and says nought.
        assertEquals(0L, cache.drop("A2O Lite", "Yesterday"))
        // A recording named by one name has no key, so there is no file a drop of it could reach - which
        // is the guard every other path in this class runs through, keeping its promise here too.
        assertEquals(0L, cache.drop("", "Yesterday"))
        assertEquals(0L, cache.drop("A2O Lite", ""))
    }

    @Test
    fun `the name guard is a key and this cache's suffix and nothing else`() {
        val key = CoverCache.keyFor("A2O Lite", "Yesterday")!!
        assertTrue(CoverCache.isCacheEntry("$key${CoverCache.SUFFIX}"))
        assertFalse(CoverCache.isCacheEntry("$key.png"))
        assertFalse(CoverCache.isCacheEntry(key))
        assertFalse(CoverCache.isCacheEntry("01 - Yesterday.mp3"))
        assertFalse(CoverCache.isCacheEntry(key.uppercase() + CoverCache.SUFFIX))
        assertFalse(CoverCache.isCacheEntry("0".repeat(CoverCache.KEY_HEX_DIGITS - 1) + CoverCache.SUFFIX))
        assertFalse(CoverCache.isCacheEntry("0".repeat(CoverCache.KEY_HEX_DIGITS + 1) + CoverCache.SUFFIX))
        assertFalse(CoverCache.isCacheEntry("g".repeat(CoverCache.KEY_HEX_DIGITS) + CoverCache.SUFFIX))
    }

    @Test
    fun `the settings line is made of the two numbers and says none when there are none`() {
        assertEquals("No covers cached.", CoverCache.albumArtCacheLine(0, 0L))
        assertEquals("No covers cached.", CoverCache.albumArtCacheLine(0, 5_000L))
        assertEquals(
            "1 cover(s), " + FileSize.words(1024L) + " on this phone.",
            CoverCache.albumArtCacheLine(1, 1024L),
        )
        assertTrue(CoverCache.albumArtCacheLine(3, 123_456L).startsWith("3 cover(s), "))
        assertTrue(CoverCache.albumArtCacheLine(3, 123_456L).endsWith(" on this phone."))
    }

    @Test
    fun `a cover with no bytes is the bar's note and not a picture`() {
        val note = Cover(artist = "A2O Lite", title = "Yesterday")
        assertFalse(note.isPicture)
        assertEquals("A2O Lite - Yesterday", note.artistTitle)
        assertEquals(CoverCache.keyFor("A2O Lite", "Yesterday"), note.key)
        // A recording with no artist is named by its title alone, which is the bar's other line.
        assertEquals("Yesterday", Cover(artist = "", title = "Yesterday").artistTitle)
        // A cover named by nothing is a cover no cache can be asked for.
        assertNull(Cover().key)
        assertFalse(Cover().isPicture)
        // The words the bar writes go with the bytes, and do not change them.
        val painted = Cover(picture, "A", "B").withWords("A2O Lite", "Yesterday")
        assertArrayEquals(picture, painted.bytes)
        assertEquals("A2O Lite - Yesterday", painted.artistTitle)
        // A cover that has not changed is the same cover, which is what keeps a bar from repainting.
        assertEquals(Cover(picture, "A", "B"), Cover(picture.copyOf(), "A", "B"))
        assertNotEquals(Cover(picture, "A", "B"), Cover(picture, "A", "C"))
    }
}

