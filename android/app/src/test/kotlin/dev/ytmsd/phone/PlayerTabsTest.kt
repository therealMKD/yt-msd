// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
//
// Which tabs the player page has. The player page is the page a phone is for, and its tabs are the
// chains: a phone with two PCs on it, and a player that shows one list of files, cannot tell a person
// which machine the file they are about to Take is on. The rules are here, in plain Kotlin with no views
// in them, so a check can drive them without a window - the same reason `PlayQueue` and `ChainSync` are
// plain Kotlin.
package dev.ytmsd.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerTabsTest {

    private val front = PhoneChain(ip = "192.168.1.20", port = 8000, code = "1234", name = "Front Room")
    private val kitchen = PhoneChain(ip = "192.168.1.30", port = 8000, code = "1234", name = "Kitchen",
                                    hostChainName = "Kitchen PC")
    private val studio = PhoneChain(ip = "192.168.1.40", port = 8000, code = "4321", name = "",
                                    hostChainName = "Studio")
    private val chains = listOf(front, kitchen, studio)

    @Test
    fun `one tab per chain, in the order the cards are in, and the YouTube search tab last`() {
        val tabs = PlayerTabs.tabsFor(chains)
        assertEquals(
            "the tabs are not the chains in the order the cards are in, with the search tab last: " +
                tabs.map { it.label },
            listOf("Front Room", "Kitchen", "Studio", PlayerTabs.SEARCH_LABEL),
            tabs.map { it.label },
        )
        assertEquals("a tab is not keyed by the chain it names",
            listOf(front.key, kitchen.key, studio.key, PlayerTabs.SEARCH_KEY), tabs.map { it.key })
        assertTrue("the last tab is not the search tab: " + tabs.last(), tabs.last().isSearch)
        assertFalse("a chain tab is marked as the search tab", tabs.first().isSearch)
    }

    @Test
    fun `a phone with no chains has the tab that is not a chain, and nothing beside it`() {
        val tabs = PlayerTabs.tabsFor(emptyList())
        assertEquals(listOf(PlayerTabs.SEARCH_LABEL), tabs.map { it.label })
        assertTrue("the only tab on a phone with no chains is not the search tab",
            PlayerTabs.isSearch(tabs.single().key))
        assertNull("the search tab names a chain", PlayerTabs.chainFor(tabs.single().key, emptyList()))
    }

    @Test
    fun `a tab is titled by the phone's own name, the host's name, and the code, in that order`() {
        assertEquals("Front Room", PlayerTabs.labelFor(front))
        assertEquals("the phone's own name for a chain is what its tab is titled",
            "Kitchen", PlayerTabs.labelFor(kitchen))
        assertEquals("a chain the phone never named is titled by the name the host answered with",
            "Studio", PlayerTabs.labelFor(studio))
        assertEquals("a chain with no name at all is titled by its code",
            "4321", PlayerTabs.labelFor(PhoneChain(ip = "192.168.1.40", port = 8000, code = "4321", name = "")))
    }

    @Test
    fun `one code on two machines is two tabs, and each names its own machine`() {
        val pair = listOf(
            PhoneChain(ip = "192.168.1.20", port = 8000, code = "1234", name = "Front Room"),
            PhoneChain(ip = "192.168.1.30", port = 8000, code = "1234", name = "Kitchen"),
        )
        val chainTabs = PlayerTabs.tabsFor(pair).filterNot { it.isSearch }
        assertEquals("one code on two machines made one tab: " + chainTabs.map { it.key },
            2, chainTabs.size)
        assertEquals("Front Room", PlayerTabs.chainFor("192.168.1.20:8000:1234", pair)?.name)
        assertEquals("Kitchen", PlayerTabs.chainFor("192.168.1.30:8000:1234", pair)?.name)
    }

    @Test
    fun `a tab whose chain is gone names no chain, and the search tab names none`() {
        assertNull("a tab whose chain has been crossed off still names a chain",
            PlayerTabs.chainFor(front.key, listOf(kitchen)))
        assertNull(PlayerTabs.chainFor(null, chains))
        assertFalse("a null tab is the search tab", PlayerTabs.isSearch(null))
    }

    @Test
    fun `the search tab says what it is, now that the phone searches YouTube itself`() {
        val words = SearchTab.rows.joinToString(" ")
        assertTrue("the search tab does not say the phone asks YouTube itself: " + words,
            words.contains("YouTube"))
        assertTrue("the search tab does not say there is no PC and no yt-dlp: " + words,
            words.contains("no PC") && words.contains("no yt-dlp"))
        assertTrue("the search tab does not tell a person to press Search: " + words,
            words.contains("Search"))
        assertTrue("the search tab does not say the request shape is a push-able script: " + words,
            words.contains("adb push"))
    }

    @Test
    fun `the tabs come back in the order a drag put them in`() {
        val tabs = PlayerTabs.tabsFor(chains)
        // A person dragged the Kitchen tab to the front; the studio follows it and the tab the drag did not
        // name - Front Room - keeps its place behind what was dragged.
        val moved = PlayerTabs.orderedTabs(tabs, listOf(kitchen.key, studio.key))
        assertEquals("the tabs are not in the order the drag named: " + moved.map { it.label },
            listOf("Kitchen", "Studio", "Front Room", PlayerTabs.SEARCH_LABEL),
            moved.map { it.label })
        assertEquals("a tab was dropped by the reorder", tabs.size, moved.size)
    }

    @Test
    fun `an order that names no tab leaves the tabs as the cards lay them out`() {
        val tabs = PlayerTabs.tabsFor(chains)
        assertEquals("an empty drag order moved the tabs",
            tabs.map { it.key }, PlayerTabs.orderedTabs(tabs, emptyList()).map { it.key })
        // A tab that was in the saved order and is gone from the chain list is left out, and the chain
        // added since the last drag takes its default place behind what was dragged.
        val moved = PlayerTabs.orderedTabs(tabs, listOf("gone:8000:0000", kitchen.key))
        assertEquals("a stale key in the order made a tab, or the chain that was dragged did not come first",
            listOf("Kitchen", "Front Room", "Studio", PlayerTabs.SEARCH_LABEL),
            moved.map { it.label })
    }
}
