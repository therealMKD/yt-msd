// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// What one chain's sync does with the shape the chain keeps, and with the name it keeps it under. A chain
// set to 96k asks for 96k copies, and files them under the name the host's own list gives them: a chain's
// folder on a phone is the host's folder, and a `-96k-phone` on the phone's copy of a recording the person
// can see on the PC is a second name for one recording.
//
// Two hosts, because there are two answers a phone gets. [ScriptedHost] is the recording - the host this
// program's wire was recorded from, which answers a `PULL_FILE` with the file as it lies in the hosted
// folder and echoes no shape, the way every install before the small copies answers; that host proves what
// the phone does with a full copy it did not ask for (it keeps none of it). [SmallCopyHost] is the host a
// PC with ffmpeg is: it echoes the shape, names the copy it made (`title-96k-phone.mp3`), and sends fewer
// bytes than the file it was made from; that host proves where the phone files the copy, and that the name
// it files it under is the host's plain one.
package mkd.ytmsd.phone

import dev.ytmsd.protocol.FrameRead
import dev.ytmsd.protocol.Protocol
import dev.ytmsd.protocol.WireClient
import dev.ytmsd.protocol.testing.FixtureLibrary
import dev.ytmsd.protocol.testing.PhoneSession
import dev.ytmsd.protocol.testing.ScriptedHost
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ChainSyncTest {

    private lateinit var root: File
    private lateinit var host: ScriptedHost
    private lateinit var session: PhoneSession
    private lateinit var phone: WireClient

    @Before
    fun aHostOnItsOwnPortAndAPhoneReadingItsList() {
        session = PhoneSession.load()
        root = Files.createTempDirectory("ytmsd-chain-sync").toFile()
        val library = FixtureLibrary.writeInto(File(root, "host library"))
        host = ScriptedHost(session, library).also { it.start() }
        phone = WireClient("127.0.0.1", host.port, session.chain, clientIp = session.clientIp)
        phone.connect()
        phone.authenticate()
    }

    @After
    fun thePhoneHangsUp() {
        phone.close()
        host.stop()
        transcodings.forEach { it.close() }
        transcodings.clear()
        root.deleteRecursively()
    }

    /** The scenes on a host that transcodes, all hung up by [thePhoneHangsUp]. */
    private val transcodings = mutableListOf<Transcoding>()

    /** A host that makes small copies, the phone connected to it, its list, and the chain's folder. */
    private inner class Transcoding(
        tag: String,
        library: Map<String, Int>,
        /** Passed to the host: a host that cannot convert answers a shape with its own file. */
        transcodes: Boolean = true,
        /** Passed to the host: null names no protocol version at all - a yt-msd before the small copies. */
        protocolVersion: String? = Protocol.VERSION.toString(),
    ) {
        val folder = File(root, "$tag chain").apply { mkdirs() }
        val host: SmallCopyHost
        val phone: WireClient
        val files: List<HostFile>

        init {
            val hosted = File(root, "$tag host library").apply { mkdirs() }
            library.forEach { (name, bytes) ->
                File(hosted, name).writeBytes(ByteArray(bytes) { index -> (index % 251).toByte() })
            }
            host = SmallCopyHost(hosted, transcodes = transcodes, protocolVersion = protocolVersion)
                .also { it.start() }
            phone = WireClient("127.0.0.1", host.port, "7301", clientIp = "10.0.0.5")
            phone.connect()
            phone.authenticate()
            files = phone.index().first.map {
                HostFile(FrameRead.text(it, "name"), FrameRead.long(it, "size", 0L), FrameRead.text(it, "sha256"))
            }
            transcodings.add(this)
        }

        fun close() {
            phone.close()
            host.stop()
        }

        /** The names the phone ended up holding, which is what these checks read. */
        fun landed(): List<String> = folder.listFiles().orEmpty().map { it.name }.sorted()

        fun bytesOf(name: String): Long = File(folder, name).length()
    }

    /**
     * The file the recording's host offers first, as the phone's list reads it. One file, because the
     * recording answers one `PULL_FILE` and has nothing to answer a second one with.
     */
    private fun hostedFiles(): List<HostFile> =
        phone.index().first.take(1).map {
            HostFile(FrameRead.text(it, "name"), FrameRead.long(it, "size", 0L), FrameRead.text(it, "sha256"))
        }

    @Test
    fun `a chain keeping 96k files the host's 96k copy under the host's own name`() {
        val scene = Transcoding("plain-names", mapOf("sermon-one.mp3" to 9_000))
        val files = scene.files
        assertTrue("the host answered a 96k ask with no shape of its own, so this is not the transcoding host",
            files.single().size > 5_000L)

        val outcome = ChainSync(scene.folder, Protocol.PULL_PROFILE_96K).run(scene.phone, files)

        assertTrue("the host refused its own file: " + outcome.words, outcome.ok)
        assertEquals("the phone did not keep the 96k copy it asked for", 1, outcome.pulled)
        assertEquals("the phone is not holding the host's own name: " + scene.landed(),
            listOf("sermon-one.mp3"), scene.landed())
        assertFalse("a file on the phone carries a shape in its name: " + scene.landed(),
            scene.landed().any { it.contains(Protocol.TRANSCODE_SUFFIX) || it.contains("-96k") })
        assertEquals("the file on the phone is not the small copy the host sent",
            2_700L, scene.bytesOf("sermon-one.mp3"))
        assertTrue("the host named no copy of its own, so this check proves nothing about a stripped name: " +
            scene.host.answered, scene.host.answered.single().toString().contains("-96k-phone.mp3"))
        assertEquals(Protocol.PULL_PROFILE_96K, outcome.storedQuality)
    }

    @Test
    fun `the file page is told about every file as it lands, and not when the sync is over`() {
        val scene = Transcoding("live-list", mapOf("one.mp3" to 9_000, "two.mp3" to 9_000, "three.mp3" to 9_000))
        val landed = mutableListOf<String>()

        val outcome = ChainSync(scene.folder, Protocol.PULL_PROFILE_96K)
            .run(scene.phone, scene.files, onLanded = { file -> landed += file.name })

        assertTrue("the sync did not bring its files: " + outcome.words, outcome.ok)
        assertEquals("the rows did not fill up in the order the files landed",
            listOf("one.mp3", "three.mp3", "two.mp3"), landed)
        assertEquals("a file was reported as landed and not pulled", 3, outcome.pulled)
    }

    @Test
    fun `a copy the old build filed under a suffix is moved to the plain name and not pulled again`() {
        val scene = Transcoding("migrated", mapOf("sermon.mp3" to 9_000))
        File(scene.folder, "sermon-96k-phone.mp3").writeBytes(ByteArray(2_700) { (it % 251).toByte() })

        val plan = ChainSync(scene.folder, Protocol.PULL_PROFILE_96K).plan(scene.files)
        assertEquals("the plan is not moving the suffixed copy to the plain name",
            listOf("sermon.mp3"), plan.rename.map { it.second })
        assertTrue("the plan is re-pulling a file whose bytes are already on the phone: " +
            plan.pull.map { it.name }, plan.pull.isEmpty())

        val outcome = ChainSync(scene.folder, Protocol.PULL_PROFILE_96K).run(scene.phone, scene.files)
        assertTrue("the migration stopped: " + outcome.words, outcome.ok)
        assertEquals("the migration pulled the file it already had", 0, outcome.pulled)
        assertEquals("the phone is not holding the plain name: " + scene.landed(),
            listOf("sermon.mp3"), scene.landed())
    }

    @Test
    fun `a chain switched from 128k to 96k pulls its folder again at 96k`() {
        val scene = Transcoding("switched", mapOf("sermon.mp3" to 9_000))
        // The folder holds the 128k copies, under plain names, exactly as the chain was keeping them.
        File(scene.folder, "sermon.mp3").writeBytes(ByteArray(3_600) { (it % 251).toByte() })

        val plan = ChainSync(scene.folder, Protocol.PULL_PROFILE_96K, Protocol.PULL_PROFILE_128K).plan(scene.files)
        assertEquals("the plan is not re-pulling the folder a shape was switched on",
            scene.files.map { it.name }, plan.pull.map { it.name })
        assertTrue("the plan is keeping the 128k copies a chain stopped keeping: " + plan.keep.map { it.name },
            plan.keep.isEmpty())

        val outcome = ChainSync(scene.folder, Protocol.PULL_PROFILE_96K, Protocol.PULL_PROFILE_128K)
            .run(scene.phone, scene.files)
        assertTrue("the switch stopped: " + outcome.words, outcome.ok)
        assertEquals("the switch pulled nothing", 1, outcome.pulled)
        assertEquals("the folder is not the 96k shape the chain was switched to",
            2_700L, scene.bytesOf("sermon.mp3"))
        assertEquals(listOf("sermon.mp3"), scene.landed())
    }

    @Test
    fun `a plain name is not believed to be the shape the chain keeps when it is as big as the host's file`() {
        val scene = Transcoding("full-under-a-plain-name", mapOf("sermon.mp3" to 9_000))
        // The chain's record says the folder is 96k. It is not: a PC that cannot transcode answered a 96k
        // ask with its own file, and the build before this one filed that under the plain name.
        File(scene.folder, "sermon.mp3").writeBytes(ByteArray(9_000) { (it % 251).toByte() })

        val plan = ChainSync(scene.folder, Protocol.PULL_PROFILE_96K, Protocol.PULL_PROFILE_96K).plan(scene.files)
        assertEquals("the plan believed a file as big as the host's was the small copy: " + plan.pull.map { it.name },
            scene.files.map { it.name }, plan.pull.map { it.name })

        val outcome = ChainSync(scene.folder, Protocol.PULL_PROFILE_96K, Protocol.PULL_PROFILE_96K)
            .run(scene.phone, scene.files)
        assertTrue("the re-pull stopped: " + outcome.words, outcome.ok)
        assertEquals("the full copy is still on the phone", 2_700L, scene.bytesOf("sermon.mp3"))
    }

    @Test
    fun `a chain keeping the full copy asks for no shape and keeps the host's name`() {
        val scene = Transcoding("full-copy", mapOf("sermon.mp3" to 9_000))

        val outcome = ChainSync(scene.folder).run(scene.phone, scene.files)

        assertTrue("the host refused its own file: " + outcome.words, outcome.ok)
        assertEquals("the full-copy chain did not pull its file", 1, outcome.pulled)
        assertEquals(listOf("sermon.mp3"), scene.landed())
        assertEquals("the full-copy chain did not keep the file as the host has it",
            9_000L, scene.bytesOf("sermon.mp3"))
        assertTrue("the chain asked the host for a shape it does not keep: " + scene.host.asked,
            !scene.host.asked.single().toString().contains(Protocol.PULL_PROFILE_KEY))
    }




    @Test
    fun `a chain keeping 128k plans the host's own name, and removes the file the host does not name`() {
        val folder = File(root, "128k chain").apply { mkdirs() }
        File(folder, "old-full.mp3").writeBytes(ByteArray(1_024))
        val files = hostedFiles()
        val plan = ChainSync(folder, Protocol.PULL_PROFILE_128K).plan(files)

        assertEquals("the plan is not pulling the host's file", files.map { it.name }, plan.pull.map { it.name })
        val wanted = files.map { ChainSync.phoneName(it.name) }
        assertEquals("the plan is not filing a pull under the host's own name: " + wanted,
            files.map { it.name }, wanted)
        assertTrue("the plan is filing a pull under a name with a shape in it: " + wanted,
            wanted.single() == files.single().name)
        assertTrue("a chain keeping 128k left a file the host does not name in place: " +
            plan.delete.map { it.name }, plan.delete.map { it.name }.contains("old-full.mp3"))
        assertTrue("the plan is keeping a file the host's list does not name: " + plan.keep.map { it.name },
            plan.keep.isEmpty())
    }

    @Test
    fun `a host that answers a 128k ask with the full file is said to have sent full copies`() {
        val folder = File(root, "128k chain")
        val files = hostedFiles()
        val outcome = ChainSync(folder, Protocol.PULL_PROFILE_128K).run(phone, files)

        assertFalse("a sync that pulled a full copy to throw it away called itself finished: " +
            outcome.words, outcome.ok)
        assertTrue("a sync that stopped for the shape did not say it stopped for the shape",
            outcome.stoppedForShape)
        assertTrue("a chain keeping 128k copies that was answered with the host's files was not told it " +
            "was answered with full copies: " + outcome.words, outcome.fullCopies.isNotEmpty())
        assertEquals("the full copies named are not the files the host offered",
            files.map { it.name }, outcome.fullCopies)
        assertTrue("the sentence a person sees does not say the copies came full: " + outcome.words,
            outcome.words.contains("full copies"))
    }

    @Test
    fun `a chain keeping 128k keeps nothing when the host answers with the full file`() {
        val folder = File(root, "128k chain")
        val files = hostedFiles()
        val outcome = ChainSync(folder, Protocol.PULL_PROFILE_128K).run(phone, files)
        val landed = folder.listFiles().orEmpty().map { it.name }

        assertFalse("a sync that pulled a full copy to throw it away called itself finished: " +
            outcome.words, outcome.ok)
        assertTrue("a chain keeping 128k copies left a file in its folder when it was answered with the " +
            "host's file - the phone's folder holds the recording twice, which is the one thing a small" +
            "-copy chain is for: " + landed, landed.isEmpty())
        assertFalse("the host's full copy was filed under the 128k copy's name: " + landed,
            landed.any { it.contains("-128k-phone") })
        assertEquals("a file the phone threw away was counted as a file it pulled", 0, outcome.pulled)
        assertEquals("the files the phone threw away are not the files the card names",
            files.map { it.name }, outcome.fullCopies)
        assertTrue("the sentence a person sees does not say the copies were not kept: " + outcome.words,
            outcome.words.contains("did not keep them"))
        assertFalse("a sync that kept nothing says the chain is in sync", outcome.fullyInSync)
    }

    @Test
    fun `a chain keeping a small copy stops at the first full copy instead of pulling the folder`() {
        // A PC that cannot make the shape the chain keeps cannot make it for any file, so the first answer
        // of that kind is the whole news. Before this check the phone pulled the folder anyway: one chain's
        // 126 files and 1.05 GB came over the radio, were deleted at the door one at a time, and the person
        // was told "Nothing was kept." at the end of it.
        val scene = Transcoding(
            "stops-early",
            mapOf("a.mp3" to 9_000, "b.mp3" to 9_000, "c.mp3" to 9_000),
            transcodes = false,
        )
        val outcome = ChainSync(scene.folder, Protocol.PULL_PROFILE_96K).run(scene.phone, scene.files)

        assertEquals("the phone kept asking a host that cannot make the shape it keeps: " +
            scene.host.asked.map { FrameRead.text(it, "filename") }, 1, scene.host.asked.size)
        assertEquals("the phone did not ask the host for the shape this chain keeps",
            Protocol.PULL_PROFILE_96K, FrameRead.text(scene.host.asked.first(), Protocol.PULL_PROFILE_KEY))
        assertTrue("the phone kept a file it asked to stop having: " + scene.landed(), scene.landed().isEmpty())
        assertEquals("one file came as a full copy and was not counted as one", 1, outcome.fullCopies.size)
        assertEquals("the phone called a file it threw away a file it pulled", 0, outcome.pulled)
        assertEquals("a sync that stopped itself deleted files", 0, outcome.deleted)
        assertTrue("a sync that stopped for the shape did not say it stopped for the shape",
            outcome.stoppedForShape)
        assertFalse("a sync that stopped for the shape called itself finished: " + outcome.words, outcome.ok)
        assertTrue("the sentence does not say the copies were not kept: " + outcome.words,
            outcome.words.contains("full copies") && outcome.words.contains("did not keep them"))
        assertTrue("the sentence does not say the phone stopped instead of pulling the folder: " +
            outcome.words, outcome.words.contains("the sync stopped there"))
        assertTrue("the sentence does not name the two fixes: " + outcome.words,
            outcome.words.contains("Update yt-msd on the PC") &&
                outcome.words.contains("set this chain to the full copy"))
    }

    @Test
    fun `a chain keeping a small copy asks nothing of a host that named no protocol version`() {
        // `AUTH` is where a host says which protocol it speaks, and a host that says nothing is a yt-msd
        // from before a phone could name a shape on a `PULL_FILE`. That is known with no bytes moved, so a
        // small-copy chain on such a host is answered at the top of the sync rather than one file at a time.
        val scene = Transcoding(
            "no-shapes-host",
            mapOf("a.mp3" to 9_000, "b.mp3" to 9_000),
            transcodes = false,
            protocolVersion = null,
        )
        val outcome = ChainSync(scene.folder, Protocol.PULL_PROFILE_96K, hostSpeaksShapes = false)
            .run(scene.phone, scene.files)

        assertTrue("the phone pulled from a host that cannot answer a shape: " +
            scene.host.asked.map { FrameRead.text(it, "filename") }, scene.host.asked.isEmpty())
        assertTrue("the phone made a folder for a sync it never started: " + scene.landed(),
            scene.landed().isEmpty())
        assertEquals(0, outcome.pulled)
        assertEquals(0, outcome.deleted)
        assertTrue("the sync of a host that cannot make the shape called itself finished: " + outcome.words,
            !outcome.ok)
        assertTrue("the sentence does not say nothing was pulled: " + outcome.words,
            outcome.words.contains("Nothing was pulled"))
        assertTrue("the sentence does not say what is wrong with the PC: " + outcome.words,
            outcome.words.contains("before a phone could ask for a small copy"))
        assertTrue("the sentence does not name the two fixes: " + outcome.words,
            outcome.words.contains("Update yt-msd on the PC") &&
                outcome.words.contains("set this chain to the full copy") &&
                outcome.words.contains("96k copies"))
    }


    @Test
    fun `a chain keeping the full copy is never told it got full copies`() {
        val folder = File(root, "full copy chain")
        val files = hostedFiles()
        val outcome = ChainSync(folder, Protocol.PULL_PROFILE_RAW).run(phone, files)

        assertTrue("the host refused its own file: " + outcome.words, outcome.ok)
        assertTrue("the full copy a chain asked for was reported as a full copy arriving: " +
            outcome.fullCopies, outcome.fullCopies.isEmpty())
        assertFalse("the card says full copies arrived on a chain that asked for them: " + outcome.words,
            outcome.words.contains("full copies"))
        assertEquals("the file is not the host's own name", files.single().name,
            folder.listFiles().orEmpty().single().name)
    }

    @Test
    fun `the full copy sentence names the shape, the number, what happened to them, and the fixes`() {
        val words = ChainSync.fullCopyWords(3, Protocol.PULL_PROFILE_128K)
        assertTrue("the sentence does not say how many files, and in what shape: " + words,
            words.contains("3 file(s) arrived as full copies") && words.contains("128k copies"))
        assertTrue("the sentence does not say the phone kept none of them: " + words,
            words.contains("did not keep them"))
        assertTrue("the sentence does not tell a person to update the PC: " + words,
            words.contains("Update yt-msd on the PC"))
        assertTrue("the sentence does not name the transcoder the PC needs: " + words,
            words.contains("ffmpeg"))
        assertTrue("the sentence does not offer the shape a person can set on this chain: " + words,
            words.contains("set this chain to the full copy"))
        assertTrue("a 96k chain's own sentence does not name 96k: " +
            ChainSync.fullCopyWords(1, Protocol.PULL_PROFILE_96K),
            ChainSync.fullCopyWords(1, Protocol.PULL_PROFILE_96K).contains("96k copies"))
    }


    @Test
    fun `the shapes a phone can keep are the shapes the wire names, with the full copy first`() {
        assertEquals("the shapes are not the wire's, with the full copy first",
            listOf(Protocol.PULL_PROFILE_RAW, Protocol.PULL_PROFILE_128K, Protocol.PULL_PROFILE_96K),
            ChainSync.QUALITIES,
        )
        // The shape a chain starts with is the smallest one the wire names: a phone is the machine in this
        // pair that runs out of room, and it used to start every chain on the shape that fills it.
        assertEquals("96k copies", ChainSync.qualityWords(ChainSync.QUALITY_DEFAULT))
        assertEquals("128k copies", ChainSync.qualityWords(Protocol.PULL_PROFILE_128K))
        assertEquals("96k copies", ChainSync.qualityWords(Protocol.PULL_PROFILE_96K))
        assertEquals("a name that is not a shape is kept as a shape the wire has: 192k",
            Protocol.PULL_PROFILE_RAW, Protocol.normalizePullProfile("192k"))
    }

    @Test
    fun `a sync whose socket is gone stops where it stands, and names the files it stopped without`() {
        val scene = Transcoding("socket-gone", mapOf("a.mp3" to 2_000, "b.mp3" to 2_000, "c.mp3" to 2_000))
        val outcome = ChainSync(scene.folder, Protocol.PULL_PROFILE_96K, Protocol.PULL_PROFILE_96K).run(
            scene.phone,
            scene.files,
            // The first file is down, and the person presses Cancel Sync. Cancel stops a sync by hanging up
            // the socket the sync is reading, so the phone is out of a connection with two files to go.
            onLanded = { scene.phone.close() },
        )
        assertEquals("the phone kept pulling from a socket that was closed: " +
            scene.host.asked.joinToString(", ") { FrameRead.text(it, "filename") },
            1, scene.host.asked.size)
        assertEquals("the file that was down before the socket went is not the file the phone is holding",
            listOf("a.mp3"), scene.landed())
        assertEquals("the files a stopped sync did not pull are not named:",
            listOf("b.mp3", "c.mp3"), outcome.failed.sorted())
        assertEquals("a sync whose socket went away counted itself as pulling the files it never asked for",
            1, outcome.pulled)
        assertFalse("a sync whose socket went away says the chain is in sync", outcome.fullyInSync)
        scene.close()
    }

    @Test
    fun `a chain's folder is counted and weighed, in the words its card and the phone's total use`() {
        val folder = File(root, "weighed").apply { mkdirs() }
        File(folder, "one.mp3").writeBytes(ByteArray(36))
        File(folder, "two.mp3").writeBytes(ByteArray(43))
        val files = dev.ytmsd.protocol.Transfer.audioFiles(folder)
        assertEquals("the bytes of a chain's files are the bytes this phone is holding",
            79L, ChainSync.bytesOf(files))
        assertEquals("2 file(s) on the phone - 79 bytes",
            ChainSync.fileWords(files.size, ChainSync.bytesOf(files)))
        // A folder with nothing in it says nothing about bytes: "0 file(s) on the phone - 0 bytes" is two ways
        // of saying the same nothing. A folder of a chain's library is said in the words a person compares with
        // what the phone says about its own room.
        assertEquals("0 file(s) on the phone", ChainSync.fileWords(0, 0L))
        assertEquals("417 file(s) on the phone - 4.90 GB", ChainSync.fileWords(417, 4_900_000_000L))
        // A file that went away between the listing and the weighing is not counted for what it used to be: the
        // number a card gives is what this phone is holding, and a pruned folder is smaller than it was.
        assertEquals(79L, ChainSync.bytesOf(files + File(folder, "three.mp3")))
    }
}
