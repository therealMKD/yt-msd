// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// A thing asked of a standing window by a link, and what the window does about it. `VoiceRequestsTest`
// proves the words and the shapes.
package mkd.ytmsd.phone

import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.view.View
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceAskTest {

    /** The playing is the phone's and not the window's, so it is cleared between checks (see ShuffleTabsTest). */
    @Before
    fun startOnAnIdlePhone() {
        PhonePlayback.resetForChecks()
    }

    /** Let the posted work run, which is the only way a Robolectric window is a window. */
    private fun settle() {
        repeat(4) { shadowOf(Looper.getMainLooper()).runToEndOfTasks() }
    }

    /** The link, handed over the way a launcher, a shortcut app or an assistant hands it. */
    private fun asked(link: String): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(link))

    /** A window, open. [link] is the link the phone opened it with, which is what a cold start is. */
    private fun opened(link: String? = null): Pair<ActivityController<MainActivity>, MainActivity> {
        val controller = if (link == null) Robolectric.buildActivity(MainActivity::class.java)
        else Robolectric.buildActivity(MainActivity::class.java, asked(link))
        controller.setup().also { it.visible() }
        settle()
        return controller to controller.get()
    }

    /** The ask, through the door a standing window is asked by: the phone's second intent. */
    private fun ask(controller: ActivityController<MainActivity>, link: String) {
        controller.newIntent(asked(link))
        settle()
    }

    /** The chain the phone is holding under a name. */
    private fun chainOf(activity: MainActivity, name: String): PhoneChain =
        activity.model.chains.value.first { it.name == name }

    /** Put a chain's files on the phone, the way a phone that has taken them has them. */
    private fun files(activity: MainActivity, chainName: String, vararg names: String) {
        val folder = activity.model.folderFor(chainOf(activity, chainName)).also { it.mkdirs() }
        names.forEach { File(folder, it).writeBytes(ByteArray(1_024)) }
    }

    /** Two chains with their files. The phone's strip puts the newer chain's tab first. */
    private fun twoChains(activity: MainActivity) {
        activity.addChainForTest("Front Room", "192.168.1.20", "1234")
        activity.addChainForTest("Kitchen", "192.168.1.30", "4321")
        settle()
        files(activity, "Front Room", "one.mp3", "two.mp3")
        files(activity, "Kitchen", "three.mp3")
        settle()
    }

    // -- the doors ------------------------------------------------------------------------------

    @Test
    fun `a window the phone opened with a link answers it once it is standing`() {
        // Answered after the flows are read and the page put back, because every ask works on the tabs,
        // the rows and the session - and on the way in, those do not exist yet.
        val (_, activity) = opened("ytmsd://nowplaying")
        assertTrue(
            "the window never answered the link it was opened with: " + activity.playerLine.text,
            activity.playerLine.text.toString().contains("Now playing: nothing"),
        )
    }

    @Test
    fun `a link the app does not answer is read and put down, without a word and without a movement`() {
        val (controller, activity) = opened()
        twoChains(activity)
        // Nothing is played first on purpose: the line the app is not asked to write is compared with
        // itself, and a player that has been handed a file is a thing that goes on writing about
        // itself.
        val said = activity.playerLine.text.toString()
        val shown = activity.selectedTabCaptionForTest()
        for (notAnAsk in listOf(
            "ytmsd://nothinghere", "ytmsd:transport?action=flip", "https://example.com/play",
        )) {
            ask(controller, notAnAsk)
            assertEquals(
                "the window said something about a link that is not its business: $notAnAsk",
                said, activity.playerLine.text.toString(),
            )
            assertNull("a link nobody answers started something: $notAnAsk", activity.playingNameForTest())
            assertEquals(
                "a link nobody answers moved off the tab that was showing: $notAnAsk",
                shown, activity.selectedTabCaptionForTest(),
            )
            assertFalse(
                "a link nobody answers turned shuffle on: $notAnAsk", activity.shuffleOnForChecks(),
            )
        }
    }

    @Test
    fun `a launcher tap on a standing window keeps the person where they were, and the bar's tap does not`() {
        val (controller, activity) = opened()
        activity.showSettingsForChecks()
        settle()
        // The launcher's icon arrives as an ordinary `MAIN` intent: nobody asked for a thing, and a
        // window that threw a person off the page they had left it on because they tapped its icon lost
        // their place for an ask nobody made.
        controller.newIntent(Intent(Intent.ACTION_MAIN))
        settle()
        assertEquals(MainActivity.PAGE_SETTINGS, activity.pageKeyForChecks())
        // The phone's own tap on the play bar carries no action at all, and it is a tap on the sound -
        // so it is the one arrival that is answered with the sound's page.
        controller.newIntent(Intent())
        settle()
        assertEquals(MainActivity.PAGE_PLAYER, activity.pageKeyForChecks())
    }

    // -- what an ask does -----------------------------------------------------------------------

    @Test
    fun `a link asked of a standing window plays the recording it names, on the tab it lives on`() {
        val (controller, activity) = opened()
        twoChains(activity)
        // The Kitchen's tab is the one showing, and the recording asked for is a Front Room file - so
        // the ask has to walk to that tab and stand the session on that list, exactly as a thumb's
        // press would.
        activity.pressTabForTest("Kitchen")
        settle()
        assertEquals("Kitchen", activity.selectedTabCaptionForTest())
        ask(controller, "ytmsd://play?words=one")
        assertEquals("the ask did not play the recording it named", "one.mp3", activity.playingNameForTest())
        assertEquals("one.mp3", activity.standingForChecks())
        assertEquals(
            "the window is not on the tab of the file it is playing",
            "Front Room", activity.selectedTabCaptionForTest(),
        )
        assertTrue(
            "the window never said what it played: " + activity.playerLine.text,
            "one" in activity.playerLine.text.toString(),
        )
    }

    @Test
    fun `the bar's own presses, asked from outside the bar`() {
        val (controller, activity) = opened()
        twoChains(activity)
        ask(controller, "ytmsd://play?words=one")
        ask(controller, "ytmsd://transport?action=next")
        assertEquals(
            "the asked Next did not walk the session's own list", "two.mp3", activity.playingNameForTest(),
        )
        ask(controller, "ytmsd://transport?action=previous")
        assertEquals(
            "the asked Previous did not go back to the file the bar came from",
            "one.mp3", activity.playingNameForTest(),
        )
    }

    @Test
    fun `shuffle asked from outside the window is the play bar's square, and says what it did`() {
        val (controller, activity) = opened()
        twoChains(activity)
        assertFalse(activity.shuffleOnForChecks())
        ask(controller, "ytmsd://shuffle?on=1")
        assertTrue("the ask did not turn shuffle on", activity.shuffleOnForChecks())
        assertTrue(
            "the window never said what shuffle did: " + activity.playerLine.text,
            "huffle" in activity.playerLine.text.toString(),
        )
        ask(controller, "ytmsd://shuffle?on=off")
        assertFalse("the ask did not turn shuffle back off", activity.shuffleOnForChecks())
    }

    @Test
    fun `the whole phone answers to everything, and takes the shuffle it was asked for`() {
        val (controller, activity) = opened()
        twoChains(activity)
        ask(controller, "ytmsd://collection?name=everything&shuffle=1")
        assertTrue("the whole-phone ask did not put the session on shuffle", activity.shuffleOnForChecks())
        val standing = activity.standingForChecks()
        // The whole phone is one ask with no name in it, so what starts is the pool's first file - and
        // the pool is the tabs' files, which is the only promise this check can honestly make.
        assertTrue("the whole-phone ask played something else: $standing",
            standing in listOf("one.mp3", "two.mp3", "three.mp3"))
        assertEquals(standing, activity.playingNameForTest())
    }

    @Test
    fun `a tab asked for is shown, and the sound is left where it was`() {
        val (controller, activity) = opened()
        twoChains(activity)
        ask(controller, "ytmsd://play?words=one")
        ask(controller, "ytmsd://show?name=Kitchen")
        assertEquals("the asked tab is not the one showing", "Kitchen", activity.selectedTabCaptionForTest())
        assertEquals("showing a tab stopped the sound", "one.mp3", activity.playingNameForTest())
        // A named set of files across the tabs has no tab of its own, and the answer is the truth and
        // not a wrong tab.
        ask(controller, "ytmsd://show?name=nobody")
        assertTrue(
            "the window played a guess instead of saying there is no such tab: " + activity.playerLine.text,
            "There is no tab for" in activity.playerLine.text.toString(),
        )
    }

    @Test
    fun `a YouTube ask types the words and plays nothing`() {
        val (controller, activity) = opened()
        twoChains(activity)
        ask(controller, "ytmsd://search?words=aunt mary")
        assertEquals("aunt mary", activity.ytSearchField.text.toString())
        assertEquals(View.VISIBLE, activity.searchPane.visibility)
        assertNull("a search played something", activity.playingNameForTest())
        assertTrue(
            "the window never said it was searching: " + activity.playerLine.text,
            "Searching YouTube for \"aunt mary\"" in activity.playerLine.text.toString(),
        )
    }

    @Test
    fun `words that answer nothing on the phone are said so, and go to YouTube`() {
        val (controller, activity) = opened()
        twoChains(activity)
        ask(controller, "ytmsd://play?words=a band nobody has")
        assertNull("a miss played a guess", activity.playingNameForTest())
        // The one sentence the line carries says both halves of the answer, because the line only ever
        // shows one - and an ask that came in as words is answered by that line and nothing else.
        val said = activity.playerLine.text.toString()
        assertTrue("the window did not say that nothing on the phone answers to those words: $said",
            "Nothing on the phone answers to \"a band nobody has\"" in said)
        assertTrue("the window did not say what it is doing about it: $said", "searching YouTube" in said)
        assertEquals(View.VISIBLE, activity.searchPane.visibility)
        assertEquals("a band nobody has", activity.ytSearchField.text.toString())
    }

    @Test
    fun `the Settings page says what the app can be asked for, in the shapes a person can copy out`() {
        val activity = opened().second
        activity.showSettingsForChecks()
        settle()
        // A person cannot make a shortcut for an ask they cannot name, and they are not going to type a
        // shape they have to get from somebody's source file - so the shapes are written down in the app.
        // They are also a wall of raw `ytmsd://` links, which is the app's own machinery showing through
        // a page of settings, so the block rides on developer mode: the page a person who never heard of
        // the switch opens carries the settings and nothing else.
        assertEquals("the ask shapes were on a plain Settings page", View.GONE, activity.voiceLine.visibility)
        assertEquals("the line leading into them was there too",
            View.GONE, activity.voiceLeadLine.visibility)

        // Developer mode on, and the whole shape list is there to copy out of.
        activity.developerBox.performClick()
        settle()
        assertEquals(View.VISIBLE, activity.voiceLine.visibility)
        assertEquals(View.VISIBLE, activity.voiceLeadLine.visibility)
        val said = activity.voiceLine.text.toString()
        for (ask in VoiceAsks.asks()) {
            assertTrue("the Settings page is missing ${ask.shape}: $said", ask.shape in said)
        }
        assertEquals(VoiceAsks.shapes(), said)

        // And off again with the switch, without the page having to be opened afresh.
        activity.developerBox.performClick()
        settle()
        assertEquals("the ask shapes outlived the switch that shows them",
            View.GONE, activity.voiceLine.visibility)
        assertEquals("the line leading into them outlived it too",
            View.GONE, activity.voiceLeadLine.visibility)
    }
}
