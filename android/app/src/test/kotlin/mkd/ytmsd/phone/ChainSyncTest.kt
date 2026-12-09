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
import dev.ytmsd.protocol.Transfer
import dev.ytmsd.protocol.WireClient
import dev.ytmsd.protocol.testing.FixtureLibrary
import dev.ytmsd.protocol.testing.PhoneSession
import dev.ytmsd.protocol.testing.ScriptedHost
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
        /** Passed to the host: null names no conversion recipe at all - a yt-msd before the field existed. */
        copyRev: Int? = null,
        /** Passed to the host: how many of its own files it says it could not read when it lists them. */
        indexUnreadable: Int = 0,
    ) {
        val folder = File(root, "$tag chain").apply { mkdirs() }
        /** The hosted library, so a check can take a recording off the PC or change one on it. */
        val hosted = File(root, "$tag host library").apply { mkdirs() }
        val host: SmallCopyHost
        val phone: WireClient
        val files: List<HostFile>

        init {
            library.forEach { (name, bytes) ->
                File(hosted, name).writeBytes(ByteArray(bytes) { index -> (index % 251).toByte() })
            }
            host = SmallCopyHost(hosted, transcodes = transcodes, protocolVersion = protocolVersion,
                copyRev = copyRev, indexUnreadable = indexUnreadable).also { it.start() }
            phone = connected()
            files = list(phone)
            transcodings.add(this)
        }

        /** A second connection to the same PC, which is what the next sync of a chain walks through. */
        fun connected(): WireClient =
            WireClient("127.0.0.1", host.port, "7301", clientIp = "10.0.0.5").also {
                it.connect()
                it.authenticate()
            }

        /** What the PC's list says right now, as the phone reads a list. */
        fun list(wire: WireClient): List<HostFile> = wire.index().first.map {
            HostFile(FrameRead.text(it, "name"), FrameRead.long(it, "size", 0L), FrameRead.text(it, "sha256"))
        }

        fun close() {
            phone.close()
            host.stop()
        }

        /**
         * The names of the recordings the phone ended up holding, which is what these checks read.
         *
         * A chain's folder also holds that chain's own record of what it pulled (see [ChainLedger]), which is
         * not a recording and which nothing in the app lists - these checks read the folder the way the app
         * does, so a record cannot be mistaken for a file the sync was meant to bring or throw away.
         */
        fun landed(): List<String> = Transfer.audioFiles(folder).map { it.name }.sorted()

        /** How many bytes the phone is holding under one name. */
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
        val landed = Transfer.audioFiles(folder).map { it.name }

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
            Transfer.audioFiles(folder).single().name)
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

    // -- what a sync does with a folder its host has changed -----------------------------------------
    //
    // A chain's folder is not a list of names to be filled in once. The host changes its files, updates the
    // recipe it makes a phone's copies with, and stops offering recordings it used to offer; the phone's folder
    // has to end up reading as the host's folder through all of that, and not sit on the files it took the
    // first time it looked. These are the things a name and a size cannot tell a phone, checked against a host
    // that does each of them - plus what a phone does with the files that never came over.

    /**
     * The sync of one scene's folder, with everything the phone learned at its door passed into it.
     *
     * [stored] is the shape the folder is in when the sync starts, which the chain's own record carries and
     * which is the shape the next sync is asked to keep. Nothing here passes a default a real sync would not.
     */
    private fun syncingOn(
        scene: Transcoding,
        wire: WireClient,
        quality: String = Protocol.PULL_PROFILE_96K,
        stored: String? = quality,
    ): ChainSync = ChainSync(
        scene.folder, quality, stored,
        hostCopyRev = wire.hostCopyRev,
        hostIndexIsShort = wire.lastIndexUnreadable > 0,
    )

    @Test
    fun `a recording the host changed is asked for again, and one the host did not change is not`() {
        val scene = Transcoding("host-changed", mapOf("a.mp3" to 9_000, "b.mp3" to 9_000))
        val first = syncingOn(scene, scene.phone).run(scene.phone, scene.files)
        assertTrue("the folder's first sync did not fill it: " + first.words, first.ok)
        assertEquals(listOf("a.mp3", "b.mp3"), scene.landed())

        // The PC re-normalizes one recording - the loudness pass a person runs over a folder, a re-rip of a
        // file that came off a bad rip - and leaves the other alone. The phone's copies are both the size they
        // were, and both under the names they were filed under; only the host's row for one of them moved.
        File(scene.hosted, "a.mp3").writeBytes(ByteArray(9_000) { (it % 197).toByte() })
        val askedBefore = scene.host.asked.size
        val wire = scene.connected()
        val outcome = syncingOn(scene, wire).run(wire, scene.list(wire))

        assertTrue("the sync of a changed folder stopped: " + outcome.words, outcome.ok)
        assertEquals("a phone re-pulled every file in a folder whose one changed file it could have named: " +
            outcome.pulled, 1, outcome.pulled)
        assertEquals("the file the phone asked its host for again is not the file the host changed: " +
            scene.host.asked.drop(askedBefore).map { FrameRead.text(it, "filename") },
            listOf("a.mp3"), scene.host.asked.drop(askedBefore).map { FrameRead.text(it, "filename") })
        assertEquals("a sync that had work to do left the folder short: " + scene.landed(),
            listOf("a.mp3", "b.mp3"), scene.landed())

        // And the phone remembers what it took this time: the folder that was changed is now the folder it has.
        val again = scene.connected()
        val settled = syncingOn(scene, again).run(again, scene.list(again))
        assertEquals("a phone that has the host's current file asked for it again: " + settled.words,
            0, settled.pulled)
        assertTrue("a folder that reads as its host does is not reported in sync: " + settled.words,
            settled.fullyInSync)
    }

    @Test
    fun `a phone holding copies from before the host changed how it makes them asks for its folder again`() {
        // A phone's 96k copy carries no mark of the recipe that made it. When yt-msd on the PC starts putting
        // a recording's own picture into the copy it makes - which is the whole reason a phone stops going and
        // fetching a cover of its own - the copy on the phone is the same name, the same number of bytes, and
        // the old recipe. Only the host knows, and it says so on its answer to `AUTH`.
        val scene = Transcoding("copy-rev", mapOf("sermon.mp3" to 9_000), copyRev = Protocol.LEGACY_COPY_REV)
        assertEquals("a host that names the legacy recipe was read as naming something else",
            Protocol.LEGACY_COPY_REV, scene.phone.hostCopyRev)
        val first = syncingOn(scene, scene.phone).run(scene.phone, scene.files)
        assertTrue("the folder's first sync did not fill it: " + first.words, first.ok)
        assertEquals(1, first.pulled)
        assertEquals("the phone did not remember the recipe its copy came out of",
            Protocol.LEGACY_COPY_REV, ChainLedger.read(scene.folder).entry("sermon.mp3")?.copyRev)

        // The same PC, the same files, an updated recipe - the way a person's PC looks the morning after an
        // update, to a phone that has not been connected since.
        scene.host.copyRev = Protocol.COPY_REV
        val wire = scene.connected()
        assertEquals("a phone did not read the recipe its host now runs",
            Protocol.COPY_REV, wire.hostCopyRev)
        val files = scene.list(wire)
        val again = syncingOn(scene, wire).run(wire, files)

        assertTrue("a sync of a folder whose recipe went stale stopped: " + again.words, again.ok)
        assertEquals("a phone holding an old recipe's copy agreed it was up to date: " + again.words,
            1, again.pulled)
        assertEquals("the re-brought copy is not on the phone under the host's own name: " + scene.landed(),
            listOf("sermon.mp3"), scene.landed())
        assertEquals("the phone kept writing down the old recipe for a file it just re-brought: " +
            ChainLedger.read(scene.folder).entry("sermon.mp3"), Protocol.COPY_REV,
            ChainLedger.read(scene.folder).entry("sermon.mp3")?.copyRev)

        // The next sync of the same folder asks for nothing, which is the half that keeps a phone from
        // re-pulling a library every time its host's recipe number is read.
        val settled = scene.connected()
        val third = syncingOn(scene, settled).run(settled, scene.list(settled))
        assertEquals("a phone holding the host's current recipe pulled its folder again: " + third.words,
            0, third.pulled)
        assertTrue("a folder on the current recipe is not reported in sync: " + third.words, third.fullyInSync)
    }

    @Test
    fun `a sync that could not bring one file still throws out the recordings the host stopped offering`() {
        val scene = Transcoding("failed-delete", mapOf("one.mp3" to 9_000, "two.mp3" to 9_000))
        val first = syncingOn(scene, scene.phone).run(scene.phone, scene.files)
        assertTrue("the folder's first sync did not fill it: " + first.words, first.ok)
        assertEquals(listOf("one.mp3", "two.mp3"), scene.landed())

        // Three things happen on the PC while the phone is in a bag: `two.mp3` comes off the drive, `one.mp3`
        // is re-riped so the phone has to ask for it again, and the drive stops answering for `one.mp3` at all.
        // The phone is holding a copy of a recording its host no longer has, and there is a file it cannot
        // bring. The second has never had anything to do with the first.
        File(scene.hosted, "two.mp3").delete()
        File(scene.hosted, "one.mp3").writeBytes(ByteArray(9_000) { (it % 197).toByte() })
        scene.host.refuses += "one.mp3"
        val wire = scene.connected()
        val outcome = syncingOn(scene, wire).run(wire, scene.list(wire))

        assertFalse("a sync whose file the host refused called itself finished: " + outcome.words, outcome.ok)
        assertEquals("the file that would not come over is not the file the card is told about: " +
            outcome.failed, listOf("one.mp3"), outcome.failed)
        assertEquals("the recording the host stopped offering is still on the phone behind a stubborn file: " +
            scene.landed(), listOf("one.mp3"), scene.landed())
        assertEquals("the phone deleted the file it could not bring: " + scene.landed(),
            2_700L, scene.bytesOf("one.mp3"))
        assertEquals("the removal the phone made is not the number the card counts", 1, outcome.deleted)
        assertTrue("the sentence does not say a file did not arrive: " + outcome.words,
            outcome.words.contains("did not arrive"))
        assertTrue("the sentence does not say what was removed anyway: " + outcome.words,
            outcome.words.contains("were removed"))
    }

    @Test
    fun `a host that could not read part of its own folder gets nothing deleted off the phone`() {
        // The host's list says the same thing a person sees on the Sync page when a drive has gone to sleep:
        // here are the files I could read, and this many I could not. A recording that is on the phone and not
        // in that list is in one of two groups, and the phone cannot tell which - so it deletes nothing, and
        // says which machine is the one that could not answer.
        val scene = Transcoding("short-index", mapOf("one.mp3" to 9_000), indexUnreadable = 1)
        File(scene.folder, "retired.mp3").writeBytes(ByteArray(2_700) { (it % 251).toByte() })
        val wire = scene.connected()
        val files = scene.list(wire)
        assertTrue("the phone read a host's own word that its list was short as nothing at all: " +
            wire.lastIndexUnreadable, wire.lastIndexUnreadable == 1)
        val outcome = syncingOn(scene, wire).run(wire, files)

        assertTrue("the phone deleted a recording on a list its host said was short: " + scene.landed(),
            File(scene.folder, "retired.mp3").isFile)
        assertEquals("a removal the phone withheld was counted as a removal", 0, outcome.deleted)
        // The pulls are not what a short list is a warning about: the host can still send the files it named.
        assertEquals("a host with a short list was not asked for the file it did name: " + outcome.words,
            1, outcome.pulled)
        assertTrue("the card does not say files were left where they are: " + outcome.words,
            outcome.words.contains("left where they are"))
        assertTrue("the card does not say whose folder could not be read: " + outcome.words,
            outcome.words.contains("this host could not read part of its own folder"))
    }

    @Test
    fun `a full copy with no record of its own is kept when it hashes to what the host promised`() {
        val scene = Transcoding("full-kept", mapOf("sermon.mp3" to 9_000))
        // Bytes the host has, under the name the host gives them, filed by a build that wrote no record - or
        // copied onto the phone by a person with a cable. A full copy IS the host's file, so the host's own
        // checksum answers for it, once, ever.
        File(scene.hosted, "sermon.mp3").copyTo(File(scene.folder, "sermon.mp3"))

        val plan = ChainSync(scene.folder).plan(scene.files)
        assertTrue("a chain holding the host's exact bytes was told to pull them again: " +
            plan.pull.map { it.name }, plan.pull.isEmpty())
        assertEquals("the file the phone is holding was not counted as kept: " + plan.keep.map { it.name },
            listOf("sermon.mp3"), plan.keep.map { it.name })

        val outcome = ChainSync(scene.folder).run(scene.phone, scene.files)
        assertEquals("a phone holding the host's file pulled it over the radio: " + outcome.words,
            0, outcome.pulled)
        assertTrue("a folder that reads as its host is not reported in sync: " + outcome.words,
            outcome.fullyInSync)
    }

    @Test
    fun `a full copy that does not hash to the host's is asked for again`() {
        val scene = Transcoding("full-stale", mapOf("sermon.mp3" to 9_000))
        // The same number of bytes, a different file - a recording trimmed and re-saved on the PC, or a copy
        // that came over a cable half-way. Size alone says this file is the host's file; the host's checksum
        // is what says it is not.
        File(scene.folder, "sermon.mp3").writeBytes(ByteArray(9_000) { (it % 197).toByte() })

        val plan = ChainSync(scene.folder).plan(scene.files)
        assertEquals("a chain holding a file the host's checksum does not match was left alone: " +
            plan.pull.map { it.name }, scene.files.map { it.name }, plan.pull.map { it.name })

        val outcome = ChainSync(scene.folder).run(scene.phone, scene.files)
        assertTrue("the re-pull of a full copy stopped: " + outcome.words, outcome.ok)
        assertEquals("the bytes on the phone are not the file the host promised",
            9_000L, scene.bytesOf("sermon.mp3"))
        assertTrue("the phone kept no record of the full copy it brought: " + outcome.words,
            ChainLedger.read(scene.folder).entry("sermon.mp3") != null)
    }

    @Test
    fun `a host that lists nothing takes nothing off the phone, and nothing off its own record`() {
        val scene = Transcoding("empty-list", mapOf("sermon.mp3" to 9_000))
        val first = syncingOn(scene, scene.phone).run(scene.phone, scene.files)
        assertTrue("the folder's first sync did not fill it: " + first.words, first.ok)
        assertEquals(listOf("sermon.mp3"), scene.landed())
        assertNotNull("a sync brought a file and wrote no record of it",
            ChainLedger.read(scene.folder).entry("sermon.mp3"))

        // The PC's hosted folder is standing empty - a person moved the library to another drive and has not
        // pointed yt-msd at it yet. The phone keeps the copy it is holding, and it keeps the record of that
        // copy: a record emptied against a nothing-list is a phone that has forgotten what it is holding, and
        // the moment the drive comes back it asks its host for the whole folder over again.
        val wire = scene.connected()
        val outcome = syncingOn(scene, wire).run(wire, emptyList())
        assertEquals("a host that listed nothing had files deleted off the phone", 0, outcome.deleted)
        assertEquals("a host that listed nothing emptied the phone's folder: " + scene.landed(),
            listOf("sermon.mp3"), scene.landed())
        assertNotNull("the record of a file the phone is still holding was thrown away with nothing to replace it",
            ChainLedger.read(scene.folder).entry("sermon.mp3"))

        val again = scene.connected()
        val second = syncingOn(scene, again).run(again, scene.list(again))
        assertEquals("a phone that had its record emptied asked its host for a file it is holding: " +
            second.words, 0, second.pulled)
    }
    @Test
    fun `a sync whose host stops answering halfway through a folder says it was the connection`() {
        // The screen coming down, a radio taking a power-save nap, a PC's Wi-Fi dropping a frame: none of these
        // send the phone a reason. The answers stop. A sync that reads that as "the host would not send these
        // files" sends a person off to check a sync code that was never wrong; a sync that reads it as the wire
        // is a sync worth asking once more, because the half that landed stayed landed and the next ask starts
        // from there.
        val scene = Transcoding("wire-dropped", mapOf("a.mp3" to 9_000, "b.mp3" to 9_000, "c.mp3" to 9_000))
        scene.host.dropAfterFiles = 1
        val outcome = syncingOn(scene, scene.phone).run(scene.phone, scene.files)

        assertFalse("a sync whose host stopped answering called itself finished: " + outcome.words, outcome.ok)
        assertTrue("a sync whose host stopped answering did not say the connection went: " + outcome.words,
            outcome.wireFault)
        assertEquals("the file that came over before the connection went is not counted as brought: " +
            outcome.pulled, 1, outcome.pulled)
        assertEquals("the phone is not holding the one file the dropped connection managed to bring: " +
            scene.landed(), listOf("a.mp3"), scene.landed())
        assertEquals("a folder the connection ran out in front of is not described as a folder of failures: " +
            outcome.failed, listOf("b.mp3", "c.mp3"), outcome.failed)

        // The ask again, told here one level below the sync cycle that makes it: a fresh connection, the
        // chain's own record of the file it already has, and the two that are owed. This is the whole reason a
        // dropped wire is worth retrying - the retry is short because the ledger is honest.
        val again = scene.connected()
        val second = syncingOn(scene, again).run(again, scene.list(again))
        assertTrue("the ask after a dropped connection did not finish the folder: " + second.words, second.ok)
        assertFalse("a sync that came down clean said the connection had gone", second.wireFault)
        assertEquals("the re-ask did not bring the files the dropped connection left off: " + scene.landed(),
            listOf("a.mp3", "b.mp3", "c.mp3"), scene.landed())
        assertEquals("the re-ask pulled the file the phone already had: " + second.pulled, 2, second.pulled)
    }

    @Test
    fun `a file the host would not send is not read as a connection that went`() {
        // The other half of the same line on the screen, and the half a second ask cannot fix: the host
        // answered, and what it said was no. Nothing about this failure is a wire, and a phone that retried it
        // would buy the same sentence twice.
        val scene = Transcoding("host-refused", mapOf("a.mp3" to 9_000, "b.mp3" to 9_000))
        scene.host.refuses += "b.mp3"
        val outcome = syncingOn(scene, scene.phone).run(scene.phone, scene.files)

        assertFalse("a sync whose file the host refused called itself finished: " + outcome.words, outcome.ok)
        assertFalse("a host that refused one of two files was read as a connection that gave out: " +
            outcome.words, outcome.wireFault)
        assertEquals("the file that came over before the refusal is not counted as brought: " + outcome.pulled,
            1, outcome.pulled)
        assertEquals(listOf("a.mp3"), scene.landed())
    }

    /**
     * A `PULL_FILE` is a promise and a stream on one socket, with nothing between them but the order they
     * are read in. A phone that reads a frame it was not owed takes the bytes that follow it, files them
     * under the name it is asking for, and every checksum it can run says they arrived whole - which they
     * did, for a different recording than the one it asked for. A whole folder is then one answer behind:
     * rows that name one track lying over files that play another, and a recording the phone will not ask
     * for again because a file with its name is sitting right there.
     */
    @Test
    fun `a host that answers an ask with another recording does not fill the phone with it`() {
        val scene = Transcoding("answered-wrong", mapOf("a.mp3" to 9_000, "b.mp3" to 9_000, "c.mp3" to 9_000))
        // The first ask of the folder is answered with another recording: its name, its size, its checksum
        // and its bytes. `a.mp3` is what the phone asked for and what the phone's page will say it holds.
        scene.host.answersAs += ("a.mp3" to "b.mp3")
        val outcome = syncingOn(scene, scene.phone).run(scene.phone, scene.files)

        assertFalse("a sync answered another recording called itself finished: " + outcome.words, outcome.ok)
        // Not a file a re-ask can turn into a yes, and not only this file either - whatever is read next off
        // that socket is answered for the wrong file too. So the cycle says it was the connection, and the
        // ask again that follows finds the host on a connection of its own.
        assertTrue("a sync answered another recording did not say the connection went: " + outcome.words,
            outcome.wireFault)
        // Nothing was filed. The bytes on offer were never read, so no recording of this folder sits on the
        // phone under a name that is not its own - which is the whole of the point, since a phone cannot
        // tell afterwards which of a hundred files to believe.
        assertEquals("a phone filed a recording under the name of the recording it asked for: " +
            scene.landed(), emptyList<String>(), scene.landed())
        // And it stopped asking. Two files were still owed, and working through them over a wire that has
        // started answering out of turn is exactly what the check above is for.
        assertEquals("a phone kept asking its host over a wire that had answered the wrong file: " +
            scene.host.asked.map { FrameRead.text(it, "filename") },
            listOf("a.mp3"), scene.host.asked.map { FrameRead.text(it, "filename") })
        assertEquals("the files a shifted wire left unasked are not named among the failures: " +
            outcome.failed, listOf("a.mp3", "b.mp3", "c.mp3"), outcome.failed)

        // The ask again, on a connection of its own, now that the host has stopped answering out of turn.
        // This is the half that matters to a person's library: the mismatched file was never filed, so the
        // chain's record says nothing about it, and the next cycle asks for everything - which is the only
        // way a recording the shifted wire skipped over ever comes down.
        scene.host.answersAs.clear()
        val again = scene.connected()
        val repaired = syncingOn(scene, again).run(again, scene.list(again))
        assertTrue("the sync after a shifted answer did not finish the folder: " + repaired.words, repaired.ok)
        assertFalse("a sync that came down clean said the connection had gone", repaired.wireFault)
        assertEquals("the ask after a shifted answer did not bring every recording of the folder: " +
            scene.landed(), listOf("a.mp3", "b.mp3", "c.mp3"), scene.landed())
        listOf("a.mp3", "b.mp3", "c.mp3").forEach { name ->
            assertTrue("the file the phone holds as $name is not built from $name's own bytes",
                scene.holdsTheCopyOf(name))
        }
    }

    /**
     * The frame that shifts a folder is most likely a `PONG` the phone's own warmer left behind: a `PING`
     * sent a moment before the warmer was stood down to ask for a file, and answered once nobody was left
     * to read it. Stepping over it is the difference between a folder that fills up and a folder that is
     * quietly, permanently wrong.
     */
    @Test
    fun `a keepalive pong left on the socket does not shift the folder`() {
        val scene = Transcoding("stray-pong", mapOf("a.mp3" to 9_000, "b.mp3" to 9_000))
        // Two ahead of the first ask, because the phone's warmer can leave more than one `PING` behind on
        // a connection it is about to use for a folder, and one ask has to step over all of them to get to
        // its own answer. One ahead of the second, because a second one later in the same folder is the
        // same accident and the same fix.
        scene.host.pingsBefore += "a.mp3"
        scene.host.pingsBefore += "a.mp3"
        scene.host.pingsBefore += "b.mp3"
        val outcome = syncingOn(scene, scene.phone).run(scene.phone, scene.files)

        assertTrue("a sync whose host left a ping answer on the socket did not fill the folder: " +
            outcome.words, outcome.ok)
        assertFalse("a ping answer read ahead of a file answer was taken for a connection that went: " +
            outcome.words, outcome.wireFault)
        assertEquals(listOf("a.mp3", "b.mp3"), scene.landed())
        // Names alone do not make this check - a shifted read leaves the right names on the phone, too. The
        // bytes have to belong to the recording they are named for, which is the one thing a phone has no
        // way of knowing afterwards.
        listOf("a.mp3", "b.mp3").forEach { name ->
            assertTrue("the file the phone holds as $name is not built from $name's own bytes",
                scene.holdsTheCopyOf(name))
        }
    }

    /**
     * Whether the copy this scene's phone holds of [name] was made from that recording.
     *
     * [SmallCopyHost] writes the name and the shape of what it was asked for into the front of the bytes it
     * sends, so a copy of `a.mp3` begins `a.mp396k` and a copy of `b.mp3` begins anything else. That is the
     * one mark on a phone's copy that says what it was made from, and it is enough to catch a folder that
     * is one answer behind.
     */
    private fun Transcoding.holdsTheCopyOf(name: String): Boolean {
        val head = File(folder, name).readBytes().take(64).toByteArray()
        return String(head, Charsets.UTF_8).startsWith(name + Protocol.PULL_PROFILE_96K)
    }
}

