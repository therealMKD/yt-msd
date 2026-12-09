// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The one rule a sync's retry hangs on: was this the wire, or was this the host saying no. The rule is small
// and the cost of getting it wrong is not - a phone that retries refusals spends a connection and two seconds
// on every file it was refused, and a phone that does not retry a connection that dropped leaves half a
// library on the PC and says nothing is wrong. So the rule is checked on its own, sentence by sentence and
// exception by exception, and not only through a sync that happens to fail one way or the other.
package mkd.ytmsd.phone

import dev.ytmsd.protocol.Protocol
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncFaultTest {

    // -- the words -------------------------------------------------------------------------------

    @Test
    fun `the words this phone's own wire layer puts on a host that stopped answering are a dropped wire`() {
        // The exact phrase `WireClient.answer` hands back when a host closes a connection mid-ask, which is
        // what a phone whose radio slept - or a PC whose 30-second command read expired - leaves a sync to
        // read, both on its own and inside the sentence about the file it was reading when it went.
        assertTrue("the phone's own no-answer words were not read as a dropped connection",
            SyncFault.connectionDropped(Protocol.NO_ANSWER_WORDS))
        assertTrue("the same words inside a file's own failure were not read as a dropped connection",
            SyncFault.connectionDropped("sermon.mp3 - " + Protocol.NO_ANSWER_WORDS))
        // A file whose bytes stopped short of what the host promised: the same event told by the file instead
        // of by the socket, and the one shape a large download takes when a radio goes to sleep halfway in.
        assertTrue("a file that stopped mid-stream was not read as a dropped connection",
            SyncFault.connectionDropped("sermon.mp3 did not arrive whole"))
        // The socket complaints Android and the wire layer write when a connection is torn out mid-read.
        listOf(
            "Software caused connection abort",
            "Connection reset by peer",
            "Broken pipe",
            "Socket closed",
            "Unexpected end of stream",
            "read timed out",
        ).forEach { said ->
            assertTrue("\"$said\" was not read as a dropped connection", SyncFault.connectionDropped(said))
        }
        // Nothing said at all is nothing to retry on: there is no failure there to tell the shape of.
        assertFalse("nothing at all was read as a dropped connection",
            SyncFault.connectionDropped(null as String?))
        assertFalse("an empty sentence was read as a dropped connection", SyncFault.connectionDropped(""))
    }

    @Test
    fun `a host's own refusals are never read as a dropped wire`() {
        // Every one of these is something a person acts on - a code, a path, a version - and a phone that read
        // them as a dropped connection would ask twice, get the same sentence back, and then say that sentence
        // as though it had found a new problem on the way.
        listOf(
            "Sync code 7301 not found on host",
            "This host speaks sync protocol version 1; this phone needs version 2",
            "Hosted folder path does not exist on disk",
            "The host is being rebuilt from another PC",
            "not an audio file",
            "The phone has no chain open to ask with",
            "Check that the PC is hosting this chain",
            // A refusal that happens to sit inside a sentence about a file that stopped short: the host spoke,
            // in the words `host.py` answers a `PULL_FILE` it cannot serve, and a host that spoke is answered
            // and not re-asked.
            "sermon.mp3 did not arrive whole - File not found or not an audio file",
        ).forEach { said ->
            assertFalse("\"$said\" was read as a dropped connection", SyncFault.connectionDropped(said))
        }
    }

    @Test
    fun `a host that was never there is not a wire that dropped`() {
        // A PC switched off, or a phone off its Wi-Fi: nothing was ever connected, so nothing dropped. These
        // are the sentences that send a person to look at the other machine, and they stay on the line as it
        // is rather than being retried into the same sentence two seconds later.
        listOf(
            "failed to connect to /192.168.1.30 (port 8765) after 5000ms: ECONNREFUSED",
            "Connection refused",
            "Network is unreachable",
            "No route to host",
            "Connection timed out",
            "Unable to resolve host \"studio-pc\": No address associated with hostname",
        ).forEach { said ->
            assertFalse("\"$said\" was read as a dropped connection", SyncFault.connectionDropped(said))
        }
    }


    // -- the exceptions --------------------------------------------------------------------------

    @Test
    fun `a socket that gave up mid-file is a dropped wire, whatever it called itself`() {
        // The classes a read that stopped, a stream that ended, or a socket closed under the reader arrive as.
        // `WireClient.pull` reads straight off the connection, so these are what a sleep in the middle of a
        // large file reaches a sync as - and one of them is what a file whose bytes ran out before the last one
        // is reported as.
        listOf(
            SocketTimeoutException("read failed: ETIMEDOUT"),
            EOFException(),
            SocketException("Connection reset"),
            SocketException("Software caused connection abort"),
            SocketException(),
            SSLException("Connection closed"),
            IOException(),
        ).forEach { problem ->
            assertTrue(problem::class.java.simpleName + " was not read as a dropped connection",
                SyncFault.connectionDropped(problem))
        }
    }

    @Test
    fun `a connection that was never made is not a dropped wire, wrapped or not`() {
        // The distinction the retry is worth anything for: a phone that cannot reach its PC is a phone that
        // needs its person, and one more attempt is one more wait before the sentence they have to read.
        assertFalse("a refused connection was read as a dropped connection",
            SyncFault.connectionDropped(ConnectException("Connection refused")))
        assertFalse("a network with no route to the host was read as a dropped connection",
            SyncFault.connectionDropped(NoRouteToHostException("No route to host")))
        assertFalse("a name this phone could not resolve was read as a dropped connection",
            SyncFault.connectionDropped(UnknownHostException("Unable to resolve host \"studio-pc\"")))
        // The shape both `WireClient` and Android hand back more often than the bare class: the failure
        // underneath a wrapper that says nothing of its own. The wrapper is looked through in both directions,
        // so the answer is the failure's and not the wrapper's.
        assertTrue("a dropped connection inside another exception was not read as a dropped connection",
            SyncFault.connectionDropped(IllegalStateException("pull failed", SocketException("Broken pipe"))))
        assertFalse("a refused connection inside another exception was read as a dropped connection",
            SyncFault.connectionDropped(RuntimeException("could not open", ConnectException("ECONNREFUSED"))))
    }

    @Test
    fun `a sync that was stopped on purpose is never a dropped wire`() {
        // Cancel Sync, or a pass a person crossed out. The words on those outcomes count files that did not
        // arrive, and a phone that read them as a dropped connection would start back up a sync whose whole
        // meaning was for it to stop.
        assertFalse("a sync stopped on purpose was read as a dropped connection",
            SyncFault.connectionDropped("Stopped after 3 files"))
        assertFalse("a sync's own count of files it did not bring was read as a dropped connection",
            SyncFault.connectionDropped("4 files did not arrive on the phone"))
    }
}
