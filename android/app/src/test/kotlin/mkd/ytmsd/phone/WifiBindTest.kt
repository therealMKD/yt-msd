// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The checks on a chain card's Wi-Fi press.
package mkd.ytmsd.phone

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiBindTest {

    /**
     * A press on a modern phone: its Wi-Fi on, and this app given the leave that Android wants for a
     * network's name. A check that wants a different phone - one with its Wi-Fi off, or one that files
     * the name under location - says so on the press it makes.
     */
    private fun press(chain: String, bound: String, network: String, hasLeave: Boolean = true): WifiBind.Press =
        WifiBind.pressFor(chain, bound, network, hasLeave, wifiOn = true, leave = WifiLeave.NEARBY)

    @Test
    fun `an unbound chain is asked one yes or one no about the network this phone is standing on`() {
        val ask = press("Front Room", "", "Kitchen") as WifiBind.Ask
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
        val ask = press("Front Room", "Living Room", "Kitchen") as WifiBind.Ask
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
        val said = press("Front Room", "kitchen", "Kitchen") as WifiBind.Said
        assertEquals("Front Room is already on Kitchen", said.title)
        assertTrue("the sentence does not say there is nothing to change: " + said.message,
            said.message.contains("Nothing to change"))
        assertTrue("the sentence does not point at the press that takes the network off: " + said.message,
            said.message.contains(WifiBind.UNBIND_LABEL))
    }

    @Test
    fun `a phone that will not say its network's name is asked for its leave before the person is asked anything`() {
        // Bound or not: with no name there is no question to ask, and the phone is the one asked first.
        assertEquals(WifiBind.NeedsLeave, press("Front Room", "", "", hasLeave = false))
        assertEquals(WifiBind.NeedsLeave, press("Front Room", "Living Room", "", hasLeave = false))
    }

    @Test
    fun `a leave given and a name still nothing is said, and an older phone is told the switch it files the name under`() {
        val said = WifiBind.pressFor(
            chainName = "Front Room", bound = "", network = "",
            hasLeave = true, wifiOn = true, leave = WifiLeave.LOCATION,
        ) as WifiBind.Said
        assertTrue("the sentence does not say the leave is not the missing thing: " + said.message,
            said.message.contains("leave it needs"))
        assertTrue("the sentence does not name the phone's own location: " + said.message,
            said.message.contains("location", ignoreCase = true))
        assertTrue("the sentence does not say to press again: " + said.message,
            said.message.contains("press again"))
        assertTrue("the sentence does not say the chain was left alone: " + said.message,
            said.message.contains("Nothing has changed"))
        assertFalse("a press with no name still offers a yes: " + said.message, said.message.contains("Yes"))
        assertFalse("an older phone is sent to a place its Settings has never heard of: " + said.message,
            said.message.contains("Nearby devices"))
    }

    @Test
    fun `a modern phone with the leave given and its Wi-Fi on is not blamed for a location switch it never needed`() {
        // The sentence this check exists for. A modern phone keeps a network's name under its nearby
        // devices and not under location at all, so telling a person to switch location on - while it is
        // already on - is a sentence that sends them somewhere that changes nothing.
        val said = press("Front Room", "", "") as WifiBind.Said
        assertTrue("the sentence does not say the leave is not the missing thing: " + said.message,
            said.message.contains("leave it needs"))
        assertTrue("the sentence does not say this phone's Wi-Fi is on: " + said.message,
            said.message.contains("Wi-Fi"))
        assertTrue("the sentence does not say to press again: " + said.message,
            said.message.contains("press again"))
        assertTrue("the sentence does not say the chain was left alone: " + said.message,
            said.message.contains("Nothing has changed"))
        assertFalse("a modern phone is blamed for a location switch it keeps no name under: " + said.message,
            said.message.contains("location", ignoreCase = true))
    }

    @Test
    fun `a phone with its Wi-Fi switched off is told to turn it on, and not asked about a permission`() {
        val said = WifiBind.pressFor(
            chainName = "Front Room", bound = "", network = "",
            hasLeave = true, wifiOn = false, leave = WifiLeave.NEARBY,
        ) as WifiBind.Said
        assertTrue("the sentence does not say the Wi-Fi is off: " + said.title,
            said.title.contains("Wi-Fi", ignoreCase = true) && said.title.contains("off", ignoreCase = true))
        assertTrue("the sentence does not say to turn the Wi-Fi on: " + said.message,
            said.message.contains("Wi-Fi", ignoreCase = true) && said.message.contains("on", ignoreCase = true))
        assertTrue("the sentence does not say to press again: " + said.message,
            said.message.contains("press again"))
        assertTrue("the sentence does not say the chain was left alone: " + said.message,
            said.message.contains("Nothing has changed"))
        // A switched-off radio is not a permission, and the person who is told about one wastes the trip.
        assertFalse("a Wi-Fi that is off is answered with a permission: " + said.message,
            said.message.contains("permission", ignoreCase = true) ||
                said.message.contains("leave", ignoreCase = true) ||
                said.message.contains("location", ignoreCase = true))
    }

    @Test
    fun `a phone told no about its Wi-Fi is answered with words, and with where the leave is given instead`() {
        val said = WifiBind.refused("Front Room", WifiLeave.NEARBY)
        assertTrue("the sentence does not say whose chain is untouched: " + said.message,
            said.message.contains("Front Room is left exactly as it is"))
        assertTrue("the sentence does not say where the leave can be given instead: " + said.message,
            said.message.contains("Settings") && said.message.contains("Permissions"))
        assertTrue("the sentence does not say the app keeps no record of where the phone is: " + said.message,
            said.message.contains("keeps no record"))
        assertTrue("the sentence does not say what the chain does meanwhile: " + said.message,
            said.message.contains("every network"))
        // The place named is the place this phone's Android keeps a network's name under, because a
        // person sent to the other one finds nothing to change.
        assertTrue("a modern phone is not sent to its nearby devices: " + said.message,
            said.message.contains(WifiLeave.NEARBY.settingsUnder))
        assertTrue("an older phone is sent to the same place: " +
                WifiBind.refused("Front Room", WifiLeave.LOCATION).message,
            WifiBind.refused("Front Room", WifiLeave.LOCATION).message
                .contains(WifiLeave.LOCATION.settingsUnder))
        // The same heading as the other nameless answer, because it is the same fact about the phone.
        assertEquals(press("Front Room", "", "").let { (it as WifiBind.Said).title }, said.title)
    }

    @Test
    fun `the card's three presses are named here, and the sentence about no change names the take-off press`() {
        assertEquals("Bind Wi-Fi", WifiBind.BIND_LABEL)
        assertEquals("Rebind Wi-Fi", WifiBind.REBIND_LABEL)
        assertEquals("Unbind Wi-Fi", WifiBind.UNBIND_LABEL)
        // The sentence a chain already on this network says points at the take-off press by its
        // caption, so the caption cannot be changed out from under the sentence without this failing.
        assertTrue((press("Front Room", "Kitchen", "Kitchen"))
            .let { (it as WifiBind.Said).message }.contains(WifiBind.UNBIND_LABEL))
    }

    @Test
    fun `every leave the press asks the phone for is declared, and location is not capped out of it`() {
        // Asked for on the press and never at install - but a permission the manifest does not carry is
        // a box the phone never puts up, and a window that waits on an answer that never comes. Both
        // leaves are declared, because which one a phone answers on belongs to that phone - and a modern
        // phone has been measured answering on neither until location was declared for it too.
        val manifest = File(sourceRoot(), "src/main/AndroidManifest.xml").readText()
        for (declared in listOf(
            "android.permission.NEARBY_WIFI_DEVICES",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_WIFI_STATE",
        )) {
            assertTrue("the Wi-Fi press asks for a leave the manifest never declares: $declared",
                "android:name=\"$declared\"" in manifest)
        }
        // The cap this half of the check exists for. `ACCESS_FINE_LOCATION` used to stop at Android 12,
        // which took the leave away from the app on install on exactly the phones that answer a network's
        // name with it: the phone was joined, its Wi-Fi was on, the nearby leave had been given, and both
        // calls that ask the name still said `<unknown ssid>`.
        val capped = Regex("ACCESS_FINE_LOCATION\"[^/>]*maxSdkVersion").find(manifest)
        assertNull("location is capped out of the phones that name a network with it: " + capped?.value,
            capped)
    }

    @Test
    fun `the window asks both leaves of a modern phone, in its own order, and location of an older one`() {
        val window = File(sourceRoot(), "src/main/kotlin/mkd/ytmsd/phone/MainActivity.kt").readText()
        for (asked in listOf("Manifest.permission.NEARBY_WIFI_DEVICES", "Manifest.permission.ACCESS_FINE_LOCATION")) {
            assertTrue("the window never asks for this leave: $asked", asked in window)
        }
        // A modern phone is asked for both leaves, the one that was measured answering first: the leave
        // the platform names was the one that was already given, and named nothing.
        val asked = Regex("buildList \\{[\\s\\S]{0,400}?}").find(window)?.value.orEmpty()
        assertTrue("the window does not ask both of a modern phone's leaves: $asked",
            "ACCESS_FINE_LOCATION" in asked && "NEARBY_WIFI_DEVICES" in asked)
        // The line that said which of these a phone answers on, kept so that the next phone which says
        // nothing is answered from its own mouth and not from a guess about the platform's docs.
        assertTrue("the window no longer writes what the phone answered about its network's name",
            "ssidReadoutForChecks()" in window)
        // The Wi-Fi being switched off is the other reason a phone has no name, and the window is what
        // asks the phone whether it is on (see PhoneSync.wifiIsOn).
        assertTrue("the window does not ask whether this phone's Wi-Fi is on", "wifiIsOn()" in window)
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
     * That a question is about a network the phone read, and not one a person is being invited to
     * write.
     * The box went away because the box was the janky half of the ask, so nothing in the words a
     * person reads may ask them to put a name into anything.
     */
    private fun saysNothingAboutTyping(which: String, title: String, question: String) {
        for (typed in listOf("type", "enter", "manually", "box")) {
            assertFalse("$which still talks about putting a name in: $typed - $title $question",
                title.contains(typed, ignoreCase = true) || question.contains(typed, ignoreCase = true))
        }
    }

    /**
     * This module's own folder, from wherever the check happens to be run - Gradle puts a check's
     * working folder here and an editor usually puts it at the top of the tree, and a check that quietly
     * skipped reading a file because of that would be a check that passed on nothing.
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
