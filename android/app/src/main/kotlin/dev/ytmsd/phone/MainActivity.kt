// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
//
// The window, in four pages. A phone has chains, and a chain on a phone is a card - the same thing the
// desktop's sync window shows, at a size a phone screen is, with the four presses a chain has on a phone:
// Force Sync, Pause Sync, Bind Wi-Fi, Delete. Add Chain is where a chain comes from, Settings is where the
// interval and the shape of the files live, and the player page is what the phone is for: the chain's
// files, the one press that puts a file on the phone and starts it, and the bar.
//
// The pages are reached in one order and left in the same order by the phone's own back press - Add Chain
// to Sync to Player to out - so there is no back arrow anywhere: a phone has a back button on it, and an
// app that puts a second one in the header is an app whose header is not telling the truth about the
// button. `onBackPressed` is where that order lives.
//
// Every press on a chain card is answered on the status line with the host's own words when a host
// answered, and with the reason the phone has when no host did. Nothing in this file decides anything
// about a chain: the gates, the pause, the binding, the interval, the quality, and the mirror's plan are
// in `SyncViewModel.kt`, `Chains.kt` and `ChainSync.kt`, all of which are testable with no window, and
// this file is a reader of the flows they publish.
//
// It is written with Android views rather than Compose, and the reason is in the version catalog: the
// Kotlin-owned Compose compiler enforces composability at the call site of `Activity.setContent { }`, and
// the artifacts that carry the marker making that legal are not reachable from the compiler this Kotlin
// plugin can name. A card, a code box, a status line and a Media3 player are the same window either way.
package dev.ytmsd.phone

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import dev.ytmsd.protocol.Protocol
import java.io.File
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * `ComponentActivity` for what it brings - a view-model store, a lifecycle, a saved-state registry - and a
 * window built in code from framework views, so the app needs no resource files: the manifest's framework
 * theme is the theme.
 */
class MainActivity : ComponentActivity() {

    internal val model: SyncViewModel by viewModels()

    private lateinit var player: PhonePlayer
    private lateinit var volume: PhoneVolume
    private var volumeWatch: AutoCloseable? = null
    private var playedWithQuietPhone = false

    /** Read by the window checks in [SyncPageTest]: the lines each page carries its status on, and the
     *  lists each page owns exactly one of. */
    internal lateinit var statusLine: TextView
    internal lateinit var playerLine: TextView
    internal lateinit var syncStatusLine: TextView
    internal lateinit var addChainStatusLine: TextView
    internal lateinit var settingsStatusLine: TextView

    /** The window's four pages and the presses that move between them. A page that is not showing is
     *  `GONE`: it takes no space, draws nothing, and cannot be pressed through the page a person is
     *  looking at. Nothing is destroyed by a page switch, so a sync in progress, a take in progress and
     *  the bar's position are exactly where they were when the page changed. */
    internal lateinit var playerPage: LinearLayout
    internal lateinit var syncPage: LinearLayout
    internal lateinit var addChainPage: LinearLayout
    internal lateinit var settingsPage: LinearLayout
    internal lateinit var syncButton: Button
    internal lateinit var settingsButton: Button
    internal lateinit var addChainButton: Button
    internal lateinit var takeButton: Button

    /** The rows the player list is showing, so a row's number is the model's track number. */
    private var trackRows: List<Track> = emptyList()

    /** The chain cards, one per chain, and the Add Chain page's list of what a scan found. */
    internal lateinit var chainCards: LinearLayout
    internal lateinit var trackList: ListView
    internal lateinit var foundList: ListView
    internal lateinit var trackAdapter: ArrayAdapter<String>
    internal lateinit var foundAdapter: ArrayAdapter<String>

    /** The Add Chain page's boxes, and the Settings page's. No port box: a chain's port is what a scan
     *  answered on, and a chain typed by hand is a chain on the port a host listens on by default. */
    internal lateinit var chainNameBox: EditText
    internal lateinit var codeBox: EditText
    internal lateinit var hostIpBox: EditText
    internal lateinit var intervalBox: EditText
    private var pickedPort = Protocol.SYNC_PORT_START

    private lateinit var playbar: Playbar
    private val ticker = Handler(Looper.getMainLooper())
    private val beatMs = 250L

    /** The host's list as a playing session - shuffle, prev/next and stop-after all read this. */
    private var queue = PlayQueue(emptyList())
    private var playingTrack: Track? = null
    private var finishedTrack: Track? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The desktop is dark: `mode` resolves to Dark on this machine, and the bar is painted with that
        // stylesheet (see [DesktopPalette]). A light window under a dark bar is two applications in one
        // screenshot, so the activity takes the framework's dark theme before it is given any content.
        setTheme(android.R.style.Theme_Material)
        model.init(applicationContext)
        volume = PhoneVolume(this)
        setContentView(buildWindow())
        player = PhonePlayer(this)
        bindPlaybar()
        // The player's own reasons for stopping belong on the window's status line. Without this a pull that
        // never landed, a file that is not audio, and a decoder that refused are all the same silent
        // nothing, which is exactly what the first run on the emulator produced.
        player.reportErrors { problem -> playerLine.text = "The player stopped: $problem" }
        // A player that took audio focus and lost it is a player that is sitting there looking ready. Saying
        // which of Playing / Paused / Stopped it is is the difference between a pause and a mystery.
        player.reportState { state ->
            playerLine.text =
                if (playedWithQuietPhone) "$state  (the phone's volume was at 0, so it is at ${volume.quietComfortLevel})"
                else state
        }
        // The play bar's button says what pressing it would do right now - start a stopped track, pause a
        // playing one, start a finished one again from the beginning - which is the desktop's rule for the
        // same button, and the reason it is redrawn from the player's states rather than from our presses.
        player.reportPlayback { state -> playbar.paintPlay(state) }
        // A track that ran to its end is where "stop after current" and shuffle are decided, exactly as it
        // is on the desktop: this is the only place a session advances itself, and the only place a "once"
        // is spent.
        player.reportFinished { trackFinished() }
        playbar.paintStopAfter(queue.stopAfter)
        playbar.paintShuffle(queue.shuffled)
        // The phone's volume moves under the hardware keys, a headset, and a system slider. The bar follows.
        volumeWatch = volume.follow { level -> playbar.showVolume(level, volume.maxLevel) }
        playbar.showVolume(volume.level, volume.maxLevel)
        readFlows()
    }

    override fun onResume() {
        super.onResume()
        startTicker()
    }

    override fun onStop() {
        super.onStop()
        // Nothing in this app plays in the background yet - that needs a foreground service. Pausing here is
        // the honest half of that: the file stops, the phone is left alone, and Play takes it up again.
        player.pause()
        ticker.removeCallbacksAndMessages(null)
    }

    override fun onDestroy() {
        volumeWatch?.close()
        volumeWatch = null
        ticker.removeCallbacksAndMessages(null)
        player.release()
        super.onDestroy()
    }

    /**
     * The window, built in code: four pages laid on top of one another in a frame that fills the screen,
     * with one of them on the screen at a time.
     *
     * Each page is a column whose lists are weighted children, and the column is the page - **not** inside
     * a `ScrollView`. A `ListView` inside a `ScrollView` is measured with no height limit at all, so it lays
     * out one or two rows and hands the scrolling to the scroll view: that is the "two lines tall" window
     * this app first shipped with. A `ListView` given a share of the screen lays out its own rows, scrolls
     * its own list, and the window stops scrolling at all. The chain cards are the one list that is not a
     * `ListView` - a card is a column of its own, and a page of cards is a `ScrollView` with no `ListView`
     * in it.
     *
     * The frame is also what takes the insets - the status bar at the top and the navigation bar at the
     * bottom. Laid out without them, the window's bottom row sits *under* the navigation bar, where a tap
     * lands on the system bar and the app never hears it: that is why Take appeared to do nothing.
     */
    private fun buildWindow(): View {
        playerPage = buildPlayerPage()
        syncPage = buildSyncPage()
        addChainPage = buildAddChainPage()
        settingsPage = buildSettingsPage()
        syncPage.visibility = View.GONE
        addChainPage.visibility = View.GONE
        settingsPage.visibility = View.GONE

        val root = FrameLayout(this).apply {
            fitsSystemWindows = true
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
            )
            listOf(playerPage, syncPage, addChainPage, settingsPage).forEach { page ->
                addView(page, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT,
                ))
            }
        }
        return root
    }

    /** The player's page: the chain's files, the one press that puts a file on the phone, and the bar. */
    private fun buildPlayerPage(): LinearLayout {
        val column = pageColumn()

        // The header carries the only ways off this page, at its right end. A person goes to the chains now
        // and then, so the way to them sits where the eye lands when the app opens and out of the way of the
        // bar a thumb is on the rest of the time. Both presses are named for a screen reader as well as
        // captioned, the way the bar's controls are.
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        header.addView(
            TextView(this).apply { text = "yt-msd"; textSize = 20f },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        syncButton = topButton("Sync", "Sync") { showSyncPage() }
        settingsButton = topButton("Settings", "Settings") { showSettingsPage() }
        header.addView(syncButton)
        header.addView(settingsButton)
        column.addView(header)

        statusLine = TextView(this).apply {
            text = model.status.value
            textSize = 14f
            setMinLines(2)
        }
        column.addView(statusLine)

        // The player gets its own line. A take and a play can each have something to say at the same moment,
        // and one line telling both stories is a line that says the wrong thing about the thing being watched.
        playerLine = TextView(this).apply {
            text = "Nothing playing."
            textSize = 14f
        }
        column.addView(playerLine)

        trackList = ListView(this).apply {
            choiceMode = ListView.CHOICE_MODE_SINGLE
        }
        trackAdapter = readableRows(android.R.layout.simple_list_item_activated_1)
        trackList.adapter = trackAdapter
        trackList.setOnItemClickListener { _, _, position, _ -> trackList.setItemChecked(position, true) }
        column.addView(trackList, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // One press, not two. `Take` puts the file on the phone and starts it, which is what a person
        // pressing it wants; a `Play` beside it is a press for the half of the job a person who pressed Take
        // already asked for. A row whose file is already on the phone plays without asking the host for it,
        // so the one press covers both files the phone has and files it does not.
        val fileRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        takeButton = fileButton("Take") { pressTake() }
        fileRow.addView(takeButton)
        column.addView(fileRow)

        // The play bar: the desktop's bar - its order, its shapes, its colours, its progress strip - at the
        // bottom of the window, where a phone's thumb already is, and on the screen in every state the player
        // is in. There is no `PlayerView` in this app: its controller hides itself, and its surface is a black
        // box painting a progress line for a file that has no picture in it.
        playbar = Playbar(this)
        column.addView(playbar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        ))
        return column
    }

    /**
     * The Sync page: the chains, as cards.
     *
     * No back arrow - the phone's own back press comes back to the player, and `onBackPressed` is the one
     * place that order is written. No port box, no Clear, no Forget host: a chain's address, port, code,
     * names, pause, binding and quality are one record on one card, and the four presses a card carries are
     * everything a chain needs.
     */
    private fun buildSyncPage(): LinearLayout {
        val column = pageColumn()

        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        header.addView(
            TextView(this).apply { text = "Sync"; textSize = 20f },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        addChainButton = topButton("Add Chain", "Add Chain") { showAddChainPage() }
        header.addView(addChainButton)
        column.addView(header)

        syncStatusLine = TextView(this).apply {
            text = model.status.value
            textSize = 14f
            setMinLines(2)
        }
        column.addView(syncStatusLine)

        chainCards = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(
            ScrollView(this).apply { addView(chainCards) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        return column
    }

    /** A page's column: the padding every page has, so the four pages line up with one another. */
    private fun pageColumn(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val edge = dp(12)
        setPadding(edge, edge, edge, edge)
    }

    private var foundChains: List<ChainCard> = emptyList()

    // -- the chain cards ------------------------------------------------------------------

    /**
     * Lay the cards out again, one per chain, newest first.
     *
     * A card is built from the record, not from what the window remembers about it, so a card cannot be
     * showing a pause that ended, a binding that was cleared, or a chain that was deleted. The desktop
     * rebuilds its client chain card the same way, which is why its card has a `status_lbl` property on
     * it and a phone's card has no state to keep.
     */
    private fun rebuildCards() {
        chainCards.removeAllViews()
        val chains = model.chains.value
        if (chains.isEmpty()) {
            chainCards.addView(TextView(this).apply {
                text = "No chains yet. Add Chain finds the chains on this network, and a chain typed " +
                    "by hand is found by its code."
                textSize = 14f
            })
            return
        }
        chains.forEach { chain -> chainCards.addView(cardView(chain)) }
    }

    /**
     * One chain's card: its name, what it is, and the four presses a chain has on a phone.
     *
     * The lines are the desktop's client card's lines - host, code, the host's own name for the chain,
     * the shape the phone keeps, mirror, the last sync, the pause, the binding - and the presses are the
     * desktop's presses, in the names this app uses for them: Force Sync is the desktop's "Sync Now",
     * Pause Sync opens the desktop's pause durations, Bind Wi-Fi opens the desktop's SSID box, and
     * Delete is the desktop's red ✕.
     */
    private fun cardView(chain: PhoneChain): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(10))
        }

        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        header.addView(
            TextView(this).apply {
                text = chain.name.ifEmpty { chain.hostChainName.ifEmpty { chain.code } }
                textSize = 18f
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        val delete = fileButton("\u2715") { confirmDelete(chain) }
        delete.contentDescription = "Delete chain " + chain.name
        header.addView(delete)
        card.addView(header)

        card.addView(TextView(this).apply {
            text = model.cardRows(chain).joinToString("\n")
            textSize = 12f
        })

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(fileButton("Force Sync") { model.forceSync(chain) })
        actions.addView(fileButton(
            if (chain.isPausedAt(System.currentTimeMillis())) "Resume Sync" else "Pause Sync",
            { if (chain.isPausedAt(System.currentTimeMillis())) model.resumeSync(chain) else promptPause(chain) },
        ))
        actions.addView(fileButton(chain.wifiSsid.ifEmpty { "Bind Wi-Fi" }) { promptWifi(chain) })
        card.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(actions)
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        ))
        return card
    }



    /**
     * The pause menu, in the desktop's durations.
     *
     * A phone has no dropdown menus, so a press opens the list the desktop's "Pause Sync ▾" opens, with
     * the desktop's words and the desktop's -1.
     */
    private fun promptPause(chain: PhoneChain) {
        val labels = SyncViewModel.PAUSE_DURATIONS.map { it.first }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Pause sync for " + chain.name.ifEmpty { chain.code })
            .setItems(labels) { _, which -> model.pauseSync(chain, SyncViewModel.PAUSE_DURATIONS[which].second) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * The Wi-Fi binding box.
     *
     * The name this phone can read is offered as the default - the desktop's card's "Bind to current
     * network" - and is typed by the person when the phone will not say it, which is the desktop's "Enter
     * Wi-Fi SSID manually". An empty box clears the binding, as the desktop's "Unbind Wi-Fi" does.
     */
    private fun promptWifi(chain: PhoneChain) {
        val box = EditText(this).apply {
            hint = "Wi-Fi network name"
            inputType = InputType.TYPE_CLASS_TEXT
            setText(chain.wifiSsid.ifEmpty { model.currentSsid() })
            setSingleLine()
        }
        AlertDialog.Builder(this)
            .setTitle("Sync chain " + chain.name.ifEmpty { chain.code } + " on this Wi-Fi network only")
            .setView(box)
            .setPositiveButton("Bind") { _, _ -> model.bindWifi(chain, box.text.toString()) }
            .setNeutralButton("Unbind") { _, _ -> model.bindWifi(chain, "") }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * Letting a chain go, with the sentence the desktop's own confirmation says.
     *
     * The files are named, because the question a person is answering is about the files: the desktop's
     * `_delete_chain` confirmation says the chain's folder is left where it is, and the phone's card says
     * the same thing before it asks.
     */
    private fun confirmDelete(chain: PhoneChain) {
        val files = model.folderFor(chain).listFiles()?.size ?: 0
        AlertDialog.Builder(this)
            .setTitle("Delete chain " + chain.name.ifEmpty { chain.code } + "?")
            .setMessage("The chain stops syncing and comes off this list. Its $files file(s) stay on the " +
                "phone - take them off the player first if you want them gone.")
            .setPositiveButton("Delete") { _, _ -> model.deleteChain(chain) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // -- Add Chain ------------------------------------------------------------------------

    /**
     * The Add Chain page: a name, a code, a Scan, an address, Connect.
     *
     * No port box, as the desktop's Add-Chain dialog has none in the case that matters: a chain found by
     * a scan arrives with the port it answered on, and a chain typed by hand is a chain on the port a
     * host takes by default (`SYNC_PORT_START`, the first free port upward from which a host's own
     * `port_index` walks). The port a chain is on is on its card, where it can be read.
     *
     * An empty code box scans the chains a host is willing to be found by; a typed code scans for that
     * chain, which is the two states of the desktop's dialog's code box and nothing else.
     */
    private fun buildAddChainPage(): LinearLayout {
        val column = pageColumn()

        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        header.addView(
            TextView(this).apply { text = "Add Chain"; textSize = 20f },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        column.addView(header)

        addChainStatusLine = TextView(this).apply {
            text = model.status.value
            textSize = 14f
            setMinLines(2)
        }
        column.addView(addChainStatusLine)

        chainNameBox = EditText(this).apply {
            hint = "Chain name"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
            textSize = 16f
        }
        column.addView(chainNameBox)

        val codeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        codeBox = EditText(this).apply {
            hint = "Sync code"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setSingleLine()
            textSize = 18f
        }
        codeRow.addView(codeBox, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        codeRow.addView(fileButton("Scan") {
            model.scanForChains(codeBox.text.toString())
            putKeyboardAway()
        })
        column.addView(codeRow)

        foundList = ListView(this)
        foundAdapter = readableRows(android.R.layout.simple_list_item_1)
        foundList.adapter = foundAdapter
        // A chain found by a scan is the address, the code, the name and the port - all four, from the
        // host's own answer. Pressing it puts them in the boxes, which is what the desktop's dialog does
        // with the row a person picks, and leaves the person able to change the name this phone will call
        // the chain by before pressing Connect.
        foundList.setOnItemClickListener { _, _, position, _ ->
            val found = foundChains.getOrNull(position)?.chain ?: return@setOnItemClickListener
            chainNameBox.setText(found.name)
            codeBox.setText(found.code)
            hostIpBox.setText(found.ip)
            pickedPort = found.port
            putKeyboardAway()
        }
        column.addView(foundList, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        hostIpBox = EditText(this).apply {
            hint = "Host IP"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
            textSize = 16f
        }
        column.addView(hostIpBox)

        column.addView(fileButton("Connect") {
            model.addChain(
                chainNameBox.text.toString(),
                hostIpBox.text.toString(),
                codeBox.text.toString(),
                pickedPort,
            )
            putKeyboardAway()
            showSyncPage()
        })
        return column
    }

    // -- Settings ------------------------------------------------------------------------

    /**
     * The Settings page: how often the phone asks its chains, and what shape it keeps them in.
     *
     * The interval is the desktop's `auto_sync_interval_mins` with zero added - "only when pressed" is a
     * setting a person asks a phone for, and a phone's radio is not a desktop's always-on machine. The
     * shapes are the protocol's (`profile` on a `PULL_FILE`, `docs/sync-protocol.md` section 2.1): the
     * full copy the desktop has always sent, and the small copies a host with ffmpeg can make. A phone
     * mirroring a 400-track library at 320 kbps is 57 GB, and that is the arithmetic this row exists for.
     */
    private fun buildSettingsPage(): LinearLayout {
        val column = pageColumn()

        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        header.addView(
            TextView(this).apply { text = "Settings"; textSize = 20f },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        column.addView(header)

        settingsStatusLine = TextView(this).apply {
            text = model.status.value
            textSize = 14f
            setMinLines(2)
        }
        column.addView(settingsStatusLine)

        column.addView(TextView(this).apply {
            text = "Sync check every N minutes. 0 is only when pressed."
            textSize = 14f
        })
        val intervalRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        intervalBox = EditText(this).apply {
            hint = "Minutes"
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine()
            textSize = 18f
            setText(model.intervalMinutes.value.toString())
        }
        intervalRow.addView(intervalBox, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        intervalRow.addView(fileButton("Save") {
            model.setInterval(intervalBox.text.toString().toIntOrNull() ?: 0)
            showSettingsMessage()
            putKeyboardAway()
        })
        column.addView(intervalRow)

        val qualityRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        ChainSync.QUALITIES.forEach { quality ->
            qualityRow.addView(fileButton(ChainSync.qualityWords(quality)) {
                model.setQualityAll(quality)
                showSettingsMessage()
            })
        }
        column.addView(qualityRow)
        return column
    }

    /** What the Settings page says about the interval and the shape the phone is on. */
    private fun showSettingsMessage() {
        settingsStatusLine.text = "Sync " + ChainSettings.words(model.intervalMinutes.value) +
            ".  Chains keep " + ChainSync.qualityWords(model.qualityDefault()) + "."
    }

    // -- the pages, and the phone's own back press ---------------------------------------

    /**
     * Put a page on the screen, and the others out of the way.
     *
     * The keyboard goes away with the page that needed it: it covers half the screen while it is up, which
     * is exactly the half holding the list a person is picking from, and leaving it up is what made the
     * first run on an emulator look like a window with two lines.
     */
    private fun showPlayerPage() {
        playerPage.visibility = View.VISIBLE
        syncPage.visibility = View.GONE
        addChainPage.visibility = View.GONE
        settingsPage.visibility = View.GONE
        putKeyboardAway()
    }

    private fun showSyncPage() {
        playerPage.visibility = View.GONE
        syncPage.visibility = View.VISIBLE
        addChainPage.visibility = View.GONE
        settingsPage.visibility = View.GONE
        putKeyboardAway()
    }

    private fun showAddChainPage() {
        playerPage.visibility = View.GONE
        syncPage.visibility = View.GONE
        addChainPage.visibility = View.VISIBLE
        settingsPage.visibility = View.GONE
        foundAdapter.clear()
        addChainStatusLine.text = model.status.value
    }

    private fun showSettingsPage() {
        playerPage.visibility = View.GONE
        syncPage.visibility = View.GONE
        addChainPage.visibility = View.GONE
        settingsPage.visibility = View.VISIBLE
        intervalBox.setText(model.intervalMinutes.value.toString())
        showSettingsMessage()
        putKeyboardAway()
    }

    /**
     * The phone's own back press, which is the only way back the window has.
     *
     * Add Chain goes to Sync, Sync goes to the player, Settings goes to the player, and a back press on
     * the player leaves the app. There is no back arrow in a header because the phone has a back button on
     * it, and an app that draws a second one in a header is an app whose header is not telling the truth
     * about the button. A phone whose back press leaves the app from the middle of a scan is a phone that
     * lost a chain list it took several seconds to collect, so the first press goes back one page and only
     * the last one leaves.
     */
    override fun onBackPressed() {
        when {
            addChainPage.visibility == View.VISIBLE -> showSyncPage()
            settingsPage.visibility == View.VISIBLE -> showPlayerPage()
            syncPage.visibility == View.VISIBLE -> showPlayerPage()
            else -> super.onBackPressed()
        }
    }

    // -- what the window checks read -------------------------------------------------------

    /**
     * Put a chain on the store the way the Add Chain page puts one there, so a check can walk the cards from
     * a chain it made itself instead of a chain only a live host can answer with.
     */
    internal fun addChainForTest(name: String, ip: String, code: String) {
        model.addChain(name, ip, code)
        rebuildCards()
    }

    /** The number the Settings page's box is showing, which is not necessarily the number saved. */
    internal fun shownIntervalMinutes(): Int = intervalBox.text.toString().toIntOrNull() ?: -1

    /** The number of chain cards the sync page is standing. */
    internal fun chainCardCountForTest(): Int = chainCards.childCount

    // -- the player's presses -------------------------------------------------------------

    /**
     * The bar, wired to the player and to the session.
     *
     * The bar paints itself from the player's states (`reportPlayback`) and from the queue's states (the
     * presses below paint shuffle and stop-after), and it is the only thing in the window that presses the
     * transport at all. The ticker is what keeps the time and the strip honest: Media3 has no "position
     * changed" callback, so a playing file is read on a beat, the same way a desktop bar's timer does it.
     */
    private fun bindPlaybar() {
        playbar.onPlayPause = { pressPlayPause() }
        playbar.onPrevious = { pressPrevious() }
        playbar.onNext = { pressNext() }
        playbar.onShuffle = { pressShuffle() }
        playbar.onStopAfter = { pressStopAfter() }
        playbar.onSeek = { positionMs -> player.exo.seekTo(positionMs) }
        playbar.onVolume = { percent -> volume.setLevel(percent * volume.maxLevel / 100) }
        playbar.showProgress(0L, 0L)
        startTicker()
    }

    /** The bar's beat: read the player, paint the strip. Stops with the activity. */
    private fun startTicker() {
        ticker.removeCallbacksAndMessages(null)
        val beat = object : Runnable {
            override fun run() {
                val exo = player.exo
                val length = exo.duration
                playbar.showProgress(exo.currentPosition, if (length < 0L) 0L else length)
                ticker.postDelayed(this, beatMs)
            }
        }
        ticker.postDelayed(beat, beatMs)
    }

    /**
     * The player page's one press.
     *
     * A file the phone already has is put on the player; a file it does not have comes off the host and
     * onto the player. The take's answer arrives on the view model's worker thread, so the play that
     * follows it is posted back to the window's thread - Media3, like every other Android player, is
     * built to be pressed from the thread its window runs on.
     */
    private fun pressTake() {
        val track = selectedTrack()
        if (track == null) {
            statusLine.text = "Pick a file in the list first."
            return
        }
        model.take(track) { arrived, note, file ->
            runOnUiThread {
                statusLine.text = note
                if (arrived) startTrackFile(track, file) else playerLine.text = note
            }
        }
    }

    /** Put a track on the player from the beginning, and stand the session on it. */
    private fun startTrack(track: Track) = startTrackFile(track, model.fileFor(track))

    /**
     * Put a file on the player from the beginning, and stand the session on it.
     *
     * The player is not asked for a file the phone does not have. It used to be, and what came back was a
     * source error two seconds deep in Media3 and a window that said nothing.
     */
    private fun startTrackFile(track: Track, file: File) {
        if (!file.isFile) {
            playerLine.text = "${track.name} is not on the phone yet - Take it first."
            return
        }
        queue.select(track.name)
        trackList.setItemChecked(queue.index, true)
        playingTrack = track
        finishedTrack = null
        playbar.showProgress(0L, 0L)
        player.play(file)
        putKeyboardAway()
        // The phone can be muted - its own audio policy ducks and mutes this stream under its own sound -
        // and a file played into a muted phone is a file played into nobody. The note is kept so the state
        // line carries it, because the player's own "Playing." arrives after it and would otherwise wipe
        // the only words explaining why the sound is quiet.
        if (volume.raiseFromMute()) {
            playedWithQuietPhone = true
            playerLine.text =
                "Playing - the phone's volume was at 0, so it is at ${volume.quietComfortLevel} now."
        }
    }

    /**
     * The play bar's middle button. It does what pressing it would do right now, which is the desktop's
     * rule for the same button: start a stopped track, pause a playing one, start a finished one from the
     * top.
     */
    private fun pressPlayPause() {
        val finished = finishedTrack
        if (finished != null) {
            startTrack(finished)
            return
        }
        val current = playingTrack
        if (current == null) {
            val picked = selectedTrack()
            if (picked == null) {
                playerLine.text = PlaybackWords.nothingPlaying
                return
            }
            startTrack(picked)
            return
        }
        // A player let go of by "stop after current" has no media item left: pressing Play there starts the
        // track again rather than asking a stopped player to play nothing.
        if (player.exo.playbackState == Player.STATE_IDLE) {
            startTrack(current)
            return
        }
        if (player.exo.isPlaying) player.pause() else player.exo.playWhenReady = true
    }

    private fun pressPrevious() {
        val moved = queue.previous()
        if (moved == null) {
            playerLine.text = PlaybackWords.noPrevious
            return
        }
        playAt(moved)
    }

    private fun pressNext() {
        val moved = queue.next()
        if (moved == null) {
            playerLine.text = PlaybackWords.noNext
            return
        }
        playAt(moved)
    }

    private fun playAt(position: Int) {
        val track = model.tracks.value.getOrNull(position) ?: return
        trackList.setItemChecked(position, true)
        startTrack(track)
    }

    private fun pressShuffle() {
        val on = queue.toggleShuffle()
        playbar.paintShuffle(queue.shuffled)
        playerLine.text = if (on) PlaybackWords.shuffleOn else PlaybackWords.shuffleOff
    }

    private fun pressStopAfter() {
        queue.cycleStopAfter()
        // The square, in its three states: nothing at off, the amber of "this track is the last one", the
        // red of "every track stops when it ends" - `#stopAfterBtn`'s three rules in `stylesheet.py`, and
        // the reason the square carries a field and not a caption.
        playbar.paintStopAfter(queue.stopAfter)
        playerLine.text = queue.stopAfterWords()
    }

    /**
     * A file ran to its end. This is where "stop after current" and shuffle live, and it is the same on
     * the desktop: a track ending advances to the next one, stops when the button says to, and spends a
     * "once" on the way.
     */
    private fun trackFinished() {
        val finished = playingTrack ?: return
        finishedTrack = finished
        val armed = queue.stopAfter
        if (queue.shouldStopAfterCurrent()) {
            playbar.paintStopAfter(queue.stopAfter)
            playerLine.text = if (armed == StopAfter.ALWAYS) PlaybackWords.stoppedAfterAlways
            else PlaybackWords.stoppedAfterOnce
            player.stop()
            return
        }
        val moved = queue.next()
        if (moved == null) {
            playerLine.text = PlaybackWords.noNext
            return
        }
        val next = model.tracks.value.getOrNull(moved) ?: return
        trackList.setItemChecked(moved, true)
        if (!model.fileFor(next).isFile) {
            // Advancing onto a track that is not on the phone is not the player failing. It is the end of
            // what this phone can play by itself, and saying so is what keeps a session from looking stuck.
            playerLine.text = "${next.name} is not on the phone yet - Take it first."
            player.stop()
            return
        }
        startTrack(next)
    }

    // -- window helpers -------------------------------------------------------------------

    /**
     * A list of rows a thumb can hit.
     *
     * The framework's own row layouts are the size they are for a finger, and a `ListView` with
     * `CHOICE_MODE_SINGLE` gives a row that is picked a look of its own for nothing; the list of files is
     * picked from, so the rows are picked on, which means the row that is picked has to be findable in a
     * list that is half a screen of text.
     */
    private fun readableRows(rowLayout: Int): ArrayAdapter<String> =
        object : ArrayAdapter<String>(this, rowLayout) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = super.getView(position, convertView, parent) as TextView
                row.apply {
                    textSize = 14f
                    setPadding(dp(4), dp(12), dp(4), dp(12))
                    maxLines = 2
                }
                return row
            }
        }

    /** A press the thumb can reach: the framework's button, with the size a thumb hits at. */
    private fun fileButton(label: String, action: () -> Unit): Button = Button(this).apply {
        text = label
        textSize = 16f
        setOnClickListener { action() }
    }

    /**
     * The one press in a header. It is drawn with the window's accent, which is the only place a
     * `colorAccent` is used on purpose in this app; a label on a header is not a press, which is the point
     * of the header's first column.
     *
     * The tooltip is the desktop's hover text. A phone has no hover, so it arrives on a long press, which
     * is the one gesture a phone has that asks a control what it is without pressing it.
     */
    private fun topButton(label: String, tooltip: String, action: () -> Unit): Button = Button(this).apply {
        text = label
        contentDescription = tooltip
        tooltipText = tooltip
        textSize = 16f
        setOnClickListener { action() }
    }

    /**
     * The keyboard, put away.
     *
     * It covers half the screen while it is up, which is exactly the half holding the list a person is
     * picking from: a page that closes has a window that is not on screen any more, so it does not need a
     * press - the system takes the keyboard with it - and a press that has done its work needs its boxes
     * taken off the screen.
     */
    private fun putKeyboardAway() {
        val manager = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        currentFocus?.let {
            manager.hideSoftInputFromWindow(it.windowToken, 0)
        }
        window.decorView.post {
            window.decorView.findFocus()?.let {
                manager.hideSoftInputFromWindow(it.windowToken, 0)
            }
        }
    }

    /** The row the person is on, in the order they are seeing it. */
    private fun selectedTrack(): Track? {
        val position = trackList.checkedItemPosition
        if (position == ListView.INVALID_POSITION) return null
        return trackRows.getOrNull(position)
    }

    /**
     * A device-independent pixel in a screen pixel.
     *
     * A `dp` is the size the density says it is, and a window built with pixels gets a screen whose text
     * is set by the screen, not by the person.
     */
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /**
     * The states, watched.
     *
     * The desktop's card callbacks are the desktop's way of doing this; a phone has no callbacks in its
     * own model, it has flows, and watching a flow is the way a window on a phone is kept from reading the
     * model on a beat. The work each one does is the work on the window's own thread; the
     * `collectLatest` takes the previous one's work out of the way before starting the next, so a burst of
     * cards cannot queue a pile of rebuilds behind itself.
     */
    private fun readFlows() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    model.status.collectLatest { note ->
                        statusLine.text = note
                        syncStatusLine.text = note
                        addChainStatusLine.text = note
                        settingsStatusLine.text = note
                    }
                }
                launch { model.chains.collectLatest { rebuildCards() } }
                launch { model.tracks.collectLatest { showTracks(it) } }
                launch {
                    model.found.collectLatest { cards ->
                        foundChains = cards
                        foundAdapter.clear()
                        cards.forEach { card -> foundAdapter.add(card.label) }
                    }
                }
            }
        }
    }

    /**
     * The list of files the player page shows: the tracks of the chain the player page is on, in the
     * order the view model puts them.
     *
     * The rows carry the name and, when the phone has the file, its length. A phone's list has to say
     * which of its files it can play by itself, because the take's answer depends on it.
     */
    private fun showTracks(tracks: List<Track>) {
        val keep = trackRows.map { it.name }
        trackRows = tracks
        val playing = model.playingChain.value
        val folder = playing?.let { model.folderFor(it) }
        val rows = tracks.map { track ->
            if (folder != null && track.isOnPhone(folder)) {
                "${track.name}  (${track.size / 1024 / 1024} MB)"
            } else {
                "${track.name}  - not on the phone"
            }
        }
        trackAdapter.clear()
        rows.forEach { trackAdapter.add(it) }
        // The pick is kept by the file's name and not by its number: a chain's list is rebuilt on every
        // open, and the file a person is on does not move.
        keep.getOrNull(queue.index)?.let { name ->
            val position = tracks.indexOfFirst { it.name == name }
            if (position >= 0) {
                queue.select(name)
                trackList.setItemChecked(position, true)
            }
        }
    }

    /** The window's own back press, so a relaunch after a system kill opens where it opened. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        showPlayerPage()
    }
}

/**
 * The player. A file taken from a chain is played from where it lies on the phone - Media3 reads the local
 * file, so nothing about playback depends on the network, and a file taken in a session two weeks ago plays
 * exactly as one taken a second ago.
 *
 * The audio attributes are the whole reason this class exists rather than being one line. A player built
 * without them plays out on the phone's media stream having never asked the phone for the right to be the one
 * making sound: the phone then ducks it to a quarter of its volume under any other sound, and takes the
 * stream away entirely at the first system sound. That is exactly the music that plays barely audibly, stops
 * when the notification shade comes down, and will not start again - and `handleAudioFocus` is what makes the
 * player ask for the stream, hand it over when the phone takes it, and take it back when the phone offers it.
 *
 * The renderers factory is the other half of why it is not one line: it is where the thirty percent that
 * every track gets before the phone's volume applies is put into the audio path (see [BoostedAudio]).
 */
class PhonePlayer(
    context: Context,
    private val renderers: RenderersFactory = BoostedRenderersFactory(context),
) {

    /** The renderers this player plays with, which is what a check reads. */
    val renderersFactory: RenderersFactory get() = renderers

    /** How much louder a track is than the file on the phone, before the phone's dial does anything. */
    val boost: Float get() = BoostedAudio.GAIN

    val exo: ExoPlayer = ExoPlayer.Builder(context)
        .setRenderersFactory(renderers)
        .setAudioAttributes(
            // Media3's own attributes type, not `android.media.AudioAttributes`: the player takes its own. The
            // usage and content it names are Media3's `C.USAGE_MEDIA` and `C.AUDIO_CONTENT_TYPE_MUSIC`, which are the
            // phone's own `USAGE_MEDIA` and `CONTENT_TYPE_MUSIC` values - the phone's audio policy is what the
            // player is talking to.
            androidx.media3.common.AudioAttributes.Builder()
                .setUsage(androidx.media3.common.C.USAGE_MEDIA)
                .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            /* handleAudioFocus = */ true,
        )
        .build()

    init {
        // A player that plays on into a phone whose headphones just came out plays into nobody.
        exo.setHandleAudioBecomingNoisy(true)
    }

    fun play(file: File) {
        exo.setMediaItem(MediaItem.fromUri(file.toURI().toString()))
        exo.prepare()
        exo.playWhenReady = true
    }

    /** Put the file on hold, with its place kept. The phone's focus loss does this, and Pause does it. */
    fun pause() {
        exo.pause()
    }

    /** Let go of the file and the decoder. Play picks a file up again from the top. */
    fun stop() {
        exo.stop()
    }

    /**
     * Every reason the player stops, in the words Media3 gives. A `Source error` alone is the message the
     * first emulator run produced and taught nothing; the cause underneath it - the file that was not there,
     * the bytes that are not audio, the decoder that refused - is the part a person needs.
     */
    fun reportErrors(report: (String) -> Unit) {
        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                val reason = error.cause?.message ?: error.message ?: "the player refused the file"
                report("${error.errorCodeName} - $reason")
            }
        })
    }

    /**
     * Which state the player is in, in words. A player that lost audio focus is sitting there looking ready
     * and is not playing; without this, a pause, a lost stream, and a finished file are the same silent
     * window, which is the "buggy state" the first emulator run was in.
     *
     * Two callbacks, not one. `onPlaybackStateChanged` says nothing when a Pause is pressed - the player is
     * READY before and READY after, and only its `playWhenReady` moves - so `onPlayWhenReadyChanged` is the
     * one that can say "Paused", and it is also the one that names the reason the phone took the sound away.
     */
    fun reportState(report: (String) -> Unit) {
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                report(
                    when (state) {
                        Player.STATE_IDLE -> "The player is stopped."
                        Player.STATE_BUFFERING -> "The player is getting ready."
                        Player.STATE_ENDED -> "The file has finished."
                        else -> playingOrPaused(exo.playWhenReady)
                    }
                )
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                report(playingOrPaused(playWhenReady) + " " + reasonWords(reason))
            }
        })
    }

    /**
     * Which of the states a play bar cares about the player is in.
     *
     * The bar's middle button says what pressing it would do, so it has to be told when the player starts,
     * pauses, finishes, and stops - the same four facts the desktop's `_update_play_button` is called for.
     * Both callbacks again, for the same reason [reportState] uses both: a Pause moves only
     * `playWhenReady`, and a finished file moves only the playback state.
     */
    fun reportPlayback(report: (Playback) -> Unit) {
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                report(classify(state, exo.playWhenReady))
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                report(classify(exo.playbackState, playWhenReady))
            }
        })
    }

    /**
     * The one fact a playing session runs on: a file ran to its end.
     *
     * Advancing to the next track, stopping because "stop after current" is armed, and spending a "once" are
     * all decided by whoever is watching for this. A phone that never hears it is a phone whose session stops
     * after the first track and calls that playing.
     */
    fun reportFinished(report: () -> Unit) {
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) report()
            }
        })
    }

    private fun classify(state: Int, playing: Boolean): Playback = when (state) {
        Player.STATE_IDLE -> Playback.STOPPED
        Player.STATE_BUFFERING -> Playback.GETTING_READY
        Player.STATE_ENDED -> Playback.ENDED
        else -> if (playing) Playback.PLAYING else Playback.PAUSED
    }

    private fun playingOrPaused(playing: Boolean): String = if (playing) "Playing." else "Paused."

    /**
     * The phone's own reason for taking the sound away, in the words a person reads on a phone screen.
     *
     * Three named reasons and a number. Media3 1.5.1 names `AUDIO_FOCUS_LOSS`, `AUDIO_BECOMING_NOISY` and
     * `REMOTE` on `Player`; the reasons the older Android media library named (`USER_PRESENT`, `MUTED`) and
     * the suppression reason a later Media3 names are not in the version this app compiles against, so an
     * unrecognised reason says its number rather than a story.
     */
    private fun reasonWords(reason: Int): String =
        when (reason) {
            1 -> "You pressed Pause." // C.PLAY_WHEN_READY_CHANGE_REASON_USER - the phone says the press came from us
            Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ->
                "The phone took the sound away - something else is playing."
            Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY ->
                "The phone took the sound away because nothing is plugged into it."
            Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE -> "Something outside the app asked for this."
            else -> "The phone paused it (reason $reason)."
        }

    fun release() {
        exo.release()
    }
}

/**
 * The four states a phone's player is in, and the only states a play bar is built on.
 *
 * The four are the desktop's play button's four rules verbatim. A phone has no play button in a header, and
 * the bar's middle button has to say what pressing it would do right now, which is the same four facts.
 */
enum class Playback { GETTING_READY, PLAYING, PAUSED, ENDED, STOPPED }

