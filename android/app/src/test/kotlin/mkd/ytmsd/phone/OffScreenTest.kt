// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone, checks).
//
// What the phone stops doing for a host the moment a person stops looking at the app: the pings that
// kept a connection warm, and the interval's pass that would have woken the radio for a folder nobody
// is watching arrive.
package mkd.ytmsd.phone

import android.content.Context
import dev.ytmsd.protocol.Protocol
import dev.ytmsd.protocol.testing.FixtureLibrary
import dev.ytmsd.protocol.testing.PhoneSession
import dev.ytmsd.protocol.testing.ScriptedHost
import java.io.File
import java.nio.file.Files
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
class OffScreenTest {

    /** A scripted host on its own port, and a view-model that has just started on this phone. */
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

    private fun hosted(tag: String): Scene {
        val session = PhoneSession.load()
        val root = Files.createTempDirectory(tag).toFile()
        val library = FixtureLibrary.writeInto(File(root, "host library"))
        val host = ScriptedHost(session, library).also { it.start() }
        val model = SyncViewModel()
        model.init(phone())
        // The frames the recording has name the address the recording was made from.
        model.nameClientIpForChecks(session.clientIp)
        return Scene(phone(), session, host, model, root)
    }

    /** A host that answers every file late, and a view-model on a phone that has just started. */
    private class SlowScene(
        val host: SmallCopyHost,
        val model: SyncViewModel,
        val root: File,
    ) {
        fun close() {
            model.shutdown()
            host.stop()
            root.deleteRecursively()
        }
    }

    private fun slowlyHosted(tag: String, delayMs: Long, names: List<String>): SlowScene {
        val root = Files.createTempDirectory(tag).toFile()
        val library = File(root, "host library").apply { mkdirs() }
        val made = System.currentTimeMillis()
        names.forEachIndexed { index, name ->
            val file = File(library, name)
            file.writeBytes(ByteArray(1_200 + index) { byte -> (byte % 251).toByte() })
            file.setLastModified(made + index * 1_000L)
        }
        val host = SmallCopyHost(library, chainName = "Slow Host", sendDelayMs = delayMs).also { it.start() }
        return SlowScene(host, SyncViewModel().apply { init(phone()) }, root)
    }

    /** This phone. */
    private fun phone(): Context =
        Robolectric.buildActivity(MainActivity::class.java).setup().get()

    /** Stand one chain on the phone the way the Connect press stands one, and hand back its card. */
    private fun Scene.connect(name: String = "Front Room"): PhoneChain {
        model.addChain(name, "127.0.0.1", session.chain, host.port, Protocol.PULL_PROFILE_RAW)
        assertTrue("no card appeared: " + model.status.value, await { model.chains.value.isNotEmpty() })
        assertTrue("the first sync never finished: " + model.status.value,
            await { model.chains.value.first().lastSynced > 0L })
        return model.chains.value.first()
    }

    /** Wait for a view-model to say what it is going to say - it works on a thread of its own. */
    private fun await(millis: Long = 30_000, condition: () -> Boolean): Boolean {
        val until = System.currentTimeMillis() + millis
        while (System.currentTimeMillis() < until) {
            if (condition()) return true
            Thread.sleep(100)
        }
        return condition()
    }

    @Test
    fun `a phone that leaves the screen hangs up on the host it was keeping warm`() {
        val scene = hosted("ytmsd-phone-offscreen-hangup")
        try {
            val chain = scene.connect("Front Room")
            val phone = scene.model.syncForChecks()
            assertNotNull("the listed chain left this phone with no connection to hang up", phone)
            assertTrue("a listed chain left the phone with no warm connection to save: " +
                scene.model.status.value, phone!!.keepingWarm())

            // The phone goes into a pocket. Everything it was holding open for the sake of a fast next
            // press goes with it, because the next press may be eight hours away.
            scene.model.appLeftTheScreen()
            assertNull("the phone kept its host open after its last window left the screen",
                scene.model.chainOpenForChecks())
            assertTrue("the phone went on pinging a host nobody is asking anything of",
                !phone.keepingWarm())

            // Coming back is not a cost: the next thing asked of the host opens the connection again,
            // and a Force Sync is that thing here.
            scene.model.appCameOnScreen()
            val syncedBefore = scene.model.chains.value.first { it.key == chain.key }.lastSynced
            scene.model.forceSync(chain)
            assertTrue("a chain could not be opened again after the phone came back on screen: " +
                    scene.model.status.value,
                await { scene.model.chains.value.first { it.key == chain.key }.lastSynced > syncedBefore })
            assertTrue("the phone came back and left its host un-warmed", phone.keepingWarm())
        } finally {
            scene.close()
        }
    }

    @Test
    fun `a sync that is mid-file keeps its socket and its files when the app leaves the screen`() {
        val names = listOf("one.mp3", "two.mp3", "three.mp3", "four.mp3")
        val scene = slowlyHosted("ytmsd-phone-offscreen-keeps-pull", 900L, names)
        try {
            scene.model.addChain("Front Room", "127.0.0.1", "7301", scene.host.port,
                Protocol.PULL_PROFILE_RAW)
            // Not merely that a sync was ordered: a file has landed, so the phone is standing on its
            // socket with three more to go. The flag flips before the worker has opened anything, and a
            // check that reads a connection then is a check of nothing.
            assertTrue("the chain that was made never had a file arrive: " +
                scene.model.status.value,
                await { scene.model.syncingKey.value != null && scene.model.filesOnPhone().isNotEmpty() })
            assertNotNull("a pulling phone has no connection to keep", scene.model.syncForChecks())

            // The screen goes off in the middle of the library. Stopping the pull is not what was asked
            // for, and a socket closed here is the one way a sync stops (see cancelRunningSyncs).
            scene.model.appLeftTheScreen()
            assertNotNull("leaving the screen hung up on a host that was mid-file",
                scene.model.chainOpenForChecks())
            assertTrue("a sync lost its wake lock because the screen went off: " +
                scene.model.status.value, scene.model.keepingAwakeForChecks())

            assertTrue("the sync that was running did not finish coming: " + scene.model.status.value,
                await { scene.model.filesOnPhone().map { it.name }.sorted() == names.sorted() })
        } finally {
            scene.close()
        }
    }

    @Test
    fun `the interval's pass stays off the radio until a window comes back on screen`() {
        val scene = hosted("ytmsd-phone-offscreen-pass")
        try {
            scene.connect("Front Room")
            scene.model.setInterval(60)
            // Whatever the pass the re-armed interval allowed itself has finished before this check asks
            // about a pass two hours on, so the answer is the interval's and not a sync in front of it.
            Thread.sleep(6_000L)
            assertTrue("a pass the interval armed never finished: " + scene.model.status.value,
                await { scene.model.syncingKey.value == null })
            val ordered = scene.model.syncOrdersForChecks().size

            // The pass the timer was going to run at noon, on a phone that went into a pocket at eleven:
            // the process is alive, the timer is beating, and nothing goes over the radio.
            val later = System.currentTimeMillis() + 2L * 60L * 60L * 1_000L
            scene.model.appLeftTheScreen()
            scene.model.autoSyncPass(later)
            assertTrue("a pass with no window on screen ordered a chain: " + scene.model.status.value,
                await(2_000) { scene.model.syncOrdersForChecks().size == ordered })
            assertTrue("a phone in a pocket kept a host warm",
                scene.model.chainOpenForChecks() == null)

            // The window comes back: the pass that was missed is still overdue, so it is made now, in
            // front of the person who can see it.
            scene.model.appCameOnScreen()
            assertTrue("a pass missed off screen was not overdue when the window came back: " +
                scene.model.status.value, scene.model.autoSyncPassIfOverdue(later))
            assertTrue("the pass this phone's absence missed never reached the chain: " +
                    scene.model.status.value,
                await { scene.model.syncOrdersForChecks().size > ordered })
        } finally {
            scene.close()
        }
    }
}
