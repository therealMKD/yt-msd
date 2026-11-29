// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
//
// The window, checked as a window. These are Robolectric checks - real framework views on this machine, the
// real activity, the real view-model, no phone - and what they hold the app to is the plan's UI rule: one
// screen, pages that replace each other, a bar that is never hidden, and a control that answers on the page
// it was pressed from.
package dev.ytmsd.phone

import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import dev.ytmsd.protocol.Protocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncPageTest {

    private fun opened(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().also { it.visible() }.get()

    /** Let the posted work run, which is the only way a Robolectric window is a window. */
    private fun settle() {
        repeat(4) {
            shadowOf(android.os.Looper.getMainLooper()).runToEndOfTasks()
        }
    }

    private fun captions(page: View): List<String> =
        page.tree().filterIsInstance<Button>().map { it.text.toString() }

    private fun button(page: View, caption: String): Button {
        val found = page.tree().filterIsInstance<Button>()
        return found.firstOrNull { it.text.toString() == caption }
            ?: throw AssertionError("no $caption press on this page; it has " + found.map { it.text.toString() })
    }

    private fun box(page: View, hint: String): EditText =
        page.tree().filterIsInstance<EditText>().first { it.hint.toString() == hint }

    @Test
    fun `the app opens on the player page with the other three pages put away`() {
        val activity = opened()
        settle()
        assertEquals(View.VISIBLE, activity.playerPage.visibility)
        // GONE and not INVISIBLE: a page that is merely invisible still takes the space, so the file list
        // would be sharing a screen with a chain list a person is not looking at.
        assertEquals(View.GONE, activity.syncPage.visibility)
        assertEquals(View.GONE, activity.addChainPage.visibility)
        assertEquals(View.GONE, activity.settingsPage.visibility)
        assertTrue(captions(activity.playerPage).contains("Take"))
        assertTrue(activity.playerPage.tree().filterIsInstance<Playbar>().isNotEmpty())
    }

    @Test
    fun `a chain's every control is on its card, and the presses are the ones the plan names`() {
        val activity = opened()
        settle()
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        activity.syncButton.performClick()
        settle()
        // The presses a chain has on a phone: Force Sync, Pause Sync, Bind Wi-Fi, and the card's own ✕.
        assertTrue(captions(activity.syncPage).containsAll(
            listOf("Force Sync", "Pause Sync", "Bind Wi-Fi", "\u2715", "Add Chain")))
        // The Settings press is on the player's header, where a person who is not looking at a chain list
        // can reach it.
        assertTrue(captions(activity.playerPage).contains("Settings"))
        // The plan's subtractions, said by their absence: no Clear, no Forget host, no Sync Now, no Pair.
        for (gone in listOf("Clear", "Forget host", "Sync Now", "Pair", "Back")) {
            assertFalse("the $gone press is still on the sync page", captions(activity.syncPage).contains(gone))
        }
        // The port a chain is reached on is shown on its card and never typed.
        assertTrue(activity.syncPage.tree().filterIsInstance<EditText>().isEmpty())
        assertTrue("the card does not read its own rows: " + activity.syncPage.tree()
            .filterIsInstance<TextView>().map { it.text.toString() },
            activity.syncPage.tree().filterIsInstance<TextView>()
                .any { it.text.toString().startsWith("Host: 192.168.1.20:") })
    }

    @Test
    fun `Add Chain carries a name, a code, a Scan, an address and Connect, and no port box`() {
        val activity = opened()
        settle()
        activity.syncButton.performClick()
        settle()
        button(activity.syncPage, "Add Chain").performClick()
        settle()
        assertEquals(View.VISIBLE, activity.addChainPage.visibility)
        assertTrue(captions(activity.addChainPage).containsAll(listOf("Scan", "Connect")))
        box(activity.addChainPage, "Sync code")
        box(activity.addChainPage, "Host IP")
        assertTrue(activity.addChainPage.tree().filterIsInstance<EditText>()
            .none { it.hint.toString().equals("Port", ignoreCase = true) })
        assertEquals(View.GONE, activity.syncPage.visibility)
    }

    @Test
    fun `Settings carries the interval and the shape, and the box starts at the number saved`() {
        val activity = opened()
        settle()
        activity.syncButton.performClick()
        settle()
        activity.settingsButton.performClick()
        settle()
        assertEquals(View.VISIBLE, activity.settingsPage.visibility)
        assertEquals(activity.model.intervalMinutes.value, activity.shownIntervalMinutes())
        assertTrue(captions(activity.settingsPage).containsAll(listOf("Full copy", "128k copies", "96k copies")))
        assertEquals(ChainSync.QUALITIES.size, listOf("Full copy", "128k copies", "96k copies").size)
    }

    @Test
    fun `the phone's own back press walks the pages in the plan's order`() {
        val activity = opened()
        settle()
        // Settings is a page a back press leaves for the player.
        activity.syncButton.performClick()
        settle()
        activity.settingsButton.performClick()
        settle()
        activity.onBackPressed()
        settle()
        assertEquals(View.VISIBLE, activity.playerPage.visibility)
        assertEquals(View.GONE, activity.settingsPage.visibility)
        assertFalse(activity.isFinishing)

        // Add Chain goes back to Sync, and not out of the app: a back press in the middle of a scan used to
        // leave the app with the chain list it had spent seconds collecting.
        activity.syncButton.performClick()
        settle()
        button(activity.syncPage, "Add Chain").performClick()
        settle()
        activity.onBackPressed()
        settle()
        assertEquals(View.VISIBLE, activity.syncPage.visibility)
        assertEquals(View.GONE, activity.addChainPage.visibility)
        assertFalse(activity.isFinishing)

        // Sync goes to the player, and the player is the page a back press leaves the app from.
        activity.onBackPressed()
        settle()
        assertEquals(View.VISIBLE, activity.playerPage.visibility)
    }

    @Test
    fun `every page answers on its own line, and every line says the same thing`() {
        val activity = opened()
        settle()
        // One voice, four pages: a person who pressed Scan is not reading an answer on a page they are not
        // looking at, and a page with no line of its own has no answer to read at all.
        for (line in listOf(activity.statusLine, activity.syncStatusLine,
                            activity.addChainStatusLine, activity.settingsStatusLine)) {
            assertEquals(activity.statusLine.text.toString(), line.text.toString())
        }
    }

    @Test
    fun `the lists are weighted children of their own page, which is the no-scroll-view rule`() {
        val activity = opened()
        settle()
        for (page in listOf(activity.playerPage, activity.addChainPage)) {
            val listView = page.tree().filterIsInstance<ListView>().single()
            val params = listView.layoutParams as LinearLayout.LayoutParams
            // A list given a share of the screen lays out its own rows and scrolls itself. A list inside a
            // scroll view is measured with no height limit at all - the "two lines tall" window this app
            // first shipped with.
            assertEquals(0, params.height)
            assertTrue(params.weight > 0f)
            var parent: View? = listView.parent as? View
            while (parent != null) {
                assertFalse(parent is ScrollView)
                parent = parent.parent as? View
            }
        }
    }

    @Test
    fun `the presses that move between pages are wired and named for a screen reader`() {
        val activity = opened()
        settle()
        assertTrue(activity.syncButton.hasOnClickListeners())
        assertEquals("Sync", activity.syncButton.contentDescription.toString())
        activity.syncButton.performClick()
        settle()
        val add = button(activity.syncPage, "Add Chain")
        assertTrue(add.hasOnClickListeners())
        assertEquals("Add Chain", add.contentDescription.toString())
    }

    @Test
    fun `a page switch keeps the chain cards the store had, which is why a switch is a visibility change`() {
        val activity = opened()
        settle()
        activity.syncButton.performClick()
        settle()
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        settle()
        assertEquals(1, activity.chainCardCountForTest())

        // The chain is on the phone, no scan is running, and the card survives the walk out and back - the
        // reason a page switch is a visibility change and not a rebuilt window.
        button(activity.syncPage, "Add Chain").performClick()
        settle()
        activity.onBackPressed()
        settle()
        assertEquals(1, activity.chainCardCountForTest())
    }

    @Test
    fun `the bar is on the screen with nothing playing, in both orders the pages are visited in`() {
        val activity = opened()
        settle()
        assertEquals(View.VISIBLE, activity.playerPage.tree().filterIsInstance<Playbar>().single().visibility)
        // The ticker keeps painting behind the sync page, so coming back shows the live place in the file.
        activity.syncButton.performClick()
        settle()
        activity.onBackPressed()
        settle()
        val bar = activity.playerPage.tree().filterIsInstance<Playbar>().single()
        assertEquals(View.VISIBLE, bar.visibility)
        assertEquals(activity.playerPage.childCount - 1, activity.playerPage.indexOfChild(bar))
    }
}

/**
 * Every view under a view, top to bottom, left to right, with the view itself last.
 *
 * Children belong to a `ViewGroup` and not to a `View`, which is the reason the walk is written on the group
 * and entered from a view.
 */
private fun ViewGroup.everyone(): List<View> {
    val below = ArrayList<View>()
    for (index in 0 until childCount) {
        val child = getChildAt(index)
        if (child is ViewGroup) below.addAll(child.everyone()) else below.add(child)
    }
    below.add(this)
    return below
}

private fun View.tree(): List<View> = if (this is ViewGroup) everyone() else listOf(this)


