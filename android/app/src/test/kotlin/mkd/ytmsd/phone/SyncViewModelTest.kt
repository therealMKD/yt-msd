// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The window's logic, away from the window. These are Robolectric checks - they run on this machine, with
// the real Android framework classes, and they drive the same view-model the phone drives. The host is a
// ScriptedHost on a local port that answers out of the recorded Python session, so adding a chain, syncing
// it, taking a file, pausing a chain and changing the interval all happen with no phone, no emulator and no
// PC hosting a chain. No check drives the view-model's Scan across a network: a check that walked this
// machine's subnet would be a check that depended on what is plugged into it. The two seams
// [SyncViewModel.scanTargetsForChecks] and [SyncViewModel.scanPortsForChecks] are what a check that needs the
// Scan itself uses - one address, the one port the host it stands in front of is answering on - and the scan
// rule underneath them is checked on a target list that names one address.
package mkd.ytmsd.phone

import android.content.Context
import dev.ytmsd.protocol.Protocol
import dev.ytmsd.protocol.Transfer
import dev.ytmsd.protocol.testing.FixtureLibrary
import dev.ytmsd.protocol.testing.PhoneSession
import dev.ytmsd.protocol.testing.ScriptedHost
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncViewModelTest {

    /** A view-model, a phone, and a host answering out of the recording. */
    private class Scene(
        val context: Context,
        val session: PhoneSession,
        val host: ScriptedHost,
        val model: SyncViewModel,
        val root: File,
    ) {
        fun close() {
            model.shutdown()
            host.stop()
            root.deleteRecursively()
        }
    }

    /** A scripted host on its own port, and a view-model that has just started on this phone. */
    private fun hosted(tag: String): Scene {
        val session = PhoneSession.load()
        val root = Files.createTempDirectory(tag).toFile()
        val library = FixtureLibrary.writeInto(File(root, "host library"))
        val host = ScriptedHost(session, library).also { it.start() }
        val context = phone()
        val model = SyncViewModel()
        model.init(context)
        // The frames the recording has name the address the recording was made from, and an AUTH that names
        // this machine's address is a different frame.
        model.nameClientIpForChecks(session.clientIp)
        return Scene(context, session, host, model, root)
    }

    /** This phone. */
    private fun phone(): Context =
        Robolectric.buildActivity(MainActivity::class.java).setup().get()

    /** Stand one chain on the phone the way the Connect press stands one, and hand back its card. */
    private fun Scene.connect(name: String = "Front Room"): PhoneChain {
        model.addChain(name, "127.0.0.1", session.chain, host.port, recordedShape)
        assertTrue("no card appeared: " + model.status.value, await { model.chains.value.isNotEmpty() })
        // The sync that press runs has to have finished before the card is read, because the card is what a
        // sync writes: the host's own name for the chain, and the time the sync finished.
        assertTrue("the first sync never finished: " + model.status.value,
            await { model.chains.value.first().lastSynced > 0L })
        return model.chains.value.first()
    }

    /**
     * The shape these checks' chains keep, which is not the shape a phone makes a chain keep now.
     *
     * The host every check here stands in front of is a recording of a Python session: it answers a
     * `PULL_FILE` with the file as it lies in its library and names no profile, which is exactly the answer a
     * chain keeping a small copy stops at (see the shape stop in [ChainSync]). A check that wants a synced
     * folder off this host therefore asks for the full copy by name, and a check that wants the small copies
     * says so and stands the host that makes them - `SmallCopyHost`.
     */
    private val recordedShape: String get() = Protocol.PULL_PROFILE_RAW

    /** A second chain on the cards, made the way [Scene.connect] makes the first one. */
    private fun SyncViewModel.addRecordedChain(name: String, code: String, port: Int) {
        addChain(name, "127.0.0.1", code, port, recordedShape)
    }

    /** Wait for a view-model to say what it is going to say - it works on a thread of its own. */
    private fun await(millis: Long = 30000, condition: () -> Boolean): Boolean {
        val until = System.currentTimeMillis() + millis
        while (System.currentTimeMillis() < until) {
            if (condition()) return true
            Thread.sleep(100)
        }
        return condition()
    }

    private fun sha256Of(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }

    /**
     * The frames the recording does not cover, which are the `HELLO` frames a phone speaks before it
     * authenticates: the recording is of a session that starts at the `AUTH`.
     */
    private fun Scene.unrecorded() = host.mismatches.filterNot { it.contains("HELLO") }

    @Test
    fun `a chain named by hand is on the cards, its first sync ran, and its files are on the phone`() {
        val scene = hosted("ytmsd-phone-app")
        try {
            val chain = scene.connect()
            assertEquals("Front Room", chain.name)
            assertEquals("127.0.0.1", chain.ip)
            assertEquals(scene.host.port, chain.port)
            assertEquals(scene.session.chain, chain.code)
            assertEquals("Phone Test", chain.hostChainName)
            assertEquals(1, chain.protocolVersion)

            // The host's list is on the player, because the chain that just synced is the chain the player
            // shows, and the files the sync pulled are the files the phone is holding.
            assertTrue("the sync left no list on the player: " + scene.model.status.value,
                await { scene.model.tracks.value.isNotEmpty() })
            assertEquals(listOf("one.mp3", "two.mp3"), scene.model.tracks.value.map { it.name })
            assertEquals(listOf(36L, 43L), scene.model.tracks.value.map { it.size })
            assertTrue("the sync pulled nothing: " + scene.model.status.value,
                await { scene.model.filesOnPhone().size == 2 })
            assertEquals(chain.key, scene.model.playingChainOrNull()?.key)

            // The host saw the frames the recording says a client speaks, and nothing else.
            scene.unrecorded().forEach { line -> throw AssertionError("the host saw something else: $line") }
        } finally {
            scene.close()
        }
    }

    @Test
    fun `a card reads its own rows, in the desktop's order, from the record and the folder`() {
        val scene = hosted("ytmsd-phone-sync")
        try {
            val chain = scene.connect()
            val rows = scene.model.cardRows(chain)
            assertTrue("the card does not say where the chain is: " + rows,
                rows.first().startsWith("Host: 127.0.0.1:"))
            assertTrue("the card does not say the code it opens with: " + rows,
                rows.contains("Code: " + scene.session.chain))
            assertTrue("the card does not say the host's own name for the chain: " + rows,
                rows.contains("On the host: Phone Test"))
            assertTrue("the card does not say the shape and the mirror: " + rows,
                rows.contains("Full copy + Mirror"))
            assertTrue("the card does not say what is in the folder, and what it weighs: " + rows,
                rows.contains("2 file(s) on the phone - 79 bytes"))
            assertTrue("the card does not say when it last finished: " + rows,
                rows.any { it.startsWith("Last Synced: ") && !it.endsWith("never") })
            // The host's protocol is the one line the phone learned from a host rather than wrote down, and
            // the one line a person pressing this card can do nothing with: it is developer mode's, and with
            // the app's own numbers off the card ends where the last sync is.
            assertTrue("the card carries the host's protocol line with developer mode off: " + rows,
                rows.none { it == chain.protocolWords() })
            assertTrue("the card does not end with its last sync: " + rows,
                rows.last().startsWith("Last Synced: "))
            scene.model.setDeveloperMode(true)
            val shown = scene.model.cardRows(chain)
            assertTrue("the protocol line is not back on the card with developer mode on: " + shown,
                shown.last() == chain.protocolWords())
        } finally {
            scene.close()
        }
    }

    @Test
    fun `the phone's total is every file the chain folders hold, and comes down when a chain takes its files with it`() {
        val scene = hosted("ytmsd-phone-total")
        try {
            val chain = scene.connect()
            // The cycle that made the folder is what asks for the number, so the phone's total is the folders as
            // they stand the moment a sync is over - and not a number that waits for the Settings page to be
            // opened to be worked out. The recording's two files are 36 and 43 bytes.
            assertTrue("the chain folders were never walked: " + scene.model.dataWords(),
                await { scene.model.dataFiles.value == 2 })
            assertEquals("the total is not the bytes this phone is holding",
                79L, scene.model.dataBytes.value)
            assertEquals("Music on this phone: 2 file(s), 79 bytes.", scene.model.dataWords())

            // A chain crossed off takes its files with it, so the room they were taking comes back. The total
            // is still read off the folders on the disk (see [PhoneSync.chainFolders]), and the disk has one
            // fewer folder on it - which is the whole point of the delete (see [PhoneSync.deleteChainFiles]).
            scene.model.deleteChain(chain)
            assertTrue("the chain is still on the cards: " + scene.model.chains.value,
                await { scene.model.chains.value.isEmpty() })
            assertTrue("the total did not come down with the chain's files: " + scene.model.dataWords(),
                await { scene.model.dataFiles.value == 0 && scene.model.dataBytes.value == 0L })
            assertEquals("No music on this phone yet.", scene.model.dataWords())
            assertTrue("the phone never said what it took off the phone: " + scene.model.status.value,
                await { scene.model.status.value.text.contains("2 file(s) came off the phone") })

            // A phone whose folders hold nothing says so, and says it without a zero a person has to read.
            assertEquals("No music on this phone yet.", ChainSettings.dataWords(0, 0L))
        } finally {
            scene.close()
        }
    }


    @Test
    fun `a take lands the file the host named, hashing to what the host promised`() {
        val scene = hosted("ytmsd-phone-take")
        try {
            val chain = scene.connect()
            val folder = scene.model.folderFor(chain)
            assertTrue("the sync did not fill the chain's folder: " + folder.name,
                folder.isDirectory && Transfer.audioFiles(folder).size == 2)

            // A person who cleaned up after themselves, and then presses Take on the file they cleaned up.
            val gone = File(folder, "one.mp3")
            assertTrue(gone.isFile)
            assertTrue(gone.delete())
            val track = scene.model.tracks.value.first { it.name == "one.mp3" }
            scene.model.take(track)
            assertTrue("the take left nothing behind: " + scene.model.status.value,
                await { File(folder, "one.mp3").isFile })
            assertEquals(FixtureLibrary.bodies.getValue("one.mp3"),
                File(folder, "one.mp3").readText(Charsets.UTF_8))
            val promised = scene.session.framesOf("recv").mapNotNull { frame ->
                (frame["sha256"] as? JsonPrimitive)?.content
            }.first()
            assertEquals(promised, sha256Of(File(folder, "one.mp3")))

            // The second press on a file the phone already has asks the host for nothing: it says so, and it
            // hands the file over to be played, because a row pressed twice is a row played twice.
            var secondFile: File? = null
            var secondOk = false
            scene.model.take(track) { arrived, note, file ->
                secondOk = arrived
                secondFile = file
                assertTrue("a file the phone has must not be pulled again: " + note,
                    note.contains("already on the phone", ignoreCase = true))
            }
            assertTrue(await { secondFile != null })
            assertTrue(secondOk)
            assertEquals("one.mp3", secondFile!!.name)
            scene.unrecorded().forEach { line -> throw AssertionError("the host saw something else: $line") }
        } finally {
            scene.close()
        }
    }

    @Test
    fun `a take asked as a small copy, answered with the full file, keeps nothing and says why`() {
        val scene = hosted("ytmsd-phone-take-shape")
        try {
            val chain = scene.connect()
            val folder = scene.model.folderFor(chain)
            assertTrue("the sync did not fill the chain's folder: " + folder.name,
                folder.isDirectory && Transfer.audioFiles(folder).size == 2)

            // The phone asks for 128k. The host in this recording answers with its own file and its own
            // name - which is what a host with no ffmpeg does, and what every host built before the small
            // copies does. The bytes are the file the chain asked to stop having, so they go back out of
            // the phone at the door: a chain folder with the full file in it has the recording twice, and
            // the press is answered as a take that did not happen rather than as a file the row says is
            // on the phone and is not.
            scene.model.setQuality(scene.model.chains.value.first(), "128k")
            assertTrue(File(folder, "one.mp3").delete())
            // The row the person presses is the file the host names. The phone files a small copy under that
            // same name, so a 128k chain's row is `one.mp3` and not `one-128k-phone.mp3`.
            val row = scene.model.tracks.value.first { it.local == "one.mp3" }
            var answered: Triple<Boolean, String, File>? = null
            scene.model.take(row) { arrived, note, file -> answered = Triple(arrived, note, file) }
            assertTrue("the take never answered: " + scene.model.status.value, await { answered != null })
            assertFalse("a take answered with the full file said a file arrived: " + answered!!.second,
                answered!!.first)
            assertTrue("the take's answer does not say the copies came full and were not kept: " +
                answered!!.second,
                answered!!.second.contains("full copies") && answered!!.second.contains("did not keep them"))
            assertFalse("the phone kept the host's full file under the 128k copy's name",
                File(folder, "one-128k-phone.mp3").isFile)
            assertFalse("the phone kept the host's full file under the host's own name",
                File(folder, "one.mp3").isFile)
        } finally {
            scene.close()
        }
    }



    @Test
    fun `a phone left showing a list keeps its connection warm`() {
        val scene = hosted("ytmsd-phone-warm")
        try {
            scene.connect()
            assertTrue("the sync did not leave a list on the player: " + scene.model.status.value,
                await { scene.model.tracks.value.isNotEmpty() })

            // The host reads its next command with a 30-second timeout and hangs up on a client that stopped
            // to read a screen - which is what a phone does every time it lists a library for a person to
            // pick at. The protocol's answer is a PING every 10 seconds; what the view-model promises, and
            // what this check reads, is that the phone is left parked on a connection that is being kept
            // warm - the pings themselves, on the protocol's own ten-second clock, are checked by
            // `ParkedWarmTest` with the interval run short.
            assertTrue(
                "the phone was not left keeping its connection warm: " +
                    "warm=" + scene.model.keepingWarm() + " pings=" + scene.model.warmPings(),
                await(millis = 5000) { scene.model.keepingWarm() },
            )
            assertTrue("the host saw frames the recording does not have: " + scene.host.mismatches,
                scene.unrecorded().isEmpty())
        } finally {
            scene.close()
        }
    }


    @Test
    fun `a take that finds the host gone is said, and said again on the second press`() {
        val scene = hosted("ytmsd-phone-hangup")
        try {
            val chain = scene.connect()
            assertTrue("the sync did not leave a list on the player: " + scene.model.status.value,
                await { scene.model.tracks.value.isNotEmpty() })

            // Half a minute of reading the list, and the PC is gone: the host closes the connection the
            // phone is holding and stops answering at all. The phone cannot see either of these happen, so
            // the next press has to find out by failing, and say what a person can act on.
            scene.host.hangUp()
            scene.host.stop()
            val folder = scene.model.folderFor(chain)
            assertTrue(File(folder, "two.mp3").delete())
            val track = scene.model.tracks.value.first { it.name == "two.mp3" }
            val taking = "Taking ${track.name} as ${track.local} ..."
            var note = ""
            scene.model.take(track) { _, words, _ -> note = words }

            assertTrue("the first take sat on the window: " + scene.model.status.value,
                await(millis = 90000) { scene.model.status.value.text != taking })
            assertTrue("the first take did not say what a person can act on: " + note,
                note.contains("Check that the PC is hosting", ignoreCase = true))
            assertTrue("the first take left a file behind: " + note, !File(folder, "two.mp3").exists())

            // The press a person makes when the first one "did not work". This is where a phone used to say
            // "Taking ..." and mean it forever, because the ask threw and nothing was listening for it.
            var again = ""
            scene.model.take(track) { _, words, _ -> again = words }
            assertTrue("the second take sat on the window saying Taking forever: " + scene.model.status.value,
                await(millis = 90000) { scene.model.status.value.text != taking })
            assertTrue("the second take did not name the lost connection: " + again,
                again.contains("Check that the PC is hosting", ignoreCase = true))
        } finally {
            scene.close()
        }
    }

    @Test
    fun `a take answers its press, whether the host is hosting or not, and never sits on Taking`() {
        val scene = hosted("ytmsd-phone-reopen")
        try {
            val chain = scene.connect()
            val folder = scene.model.folderFor(chain)
            assertTrue(File(folder, "one.mp3").delete())
            val track = scene.model.tracks.value.first { it.name == "one.mp3" }
            val taking = "Taking ${track.name} as ${track.local} ..."

            // The host closed the connection while the person was reading the list. The next press either
            // finds the host hosting (the phone opens the chain again and takes the file) or finds it gone
            // (the words name what to check). Both are answers; what the window may not do is go on saying
            // "Taking ..." after the press is over.
            scene.host.hangUp()
            var note = ""
            var arrived = false
            scene.model.take(track) { ok, words, _ ->
                arrived = ok
                note = words
            }
            assertTrue("the take sat on the window: " + scene.model.status.value,
                await(millis = 90000) { scene.model.status.value.text != taking })
            assertTrue("the take said nothing about the file: " + note, note.contains("one.mp3"))
            assertTrue("the take landed a file and said it did not: " + note,
                arrived == File(folder, "one.mp3").isFile)

            // The press a person makes because they are not sure the first one worked: it answers too.
            var second = ""
            scene.model.take(track) { _, words, _ -> second = words }
            assertTrue(await(millis = 90000) { second.isNotEmpty() })
            assertTrue("the second press said nothing: " + second, second.contains("one.mp3"))
        } finally {
            scene.close()
        }
    }

    @Test
    fun `a paused chain is skipped by a timed pass, and a press runs through the pause`() {
        val scene = hosted("ytmsd-phone-pause")
        try {
            val chain = scene.connect()
            scene.model.pauseSync(chain, -1)
            val paused = scene.model.chains.value.first { it.key == chain.key }
            assertTrue("a chain paused forever reads as unpaused", paused.isPausedAt(System.currentTimeMillis()))
            assertEquals("Paused forever", paused.pauseWords(System.currentTimeMillis()))

            // A timer is a request: the gate reads the pause and the chain is left alone, with the reason on
            // the status line and on the card.
            scene.model.autoSyncPass()
            assertTrue("a timed pass ran a paused chain: " + scene.model.status.value,
                scene.model.status.value.text.startsWith("Skipped Front Room - Paused forever"))
            assertTrue("the card does not say the chain is paused: " + scene.model.cardRows(paused),
                scene.model.cardRows(paused).contains("Paused forever"))

            // A press is an order. Force Sync checks no gate at all, the desktop's card's press included.
            scene.model.forceSync(chain)
            assertTrue("Force Sync did not run through the pause: " + scene.model.status.value,
                await(millis = 25000) { scene.model.status.value.text.contains("Syncing Front Room") })
            assertTrue(await(millis = 25000) { scene.model.syncingKey.value == null })
            assertTrue("a press ended the pause",
                scene.model.chains.value.first { it.key == chain.key }.isPausedAt(System.currentTimeMillis()))

            // The card's Resume, which is the only way out of a pause.
            scene.model.resumeSync(chain)
            assertFalse("Resume left the chain paused",
                scene.model.chains.value.first { it.key == chain.key }
                    .isPausedAt(System.currentTimeMillis()))
        } finally {
            scene.close()
        }
    }

    @Test
    fun `a chain bound to a network this phone cannot read is skipped, and says the network`() {
        val scene = hosted("ytmsd-phone-wifi")
        try {
            val chain = scene.connect()
            scene.model.bindWifi(chain, "Kitchen")
            val bound = scene.model.chains.value.first { it.key == chain.key }
            assertEquals("Kitchen", bound.wifiSsid)
            assertTrue("a timed pass ran a chain bound to another network: " + scene.model.status.value,
                run { scene.model.autoSyncPass(); scene.model.status.value.text.contains("Skipped Front Room - Wi-Fi: Kitchen") })
            assertTrue("the skip did not say what a person can act on: " + scene.model.status.value,
                scene.model.status.value.text.contains("cannot read this network's name") ||
                    scene.model.status.value.text.contains("the phone is on"))
            assertTrue("the card does not say the binding: " + scene.model.cardRows(bound),
                scene.model.cardRows(bound).contains("Wi-Fi: Kitchen"))

            // Clearing the binding puts the chain back on any network, and names a press as unaffected.
            scene.model.bindWifi(chain, "")
            val free = scene.model.chains.value.first { it.key == chain.key }
            assertEquals("", free.wifiSsid)
            assertTrue("clearing the binding was not said: " + scene.model.status.value,
                scene.model.status.value.text.contains("syncs on any network", ignoreCase = true))
        } finally {
            scene.close()
        }
    }

    @Test
    fun `the interval is said, written down, and read back by the next start`() {
        val scene = hosted("ytmsd-phone-interval")
        try {
            scene.model.setInterval(15)
            assertEquals(15, scene.model.intervalMinutes.value)
            assertTrue("the interval was not announced: " + scene.model.status.value,
                scene.model.status.value.text.contains("Auto sync is on - every 15 minute(s)"))

            // Zero is the setting the desktop's spin box does not have and a phone needs.
            scene.model.setInterval(0)
            assertEquals(0, scene.model.intervalMinutes.value)
            assertTrue("zero is not only when pressed: " + scene.model.status.value,
                scene.model.status.value.text.contains("Auto sync is off - only when pressed"))

            // The number is written down before it is announced, so the next start of the same phone starts
            // on the interval the person set - the desktop reads `auto_sync_interval_mins` the same way.
            scene.model.setInterval(15)
            val next = SyncViewModel()
            next.init(scene.context)
            assertEquals("the restarted app read no interval", 15, next.intervalMinutes.value)
            assertEquals("the restarted app has no words for the interval it read",
                "every 15 minute(s)", ChainSettings.words(next.intervalMinutes.value))
            next.shutdown()

            // A number off the end of the box is bounded, and not stored as it was typed.
            scene.model.setInterval(99999)
            assertTrue("a number off the end of the dial was stored as typed: " + scene.model.intervalMinutes.value,
                scene.model.intervalMinutes.value in 1..ChainSettings.MAX_INTERVAL_MINUTES)
        } finally {
            scene.close()
        }
    }

    @Test
    fun `developer mode is off, written down, read back by the next start, and moves the numbers the sync says`() {
        val scene = hosted("ytmsd-phone-developer-mode")
        try {
            // Off is the app a person who never asked for the phone's numbers gets, and it has words - two
            // of them, which is all the setting is worth saying to the person who pressed it.
            assertFalse("the app starts in developer mode", scene.model.developerMode.value)
            assertEquals("the phone has no words for the setting it starts on",
                "Off", ChainSettings.developerWords(scene.model.developerMode.value))

            // The timer is put away first: this check reads one sync's answer, and a timed pass would write
            // another sync's words over it while the check was looking.
            scene.model.setInterval(0)
            val chain = scene.connect()
            assertTrue("the sync line named the machine it asked: " + scene.model.status.value,
                !scene.model.status.value.text.contains("127.0.0.1"))
            assertTrue("the card carried the host's protocol with developer mode off: " +
                scene.model.cardRows(chain), scene.model.cardRows(chain).none { it == chain.protocolWords() })

            // Pressed on, the same phone says its own numbers: the address each sync asked, the protocol each
            // host answered with. They are the two facts a support answer is built from, and the two a person
            // following a sync on a phone screen has no use for.
            scene.model.setDeveloperMode(true)
            assertEquals("developer mode on did not say what it moved to",
                "Developer mode On.", scene.model.status.value.text)
            scene.model.setDeveloperMode(false)
            assertEquals("developer mode off did not say what it moved to",
                "Developer mode Off.", scene.model.status.value.text)
            scene.model.setDeveloperMode(true)
            assertTrue("the card did not gain the host's protocol line: " + scene.model.cardRows(chain),
                scene.model.cardRows(chain).last() == chain.protocolWords())
            scene.model.forceSync(chain)
            assertTrue("the sync line did not gain the address: " + scene.model.status.value,
                await { scene.model.status.value.text.contains("(127.0.0.1:" + scene.host.port + ")") })

            // Written down before it is announced, for the interval's reason: the setting is this phone's, so
            // the next start of the same phone comes back in developer mode and its cards are painted from it.
            val next = SyncViewModel()
            next.init(scene.context)
            assertTrue("the restarted app came back out of developer mode", next.developerMode.value)
            assertTrue("the restarted app's card does not name the protocol it read: " + next.cardRows(chain),
                next.cardRows(chain).last() == chain.protocolWords())
            next.shutdown()
        } finally {
            scene.close()
        }
    }

    @Test
    fun `a row carries the tags the file on the phone carries, and its length`() {
        val scene = hosted("ytmsd-phone-tags")
        try {
            // The framework's reader answers on a phone. A check names the reader its own fixture files
            // answer with, and the row is built from it the way it is built from the bytes the phone holds.
            scene.model.tagSourceForChecks = TagSource { FileTags("A2O LITE", "NEON", 232_000L) }
            val chain = scene.connect()
            scene.model.selectTab(chain.key)
            val rows = scene.model.tracks.value
            assertTrue("the tab shows no file the sync pulled: " + rows.map { it.local }, rows.isNotEmpty())
            val row = rows.first()
            assertEquals("the row does not carry the artist and title the file's tags carry",
                "A2O LITE - NEON", row.tags.label(row.name))
            assertEquals("the row does not carry the length the file's tags carry",
                "3:52", row.tags.durationWords())
            assertEquals("the length a row writes is not in the shape the desktop's bar writes it",
                "1:02:05", Clock.words(3_725_000L))
            assertEquals("a file with no length to state writes a length", "", Clock.words(0L))
        } finally {
            scene.close()
        }
    }

    @Test
    fun `a file that carries no tags falls back on its own name, with its container taken off`() {
        assertEquals("the container is left on the name a row falls back on",
            "A2O LITE - NEON", FileTags().label("A2O LITE - NEON.mp3"))
        assertEquals("a name that is not an audio file's name is left exactly as the host wrote it",
            "session notes.txt", FileTags().label("session notes.txt"))
        assertEquals("a name with no container at all is left as it is",
            "Neon", FileTags().label("Neon"))
        assertEquals("a title with no artist is the title", "NEON", FileTags(title = "NEON").label("x.mp3"))
        assertEquals("an artist with no title is the artist", "A2O LITE", FileTags(artist = "A2O LITE").label("x.mp3"))
    }

    @Test
    fun `a row whose file carries half its tags takes the rest from the file's own name`() {
        // The desktop's renamer's rule, in the phone's row: the tags are the first answer, and the name is
        // asked only for a title the file does not carry - and only out of the ` - ` that says a name is an
        // artist and a title. (`_split_artist_title` in `util/text.py`, read by `rename_from_metadata_dialog`
        // in `ui/dialogs.py`.) The files are this desk's own: ADÉLA's carry an ID3v2.3 UTF-16 `TPE1`.
        assertEquals("an artist tag and a name carrying a title did not answer with the title",
            "ADÉLA - Ain't In LA", FileTags(artist = "ADÉLA").label("ADÉLA - Ain't In LA.mp3"))
        assertEquals("a file carrying no tags at all was not named by the artist and title in its name",
            "ADÉLA - Ain't In LA", FileTags().label("ADÉLA - Ain't In LA.mp3"))
        assertEquals("the name is cut at its first ' - ' and not at its last",
            "ADÉLA - Ain't In LA - 192k", FileTags().label("ADÉLA - Ain't In LA - 192k.mp3"))
        assertEquals("a title tag was answered with help from the name, which the desktop asks for no title",
            "Marijuana", FileTags(title = "Marijuana").label("ADÉLA - Marijuana.mp3"))
        assertEquals("an artist with a name carrying no separator has no title to be shown with",
            "A2O LITE", FileTags(artist = "A2O LITE").label("A2O LITE.mp3"))
        assertEquals("the tags are the first answer and the name is never the first",
            "ADÉLA - Hypnosis", FileTags(artist = "ADÉLA", title = "Hypnosis").label("IVE - 섬찟.mp3"))
    }

    @Test
    fun `a chain's folder keeps the letters of the name the person gave the chain`() {
        // The name on the card is the name on the disk. A chain named for the folder a person named gets a
        // folder carrying that name - the accents, the strokes, the ligatures and the syllables all of them,
        // and an underscore for the characters no folder can hold.
        fun folder(name: String, host: String = "") = PhoneChain(
            ip = "127.0.0.1", port = 63350, code = "4821", name = name, hostChainName = host,
        ).folderName()
        assertEquals("a chain named with an accent was filed without it",
            "ADÉLA", folder("ADÉLA"))
        assertEquals("a chain named with a stroke through the l was filed without it",
            "Dawid Podsiadło", folder("Dawid Podsiadło"))
        assertEquals("a chain named with a ligature was filed without it",
            "Grimes - 4ÆM", folder("Grimes - 4ÆM"))
        assertEquals("a chain named in syllables was filed as underscores",
            "IVE - 섬찟", folder("IVE - 섬찟"))
        assertEquals("a character a folder cannot carry is not kept in one",
            "Nico B. - Why_s this dealer_", folder("Nico B. - Why's this dealer？"))
        assertEquals("a name carrying a path separator cannot become one",
            "kitchen_pc_..", folder("kitchen/pc:.."))
        assertEquals("the host's name is used only when the phone named no name of its own",
            "ADÉLA", folder("", host = "ADÉLA"))
        assertEquals("a chain with no name anywhere at all is named by its code",
            "4821", folder(""))
    }



    @Test
    fun `crossing a chain off takes its files off the phone with it`() {
        val scene = hosted("ytmsd-phone-delete")
        try {
            val chain = scene.connect()
            val folder = scene.model.folderFor(chain)
            assertEquals(2, Transfer.audioFiles(folder).size)

            scene.model.deleteChain(chain)
            assertTrue("the chain is still on the cards: " + scene.model.chains.value,
                scene.model.chains.value.isEmpty())
            assertTrue("crossing a chain off left its files, and its folder, on the phone",
                await { !folder.exists() })
            assertTrue("the phone did not say it took the files: " + scene.model.status.value,
                await { scene.model.status.value.text.contains("2 file(s) came off the phone") })
            assertTrue("the player kept a list for a chain that is gone", scene.model.tracks.value.isEmpty())
            assertTrue("the player is still showing a chain that is gone", scene.model.playingChainOrNull() == null)
        } finally {
            scene.close()
        }
    }

    @Test
    fun `a chain crossed off takes its own folder and leaves every other chain's folder alone`() {
        val scene = hosted("ytmsd-phone-delete-one-of-two")
        try {
            val front = scene.connect("Front Room")
            scene.model.addRecordedChain("Kitchen", "5678", scene.host.port)
            assertTrue("the second chain's first sync never finished: " + scene.model.status.value,
                await { scene.model.chains.value.first { it.name == "Kitchen" }.lastSynced > 0L })
            val kitchen = scene.model.chains.value.first { it.name == "Kitchen" }
            val frontFolder = scene.model.folderFor(front)
            val kitchenFolder = scene.model.folderFor(kitchen)
            assertTrue("the two chains are filed in one folder", frontFolder.absolutePath != kitchenFolder.absolutePath)
            val kept = File(kitchenFolder, "keep-me.mp3")
            kept.writeBytes(ByteArray(1_024))

            scene.model.deleteChain(front)
            assertTrue("a chain crossed off left its own folder standing: " + frontFolder.name,
                await { !frontFolder.exists() })
            assertTrue("and it took another chain's folder with it", kitchenFolder.isDirectory)
            assertTrue("and the files of the chain this phone still follows", kept.isFile)
            assertTrue("the total did not come down to what the chain still followed is holding: " + scene.model.dataWords(),
                await { scene.model.dataFiles.value == 3 && scene.model.dataBytes.value == 1_103L })
        } finally {
            scene.close()
        }
    }

    @Test
    fun `a chain whose folder another chain still claims is left exactly where it is`() {
        // The folder is named for the chain's own name, so two chains that carry the same name are filed in
        // one folder - and the recordings of a chain this phone still follows are not the other one's to take.
        val scene = hosted("ytmsd-phone-delete-shared-folder")
        try {
            val front = scene.connect("Shared Room")
            scene.model.addRecordedChain("Shared Room", "5678", scene.host.port)
            assertTrue("the second chain's first sync never finished: " + scene.model.status.value,
                await { scene.model.chains.value.first { it.key != front.key }.lastSynced > 0L })
            val other = scene.model.chains.value.first { it.key != front.key }
            val folder = scene.model.folderFor(front)
            assertEquals("the two chains are not filed in one folder",
                folder.absolutePath, scene.model.folderFor(other).absolutePath)
            val kept = File(folder, "one.mp3")
            assertTrue("the folder holds nothing to be left behind", kept.isFile)

            scene.model.deleteChain(front)
            assertTrue("the crossed-off chain is still on the cards: " + scene.model.chains.value,
                await { scene.model.chains.value.none { it.key == front.key } })
            assertTrue("the phone still follows the other chain", scene.model.chains.value.single().key == other.key)
            assertTrue("a folder another chain claims went with a chain that only borrowed it",
                folder.isDirectory)
            assertTrue("and its files went with it", kept.isFile)
        } finally {
            scene.close()
        }
    }

    @Test
    fun `a chain's shape renames the player's rows, and the small copies are what the next sync pulls`() {
        val scene = hosted("ytmsd-phone-quality")
        try {
            val chain = scene.connect()
            val folder = scene.model.folderFor(chain)
            assertEquals("the full copy is not the host's own name", "one.mp3",
                scene.model.tracks.value.first().local)

            scene.model.setQuality(chain, "128k")
            val rows = scene.model.tracks.value.map { it.local }

            assertEquals("a shape wrote its name onto the phone's files: " + rows,
                listOf("one.mp3", "two.mp3"), rows)
            assertTrue("a row named a file the phone is not holding: " + rows,
                rows.all { File(folder, it).isFile })
            assertTrue("the shape was not said: " + scene.model.status.value,
                scene.model.status.value.text.contains("128k copies"))
            // The shape is a fact of the record and of the bytes, never of the name: the chain asks for 128k
            // and its folder is still the full copies, which is exactly what the next sync reads as work to
            // do. No sync has run since the press, so nothing small has arrived.
            val card = scene.model.chains.value.first()
            assertEquals("128k copies", ChainSync.qualityWords(card.quality))
            assertEquals("the record does not say the folder is still holding the full copy",
                Protocol.PULL_PROFILE_RAW, card.storedQuality)
            assertEquals("the card does not say the shape the way the desktop's card does",
                "128k copies + Mirror", scene.model.cardRows(card)[3])
            assertFalse("a small copy arrived with no sync running",
                File(folder, "one-128k-phone.mp3").isFile)

            // A shape no host has a bitrate for is the full copy, which is what a host always has, and the
            // rows go back to the host's own names with it.
            scene.model.setQuality(chain, "no such shape")
            assertEquals(Protocol.PULL_PROFILE_RAW, scene.model.chains.value.first().quality)
            assertEquals("the rows did not come back to the host's own names",
                listOf("one.mp3", "two.mp3"), scene.model.tracks.value.map { it.local })

        } finally {
            scene.close()
        }
    }

    @Test
    fun `a shape change and a pause made while a sync is running are still there when the sync finishes`() {
        val scene = hosted("ytmsd-phone-writeback")
        try {
            val chain = scene.connect()
            assertTrue("no sync to race with: " + scene.model.status.value,
                await { scene.model.tracks.value.isNotEmpty() })

            // The cycle the person ordered writes the chain down when it finishes, and the chain it writes
            // has to be the chain as it is then. A phone that changed the shape, paused the chain, or bound
            // it to a network while a cycle was running did that to the chain, and a cycle that finished
            // and wrote down the chain as it looked when the cycle started un-paused the chain and put the
            // full copy back on the card - a phone that quietly undid what a person pressed.
            scene.model.forceSync(chain)
            assertTrue("the cycle the press ordered did not start: " + scene.model.status.value,
                await { scene.model.syncingKey.value == chain.key })
            scene.model.setQuality(chain, "128k")
            scene.model.pauseSync(chain, -1)

            assertTrue("the second cycle never finished: " + scene.model.status.value,
                await(millis = 90000) { scene.model.syncingKey.value == null })

            val stored = scene.model.chains.value.first { it.key == chain.key }
            assertEquals("the shape pressed during the cycle did not survive it",
                "128k", stored.quality)
            assertTrue("the pause pressed during the cycle did not survive it",
                stored.isPausedAt(System.currentTimeMillis()))
            assertEquals("the card does not say the chain is paused: " + scene.model.cardRows(stored),
                "Paused forever", scene.model.cardRows(stored).first { it.startsWith("Paused") })
            assertTrue("the card does not say the shape the chain keeps: " + scene.model.cardRows(stored),
                scene.model.cardRows(stored).contains("128k copies + Mirror"))
        } finally {
            scene.close()
        }
    }


    @Test
    fun `a scan answers with the chains a host is willing to be found by`() {
        val scene = hosted("ytmsd-phone-scan")
        try {
            // The view-model's Scan walks the machine it runs on, so the scan itself is driven here on a
            // target list that names one address - the same call the phone makes against its own subnet,
            // only shorter. The recording has no HELLO in it; the scripted host composes one out of the
            // AUTH it recorded, which is what a host answers a probe with.
            // The scripted host serves one connection at a time, and the chain this view-model opened is
            // still open and warm in front of it, so the scan is asked of a phone with no connection
            // standing in the way.
            scene.model.shutdown()
            val phone = PhoneSync(scene.context)
            val (found, words) = phone.scan(listOf("127.0.0.1"), listOf(scene.host.port), "")
            assertTrue("the scan found nothing: $words", found.isNotEmpty())
            val card = found.first()
            assertEquals("127.0.0.1", card.ip)
            assertEquals(scene.host.port, card.port)
            assertEquals(scene.session.chain, card.code)
            assertEquals("Phone Test", card.name)
            assertTrue("the answer named no machine: " + card.hostName, card.hostName.isNotEmpty())
            assertEquals(1, card.protocolVersion)
            phone.close()

            // An address with nothing behind it is answered as an address with nothing behind it.
            val (nobody, quiet) = PhoneSync(scene.context).scan(listOf("127.0.0.1"), listOf(1), "")
            assertTrue("a scan found a chain on a closed port: $nobody", nobody.isEmpty())
            assertTrue("a scan that found nothing said nothing: " + quiet,
                quiet.contains("No chain is answering"))
        } finally {
            scene.close()
        }
    }

    @Test
    fun `a chain's shape is its own, and one chain's shape leaves the other chains alone`() {
        val scene = hosted("ytmsd-phone-quality-order")
        try {
            scene.connect()
            // Three chains on the cards: three PCs' folders, each with its own size on this phone.
            val store = ChainStore(scene.context)
            store.save(PhoneChain(ip = "127.0.0.1", port = scene.host.port, code = "1234", name = "Back Room"))
            store.save(PhoneChain(ip = "127.0.0.1", port = scene.host.port, code = "5678", name = "Kitchen"))
            val kitchen = store.all().first { it.name == "Kitchen" }



            // The shape is chosen on the chain's card, so the press answers that chain and that chain only.
            // The one moving part is `ChainStore.save`, which puts the chain it wrote at the head of the
            // list: the pressed card goes first, which is the card the person pressed, and the other two
            // keep the shape they were keeping - a Settings row that wrote all three at once used to
            // answer one question for every PC the phone is joined to.
            scene.model.setQuality(kitchen, "128k")

            val chains = scene.model.chains.value
            assertEquals("a shape change took a card off the list",
                listOf("Kitchen", "Back Room", "Front Room").sorted(), chains.map { it.name }.sorted())
            assertEquals("the chain that was pressed is not on the shape it was pressed to",
                Protocol.PULL_PROFILE_128K, chains.first { it.name == "Kitchen" }.quality)
            assertTrue("a shape pressed on one chain moved the shapes of the others: " +
                chains.map { chain -> chain.name + "=" + chain.quality },
                chains.filter { it.name != "Kitchen" }.all { it.quality == Protocol.PULL_PROFILE_RAW })
        } finally {
            scene.close()
        }
    }


    @Test
    fun `a chain made with a shape keeps that shape, and one made without it keeps the 96k copy`() {
        val scene = hosted("ytmsd-phone-add-quality")
        try {
            scene.connect()
            // The Add Chain page asks the shape at the moment the chain is made, and the chain's card
            // shows it from then on. A chain named without an answer keeps the smallest copy the wire names:
            // the phone is the machine in this pair that runs out of room, and it used to start every chain
            // on the shape that fills it. A person who wants the full files picks the full copy, which is
            // still the first line the page offers.
            scene.model.addChain("Big", "127.0.0.1", "5678", scene.host.port, Protocol.PULL_PROFILE_RAW)
            scene.model.addChain("Quiet", "127.0.0.1", "6789", scene.host.port)

            val chains = scene.model.chains.value
            val big = chains.first { it.name == "Big" }
            assertEquals("the chain made with a shape is not keeping it",
                Protocol.PULL_PROFILE_RAW, big.quality)
            val quiet = chains.first { it.name == "Quiet" }
            assertEquals("the chain made without one is not the smallest copy the wire names",
                Protocol.PULL_PROFILE_96K, quiet.quality)
            assertTrue("the full-copy chain's card does not say the full copy: " + scene.model.cardRows(big),
                scene.model.cardRows(big).contains("Full copy + Mirror"))
            assertTrue("the chain made without a shape does not say the copy it was made with: " +
                scene.model.cardRows(quiet),
                scene.model.cardRows(quiet).contains("96k copies + Mirror"))


        } finally {
            scene.close()
        }
    }

    @Test
    fun `the player's tabs are the chains, and crossing a chain off takes its tab with it`() {

        val scene = hosted("ytmsd-phone-tabs")
        try {
            val front = scene.connect("Front Room")
            assertEquals("a phone with one chain has that chain's tab and the search tab",
                listOf("Front Room", "YouTube search"), scene.model.tabs.value.map { it.label })
            assertEquals("the tab is not keyed by the chain it names", front.key,
                scene.model.tabs.value.first().key)
            assertTrue("the search tab is not marked as the search tab",
                scene.model.tabs.value.last().isSearch)

            scene.model.addRecordedChain("Kitchen", "5678", scene.host.port)
            assertTrue("the second chain did not get its own tab: " + scene.model.tabs.value.map { it.label },
                await { scene.model.tabs.value.map { it.label } ==
                    listOf("Kitchen", "YouTube search", "Front Room") })

            scene.model.deleteChain(front)
            assertEquals("a chain crossed off left its tab on the strip: " +
                scene.model.tabs.value.map { it.label },
                listOf("Kitchen", "YouTube search"), scene.model.tabs.value.map { it.label })
        } finally {
            scene.close()
        }
    }

    @Test
    fun `a chain's tab shows that chain's files, and the search tab shows the plan's words and no files`() {
        val scene = hosted("ytmsd-phone-tabs")
        try {
            val front = scene.connect("Front Room")
            scene.model.addRecordedChain("Kitchen", "5678", scene.host.port)
            assertTrue("the second chain's first sync never finished: " + scene.model.status.value,
                await { scene.model.chains.value.first { it.name == "Kitchen" }.lastSynced > 0L })
            val kitchen = scene.model.chains.value.first { it.name == "Kitchen" }
            File(scene.model.folderFor(front), "front-only.mp3").writeBytes(ByteArray(1_024))
            File(scene.model.folderFor(kitchen), "kitchen-only.mp3").writeBytes(ByteArray(1_024))

            scene.model.selectTab(front.key)
            assertTrue("the Front Room tab is not showing the file in Front Room's folder: " +
                scene.model.tracks.value.map { it.local },
                scene.model.tracks.value.any { it.local == "front-only.mp3" })
            assertTrue("the Front Room tab is showing a file of another chain: " +
                scene.model.tracks.value.map { it.local },
                scene.model.tracks.value.none { it.local == "kitchen-only.mp3" })
            assertEquals("the tab names a chain other than its own", front.key,
                scene.model.playingChainOrNull()?.key)

            scene.model.selectTab(kitchen.key)
            assertTrue("the Kitchen tab is not showing the file in Kitchen's folder: " +
                scene.model.tracks.value.map { it.local },
                scene.model.tracks.value.any { it.local == "kitchen-only.mp3" })

            // The search tab is the phone's own YouTube search: words, and no files, and no chain to take from.
            scene.model.selectTab(PlayerTabs.SEARCH_KEY)
            assertTrue("the search tab is not the phone's own search prompt: " + scene.model.searchRows.value,
                scene.model.searchRows.value.joinToString(" ").contains("YouTube"))
            assertTrue("the search tab shows files it cannot name: " + scene.model.tracks.value,
                scene.model.tracks.value.isEmpty())
            assertNull("the search tab names a chain to take from", scene.model.playingChainOrNull())
        } finally {
            scene.close()
        }
    }

    /**
     * The sync the person is not looking at.
     *
     * A timed pass, or a Force Sync pressed on the Sync page - the other page in the app - that finishes behind
     * their back used to fill the player page with that chain's folder. That took the list out from under the
     * bar walking it: the shuffle lost the order it had made, its Previous lost the tracks behind it, and the
     * file still playing became a file of a folder the screen had stopped showing, which the bar answered by
     * saying the file was not on the phone at all. The list the sync pulled belongs on that chain's own tab.
     */
    @Test
    fun `a sync that finishes does not move the player off the tab the person is standing on`() {
        val scene = hosted("ytmsd-phone-sync-keeps-tab")
        try {
            val front = scene.connect("Front Room")
            scene.model.addRecordedChain("Kitchen", "5678", scene.host.port)
            assertTrue("the second chain's first sync never finished: " + scene.model.status.value.text,
                await { scene.model.chains.value.first { it.name == "Kitchen" }.lastSynced > 0L })
            val kitchen = scene.model.chains.value.first { it.name == "Kitchen" }
            assertEquals("a chain's first sync moved the player off the tab it was standing on", front.key,
                scene.model.playingChainOrNull()?.key)

            // The person is standing on the Front Room's songs when a pass of the Kitchen's folder finishes.
            scene.model.selectTab(front.key)
            val before = kitchen.lastSynced
            scene.model.forceSync(kitchen)
            assertTrue("the Kitchen's sync never finished: " + scene.model.status.value.text,
                await(30_000) {
                    (scene.model.chains.value.firstOrNull { it.key == kitchen.key }?.lastSynced ?: 0L) > before &&
                        scene.model.syncingKey.value == null
                })
            assertEquals("the sync moved the player off the tab the person is standing on", front.key,
                scene.model.playingChainOrNull()?.key)
            assertEquals("the sync rewrote the list the player is showing: " + scene.model.tracks.value,
                listOf("one.mp3", "two.mp3"), scene.model.tracks.value.map { it.name })

            // And the folder it pulled is not lost - it is published, so the tab the person presses next is
            // that chain's folder as this sync left it.
            val pulled = scene.model.shuffleRowsAcrossTabs()
                .filter { it.chainKey == kitchen.key }.map { it.track.local }
            assertTrue("the sync published no list for the chain it pulled: $pulled",
                pulled.containsAll(listOf("one.mp3", "two.mp3")))
        } finally {
            scene.close()
        }
    }

    /**
     * The file of a chain the player has moved off.
     *
     * The bar keeps the file it is playing when the window goes on to another tab - the person pressed a tab,
     * they did not stop the track - and the bar's Play puts that file on the player again. Asked for it while
     * the player was showing a different chain, the phone used to answer `not on the phone yet`, because it
     * looked in the folder of the tab on the screen and nowhere else. The bytes were on the phone the whole
     * time, in the other chain's folder.
     */
    @Test
    fun `the file of a chain the player has moved off is still the phone's file`() {
        val scene = hosted("ytmsd-phone-file-of-another-tab")
        try {
            val front = scene.connect("Front Room")
            File(scene.model.folderFor(front), "front-only.mp3").writeBytes(ByteArray(1_024))
            scene.model.addRecordedChain("Kitchen", "5678", scene.host.port)
            assertTrue("the second chain's first sync never finished: " + scene.model.status.value.text,
                await { scene.model.chains.value.first { it.name == "Kitchen" }.lastSynced > 0L })
            val kitchen = scene.model.chains.value.first { it.name == "Kitchen" }

            // The window is on the Kitchen's songs now, and the file the bar is standing on is a Front Room one.
            scene.model.selectTab(kitchen.key)
            val held = scene.model.fileFor(Track("front-only.mp3", 1_024L, "", "front-only.mp3"))
            assertEquals("the file of the chain the player moved off was looked for in the wrong folder",
                File(scene.model.folderFor(front), "front-only.mp3"), held)
            assertTrue("and the phone is not holding it: " + held, held.isFile)

            // A file of the tab showing is still found in that tab's own folder, whatever the other folders
            // hold - two PCs' `one.mp3` are two files, and the one on the screen is the one being looked at.
            scene.model.selectTab(front.key)
            assertEquals("the file of the tab showing was looked for somewhere else",
                File(scene.model.folderFor(front), "one.mp3"),
                scene.model.fileFor(Track("one.mp3", 36L, "", "one.mp3")))
        } finally {
            scene.close()
        }
    }

    @Test
    fun `a chain's rows are in the alphabet, whichever order the files arrived in`() {
        val scene = hosted("ytmsd-phone-alphabet")
        try {
            val front = scene.connect("Front Room")
            // A host answers its `GET_INDEX` in its own order, the phone's own folder hands its files over
            // in another, and the files a chain holds that the host no longer names are added behind both.
            // So the list the window paints used to be built out of however many orders it happened to be
            // assembled from: a sync repainting the same tab could reorder it under a person's fingers, and
            // a file whose name begins with "A" could sit at the bottom of the screen for no reason they
            // could see. It is put in the alphabet instead, whoever the rows came from - and the file the
            // host never named is proof of it, because it used to be the last row whatever its name was.
            File(scene.model.folderFor(front), "aardvark.mp3").writeBytes(ByteArray(1_024))
            scene.model.selectTab(front.key)
            assertTrue("the tab has no rows to order: " + scene.model.status.value,
                await { scene.model.tracks.value.size == 3 })
            assertEquals("a chain's rows are not in the alphabet: " + scene.model.tracks.value.map { it.name },
                listOf("aardvark.mp3", "one.mp3", "two.mp3"), scene.model.tracks.value.map { it.name })

            // And the same list again once the tags have been read, which is the second time the rows are
            // built for one tab and the second chance the order has to move.
            scene.model.selectTab(PlayerTabs.SEARCH_KEY)
            scene.model.selectTab(front.key)
            assertEquals("the rows moved when the tab was opened again: " +
                scene.model.tracks.value.map { it.name },
                listOf("aardvark.mp3", "one.mp3", "two.mp3"), scene.model.tracks.value.map { it.name })
        } finally {
            scene.close()
        }
    }

    @Test
    fun `the alphabet the rows are put in is the file's own name, whatever case it is written in`() {
        val rows = listOf("zed.mp3", "Banana.mp3", "apple.mp3", "CHERRY.mp3").map { Track(it, 1L, "", it) }
        assertEquals("case put a capital's file in front of a lower-case one",
            listOf("apple.mp3", "Banana.mp3", "CHERRY.mp3", "zed.mp3"), alphabetical(rows).map { it.name })

        // The name and not the words the file's tags make of it, because the tags arrive a moment after the
        // rows do: a list that re-sorted itself while a folder of a thousand files was being opened is a
        // list whose rows moved out from under a finger that was already resting on one.
        val tagged = listOf(
            Track("b.mp3", 1L, "", "b.mp3", tags = FileTags(artist = "Adele", title = "Always")),
            Track("a.mp3", 1L, "", "a.mp3", tags = FileTags(artist = "Zara", title = "Never")),
        )
        assertEquals("a row was ordered by the tags and not by its file's name",
            listOf("a.mp3", "b.mp3"), alphabetical(tagged).map { it.name })
    }

    @Test
    fun `a YouTube search answers while a chain's sync is running, and does not wait for it to finish`() {
        val scene = hosted("ytmsd-phone-youtube-during-sync")
        try {
            // The YouTube answers a check searches and resolves: no interpreter, no yt-dlp, no network.
            val answers = object : YouTubeExtractor(scene.context) {
                override fun search(query: String): List<YouTubeHit> = listOf(
                    YouTubeHit("id-one", "Hit one", "Chan", 60),
                    YouTubeHit("id-two", "Hit two", "Chan", 90),
                )

                override fun resolve(videoId: String): StreamInfo =
                    StreamInfo("https://example.test/$videoId", mapOf("User-Agent" to "check"), "progressive")
            }
            scene.model.extractorForChecks = answers

            // Stand a job on the sync worker and hold it there, which is what a chain pulling a folder of
            // files is for as far as everything else the app wants to do is concerned.
            val holding = CountDownLatch(1)
            val released = CountDownLatch(1)
            scene.model.syncWorkerForChecks.submit {
                holding.countDown()
                released.await(30, TimeUnit.SECONDS)
            }
            assertTrue("the sync worker was never held", holding.await(5, TimeUnit.SECONDS))
            try {
                scene.model.searchYouTube("i-dle")
                assertTrue("the search tab never filled up while the sync worker was held: " +
                    scene.model.searchRows.value, await(10_000) { scene.model.searchCount.value == 2 })
                assertEquals("the search's rows are not the rows its answer named",
                    listOf("Hit one", "Hit two"),
                    scene.model.searchRows.value.map { it.lineSequence().first() })

                // The same answer for the press on one of those rows: a phone that is pulling its folder is
                // a phone that should still start the video a person just tapped.
                scene.model.playSearchResult(0)
                assertTrue("the stream waited for the held sync worker: " + scene.model.status.value,
                    await(10_000) { scene.model.streamRequest.value != null })
            } finally {
                released.countDown()
            }
        } finally {
            scene.close()
        }
    }

    /** A view-model, a phone, and a host that takes a moment to answer a file, the way a real PC does. */
    private class SlowScene(
        val context: Context,
        val host: SmallCopyHost,
        val model: SyncViewModel,
        val library: File,
        val root: File,
    ) {
        fun close() {
            model.shutdown()
            host.stop()
            root.deleteRecursively()
        }
    }

    /**
     * A host that answers every `PULL_FILE` [delayMs] late, with one file of its own per name.
     *
     * The recorded host answers a file in no time at all, which is a fine thing for a check about names and
     * bytes and a useless thing for a check about the time between one file landing and the next.
     */
    private fun slowlyHosted(tag: String, delayMs: Long, names: List<String>): SlowScene {
        val root = Files.createTempDirectory(tag).toFile()
        val library = File(root, "host library").apply { mkdirs() }
        val made = System.currentTimeMillis()
        names.forEachIndexed { index, name ->
            val file = File(library, name)
            file.writeBytes(ByteArray(1_200 + index) { byte -> (byte % 251).toByte() })
            // The host's list is a list of dates as much as of names, and a fixture whose files all carry the
            // same instant is a fixture whose order this machine picks out of a tie.
            file.setLastModified(made + index * 1_000L)
        }
        val host = SmallCopyHost(library, chainName = "Slow Host", sendDelayMs = delayMs).also { it.start() }
        val context = phone()
        val model = SyncViewModel().apply { init(context) }
        return SlowScene(context, host, model, library, root)
    }

    @Test
    fun `the player's rows fill up as files land, and not when the sync is over`() {
        val names = listOf("one.mp3", "two.mp3", "three.mp3")
        val scene = slowlyHosted("ytmsd-phone-live-rows", 700L, names)
        val seen = java.util.concurrent.CopyOnWriteArrayList<List<String>>()
        try {
            scene.model.addRecordedChain("Front Room", "7301", scene.host.port)
            assertTrue("no card appeared: " + scene.model.status.value,
                await(30_000) { scene.model.chains.value.isNotEmpty() })
            assertTrue("the first sync never finished: " + scene.model.status.value,
                await(30_000) { scene.model.chains.value.first().lastSynced > 0L })
            val chain = scene.model.chains.value.first()
            val folder = scene.model.folderFor(chain)
            assertEquals("the first sync did not file the host's files under the host's names: " +
                scene.model.filesOnPhone().map { it.name }, names.sorted(),
                scene.model.filesOnPhone().map { it.name }.sorted())

            // Take the files back off the phone, so the next sync has files to land, and read the file page
            // while it runs - the way a person watching a sync of a hundred files reads a list filling up.
            names.forEach { File(folder, it).delete() }
            // The rows a person is looking at are the rows the last sync painted, and they carry the bytes
            // the phone was holding when they were painted. Take the files out from under them and repaint,
            // so the list the sync has to fill up starts as the host's list with nothing on the phone.
            scene.model.selectTab(chain.key)
            assertTrue("the rows did not start as a list of files the phone is not holding: " +
                scene.model.tracks.value.map { it.local to it.heldBytes },
                scene.model.tracks.value.all { !it.isOnPhone })
            scene.model.forceSync(chain)
            val until = System.currentTimeMillis() + 25_000
            while (System.currentTimeMillis() < until) {
                val rows = scene.model.tracks.value.map { row ->
                    row.name + if (row.isOnPhone) "=on" else "=off"
                }
                if (seen.lastOrNull() != rows) seen += rows
                if (rows.count { it.endsWith("=on") } == names.size) break
                Thread.sleep(20L)
            }

            val on = seen.map { rows -> rows.count { it.endsWith("=on") } }
            assertTrue("the player never showed the files as files on the phone: " + seen.last(),
                seen.last().count { it.endsWith("=on") } == names.size)
            assertTrue("the player's rows did not fill up file by file: " + on,
                on.containsAll(listOf(0, 1, 2, 3)))
            assertTrue("the player's rows went backwards while the sync ran: " + on, on == on.sorted())
            assertTrue("a row names a file the phone is not holding under the host's own name: " +
                scene.model.tracks.value.map { it.local },
                scene.model.tracks.value.map { it.local }.sorted() == names.sorted())
            val rows = scene.model.tracks.value
            assertTrue("a row says it is on the phone without carrying the bytes it is on the phone as: " +
                rows.map { it.local to it.heldBytes },
                rows.filter { it.isOnPhone }.all { row ->
                    row.heldBytes > 0L && File(folder, row.local).length() == row.heldBytes
                })
            assertTrue("a row says it is not on the phone and carries bytes: " +
                rows.map { it.local to it.heldBytes },
                rows.filter { !it.isOnPhone }.all { it.heldBytes == 0L })
            assertEquals("the chain's folder is not the host's folder, name for name",
                names.sorted(), scene.model.filesForChain(chain).map { it.name }.sorted())
        } finally {
            scene.close()
        }
    }

    @Test
    fun `Cancel Sync stops the chain that is running and the ones queued behind it, and the next sync runs`() {
        val scene = hosted("ytmsd-phone-cancel")
        try {
            // The phone's own timer is put away for the length of this check. Its first pass lands three
            // seconds after the view model starts, which is inside the window this check stands in, and a
            // pass nobody ordered here becomes the chain the phone's one worker thread is busy with - which
            // is exactly what the last line of this check asks about, and an answer the timer and the press
            // both get to give. What is being asked is what a cancel and a Force Sync do.
            scene.model.armAutoSync(0)
            val front = scene.connect("Front Room")
            scene.model.addRecordedChain("Kitchen", "5678", scene.host.port)
            assertTrue("Kitchen's first sync never finished: " + scene.model.status.value,
                await(30_000) { scene.model.chains.value.first { it.name == "Kitchen" }.lastSynced > 0L })
            val kitchen = scene.model.chains.value.first { it.name == "Kitchen" }
            val kitchenSynced = kitchen.lastSynced

            // Two orders on the phone's one worker thread, and the press that stops them both.
            scene.model.forceSync(front)
            scene.model.forceSync(kitchen)
            scene.model.cancelRunningSyncs()

            assertTrue("Cancel left a chain marked as syncing: " + scene.model.status.value,
                await(5_000) { scene.model.syncingKey.value == null })
            assertTrue("the status line does not say what the press did: " + scene.model.status.value.text,
                scene.model.status.value.text.contains("Sync canceled"))
            Thread.sleep(1_500L)
            assertEquals("a cancel let the chain queued behind the running one sync anyway",
                kitchenSynced, scene.model.chains.value.first { it.name == "Kitchen" }.lastSynced)

            // The next sync check - here the next Force Sync - runs. A cancel is a pause's opposite: it
            // stops what is running, and nothing after it.
            scene.model.forceSync(kitchen)
            assertTrue(
                "a Force Sync after a cancel did not run: " + scene.model.status.value +
                    "  syncing=" + scene.model.syncingKey.value + "  queued=" + scene.model.queuedSyncs.value,
                await(30_000) { scene.model.chains.value.first { it.name == "Kitchen" }.lastSynced > kitchenSynced })
        } finally {
            scene.close()
        }
    }

    /**
     * The words that say a chain is waiting its turn, with nothing else about a phone standing in them.
     *
     * A person who has just pressed Force Sync on a second card is reading this sentence to learn whether the
     * press was heard at all, so the sentence is worth holding to on its own.
     */
    @Test
    fun `the queue note names the chains waiting and whose sync they wait for`() {
        assertNull("a phone with nothing waiting says a chain is waiting",
            SyncViewModel.queuedWords("Front Room", emptyList()))
        assertEquals("the note for one waiting chain is not the sentence a person reads: " +
            SyncViewModel.queuedWords("Front Room", listOf("Kitchen")),
            "Kitchen is queued to sync - it starts as soon as Front Room finishes.",
            SyncViewModel.queuedWords("Front Room", listOf("Kitchen")))
        val two = SyncViewModel.queuedWords("Front Room", listOf("Kitchen", "Bedroom"))
        assertTrue("the note for two waiting chains does not name them both: $two",
            two!!.contains("Kitchen and Bedroom"))
        assertTrue("the note for two waiting chains does not say each of them waits: $two",
            two.contains("each starts"))
        val three = SyncViewModel.queuedWords("Front Room", listOf("Kitchen", "Bedroom", "Porch"))
        assertTrue("the note for three waiting chains does not read as a list of names: $three",
            three!!.contains("Kitchen, Bedroom and Porch"))
        assertTrue("the note does not say what the wait ends on: $three", three.contains("finishes"))
        // A chain crossed off in the middle of its sync leaves no name to point at, and the sentence says the
        // wait without inventing a chain that is not on the cards any more.
        val alone = SyncViewModel.queuedWords(null, listOf("Kitchen"))
        assertTrue("the note named a chain that is no longer on the cards: $alone", !alone!!.contains("null"))
        assertTrue("the note with nothing to point at lost the sentence: $alone",
            alone.contains("is queued to sync"))
    }

    /**
     * A chain ordered while another one is pulling.
     *
     * The phone syncs one chain at a time, so this order is not refused - it waits. What is being checked is
     * that the wait is said, that the card which is not pulling does not claim to be, that the press is not
     * taken twice, and that the waiting chain does run when its turn comes. The host is the slow one, because
     * a check about a wait is a check about the time one sync takes.
     */
    @Test
    fun `a chain ordered behind a sync is said to be waiting, and syncs when its turn comes`() {
        val names = listOf("one.mp3", "two.mp3", "three.mp3", "four.mp3")
        val scene = slowlyHosted("ytmsd-phone-queue-note", 900L, names)
        try {
            scene.model.addRecordedChain("Slow Room", "7301", scene.host.port)
            assertTrue("the first chain's sync never finished: " + scene.model.status.value.text,
                await(30_000) { scene.model.chains.value.first { it.name == "Slow Room" }.lastSynced > 0L })
            val slow = scene.model.chains.value.first { it.name == "Slow Room" }
            // Take its files back off the phone, so the order below has a folder to pull and holds the phone's
            // one worker thread long enough for a second order to arrive behind it.
            names.forEach { name -> File(scene.model.folderFor(slow), name).delete() }
            scene.model.forceSync(slow)
            assertTrue("the chain that was ordered never took the phone's worker: " +
                scene.model.status.value.text, await(5_000) { scene.model.syncingKey.value == slow.key })
            assertNull("a phone with one chain pulling has nothing waiting behind it",
                scene.model.queuedSyncWords())

            // The second order, and the note that says it was heard.
            scene.model.addRecordedChain("Wait Room", "7302", scene.host.port)
            assertTrue("a chain ordered behind a sync never went on the note: " +
                scene.model.queuedSyncWords(), await(3_000) { scene.model.queuedSyncs.value.isNotEmpty() })
            val note = scene.model.queuedSyncWords()
            assertTrue("the note does not name the chain that is waiting: $note",
                note.orEmpty().contains("Wait Room"))
            assertTrue("the note does not name the sync it is waiting for: $note",
                note.orEmpty().contains("Slow Room"))
            assertTrue("the note does not say the wait ends when that sync finishes: $note",
                note.orEmpty().contains("finishes"))
            assertEquals("a chain that is only waiting was written as the sync that is running",
                slow.key, scene.model.syncingKey.value)

            // The press a person makes again because they are not sure it took. It is answered, and it does not
            // put the same folder into the phone's queue twice.
            val waiting = scene.model.queuedSyncs.value
            scene.model.forceSync(scene.model.chains.value.first { it.name == "Wait Room" })
            assertEquals("a second press on a waiting chain queued it twice",
                waiting, scene.model.queuedSyncs.value)
            assertTrue("the repeat press was answered with silence: " + scene.model.status.value.text,
                scene.model.status.value.text.contains("Wait Room"))

            // Its turn comes. The note empties, the worker moves to it, and its files land.
            assertTrue("the chain that was waiting never synced: " + scene.model.status.value.text,
                await(40_000) { scene.model.chains.value.first { it.name == "Wait Room" }.lastSynced > 0L })
            assertTrue("the note still names a chain that has had its turn: " + scene.model.queuedSyncWords(),
                scene.model.queuedSyncs.value.isEmpty())
            assertNull("the note outlived the queue", scene.model.queuedSyncWords())
        } finally {
            scene.close()
        }
    }

    /**
     * A chain crossed off the cards while it was waiting its turn.
     *
     * Its turn does not run. A cycle that ran anyway would write the record back off the copy it was ordered
     * with, and put the card the person just crossed off back on the page.
     */
    @Test
    fun `a chain crossed off while it is waiting its turn does not sync, and comes off the note`() {
        val names = listOf("one.mp3", "two.mp3", "three.mp3", "four.mp3")
        val scene = slowlyHosted("ytmsd-phone-deleted-while-waiting", 900L, names)
        try {
            scene.model.addRecordedChain("Slow Room", "7301", scene.host.port)
            assertTrue("the first chain's sync never finished: " + scene.model.status.value.text,
                await(30_000) { scene.model.chains.value.first { it.name == "Slow Room" }.lastSynced > 0L })
            val slow = scene.model.chains.value.first { it.name == "Slow Room" }
            names.forEach { name -> File(scene.model.folderFor(slow), name).delete() }
            scene.model.forceSync(slow)
            assertTrue("the chain that was ordered never took the phone's worker: " +
                scene.model.status.value.text, await(5_000) { scene.model.syncingKey.value == slow.key })

            scene.model.addRecordedChain("Gone Room", "7303", scene.host.port)
            assertTrue("a chain ordered behind a sync never went on the note: " +
                scene.model.queuedSyncWords(), await(3_000) { scene.model.queuedSyncs.value.isNotEmpty() })
            scene.model.deleteChain(scene.model.chains.value.first { it.name == "Gone Room" })
            assertTrue("a crossed-off chain is still on the note: " + scene.model.queuedSyncWords(),
                scene.model.queuedSyncs.value.isEmpty())

            // The chain in front of it finishes, and the worker's next turn was the deleted chain's - which it
            // does not take. The cards are what the person left them.
            assertTrue("the chain in front never finished: " + scene.model.status.value.text,
                await(30_000) { scene.model.syncingKey.value == null })
            Thread.sleep(1_500L)
            assertFalse("a chain that was crossed off came back on the cards",
                scene.model.chains.value.any { it.name == "Gone Room" })
        } finally {
            scene.close()
        }
    }

    /**
     * A person pressing Scan while another chain is pulling files.
     *
     * This is the case that looked like a broken Scan: the search was asked on the same single thread as a
     * sync, so it answered after the pull in front of it was over - minutes later on a big folder, and long
     * after the person had given up on the page and typed the address in by hand. One address and one port are
     * named here rather than searched, for the reason at the top of this file.
     */
    @Test
    fun `a chain found by a search shows up while another chain is still pulling its files`() {
        val names = (1..6).map { index -> "track$index.mp3" }
        val scene = slowlyHosted("ytmsd-phone-scan-while-pulling", 900L, names)
        try {
            scene.model.addRecordedChain("Slow Room", "7301", scene.host.port)
            assertTrue("the first chain's sync never finished: " + scene.model.status.value.text,
                await(30_000) { scene.model.chains.value.first { it.name == "Slow Room" }.lastSynced > 0L })
            val slow = scene.model.chains.value.first { it.name == "Slow Room" }
            names.forEach { name -> File(scene.model.folderFor(slow), name).delete() }
            scene.model.scanTargetsForChecks = listOf("127.0.0.1")
            scene.model.scanPortsForChecks = listOf(scene.host.port)

            // Six files at 900 ms a file: about five seconds of the worker's time, and a search that has to
            // answer inside it.
            scene.model.forceSync(slow)
            assertTrue("the chain that was ordered never took the phone's worker: " +
                scene.model.status.value.text, await(5_000) { scene.model.syncingKey.value == slow.key })
            scene.model.scanForChains("")

            assertTrue("a search asked while a chain was pulling did not answer while the pull ran: " +
                scene.model.status.value.text, await(2_500) { scene.model.found.value.isNotEmpty() })
            assertEquals("the pull had already finished by the time the search answered, so this proves nothing",
                slow.key, scene.model.syncingKey.value)
            assertTrue("the search did not put the answering host on the Add Chain page: " +
                scene.model.found.value.map { card -> card.label },
                scene.model.found.value.any { card ->
                    card.chain.ip == "127.0.0.1" && card.chain.port == scene.host.port
                })
            // The search's own words are not read here. The status line is the one voice the pages share, and
            // the pull in front of it paints that line again with every file it lands, so a check that asks
            // what the line said is a check that depends on which of the two wrote it last.
            // The pull is left running for the checks above; take it down before the phone goes away.
            scene.model.cancelRunningSyncs()
            assertTrue("canceling left the phone marked as syncing: " + scene.model.status.value.text,
                await(5_000) { scene.model.syncingKey.value == null })
        } finally {
            scene.close()
        }
    }

    @Test
    fun `a finished sync writes the shape the folder is in, and a chain switched to 96k keeps none of a full copy`() {
        val scene = hosted("ytmsd-phone-stored-shape")
        try {
            val front = scene.connect()
            assertEquals("a chain that finished a full-copy sync did not write that shape down",
                Protocol.PULL_PROFILE_RAW, scene.model.chains.value.first().storedQuality)

            scene.model.setQuality(front, Protocol.PULL_PROFILE_96K)
            scene.model.dropConnectionForChecks()
            scene.model.forceSync(front)
            assertTrue("the sync of the 96k chain never finished: " + scene.model.status.value.text,
                await(12_000) { scene.model.status.value.text.contains("full copies") })

            val after = scene.model.chains.value.first { it.key == front.key }
            assertEquals(Protocol.PULL_PROFILE_96K, after.quality)
            // A sync that stopped because its host cannot make the shape it asked for is not a sync that
            // finished, so it does not write that shape down. The record goes on naming the shape the folder
            // is really holding, which is what tells the next cycle - and the person reading the card - that
            // this chain has work waiting for it. A record that wrote "96k copies" over a folder of full
            // copies was a record that said the chain was fine, and the chain was not.
            assertEquals("a chain whose host cannot make its shape wrote down a shape it is not holding",
                Protocol.PULL_PROFILE_RAW, after.storedQuality)
            assertEquals("a sync that stopped for the shape still marked the chain synced",
                front.lastSynced, after.lastSynced)
            val kept = scene.model.filesOnPhone().map { it.name }
            assertTrue("the 96k chain kept the full copy its PC answered it with: " + kept,
                kept.none { it == "one.mp3" })
            // A sync that stopped for its shape brought nothing, so it removes nothing - the phone's own
            // guard, the one that says a sync that failed to bring a file the host offers deletes nothing.
            // The file this host stopped offering stays where the person can still play it until a sync that
            // works comes along; the full copy the host did answer with is the one file that does not stay,
            // because that is the shape this chain asked to stop holding.
            assertTrue("a sync that stopped for its shape deleted a file it never replaced: " + kept,
                kept.contains("two.mp3"))
        } finally {
            scene.close()
        }
    }

    @Test
    fun `stop-after on always outlives the session, and the square turned off stays off`() {
        val scene = hosted("stop-after-persist")
        try {
            assertFalse("a phone that never asked starts on the square's \"always\"",
                scene.model.stopAfterAlways.value)
            scene.model.setStopAfterAlways(true)
            assertTrue("the square put on \"always\" did not stand", scene.model.stopAfterAlways.value)
            // A phone restarted on the same preferences comes back on "always" - the one square state that
            // outlives a session.
            val back = SyncViewModel()
            back.init(scene.context)
            try {
                assertTrue("a phone restarted on \"always\" came back off", back.stopAfterAlways.value)
                back.setStopAfterAlways(false)
            } finally {
                back.shutdown()
            }
            // A press that moved the square off "always" writes it off, so the phone does not come back
            // stopping tracks the person stopped asking it to stop on.
            val after = SyncViewModel()
            after.init(scene.context)
            try {
                assertFalse("a phone turned off \"always\" came back on it", after.stopAfterAlways.value)
            } finally {
                after.shutdown()
            }
        } finally {
            scene.close()
        }
    }

    @Test
    fun `the tabs are ordered by recency with the search tab second, and a pinned tab overrides recency`() {
        val scene = hosted("tab-recency")
        try {
            scene.connect("Front Room")
            scene.model.addRecordedChain("Kitchen", "9999", scene.host.port)
            assertTrue("the second chain never appeared: " + scene.model.status.value.text,
                await { scene.model.chains.value.size >= 2 })
            val front = scene.model.chains.value.first { it.name == "Front Room" }.key
            val kitchen = scene.model.chains.value.first { it.name == "Kitchen" }.key

            // Playing from a chain puts its tab first, with the YouTube search tab pinned at the second place.
            scene.model.markChainPlayed(front)
            assertEquals("the chain just played is not first, with the search tab second",
                listOf(front, PlayerTabs.SEARCH_KEY, kitchen),
                scene.model.tabs.value.map { it.key })

            // Recency and pins outlive the session, and a long-press pin comes ahead of recency.
            val back = SyncViewModel()
            back.init(scene.context)
            try {
                assertEquals("the recency did not outlive the session",
                    listOf(front, PlayerTabs.SEARCH_KEY, kitchen),
                    back.tabs.value.map { it.key })

                back.togglePinned(kitchen)
                assertEquals("the pinned tab did not come first, with the search tab second",
                    listOf(kitchen, PlayerTabs.SEARCH_KEY, front),
                    back.tabs.value.map { it.key })
            } finally {
                back.shutdown()
            }
        } finally {
            scene.close()
        }
    }
    /**
     * A slow host, a chain on it, and that chain's first sync already finished.
     *
     * [SmallCopyHost.dropAfterFiles] and [SmallCopyHost.refuses] are what the two checks that use this make of
     * the host: a folder whose answers stop partway, and a folder with one refusal inside it. Those are the
     * two shapes a sync of a library fails in, and they want opposite answers from the phone.
     */
    private fun slowlyHostedChain(tag: String, names: List<String>): SlowScene {
        val scene = slowlyHosted(tag, 0L, names)
        scene.model.addRecordedChain("Front Room", "7301", scene.host.port)
        assertTrue("the chain's first sync never finished: " + scene.model.status.value.text,
            await(30_000) { (scene.model.chains.value.firstOrNull()?.lastSynced ?: 0L) > 0L })
        // The phone's own timer is turned off before either check counts what a press ordered: the interval
        // arms a pass a few seconds after the window paints, and a pass that lands in the middle of a check
        // is a third sync nobody pressed.
        scene.model.setInterval(0)
        return scene
    }

    @Test
    fun `a chain whose host stopped answering halfway down a folder is asked again, and its files land`() {
        val names = listOf("one.mp3", "two.mp3", "three.mp3")
        val scene = slowlyHostedChain("ytmsd-phone-wire-retry", names)
        try {
            val chain = scene.model.chains.value.first()
            names.forEach { name -> File(scene.model.folderFor(chain), name).delete() }
            // The host answers the first file of the next folder and then stops answering. A phone that reads
            // that as its host refusing files says a file did not arrive and leaves two on the PC that nobody
            // refused; a phone that reads it as the wire asks once more, and the ledger means the second ask
            // is two files and not three.
            scene.host.dropAfterFiles = 1
            val orderedBefore = scene.model.syncOrdersForChecks().count { it == chain.key }
            scene.model.forceSync(chain)

            // The status line is not read here on purpose: the sync's words are written again the moment the
            // second attempt starts, so a check that hoped to catch the first attempt's sentence is a check
            // that depends on which of the two voices wrote the line last.
            assertTrue("a sync whose connection stopped in the middle of a folder was never asked a second " +
                    "time: " + scene.model.status.value.text,
                await(30_000) {
                    scene.model.syncOrdersForChecks().count { it == chain.key } >= orderedBefore + 2
                })
            assertTrue("the second ask did not bring the files the dropped connection left off: " +
                    scene.model.filesForChain(chain).map { it.name },
                await(30_000) { scene.model.filesForChain(chain).map { it.name }.sorted() == names.sorted() })
        } finally {
            scene.close()
        }
    }

    @Test
    fun `a chain whose host refused one of its files is not asked again`() {
        val names = listOf("one.mp3", "two.mp3", "three.mp3")
        val scene = slowlyHostedChain("ytmsd-phone-refused-once", names)
        try {
            val chain = scene.model.chains.value.first()
            names.forEach { name -> File(scene.model.folderFor(chain), name).delete() }
            // The other shape of a folder that does not finish: the host answered every ask, and one of its
            // answers was no. A second ask asks the same no two seconds later and then says the same sentence
            // as though it had found something new, so the phone does not ask.
            scene.host.refuses += "two.mp3"
            val orderedBefore = scene.model.syncOrdersForChecks().count { it == chain.key }
            scene.model.forceSync(chain)

            assertTrue("the sync whose file was refused never finished: " + scene.model.status.value.text,
                await(30_000) { scene.model.status.value.text.contains("did not arrive") })
            // Longer than the pause a retry waits through, which is the point of waiting it: a phone that had
            // read this refusal as a dropped connection would have ordered the chain again by now, and the
            // count below would say two.
            Thread.sleep(3_000L)
            assertEquals("a host that refused one file was asked for the folder a second time",
                orderedBefore + 1, scene.model.syncOrdersForChecks().count { it == chain.key })
            assertTrue("the files the host did send did not land behind the one it refused: " +
                    scene.model.filesForChain(chain).map { it.name },
                scene.model.filesForChain(chain).map { it.name }.containsAll(listOf("one.mp3", "three.mp3")))
        } finally {
            scene.close()
        }
    }

    @Test
    fun `Sync All puts every chain on the phone in line, the paused chain with the rest`() {
        val scene = hosted("ytmsd-phone-sync-all")
        try {
            scene.connect("Front Room")
            // The phone's own timer is off, and both cards' first syncs are finished, before the press below
            // is pressed: a chain already working through its folder is left out of this press by design, and
            // that design is a different check's business.
            scene.model.setInterval(0)
            scene.model.addRecordedChain("Kitchen", "5678", scene.host.port)
            assertTrue("the second chain never appeared: " + scene.model.status.value.text,
                await(30_000) { scene.model.chains.value.size >= 2 })
            assertTrue("a card's own first sync never finished: " + scene.model.status.value.text,
                await(30_000) { scene.model.syncingKey.value == null })
            Thread.sleep(1_500L)
            val kitchen = scene.model.chains.value.first { it.name == "Kitchen" }
            scene.model.pauseSync(kitchen, -1)
            val kitchenOrders = scene.model.syncOrdersForChecks().count { it == kitchen.key }

            // The press is an order, so it reads no gate: the same rule a card's own Force Sync runs by, and
            // the reason a person who paused a chain that morning and then presses the header's Sync gets the
            // folders they just asked for. The pause is stepped over and not lifted - the press that lifts a
            // pause is the card's Resume.
            assertEquals("the press did not order both cards on the phone", 2, scene.model.forceSyncAllChains())
            // That the paused chain was ordered is what "stepped over the pause" means, and it is read here
            // rather than off the card's last-synced line: the host every check here stands in front of
            // answers one chain's exchange, so the second chain of the pair has nothing left to be answered
            // with, and a failure it cannot be blamed for would hide the fact this check is about.
            assertTrue("a paused chain was never ordered when a person pressed Sync All: " +
                    scene.model.status.value.text,
                await(30_000) {
                    scene.model.syncOrdersForChecks().count { it == kitchen.key } > kitchenOrders
                })
            assertTrue("Sync All lifted a pause it was only meant to step over",
                scene.model.chains.value.first { it.name == "Kitchen" }
                    .isPausedAt(System.currentTimeMillis()))
            // The count is the sentence, because the question a person asks after this press is whether all of
            // them went.
            assertEquals("the words for a press that ordered both cards",
                "2 chains are syncing now, one after the other.",
                SyncViewModel.allChainsSyncWords(2, 0))
        } finally {
            scene.close()
        }
    }

    @Test
    fun `Sync All leaves the chain that is already pulling its files out of the press`() {
        val names = (1..6).map { index -> "track$index.mp3" }
        val scene = slowlyHosted("ytmsd-phone-sync-all-running", 900L, names)
        try {
            scene.model.addRecordedChain("Front Room", "7301", scene.host.port)
            assertTrue("no card appeared: " + scene.model.status.value.text,
                await(30_000) { scene.model.chains.value.isNotEmpty() })
            val chain = scene.model.chains.value.first()
            scene.model.forceSync(chain)
            assertTrue("the chain that was ordered never took the phone's worker: " +
                scene.model.status.value.text,
                await(30_000) { scene.model.syncingKey.value == chain.key })

            // The second press, which is the press a person makes because the first one might not have worked.
            // The chain is pulling; ordering it twice is two copies of the same folder coming over one radio,
            // so there is nothing for this press to order - and it says so instead of going quiet.
            assertEquals("a press ordered the chain that is already pulling its files",
                0, scene.model.forceSyncAllChains())
            // The chain in front keeps pulling: a press that found nothing to order does not disturb it.
            assertTrue("the sync that was running stopped because of a second press: " +
                scene.model.status.value.text,
                await(30_000) { scene.model.filesForChain(chain).map { it.name }.sorted() == names.sorted() })
            // The line a press leaves behind is painted over by the sync in front of it every file it lands, so
            // what a press that found nothing to order says is read from the rule that writes it.
            assertEquals("the words for a press that found every chain already going",
                "No chain was free to start.  1 chain was already running or queued.",
                SyncViewModel.allChainsSyncWords(0, 1))
            scene.model.cancelRunningSyncs()
            assertTrue("canceling left the phone marked as syncing: " + scene.model.status.value.text,
                await(5_000) { scene.model.syncingKey.value == null })
        } finally {
            scene.close()
        }
    }

    @Test
    fun `an auto sync pass the phone slept through is made the moment the app comes back on screen`() {
        val scene = hosted("ytmsd-phone-late-pass")
        try {
            val front = scene.connect("Front Room")
            val synced = scene.model.chains.value.first { it.key == front.key }.lastSynced
            scene.model.setInterval(60)
            // Whatever the pass the re-armed interval was allowed to make has finished before this check asks
            // about a pass two hours on, so the answer is the interval's and not a sync already in front of it.
            Thread.sleep(4_000L)
            assertTrue("a pass the interval armed never finished: " + scene.model.status.value.text,
                await(30_000) { scene.model.syncingKey.value == null })

            // The pass this phone's timer was going to run at noon, on a phone that went into a pocket at
            // eleven. Nothing ran at noon, because Android does not promise a backgrounded app its threads;
            // this is the part that is in the app's own hands, and two hours on the interval is overdue.
            val twoHoursOn = System.currentTimeMillis() + 2L * 60L * 60L * 1_000L
            assertTrue("a pass two hours late on an hour's interval was not run: " +
                scene.model.status.value.text, scene.model.autoSyncPassIfOverdue(twoHoursOn))
            assertTrue("the late pass did not reach the chain: " + scene.model.status.value.text,
                await(30_000) {
                    scene.model.chains.value.first { it.key == front.key }.lastSynced > synced
                })
            assertTrue("a late pass was counted as made before it finished, so the next one is not overdue: " +
                scene.model.status.value.text, await(30_000) { scene.model.syncingKey.value == null })

            // The pass that was late has now been made, so the same question 59 minutes later - inside the
            // interval - is answered no. This is what keeps a person lifting the phone six times from putting
            // six passes on the radio.
            assertFalse("a pass inside the interval after a late pass was run again",
                scene.model.autoSyncPassIfOverdue(twoHoursOn + 59L * 60L * 1_000L))
            // An hour after the pass that was made, the next one is due again.
            assertTrue("an interval after a made pass was not overdue: " + scene.model.status.value.text,
                scene.model.autoSyncPassIfOverdue(twoHoursOn + 61L * 60L * 1_000L))

            // An interval of nothing is a person's decision to be the one who wakes the radio.
            scene.model.setInterval(0)
            assertFalse("a phone with no interval ran a pass",
                scene.model.autoSyncPassIfOverdue(twoHoursOn + 24L * 60L * 60L * 1_000L))
        } finally {
            scene.close()
        }
    }

    @Test
    fun `a sync holds the phone awake while it is pulling its files, and lets go when it is over`() {
        val names = listOf("one.mp3", "two.mp3")
        val scene = slowlyHosted("ytmsd-phone-keep-awake", 1_500L, names)
        try {
            scene.model.addRecordedChain("Front Room", "7301", scene.host.port)
            assertTrue("the chain's first sync never finished: " + scene.model.status.value.text,
                await(30_000) { scene.model.chains.value.first().lastSynced > 0L })
            // The first sync is over, and with it the phone's reason to stay awake. A wake lock the phone
            // forgot to put back is a phone that runs its battery down for a sync that finished an hour ago.
            assertTrue("the phone was still holding itself awake after its sync finished: " +
                scene.model.status.value.text, await(5_000) { !scene.model.keepingAwakeForChecks() })

            val chain = scene.model.chains.value.first()
            names.forEach { name -> File(scene.model.folderFor(chain), name).delete() }
            scene.model.forceSync(chain)
            // Two files a second and a half apiece is the window this check reads. The phone is asking its host
            // for files, and a phone doing that is a phone that cannot be allowed to put its radio to sleep -
            // which is the whole failure a person with the phone in a pocket experiences as "the sync stopped
            // and nobody told me until tonight".
            assertTrue("a sync that was pulling files did not hold the phone awake: " +
                scene.model.status.value.text,
                await(5_000) { scene.model.keepingAwakeForChecks() })
            assertTrue("the sync that held the phone awake never finished: " + scene.model.status.value.text,
                await(30_000) { scene.model.filesForChain(chain).map { it.name }.sorted() == names.sorted() })
            assertTrue("the phone was still holding itself awake once its sync was over: " +
                scene.model.status.value.text, await(5_000) { !scene.model.keepingAwakeForChecks() })
        } finally {
            scene.close()
        }
    }
}


