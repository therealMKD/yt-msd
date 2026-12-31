// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The window, checked as a window. These are Robolectric checks - real framework views on this machine, the
// real activity, the real view-model, no phone - and what they hold the app to is the plan's UI rule: one
// screen, pages that replace each other, a bar that is never hidden, and a control that answers on the page
// it was pressed from.
package mkd.ytmsd.phone

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import dev.ytmsd.protocol.Protocol
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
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

    /**
     * Every check starts on a phone that has never played.
     *
     * The Settings page speaks of the shuffle and of the playback notification, and both belong to the phone
     * and not to the window - a check that did not clear them would start on the answer the check before it
     * left behind.
     */
    @Before
    fun startOnAnIdlePhone() {
        PhonePlayback.resetForChecks()
    }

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

    /**
     * What a page's presses are named, reading a press's caption and, when it carries a drawn icon and no
     * word, the word it carries for a screen reader.
     *
     * The Settings press is the desktop's gear: it draws a cog and carries the word in `contentDescription`
     * and not in its text, because Segoe MDL2 Assets - the font Qt draws the gear from - is not on Android.
     * A check that asks "is the Settings press on this page" asks for the press's name, and the gear button's
     * name is its `contentDescription`.
     */
    private fun pressNames(page: View): List<String> =
        page.tree().filterIsInstance<Button>().map {
            if (it.text.isNotEmpty()) it.text.toString() else it.contentDescription?.toString().orEmpty()
        }

    private fun button(page: View, caption: String): Button {
        val found = page.tree().filterIsInstance<Button>()
        return found.firstOrNull { it.text.toString() == caption }
            ?: throw AssertionError("no $caption press on this page; it has " + found.map { it.text.toString() })
    }

    private fun box(page: View, hint: String): EditText =
        page.tree().filterIsInstance<EditText>().first { it.hint.toString() == hint }

    /**
     * The shape control of a page, found by the name it carries for a screen reader.
     *
     * A shape is a choice of three, and a phone's page that offers three choices in three buttons is a page
     * that needs three taps to find the one the person wants. Both the card and the Add Chain page answer
     * with a `Spinner`, which names the chosen shape in its closed state - so a check that wants to know
     * what shapes a page offers, and which one it is standing on, reads a spinner and not a row of buttons.
     */
    private fun shapeControl(page: View, contentDescription: String): Spinner =
        page.tree().filterIsInstance<Spinner>()
            .firstOrNull { it.contentDescription?.toString() == contentDescription }
            ?: throw AssertionError("no shape control named '$contentDescription' on this page; it has " +
                page.tree().filterIsInstance<Spinner>().map { it.contentDescription.toString() })

    /** The shapes a shape control offers, in the order it lays them out. */
    private fun shapeChoices(control: Spinner): List<String> =
        (0 until control.adapter.count).map { control.adapter.getItem(it).toString() }

    /** The shape a shape control is standing on. */
    private fun shapeChosen(control: Spinner): String =
        control.adapter.getItem(control.selectedItemPosition).toString()

    /**
     * The shape control, pressed to [label] - open it, pick the line. The window's own listener is what a
     * pick runs on a phone, and it is what runs here.
     */
    private fun pressShape(control: Spinner, label: String) {
        val index = shapeChoices(control).indexOf(label)
        if (index < 0) {
            throw AssertionError("the shape control does not offer $label; it offers " + shapeChoices(control))
        }
        control.setSelection(index)
        control.onItemSelectedListener?.onItemSelected(control, null, index, index.toLong())
    }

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
        // No `Take` press on the player page. The press that takes a file and plays it is the second tap on
        // its row, in the list, where a person's finger already is.
        assertTrue(captions(activity.playerPage).none { it == "Take" })
        assertTrue(activity.playerPage.tree().filterIsInstance<Playbar>().isNotEmpty())
    }

    @Test
    fun `a chain's every control is on its card, and the presses are the ones the plan names`() {
        val activity = opened()
        settle()
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        activity.syncButton.performClick()
        settle()
        // The presses a chain has on a phone: Force Sync, Pause Sync, Bind Wi-Fi, the card's own ✕. The
        // page's own presses are Cancel Sync, the one that stops what is running, and Add Chain. The shape
        // the chain's files are kept in is not a press among them: it is the card's dropdown, below them.
        assertTrue(captions(activity.syncPage).containsAll(
            listOf("Force Sync", "Pause Sync", "Bind Wi-Fi", "\u2715", "Add Chain", "Cancel Sync")))
        val shape = shapeControl(activity.syncPage, "Copy size for Front Room")
        assertTrue("the card's shape control does not offer the shapes a chain's files are kept in: " +
            shapeChoices(shape), shapeChoices(shape).containsAll(listOf("Full copy", "128k copies", "96k copies")))
        // A chain made without touching the shape starts on the smallest copy the wire names, so a card whose
        // person never chose is a card that asked for 96k. The order the control offers is still the wire's,
        // with the full copy first as a line to choose.
        assertEquals("the card's shape control does not say the shape its chain is keeping",
            "96k copies", shapeChosen(shape))

        // The Settings press is on the player's header, where a person who is not looking at a chain list
        // can reach it. It is the desktop's gear - a drawn cog with the word in its `contentDescription`,
        // because the gear's font is not on Android - so its name is read from the press's name, not its
        // caption.
        assertTrue(pressNames(activity.playerPage).contains("Settings"))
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
    fun `a chain's Wi-Fi presses are one ask and a take-off press, and the take-off press is only on a bound chain`() {
        val activity = opened()
        settle()
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        activity.syncButton.performClick()
        settle()
        val chain = activity.model.chains.value.first()
        // Unbound, a chain carries the ask and nothing else. There is no box on the page to type a network's
        // name into - the network a chain is bound to is the one the phone is standing on when the press is
        // made, and the phone is the one asked to say it (see `WifiBind`).
        assertTrue("an unbound chain's card does not carry the bind press: " + captions(activity.syncPage),
            WifiBind.BIND_LABEL in captions(activity.syncPage))
        assertFalse("an unbound chain's card carries the take-off press already",
            WifiBind.UNBIND_LABEL in captions(activity.syncPage))

        // Bound - which is the ask having been said yes to, and the view model writing the name the phone read
        // onto the record. A card is built from the record and so redraws itself: the same press is now the
        // replace question, and the press that takes the network off has shown up beside it.
        activity.model.bindWifi(chain, "Kitchen")
        assertTrue("a bound chain's card does not carry the take-off press: " + captions(activity.syncPage),
            waits(4000) {
                val now = captions(activity.syncPage)
                WifiBind.UNBIND_LABEL in now && WifiBind.REBIND_LABEL in now
            })
        assertTrue("the card does not say the network it is bound to: " +
            activity.syncPage.tree().filterIsInstance<TextView>().map { it.text.toString() },
            activity.syncPage.tree().filterIsInstance<TextView>()
                .any { it.text.toString().contains("Wi-Fi: Kitchen") })

        // The take-off press, pressed: the network comes off the chain, and the card is the unbound card again.
        button(activity.syncPage, WifiBind.UNBIND_LABEL).performClick()
        assertTrue("the take-off press left the chain bound", waits(4000) {
            activity.model.chains.value.first { it.key == chain.key }.wifiSsid.isEmpty()
        })
        assertTrue("the card did not go back to the one press an unbound chain carries: " +
            captions(activity.syncPage),
            waits(4000) {
                val now = captions(activity.syncPage)
                WifiBind.BIND_LABEL in now && WifiBind.UNBIND_LABEL !in now && WifiBind.REBIND_LABEL !in now
            })
    }

    @Test
    fun `Add Chain carries a name, a code, a Scan, an address, the shape it will keep, and Connect, and no port box`() {
        val activity = opened()
        settle()
        activity.syncButton.performClick()
        settle()
        button(activity.syncPage, "Add Chain").performClick()
        settle()
        assertEquals(View.VISIBLE, activity.addChainPage.visibility)
        assertTrue(captions(activity.addChainPage).containsAll(listOf("Scan", "Connect")))
        // The shape the chain will keep is a dropdown, named for a screen reader, offering the three shapes
        // and standing on the one the page is about to make the chain with.
        val shape = shapeControl(activity.addChainPage, "Copy size for the new chain")
        assertTrue("the Add Chain shape control does not offer the shapes: " + shapeChoices(shape),
            shapeChoices(shape).containsAll(listOf("Full copy", "128k copies", "96k copies")))
        assertEquals("the Add Chain shape control does not say the shape the page is standing on",
            "96k copies", shapeChosen(shape))
        box(activity.addChainPage, "Sync code")
        box(activity.addChainPage, "Host IP")
        // The page's order is the order a chain is made in: its name, its code and the Scan beside it, the
        // copy size it will keep, the address, and the press that makes it - and only then the list of machines
        // a scan answered, which fills those boxes in rather than standing between them. The address used to be
        // the page's next-to-last member, under a list of machines, and the press below it.
        val page = activity.addChainPage
        assertTrue("the Host IP box is not a member of the page it is on",
            page.indexOfChild(activity.hostIpBox) >= 0)
        assertTrue("the Host IP box is not above the list a scan answers: " +
                page.tree().map { it.javaClass.simpleName },
            page.indexOfChild(activity.hostIpBox) < page.indexOfChild(activity.foundList))
        val connectIndex = (0 until page.childCount).firstOrNull { index ->
            (page.getChildAt(index) as? Button)?.text?.toString() == "Connect"
        } ?: -1
        assertTrue("the Connect press is not under the address box it reads: " +
                page.tree().map { it.javaClass.simpleName }, connectIndex > page.indexOfChild(activity.hostIpBox))
        assertTrue("the list a scan answers is not the page's last member",
            page.indexOfChild(activity.foundList) == page.childCount - 1)
        assertTrue(activity.addChainPage.tree().filterIsInstance<EditText>()
            .none { it.hint.toString().equals("Port", ignoreCase = true) })
        // The page says which shape the chain is being made with, and the shape control is the press that
        // answers it: a chain made here is on a shape from its first sync.
        val said = activity.addChainPage.tree().filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue("the page does not say the shape it is about to make the chain with: " + said,
            said.any { it.startsWith("Files on the phone:") })
        pressShape(shape, "96k copies")
        settle()
        assertEquals("the shape line did not answer the press",
            "Files on the phone: 96k copies",
            activity.addChainPage.tree().filterIsInstance<TextView>()
                .first { it.text.toString().startsWith("Files on the phone:") }.text.toString())
        assertEquals("the shape control did not stay standing on the shape that was picked",
            "96k copies", shapeChosen(shape))
        assertEquals(View.GONE, activity.syncPage.visibility)
    }


    @Test
    fun `Settings carries the interval, developer mode, and no shape, because the shape is a chain's own choice`() {
        val activity = opened()
        settle()
        activity.syncButton.performClick()
        settle()
        activity.settingsButton.performClick()
        settle()
        assertEquals(View.VISIBLE, activity.settingsPage.visibility)
        assertEquals(activity.model.intervalMinutes.value, activity.shownIntervalMinutes())
        // Developer mode is the phone's own answer and so is on the page the phone's own settings are on: off
        // for a person who has never pressed it, and pressed - not typed - like every other control here.
        assertFalse("the app ships with developer mode on", activity.shownDeveloperMode())
        assertTrue("the Settings page has no developer mode tick to press: " +
            activity.settingsPage.tree().size,
            activity.settingsPage.tree().any { it === activity.developerBox })
        assertEquals("the tick is not named for a screen reader: " + activity.developerBox.contentDescription,
            "Developer mode", activity.developerBox.contentDescription.toString())
        // The page carries the tick and says nothing about it. A person who has never heard of developer mode
        // is a person who will never press it, and a paragraph about it on the page they open to set the
        // interval is the app explaining its own plumbing to a listener.
        val said = activity.settingsPage.tree().filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue("the Settings page explains the tick to the person who does not need it: " + said,
            said.none { it.startsWith("Developer mode.") })
        assertTrue("the Settings page does not say which side its ticks are standing on: " + said,
            said.any {
                it.startsWith("Sync ") &&
                    it.contains("Developer mode Off.") &&
                    it.contains("Shuffle across tabs off.") &&
                    it.contains("Playback notification shown.") &&
                    it.contains("Album art kept.") &&
                    it.endsWith("Car play off.")
            })
        // The car's switch stands off for a phone that has never been asked, says so under itself, and asks no
        // question about cars until it is pressed on: the list of paired devices is the phone's Bluetooth asked
        // about, and a page a person opened to read the sync interval has no business asking it.
        assertFalse("the app ships willing to start playing for a car", activity.shownCarPlay())
        assertTrue("the car's switch does not say which side it stands on: " + said,
            said.any { it.startsWith("off - the car") })
        assertEquals("the page asks about cars with the switch off: " + activity.carChoiceWordsForChecks(),
            emptyList<String>(), activity.carChoiceWordsForChecks())
        for (shape in listOf("Full copy", "128k copies", "96k copies")) {
            assertFalse("the $shape press is on the Settings page, where one press would set every chain " +
                "the phone is joined to", captions(activity.settingsPage).contains(shape))
        }
        // The shapes are where the chain is: on its card, as its own dropdown.
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        activity.syncButton.performClick()
        settle()
        assertTrue("the card has no shape control offering the shapes it can keep: " +
            shapeChoices(shapeControl(activity.syncPage, "Copy size for Front Room")),
            shapeChoices(shapeControl(activity.syncPage, "Copy size for Front Room"))
                .containsAll(listOf("Full copy", "128k copies", "96k copies")))
    }

    @Test
    fun `the shape pressed on a card is that chain's shape, and the chain not pressed keeps its own`() {
        val activity = opened()
        settle()
        // The newest chain is made on the shape a chain starts with now - the smallest copy the wire names -
        // and the one under it is put on the full copy by hand, so the two cards are two shapes and one press
        // moves one of them. Two chains are two PCs' folders, and the phone is free to keep one of them at
        // 128k and the other at the full copy - which is the whole reason the shapes are not in Settings.
        activity.addChainForTest("Front Room", "192.168.1.20", "1234", Protocol.PULL_PROFILE_RAW)
        activity.addChainForTest("Kitchen", "192.168.1.30", "4321")
        activity.syncButton.performClick()
        settle()

        // The newest chain's card is the first card, so the first shape control on the page is that card's.
        pressShape(shapeControl(activity.syncPage, "Copy size for " + activity.model.chains.value.first().name),
            "128k copies")
        settle()
        val chains = activity.model.chains.value
        assertEquals("the card that was pressed did not take the shape it was pressed to",
            Protocol.PULL_PROFILE_128K, chains.first().quality)
        assertEquals("the chain that was not pressed moved off the shape it was keeping",
            Protocol.PULL_PROFILE_RAW, chains.last().quality)
        assertTrue("the card does not say the shape it is on: " +
            shapeChosen(shapeControl(activity.syncPage, "Copy size for " + chains.first().name)),
            shapeChosen(shapeControl(activity.syncPage, "Copy size for " + chains.first().name)) == "128k copies")
        assertTrue("the card does not say the shape it is on: " +
            activity.syncPage.tree().filterIsInstance<TextView>().map { it.text.toString() },
            activity.syncPage.tree().filterIsInstance<TextView>()
                .any { it.text.toString().contains("128k copies + Mirror") })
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
        activity.pressBackForChecks()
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
        activity.pressBackForChecks()
        settle()
        assertEquals(View.VISIBLE, activity.syncPage.visibility)
        assertEquals(View.GONE, activity.addChainPage.visibility)
        assertFalse(activity.isFinishing)

        // Sync goes to the player, and the player is the page a back press leaves the app from.
        activity.pressBackForChecks()
        settle()
        assertEquals(View.VISIBLE, activity.playerPage.visibility)
    }

    @Test
    fun `a back press finds the search field open, closes it, and leaves on the press after`() {
        val activity = opened()
        settle()
        activity.searchButton.performClick()
        settle()
        assertEquals(View.VISIBLE, activity.searchRow.visibility)
        assertTrue(
            "the search field is one line, so the keyboard's own action key is the field's search action " +
                "and not a newline the field swallows",
            activity.searchField.isSingleLine,
        )

        // A back press that found the search row open and took the app out ended the search by ending the
        // app. The press closes the search and stays on the player, with the words the person typed left in
        // the field to type over.
        activity.pressBackForChecks()
        settle()
        assertEquals(View.GONE, activity.searchRow.visibility)
        assertEquals(View.VISIBLE, activity.playerPage.visibility)
        assertFalse(activity.isFinishing)

        // The press after it is the press with nothing left to close, and that is the press that leaves.
        activity.pressBackForChecks()
        settle()
        assertTrue(activity.isFinishing)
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

    /**
     * The line the Sync page writes its note about waiting chains on.
     *
     * It is a line of its own and not the status line, because a sync paints that line again with every file
     * it lands - and a note about a wait that is painted over in a second is a note nobody reads. With
     * nothing waiting, the line is not on the screen at all: a phone with one chain owes a person an empty
     * line they have to wonder about.
     */
    @Test
    fun `the Sync page carries the note for the chains waiting behind the one that is syncing`() {
        val activity = opened()
        settle()
        activity.syncButton.performClick()
        settle()

        assertEquals("a phone with nothing queued says something about a queue",
            View.GONE, activity.syncQueuedLine.visibility)
        assertEquals("", activity.syncQueuedLine.text.toString())

        // Under the status line and above the cards: the two things a person watching a sync are already
        // looking at, which is where a note about which chain is next belongs.
        val page = activity.syncQueuedLine.parent
        assertSame("the queue's note is not a line of the Sync page", activity.syncPage, page)
        val column = page as ViewGroup
        val at = column.indexOfChild(activity.syncQueuedLine)
        assertSame("the note is not the line under the Sync page's status",
            activity.syncStatusLine, column.getChildAt(at - 1))
        assertSame("the note is not the line above the chain cards",
            activity.chainCards.parent, column.getChildAt(at + 1))
    }

    @Test
    fun `a row of the player's list names the recording at 18 sp, and its length stays at 12 sp`() {
        val activity = opened()
        settle()
        activity.trackAdapter.add(TrackRow("Ain't In LA", "3:12"))
        val row = activity.trackAdapter.getView(0, null, activity.trackList) as ViewGroup
        val label = row.findViewById<TextView>(TrackRowAdapter.LABEL_ID)
        val duration = row.findViewById<TextView>(TrackRowAdapter.DURATION_ID)
        val sp = activity.resources.displayMetrics.scaledDensity
        assertEquals("the row's name is not written at 18 sp", 18f, label.textSize / sp, 0.01f)
        assertEquals("the length at the row's right end moved off the size it is written at",
            12f, duration.textSize / sp, 0.01f)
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

        // The Sync page's own presses, left to right: the press that orders every chain this phone follows to
        // sync, the press that stops what is running, and the press that adds what comes next.
        val all = button(activity.syncPage, "Sync All")
        assertTrue(all.hasOnClickListeners())
        assertEquals("Sync All", all.contentDescription.toString())
        val cancel = button(activity.syncPage, "Cancel Sync")
        assertTrue(cancel.hasOnClickListeners())
        assertEquals("Cancel Sync", cancel.contentDescription.toString())
        assertEquals("the Sync page's header presses, left to right: " +
            activity.syncHeaderPressesForTest(), listOf("Sync All", "Cancel Sync", "Add Chain"),
            activity.syncHeaderPressesForTest())
    }

    /**
     * The number of syncs this phone has been ordered to run, once it stops ordering them.
     *
     * Adding a chain runs that chain's first sync on the phone's worker, and a connection nothing answers is
     * refused quickly but not instantly. The count going still is the fact a check that counts presses needs;
     * how long one socket takes to be refused is not something a check should guess at.
     */
    private fun orderedSyncsWhenStill(activity: MainActivity): Int {
        var count = activity.model.syncOrdersForChecks().size
        var still = 0
        val until = System.currentTimeMillis() + 30_000L
        while (still < 6 && System.currentTimeMillis() < until) {
            settle()
            Thread.sleep(250L)
            val now = activity.model.syncOrdersForChecks().size
            still = if (now == count) still + 1 else 0
            count = now
        }
        return count
    }

    /** Wait up to [millis] for the phone's worker to have said whether it ordered a sync. */
    private fun waits(millis: Long, condition: () -> Boolean): Boolean {
        val until = System.currentTimeMillis() + millis
        while (System.currentTimeMillis() < until) {
            if (condition()) return true
            settle()
            Thread.sleep(100L)
        }
        return condition()
    }

    @Test
    fun `one press on the header's Sync opens the page, and a second inside the window orders every chain`() {
        val activity = opened()
        settle()
        // The phone's own timer is off for the whole check: a timed pass that lands in the middle of a count
        // is a sync nobody pressed.
        activity.model.setInterval(0)
        // Both addresses are ones nothing here answers, and the port is the protocol's own, so the sync each
        // add runs is refused in a breath - which is what lets this check count what a press ordered.
        activity.addChainForTest("Front Room", "127.0.0.1", "1234")
        activity.addChainForTest("Kitchen", "127.0.0.1", "4321")
        val orderedBefore = orderedSyncsWhenStill(activity)
        // The window a pair of presses is measured against is held still, which is the only way a check gets
        // both halves of a pair, and the hesitation after it, on one clock.
        activity.tapClockForChecks = { 1_000L }

        // Once: the page, and no chain ordered. A press that opened the page and woke every radio on the way
        // to looking at cards is a press nobody would press to find out what is happening.
        activity.syncButton.performClick()
        settle()
        assertEquals("the first press did not open the Sync page", View.VISIBLE, activity.syncPage.visibility)
        assertEquals("one press on the header's Sync ordered chains",
            orderedBefore, activity.model.syncOrdersForChecks().size)

        // Twice, inside the window: both chains are ordered, and the page stays open because the page is where
        // the answer to "did they all start" lives. The count is read rather than the status line because a
        // chain nothing answers writes its own failure over whatever the press said, and which of the two is
        // on the screen is a race no check should have to win.
        activity.syncButton.performClick()
        val orderedByPair = orderedBefore + 2
        assertTrue("the pair of presses did not order both chains this phone follows: " +
                activity.model.status.value.text,
            waits(20_000) { activity.model.syncOrdersForChecks().size >= orderedByPair })
        assertEquals("the page closed on the way to ordering every chain",
            View.VISIBLE, activity.syncPage.visibility)

        // And the press after the pair is a single press again: the pair was spent when it ordered the chains,
        // so a third press does not start the same two chains over again. The moment given here is the moment
        // a wrongly ordered sync would have needed to appear in the count.
        activity.syncButton.performClick()
        assertTrue("a third press ordered the chains again",
            waits(1_500) { activity.model.syncOrdersForChecks().size > orderedByPair }.not())
        assertEquals("a third press ordered the chains again",
            orderedByPair, activity.model.syncOrdersForChecks().size)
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
        activity.pressBackForChecks()
        settle()
        assertEquals(1, activity.chainCardCountForTest())
    }

    @Test
    fun `the bar is on the screen with nothing playing, in both orders the pages are visited in`() {
        val activity = opened()
        settle()
        // The bar is the chain tab's, always on the screen; the YouTube tab hides its controls until a search
        // answers with results (see PlaybarTest), so a chain is on the player page for this.
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        settle()
        activity.showTabForTest(activity.model.tabs.value.first().key)
        settle()
        assertEquals(View.VISIBLE, activity.playerPage.tree().filterIsInstance<Playbar>().single().visibility)
        // The ticker keeps painting behind the sync page, so coming back shows the live place in the file.
        activity.syncButton.performClick()
        settle()
        activity.pressBackForChecks()
        settle()
        val bar = activity.playerPage.tree().filterIsInstance<Playbar>().single()
        assertEquals(View.VISIBLE, bar.visibility)
        assertEquals(activity.playerPage.childCount - 1, activity.playerPage.indexOfChild(bar))
    }

    @Test
    fun `the player's tabs are one per chain, and the YouTube search tab beside them`() {
        val activity = opened()
        settle()
        // The tabs are chains, so a phone with no chains has the one tab that is not a chain.
        assertEquals(listOf("YouTube search"), activity.tabCaptionsForTest())

        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        activity.addChainForTest("Kitchen", "192.168.1.30", "4321")
        settle()
        assertEquals(
            "the player's tabs are not one per chain with the search tab second: " + activity.tabCaptionsForTest(),
            listOf("Kitchen", "YouTube search", "Front Room"),
            activity.tabCaptionsForTest(),
        )

        // The tabs sit under the status area, where a person looking at the player is already looking, and
        // above the list of songs they are the tabs of. The tab strip is inside the tab row (the strip plus
        // the search press), so the row is the page's child that sits between the status line and the list.
        val page = activity.playerPage
        val status = page.indexOfChild(activity.statusLine)
        val tabs = page.indexOfChild(activity.tabStrip.parent as View)
        val list = page.indexOfChild(activity.trackList)
        assertTrue("the tabs are not under the status line: $status then $tabs", status < tabs)
        assertTrue("the tabs are not above the songs: $tabs then $list", tabs < list)
    }

    @Test
    fun `a chain's tab shows that chain's songs, and only its songs`() {
        val activity = opened()
        settle()
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        activity.addChainForTest("Kitchen", "192.168.1.30", "4321")
        settle()
        val front = activity.model.chains.value.first { it.name == "Front Room" }
        val kitchen = activity.model.chains.value.first { it.name == "Kitchen" }
        for ((chain, name) in listOf(front to "one.mp3", kitchen to "two.mp3")) {
            val folder = folderOf(activity, chain)
            folder.mkdirs()
            File(folder, name).writeBytes(ByteArray(1_024))
        }
        activity.model.selectTab(kitchen.key)
        settle()
        assertEquals("Kitchen", activity.selectedTabCaptionForTest())
        assertEquals("the Kitchen tab is not showing Kitchen's songs",
            listOf("two.mp3"), activity.model.tracks.value.map { it.local })
        assertTrue("the tab shows a file the phone is not holding, with the host's bytes on it",
            activity.model.tracks.value.single().isOnPhone(folderOf(activity, kitchen)))
        assertEquals("the plain app's row is the recording's own name, with the bytes kept in the row",
            "two", activity.rowLabelForTest(0))

        activity.pressTabForTest("Front Room")
        settle()
        assertEquals("Front Room", activity.selectedTabCaptionForTest())
        assertEquals("the Front Room tab is not showing Front Room's songs",
            listOf("one.mp3"), activity.model.tracks.value.map { it.local })
        assertEquals("the bar kept standing on a row the new tab does not have",
            -1, activity.queueIndexForTest())
    }

    @Test
    fun `the YouTube search tab shows the phone's own search, and no files and no chain`() {
        val activity = opened()
        settle()
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        settle()
        activity.pressTabForTest("YouTube search")
        settle()
        assertEquals(View.VISIBLE, activity.searchPane.visibility)
        assertEquals(View.GONE, activity.trackList.visibility)
        val words = activity.searchPane.tree().filterIsInstance<TextView>().joinToString(" ") { it.text.toString() }
        assertTrue("the search tab does not say the phone asks YouTube itself: " + words,
            words.contains("YouTube") && words.contains("no PC") && words.contains("no yt-dlp"))
        assertTrue("the search tab names a file it cannot name", activity.model.tracks.value.isEmpty())

        // And back to a chain, where the list is.
        activity.pressTabForTest("Front Room")
        settle()
        assertEquals(View.VISIBLE, activity.trackList.visibility)
        assertEquals(View.GONE, activity.searchPane.visibility)
    }

    @Test
    fun `pressing a row twice plays it, and pressing it once does not`() {
        val activity = opened()
        settle()
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        settle()
        val chain = activity.model.chains.value.first()
        val folder = folderOf(activity, chain)
        folder.mkdirs()
        File(folder, "one.mp3").writeBytes(ByteArray(1_024))
        File(folder, "two.mp3").writeBytes(ByteArray(1_024))
        activity.model.selectTab(chain.key)
        settle()
        assertEquals(2, activity.trackAdapter.count)

        // The window's own clock, because a check cannot make a phone's clock run two presses half a second
        // apart. One press stands the bar on the row; two presses on it play it.
        activity.tapClockForChecks = { 1_000L }
        activity.pressRowForTest(1)
        settle()
        assertEquals("a single press played a track", null, activity.playingNameForTest())
        assertEquals("a single press did not stand the bar on the row", 1, activity.queueIndexForTest())

        // The list is laid out again under the person's finger - a tab watched again, the rows republished -
        // and the press pair they are in the middle of is the same pair. A rule keyed on the row's number,
        // with the window forgotten on every repaint, dropped the pair at exactly this moment: that is the
        // double tap a person could not rely on.
        activity.model.selectTab(chain.key)
        settle()
        assertEquals("the repaint moved the row the press pair is standing on", 1, activity.queueIndexForTest())

        activity.tapClockForChecks = { 1_000L + RowTaps.DOUBLE_TAP_MS - 1L }
        activity.pressRowForTest(1)
        settle()
        assertEquals("two presses on the row did not play it", "two.mp3", activity.playingNameForTest())

        // The second press is the `Take` press on that row, so it plays the file named - the file the row is
        // titled by, and not the file the bar was last standing on.
        activity.tapClockForChecks = { 20_000L }
        activity.pressRowForTest(0)
        activity.tapClockForChecks = { 20_100L }
        activity.pressRowForTest(0)
        settle()
        assertEquals("the double press played the row the bar was on, and not the row pressed",
            "one.mp3", activity.playingNameForTest())
    }

    @Test
    fun `the list on the screen is the list the bar walks, across a tab switch`() {
        val activity = opened()
        settle()
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        activity.addChainForTest("Kitchen", "192.168.1.30", "4321")
        settle()
        listOf("Front Room" to listOf("one.mp3", "two.mp3"), "Kitchen" to listOf("three.mp3")).forEach {
            (chainName, names) ->
            val folder = folderOf(activity, activity.model.chains.value.first { it.name == chainName })
            folder.mkdirs()
            names.forEach { name -> File(folder, name).writeBytes(ByteArray(1_024)) }
        }
        val front = activity.model.chains.value.first { it.name == "Front Room" }
        activity.model.selectTab(front.key)
        settle()

        // The queue is the list on the screen. A session built once out of an empty list and never told the
        // rows that arrived has nothing to walk, and the bar answers `this is the last track in the host's
        // list` over a screen full of files.
        assertEquals(listOf("one.mp3", "two.mp3"), activity.queueNamesForTest())
        assertEquals(-1, activity.queueIndexForTest())
        assertEquals(0, activity.queueForTest().next())
        assertEquals("one.mp3", activity.queueForTest().current())
        assertEquals(1, activity.queueForTest().next())
        assertEquals("two.mp3", activity.queueForTest().current())
        assertNull("the last row walked off the end of the list", activity.queueForTest().next())
        assertEquals(0, activity.queueForTest().previous())

        // The other tab is its own list, and the bar goes with it.
        activity.pressTabForTest("Kitchen")
        settle()
        assertEquals(listOf("three.mp3"), activity.queueNamesForTest())
        assertEquals("the bar kept standing on a row of the tab it left", -1, activity.queueIndexForTest())
        assertEquals("the bar does not start at the first row of the tab it came to",
            0, activity.queueForTest().next())
        assertEquals("three.mp3", activity.queueForTest().current())
        assertNull("the only row of the tab walked off the end of the list", activity.queueForTest().next())
    }

    @Test
    fun `the plain app says no numbers, and its Settings tick puts them back on the rows and the cards`() {
        val activity = opened()
        settle()
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        activity.syncButton.performClick()
        settle()
        val chain = activity.model.chains.value.first()
        val folder = folderOf(activity, chain)
        folder.mkdirs()
        File(folder, "one.mp3").writeBytes(ByteArray(1_024))
        activity.model.selectTab(chain.key)
        settle()
        assertEquals(1, activity.trackAdapter.count)

        // A row of the plain app is the recording's name - the name the file's tags carry, and the file's own
        // name with its container taken off when it carries none - and a card of it ends with what a person
        // can press about the chain. The bytes and the host's protocol are in the model either way: they are
        // the numbers behind the app's words, and off for a person who is looking at their music and not at
        // the app.
        assertEquals("the plain app's row writes the host's file name, and not the recording",
            "one", activity.rowLabelForTest(0))
        val plain = activity.syncPage.tree().filterIsInstance<TextView>().map { it.text.toString() }
        // A card's rows are one view's text, so the lines are read out of it and not off its start.
        assertTrue("the plain app's card carries a host protocol line: " + plain,
            plain.none { it.contains("Host protocol") || it.contains("Sync host:") })
        // The card keeps the host and port either way: that line is what the person typed, and it is what a
        // card for a chain that stopped answering has to name.
        assertTrue("the plain app's card lost the host its songs come from: " + plain,
            plain.any { it.contains("Host: 192.168.1.20:") })

        activity.settingsButton.performClick()
        settle()
        assertFalse("the app ships with developer mode on", activity.shownDeveloperMode())
        // One tick for the whole phone, on the page the phone's own settings are on - not one on every card,
        // which would be one phone's answer asked of two PCs.
        activity.developerBox.performClick()
        settle()
        assertTrue("the tick did not move with the press", activity.shownDeveloperMode())
        assertTrue("the model did not take the tick", activity.model.developerMode.value)
        // The same rows and the same card, repainted: a press of the setting changes what they say and no
        // value behind them, so nothing else would tell the window to draw them again.
        assertEquals("the row did not gain the bytes developer mode asks for",
            "one.mp3  (1 KB on the phone)", activity.rowLabelForTest(0))
        val lines = activity.syncPage.tree().filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue("the card did not gain the host's protocol line: " + lines,
            lines.any { it.contains("Host protocol") || it.contains("Sync host:") })

        // And back off, with the rows and the card plain again.
        activity.developerBox.performClick()
        settle()
        assertFalse("the tick came back on", activity.shownDeveloperMode())
        assertFalse("the model came back on", activity.model.developerMode.value)
        assertEquals("the row kept its bytes after the tick came back off",
            "one", activity.rowLabelForTest(0))
        // The press says the setting and nothing else. The words of what it changes are for the person who
        // pressed it, and they are two words long.
        assertTrue("the tick did not say what it moved to: " + activity.model.status.value,
            activity.model.status.value.text == "Developer mode Off.")
    }

    @Test
    fun `a row names the recording its tags carry, and puts its length at the right end of the line`() {
        val activity = opened()
        settle()
        // The framework's tag reader answers on a phone. On this machine the fixture files are a length of
        // bytes and nothing else, so a check names the reader its own files answer with - and the row is
        // built from it, the way it is built from the bytes the phone is holding.
        activity.model.tagSourceForChecks = TagSource { FileTags("A2O LITE", "NEON", 232_000L) }
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        val chain = activity.model.chains.value.first()
        val folder = folderOf(activity, chain)
        folder.mkdirs()
        File(folder, "A2O LITE - NEON.mp3").writeBytes(ByteArray(1_024))
        activity.model.selectTab(chain.key)
        settle()
        assertEquals(1, activity.trackAdapter.count)
        assertEquals("the row wrote the host's file name, and not the name the file's tags carry",
            "A2O LITE - NEON", activity.rowLabelForTest(0))
        assertEquals("the row has no length at its right end", "3:52", activity.rowDurationForTest(0))

        // Where the two words sit: the name takes the room of the row, and the length is pinned to the right
        // end of the line, where the eye finishes reading it.
        val row = activity.rowViewForTest(0) as LinearLayout
        val label = row.findViewById<TextView>(TrackRowAdapter.LABEL_ID)
        val length = row.findViewById<TextView>(TrackRowAdapter.DURATION_ID)
        val labelRoom = label.layoutParams as LinearLayout.LayoutParams
        val lengthPlace = length.layoutParams as LinearLayout.LayoutParams
        assertEquals("the name does not take the room of the row", 1f, labelRoom.weight, 0f)
        assertTrue("the length is not pinned to the right end of the row: " + lengthPlace.gravity,
            lengthPlace.gravity and Gravity.END == Gravity.END)
        assertEquals("the length is not the last word in the row", row.getChildAt(row.childCount - 1), length)

        // Developer mode is the phone showing its own plumbing: the host's own file name, bytes and all.
        activity.model.setDeveloperMode(true)
        settle()
        assertEquals("developer mode does not read the host's own file name",
            "A2O LITE - NEON.mp3  (1 KB on the phone)", activity.rowLabelForTest(0))
        assertEquals("the length left the row when developer mode came on", "3:52", activity.rowDurationForTest(0))
        activity.model.setDeveloperMode(false)
        settle()
        assertEquals("the plain row did not go back to the recording's name",
            "A2O LITE - NEON", activity.rowLabelForTest(0))
    }

    @Test
    fun `the window has no action bar over its own header`() {
        val activity = opened()
        settle()
        // The manifest says NoActionBar and the activity takes the dark theme's NoActionBar variant, so the
        // top of the window is the page's own header row and not a bar of the app's name. Nothing in the app
        // calls on an action bar, and a bar it built anyway would be a strip of wasted space above a header
        // that already names the page.
        assertNull("the window is sitting under an action bar", activity.actionBar)
        val header = activity.playerPage.getChildAt(0)
        assertTrue("the top of the player page is not the page's own header row: " + header,
            header is LinearLayout)
        // The presses are read by their names: "Sync" carries its caption, and the Settings press is the
        // desktop's gear, which names itself in its `contentDescription` and not in a caption.
        val presses = pressNames(header)
        assertTrue("the page's own presses are not in its header: " + presses,
            presses.containsAll(listOf("Sync", "Settings")))
    }

    private fun folderOf(activity: MainActivity, chain: PhoneChain) = activity.model.folderFor(chain)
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


