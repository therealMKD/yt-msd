// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The checks on a chain card's Wi-Fi press.
//
// A press that binds a chain is one yes or one no about the network this phone is standing on, and the whole
// of what a person is being asked to agree to is in the words they are asked in: which network, that it is the
// chain's timed syncs and not a pressed Force Sync that it gates, what a No leaves alone, and what a Replace
// forgets. Those are the things checked here, because they are the things the app cannot show it got right by
// drawing a dialog - and a check that a question names both networks is the only thing standing between this
// app and a person saying yes to a sentence that never told them which network it was about to throw away.
//
// `WifiBind` is windowless on purpose: none of this needs a window, a phone, or a network.
package mkd.ytmsd.phone

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiBindTest {

    @Test
    fun `an unbound chain is asked one yes or one no about the network this phone is standing on`() {
        val ask = WifiBind.pressFor("Front Room", "", "Kitchen", hasLeave = true) as WifiBind.Ask
        assertEquals("Sync Front Room on Kitchen only?", ask.title)
        assertTrue("the ask does not name the network it would bind to: " + ask.question,
            ask.question.contains("Kitchen"))
        assertTrue("the ask does not say what the network gates: " + ask.question,
            ask.question.contains("timed syncs"))
        assertTrue("the ask does not say a pressed Force Sync still runs: " + ask.question,
            ask.question.contains("Force Sync"))
        assertTrue("the ask does not say what a No leaves alone: " + ask.question,
            ask.question.contains("No changes nothing"))
        assertEquals("Bind", ask.yes)
        saysNothingAboutTyping("first bind", ask.title, ask.question)
    }

    @Test
    fun `a chain on another network is asked whether this one replaces it, with both names said`() {
        val ask = WifiBind.pressFor("Front Room", "Living Room", "Kitchen", hasLeave = true) as WifiBind.Ask
        assertEquals("Put Front Room on Kitchen instead of Living Room?", ask.title)
        assertTrue("the ask does not name the network it is on: " + ask.question,
            ask.question.contains("Living Room"))
        assertTrue("the ask does not name the network it would move to: " + ask.question,
            ask.question.contains("Kitchen"))
        assertTrue("the ask does not say the old network is forgotten: " + ask.question,
            ask.question.contains("forgets Living Room"))
        assertTrue("the ask does not say what a No leaves alone: " + ask.question,
            ask.question.contains("No leaves the chain on Living Room"))
        assertEquals("Replace", ask.yes)
        saysNothingAboutTyping("replacement", ask.title, ask.question)
    }

    @Test
    fun `a chain already on this network is told so, and is given nothing to say yes to`() {
        // Compared the way the gate compares them, because a chain bound to `kitchen` is on `Kitchen`.
        val said = WifiBind.pressFor("Front Room", "kitchen", "Kitchen", hasLeave = true) as WifiBind.Said
        assertEquals("Front Room is already on Kitchen", said.title)
        assertTrue("the sentence does not say there is nothing to change: " + said.message,
            said.message.contains("Nothing to change"))
        assertTrue("the sentence does not point at the press that takes the network off: " + said.message,
            said.message.contains(WifiBind.UNBIND_LABEL))
    }

    @Test
    fun `a phone that will not say its network's name is asked for its leave before the person is asked anything`() {
        // Bound or not: with no name there is no question to ask, and the phone is the one asked first.
        assertEquals(WifiBind.NeedsLeave, WifiBind.pressFor("Front Room", "", "", hasLeave = false))
        assertEquals(WifiBind.NeedsLeave, WifiBind.pressFor("Front Room", "Living Room", "", hasLeave = false))
    }

    @Test
    fun `a leave given and a name still nothing is said, and it says what the phone is short of`() {
        val said = WifiBind.pressFor("Front Room", "", "", hasLeave = true) as WifiBind.Said
        assertTrue("the sentence does not say the leave is not the missing thing: " + said.message,
            said.message.contains("leave it needs"))
        assertTrue("the sentence does not name the phone's own location: " + said.message,
            said.message.contains("location", ignoreCase = true))
        assertTrue("the sentence does not say to press again: " + said.message,
            said.message.contains("press again"))
        assertTrue("the sentence does not say the chain was left alone: " + said.message,
            said.message.contains("Nothing has changed"))
        assertFalse("a press with no name still offers a yes: " + said.message, said.message.contains("Yes"))
    }

    @Test
    fun `a phone told no about its Wi-Fi is answered with words, and with where the leave is given instead`() {
        val said = WifiBind.refused("Front Room")
        assertTrue("the sentence does not say whose chain is untouched: " + said.message,
            said.message.contains("Front Room is left exactly as it is"))
        assertTrue("the sentence does not say where the leave can be given instead: " + said.message,
            said.message.contains("Settings") && said.message.contains("Permissions"))
        assertTrue("the sentence does not say the app holds no location: " + said.message,
            said.message.contains("keeps no location"))
        assertTrue("the sentence does not say what the chain does meanwhile: " + said.message,
            said.message.contains("every network"))
        // The same heading as the other nameless answer, because it is the same fact about the phone.
        assertEquals((WifiBind.pressFor("Front Room", "", "", hasLeave = true) as WifiBind.Said).title, said.title)
    }

    @Test
    fun `the card's three presses are named here, and the sentence about no change names the take-off press`() {
        assertEquals("Bind Wi-Fi", WifiBind.BIND_LABEL)
        assertEquals("Rebind Wi-Fi", WifiBind.REBIND_LABEL)
        assertEquals("Unbind Wi-Fi", WifiBind.UNBIND_LABEL)
        // The sentence a chain already on this network says points at the take-off press by its caption, so the
        // caption cannot be changed out from under the sentence without this failing.
        assertTrue((WifiBind.pressFor("Front Room", "Kitchen", "Kitchen", true) as WifiBind.Said)
            .message.contains(WifiBind.UNBIND_LABEL))
    }

    @Test
    fun `the leave the press asks the phone for is a leave this app has declared`() {
        // Asked for on the press and never at install - but a permission the manifest does not carry is a box
        // the phone never puts up, and a window that waits on an answer that never comes.
        val manifest = File(sourceRoot(), "src/main/AndroidManifest.xml").readText()
        assertTrue(
            "the Wi-Fi press asks for a leave the manifest never declares",
            "android:name=\"android.permission.ACCESS_FINE_LOCATION\"" in manifest,
        )
    }

    @Test
    fun `the window asks in these words, and the box that typed a network's name is gone out of it`() {
        val window = File(sourceRoot(), "src/main/kotlin/mkd/ytmsd/phone/MainActivity.kt").readText()
        assertTrue("the card does not ask in this file's words", "WifiBind.pressFor" in window)
        assertTrue("the card's presses are not this file's captions",
            "WifiBind.BIND_LABEL" in window && "WifiBind.REBIND_LABEL" in window &&
                "WifiBind.UNBIND_LABEL" in window)
        // The ask that started this: a menu with a box in it, and a network's name to be typed into the box.
        for (gone in listOf("Wi-Fi network name", "promptWifi", "SSID manually", "Sync chain ")) {
            assertFalse("a way of typing a network's name is still in the window: $gone", window.contains(gone))
        }
    }

    /**
     * That a question is about a network the phone read, and not one a person is being invited to write. The
     * box went away because the box was the janky half of the ask, so nothing in the words a person reads may
     * ask them to put a name into anything.
     */
    private fun saysNothingAboutTyping(which: String, title: String, question: String) {
        for (typed in listOf("type", "enter", "manually", "box")) {
            assertFalse("$which still talks about putting a name in: $typed - $title $question",
                title.contains(typed, ignoreCase = true) || question.contains(typed, ignoreCase = true))
        }
    }

    /**
     * This module's own folder, from wherever the check happens to be run - Gradle puts a check's working
     * folder here and an editor usually puts it at the top of the tree, and a check that quietly skipped
     * reading a file because of that would be a check that passed on nothing.
     */
    private fun sourceRoot(): String {
        var folder: File? = File("").absoluteFile
        while (folder != null) {
            for (candidate in listOf("", "android/app")) {
                val root = File(folder, candidate)
                if (File(root, "src/main/AndroidManifest.xml").isFile) return root.absolutePath
            }
            folder = folder.parentFile
        }
        throw AssertionError("this module's source was not found above ${File("").absolutePath}")
    }
}
