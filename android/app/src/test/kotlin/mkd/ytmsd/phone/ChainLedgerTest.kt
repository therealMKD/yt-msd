// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone, checks).
//
// The phone's own record of what it pulled, read the way a sync reads it. A chain's folder is a copy of a
// host's folder, and the only way the phone knows that is the record it keeps beside the files (see
// [ChainLedger]): the host's checksum and size for each recording at the moment it was asked for, the number
// of bytes that landed, the shape they were asked for in, and the recipe the host made them with. These are
// the checks for that file - that it comes back the same, that it survives being unreadable, and that nothing
// else on the phone ever sees it.
package mkd.ytmsd.phone

import dev.ytmsd.protocol.Protocol
import dev.ytmsd.protocol.Transfer
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ChainLedgerTest {

    private lateinit var folder: File

    @Before
    fun aChainFolderWithTwoRecordingsInIt() {
        folder = Files.createTempDirectory("ytmsd-chain-ledger").toFile()
        File(folder, "one.mp3").writeBytes(ByteArray(36))
        File(folder, "two.mp3").writeBytes(ByteArray(43))
    }

    @After
    fun theFolderIsTakenAway() {
        folder.deleteRecursively()
    }

    /** A ledger with one recording in it, as a sync writes it: the host's row, the bytes, the shape, the recipe. */
    private fun oneRecord(quality: String = Protocol.PULL_PROFILE_96K, copyRev: Int = Protocol.COPY_REV) =
        ChainLedger(mutableMapOf()).apply {
            record("one.mp3", HostFile("one.mp3", 9_000L, "AA55AA55"), 2_700L, quality, copyRev)
        }

    @Test
    fun `a chain's record is written beside its files and comes back the same`() {
        val written = oneRecord()
        written.write(folder)

        assertTrue("a sync's record is not sitting in the folder it records: " + folder.name,
            File(folder, ChainLedger.FILE_NAME).isFile)
        val read = ChainLedger.read(folder)
        assertEquals("the record did not come back with the same recordings in it", 1, read.size())
        assertEquals("the record of a recording did not come back the same: " + read.entry("one.mp3"),
            written.entry("one.mp3"), read.entry("one.mp3"))
        // Every fact a sync compares against the next `GET_INDEX` has to have survived the round trip, or the
        // next sync asks for a file this phone is holding.
        val kept = read.entry("one.mp3")!!
        assertEquals("the host's checksum did not survive the round trip", "aa55aa55", kept.hostSha256)
        assertEquals("the host's size did not survive the round trip", 9_000L, kept.hostSize)
        assertEquals("the bytes that landed did not survive the round trip", 2_700L, kept.storedSize)
        assertEquals("the shape did not survive the round trip", Protocol.PULL_PROFILE_96K, kept.quality)
        assertEquals("the recipe did not survive the round trip", Protocol.COPY_REV, kept.copyRev)
    }

    @Test
    fun `a chain's record is not music, and nothing that counts files ever sees it`() {
        oneRecord().write(folder)

        // The file is there, and it is not a recording: the player's rows, a card's file count, the phone's
        // total and a sync's deletion rule all read `Transfer.audioFiles`, which leaves it alone. Without that,
        // every chain's folder would grow a track of its own named `.ytmsd-sync`.
        assertEquals("the record is not sitting in the folder beside the files it records",
            3, folder.listFiles().orEmpty().size)
        assertEquals("a chain's own record was listed as one of its recordings",
            listOf("one.mp3", "two.mp3"), Transfer.audioFiles(folder).map { it.name }.sorted())
    }

    @Test
    fun `a record that cannot be read is no record at all`() {
        // A folder half-copied off a bad cable, or a record written by a build this phone has never seen. The
        // safe reading is the empty one: an empty record costs a re-pull, a misread record can cost a file.
        File(folder, ChainLedger.FILE_NAME).writeText("{\"pulled\": [{\"name\": \"one.mp3\"}, oops")

        val read = ChainLedger.read(folder)
        assertEquals("a record the phone could not parse was read as holding recordings: " + read.size(),
            0, read.size())
        assertNull("a recording was read out of a record that is not valid", read.entry("one.mp3"))

        // And a folder with no record in it at all - a chain folder of a build that wrote none - reads the same.
        File(folder, ChainLedger.FILE_NAME).delete()
        assertEquals(0, ChainLedger.read(folder).size())
    }

    @Test
    fun `a recording the host stopped offering is off the record once its file is gone`() {
        val ledger = ChainLedger(mutableMapOf()).apply {
            record("one.mp3", HostFile("one.mp3", 9_000L, "aa"), 2_700L, Protocol.PULL_PROFILE_96K, 1)
            record("two.mp3", HostFile("two.mp3", 9_000L, "bb"), 2_700L, Protocol.PULL_PROFILE_96K, 1)
        }

        // The host stopped offering `two.mp3` and the sync deleted it, so its record goes with it - and the
        // rest of the record is pruned by the same word the host gives: the names it still offers.
        ledger.forget("two.mp3")
        assertEquals("a recording the phone threw away is still on its chain's record: " + ledger.size(),
            1, ledger.size())
        ledger.prune(setOf("one.mp3"))
        assertNotNull("a recording the host still offers was dropped from the record", ledger.entry("one.mp3"))
        ledger.prune(emptySet())
        assertEquals("a host that offers nothing left a record behind to be mistaken for a chain's: " +
            ledger.size(), 0, ledger.size())
    }

    @Test
    fun `a shape is written the way the wire names it, and a host that names no recipe is the legacy one`() {
        oneRecord(quality = "96k", copyRev = Protocol.LEGACY_COPY_REV).write(folder)

        val read = ChainLedger.read(folder)
        assertEquals("a shape was written in a word the wire does not use: " + read.entry("one.mp3"),
            Protocol.PULL_PROFILE_96K, read.entry("one.mp3")?.quality)
        assertEquals("a record of the legacy recipe was read as a record of something else",
            Protocol.LEGACY_COPY_REV, read.entry("one.mp3")?.copyRev)
        // A shape the chain no longer keeps is the fact a sync compares against the chain's setting, so it has
        // to come back in the wire's own words and not in whatever a screen called it.
        assertTrue("a chain's shape is not one of the shapes the wire names: " + ChainSync.QUALITIES,
            ChainSync.QUALITIES.all { Protocol.normalizePullProfile(it) == it })
    }
}
