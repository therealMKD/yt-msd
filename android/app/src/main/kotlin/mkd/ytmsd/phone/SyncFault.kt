// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// Whether a sync's failure was the connection, or the chain.
//
// The two failures a phone can be told about look the same on a status line and are nothing alike. One is
// the host saying no in a sentence a person can act on: `Sync code 7301 not found on host`, `This host
// speaks sync protocol version 1`, `Hosted folder path does not exist on disk` (docs/sync-protocol.md §8
// lists them all, in the host's own words). Asking again asks the same no. The other is the wire itself
// going away in the middle of a file: a read that timed out, a socket the PC closed because its 30-second
// command read expired, a connection reset by a phone whose Wi-Fi radio took a power-save nap the moment
// the screen came down.
//
// Only the second is worth asking again, and only the second is worth saying differently. A phone that
// retries a refusal spends twelve seconds to be told no twice; a phone that reports a stalled radio as a
// broken chain sends a person off to check a sync code that was never wrong. The distinction lives here so
// the sync's retry, the card's sentence and the press that re-opens a connection all read the same rule.
package mkd.ytmsd.phone

import dev.ytmsd.protocol.Protocol
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException

/** What a sync's failure words - or the exception behind them - are telling this phone about. */
internal object SyncFault {

    /**
     * The words that say this connection is over: the host stopped answering, hung up, or had its socket
     * torn out from under it. Written from what this phone's own code and the host's wire layer say when a
     * connection dies, and from what Android puts on a socket read that a sleeping radio interrupted.
     */
    private val DROPPED = listOf(
        Protocol.NO_ANSWER_WORDS,                 // the phone's own words for a host that stopped answering
        "protocol down",                          // the wire layer's own phrase for the same thing
        "the host closed the connection",         // `PhoneSync.pullOnce`, mid-file
        "read timed out",                         // the phone's own read timeout, on a stalled host
        "timeout",
        "broken pipe",
        "connection reset",
        "connection closed",
        "stream closed",
        "unexpected end of stream",
        "premature eof",
        "socket closed",
        "socket is not connected",
        "socket written already closed",
        "software caused connection abort",       // Android's own for a socket the radio abandoned
        "an established connection was aborted",
        "ssl connection closed",
        "connection abort",
        // `WireClient.pull`'s own words for a file whose bytes stopped short of what the host promised - the
        // shape a large file takes when the radio goes to sleep halfway through it, indistinguishable from a
        // corrupt file except that asking again is what tells them apart, and costs one more file at worst.
        "did not arrive whole",
    )

    /**
     * The words that say there was never a connection to lose: nothing was listening at that address, or
     * this phone has no way to reach it. A phone whose Wi-Fi has genuinely gone is a phone that needs its
     * person, not another twelve seconds of knocking on a door that is not there.
     */
    private val NOT_THERE = listOf(
        "failed to connect",
        "connection refused",
        "econnrefused",
        "connection timed out",   // a connect timeout is a machine that is not answering at all
        "enetunreach",            // no route to that network
        "ehostunreach",
        "enonet",
        "network is unreachable",
        "network unreachable",
        "no route to host",
        "permission denied",      // a phone that may not use this network at all
        "address not available",
        // A name this phone could not turn into an address: no connection was ever made, which is the same
        // family as a connection that was refused - and a name that will not resolve is a network that is not
        // there, not a connection that dropped.
        "unable to resolve host",
    )

    /** The words a host says when it means no - in the phone's own voice, so a refusal never reads as a wire. */
    private val REFUSAL = listOf(
        "not found on host",
        "cannot answer version",
        "does not exist on disk",
        "not an audio file",
        "expected auth command",
        "check that the pc is hosting",
        "the phone has no chain open to ask",
        "being rebuilt from another pc",
        "not a port",
    )

    /** Did these words say the host stopped answering - the one failure a re-ask can undo? */
    fun hostStoppedAnswering(words: String): Boolean {
        val said = words.lowercase()
        return said.contains(Protocol.NO_ANSWER_WORDS, ignoreCase = true) ||
            said.contains("protocol down", ignoreCase = true)
    }

    /**
     * Whether a failure's words are the wire going away, and so worth one more try.
     *
     * A refusal wins over a match: the host's own sentences are quoted inside this phone's own failure
     * words, and a sentence that contains both a refusal and the word "timeout" is a refusal the person
     * has to read, not a stall to retry.
     */
    fun connectionDropped(words: String?): Boolean {
        if (words.isNullOrBlank()) return false
        val said = words.lowercase()
        if (REFUSAL.any { it in said }) return false
        if (NOT_THERE.any { it in said }) return false
        return DROPPED.any { it in said }
    }

    /** Whether this exception is a socket giving up, whatever it called itself. */
    fun connectionDropped(problem: Throwable?): Boolean {
        if (problem == null) return false
        // Read first of all the socket shapes, because a connection that was refused is a `SocketException`
        // too - and a PC that is switched off is the one failure this phone must not spend a second try on.
        if (problem is ConnectException) return false
        if (problem.message != null && NOT_THERE.any { it in problem.message!!.lowercase() }) return false
        if (problem is SocketTimeoutException || problem is EOFException || problem is SocketException) return true
        // An `IOException` off the end of a sync socket that has not called itself anything more specific than
        // that is bytes that stopped coming. The one `IOException` this phone means by something else - a
        // connection that was refused, a network with no route to it - was answered for two lines above.
        if (problem is IOException) return true
        if (connectionDropped(problem.message)) return true
        val cause = problem.cause
        return cause != null && cause !== problem && connectionDropped(cause)
    }
}
