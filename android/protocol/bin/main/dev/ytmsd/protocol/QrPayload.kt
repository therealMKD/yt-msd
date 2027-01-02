// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.protocol).
//
// Reading the code a desktop's Sync Manager puts on its screen.
package dev.ytmsd.protocol

import kotlinx.serialization.json.JsonObject

/** One chain a code offers: the four digits that open it, and the name the host calls it by. */
data class QrChain(val code: String, val name: String) {

    /** The name a row about this chain is titled by, when the code is all the name it has. */
    fun title(): String = name.ifEmpty { "chain $code" }
}

/**
 * What a desktop's code says: the address to open, the port to open it on, and the chains waiting
 * behind it.
 * A code carries the whole answer on purpose. The phone that read it does not have to go and ask the
 * network which machine was the one that showed it - which is the question the old UDP reply was
 * written to answer, and the question a network with two desktops in it cannot answer at all.
 */
data class QrPayload(
    val hostIp: String,
    val port: Int,
    val hostName: String,
    val chains: List<QrChain>,
) {

    /** The line about this code: the machine the host named itself by, and how many chains it brought. */
    fun words(): String {
        val who = hostName.ifEmpty { hostIp }
        val howMany = if (chains.size == 1) "1 chain" else "${chains.size} chains"
        return "$who at $hostIp:$port - $howMany"
    }

    companion object {

        /**
         * What a camera's text turned out to be - the code, or the reason it is not one.
         *
         * Every way this says no says *which* way it said no, because the phone's reader has to tell a
         * person the difference between a supermarket's loyalty code, a code their desktop wrote with a
         * newer protocol, and a code that came off the screen with a chunk of it missing.
         */
        fun read(text: String?): QrRead {
            val trimmed = text?.trim().orEmpty()
            if (trimmed.isEmpty() || !trimmed.startsWith(Protocol.QR_PAYLOAD_PREFIX)) return QrRead.OtherCode
            val rest = trimmed.substring(Protocol.QR_PAYLOAD_PREFIX.length)
            val cut = rest.indexOf(':')
            if (cut <= 0) return QrRead.Malformed("there is no version between the name and the body")
            val version = rest.substring(0, cut).toIntOrNull()
                ?: return QrRead.Malformed("its version is not a number")
            if (version != Protocol.QR_PAYLOAD_VERSION) return QrRead.OtherVersion(version)
            val body = try {
                PhoneJson.parseToJsonElement(rest.substring(cut + 1)) as? JsonObject
            } catch (_: Exception) {
                null
            } ?: return QrRead.Malformed("its body is not a body this phone reads")

            val hostIp = FrameRead.text(body, Protocol.QR_HOST_IP_KEY).trim()
            if (hostIp.isEmpty()) return QrRead.Malformed("it names no address to open")
            val port = FrameRead.int(body, Protocol.QR_HOST_PORT_KEY)
            if (port !in 1..65535) return QrRead.Malformed("it names a port that is not a port")
            val chains = FrameRead.array(body, Protocol.QR_CHAINS_KEY).mapNotNull { row ->
                val code = FrameRead.text(row, Protocol.QR_CHAIN_CODE_KEY).trim()
                if (code.isEmpty()) null
                else QrChain(code = code, name = FrameRead.text(row, Protocol.QR_CHAIN_NAME_KEY).trim())
            }
            if (chains.isEmpty()) return QrRead.Malformed("it brings no chains to open")
            return QrRead.Found(QrPayload(hostIp, port, FrameRead.text(body, Protocol.QR_HOST_NAME_KEY).trim(), chains))
        }
    }
}

/** What the text a camera read turned out to be. */
sealed class QrRead {

    /** A code this build can use. */
    data class Found(val payload: QrPayload) : QrRead()

    /** Text that is not a yt-msd code at all: a URL, a Wi-Fi key, a supermarket's card. */
    object OtherCode : QrRead()

    /** A yt-msd code written by a version of the protocol this build does not speak. */
    data class OtherVersion(val version: Int) : QrRead()

    /** A yt-msd code whose body is not a body this build can read. */
    data class Malformed(val why: String) : QrRead()

    /**
     * The sentence to leave on the screen.
     * `Found`'s words are the code's own - the machine and the count - because that is the sentence a
     * person wants read back to them after the phone has filled its boxes in.
     */
    val words: String
        get() = when (this) {
            is Found -> payload.words()
            OtherCode -> "That is not a yt-msd code. Show the code on the desktop's Sync Manager screen."
            is OtherVersion ->
                if (version > Protocol.QR_PAYLOAD_VERSION)
                    "That code is from a newer yt-msd than this phone speaks (version $version). Update the phone."
                else
                    "That code is from an older yt-msd than this phone speaks (version $version). Update the desktop."
            is Malformed -> "That yt-msd code cannot be read: $why."
        }
}
