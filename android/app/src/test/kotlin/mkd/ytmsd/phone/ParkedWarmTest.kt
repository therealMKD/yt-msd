// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone, checks).
//
// A parked warmer, inside the Robolectric sandbox. The plain-JVM `KeepaliveTest` proves the warmer pings
// on a real machine; this check asks the same question where the phone app's checks live: with the paused
// looper, the sandbox classloader, and the activity on the main thread. The interval is run at 1.2 s and
// the park is waited on the main thread, the way the parked phone is waited on - nobody touches the socket.
package mkd.ytmsd.phone

import dev.ytmsd.protocol.FrameRead
import dev.ytmsd.protocol.Protocol
import dev.ytmsd.protocol.WireClient
import dev.ytmsd.protocol.testing.FixtureLibrary
import dev.ytmsd.protocol.testing.PhoneSession
import dev.ytmsd.protocol.testing.ScriptedHost
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ParkedWarmTest {

    @Test
    fun `a warmer parked in the sandbox pings within one short interval`() {
        val session = PhoneSession.load()
        val root = Files.createTempDirectory("ytmsd-parked-warm").toFile()
        val library = FixtureLibrary.writeInto(File(root, "host library"))
        val host = ScriptedHost(session, library).also { it.start() }
        val phone = WireClient("127.0.0.1", host.port, session.chain, clientIp = session.clientIp)
        try {
            phone.connect()
            phone.authenticate()
            val (files, problem) = phone.index()
            assertTrue(problem, problem.isEmpty())
            files.forEach { row ->
                val name = FrameRead.text(row, "name")
                phone.pull(name, File(root, name))
            }
            phone.pull("one.mp3", File(root, "one - again.mp3"))
            phone.fetchConfig()

            phone.startWarm(1_200)
            val until = System.currentTimeMillis() + 8_000
            while (System.currentTimeMillis() < until && phone.warmPings == 0L) {
                Thread.sleep(100)
            }
            assertTrue(
                "the warmer parked in the sandbox for eight seconds and sent nothing: " +
                    "warmPings=${phone.warmPings} hostPings=${host.pingsAnswered.get()}",
                phone.warmPings > 0L && host.pingsAnswered.get() > 0,
            )
        } finally {
            phone.hangUp()
            host.stop()
            root.deleteRecursively()
        }
    }

    @Test
    fun `a warmer started from a worker thread pings too`() {
        val session = PhoneSession.load()
        val root = Files.createTempDirectory("ytmsd-parked-warm-worker").toFile()
        val library = FixtureLibrary.writeInto(File(root, "host library"))
        val host = ScriptedHost(session, library).also { it.start() }
        val phone = WireClient("127.0.0.1", host.port, session.chain, clientIp = session.clientIp)
        val worker = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "ytmsd-test-worker").apply { isDaemon = true }
        }
        try {
            phone.connect()
            phone.authenticate()
            val (files, problem) = phone.index()
            assertTrue(problem, problem.isEmpty())
            files.forEach { row ->
                val name = FrameRead.text(row, "name")
                phone.pull(name, File(root, name))
            }
            phone.pull("one.mp3", File(root, "one - again.mp3"))
            phone.fetchConfig()

            // The start happens on the worker, the way the view-model's pass starts its warmer.
            worker.submit { phone.startWarm(1_200) }.get()

            val until = System.currentTimeMillis() + 8_000
            while (System.currentTimeMillis() < until && phone.warmPings == 0L) {
                Thread.sleep(100)
            }
            assertTrue(
                "the warmer started on the worker thread parked and sent nothing: " +
                    "warmPings=${phone.warmPings} hostPings=${host.pingsAnswered.get()}",
                phone.warmPings > 0L && host.pingsAnswered.get() > 0,
            )
        } finally {
            worker.shutdownNow()
            phone.hangUp()
            host.stop()
            root.deleteRecursively()
        }
    }
}
