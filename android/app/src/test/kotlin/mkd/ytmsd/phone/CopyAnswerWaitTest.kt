// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone, checks).
//
// How long a phone waits for the answer to a small-copy ask, and what it does with a socket whose ask was
// never answered.
//
// A host that makes a small copy makes it before it can honestly answer: the `SENDING` frame promises a
// size and a checksum, and both belong to the finished file. Measured on the PC these copies were first
// made on, an hour-long recording takes about eighteen seconds to convert - three times the twelve seconds
// every other exchange is given. A phone that called that conversion a refusal was the phone that could
// not get a chain onto its PC: it dropped the sync, reconnected, and asked the host to start the next
// library of conversions behind the ones it was already late for.
//
// So two things have to be true, and they are checked here against a host that is slow on purpose. The
// wait for a small copy outlasts a real conversion. And when a phone does run out of patience it puts the
// connection away rather than keeping it - because the `SENDING` that arrives late is still on its way,
// and a socket that hands it over between two other asks answers every file after it one ask behind, with
// the bytes of one recording filed under the name of another and every checksum passing.
package mkd.ytmsd.phone

import dev.ytmsd.protocol.Protocol
import dev.ytmsd.protocol.WireClient
import dev.ytmsd.protocol.testing.FixtureLibrary
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CopyAnswerWaitTest {

    /** A host that takes [sendDelayMs] to answer an ask for a file it has to make. */
    private fun slowHost(root: File, sendDelayMs: Long): SmallCopyHost {
        val library = FixtureLibrary.writeInto(File(root, "host library"))
        return SmallCopyHost(library, sendDelayMs = sendDelayMs).also { it.start() }
    }

    @Test
    fun `the wait for a small copy outlasts every ordinary command on the connection`() {
        assertTrue(
            "a small copy is answered after its conversion, so its wait must be longer than the " +
                "twelve seconds of an ordinary command: COPY_ANSWER_TIMEOUT_MS=" +
                Protocol.COPY_ANSWER_TIMEOUT_MS + " SOCKET_TIMEOUT_MS=" + Protocol.SOCKET_TIMEOUT_MS,
            Protocol.COPY_ANSWER_TIMEOUT_MS > Protocol.SOCKET_TIMEOUT_MS,
        )
        // Eighteen seconds is the measured conversion of an hour-long recording. A phone that cannot wait
        // out a slow drive and a cold cache is a phone that reports a working PC as a PC that will not
        // send a file; a phone that waits an age is a phone that never tells anybody the PC has gone, and
        // a person who pressed Cancel Sync is waiting on the same number.
        assertTrue(
            "the wait has to outlast the measured conversion by a wide margin, and still notice a " +
                "machine that has stopped: COPY_ANSWER_TIMEOUT_MS=" + Protocol.COPY_ANSWER_TIMEOUT_MS,
            Protocol.COPY_ANSWER_TIMEOUT_MS >= 45_000 && Protocol.COPY_ANSWER_TIMEOUT_MS <= 90_000,
        )
    }

    @Test
    fun `a small copy that is slow to make is waited for and lands`() {
        val root = Files.createTempDirectory("ytmsd-copy-wait").toFile()
        val host = slowHost(root, sendDelayMs = 1_500L)
        val phone = WireClient("127.0.0.1", host.port, "7301", clientIp = "192.168.1.7")
        try {
            phone.connect()
            phone.authenticate()
            val landed = File(root, "one.mp3")
            val result = phone.pull("one.mp3", landed, Protocol.PULL_PROFILE_96K)
            assertTrue("the phone gave up on a host that was still working: ${result.note}", result.ok)
            assertTrue(result.isSmallCopy(Protocol.PULL_PROFILE_96K))
            assertEquals(2_700L, landed.length())
            assertTrue("the connection is kept while the host is only slow", phone.isConnected)
        } finally {
            phone.hangUp()
            host.stop()
            root.deleteRecursively()
        }
    }

    @Test
    fun `a pull that runs out of patience hangs up, and asking again works`() {
        val root = Files.createTempDirectory("ytmsd-copy-patience").toFile()
        val host = slowHost(root, sendDelayMs = 1_500L)
        val impatient = WireClient("127.0.0.1", host.port, "7301", clientIp = "192.168.1.7")
        try {
            impatient.connect()
            impatient.authenticate()
            val gaveUp = impatient.pull(
                "one.mp3", File(root, "late.mp3"), Protocol.PULL_PROFILE_96K, answerTimeoutMs = 300,
            )
            assertFalse("a host that answered nothing inside the wait is not a host that sent a file",
                gaveUp.ok)
            assertTrue("running out of patience is the wire giving out, and worth asking again: " +
                gaveUp.note, SyncFault.connectionDropped(gaveUp.note))
            // The socket goes with it. Keeping it would leave the host's `SENDING` - still on its way -
            // to be read as the answer to the next ask, so every file after that would be checked against
            // the promise made for the file before it.
            assertFalse("a pull that timed out left its socket open to be answered one ask behind",
                impatient.isConnected)
            assertFalse(File(root, "late.mp3").exists())

            // And the sync's retry finds its host where it left it, with that copy now already made.
            val again = WireClient("127.0.0.1", host.port, "7301", clientIp = "192.168.1.7")
            try {
                again.connect()
                again.authenticate()
                val second = again.pull("one.mp3", File(root, "one.mp3"), Protocol.PULL_PROFILE_96K)
                assertTrue("asking the same host again did not work: ${second.note}", second.ok)
                assertEquals(2_700L, File(root, "one.mp3").length())
            } finally {
                again.hangUp()
            }
            assertEquals("this phone asked for the file twice and no more: ${host.asked.size}",
                2, host.asked.size)
        } finally {
            impatient.hangUp()
            host.stop()
            root.deleteRecursively()
        }
    }

    @Test
    fun `a host that closed the connection is answered with the words that ask for a reopen`() {
        val root = Files.createTempDirectory("ytmsd-copy-closed").toFile()
        val host = slowHost(root, sendDelayMs = 0L)
        val phone = WireClient("127.0.0.1", host.port, "7301", clientIp = "192.168.1.7")
        try {
            phone.connect()
            phone.authenticate()
            // The half minute a person spends reading a list is the half minute a host's command read times
            // out in, and the phone cannot see the host close its side. `PhoneSync.take` turns these words
            // into a reopen, and the reopen into "Check that the PC is hosting" - which only happens if the
            // failure comes back as an answer. A socket question asked of a dead connection throws, and a
            // throw is reported as a socket rather than as a chain that has to be opened again.
            host.hangUp()
            host.stop()
            val result = phone.pull("one.mp3", File(root, "one.mp3"), Protocol.PULL_PROFILE_96K)
            assertFalse(result.ok)
            assertTrue("the words have to be the ones a take can act on: " + result.note,
                result.note.contains(Protocol.NO_ANSWER_WORDS, ignoreCase = true))
            assertFalse(File(root, "one.mp3").exists())
        } finally {
            phone.hangUp()
            host.stop()
            root.deleteRecursively()
        }
    }
}
