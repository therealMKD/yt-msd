// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The shuffle's pool: the phone's Settings tick, and the window's session drawing out of it.
//
// The rule these hold the app to is the plan's: shuffle picks a file the person has not heard yet, and a
// phone whose person has asked for it picks out of every chain tab's files - moving the window to the tab of
// the file it picked, checking its row, and playing it. The YouTube search tab is never in the pool, because
// its rows are the words a search answered with and not files this phone is holding.
//
// The tick is off for a phone that has never been asked, and it is the phone's answer and not a session's:
// the person who puts on a chain's folder is listening to that PC's folder, and a shuffle that crossed into
// another PC's files without being asked takes them out of the folder they chose.
//
// The checks are named in the words a person uses - "the window moved to the tab of the file it is playing",
// "the row is checked", "off for a phone that has never been asked" - and not as functions.
//
// This suite's rules, in full, are in `GUI Source Code/GUI Test Suite/Test Suite README.md`.
package mkd.ytmsd.phone

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Switch
import android.widget.TextView
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShuffleTabsTest {

    /**
     * Every check starts on a phone that has never played.
     *
     * The playing is the phone's and not the window's - it is the same queue, the same shuffle and the same
     * standing through every window the check opens - so a check that did not clear it would start on the
     * shuffle and the files the check before it left behind.
     */
    @Before
    fun startOnAnIdlePhone() {
        PhonePlayback.resetForChecks()
    }

    /** Let the posted work run, which is the only way a Robolectric window is a window. */
    private fun settle() {
        repeat(4) { shadowOf(Looper.getMainLooper()).runToEndOfTasks() }
    }

    /** The window, open, and the controller a check can rebuild it with. */
    private fun openedController(): Pair<ActivityController<MainActivity>, MainActivity> {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup().also { it.visible() }
        val activity = controller.get()
        settle()
        return controller to activity
    }

    private fun opened(): MainActivity = openedController().second

    /** Every view under a page, top to bottom, left to right, with the page itself last. */
    private fun everyControl(page: View): List<View> {
        val below = ArrayList<View>()
        if (page is ViewGroup) {
            for (index in 0 until page.childCount) below += everyControl(page.getChildAt(index))
        }
        below += page
        return below
    }

    /** The Settings page's tick, found by the name it carries. */
    private fun tick(page: View, caption: String): Switch =
        everyControl(page).filterIsInstance<Switch>().firstOrNull { it.text.toString() == caption }
            ?: throw AssertionError(
                "no $caption tick on this page; it has " +
                    everyControl(page).filterIsInstance<Switch>().map { it.text.toString() },
            )

    /** What a page says, read out of its lines. */
    private fun words(page: View): String =
        everyControl(page).filterIsInstance<TextView>().joinToString(" ") { it.text.toString() }

    /** The chain the phone is holding under a name. */
    private fun chainOf(activity: MainActivity, name: String): PhoneChain =
        activity.model.chains.value.first { it.name == name }

    /** Put a chain's files on the phone, the way a phone that has taken them has them. */
    private fun files(activity: MainActivity, chainName: String, vararg names: String) {
        val folder = activity.model.folderFor(chainOf(activity, chainName)).also { it.mkdirs() }
        names.forEach { File(folder, it).writeBytes(ByteArray(1_024)) }
    }

    /** Two chains with their files, the phone showing the first one's tab. */
    private fun twoChains(activity: MainActivity) {
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        activity.addChainForTest("Kitchen", "192.168.1.30", "4321")
        settle()
        files(activity, "Front Room", "one.mp3", "two.mp3")
        files(activity, "Kitchen", "three.mp3")
        settle()
    }

    /**
     * The pool a phone with the tick on draws out of: every chain tab's files, in the order the tabs are in,
     * named the way the pool names them. Built from the phone's own folders, and not from the window's.
     */
    private fun poolExpected(activity: MainActivity): List<String> =
        activity.model.tabs.value.filterNot { PlayerTabs.isSearch(it.key) }.flatMap { tab ->
            val chain = PlayerTabs.chainFor(tab.key, activity.model.chains.value) ?: return@flatMap emptyList()
            activity.model.folderFor(chain).listFiles().orEmpty()
                .filter { it.isFile && it.extension == "mp3" }
                .map { it.name }
                .sorted()
                .map { ShufflePool.key(tab.key, it) }
        }

    /** The second tap on a row, the one that takes the file and plays it. */
    private fun playRow(activity: MainActivity, position: Int) {
        activity.tapClockForChecks = { 1_000L }
        activity.pressRowForTest(position)
        activity.tapClockForChecks = { 1_000L + RowTaps.DOUBLE_TAP_MS - 1L }
        activity.pressRowForTest(position)
        settle()
    }

    // -- the setting -----------------------------------------------------------------------

    @Test
    fun `the Settings page carries the shuffle tick, off for a phone that has never been asked`() {
        val activity = opened()
        activity.settingsButton.performClick()
        settle()
        val box = tick(activity.settingsPage, "Shuffle across tabs")
        assertFalse("the app ships with shuffle crossing into other chains' files", box.isChecked)
        assertFalse("the model ships with shuffle crossing into other chains' files",
            activity.model.shuffleAcrossTabs.value)
        assertTrue("the Settings page does not say where shuffle draws from: " + words(activity.settingsPage),
            words(activity.settingsPage).contains("Shuffle across tabs off"))

        box.performClick()
        settle()
        assertTrue("the tick did not move with the press", box.isChecked)
        assertTrue("the model did not take the tick", activity.model.shuffleAcrossTabs.value)
        assertTrue("the Settings page does not say the tick is on: " + words(activity.settingsPage),
            words(activity.settingsPage).contains("Shuffle across tabs on"))
        // The phone's answer and not a session's: written down, so a phone put this way and restarted
        // shuffles this way. Read out of the store the phone keeps, the way the next window reads it.
        assertTrue("the phone did not write its answer down", ChainStore(activity).shuffleAcrossTabs())

        box.performClick()
        settle()
        assertFalse("the tick did not come back off", box.isChecked)
        assertFalse("the phone did not write the answer back off", ChainStore(activity).shuffleAcrossTabs())
    }

    @Test
    fun `a phone that was set to shuffle across its tabs keeps it across a rebuild`() {
        val (controller, activity) = openedController()
        twoChains(activity)
        activity.pressTabForTest("Front Room")
        activity.model.setShuffleAcrossTabs(true)
        settle()
        activity.pressShuffleForTest()
        settle()
        val pool = poolExpected(activity)
        assertEquals("the shuffle did not draw out of every chain tab", pool, activity.poolKeysForChecks())

        // The window goes away and comes back - a rotation, a screen that slept, a system kill - and the
        // phone's answer is the same answer, because it is the phone's and not the window's.
        controller.recreate()
        settle()
        val after = controller.get()
        settle()
        assertTrue("the phone forgot the tick it was given", after.model.shuffleAcrossTabs.value)
        assertTrue("the rebuilt window's Settings tick is off", after.shuffleAcrossTabsForChecks())
        assertTrue("the rebuild lost the shuffle", after.shuffledForChecks())
        assertEquals("the rebuild lost the shuffle's pool", pool, after.poolKeysForChecks())

        // And a phone that was never asked: the same shuffle, and the tab's own rows.
        after.model.setShuffleAcrossTabs(false)
        settle()
        assertTrue("the shuffle is not drawing out of the tab it is standing on",
            after.queueNamesForTest().none { it.contains(ShufflePool.SEPARATOR) })
    }

    // -- the pool --------------------------------------------------------------------------

    @Test
    fun `shuffle with the tick off draws out of the tab it is standing on, and only that tab`() {
        val activity = opened()
        twoChains(activity)
        activity.pressTabForTest("Front Room")
        settle()
        activity.pressShuffleForTest()
        settle()
        assertEquals("the shuffle drew out of another chain's files",
            listOf("one.mp3", "two.mp3"), activity.queueNamesForTest())
        assertTrue("the session was given pool names with the tick off", activity.poolKeysForChecks().isEmpty())
        assertEquals("the bar did not say what its Next does on a phone that shuffles inside its tab",
            PlaybackWords.shuffleWords(shuffled = true, acrossTabs = false),
            activity.playerLine.text.toString())
    }

    @Test
    fun `shuffle with the tick on draws out of every chain tab, in the order the tabs are, and never the search tab`() {
        val activity = opened()
        twoChains(activity)
        activity.pressTabForTest("Front Room")
        activity.model.setShuffleAcrossTabs(true)
        settle()
        activity.pressShuffleForTest()
        settle()
        val pool = poolExpected(activity)
        assertEquals("the shuffle did not draw out of every chain tab, in the order the tabs are in",
            pool, activity.poolKeysForChecks())
        assertEquals("the shuffle's pool is not the two chains' files: " + pool, 3, pool.size)
        assertEquals("the bar did not say what its Next does on this phone",
            PlaybackWords.shuffleAcrossTabsOn, activity.playerLine.text.toString())

        // The YouTube search tab is never in the pool. Its rows are the words a search answered with, and a
        // shuffle that picked one would be a shuffle whose Next asks an extractor.
        activity.pressTabForTest("YouTube search")
        settle()
        assertTrue("the search tab was given a pool of files", activity.poolKeysForChecks().isEmpty())
        assertTrue("the search tab's shuffle walks a chain's files: " + activity.queueNamesForTest(),
            activity.queueNamesForTest().isEmpty())
        assertTrue("the shuffle's pool names the search tab: " + pool,
            pool.none { it.contains(PlayerTabs.SEARCH_KEY) })
    }

    @Test
    fun `the words typed into the search box narrow the pool the shuffle draws out of`() {
        val activity = opened()
        twoChains(activity)
        activity.pressTabForTest("Front Room")
        activity.model.setShuffleAcrossTabs(true)
        settle()
        activity.pressShuffleForTest()
        settle()
        assertEquals("the pool is not the two chains' files to begin with",
            poolExpected(activity), activity.poolKeysForChecks())

        // A person who typed a word and presses Next is asking for a file the word names out of the pool, and
        // not for a file their screen is hiding from them.
        activity.model.setQuery("three")
        settle()
        assertEquals("the pool did not narrow to the word typed",
            listOf(ShufflePool.key(chainOf(activity, "Kitchen").key, "three.mp3")),
            activity.poolKeysForChecks())
        activity.model.setQuery("")
        settle()
        assertEquals("the pool did not open back up when the word was taken away",
            poolExpected(activity), activity.poolKeysForChecks())
    }

    // -- the window that draws out of it ----------------------------------------------------

    @Test
    fun `a shuffle that lands on another chain's file moves the window to that chain's tab, checks its row, and plays it`() {
        val activity = opened()
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        activity.addChainForTest("Kitchen", "192.168.1.30", "4321")
        settle()
        files(activity, "Front Room", "one.mp3")
        files(activity, "Kitchen", "two.mp3")
        activity.model.setShuffleAcrossTabs(true)
        activity.pressTabForTest("Front Room")
        settle()
        activity.pressShuffleForTest()
        settle()
        playRow(activity, 0)
        assertEquals("the two presses on the row did not play its file", "one.mp3", activity.playingNameForTest())
        assertEquals("Front Room", activity.selectedTabCaptionForTest())

        // The bar's Next has one file left to pick, and it is a file of the other chain. The list stays one
        // chain's files, so the window goes to the tab of the file it is playing: a person looking at a
        // shuffle that crossed into another PC's folder is looking at that PC's tab with its row checked.
        activity.pressNextForTest()
        settle()
        assertEquals("the bar's Next did not play the other chain's file", "two.mp3", activity.playingNameForTest())
        assertEquals("the window did not move to the tab of the file it is playing",
            "Kitchen", activity.selectedTabCaptionForTest())
        assertEquals("the window did not check the row of the file it is playing",
            0, activity.checkedRowForChecks())
        assertEquals("the window is showing a chain other than the file it is playing",
            listOf("two.mp3"), activity.model.tracks.value.map { it.local })

        // And back: the same rule, the other way across the tabs.
        activity.pressPreviousForTest()
        settle()
        assertEquals("the bar's Previous did not play the file it came from", "one.mp3", activity.playingNameForTest())
        assertEquals("the window did not move back to the tab of the file it is playing",
            "Front Room", activity.selectedTabCaptionForTest())
        assertEquals("the window did not check the row of the file it is playing",
            0, activity.checkedRowForChecks())
    }

    @Test
    fun `a row press in a pooled session stands the bar on that row's place in the pool`() {
        val activity = opened()
        twoChains(activity)
        activity.model.setShuffleAcrossTabs(true)
        activity.pressTabForTest("Front Room")
        settle()
        activity.pressShuffleForTest()
        settle()
        val pool = poolExpected(activity)
        assertEquals("the pool is not the two chains' files", pool, activity.poolKeysForChecks())
        assertEquals("the tab pressed is not showing its own chain's files", listOf("one.mp3", "two.mp3"),
            activity.model.tracks.value.map { it.local })

        // The row pressed is the first row on the screen, and its place in the pool is not the first place -
        // the Kitchen's file comes before it, because the tabs are in recency order and the Kitchen's tab is
        // the one the phone's strip puts first. A bar that took the row's number as its place is a bar whose
        // Next is the Front Room's second file, and whose Play is a file nobody pressed.
        activity.pressRowForTest(0)
        settle()
        val standing = ShufflePool.key(chainOf(activity, "Front Room").key, "one.mp3")
        assertEquals("a row press did not stand the bar on the file its row names", standing,
            activity.standingForChecks())
        val placed = pool.indexOf(standing)
        assertTrue("the row's number is its place in the pool, so this check proves nothing: $pool",
            placed != 0)
        assertEquals("the bar is standing on the row's number and not on its place in the pool",
            placed, activity.queueIndexForTest())
    }

    @Test
    fun `the tick moves the session onto the pool it is allowed to draw out of, standing on the file it stood on`() {
        val activity = opened()
        twoChains(activity)
        activity.pressTabForTest("Front Room")
        settle()
        activity.pressShuffleForTest()
        settle()
        playRow(activity, 0)
        assertEquals("the row did not play its file", "one.mp3", activity.playingNameForTest())
        assertEquals("one.mp3", activity.standingForChecks())

        // The press of the tick moves the session onto the pool, standing on the file that is playing. A
        // session that lost the file that is playing when the setting moved is a bar that has stopped knowing
        // what it is playing, in the middle of a track.
        activity.model.setShuffleAcrossTabs(true)
        settle()
        assertEquals("the tick did not move the session onto the pool", poolExpected(activity),
            activity.poolKeysForChecks())
        assertEquals("the session lost the file it was standing on",
            ShufflePool.key(chainOf(activity, "Front Room").key, "one.mp3"), activity.standingForChecks())
        assertEquals("the session lost the file that is playing", "one.mp3", activity.playingNameForTest())
        assertEquals("the list lost the check on the row it is playing", 0, activity.checkedRowForChecks())

        activity.model.setShuffleAcrossTabs(false)
        settle()
        assertEquals("the tick back off did not move the session back to the tab's rows",
            listOf("one.mp3", "two.mp3"), activity.queueNamesForTest())
        assertEquals("the session lost the file it was standing on", "one.mp3", activity.standingForChecks())
        assertEquals("the list lost the check on the row it is playing", 0, activity.checkedRowForChecks())
    }

    @Test
    fun `a window rebuilt on a pooled session comes back on the tab of the file it is playing`() {
        val (controller, activity) = openedController()
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        activity.addChainForTest("Kitchen", "192.168.1.30", "4321")
        settle()
        files(activity, "Front Room", "one.mp3")
        files(activity, "Kitchen", "two.mp3")
        activity.model.setShuffleAcrossTabs(true)
        activity.pressTabForTest("Front Room")
        settle()
        activity.pressShuffleForTest()
        settle()
        playRow(activity, 0)
        activity.pressNextForTest()
        settle()
        assertEquals("two.mp3", activity.playingNameForTest())
        // The person presses a tab of their own while the sound is a file of another chain.
        activity.pressTabForTest("Front Room")
        settle()
        val standing = ShufflePool.key(chainOf(activity, "Kitchen").key, "two.mp3")
        assertEquals("the window lost the file it is playing when a tab was pressed",
            standing, activity.standingForChecks())

        controller.recreate()
        settle()
        val after = controller.get()
        settle()
        assertEquals("the rebuilt window opened on the tab it last showed, and not on the tab of the file playing",
            "Kitchen", after.selectedTabCaptionForTest())
        assertEquals("the rebuilt window lost the file the sound is playing", "two.mp3", after.playingNameForTest())
        assertEquals("the rebuilt window lost its place in the pool", standing, after.standingForChecks())
        assertEquals("the rebuilt window lost the shuffle's pool", poolExpected(after), after.poolKeysForChecks())
        assertEquals("the rebuilt window's list has no checked row", 0, after.checkedRowForChecks())
    }
}
