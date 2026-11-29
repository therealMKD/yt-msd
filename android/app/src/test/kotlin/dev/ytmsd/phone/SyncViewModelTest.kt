// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
//
// The window's logic, away from the window. These are Robolectric checks - they run on this machine, with
// the real Android framework classes, and they drive the same view-model the phone drives. The host is a
// ScriptedHost on a local port that answers out of the recorded Python session, so adding a chain, syncing
// it, taking a file, pausing a chain and changing the interval all happen with no phone, no emulator and no
// PC hosting a chain. No check drives the view-model's Scan: that call walks the machine it runs on, and a
// check that walked this machine's subnet would be a check that depends on what is plugged into it. The scan
// itself is checked below on a target list that names one address.
package dev.ytmsd.phone

import android.content.Context
import dev.ytmsd.protocol.Protocol
import dev.ytmsd.protocol.testing.FixtureLibrary
import dev.ytmsd.protocol.testing.PhoneSession
import dev.ytmsd.protocol.testing.ScriptedHost
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
        model.addChain(name, "127.0.0.1", session.chain, host.port)
        assertTrue("no card appeared: " + model.status.value, await { model.chains.value.isNotEmpty() })
        // The sync that press runs has to have finished before the card is read, because the card is what a
        // sync writes: the host's own name for the chain, and the time the sync finished.
        assertTrue("the first sync never finished: " + model.status.value,
            await { model.chains.value.first().lastSynced > 0L })
        return model.chains.value.first()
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
            assertTrue("the card does not say what is in the folder: " + rows,
                rows.contains("2 file(s) on the phone"))
            assertTrue("the card does not say when it last finished: " + rows,
                rows.any { it.startsWith("Last Synced: ") && !it.endsWith("never") })
            assertTrue("the card does not say the protocol: " + rows,
                rows.last().contains("1"))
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
                folder.isDirectory && folder.listFiles().size == 2)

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
    fun `a take files what arrived under the name the host gave it, not the shape the phone asked for`() {
        val scene = hosted("ytmsd-phone-take-shape")
        try {
            val chain = scene.connect()
            val folder = scene.model.folderFor(chain)
            assertTrue("the sync did not fill the chain's folder: " + folder.name,
                folder.isDirectory && folder.listFiles().size == 2)

            // The phone asks for 128k. The host in this recording answers with its own file and its own
            // name - which is what a host with no ffmpeg does, and what every host built before the small
            // copies does, in the house, today. The bytes that arrive are the full copy; the phone must
            // file them under the name the host named, because the name is how the phone knows next time
            // what it is holding. A phone that filed them under the small copy's name would go on asking
            // for the small copy it already had, syncing the same file forever, with the phone's storage
            // full of the files it was trying to stop having.
            scene.model.setQualityAll("128k")
            assertTrue(File(folder, "one.mp3").delete())
            val row = scene.model.tracks.value.first { it.local == "one-128k-phone.mp3" }
            var landed: File? = null
            scene.model.take(row) { _, _, file -> landed = file }
            assertTrue("the take never answered: " + scene.model.status.value, await { landed != null })
            assertTrue("the take left no file behind: " + scene.model.status.value,
                await(millis = 60000) { landed!!.isFile })
            assertEquals("the file is filed under the shape the phone asked for and not the name the host answered with",
                "one.mp3", landed!!.name)
            assertFalse("the phone wrote a file it never received",
                File(folder, "one-128k-phone.mp3").isFile)
            assertEquals(FixtureLibrary.bodies.getValue("one.mp3"), landed!!.readText(Charsets.UTF_8))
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
            // pick at. The protocol's answer is a PING every 10 seconds, so the phone is left parked here
            // exactly as it is parked in front of a person, and both ends have to be able to say the pings
            // went.
            assertTrue(
                "the phone sent no PING while it sat showing a list: " + scene.model.warmPings(),
                await(millis = 25000) { scene.model.warmPings() > 0 },
            )
            assertTrue(
                "the phone sent pings the host did not answer: " + scene.host.pingsAnswered.get(),
                scene.host.pingsAnswered.get() > 0,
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
                await(millis = 90000) { scene.model.status.value != taking })
            assertTrue("the first take did not say what a person can act on: " + note,
                note.contains("Check that the PC is hosting", ignoreCase = true))
            assertTrue("the first take left a file behind: " + note, !File(folder, "two.mp3").exists())

            // The press a person makes when the first one "did not work". This is where a phone used to say
            // "Taking ..." and mean it forever, because the ask threw and nothing was listening for it.
            var again = ""
            scene.model.take(track) { _, words, _ -> again = words }
            assertTrue("the second take sat on the window saying Taking forever: " + scene.model.status.value,
                await(millis = 90000) { scene.model.status.value != taking })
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
                await(millis = 90000) { scene.model.status.value != taking })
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
                scene.model.status.value.startsWith("Skipped Front Room - Paused forever"))
            assertTrue("the card does not say the chain is paused: " + scene.model.cardRows(paused),
                scene.model.cardRows(paused).contains("Paused forever"))

            // A press is an order. Force Sync checks no gate at all, the desktop's card's press included.
            scene.model.forceSync(chain)
            assertTrue("Force Sync did not run through the pause: " + scene.model.status.value,
                await(millis = 25000) { scene.model.status.value.contains("Syncing Front Room") })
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
                run { scene.model.autoSyncPass(); scene.model.status.value.contains("Skipped Front Room - Wi-Fi: Kitchen") })
            assertTrue("the skip did not say what a person can act on: " + scene.model.status.value,
                scene.model.status.value.contains("cannot read this network's name") ||
                    scene.model.status.value.contains("the phone is on"))
            assertTrue("the card does not say the binding: " + scene.model.cardRows(bound),
                scene.model.cardRows(bound).contains("Wi-Fi: Kitchen"))

            // Clearing the binding puts the chain back on any network, and names a press as unaffected.
            scene.model.bindWifi(chain, "")
            val free = scene.model.chains.value.first { it.key == chain.key }
            assertEquals("", free.wifiSsid)
            assertTrue("clearing the binding was not said: " + scene.model.status.value,
                scene.model.status.value.contains("syncs on any network", ignoreCase = true))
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
                scene.model.status.value.contains("Auto sync is on - every 15 minute(s)"))

            // Zero is the setting the desktop's spin box does not have and a phone needs.
            scene.model.setInterval(0)
            assertEquals(0, scene.model.intervalMinutes.value)
            assertTrue("zero is not only when pressed: " + scene.model.status.value,
                scene.model.status.value.contains("Auto sync is off - only when pressed"))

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
    fun `crossing a chain off leaves its files on the phone`() {
        val scene = hosted("ytmsd-phone-delete")
        try {
            val chain = scene.connect()
            val folder = scene.model.folderFor(chain)
            assertEquals(2, folder.listFiles().size)

            scene.model.deleteChain(chain)
            assertTrue("the chain is still on the cards: " + scene.model.chains.value,
                scene.model.chains.value.isEmpty())
            assertTrue("crossing a chain off took its files with it", folder.listFiles().size == 2)
            assertTrue("the phone did not say the files stay: " + scene.model.status.value,
                scene.model.status.value.contains("files stay on the phone"))
            assertTrue("the player kept a list for a chain that is gone", scene.model.tracks.value.isEmpty())
            assertTrue("the player is still showing a chain that is gone", scene.model.playingChainOrNull() == null)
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

            scene.model.setQualityAll("128k")
            val rows = scene.model.tracks.value.map { it.local }
            assertEquals("the rows still name the full copies",
                listOf("one-128k-phone.mp3", "two-128k-phone.mp3"), rows)
            assertTrue("the shape was not said: " + scene.model.status.value,
                scene.model.status.value.contains("128k copies"))
            val row = scene.model.tracks.value.first()
            assertEquals("one-128k-phone.mp3", scene.model.fileFor(row).name)
            assertFalse("a small copy arrived with no sync running", scene.model.fileFor(row).exists())
            assertTrue("the full copy already on the phone was thrown away", File(folder, "one.mp3").isFile)
            val card = scene.model.chains.value.first()
            assertEquals("128k copies", ChainSync.qualityWords(card.quality))
            assertEquals("the card does not say the shape the way the desktop's card does",
                "128k copies + Mirror", scene.model.cardRows(card)[3])

            // A shape no host has a bitrate for is the full copy, which is what a host always has, and the
            // rows go back to the host's own names with it.
            scene.model.setQualityAll("no such shape")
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
            scene.model.setQualityAll("128k")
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
    fun `the shape a phone keeps does not move the cards into a different order`() {
        val scene = hosted("ytmsd-phone-quality-order")
        try {
            scene.connect()
            // Three chains on the cards, in the order the store keeps them: the newest written is the
            // first card, which is the order the person put them in.
            val store = ChainStore(scene.context)
            store.save(PhoneChain(ip = "127.0.0.1", port = scene.host.port, code = "1234", name = "Back Room"))
            store.save(PhoneChain(ip = "127.0.0.1", port = scene.host.port, code = "5678", name = "Kitchen"))

            // The Settings page writes the shape onto every chain, and `ChainStore.save` moves the chain it
            // writes to the head of the list: a pass in card order moved each chain to the front as it went,
            // and pressing 128k reordered a person's chain list under their hands.
            scene.model.setQualityAll("128k")
            assertEquals("the shape change moved the cards",
                listOf("Kitchen", "Back Room", "Front Room"), scene.model.chains.value.map { it.name })
            assertTrue("the shape change left a card at the old shape",
                scene.model.chains.value.all { it.quality == Protocol.PULL_PROFILE_128K })
        } finally {
            scene.close()
        }
    }
}

