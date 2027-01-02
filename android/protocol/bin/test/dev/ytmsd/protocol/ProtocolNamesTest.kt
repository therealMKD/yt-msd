// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.protocol).
//
// The names.
package dev.ytmsd.protocol

import dev.ytmsd.protocol.testing.PhoneSession
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class ProtocolNamesTest {

    /** Every `NAME = "value"` the Python module assigns at the top level. */
    private fun pythonAssignments(): Map<String, String> {
        val source = PhoneSession.pythonProtocolSource()
        assumeTrue("this checkout does not have the Python protocol module next to the fixture", source != null)
        val found = mutableMapOf<String, String>()
        source!!.readLines().forEach { line ->
            val match = Regex("^([A-Z][A-Z0-9_]+)\\s*=\\s*\"([^\"]*)\"").find(line.trim())
            if (match != null) found[match.groups[1]!!.value] = match.groups[2]!!.value
        }
        return found
    }

    @Test
    fun `every command a client sends is a command this client knows`() {
        val python = pythonAssignments().filter { (name, _) -> name.startsWith("CMD_") }
        assertTrue("the Python module names no commands - its shape has changed", python.isNotEmpty())
        python.forEach { (name, value) ->
            assertTrue("$name ($value) is not in the phone's command list", Protocol.clientCommands.contains(value))
        }
        assertEquals(
            "the phone knows ${Protocol.clientCommands.size} commands and the host sends ${python.size}",
            python.size,
            Protocol.clientCommands.size,
        )
    }

    @Test
    fun `every status a host answers is a status this client reads`() {
        val python = pythonAssignments().filter { (name, _) -> name.startsWith("STATUS_") }
        assertTrue("the Python module names no statuses - its shape has changed", python.isNotEmpty())
        python.forEach { (name, value) ->
            assertTrue("$name ($value) is not in the phone's status list", Protocol.hostStatuses.contains(value))
        }
        assertEquals(python.size, Protocol.hostStatuses.size)
    }

    @Test
    fun `every discovery frame type is a type this client can name`() {
        val python = pythonAssignments().filter { (name, _) -> name.startsWith("TYPE_") }
        python.forEach { (name, value) ->
            assertTrue("$name ($value) is not in the phone's discovery types", Protocol.discoveryTypes.contains(value))
        }
        assertEquals(python.size, Protocol.discoveryTypes.size)
    }

    @Test
    fun `the version, the key it travels under, the app's own name, and the two lengths agree`() {
        val python = pythonAssignments()
        assertEquals(Protocol.APP_NAME, python["APP_NAME"])
        assertEquals(Protocol.VERSION_KEY, python["PROTOCOL_VERSION_KEY"])

        val numbers = mutableMapOf<String, String>()
        PhoneSession.pythonProtocolSource()!!.readLines().forEach { line ->
            val match = Regex("^([A-Z][A-Z0-9_]+)\\s*=\\s*([0-9]+)").find(line.trim())
            if (match != null) numbers[match.groups[1]!!.value] = match.groups[2]!!.value
        }
        assertEquals(Protocol.VERSION.toLong(), numbers["PROTOCOL_VERSION"]?.toLong())
        assertEquals(Protocol.SYNC_CODE_LENGTH.toLong(), numbers["SYNC_CODE_LENGTH"]?.toLong())
        assertEquals(Protocol.SHA256_HEX_LENGTH.toLong(), numbers["SHA256_HEX_LENGTH"]?.toLong())
    }

    @Test
    fun `the code a phone's camera is pointed at is the same code the host draws`() {
        val python = pythonAssignments()
        // The two UDP words, and the words inside the code - name for name, value for value, because a
        // phone that reads a key the host never writes reads an empty string and calls it a chain.
        assertEquals(Protocol.TYPE_QR_REQUEST, python["TYPE_QR_REQUEST"])
        assertEquals(Protocol.TYPE_QR_REPLY, python["TYPE_QR_REPLY"])
        assertEquals(Protocol.QR_PAYLOAD_PREFIX, python["QR_PAYLOAD_PREFIX"])
        assertEquals(Protocol.QR_PAYLOAD_HEAD, python["QR_PAYLOAD_HEAD"])
        assertEquals(Protocol.QR_HOST_IP_KEY, python["QR_HOST_IP_KEY"])
        assertEquals(Protocol.QR_HOST_PORT_KEY, python["QR_HOST_PORT_KEY"])
        assertEquals(Protocol.QR_HOST_NAME_KEY, python["QR_HOST_NAME_KEY"])
        assertEquals(Protocol.QR_CHAINS_KEY, python["QR_CHAINS_KEY"])
        assertEquals(Protocol.QR_CHAIN_CODE_KEY, python["QR_CHAIN_CODE_KEY"])
        assertEquals(Protocol.QR_CHAIN_NAME_KEY, python["QR_CHAIN_NAME_KEY"])
        assertEquals(Protocol.QR_CHAIN_COUNT_KEY, python["QR_CHAIN_COUNT_KEY"])

        val numbers = mutableMapOf<String, String>()
        PhoneSession.pythonProtocolSource()!!.readLines().forEach { line ->
            val match = Regex("^([A-Z][A-Z0-9_]+)\\s*=\\s*([0-9]+)").find(line.trim())
            if (match != null) numbers[match.groups[1]!!.value] = match.groups[2]!!.value
        }
        assertEquals(Protocol.QR_PAYLOAD_VERSION.toLong(), numbers["QR_PAYLOAD_VERSION"]?.toLong())
        // The code is a payload first and a chain list second: a phone that read the whole code as a
        // four-digit code would accept a supermarket's card and refuse the desktop's.
        assertTrue(Protocol.SYNC_CODE_LENGTH < Protocol.QR_PAYLOAD_HEAD.length)
    }

    @Test
    fun `the version rules answer the way the host's rules answer`() {
        fun frame(version: Any): kotlinx.serialization.json.JsonObject =
            kotlinx.serialization.json.buildJsonObject { put(Protocol.VERSION_KEY, version.toString()) }

        // A client that names no version is an old client, and old answers this version.
        assertEquals(Protocol.VERSION, Protocol.requestedProtocolVersion(null))
        assertEquals(Protocol.VERSION, Protocol.requestedProtocolVersion(kotlinx.serialization.json.buildJsonObject {
            put("cmd", Protocol.CMD_AUTH)
        }))
        assertEquals(1, Protocol.requestedProtocolVersion(frame(1)))
        assertEquals(2, Protocol.requestedProtocolVersion(frame(2)))
        assertEquals(Protocol.VERSION, Protocol.requestedProtocolVersion(frame("not a number")))
        assertEquals(Protocol.VERSION, Protocol.requestedProtocolVersion(frame(0)))

        assertTrue(Protocol.protocolVersionAccepted(1))
        assertTrue(!Protocol.protocolVersionAccepted(2))
        assertTrue(!Protocol.protocolVersionAccepted(0))

        // The refusal says which of the two machines needs the update.
        assertTrue(Protocol.versionRefusal(2).contains("Update yt-msd on this machine"))
        assertTrue(Protocol.versionRefusal(0).contains("Update yt-msd on the machine that asked"))
        assertEquals(null, Protocol.versionRefusalFor(frame(1)))
        assertTrue((Protocol.versionRefusalFor(frame(2)) ?: "").isNotEmpty())

        // A host that named no version is a 3.0-to-3.5 host. Reading the absence of that fact as the
        // fact itself - "no version means version 1" - is the mistake the Python module warns about,
        // and this copy makes it nowhere.
        assertEquals(null, Protocol.answeredProtocolVersion(null))
        assertEquals(null, Protocol.answeredProtocolVersion(kotlinx.serialization.json.buildJsonObject {
            put("cmd", Protocol.CMD_AUTH)
        }))
        assertEquals(null, Protocol.answeredProtocolVersion(frame(true)))
        assertEquals(1, Protocol.answeredProtocolVersion(frame(1)))
    }

    @Test
    fun `the copy recipe and the short-list count are the names and the answers the host gives them`() {
        // Two facts a phone cannot work out off its own disk, and so has to be told: which recipe the
        // host's small copies come out of, and how many of its own files the host could not read while
        // it was listing them.
        val python = pythonAssignments()
        assertEquals(Protocol.COPY_REV_KEY, python["PHONE_COPY_REV_KEY"])
        assertEquals(Protocol.INDEX_INCOMPLETE_KEY, python["INDEX_INCOMPLETE_KEY"])

        val numbers = mutableMapOf<String, String>()
        PhoneSession.pythonProtocolSource()!!.readLines().forEach { line ->
            val match = Regex("^([A-Z][A-Z0-9_]+)\\s*=\\s*([0-9]+)").find(line.trim())
            if (match != null) numbers[match.groups[1]!!.value] = match.groups[2]!!.value
        }
        assertEquals(Protocol.COPY_REV.toLong(), numbers["PHONE_COPY_REV"]?.toLong())
        assertEquals(Protocol.LEGACY_COPY_REV.toLong(), numbers["LEGACY_PHONE_COPY_REV"]?.toLong())

        fun recipe(rev: Any): kotlinx.serialization.json.JsonObject =
            kotlinx.serialization.json.buildJsonObject { put(Protocol.COPY_REV_KEY, rev.toString()) }
        fun shortList(count: Any): kotlinx.serialization.json.JsonObject =
            kotlinx.serialization.json.buildJsonObject { put(Protocol.INDEX_INCOMPLETE_KEY, count.toString()) }

        // A host that names no recipe is a host from before the field, which is the recipe every copy
        // it ever made came out of - the one without a recording's own picture in it. That absence has
        // one reading, and a phone that read it as "current" is a phone holding files it should be
        // re-pulling.
        assertEquals(Protocol.LEGACY_COPY_REV, Protocol.answeredCopyRev(null))
        assertEquals(Protocol.LEGACY_COPY_REV, Protocol.answeredCopyRev(
            kotlinx.serialization.json.buildJsonObject { put("status", Protocol.STATUS_OK) }))
        assertEquals(Protocol.LEGACY_COPY_REV, Protocol.answeredCopyRev(recipe("not a number")))
        assertEquals(Protocol.LEGACY_COPY_REV, Protocol.answeredCopyRev(recipe(0)))
        assertEquals(Protocol.LEGACY_COPY_REV, Protocol.answeredCopyRev(recipe(-2)))
        assertEquals(Protocol.LEGACY_COPY_REV, Protocol.answeredCopyRev(recipe(1)))
        assertEquals(Protocol.COPY_REV, Protocol.answeredCopyRev(recipe(Protocol.COPY_REV)))
        // A host older than this build's own recipe still says what it runs, rather than being guessed at.
        assertEquals(3, Protocol.answeredCopyRev(recipe(3)))

        // Only a newer recipe makes a phone ask again. A host that names the recipe the copy already
        // came out of is a host that would send the same bytes, and a host that names an older one than
        // the phone holds is a host that went backwards - which the phone's own copy cannot be out of
        // date about.
        assertTrue(Protocol.copyRevOutdated(Protocol.COPY_REV, Protocol.LEGACY_COPY_REV))
        assertTrue(!Protocol.copyRevOutdated(Protocol.LEGACY_COPY_REV, Protocol.LEGACY_COPY_REV))
        assertTrue(!Protocol.copyRevOutdated(Protocol.LEGACY_COPY_REV, Protocol.COPY_REV))
        assertTrue(Protocol.copyRevOutdated(3, Protocol.COPY_REV))

        // A host that says nothing about its own folder is a host that read all of it. Only a number
        // above zero is a short list, and nothing negative or misspoken is read as one.
        assertEquals(0, Protocol.indexUnreadable(null))
        assertEquals(0, Protocol.indexUnreadable(
            kotlinx.serialization.json.buildJsonObject { put("status", Protocol.STATUS_OK) }))
        assertEquals(0, Protocol.indexUnreadable(shortList("not a number")))
        assertEquals(0, Protocol.indexUnreadable(shortList(0)))
        assertEquals(0, Protocol.indexUnreadable(shortList(-1)))
        assertEquals(1, Protocol.indexUnreadable(shortList(1)))
        assertEquals(417, Protocol.indexUnreadable(shortList(417)))
    }
}
