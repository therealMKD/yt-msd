// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// What a desktop's code does to the window's model: the chains it puts on the Add Chain page, and the
// sentences the phone says when what came back was not one.
package mkd.ytmsd.phone

import dev.ytmsd.protocol.Protocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChainCodeTest {

    /** A view model with no phone and no host behind it: a code carries everything a chain needs to be listed. */
    private fun model(): SyncViewModel = SyncViewModel()

    /** A code the way the desktop's own writer would write it, with these chains behind it. */
    private fun code(
        chains: String,
        ip: String = "192.168.1.20",
        port: Int = Protocol.SYNC_PORT_START,
        host: String = "MASON-PC",
    ): String = Protocol.QR_PAYLOAD_HEAD + "{\"ip\":\"$ip\",\"port\":$port,\"host\":\"$host\",\"chains\":[$chains]}"

    private val twoChains =
        "{\"code\":\"1234\",\"name\":\"Front Room\"},{\"code\":\"9876\",\"name\":\"Studio B\"}"

    @Test
    fun `what a code says lands on the Add Chain page's list, with the address in the row's own words`() {
        val model = model()
        try {
            assertTrue(model.readChainCode(code(twoChains)))
            val cards = model.found.value
            assertEquals(2, cards.size)
            assertEquals(listOf("1234", "9876"), cards.map { card -> card.chain.code })
            assertEquals(listOf("Front Room", "Studio B"), cards.map { card -> card.chain.name })
            // Every chain the code brought is opened on the address the code named - which is the whole
            // reason a code carries an address at all, and the reason a network with two desktops in it can
            // still be told apart by the phone that read one of their codes.
            assertTrue(cards.all { card -> card.chain.ip == "192.168.1.20" })
            assertTrue(cards.all { card -> card.chain.port == Protocol.SYNC_PORT_START })
            assertTrue(cards.all { card -> card.chain.hostName == "MASON-PC" })
            assertEquals("Front Room - 192.168.1.20:${Protocol.SYNC_PORT_START}", cards[0].label)
            assertEquals(StatusKind.SUCCESS, model.status.value.kind)
            assertTrue(model.status.value.text, model.status.value.text.contains("2 chains"))
        } finally {
            model.shutdown()
        }
    }

    @Test
    fun `a code from a desktop on a taken port is listed on the port that desktop answered on`() {
        val model = model()
        try {
            assertTrue(model.readChainCode(
                code("{\"code\":\"1234\",\"name\":\"Front Room\"}", ip = "10.0.0.8", port = 63353)))
            val card = model.found.value.single()
            assertEquals(63353, card.chain.port)
            assertEquals("Front Room - 10.0.0.8:63353", card.label)
        } finally {
            model.shutdown()
        }
    }

    @Test
    fun `what the camera was pointed at that is not a code is said to be not a code`() {
        val model = model()
        try {
            assertFalse(model.readChainCode("https://example.com/chain"))
            assertTrue(model.found.value.isEmpty())
            assertEquals(StatusKind.ERROR, model.status.value.kind)
            assertTrue(model.status.value.text, model.status.value.text.contains("not a yt-msd code"))

            assertFalse(model.readChainCode(
                Protocol.QR_PAYLOAD_PREFIX + "9:{\"ip\":\"1.2.3.4\",\"port\":1,\"chains\":[{\"code\":\"1\"}]}"))
            assertTrue(model.status.value.text, model.status.value.text.contains("newer"))

            assertFalse(model.readChainCode(Protocol.QR_PAYLOAD_HEAD + "{\"ip\":\"1.2.3.4\",\"port\":0}"))
            assertTrue(model.status.value.text, model.status.value.text.contains("cannot be read"))
            assertTrue(model.found.value.isEmpty())
        } finally {
            model.shutdown()
        }
    }

    @Test
    fun `a camera that brought back nothing is told in its own words, and not blamed on the protocol`() {
        val model = model()
        try {
            assertFalse(model.readChainCode(null, "Something else on this phone is using its camera already."))
            assertEquals(StatusKind.INFO, model.status.value.kind)
            assertTrue(model.status.value.text, model.status.value.text.contains("using its camera"))
            // Nothing at all back from the camera - a person who pressed Cancel - is still not a fault.
            assertFalse(model.readChainCode(null))
            assertEquals(StatusKind.INFO, model.status.value.kind)
            assertTrue(model.found.value.isEmpty())
        } finally {
            model.shutdown()
        }
    }
}
