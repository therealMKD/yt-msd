// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The window, in four pages.
package mkd.ytmsd.phone

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.view.WindowManager
import android.widget.Button

import android.widget.EditText
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import dev.ytmsd.protocol.Protocol
import java.io.File
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * `ComponentActivity` for what it brings - a view-model store, a lifecycle, a saved-state registry - and
 * a window built in code from framework views, so the app needs no resource files: the manifest's
 * framework theme is the theme.
 */
class MainActivity : ComponentActivity(), PlaybackStage {

    internal val model: SyncViewModel by viewModels { modelFactoryForChecks ?: ViewModelProvider.NewInstanceFactory() }

    internal lateinit var player: PhonePlayer

    /** The phone's media volume: the bar's slider and the phone's own keys are the same dial (see [PhoneVolume]). */
    private lateinit var volume: PhoneVolume

    /**
     * What this window has asked the player to report to it - the state line, the bar's middle button,
     * the finished-track rule, the player's own reasons for stopping.
     */
    private val playerHooks = mutableListOf<AutoCloseable>()

    /**
     * The last YouTube play order this window put on the player.
     * The order stands on the view model's flow (see [StreamPlay.order]), so a window that starts
     * reading - a rebuild for a new screen, a screen that came back - is handed the last order a
     * person pressed.
     */
    private var playedStreamOrder = 0L

    /** What [onSaveInstanceState] wrote about the page and the search, read back in [applyRestoredPage]. */
    private var restoredPageKey = PAGE_PLAYER
    private var restoredSearchText: String? = null
    private var restoredSearchOpen = false

    private var volumeWatch: AutoCloseable? = null
    private var playedWithQuietPhone = false

    /**
     * Read by the window checks in [SyncPageTest]: the lines each page carries its status on, and the
     * lists each page owns exactly one of.
     */
    internal lateinit var statusLine: TextView
    internal lateinit var playerLine: TextView
    internal lateinit var syncStatusLine: TextView
    internal lateinit var addChainStatusLine: TextView

    /**
     * The Sync page's note about the chains waiting behind the one that is syncing, and gone when
     * nothing is.
     */
    internal lateinit var syncQueuedLine: TextView
    internal lateinit var settingsStatusLine: TextView

    /**
     * The player page's two lines of news, carried in a block of their own so a window that has gotten
     * short can put them side by side on one line.
     * See [applyWindowShape].
     */
    internal lateinit var statusBlock: LinearLayout

    /**
     * The window's four pages and the presses that move between them.
     * A page that is not showing is `GONE`: it takes no space, draws nothing, and cannot be pressed
     * through the page a person is looking at.
     */
    internal lateinit var playerPage: LinearLayout
    internal lateinit var syncPage: LinearLayout
    internal lateinit var addChainPage: LinearLayout
    internal lateinit var settingsPage: LinearLayout

    /** The Sync page's header row, so a check can read the order of the page's own presses. */
    internal lateinit var syncHeader: LinearLayout
    internal lateinit var syncButton: Button
    internal lateinit var settingsButton: Button
    internal lateinit var addChainButton: Button
    internal lateinit var cancelButton: Button
    internal lateinit var forceAllButton: Button

    /**
     * The player page's tabs, the tab strip's own row of presses.
     * The tab strip and the search tab's pane take the same place on the page: the list of a chain's
     * songs, and the words of the tab that is not a chain.
     */
    internal lateinit var tabStrip: TabStrip
    internal lateinit var searchPane: LinearLayout

    /** The YouTube tab's own search box and Search press, and the scrollable list of rows it fills. */
    internal lateinit var ytSearchField: EditText
    internal lateinit var ytSearchButton: Button
    internal lateinit var ytResults: LinearLayout

    /** The tab row's magnifying glass, and the search field it opens under the tabs. */
    internal lateinit var searchButton: Button
    internal lateinit var searchField: EditText
    /** The search field's row (the field plus its clear press), shown and hidden as one. */
    internal lateinit var searchRow: LinearLayout
    /** The press at the right end of the search field that empties it, showing the whole tab again. */
    internal lateinit var searchClear: Button

    /** The rows the player list is showing, so a row's number is the model's track number. */
    private var trackRows: List<Track> = emptyList()

    /** The tab last painted, so moving to a new tab clears the search field and staying does not. */
    private var lastShownKey: String? = null

    /**
     * Which row was pressed twice.
     * A row pressed once is the row the bar works on; a row pressed twice is the press that takes the
     * file and plays it.
     */
    private val rowTaps = RowTaps()

    /** Which header press was made twice. */
    private val syncTaps = RowTaps()

    /**
     * The clock the double tap is measured on.
     * A window check names its own clock, because a check cannot make a phone's clock run two taps
     * half a second apart.
     */
    internal var tapClockForChecks: () -> Long = { android.os.SystemClock.elapsedRealtime() }

    /** The chain cards, one per chain, and the Add Chain page's list of what a scan found. */
    internal lateinit var chainCards: LinearLayout
    internal lateinit var trackList: ListView
    internal lateinit var foundList: ListView
    internal lateinit var trackAdapter: TrackRowAdapter
    internal lateinit var foundAdapter: ArrayAdapter<String>

    /**
     * The Add Chain page's boxes, and the Settings page's.
     * No port box: a chain's port is what a scan answered on, and a chain typed by hand is a chain on
     * the port a host listens on by default.
     */
    internal lateinit var chainNameBox: EditText
    internal lateinit var codeBox: EditText
    internal lateinit var hostIpBox: EditText
    internal lateinit var intervalBox: EditText
    /** The Settings page's developer mode switch. It is pressed, not typed, and a check reads its side. */
    internal lateinit var developerBox: Switch

    /**
     * The Settings page's "Shuffle across tabs" switch, off for a phone that has never been asked.
     * It is the phone's own answer about its own tabs, so it sits beside developer mode and not on a
     * chain's card: a card's press would be one PC's answer to a question about every PC the phone is
     * joined to.
     */
    internal lateinit var shuffleTabsBox: Switch

    /** The Settings page's "Show playback notification" switch. */
    internal lateinit var playbackNotifyBox: Switch

    /**
     * The Settings page's "Keep album art" switch.
     * It is the phone's own answer about its own memory, like the two switches above it: the Archive's
     * answers are kept on this phone, in the files of the phone's choosing, and a chain's card has
     * nothing to say about them.
     */
    internal lateinit var albumArtBox: Switch

    /** The Settings page's line about what the album art cache is holding (see [CoverCache.wordsForReadout]). */
    internal lateinit var albumArtLine: TextView

    /**
     * The Settings page's line about what the chains are holding - the phone's one total for its own
     * music (see [ChainSettings.dataWords]).
     */
    internal lateinit var dataLine: TextView

    /**
     * The Settings page's list of the links this app answers when something outside it asks.
     * Not a setting - nothing on it is pressed - but the words a person needs to make a launcher
     * shortcut or an assistant ask at all. It is a block of raw `ytmsd://` shapes, so it is put on the
     * page only with Developer mode standing on (see [paintAskShapes]).
     */
    internal lateinit var voiceLine: TextView

    /** The line that leads into [voiceLine], and rides on and off the page with it. */
    internal lateinit var voiceLeadLine: TextView

    /**
     * The Settings page's "Play when a car connects" switch.
     * The one setting on this page whose off side is the default, because it is the one setting that
     * lets the app make a sound nobody pressed.
     */
    internal lateinit var carPlayBox: Switch

    /**
     * The Settings page's line under that switch - which car the phone is waiting for, and whether the
     * phone has let the app see its Bluetooth at all (see [CarAutoPlay.settingsWords]).
     */
    internal lateinit var carPlayLine: TextView

    /**
     * The Settings page's picking of which paired device is the car.
     * Buttons in a column rather than a pop-up, the way every other choice this app offers is offered
     * - and they are built when the page is opened, because they are a question asked of the phone's
     * Bluetooth at that moment and not a list the app keeps.
     */
    private lateinit var carChoiceRow: LinearLayout

    /** The phone's own leave to let this app see its Bluetooth, asked for when the switch is turned on. */
    private val bluetoothLeave =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            // The switch follows the phone's answer, the way the notification switch does: a switch
            // standing on a listener the phone will not let the app make is a switch lying about the
            // car.
            if (!granted && model.carAutoPlay.value) model.setCarAutoPlay(false)
        }

    /** Has this window asked the phone for its Bluetooth? Asked once per window. */
    private var askedBluetoothLeave = false

    /** The phone's own leave to show a notification, asked for when the switch is turned on (see [askNotificationLeave]). */
    private val notificationLeave =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            // The switch follows the phone's answer. A person who said no is not given a switch
            // standing on a notification this phone will not show, and the watcher on the flow takes
            // the setting - and the service with it - back off.
            if (!granted && model.playbackNotification.value) model.setPlaybackNotification(false)
        }

    /** Has this window asked the phone for its leave to show a notification? Asked once per window. */
    private var askedNotificationLeave = false

    /**
     * The phone's leave to read the name of the network it is standing on, asked for on the press that
     * wants a chain bound to that network.
     */
    private val wifiLeave =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val key = chainAwaitingWifiLeave
            chainAwaitingWifiLeave = null
            if (!granted) wifiLeaveRefused = true
            val chain = key?.let { wanted -> model.chains.value.firstOrNull { it.key == wanted } }
            if (granted) chain?.let { pressWifi(it) } else
                chain?.let { sayWifi(WifiBind.refused(it.cardName(), wifiLeaveThisPhoneWants())) }
        }

    /** The chain a card's Wi-Fi press was made on, held across the phone's answer about its Wi-Fi. */
    private var chainAwaitingWifiLeave: String? = null

    /** Has this window been told no about the phone's Wi-Fi? Once it has, the box is not put up again. */
    private var wifiLeaveRefused = false

    /**
     * The phone's leave to use its own camera, asked for on the press that points the phone at a desktop's
     * screen and never before, the way the notification's leave and the car's leave are asked for.
     * A person who says no is told what they are left with, and the Add Chain page still works: its Scan still
     * finds a host's visible chains, and a code can still be typed.
     */
    private val cameraLeave =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) chainCodeScan.launch(Intent(this, QrScannerActivity::class.java))
            else model.readChainCode(null,
                "This phone would not let the app use its camera. Type the code, or press Scan.")
        }

    /**
     * The camera window, and what it brought back.
     * A code that named one chain fills the page's boxes by itself, because there is nothing to choose; a code
     * that named several waits for the person to press the one they meant in the list under the boxes, which is
     * what that list is for.
     */
    private val chainCodeScan =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { reply ->
            val read = model.readChainCode(
                reply.data?.getStringExtra(QrScannerActivity.EXTRA_TEXT),
                reply.data?.getStringExtra(QrScannerActivity.EXTRA_WORDS),
            )
            if (read && model.found.value.size == 1) fillBoxesFrom(model.found.value.first().chain)
        }


    private var pickedPort = Protocol.SYNC_PORT_START

    /** The shape the Add Chain page is about to write onto the chain it is making. */
    private var pickedQuality = ChainSync.QUALITY_DEFAULT

    /** The Add Chain page's own line about [pickedQuality]. */
    private var shapeLabel: TextView? = null



    private lateinit var playbar: Playbar

    /**
     * The layer the play bar is expanded into: the now-playing sheet, the topmost layer of the window.
     * The bar is a member of the player page **or** a member of this sheet, never of both - it is the
     * one bar the window has, and it changes its shape by changing its place (see [showNowPlaying]).
     */
    internal var nowPlayingSheet: FrameLayout? = null

    /** Whether the play bar stands expanded on [nowPlayingSheet] (see [showNowPlaying]). */
    private var nowPlaying = false

    /**
     * The sheet's own travel, whichever way it is going: the one thing the next ask for the sheet
     * cancels.
     */
    private var sheetTravel: ValueAnimator? = null

    /**
     * The last travel the window asked the sheet's layer to make: from where the layer stood, to where
     * it is going, in pixels.
     * For checks. A harness that runs with its animations switched off cannot catch the layer halfway
     * down the window, and should not be made to look like it can.
     */
    internal var lastSheetTravelForChecks: Pair<Float, Float>? = null

    private val ticker = Handler(Looper.getMainLooper())
    private val beatMs = 250L
    // The keyboard's state on the last insets pass. The search field's focus is taken away only when
    // the keyboard falls from up to down - never on the open animation, where the keyboard is on its
    // way up and the insets briefly read it as not-yet-visible.
    private var keyboardWasUp = false

    /**
     * The playing session, the file on the player, and the file that finished - read from
     * [PhonePlayback] and written into it, and not kept here.
     */
    private val queue: PlayQueue get() = PhonePlayback.queue
    private var playingTrack: Track?
        get() = PhonePlayback.playingTrack
        set(value) { PhonePlayback.playingTrack = value }
    private var finishedTrack: Track?
        get() = PhonePlayback.finishedTrack
        set(value) { PhonePlayback.finishedTrack = value }

    /**
     * The YouTube tab's own session, kept beside the chain's fields and not in place of them.
     * [youtubeCount] is how many playable rows the search answered with, read from the view model's
     * `searchCount`; the play bar shows on the YouTube tab only when it is above zero.
     */
    private var youtubeCount: Int = 0
    private var finishedHit: Boolean = false
    private val ytRows = ArrayList<TextView>()
    private var ytChecked: Int = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The desktop is dark: `mode` resolves to Dark on this machine, and the bar is painted with
        // that stylesheet (see [DesktopPalette]).
        setTheme(android.R.style.Theme_Material_NoActionBar)
        // The accent the window paints with is the accent the phone ships: `colorAccent` is the colour
        // the framework paints a progress bar, a selected tab and a picked row with, and the bar, the
        // tab strip, the volume slider and the mode fields are all painted from [DesktopPalette.accent]
        // - so reading it once, here, before any view is built, is the one place the phone's accent
        // enters the window.
        DesktopPalette.useSystemAccent(this)
        // The app is built for a phone standing up.
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        model.init(applicationContext)
        volume = PhoneVolume(this)
        setContentView(buildWindow())
        // The player is the view model's, not this window's. A phone rebuilds its window to change its
        // screen, and a player inside the window is a player that dies in the middle of a track on
        // every one of those, with a second player built behind it.
        player = model.playerFor(applicationContext)
        // The playing asks its questions of this window from now until this window is destroyed (see
        // [PlaybackStage] and [PhonePlayback.stage]).
        PhonePlayback.stage = this
        bindPlaybar()
        applyWindowShape()
        watchKeyboard()
        // The player's own reasons for stopping belong on the window's status line. Without this a pull
        // that never landed, a file that is not audio, and a decoder that refused are all the same
        // silent nothing, which is exactly what the first run on the emulator produced.
        playerHooks += player.reportErrors { problem -> playerLine.text = "The player stopped: $problem" }
        // A player that took audio focus and lost it is a player that is sitting there looking ready.
        // Saying which of Playing / Paused / Stopped it is is the difference between a pause and a
        // mystery.
        playerHooks += player.reportState { state ->
            playerLine.text =
                if (playedWithQuietPhone) "$state  (the phone's volume was at 0, so it is at ${volume.quietComfortLevel})"
                else state
        }
        // The play bar's button says what pressing it would do right now - start a stopped track, pause
        // a playing one, start a finished one again from the beginning - which is the desktop's rule
        // for the same button, and the reason it is redrawn from the player's states rather than from
        // our presses.
        playerHooks += player.reportPlayback { state ->
            playbar.paintPlay(if (finishedTrack != null || finishedHit) Playback.ENDED else state)
        }
        // A track that ran to its end is where "stop after current" and shuffle are decided, exactly as
        // it is on the desktop: this is the only place a session advances itself, and the only place a
        // "once" is spent.
        playerHooks += player.reportFinished { trackFinished() }
        // A car's Bluetooth coming up can look, to a phone's audio policy, like the sound has nowhere
        // left to go - and Media3 stops a player that believes it. The app puts its own sound back:
        // once, and only in the moment after a car arrived (see [PhonePlayback.putSoundBackOnForCar]).
        playerHooks += player.reportRouteLoss { PhonePlayback.putSoundBackOnForCar(System.currentTimeMillis()) }
        playbar.paintStopAfter(queue.stopAfter)
        playbar.paintShuffle(queue.shuffled)
        // The phone's volume moves under the hardware keys, a headset, and a system slider. The bar follows.
        volumeWatch = volume.follow { level -> playbar.showVolume(level, volume.maxLevel) }
        playbar.showVolume(volume.level, volume.maxLevel)
        restoreSession(savedInstanceState)
        readFlows()
        applyRestoredPage()
        installBackPress()
        // A window the phone built because something outside it asked for a thing in words is asked
        // *after* it is standing: every ask works on the tabs, the rows and the session, and those only
        // exist once the flows have been read and the page put back. A warm start is asked in
        // [onNewIntent] instead.
        answerTheAsk(intent)
    }

    override fun onResume() {
        super.onResume()
        // The screen came back, which is the moment this phone starts paying for a connection again: a
        // host parked open off screen is only pings, and a pass of the interval off screen is a radio
        // nobody is looking at. Asked before the overdue pass below, so the pass this window's absence
        // missed is allowed to run the moment there is a window to show it in.
        model.appCameOnScreen()
        startTicker()
        // The phone has handed this window its screen back, which is the moment the app can first know
        // that the interval's timer has been asleep with it. A pass that came due while the window was
        // away runs now, and a pass that is not due stays off the radio ([autoSyncPassIfOverdue]).
        model.autoSyncPassIfOverdue()
    }

    /**
     * The phone has changed its screen, and this window asked for the change: it is not being torn down
     * and built again, it is being laid out again.
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        applyWindowShape()
    }

    /** Is this window short - the phone lying sideways, a window sharing its screen, a foldable half open? */
    private fun isShortWindow(): Boolean = resources.configuration.screenHeightDp < SHORT_WINDOW_DP

    /**
     * Lay the bar's strip and the player page's lines for the window this phone is giving the app right
     * now.
     */
    private fun applyWindowShape() {
        val short = isShortWindow()
        playbar.setBand(short)
        if (!::statusBlock.isInitialized) return
        statusBlock.orientation = if (short) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        val news = if (short) 1 else STATUS_LINES
        statusLine.maxLines = news
        playerLine.maxLines = news
        // Side by side the pair are two weighted halves of one row; standing up they are the full width
        // of the page stacked in a column, with the player's line pulled 4 dp up onto the news line
        // above it.
        for ((index, line) in listOf(statusLine, playerLine).withIndex()) {
            line.layoutParams = LinearLayout.LayoutParams(
                if (short) 0 else LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                if (short) 1f else 0f,
            ).apply { topMargin = if (short || index == 0) 0 else -dp(4) }
        }
    }

    override fun onStop() {
        super.onStop()
        // The ticker goes with the window in every case: it writes this window's bar, and a window that
        // is going away - to be built again, or for good - has no bar left to write.
        ticker.removeCallbacksAndMessages(null)
        // A window that is off the screen has no sheet left to slide. The travel is ended where it is,
        // which puts the layer below the edge and the bar back in its row - the ask a stopped window
        // would otherwise leave running behind it, and writing a bar nobody is looking at.
        sheetTravel?.cancel()
        // The radio goes with the window too. A host this phone is still parked on is a ping every ten
        // seconds for as long as Android keeps this process, and the interval's pass wakes the same
        // radio, the CPU and the sync wake lock for a folder nobody is looking at - so both stop while
        // the phone is in a pocket. A sync that is mid-file is left running, socket and wake lock and
        // all: a person who started a library and locked the screen means the library to keep coming.
        model.appLeftTheScreen()
        // Nothing is asked of the sound here, and this is the whole of the reason the sound now goes on
        // when the shade comes down, the phone is locked, or another app is opened.
    }

    override fun onDestroy() {
        // The reports go back to the player before this window goes, because the player stays (see
        // [playerHooks]): a window that leaves them on it keeps writing a window that is gone.
        playerHooks.forEach { hook -> runCatching { hook.close() } }
        playerHooks.clear()
        volumeWatch?.close()
        volumeWatch = null
        ticker.removeCallbacksAndMessages(null)
        sheetTravel?.cancel()
        // The window's answer to the playing's questions goes back too. A rebuild hands it to the
        // window being built a moment later; a leaving for good hands it to nothing, and the playing
        // that goes with it goes by way of [SyncViewModel.releasePlayer] on the line below.
        if (PhonePlayback.stage === this) PhonePlayback.stage = null
        // The player is released when the person leaves the app, and not when the phone rebuilds the
        // window to change its screen.
        if (isFinishing) model.releasePlayer()
        super.onDestroy()
    }

    // -- the window's own session, across the phone's rebuilds of the window --------------

    private fun pageKey(): String = when {
        nowPlaying -> PAGE_NOW_PLAYING
        syncPage.visibility == View.VISIBLE -> PAGE_SYNC
        addChainPage.visibility == View.VISIBLE -> PAGE_ADD_CHAIN
        settingsPage.visibility == View.VISIBLE -> PAGE_SETTINGS
        else -> PAGE_PLAYER
    }

    /**
     * The window's own session, written down.
     * The view model keeps what the phone knows - the chains, the tabs, the interval, developer mode,
     * "always".
     */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PAGE, pageKey())
        outState.putString(KEY_PLAYING, playingTrack?.name)
        outState.putString(KEY_PLAYING_CHAIN, standingChainKey())
        outState.putString(KEY_FINISHED, finishedTrack?.name)
        outState.putBoolean(KEY_FINISHED_HIT, finishedHit)
        outState.putInt(KEY_TRACK_INDEX, queue.index)
        outState.putString(KEY_STOP_AFTER, queue.stopAfter.name)
        outState.putBoolean(KEY_SHUFFLED, queue.shuffled)
        outState.putInt(KEY_YT_CHECKED, ytChecked)
        outState.putInt(KEY_PORT, pickedPort)
        outState.putString(KEY_SHAPE, pickedQuality)
        outState.putLong(KEY_STREAM_ORDER, playedStreamOrder)
        outState.putString(KEY_SEARCH, searchField.text.toString())
        outState.putBoolean(KEY_SEARCH_OPEN, searchRow.visibility == View.VISIBLE)
    }

    /** Put [saved]'s session back on this window, before the flows paint it. */
    private fun restoreSession(saved: Bundle?) {
        saved ?: return
        restoredPageKey = saved.getString(KEY_PAGE) ?: PAGE_PLAYER
        restoredSearchText = saved.getString(KEY_SEARCH)
        restoredSearchOpen = saved.getBoolean(KEY_SEARCH_OPEN)
        pickedPort = saved.getInt(KEY_PORT, Protocol.SYNC_PORT_START)
        pickedQuality = saved.getString(KEY_SHAPE) ?: ChainSync.QUALITY_DEFAULT
        playedStreamOrder = saved.getLong(KEY_STREAM_ORDER)
        finishedHit = saved.getBoolean(KEY_FINISHED_HIT)
        ytChecked = saved.getInt(KEY_YT_CHECKED, -1)

        // The window comes back standing where the sound is. The chain the playing file belongs to is
        // saved with the file, so a session that had crossed into another tab comes back on that tab -
        // a window that came back on the tab it last showed would have a bar standing on a file that
        // tab does not have.
        val standingChain = saved.getString(KEY_PLAYING_CHAIN)
        if (standingChain != null && standingChain != model.selectedTabKey.value &&
            !PlayerTabs.isSearch(standingChain) && model.tabs.value.any { it.key == standingChain }
        ) model.selectTab(standingChain)

        val rows = model.tracks.value
        val standing = saved.getString(KEY_PLAYING)
        // The row the bar works on is not always the row the player is playing: one press on a row
        // stands the bar on it and plays nothing, and that is the row the bar's Play takes next. Both
        // are saved.
        playingTrack = standing?.let { name -> rows.firstOrNull { it.name == name } }
        finishedTrack = saved.getString(KEY_FINISHED)?.let { name -> rows.firstOrNull { it.name == name } }
        queue.restoreStopAfter(
            runCatching { StopAfter.valueOf(saved.getString(KEY_STOP_AFTER) ?: StopAfter.OFF.name) }
                .getOrDefault(StopAfter.OFF),
        )
        if (saved.getBoolean(KEY_SHUFFLED) != queue.shuffled) queue.toggleShuffle()
        // The list the session walks - this tab's rows, or every chain tab's files - is decided by the
        // shuffle and the Settings tick together, so it is worked out after both are back.
        reseedSession(model.tracks.value)
        val standingIndex = saved.getInt(KEY_TRACK_INDEX, -1)
        if (queue.index < 0 && standingIndex >= 0) queue.selectAt(standingIndex)
        // The bar's square and shuffle glyph are painted from `bindPlaybar` out of the saved "always",
        // which is the store's own rule; this window's session is the one that says "once" now.
        if (::playbar.isInitialized) {
            playbar.paintStopAfter(queue.stopAfter)
            playbar.paintShuffle(queue.shuffled)
            // The rebuilt window opens on the sheet with the session back on its file, so the sheet's
            // two lines are written from the session and not left at the words the bar was built with.
            paintNowPlayingReadouts()
        }
        paintCheckedRow()
    }

    /** The page and the search words, put back after the flows have painted the lists they paint from. */
    private fun applyRestoredPage() {
        when (restoredPageKey) {
            PAGE_SYNC -> showSyncPage()
            PAGE_ADD_CHAIN -> showAddChainPage()
            PAGE_SETTINGS -> showSettingsPage()
            else -> showPlayerPage()
        }
        // The sheet rides above the player page and above the rest, so it is put back last: a window
        // that came back on the sheet has to be standing on the player page under it first, because the
        // bar comes back into the page's bottom row and is moved up from there (see [showNowPlaying]).
        if (restoredPageKey == PAGE_NOW_PLAYING) showNowPlaying()
        // The window came back standing on this tab, so it is not a tab change, and a tab change is the
        // only thing that clears the search field (see [showTab]).
        lastShownKey = model.selectedTabKey.value
        restoredSearchText?.let { words ->
            if (words.isNotEmpty()) {
                searchRow.visibility = View.VISIBLE
                searchField.setText(words)
                model.setQuery(words)
            }
        }
        if (restoredSearchOpen == false) searchRow.visibility = View.GONE
        paintYtChecked()
        applyPlaybarVisibility()
    }

    /**
     * The window, built in code: four pages laid on top of one another in a frame that fills the
     * screen, with one of them on the screen at a time.
     * Each page is a column whose lists are weighted children, and the column is the page - **not**
     * inside a `ScrollView`.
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
            // The now-playing sheet rides above every page, and nothing rides above it: the expanded
            // bar covers the window with the recording that is playing, and it is the last thing the
            // phone's back press takes off.
            nowPlayingSheet = buildNowPlayingSheet()
            addView(nowPlayingSheet!!)
        }
        return root
    }

    /**
     * The now-playing sheet: the layer the play bar is expanded into.
     * A layer of the window and not a fifth page.
     */
    private fun buildNowPlayingSheet(): FrameLayout = NowPlayingSheet(this).apply {
        setBackgroundColor(windowBackgroundColour())
        visibility = View.GONE
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT,
        )
    }

    /**
     * The layer the expanded bar rides on, which takes no press while it is sliding away.
     * A sheet that travels is a sheet whose controls stay under a thumb while it travels: the bar goes
     * back to the row it lives in only once the sheet has left, because the sheet is that form of the
     * bar and not a picture of it.
     */
    private class NowPlayingSheet(context: Context) : FrameLayout(context) {
        /** Whether the layer is on its way out, and so takes the whole window's presses for itself. */
        var slidingAway = false

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean =
            slidingAway || super.onInterceptTouchEvent(event)

        override fun onTouchEvent(event: MotionEvent): Boolean =
            slidingAway || super.onTouchEvent(event)
    }

    /**
     * The colour the window's own theme paints its background with.
     * The sheet has to be opaque - a picture laid over a list of files with nothing behind it is a
     * picture with a list of files showing through it - and the colour it hides the pages with is the
     * colour the pages already stand on.
     */
    private fun windowBackgroundColour(): Int {
        val value = android.util.TypedValue()
        if (!theme.resolveAttribute(android.R.attr.windowBackground, value, true)) return SHEET_FALLBACK
        if (value.resourceId != 0) return runCatching { getColor(value.resourceId) }.getOrDefault(SHEET_FALLBACK)
        return when (value.type) {
            android.util.TypedValue.TYPE_INT_COLOR_ARGB8, android.util.TypedValue.TYPE_INT_COLOR_RGB8,
            android.util.TypedValue.TYPE_INT_COLOR_ARGB4, android.util.TypedValue.TYPE_INT_COLOR_RGB4,
            -> value.data

            else -> SHEET_FALLBACK
        }
    }

    /** The player's page: the chain's files, the one press that puts a file on the phone, and the bar. */
    private fun buildPlayerPage(): LinearLayout {
        val column = pageColumn()

        // The header carries the only ways off this page, at its right end. A person goes to the chains
        // now and then, so the way to them sits where the eye lands when the app opens and out of the
        // way of the bar a thumb is on the rest of the time.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            // Centre-vertical, so the logo, the Sync press and the gear share one middle line - the
            // presses sit level with the logo's centre. (The gear box carries no top margin any more;
            // the header's own centring is what lines the three up.)
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            // A wrapping width at a fixed height keeps the art's own square proportion and pins it to
            // the left, exactly where "yt-msd" began.
            ImageView(this).apply {
                setImageResource(R.drawable.logo)
                scaleType = ImageView.ScaleType.FIT_START
                adjustViewBounds = true
                contentDescription = "yt-msd"
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)),
        )
        // The weighted empty view eats the row's middle, so the Sync press and the gear stay pinned to
        // the header's right end the way the "yt-msd" text left them.
        header.addView(
            View(this),
            LinearLayout.LayoutParams(0, 0, 1f),
        )
        // The header's Sync press has two jobs: once opens the page that shows what the syncs are
        // doing, twice in a row orders every chain to sync (see [pressSyncHeader]).
        syncButton = topButton("Sync", "Sync") { pressSyncHeader() }
        syncButton.tooltipText = "Sync - press twice to sync every chain"
        settingsButton = gearButton { showSettingsPage() }
        header.addView(syncButton)
        header.addView(settingsButton)
        // The row gives the presses it holds the app's 6 dp between them ([Rounded.spaced]), and it is
        // given once every press is in - the space goes between the children, and not before the logo
        // or after the gear.
        Rounded.spaced(header)
        column.addView(header)

        statusLine = TextView(this).apply {
            val start = model.status.value
            text = start.text
            setTextColor(statusColor(start.kind))
            textSize = 14f
            maxLines = STATUS_LINES
            ellipsize = TextUtils.TruncateAt.END
        }

        // The player gets its own line. A take and a play can each have something to say at the same
        // moment, and one line telling both stories is a line that says the wrong thing about the thing
        // being watched.
        playerLine = TextView(this).apply {
            text = "Nothing playing."
            textSize = 14f
            maxLines = STATUS_LINES
            ellipsize = TextUtils.TruncateAt.END
        }
        // The pair travels in a block of its own.
        statusBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(statusLine, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ))
            addView(playerLine, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = -dp(4) })
        }
        column.addView(statusBlock)

        // The tabs, under the status area: one per chain, and the YouTube search tab. A phone's chains
        // are the machines its songs come from, and the list of songs a person is looking at is the
        // list of one of them - which is what a tab says, and is why the list below it has no chain's
        // name in front of every row.
        tabStrip = TabStrip(this)
        tabStrip.onPick = { key -> model.selectTab(key) }
        // A long press pins a tab so recency leaves it where the person put it; a long press on a tab
        // already pinned hands it back to recency. The tab strip scrolls side to side, so a phone with
        // more chains than the screen fits still reaches every tab.
        tabStrip.onTogglePin = { key -> model.togglePinned(key) }
        // The magnifying glass sits pinned at the right end of the tab row, out of the scrolling tabs,
        // so a thumb can reach it no matter how far the tabs have been scrolled.
        searchButton = searchButton { toggleSearch() }
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tabBar.addView(tabStrip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        tabBar.addView(searchButton, LinearLayout.LayoutParams(dp(44), dp(44)))
        column.addView(tabBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(4) })

        // The search field, under the tabs. Pressing the glass opens it; typing narrows the tab's rows
        // as each letter goes in - no enter is pressed - and pressing the glass again closes it and
        // shows the whole tab again.
        searchField = EditText(this).apply {
            hint = "Search this tab"
            textSize = 15f
            // A single line, the way the YouTube box is. `maxLines = 1` caps the height and leaves the
            // field a multi-line field: the keyboard's Enter key is then a character the field takes,
            // and a key that is typed is a key that is never asked what the field's action is.
            setSingleLine()
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) = model.setQuery(s?.toString().orEmpty())
            })
            // The keyboard's own search key. This field narrows the standing tab as each letter goes
            // in, so the key has no filtering left to do; what it is for is putting the keyboard off
            // the list it covers and leaving the words typed.
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId != EditorInfo.IME_ACTION_SEARCH) false
                else {
                    putKeyboardAway()
                    clearFocus()
                    true
                }
            }
            // The field sits under the tab bar. Its underline carries a generous top inset that reads
            // as a wide gap under the tabs; measured on the emulator the gap ran about 20 px (dp8). The
            // request is half of it, so 10 px (dp4) is taken off the top inset - the field moves up to
            // the tabs without touching its text.
            setPadding(paddingLeft, paddingTop - dp(4), paddingRight, paddingBottom)
            // The dark theme paints its caret as a drawable with no intrinsic size, so the cursor
            // renders as a zero-wide line and is invisible - the field takes text and blinks, and
            // nothing shows.

            // drawable and paints it as-is.
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                val caret = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    setColor(DesktopPalette.FOREGROUND)
                    setSize(dp(2), dp(22))
                }
                textCursorDrawable = caret
            }
            // The keyboard's own visibility, read from the window's insets in [watchKeyboard], is what
            // decides the play bar and closes the search - so the field does not touch the bar here.
            onFocusChangeListener = View.OnFocusChangeListener { _, hasFocus ->
                window.setSoftInputMode(
                    if (hasFocus) WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
                    else WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                )
                if (!hasFocus) putKeyboardAway()
            }
        }
        // The clear press, drawn as the X, in the same shape the search glass is drawn - a framework
        // `Button` carrying the glyph as its background so it sits centred in the space it is pressed
        // in, level with the field's text, and with no box around it ([Rounded.glyphOnly]): a box is
        // drawn only where there is a background to round, and this press has none.
        searchClear = Button(this).apply {
            text = ""
            contentDescription = "Clear search"
            tooltipText = "Clear search"
            stateListAnimator = null
            includeFontPadding = false
            setPadding(0, 0, 0, 0)
            background = Rounded.glyphOnly(this, Glyph.CLEAR, dp(20))
            setOnClickListener {
                searchField.setText("")
                searchField.requestFocus()
            }
        }
        searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            addView(searchField, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(searchClear, LinearLayout.LayoutParams(dp(44), dp(44)))
        }
        column.addView(searchRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = -dp(4) })

        trackList = ListView(this).apply {
            choiceMode = ListView.CHOICE_MODE_SINGLE
        }
        // The names at 18 sp: the row is already tall enough for a bigger font, so the padding stays
        // where it is - only the label grows, and the length at the right end stays the small number it
        // is.
        trackAdapter = TrackRowAdapter(
            this,
            labelSizeSp = 18f,
            durationSizeSp = 12f,
            sidePaddingPx = dp(4),
            rowPaddingPx = dp(7),
            durationInsetPx = dp(2),
            labelGapPx = dp(10),
        )
        trackList.adapter = trackAdapter
        // One tap stands on the row; two taps on it take the file and play it, which is a press a thumb
        // makes on the row it was already looking at. The rule is [RowTaps], and the press is
        // [pressTake].
        trackList.setOnItemClickListener { _, _, position, _ -> rowPressed(position) }
        // Holding a row is the list's other press, and it is not the tap of a finger standing on a row:
        // it says the file is one the person wants next, and the row wears its turn in that line while it
        // waits. The rule, and what the numbers mean, are on [ManualQueue].
        trackList.setOnItemLongClickListener { _, _, position, _ ->
            rowHeld(position)
            true
        }
        column.addView(trackList, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // The tab that is not a chain: the plan's next milestones, in the plan's words. It takes the
        // list's place on the page, and the list goes away while it is showing - a search tab with a
        // list of files under it is a list of files the person cannot name.
        searchPane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        // The YouTube tab has its own search box: the tab closes the global field (see [showTab]), so
        // the ask goes through a box on the tab. The phone asks YouTube on its own - the request shape
        // is the extractor script, and this box is only the words to search for.
        val ytRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        ytSearchField = EditText(this).apply {
            hint = "Search YouTube"
            setSingleLine(true)
            // One line is what this box asks for, so it keeps one line's height: `minLines` pins the
            // floor, and a field asked to hold a single line without it is drawn one line short at the
            // bottom edge.
            minLines = 1
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    model.searchYouTube(text.toString())
                    // The keyboard covers the results the search is about to bring back; the bar that
                    // drives them steps aside while it is up, so asking for a search puts the keyboard
                    // away and lets the bar - and the list of results - onto the screen it was
                    // covering.
                    putKeyboardAway()
                    true
                } else false
            }
        }
        ytSearchButton = Button(this).apply {
            text = "Search"
            Rounded.round(this)
            // The keyboard covers the results this press is about to bring back, so the press that asks
            // for a search puts the keyboard away first. The keyboard's own search key is the same
            // press, wired on the box above.
            setOnClickListener {
                putKeyboardAway()
                model.searchYouTube(ytSearchField.text.toString())
            }
        }
        ytRow.addView(
            ytSearchField,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        ytRow.addView(
            ytSearchButton,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )
        // The Search press stands at the field's right end, and the row gives the two of them the app's 6 dp.
        Rounded.spaced(ytRow)
        searchPane.addView(
            ytRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )
        ytResults = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        searchPane.addView(
            ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                addView(ytResults, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
                ))
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        renderYouTubeResults(model.searchRows.value)
        // The pane is a weighted child of the column, not a full-height one. A child given MATCH_PARENT
        // in a vertical column takes the whole height and starves the play bar added after it to zero -
        // the bar is on the screen but laid out with no room.
        column.addView(searchPane, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f,
        ))

        // There is no `Take` press on this page, and there is no `Play` beside one. The play bar: the
        // desktop's bar - its order, its shapes, its colours, its progress strip - at the bottom of the
        // window, where a phone's thumb already is, and on the screen in every state the player is in.
        playbar = Playbar(this)
        column.addView(playbar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        ))
        return column
    }

    /**
     * The Sync page: the chains, as cards.
     * No back arrow - the phone's own back press comes back to the player, and [goBack] is the one
     * place that order is written.
     */
    private fun buildSyncPage(): LinearLayout {
        val column = pageColumn()

        syncHeader = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val header = syncHeader
        header.addView(
            TextView(this).apply { text = "Sync"; textSize = 20f },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        // Cancel Sync sits to the left of Add Chain, in the header the person is looking at when the
        // cards are on the screen: it is the press for the sync that is running under their eyes, and
        // the page it belongs to is the page that shows what it stopped.
        forceAllButton = topButton("Sync All", "Sync All", small = true) {
            model.forceSyncAllChains()
        }
        cancelButton = topButton("Cancel Sync", "Cancel Sync", small = true) { model.cancelRunningSyncs() }
        addChainButton = topButton("Add Chain", "Add Chain", small = true) { showAddChainPage() }
        header.addView(forceAllButton)
        header.addView(cancelButton)
        header.addView(addChainButton)
        Rounded.spaced(header)
        column.addView(header)

        syncStatusLine = TextView(this).apply {
            text = model.status.value.text
            setTextColor(statusColor(model.status.value.kind))
            textSize = 14f
            setMinLines(2)
        }
        column.addView(syncStatusLine)

        // The chains waiting their turn behind the one that is pulling, in a line of their own under
        // the status. It is under the status rather than in it for the reason on [syncQueuedLine], and
        // it is outside the scroll of the cards so a person whose chains fill the screen still reads
        // it.
        syncQueuedLine = TextView(this).apply {
            textSize = 12f
            setTextColor(DesktopPalette.SECONDARY)
        }
        paintQueuedSyncs()
        column.addView(syncQueuedLine)

        chainCards = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(
            ScrollView(this).apply { addView(chainCards) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        return column
    }

    /**
     * Put the queue's note on the Sync page, or take the line away with the last chain waiting.
     * The words come from the view model, which is where the phone knows which chain has the worker
     * and which are waiting behind it; this page only says them and hides them.
     */
    private fun paintQueuedSyncs() {
        val words = model.queuedSyncWords()
        syncQueuedLine.text = words.orEmpty()
        syncQueuedLine.visibility = if (words == null) View.GONE else View.VISIBLE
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
     * A card is built from the record, not from what the window remembers about it, so a card cannot
     * be showing a pause that ended, a binding that was cleared, or a chain that was deleted.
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
        // The cards are presses stacked on presses: the stack gives them the app's 6 dp between one
        // card and the next, and it is given once the cards are all in.
        Rounded.spaced(chainCards)
    }

    /** One chain's card: its name, what it is, and the four presses a chain has on a phone. */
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
        val delete = fileButton("\u2715", small = true) { confirmDelete(chain) }
        delete.contentDescription = "Delete chain " + chain.name
        // The cross is a press and not a box: the person asked for its background gone, and a card's
        // name with a cross after it reads as a name with a way of deleting it, and not as two boxes.
        Rounded.boxless(delete)
        header.addView(delete)
        Rounded.spaced(header)
        card.addView(header)

        card.addView(TextView(this).apply {
            text = model.cardRows(chain).joinToString("\n")
            textSize = 12f
        })

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        // The card's three presses are drawn at the page's own size - [Rounded.SYNC_PRESS_SCALE] off
        // the app's press, caption and box together - so the row is read as three words and not as one
        // wide press that has to be scrolled to be finished. The ✕ above them is drawn the same size,
        // so a card's presses are one size.
        actions.addView(fileButton("Force Sync", small = true) { model.forceSync(chain) })
        actions.addView(fileButton(
            if (chain.isPausedAt(System.currentTimeMillis())) "Resume Sync" else "Pause Sync",
            small = true,
        ) {
            if (chain.isPausedAt(System.currentTimeMillis())) model.resumeSync(chain) else promptPause(chain)
        })
        // A chain's network is the one this phone is standing on at the moment of the press, so the
        // press that binds it has no box to type a name into: [WifiBind.pressFor] says whether this
        // press is a first yes, a yes about putting the chain on this network instead of the one it is
        // on, or a sentence about a phone that will not say its network's name.
        actions.addView(
            fileButton(
                if (chain.wifiSsid.isEmpty()) WifiBind.BIND_LABEL else WifiBind.REBIND_LABEL,
                small = true,
            ) { pressWifi(chain) },
        )
        if (chain.wifiSsid.isNotEmpty()) {
            actions.addView(
                fileButton(WifiBind.UNBIND_LABEL, small = true) { model.bindWifi(chain, "") },
            )
        }
        // The presses are laid edge to edge: the row gives them the app's 6 dp between them so the row
        // does not read as one wide press.
        Rounded.spaced(actions)
        card.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(actions)
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        ))

        // The shape this chain keeps, on its own card. A dropdown, because three buttons is three taps
        // to find the one the person wants, and a Spinner names the chosen shape in its closed state —
        // "128k copies" is readable on the card without opening anything.
        val qualityLabels = model.qualityChoices().map { ChainSync.qualityWords(it) }
        val qualityAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, qualityLabels).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        val qualitySpinner = Spinner(this).apply {
            adapter = qualityAdapter
            val index = model.qualityChoices().indexOf(chain.quality)
            if (index >= 0) setSelection(index)
            contentDescription = "Copy size for " + chain.name
        }
        qualitySpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                val chosen = model.qualityChoices()[position]
                if (chosen != chain.quality) {
                    model.setQuality(chain, chosen)
                    rebuildCards()
                }
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
        card.addView(qualitySpinner, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        ))
        return card
    }




    /**
     * The pause menu, in the desktop's durations.
     * A phone has no dropdown menus, so a press opens the list the desktop's "Pause Sync ▾" opens,
     * with the desktop's words and the desktop's -1.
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
     * A card's Wi-Fi press: put this chain on the network this phone is standing on, in one yes or one
     * no.
     * There is no box to type a network's name into, and there never should have been.
     */
    private fun pressWifi(chain: PhoneChain) {
        val name = chain.cardName()
        val network = model.currentSsid()
        // A phone that names no network while it stands on one leaves a person with nothing left to
        // check, so every press that reads the name also writes what the phone said - the leaves this
        // Android is asked for, whether each was given, and what each of the two ways of asking the name
        // answered. `adb logcat -s yt-msd` reads it back off the phone.
        Log.i(
            "yt-msd",
            "wifi press - nearby=" + wifiLeaveIsPermitted(Manifest.permission.NEARBY_WIFI_DEVICES) +
                " location=" + wifiLeaveIsPermitted(Manifest.permission.ACCESS_FINE_LOCATION) +
                " " + model.ssidReadoutForChecks(),
        )
        when (
            val press = WifiBind.pressFor(
                chainName = name,
                bound = chain.wifiSsid,
                network = network,
                hasLeave = wifiLeavePermitted(),
                wifiOn = model.wifiIsOn(),
                leave = wifiLeaveThisPhoneWants(),
            )
        ) {
            is WifiBind.Ask -> AlertDialog.Builder(this)
                .setTitle(press.title)
                .setMessage(press.question)
                .setPositiveButton(press.yes) { _, _ -> model.bindWifi(chain, network) }
                .setNegativeButton("No", null)
                .show()
            is WifiBind.Said -> sayWifi(press)
            WifiBind.NeedsLeave -> askWifiLeave(chain, name)
        }
    }

    /**
     * The phone's leave to name the network it is on, asked for on the press that cannot go on without
     * it.
     * Asked one at a time, in the order [wifiLeavesThisPhoneAsksFor] gives them: the press is taken again
     * once the phone has answered, and that press asks the next leave only if this one did not bring a
     * name with it - so a phone that gives its name on the first leave is never asked for the second.
     */
    private fun askWifiLeave(chain: PhoneChain, name: String) {
        if (wifiLeaveRefused) {
            sayWifi(WifiBind.refused(name, wifiLeaveThisPhoneWants()))
            return
        }
        val outstanding = wifiLeavesThisPhoneAsksFor().firstOrNull { !wifiLeaveIsPermitted(it) } ?: return
        chainAwaitingWifiLeave = chain.key
        wifiLeave.launch(outstanding)
    }

    /**
     * The leaves this phone is asked for before it will name the network it is standing on, in the order
     * it is asked for them.
     * Android 13 moved a network's name out of location and under the phone's nearby devices, and the
     * platform still names the nearby leave as the one that answers the question. On the phone this was
     * measured on, that is not how it went: given the nearby leave, Wi-Fi on, standing on a network, its
     * location switched on and nothing refused, it answered `<unknown ssid>` - and named the network the
     * moment location was given to it as well (see [PhoneSync.ssidReadoutForChecks], which writes what the
     * phone said). So location, the leave that was measured answering, is asked first, and the nearby one
     * the platform names is asked after it by the press that still has no name. An older phone is asked
     * for the one leave it has always wanted.
     */
    private fun wifiLeavesThisPhoneAsksFor(): List<String> = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }
    }

    /** The place a person gives one of the leaves above, in the words this phone's Settings use for it. */
    private fun wifiLeaveFor(permission: String): WifiLeave = when (permission) {
        Manifest.permission.NEARBY_WIFI_DEVICES -> WifiLeave.NEARBY
        else -> WifiLeave.LOCATION
    }

    /**
     * Whether this phone has already let this app read the name of the network it is on.
     * Every leave this phone is asked for has to have been given: a phone given one of two and still
     * saying nothing has a leave outstanding, and an outstanding leave is worth a box before a person is
     * sent into their own Settings with a sentence.
     */
    private fun wifiLeavePermitted(): Boolean = wifiLeavesThisPhoneAsksFor().all { wifiLeaveIsPermitted(it) }

    /** Whether this one leave has been given. */
    private fun wifiLeaveIsPermitted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    /**
     * The leave a sentence about a missing name names as the place to give it.
     * While one of this phone's leaves is outstanding that is the one - it is the one a person may have
     * just said no to, and sending them to a different place finds nothing there to change. Once every
     * leave has been given, it is the one this phone's Android is documented to file the name under,
     * because a phone that has been given everything and still says nothing is short of something that is
     * not a permission, and is not answered with one (see [WifiBind.pressFor]).
     */
    private fun wifiLeaveThisPhoneWants(): WifiLeave =
        wifiLeavesThisPhoneAsksFor().firstOrNull { !wifiLeaveIsPermitted(it) }?.let(::wifiLeaveFor)
            ?: if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                WifiLeave.NEARBY
            } else {
                WifiLeave.LOCATION
            }

    /** A Wi-Fi press with no yes in it, said. */
    private fun sayWifi(said: WifiBind.Said) {
        AlertDialog.Builder(this)
            .setTitle(said.title)
            .setMessage(said.message)
            .setPositiveButton("OK", null)
            .show()
    }

    /** What the app calls a chain in a sentence: its name, or the code it is opened by when it has no name. */
    private fun PhoneChain.cardName(): String = name.ifEmpty { code }


    /**
     * Letting a chain go, with the files said out loud in the question.
     * The files are named and counted because the question a person is answering is about them:
     * crossing the chain off takes its folder off the phone with it, and there is no other door in the
     * app to that folder afterwards.
     */
    private fun confirmDelete(chain: PhoneChain) {
        val files = model.filesForChain(chain).size
        val bytes = model.bytesForChain(chain)
        AlertDialog.Builder(this)
            .setTitle("Delete chain " + chain.name.ifEmpty { chain.code } + "?")
            .setMessage("The chain stops syncing, comes off this list, and its $files file(s) " +
                "(" + FileSize.words(bytes) + ") are deleted from this phone. This cannot be undone.")
            .setPositiveButton("Delete") { _, _ -> model.deleteChain(chain) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // -- Add Chain ------------------------------------------------------------------------

    /**
     * The Add Chain page: a name, a code with its Scan beside it, the copy size the chain will keep, an
     * address, Connect, and last the machines a scan answered.
     */
    private fun buildAddChainPage(): LinearLayout {
        val column = pageColumn()

        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        header.addView(
            TextView(this).apply { text = "Add Chain"; textSize = 20f },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        // The camera, in the page's own name line, because it is how the page gets filled in: it asks the
        // network's desktops to put their codes on their screens first, and then opens the phone's eye. What a
        // code says lands in the list under the boxes beside what a scan found - or straight into the boxes,
        // when the code named only the one chain.
        header.addView(fileButton("Scan Codes") {
            model.askForChainCodes()
            askCameraLeaveThenScan()
        })
        column.addView(header)

        addChainStatusLine = TextView(this).apply {
            text = model.status.value.text
            setTextColor(statusColor(model.status.value.kind))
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
        Rounded.spaced(codeRow)
        column.addView(codeRow)

        // The copy this chain's files will be kept in, chosen here, at the moment the chain is made,
        // under the sync code and above the scan results - it is a choice about this chain's folder,
        // made while the chain is being named. A dropdown: the chosen copy is readable in the closed
        // spinner, and one press opens the list.
        shapeLabel = TextView(this).apply {
            text = "Files on the phone: " + ChainSync.qualityWords(pickedQuality)
            textSize = 14f
        }
        column.addView(shapeLabel)
        val addChainQualityLabels = ChainSync.QUALITIES.map { ChainSync.qualityWords(it) }
        val addChainQualityAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, addChainQualityLabels).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        val addChainQualitySpinner = Spinner(this).apply {
            adapter = addChainQualityAdapter
            val index = ChainSync.QUALITIES.indexOf(pickedQuality)
            if (index >= 0) setSelection(index)
            contentDescription = "Copy size for the new chain"
        }
        addChainQualitySpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                pickedQuality = ChainSync.QUALITIES[position]
                shapeLabel?.text = "Files on the phone: " + ChainSync.qualityWords(pickedQuality)
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
        column.addView(addChainQualitySpinner, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        ))

        // The address the chain will be opened on, straight under the shape the chain is being made
        // with - so the page reads top to bottom in the order a chain is filled in: the name this phone
        // calls it by, the code that opens it, the copy size its files are kept in, and the address it
        // lives on.
        hostIpBox = EditText(this).apply {
            hint = "Host IP"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
            textSize = 16f
        }
        column.addView(hostIpBox)

        // The press stands under the box it reads, in the space the page's column gives its members.
        val connect = fileButton("Connect") {

            model.addChain(
                chainNameBox.text.toString(),
                hostIpBox.text.toString(),
                codeBox.text.toString(),
                pickedPort,
                pickedQuality,
            )
            putKeyboardAway()
            showSyncPage()
        }
        column.addView(
            connect,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        // What a scan found, in the space that is left over: the page's boxes are what a chain is made
        // from, and the list is what fills them in when a person would rather press a machine than type
        // it.
        foundList = ListView(this)
        foundAdapter = readableRows(android.R.layout.simple_list_item_1)
        foundList.adapter = foundAdapter
        // A chain the list offers - off a scan or off a code - is the address, the code, the name and the
        // port, all four, from the host's own answer.
        foundList.setOnItemClickListener { _, _, position, _ ->
            val found = foundChains.getOrNull(position)?.chain ?: return@setOnItemClickListener
            fillBoxesFrom(found)
        }
        column.addView(foundList, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        // Column elements: the space is given between each of them, so the page does not read as one block.
        Rounded.spaced(column)
        return column
    }


    /**
     * The Add Chain page's boxes, filled from a chain the phone found - the address, the code, the name and
     * the port, all four, whether a scan's answer or a desktop's code is what found them.
     */
    private fun fillBoxesFrom(found: FoundChain) {
        chainNameBox.setText(found.name)
        codeBox.setText(found.code)
        hostIpBox.setText(found.ip)
        pickedPort = found.port
        putKeyboardAway()
    }

    /**
     * Open the camera window, asking the phone's leave first if this window has never been given it.
     * The leave is not waited on: the phone's own answer comes back through [cameraLeave], which opens the
     * window or says what a refusal leaves the person with.
     */
    private fun askCameraLeaveThenScan() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            chainCodeScan.launch(Intent(this, QrScannerActivity::class.java))
        } else {
            cameraLeave.launch(Manifest.permission.CAMERA)
        }
    }

    // -- Settings ------------------------------------------------------------------------

    /**
     * The Settings page: how often the phone asks its chains, and whether it shows its own numbers.
     * The interval is the desktop's `auto_sync_interval_mins` with zero added - "only when pressed" is
     * a setting a person asks a phone for, and a phone's radio is not a desktop's always-on machine.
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
            text = model.status.value.text
            setTextColor(statusColor(model.status.value.kind))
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
        Rounded.spaced(intervalRow)
        column.addView(intervalRow)

        developerBox = ToggleSwitch(this).apply {
            text = "Developer mode"
            contentDescription = "Developer mode"
            // The app's own toggle shape - a body and a circle the body's own height ([ToggleSwitch]) -
            // and not the framework's groove with a knob standing above it.
            setChecked(model.developerMode.value)
            setOnClickListener {
                // Pressing the tick asks for the other side of the setting. The framework moves the
                // tick's own state after this handler runs, and the watcher below puts the tick where
                // the model ended up, so the handler reads neither and cannot be wrong about which side
                // it was standing on.
                model.setDeveloperMode(!model.developerMode.value)
                showSettingsMessage()
            }
        }
        column.addView(developerBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)))

        // Shuffle's pool is the phone's own rule about its own tabs - one answer per phone, kept with
        // the chains, so a phone set to shuffle across its tabs shuffles across them after a restart.
        shuffleTabsBox = ToggleSwitch(this).apply {
            text = "Shuffle across tabs"
            contentDescription = "Shuffle across tabs"
            setChecked(model.shuffleAcrossTabs.value)
            setOnClickListener {
                // The same rule as developer mode's tick: the handler asks for the other side, and the
                // watcher below puts the tick where the model ended up.
                model.setShuffleAcrossTabs(!model.shuffleAcrossTabs.value)
                showSettingsMessage()
            }
        }
        column.addView(shuffleTabsBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)))

        // Whether the phone shows this app's play bar while the app is not its screen - in the shade,
        // on the locked screen, on a headset, under an assistant.
        playbackNotifyBox = ToggleSwitch(this).apply {
            text = "Show playback notification"
            contentDescription = "Show playback notification"
            setChecked(model.playbackNotification.value)
            setOnClickListener {
                // The same rule as the switches above: the press asks for the other side, the watcher
                // below puts the switch where the model ended up, and the phone's leave is asked for
                // there - so a phone that says no moves the switch back, and the app never has a
                // setting the phone refused.
                model.setPlaybackNotification(!model.playbackNotification.value)
                showSettingsMessage()
            }
        }
        column.addView(playbackNotifyBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)))

        // The phone's own memory for the pictures it has asked for. On is the pictures kept in files
        // under the app's own folder, so a recording heard twice is a recording the phone does not ask
        // the Archive about twice, and the byte readout under the switch is the phone's own answer to
        // "what did this cost me".
        albumArtBox = ToggleSwitch(this).apply {
            text = "Keep album art"
            contentDescription = "Keep album art"
            setChecked(model.albumArtCache.value)
            setOnClickListener {
                // The same rule as the switches above: the press asks for the other side, the watcher
                // below puts the switch where the model ended up. Turning the cache off clears the
                // pictures it kept, so the readout under this switch is the readout of the cache as it
                // stands.
                model.setAlbumArtCache(!model.albumArtCache.value)
                showSettingsMessage()
            }
        }
        column.addView(albumArtBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)))
        albumArtLine = TextView(this).apply {
            text = albumArtReadoutWords()
            textSize = 12f
            setTextColor(DesktopPalette.SECONDARY)
        }
        column.addView(albumArtLine)

        // Whether a car may start this phone playing. It is the one switch on this page that lets the
        // app make a sound nobody pressed, and the one whose default is therefore no.
        carPlayBox = ToggleSwitch(this).apply {
            text = "Play when a car connects"
            contentDescription = "Play when a car connects"
            setChecked(model.carAutoPlay.value)
            setOnClickListener {
                // The same rule as the switches above: the press asks for the other side, the watcher
                // below puts the switch where the model ended up, and the phone's leave is asked for
                // there - so a phone that says no moves the switch back and the readout says why.
                model.setCarAutoPlay(!model.carAutoPlay.value)
                paintCarChoices()
                showSettingsMessage()
            }
        }
        column.addView(carPlayBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)))
        carPlayLine = TextView(this).apply {
            text = carPlayReadoutWords()
            textSize = 12f
            setTextColor(DesktopPalette.SECONDARY)
        }
        column.addView(carPlayLine)

        // Which of this phone's paired devices is its car.
        carChoiceRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        column.addView(carChoiceRow)

        // The phone's one total for the music its chains pulled: every file in every chain's folder,
        // and the bytes they cost this phone.
        dataLine = TextView(this).apply {
            text = dataReadoutWords()
            textSize = 12f
            setTextColor(DesktopPalette.SECONDARY)
        }
        column.addView(dataLine)

        // What this app answers when something outside it asks: a launcher shortcut, a press in another
        // app, the phone's own assistant. It is written down here because a person cannot ask a thing
        // they cannot name, and because the shapes are the app's - the app does not read a person's
        // mind, it reads a link.
        // It is written down with the page's other settings and not among them: making a shortcut is the
        // person's own doing with the phone rather than a setting of the phone's, and a wall of
        // `ytmsd://` links is not what a person who came to set the sync interval came to read - so the
        // block is put on the page by the same switch that says the person wants the app's own numbers
        // and words showing (see [paintAskShapes]).
        voiceLeadLine = TextView(this).apply {
            text = "Asked from outside this app - a launcher shortcut, the phone's assistant - by a link:"
            textSize = 12f
            setTextColor(DesktopPalette.SECONDARY)
        }
        column.addView(voiceLeadLine)
        voiceLine = TextView(this).apply {
            text = VoiceAsks.shapes()
            textSize = 11f
            setTextColor(DesktopPalette.SECONDARY)
            setTextIsSelectable(true)
            typeface = Typeface.MONOSPACE
        }
        column.addView(voiceLine)
        paintAskShapes()

        // The build number rides at the bottom-right of the window, out of the way of every setting. It
        // is the version of the window a person is reading - the number that tells two windows built
        // minutes apart - so it is small, grey, and the last thing on the page.
        column.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
        column.addView(TextView(this).apply {
            text = "v${BuildConfig.DEV_VERSION}"
            textSize = 11f
            setTextColor(DesktopPalette.SECONDARY)
            gravity = Gravity.END
        })

        // The shape a chain keeps is not here, and the row that used to be here set every chain to one
        // shape at once.
        return column
    }

    /** What the Settings page says about the phone's own six settings. */
    private fun showSettingsMessage() {
        settingsStatusLine.text = "Sync " + ChainSettings.words(model.intervalMinutes.value) +
            ". Developer mode " + ChainSettings.developerWords(model.developerMode.value) +
            ". Shuffle across tabs " + ChainSettings.shuffleAcrossWords(model.shuffleAcrossTabs.value) +
            ". Playback notification " + ChainSettings.playbackWords(model.playbackNotification.value) +
            ". Album art " + ChainSettings.albumArtWords(model.albumArtCache.value) +
            ". Car play " + ChainSettings.carPlayWords(model.carAutoPlay.value) + "."
        albumArtLine.text = albumArtReadoutWords()
        carPlayLine.text = carPlayReadoutWords()
        dataLine.text = dataReadoutWords()
        paintAskShapes()
    }

    /**
     * Put the app's own ask shapes on the Settings page, or take them off it.
     * The shapes are the words a person has to have to make a launcher shortcut or an assistant ask at
     * all, so they are written down in the app and not only in its source - but they are a block of raw
     * `ytmsd://` links, which is the app's own machinery showing through. Developer mode is the switch
     * that already says a person wants the app's own numbers and words on the screen, so it is the
     * switch that says they want these too: the page a person who never heard of that setting opens
     * carries the six settings and their readouts, and nothing else.
     */
    private fun paintAskShapes() {
        if (!::voiceLine.isInitialized) return
        val shown = if (model.developerMode.value) View.VISIBLE else View.GONE
        voiceLeadLine.visibility = shown
        voiceLine.visibility = shown
    }

    /**
     * The Settings page's line about what the album art cache is holding.
     * Built from the two numbers the view model publishes, on the view model's own thread - the
     * cache's own folder is read there and not here, so the window never stops on a disk to write a
     * label.
     */
    private fun albumArtReadoutWords(): String =
        CoverCache.albumArtCacheLine(model.albumArtCount.value, model.albumArtBytes.value)

    /** The Settings page's total, across every chain's folder. */
    private fun dataReadoutWords(): String =
        ChainSettings.dataWords(model.dataFiles.value, model.dataBytes.value)

    /**
     * The Settings page's line under the car switch: which car the phone is waiting for, and whether the
     * phone has let the app see its Bluetooth to hear it arrive.
     */
    private fun carPlayReadoutWords(): String = CarAutoPlay.settingsWords(
        on = model.carAutoPlay.value,
        deviceName = model.carDeviceName.value,
        permitted = CarAudio.permitted(this),
    )

    /** Put the picking of the car back on the page, or take it away with the switch that asks for it. */
    private fun paintCarChoices() {
        carChoiceRow.removeAllViews()
        if (!model.carAutoPlay.value) {
            carChoiceRow.visibility = View.GONE
            return
        }
        carChoiceRow.visibility = View.VISIBLE
        val chosen = model.carDevice.value
        carChoiceRow.addView(
            fileButton(CarAutoPlay.anyCarWords(chosen.isEmpty())) { chooseCar(CarAutoPlay.ANY_CAR, "") },
        )
        model.carDevices().forEach { device ->
            carChoiceRow.addView(
                fileButton(CarAutoPlay.deviceWords(device.name.ifBlank { device.address }, chosen == device.address)) {
                    chooseCar(device.address, device.name)
                },
            )
        }
        Rounded.spaced(carChoiceRow)
    }

    /** Stand the phone's answer about its car on the device pressed, or back to any car audio. */
    private fun chooseCar(address: String, name: String) {
        model.setCarDevice(address, name)
        paintCarChoices()
        showSettingsMessage()
    }

    /**
     * The phone's own leave to let this app see its Bluetooth, asked for once per window and only with
     * the switch standing on on.
     */
    private fun askBluetoothLeave() {
        if (askedBluetoothLeave) return
        askedBluetoothLeave = true
        if (CarAudio.permitted(this)) return
        bluetoothLeave.launch(Manifest.permission.BLUETOOTH_CONNECT)
    }

    /**
     * The phone's own leave to show a notification, asked for once per window and only with the switch
     * standing on on.
     * From Android 13 a notification the person has not let the app post is a notification the phone
     * will not post, so the switch is worth nothing until the phone has been asked.
     */
    private fun askNotificationLeave() {
        if (askedNotificationLeave) return
        askedNotificationLeave = true
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) return
        notificationLeave.launch(Manifest.permission.POST_NOTIFICATIONS)
    }


    // -- the pages, and the phone's own back press ---------------------------------------

    /** Put a page on the screen, and the others out of the way. */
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

    /**
     * The header's Sync press, which has two jobs and tells them apart by the same rule the player's
     * rows already use.
     * Once, it opens the page that shows what the syncs are doing.
     */
    private fun pressSyncHeader() {
        if (syncTaps.tapped(ALL_CHAINS_TAP_KEY, tapClockForChecks())) {
            // The pair is spent: a third press is a single press again, and not a second order of the
            // same four chains while the first order is still working through them.
            syncTaps.forget()
            model.forceSyncAllChains()
        }
        showSyncPage()
    }

    private fun showAddChainPage() {
        playerPage.visibility = View.GONE
        syncPage.visibility = View.GONE
        addChainPage.visibility = View.VISIBLE
        settingsPage.visibility = View.GONE
        foundAdapter.clear()
        addChainStatusLine.text = model.status.value.text
        addChainStatusLine.setTextColor(statusColor(model.status.value.kind))
    }

    private fun showSettingsPage() {
        playerPage.visibility = View.GONE
        syncPage.visibility = View.GONE
        addChainPage.visibility = View.GONE
        settingsPage.visibility = View.VISIBLE
        intervalBox.setText(model.intervalMinutes.value.toString())
        developerBox.setChecked(model.developerMode.value)
        shuffleTabsBox.setChecked(model.shuffleAcrossTabs.value)
        albumArtBox.setChecked(model.albumArtCache.value)
        albumArtLine.text = albumArtReadoutWords()
        carPlayBox.setChecked(model.carAutoPlay.value)
        // The car's line, and its list of cars to pick from. The list is the phone's Bluetooth asked
        // about at the moment a person came to this page to choose from it, which is what makes opening
        // the page the right time for it and a window's start-up the wrong one (see [paintCarChoices]).
        carPlayLine.text = carPlayReadoutWords()
        paintCarChoices()
        // The phone's total is asked for again on the way in. The chains' folders change while this
        // page is not on the screen - a timed pass pulled into one, a Force Sync filled one, a cancel
        // left half of one arrived - and the number a person opens this page to read is the number as
        // of now.
        model.measureDataOnPhone()
        dataLine.text = dataReadoutWords()
        showSettingsMessage()
        putKeyboardAway()
    }

    // -- the now-playing sheet ------------------------------------------------------------

    /**
     * Put the bar's big form on the screen.
     * The bar is moved out of the player page's bottom row and into the sheet, where it fills the
     * window.
     */
    private fun showNowPlaying() {
        if (nowPlaying) return
        nowPlaying = true
        val sheet = nowPlayingSheet ?: return
        // A sheet that is on its way out is turned around where it stands: a person who calls it back
        // before it has gone gets it back from where it is, and not from below the edge of the screen.
        sheetTravel?.cancel()
        (sheet as? NowPlayingSheet)?.slidingAway = false
        if (sheet.visibility != View.VISIBLE) sheet.translationY = belowTheEdge(sheet)
        (playbar.parent as? ViewGroup)?.removeView(playbar)
        sheet.addView(
            playbar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        sheet.visibility = View.VISIBLE
        playbar.visibility = View.VISIBLE
        // The bar's own answer to the form it is asked for: the sheet is where it lives now, so the ask
        // that comes back out of this is the ask the guard above takes.
        playbar.expanded = true
        // The two readout lines are painted as the sheet comes up, and not only when the session moves:
        // the sheet is opened on a track that started a minute ago, and a line that had nothing to say
        // then has the answer now.
        paintNowPlayingReadouts()
        putKeyboardAway()
        travelSheet(sheet, 0f, null)
    }

    /**
     * Take the bar's big form off, and put the bar back at the bottom of the player page.
     * The sheet travels down the window and the bar comes back only once it has left.
     */
    private fun closeNowPlaying() {
        if (!nowPlaying) return
        nowPlaying = false
        val sheet = nowPlayingSheet ?: return
        sheetTravel?.cancel()
        (sheet as? NowPlayingSheet)?.slidingAway = true
        val away = belowTheEdge(sheet)
        if (sheet.translationY >= away) { putTheBarBack(sheet); return }
        travelSheet(sheet, away) { putTheBarBack(sheet) }
    }

    /** Put the bar back at the bottom of the player page, and take the sheet off. */
    private fun putTheBarBack(sheet: FrameLayout) {
        if (nowPlaying || nowPlayingSheet !== sheet) return
        sheetTravel = null
        (sheet as? NowPlayingSheet)?.slidingAway = false
        sheet.translationY = 0f
        sheet.visibility = View.GONE
        (playbar.parent as? ViewGroup)?.removeView(playbar)
        playerPage.addView(
            playbar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        // The bar is laid out in its small form in the row it is back in, not in the sheet it left, and
        // the row's own rules (see [applyPlaybarVisibility]) are the rules that say whether it is on
        // screen.
        playbar.expanded = false
        applyPlaybarVisibility()
    }

    /**
     * How far below the edge of the window the sheet has to stand to be out of the way of everything:
     * its own height, which is the height of the window it fills.
     */
    private fun belowTheEdge(sheet: View): Float =
        if (sheet.height > 0) sheet.height.toFloat() else sheet.rootView.height.toFloat().coerceAtLeast(0f)

    /**
     * Move the sheet's layer between where it stands and [to] over [SHEET_TRAVEL_MS], and run [done]
     * once it gets there.
     * The caller has cancelled the travel this one replaces.
     */
    private fun travelSheet(sheet: View, to: Float, done: (() -> Unit)?) {
        if (sheet.translationY == to) { done?.invoke(); return }
        lastSheetTravelForChecks = sheet.translationY to to
        val travel = ValueAnimator.ofFloat(sheet.translationY, to).apply {
            duration = SHEET_TRAVEL_MS
            interpolator = if (to == 0f) DecelerateInterpolator() else AccelerateInterpolator()
            addUpdateListener { sheet.translationY = it.animatedValue as Float }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) { done?.invoke() }
            })
        }
        // The travel is written down before it is started, because a phone with its animations switched
        // off finishes an animator inside `start()` itself: the ask that puts the bar back then runs
        // while the window still holds the travel before it, and a window that keeps a travel it has
        // already finished is a window that cancels nothing the next time it is asked for the sheet.
        sheetTravel = travel
        travel.start()
    }

    /**
     * What the bar and the sheet say they are hearing: the bar's one line while it is the bar, and on the
     * sheet what comes next above the art and what is playing - and the album it came off - below it.
     * The names are the rows' own words - [FileTags.label], the same rule that writes the left end of
     * every row of the list - so the bar, the sheet, the row and the notification say one thing about one
     * file.
     */
    private fun paintNowPlayingReadouts() {
        if (!::playbar.isInitialized) return
        val now = pickedAt(queue.index)?.track
        // The bar's line is the recording's name and nothing beside it. The list of files under the
        // player page names every file the tab holds, but the file being heard is not the file a thumb is
        // looking at, and while the bar is the bar it is the one thing on the page that knows which is
        // which (see [Playbar.barTrackLine]).
        playbar.showBarTrack(now?.let { hearing -> hearing.tags.label(hearing.name) }.orEmpty())
        // The album is the file's own saying, and the line is put up only when the file says one - a
        // recording with no album on it is a recording with one less line under its name.
        playbar.showNowPlaying(
            if (now == null) PlaybackWords.nowPlayingNothing
            else PlaybackWords.nowPlayingWords(now.tags.label(now.name)),
        )
        playbar.showAlbum(now?.tags?.album.orEmpty())
        // The line above the art answers the held files first: a shuffle paints itself with "Shuffle is
        // on", but the shuffle is not what comes next while the person's own line of files is waiting.
        val held = queue.held.peek()
        val next = if (queue.shuffled) null else pickedAt(queue.index + 1)?.track
        playbar.showUpNext(when {
            held != null -> PlaybackWords.upNextHeldWords(held.track.tags.label(held.track.name))
            queue.shuffled -> PlaybackWords.upNextShuffle
            next == null -> PlaybackWords.upNextNothing
            else -> PlaybackWords.upNextWords(next.tags.label(next.name))
        })
    }

    /** Is the play bar standing expanded on the now-playing sheet? */
    internal fun isNowPlayingForChecks(): Boolean = nowPlaying

    /** The sheet's answers, pressed the way the bar's blank air and the sheet's swipe press them. */
    internal fun showNowPlayingForChecks() = showNowPlaying()

    /** The Settings page, shown - a check seam for the album art setting. */
    internal fun showSettingsForChecks() = showSettingsPage()

    /** The sheet taken off, the way the bar's swipe down and the phone's back press take it. */
    internal fun closeNowPlayingForChecks() = closeNowPlaying()

    /** The one bar this window works on. */
    internal fun playbarForChecks(): Playbar = playbar

    /** Whether the bar is painting a picture. The window's own, for checks. */
    internal fun checkPlaybarIsPaintingAcoverForChecks(): Boolean = playbar.albumCover.drawable != null

    // -- the phone's own back press ---------------------------------------------------------

    /**
     * The window's answer to the phone's back button, put on the window's dispatcher.
     * The rule is written on the dispatcher and not in an `onBackPressed` override, because from the
     * release this app targets the phone does not ask a window that question at all.
     */
    private fun installBackPress() {
        val pages = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goBack()
        }
        onBackPressedDispatcher.addCallback(this, pages)
    }

    /**
     * The one step back, in the plan's order: the now-playing sheet off, Add Chain to Sync, Sync and
     * Settings to the player, an open search closed, and the app left only when there is nothing left to
     * close.
     */
    internal fun pressBackForChecks() = goBack()

    private fun goBack() {
        when {
            nowPlaying -> closeNowPlaying()
            addChainPage.visibility == View.VISIBLE -> showSyncPage()
            settingsPage.visibility == View.VISIBLE -> showPlayerPage()
            syncPage.visibility == View.VISIBLE -> showPlayerPage()
            searchRow.visibility == View.VISIBLE -> closeSearch()
            else -> leaveTheApp()
        }
    }

    /**
     * Leave, the way a phone's back press leaves: the window's task goes off the screen behind the rest
     * of the phone, and a window that is all the phone has is finished.
     */
    private fun leaveTheApp() {
        if (isTaskRoot) finish() else moveTaskToBack(true)
    }

    // -- what the window checks read -------------------------------------------------------

    /**
     * Put a chain on the store the way the Add Chain page puts one there, so a check can walk the cards
     * from a chain it made itself instead of a chain only a live host can answer with.
     */
    internal fun addChainForTest(name: String, ip: String, code: String, quality: String = ChainSync.QUALITY_DEFAULT) {
        model.addChain(name, ip, code, Protocol.SYNC_PORT_START, quality)
        rebuildCards()
    }

    /** A check seam: move the player page to a named tab, the way picking a tab does. */
    internal fun showTabForTest(key: String) {
        model.selectTab(key)
    }

    /** A check seam: paint the search tab with named rows as real hits, count included, the way a search answers. */
    internal fun showSearchHitsForTest(rows: List<String>) {
        model.setSearchRowsForTest(rows)
    }


    /** The number the Settings page's box is showing, which is not necessarily the number saved. */
    internal fun shownIntervalMinutes(): Int = intervalBox.text.toString().toIntOrNull() ?: -1

    /** Which side the Settings page's developer mode tick is standing on, which is not necessarily saved. */
    internal fun shownDeveloperMode(): Boolean = developerBox.isChecked

    /** The Settings page's album art switch, as the person sees it. */
    internal fun shownAlbumArt(): Boolean = albumArtBox.isChecked

    /**
     * Whether the Settings page is showing the album art switch, and the words beside it - both read
     * off the widgets, and both equal to what the view model publishes.
     * The line is the point of the check.
     */
    internal fun checkAlbumArtSettingIsShownForChecks(): Boolean {
        if (albumArtBox.isChecked != model.albumArtCache.value) return false
        return albumArtLineWordsForChecks() == albumArtReadoutWords()
    }

    /** The Settings page's line about what the cache is holding, as the person sees it. */
    internal fun albumArtLineWordsForChecks(): String = albumArtLine.text.toString()

    /** The Settings page's total for what the chains are holding, as the person sees it. */
    internal fun dataLineWordsForChecks(): String = dataLine.text.toString()

    /** Is the Settings page's car switch standing on, as the person sees it? */
    internal fun shownCarPlay(): Boolean = carPlayBox.isChecked

    /** The Settings page's line under the car switch, as the person sees it. */
    internal fun carPlayLineWordsForChecks(): String = carPlayLine.text.toString()

    /** The words of the car-picking rows the Settings page is showing - none with the switch off. */
    internal fun carChoiceWordsForChecks(): List<String> {
        if (carChoiceRow.visibility == View.GONE) return emptyList()
        return (0 until carChoiceRow.childCount).mapNotNull { at ->
            (carChoiceRow.getChildAt(at) as? Button)?.text?.toString()
        }
    }

    /** The number of chain cards the sync page is standing. */
    internal fun chainCardCountForTest(): Int = chainCards.childCount

    /** The Sync page's own presses, in the order its header lays them out, left to right. */
    internal fun syncHeaderPressesForTest(): List<String> =
        (0 until syncHeader.childCount).mapNotNull { index ->
            (syncHeader.getChildAt(index) as? Button)?.text?.toString()
        }

    /** The tabs the player page is standing, left to right, and the caption of the one it is showing. */
    internal fun tabCaptionsForTest(): List<String> = tabStrip.captions
    internal fun selectedTabCaptionForTest(): String? = tabStrip.selectedCaption

    /** The tab named [caption], pressed - the way a person presses a tab. */
    internal fun pressTabForTest(caption: String) {
        val button = tabStrip.buttonFor(caption)
            ?: throw AssertionError("no $caption tab; the strip has " + tabStrip.captions)
        button.performClick()
    }

    /** The player's list, pressed at row [position], on the window's own clock. */
    internal fun pressRowForTest(position: Int) = rowPressed(position)

    /** The playing session: the names it plays out of, the row it is standing on, and the row it is playing. */
    internal fun queueNamesForTest(): List<String> = queue.names
    internal fun queueIndexForTest(): Int = queue.index
    internal fun queueForTest(): PlayQueue = queue
    internal fun playingNameForTest(): String? = playingTrack?.name

    /** The words of row [position] of the player's list, and the length at its right end. */
    internal fun rowLabelForTest(position: Int): String =
        trackAdapter.getItem(position)?.label ?: ""

    internal fun rowDurationForTest(position: Int): String =
        trackAdapter.getItem(position)?.duration ?: ""

    /** The row [position] as the list lays it out, so a check can see where its two words sit. */
    internal fun rowViewForTest(position: Int): View =
        trackAdapter.getView(position, null, trackList)

    /** The file the player's session is standing on, for a check that wants the bytes on the phone. */
    internal fun trackForTest(position: Int): Track? = trackRows.getOrNull(position)

    /** The row [position], held the way a thumb holds it. A check seam for the queue of held files. */
    internal fun holdRowForTest(position: Int) = rowHeld(position)

    /** The number the row [position] wears for being on the line of held files, 0 for a row nobody held. */
    internal fun queueNumberForTest(position: Int): Int = trackAdapter.getItem(position)?.queueNumber ?: 0

    // -- the player's presses -------------------------------------------------------------

    /**
     * The bar, wired to the player and to the session.
     * The bar paints itself from the player's states (`reportPlayback`) and from the queue's states
     * (the presses below paint shuffle and stop-after), and it is the only thing in the window that
     * presses the transport at all.
     */
    private fun bindPlaybar() {
        playbar.onPlayPause = { pressPlayPause() }
        playbar.onPrevious = { pressPrevious() }
        playbar.onNext = { pressNext() }
        playbar.onShuffle = { pressShuffle() }
        playbar.onStopAfter = { pressStopAfter() }
        playbar.onSeek = { positionMs -> player.exo.seekTo(positionMs) }
        // The bar asks for the form the window keeps it in: a press in the band's blank air asks for
        // the sheet, and the sheet's swipe down asks for the bar back.
        playbar.onExpand = { wanted -> if (wanted) showNowPlaying() else closeNowPlaying() }
        // The square comes back where the phone left it: "always" is the one state that outlives the
        // session, so a phone restarted on "always" stands the queue on "always" before the first
        // paint, and the square says so the moment the bar paints.
        queue.restoreStopAfter(
            if (model.stopAfterAlways.value) StopAfter.ALWAYS else StopAfter.OFF
        )
        playbar.paintStopAfter(queue.stopAfter)
        playbar.onVolume = { percent ->
            if (percent <= 100) {
                volume.setLevel(percent * volume.maxLevel / 100)
                player.setVolumeGain(BoostedAudio.GAIN)
            } else {
                // Above 100 the phone's dial is already at maximum; the extra 50 percent the desktop's
                // slider goes to is applied as gain on the processor, the same mapping the desktop uses
                // for VLC: slider 100→VLC 100, slider 150→VLC 200.
                volume.setLevel(volume.maxLevel)
                val vlcVol = 100 + (percent - 100) * 2
                player.setVolumeGain(BoostedAudio.GAIN * vlcVol / 100f)
            }
        }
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
     * The double press of the player's list: put the file on the phone, and start it.
     * A file the phone already has is put on the player; a file it does not have comes off the host
     * and onto the player.
     */
    private fun pressTake(taken: Track? = null) {
        val track = taken ?: selectedTrack()
        if (track == null) {
            statusLine.text = "Pick a file in the list first."
            statusLine.setTextColor(statusColor(StatusKind.INFO))
            return
        }
        model.take(track) { arrived, note, file ->
            runOnUiThread {
                // A take that lands on a window that is going away - the person left the app while the
                // file was coming down - has no window to answer, and a player released with it has no
                // decoder to hand the file to.
                if (isFinishing || isDestroyed) return@runOnUiThread
                statusLine.text = note
                statusLine.setTextColor(statusColor(if (arrived) StatusKind.SUCCESS else StatusKind.ERROR))
                if (arrived) startTrackFile(track, file) else playerLine.text = note
            }
        }
    }

    /**
     * A row of the player's list, pressed.
     * One press stands on the row, which is what the bar's presses work on.
     */
    private fun rowPressed(position: Int) {
        // The row is named by the file it is, so a list that repainted under the person's finger - a
        // file landing from a sync, a tab laid out again, the checked row moving - does not throw the
        // first press of a deliberate pair away.
        val pressed = trackRows.getOrNull(position)
        val twice = rowTaps.tapped(pressed?.name ?: "#$position", tapClockForChecks())
        trackList.setItemChecked(position, true)
        // One press stands the session on the row pressed, which is what the bar's presses walk out of.
        // A session left where it was while a person is pointing at a row is a bar that plays a file
        // nobody pressed.
        if (twice) pressTake(pressed) else queue.selectAt(sessionIndexForRow(position))
        // The readouts say what the session stands on, so the press that moves the session moves them
        // with it: the bar's line over its controls, and the sheet's two lines for a person with the
        // sheet open and a thumb on the list (see [paintNowPlayingReadouts]).
        paintNowPlayingReadouts()
    }

    /**
     * A row of the list held down.
     * Holding the row puts its file on the end of the line of files the person asked to hear next, and
     * the row wears the number of its turn; holding the row again takes it off the line, and the numbers
     * behind it come down by one because the line is a line and not a set.
     * A file the phone does not have is held just the same: the ask is about the file, and the row can
     * still be double-tapped to bring the bytes down before the queue comes to it.
     */
    private fun rowHeld(position: Int) {
        val track = trackRows.getOrNull(position) ?: return
        // The tab the row is standing on travels with the file: a name is only a name inside one chain's
        // folder, so a held file is looked for on the tab it was held from.
        val shown = model.selectedTabKey.value.orEmpty()
        val held = queue.held
        val holding = held.holdOrLetGo(shown, track)
        repaintHeldNumbers()
        // The sheet's line about what is coming answers the queue too, and on the press that changes it:
        // a person holding rows with one hand may be looking at the sheet with the other.
        paintNowPlayingReadouts()
        playerLine.text = if (holding) {
            PlaybackWords.heldWords(track.name, held.numberFor(shown, track.name))
        } else {
            PlaybackWords.letGoWords(track.name)
        }
    }

    /**
     * The numbers the rows wear for being on the line of held files, painted again.
     * The rows are laid out again but the session is not: `showTracks` would reseed the session, and a
     * session halfway through a shuffle is not started over because a row was held.
     */
    private fun repaintHeldNumbers() {
        trackAdapter.clear()
        paintRows().forEach { trackAdapter.add(it) }
    }

    /**
     * Put a file on the player from the beginning, and stand the session on it.
     * The player is not asked for a file the phone does not have.
     */
    private fun startTrackFile(track: Track, file: File) {
        if (!file.isFile) {
            playerLine.text = PlaybackWords.notOnPhoneYet(track)
            return
        }
        PhonePlayback.playFile(track, file, standingFor(track))
    }

    // -- the window's answers to the playing's questions (see [PlaybackStage]) ----------------

    /** Where a track's file lies on this phone, and which chain tab's folder it lies in. */
    override fun fileFor(track: Track): File = model.fileFor(track)

    /**
     * The session's number to stand on when [track] starts.
     * A session drawing out of the rows on the screen is stood on the row pressed.
     */
    override fun standingFor(track: Track): Int =
        if (shufflePool.isEmpty()) queue.names.indexOf(track.name) else queue.index

    /** The row this window has checked, which the bar's Play falls back on when nothing is playing. */
    override fun pickedTrack(): Track? = selectedTrack()

    /**
     * One file of the tab this window is showing, picked at random, put on the player.
     * A press of Play with nothing standing is the ask "play something from here": the tab is the answer
     * the person gave by looking at it, and the file within it is the thing the press does not say, so
     * the phone picks one of the tab's files that is actually on the phone (see [PlayPress.pick]).
     * The car's arrival asks the same question of the tab the app was left showing.
     */
    override fun playRandomOfShownTab(): Boolean {
        val picked = PlayPress.pick(trackRows, { model.fileFor(it).isFile }) ?: return false
        // The session is given the tab's rows when it has nothing of its own to walk, so the press that
        // started a file at random still has a next to go to: the bar's Next and a track ending carry on
        // from the row the pick landed on instead of stopping there. A session already walking a list is
        // left walking it - a person's own order is not quietly replaced by a press of Play.
        if (queue.size == 0) reseedSession()
        startTrackFile(picked, model.fileFor(picked))
        return true
    }

    /** A sentence on the window's player line. */
    override fun say(words: String) {
        playerLine.text = words
    }

    /** The window's line for the playing having ended on a file this phone cannot play. */
    override fun stoppedPlaying() {
        playerLine.text = playerLine.text.toString().trimEnd('.') + ". The playing has stopped."
    }

    /** The list's checked row, after the session moved onto another file. */
    override fun movedPaint() {
        paintCheckedRow()
    }

    /** The bar's square, in the state the session spent. */
    override fun paintedStopAfter(state: StopAfter) {
        playbar.paintStopAfter(state)
    }

    /** The bar's shuffle glyph, in the state the session is in - moved by someone other than this window. */
    override fun paintedShuffle(on: Boolean) {
        playbar.paintShuffle(on)
        // The sheet's line about what comes next answers a shuffle that turned itself on with "Shuffle
        // is on", because the track after this one is not chosen until this one ends.
        paintNowPlayingReadouts()
    }

    /**
     * The next file a person held onto, put on the player in place of the session's own next.
     * The window stands on the file's chain tab first: the held file's row is on that tab, and a bar
     * standing on a file the tab does not have paints a row nobody is checked on.
     * A file the phone does not have is not a reason for a playing to stop. The person is told the file
     * is not on the phone and asked to take it - the same ask a double press on the row answers - and the
     * session goes on with the order it already had.
     */
    override fun playHeld(held: HeldTrack): Boolean {
        if (held.chainKey != model.selectedTabKey.value && !PlayerTabs.isSearch(held.chainKey) &&
            model.tabs.value.any { it.key == held.chainKey }
        ) {
            model.selectTab(held.chainKey)
            trackRows = model.tracks.value
            reseedSession()
        }
        val file = if (held.chainKey.isEmpty()) model.fileFor(held.track)
                   else model.fileFor(held.track, held.chainKey)
        if (!file.isFile) {
            say(PlaybackWords.notOnPhoneYet(held.track))
            return false
        }
        startTrackFile(held.track, file)
        return true
    }

    /**
     * The shuffle's own order, back on the chain the last file a person held onto came off.
     * The window stands on that chain's tab, so the shuffle comes back looking like the listening the
     * person was doing and not like a tab they left behind. What the shuffle draws out of is left as the
     * person set it: the Settings tick about shuffling across tabs is theirs, and is not quietly
     * overridden because a queue of held files ran out - with the tick off, the tab this picks *is* the
     * chain's own rows, which is the rule read the plainest way.
     */
    override fun resumedShuffleOn(chainKey: String) {
        val shown = model.selectedTabKey.value
        if (chainKey != shown && !PlayerTabs.isSearch(chainKey) &&
            model.tabs.value.any { it.key == chainKey }
        ) {
            model.selectTab(chainKey)
            trackRows = model.tracks.value
            reseedSession()
        }
        val where = model.tabs.value.firstOrNull { it.key == chainKey }?.label ?: "the chain you held from"
        say(PlaybackWords.shuffleResumedWords(where))
        paintNowPlayingReadouts()
    }

    /** A file went onto the player: the row, the bar's strip, the phone's volume, the tab's recency. */
    override fun startedPaint(track: Track) {
        paintCheckedRow()
        playbar.showProgress(0L, 0L)
        // A file that was on the line of held files is off it now that it is playing, so the numbers the
        // rows wear come down by one with the file that came up.
        repaintHeldNumbers()
        // The sheet's two readout lines follow the session onto the file it has just started, so the
        // sheet says what is playing now and not what was playing when it was opened.
        paintNowPlayingReadouts()
        // A track started from a search result: the keyboard and the field's focus are taken away,
        // which runs the field's focus listener and brings the play bar - with its controls for the
        // track now playing - back to the bottom of the page.
        putKeyboardAway()
        searchField.clearFocus()
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        // The chain whose file just played becomes the most recently played, so its tab moves to the
        // front of the strip - the tab the person is looking at the moment they press play.
        model.playingChainOrNull()?.let { model.markChainPlayed(it.key) }
        // The recording's picture, asked for the moment the recording is the recording the person is
        // hearing: the phone's own files first, then Apple, Deezer, and MusicBrainz with the Cover Art
        // Archive behind them (see [SyncViewModel.requestCover] and [CoverSources]).
        model.requestCover(model.fileFor(track))
        // And the picture of the recording after this one, asked now while this one is playing.
        nextQueuedFile()?.let { model.prefetchCover(it) }
        // The phone can be muted - its own audio policy ducks and mutes this stream under its own sound
        // - and a file played into a muted phone is a file played into nobody.
        if (volume.raiseFromMute()) {
            playedWithQuietPhone = true
            playerLine.text =
                "Playing - the phone's volume was at 0, so it is at ${volume.quietComfortLevel} now."
        }
    }

    /**
     * The play bar's middle button.
     * It does what pressing it would do right now, which is the desktop's rule for the same button:
     * start a stopped track, pause a playing one, start a finished one from the top.
     */
    private fun pressPlayPause() {
        if (PlayerTabs.isSearch(model.selectedTabKey.value)) {
            pressPlayPauseYouTube()
            return
        }
        PhonePlayback.pressPlayPause()
    }

    private fun pressPrevious() {
        val moved = queue.previous()
        if (moved == null) {
            playerLine.text = PlaybackWords.noPrevious
            return
        }
        playItemAt(moved)
    }

    private fun pressNext() {
        // The bar's Next goes to the front of the line the person made by holding rows before it goes to
        // the session's own order: Next steps to the next thing they asked to hear, and the held files
        // were the thing asked for.
        if (PhonePlayback.playHeldNext()) return
        val moved = queue.next()
        if (moved == null) {
            playerLine.text = PlaybackWords.noNext
            return
        }
        playItemAt(moved)
    }

    /** Stand this window on the session's [position]th file and play it - false when the phone lacks it. */
    override fun playAt(position: Int): Boolean = playSessionAt(position)

    /**
     * Stand the bar on the item at [position] and play it - on a chain tab out of the files, on the
     * search tab out of the YouTube results.
     * The bar's Prev and Next do not know which list they are walking; this is the one place that
     * reads which tab is on the screen and sends the press to the right kind of item.
     */
    private fun playItemAt(position: Int) {
        if (PlayerTabs.isSearch(model.selectedTabKey.value)) playYouTubeAt(position) else playAt(position)
    }

    private fun pressShuffle() {
        val on = queue.toggleShuffle()
        // The list a shuffle draws out of is the shuffle and the Settings tick together, so the press
        // that turns the shuffle over moves the session onto the list it is now allowed to walk - the
        // tab's rows, or every chain tab's files - standing on the file it was standing on.
        reseedSession()
        paintCheckedRow()
        playbar.paintShuffle(queue.shuffled)
        // The line about what comes next answers a shuffle press with "Shuffle is on": the next track
        // is not chosen yet, and the sheet that knew it a moment ago does not know it now.
        paintNowPlayingReadouts()
        playerLine.text = PlaybackWords.shuffleWords(queue.shuffled, model.shuffleAcrossTabs.value)
    }

    private fun pressStopAfter() {
        // The cycle and the sentence are the process's, so the square the phone's own controls arm and
        // the square this square is are the same state (see [PhonePlayback.pressStopAfter]).
        val armed = PhonePlayback.pressStopAfter()
        // The square, in its three states: nothing at off, the amber of "this track is the last one",
        // the red of "every track stops when it ends" - `#stopAfterBtn`'s three rules in
        // `stylesheet.py`, and the reason the square carries a field and not a caption.
        playbar.paintStopAfter(armed)
        // "Always" is the square's one state that outlives the phone, so the press writes it down;
        // "off" and "once" are written off, so a phone that was on "always" and was turned off comes
        // back off.
        model.setStopAfterAlways(armed == StopAfter.ALWAYS)
    }

    /**
     * A file ran to its end.
     * This is where "stop after current" and shuffle live, and it is the same on the desktop: a track
     * ending advances to the next one, stops when the button says to, and spends a "once" on the way.
     */
    private fun trackFinished() {
        if (PlayerTabs.isSearch(model.selectedTabKey.value)) {
            youtubeFinished()
            return
        }
        PhonePlayback.trackFinished()
    }

    // -- the YouTube tab's session --------------------------------------------------------

    /** The search tab's play / pause, the same rule the chain's middle button follows. */
    private fun pressPlayPauseYouTube() {
        if (finishedHit) {
            playYouTubeAt(queue.index)
            return
        }
        val index = queue.index
        if (index < 0) {
            if (youtubeCount == 0) {
                playerLine.text = PlaybackWords.nothingPlaying
                return
            }
            playYouTubeAt(0)
            return
        }
        if (player.exo.playbackState == Player.STATE_IDLE) {
            playYouTubeAt(index)
            return
        }
        if (player.exo.isPlaying) player.pause() else player.exo.playWhenReady = true
    }

    /**
     * The search tab's track-end: the same "stop after current" and shuffle the chain's end honours,
     * walking the resolved YouTube results.
     * Advancing a YouTube row is asking the extractor for its stream, so the next row is resolved on
     * the view model's worker and handed back through [playYouTubeStream].
     */
    private fun youtubeFinished() {
        finishedHit = true
        val armed = queue.stopAfter
        if (queue.shouldStopAfterCurrent()) {
            playbar.paintStopAfter(queue.stopAfter)
            playerLine.text = if (armed == StopAfter.ALWAYS) PlaybackWords.stoppedAfterAlways
            else PlaybackWords.stoppedAfterOnce
            player.stop()
            playbar.paintPlay(Playback.ENDED)
            return
        }
        val moved = queue.next()
        if (moved == null) {
            playerLine.text = PlaybackWords.noNext
            return
        }
        finishedHit = false
        playYouTubeAt(moved)
    }

    /**
     * A row of the search tab, pressed.
     * One press stands the session on the row and checks it, so the bar's Play has a target; two
     * presses on the same row play it, the double press being the same act a chain row's double press
     * is. The rule is [RowTaps]'s, and the row is named by the words on it.
     */
    private fun ytRowPressed(index: Int, key: String) {
        val twice = rowTaps.tapped(key, tapClockForChecks())
        ytChecked = index
        paintYtChecked()
        queue.selectAt(index)
        if (twice) playYouTubeAt(index)
    }

    /**
     * Put the [position]th search row on the player.
     * The signed stream is not here - it is resolved on the view model's worker and handed back to
     * [playYouTubeStream] - so this stands the session on the row, checks it, clears any finished
     * state, and asks the view model for that row's audio.
     */
    private fun playYouTubeAt(position: Int) {
        if (position < 0 || position >= youtubeCount) return
        queue.selectAt(sessionIndexForRow(position))
        ytChecked = position
        paintYtChecked()
        finishedHit = false
        playingTrack = null
        // A search row is not the recording the bar is wearing. The album cover of the chain file that
        // just stopped says something about this video that is not true, and the video's own picture
        // has an id to be fetched by - which the phone only has once the stream resolves.
        model.clearCover()
        playbar.showProgress(0L, 0L)
        // The session has moved onto a search row, so the sheet's two lines name the search rows: the
        // file itself has no tags to read and its name is the title the search answered with.
        paintNowPlayingReadouts()
        putKeyboardAway()
        model.playSearchResult(position)
    }

    /** The row the search session is standing on, painted as picked - the chain list's checked row, by hand. */
    private fun paintYtChecked() {
        ytRows.forEachIndexed { i, row ->
            row.setBackgroundColor(if (i == ytChecked) DesktopPalette.HOVER else Color.TRANSPARENT)
        }
    }

    /**
     * The bar's visibility: the keyboard's, and the tab's, and whether the search has anything to
     * control.
     * The bar steps aside while the keyboard is up, exactly as it always did, and comes back when it
     * is down.
     */
    private fun applyPlaybarVisibility() {
        // A bar that has been moved into the now-playing sheet is the whole screen the person is
        // looking at. The rules below are the rules for a bar riding at the bottom of the player page.
        if (nowPlaying) {
            playbar.visibility = View.VISIBLE
            return
        }
        val search = PlayerTabs.isSearch(model.selectedTabKey.value)
        val show = !keyboardWasUp && !(search && youtubeCount == 0)
        playbar.visibility = if (show) View.VISIBLE else View.GONE
    }

    // -- window helpers -------------------------------------------------------------------

    /** A list of rows a thumb can hit. */
    private fun readableRows(rowLayout: Int): ArrayAdapter<String> =
        object : ArrayAdapter<String>(this, rowLayout) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = super.getView(position, convertView, parent) as TextView
                row.apply {
                    textSize = 14f
                    setPadding(dp(4), dp(14), dp(4), dp(14))
                    maxLines = 2
                }
                return row
            }
        }

    /**
     * A press the thumb can reach: the framework's button, with the size a thumb hits at.
     * [small] draws it at the Sync page's size - [Rounded.roundSync], and a caption at
     * [Rounded.SYNC_TEXT_SP] - which is the app's own press a quarter smaller, and nothing else about
     * it.
     */
    private fun fileButton(label: String, small: Boolean = false, action: () -> Unit): Button = Button(this).apply {
        text = label
        textSize = if (small) Rounded.SYNC_TEXT_SP else Rounded.TEXT_SP
        if (small) Rounded.roundSync(this) else Rounded.round(this)
        setOnClickListener { action() }
    }

    /**
     * The one press in a header.
     * It is drawn with the window's accent, which is the only place a `colorAccent` is used on purpose
     * in this app; a label on a header is not a press, which is the point of the header's first
     * column.
     */
    private fun topButton(label: String, tooltip: String, small: Boolean = false, action: () -> Unit):
        Button = Button(this).apply {
        text = label
        contentDescription = tooltip
        tooltipText = tooltip
        textSize = if (small) Rounded.SYNC_TEXT_SP else Rounded.TEXT_SP
        if (small) Rounded.roundSync(this) else Rounded.round(this)
        setOnClickListener { action() }
    }

    /**
     * The Settings button, as the desktop draws it: a gear and no word.
     * Qt draws it from Segoe MDL2 Assets (`QPushButton("\uE713")` in `ui_builder.py:1413`); that font
     * is not on Android, so the gear is drawn as a glyph and wrapped in a [GlyphDrawable] for the
     * framework Button.
     */
    private fun gearButton(action: () -> Unit): Button = Button(this).apply {
        text = ""
        contentDescription = "Settings"
        tooltipText = "Settings"
        textSize = 16f
        // The gear carries the glyph and no box ([Rounded.glyphOnly]): the framework's grey square is
        // gone, as the person asked, and no outline is drawn in its place - a box is drawn, and so
        // rounded, only where there is a background to round, and a gear has none.
        minWidth = 0
        minHeight = 0
        background = Rounded.glyphOnly(this, Glyph.GEAR, dp(24))
        stateListAnimator = null
        // The glyph is drawn by the background, which fills the box and puts the glyph on the box's
        // middle line.
        gravity = Gravity.CENTER
        setPadding(0, 0, 0, 0)
        includeFontPadding = false
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(30))
        setOnClickListener { action() }
    }

    /**
     * The tab row's search press, drawn as the magnifying glass, in the same shape the header's gear is
     * drawn - a framework `Button` carrying the glyph as a compound drawable, because the phone has no
     * font that turns the codepoint into the shape.
     */
    private fun searchButton(action: () -> Unit): Button = Button(this).apply {
        text = ""
        contentDescription = "Search"
        stateListAnimator = null
        includeFontPadding = false
        setPadding(0, 0, 0, 0)
        // The glass carries the glyph and no box ([Rounded.glyphOnly]), as the header's gear does. It
        // rides as the button's background, which fills the space it is pressed in and centres the
        // glyph in it.
        background = Rounded.glyphOnly(this, Glyph.SEARCH, dp(22))
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        setOnClickListener { action() }
    }

    /**
     * The colour a status message is written in - the desktop's three colours for its sync messages: the
     * green of a finished sync, the red of a failure, and the grey of a line that is only information.
     */
    private fun statusColor(kind: StatusKind): Int = when (kind) {
        StatusKind.SUCCESS -> DesktopPalette.SUCCESS
        StatusKind.ERROR -> DesktopPalette.RED
        StatusKind.INFO -> DesktopPalette.SECONDARY
    }

    /**
     * Open the tab's search field, or close it.
     * The glass is one press that does both: it opens the field and puts the keyboard on it, and
     * pressing it again empties the field - which shows the whole tab again - and takes the field off
     * the screen.
     */
    private fun toggleSearch() {
        if (searchRow.visibility == View.VISIBLE) closeSearch() else openSearch()
    }

    private fun openSearch() {
        searchRow.visibility = View.VISIBLE
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN)
        // The keyboard, once it is up, hides the play bar and leaves the list the room the bar held, so
        // more of the tab's rows stay on screen while a person types (see [watchKeyboard]).
        keyboardWasUp = false
        searchField.requestFocus()
        val manager = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        manager.showSoftInput(searchField, InputMethodManager.SHOW_IMPLICIT)
    }

    /** Closing the search clears the query (the empty text writes the whole tab back) and hides the field. */
    private fun closeSearch() {
        // The keyboard is put away first, while the field still holds the window token the keyboard is
        // hidden from. Hiding it after the focus is cleared has nothing left to hide from, and a
        // keyboard left up under a search that has closed is a keyboard over a page that is no longer
        // searching.
        val manager = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        manager.hideSoftInputFromWindow(searchField.windowToken, 0)
        searchField.setText("")
        searchRow.visibility = View.GONE
        searchField.clearFocus()
        keyboardWasUp = false
        // The page goes back to sizing around the keyboard, and the keyboard's visibility pass returns
        // the play bar (see [watchKeyboard]).
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    /** The one place the keyboard's own state drives the page. */
    private fun watchKeyboard() {
        ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { _, insets ->
            val typing = insets.isVisible(WindowInsetsCompat.Type.ime())
            val wasUp = keyboardWasUp
            keyboardWasUp = typing
            applyPlaybarVisibility()
            // The keyboard is taken as dismissed only on the fall from up to down. On the open
            // animation the insets read the keyboard as not-yet-visible for a beat while it slides up,
            // and clearing the focus on that beat is what left the field focused-without-a-caret - the
            // underline losing its accent, keyboard up, no caret.
            if (wasUp && !typing && searchField.hasFocus()) {
                window.decorView.post { searchField.clearFocus() }
            }
            insets
        }
    }

    /** The keyboard, put away. */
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
     * A `dp` is the size the density says it is, and a window built with pixels gets a screen whose
     * text is set by the screen, not by the person.
     */
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /**
     * The states, watched.
     * The desktop's card callbacks are the desktop's way of doing this; a phone has no callbacks in
     * its own model, it has flows, and watching a flow is the way a window on a phone is kept from
     * reading the model on a beat.
     */
    private fun readFlows() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    model.status.collectLatest { message ->
                        val colour = statusColor(message.kind)
                        for (line in listOf(statusLine, syncStatusLine, addChainStatusLine, settingsStatusLine)) {
                            line.text = message.text
                            line.setTextColor(colour)
                        }
                    }
                }
                launch { model.chains.collectLatest { rebuildCards() } }
                launch {
                    // The chains waiting behind the one that is pulling. The worker's queue moves on
                    // its own thread and at its own pace - a chain drops off the note the instant its
                    // turn comes - so the note is watched and not asked about, the same as the cards
                    // above it.
                    model.queuedSyncs.collectLatest { paintQueuedSyncs() }
                }
                launch { model.tabs.collectLatest { showTab(model.selectedTabKey.value) } }
                launch { model.selectedTabKey.collectLatest { showTab(it) } }
                // A tab pinned with a long press moves in the strip, and the strip repaints the pins.
                launch { model.pinnedTabs.collectLatest { showTab(model.selectedTabKey.value) } }
                launch { model.tracks.collectLatest { showTracks(it) } }
                // The picture of what is playing, painted on the bar as it is found. A file with no
                // picture published at all is the bar with no picture, which is the bar saying so in
                // words (see [Playbar.showCover]).
                launch { model.cover.collectLatest { cover -> playbar.showCover(cover?.bytes) } }
                // The search's answer is the rows and their count together, and they are set in
                // lockstep in the view model; collecting the count and reading the rows off it renders
                // them with the count already in hand, so the bar's visibility gate reads the number of
                // rows it is being shown.
                launch {
                    model.searchCount.collectLatest { count ->
                        youtubeCount = count
                        renderYouTubeResults(model.searchRows.value)
                    }
                }
                launch {
                    model.streamRequest.collectLatest { request ->
                        // Once per order, and never to a window that is only starting to read (see
                        // [StreamPlay.order] and [playedStreamOrder]).
                        if (request != null && request.order > playedStreamOrder) {
                            playedStreamOrder = request.order
                            playYouTubeStream(request)
                        }
                    }
                }
                launch {
                    // Developer mode changes what the rows and the cards say without changing any value
                    // behind them, so no other flow moves when it is pressed: this watch repaints the
                    // two lists that show those words, and puts the Settings page's tick where the
                    // model ended up.
                    model.developerMode.collectLatest { shown ->
                        developerBox.setChecked(shown)
                        rebuildCards()
                        showTracks(model.tracks.value)
                        // The Settings page's block of ask shapes rides on the same switch: it is the
                        // app's own machinery written out, so it shows with the rest of the machinery.
                        paintAskShapes()
                    }
                }
                launch {
                    // The pool a shuffle draws out of is this setting, so the press of the tick moves
                    // the session onto the list it is now allowed to walk - the tab's rows, or every
                    // chain tab's files - standing on the file it was standing on, and repaints the
                    // bar's shuffle glyph, which says what a Next does on this session.
                    model.shuffleAcrossTabs.collectLatest { shown ->
                        shuffleTabsBox.setChecked(shown)
                        reseedSession()
                        paintCheckedRow()
                        playbar.paintShuffle(queue.shuffled)
                        // The pool a shuffle draws out of has just changed, so what the sheet says
                        // about what comes next has changed with it.
                        paintNowPlayingReadouts()
                        // The Settings page's own line is written by that page - on opening, and on the
                        // press of the tick - and not from here: this watcher runs the moment the
                        // window starts reading the flows, and a window that paints the Settings page's
                        // answer at startup has written a page the person is not looking at.
                    }
                }
                launch {
                    // "Show playback notification" is the phone's play bar for this app, and the
                    // process's playing is what carries it: the switch's answer goes to
                    // [PhonePlayback], which asks the phone for the service when it is on and the sound
                    // is playing, and takes the service - and the notification with it - off when it is
                    // not.
                    model.playbackNotification.collectLatest { shown ->
                        playbackNotifyBox.setChecked(shown)
                        PhonePlayback.setNotificationWanted(applicationContext, shown)
                        if (shown) askNotificationLeave()
                    }
                }
                launch {
                    // The album art switch follows the model, the same rule as the switches above.
                    model.albumArtCache.collectLatest { shown ->
                        albumArtBox.setChecked(shown)
                    }
                }
                launch {
                    // The car switch follows the model, the same rule as the switches above, and the
                    // phone's leave to let this app see its Bluetooth is asked for here - once per
                    // window, and only with the switch standing on on, so the box is put up by the
                    // press that asks for the car and not by the app opening.
                    model.carAutoPlay.collectLatest { shown ->
                        carPlayBox.setChecked(shown)
                        if (shown) askBluetoothLeave()
                        else {
                            carChoiceRow.removeAllViews()
                            carChoiceRow.visibility = View.GONE
                        }
                    }
                }
                launch {
                    // The cache's own words - what it is holding and what it spent on it. The two
                    // numbers move together when a cover is kept and when the cache is cleared, so the
                    // line is painted from the pair the model publishes, and never off the cache's own
                    // folder (see [CoverCache.albumArtCacheLine]).
                    combine(model.albumArtBytes, model.albumArtCount) { bytes, count ->
                        CoverCache.albumArtCacheLine(count, bytes)
                    }.collectLatest { words -> albumArtLine.text = words }
                }
                launch {
                    // The phone's one total for the music its chains pulled. The two numbers move
                    // together - every file a sync lands, every folder a chain's name turns out to
                    // share - so the line is painted from the pair the model publishes and never off a
                    // folder this window is standing on (see [SyncViewModel.measureDataOnPhone]).
                    combine(model.dataBytes, model.dataFiles) { bytes, files ->
                        ChainSettings.dataWords(files, bytes)
                    }.collectLatest { words -> dataLine.text = words }
                }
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
     * The list of files the player page shows: the songs of the tab the player page is on, in the
     * order the view model puts them.
     * A row names the recording, and puts its length at the right end of the line.
     */
    private fun showTracks(tracks: List<Track>) {
        // The list on the screen is the list the session plays out of, and the session has to be told
        // every time it changes: a session built once out of an empty list has nothing to walk, and the
        // bar answers "this is the last track in the host's list" over a screen full of files.
        trackRows = tracks
        reseedSession()
        playbar.paintStopAfter(queue.stopAfter)
        playbar.paintShuffle(queue.shuffled)

        val rows = paintRows()
        trackAdapter.clear()
        rows.forEach { trackAdapter.add(it) }
        val chain = model.playingChain.value
        Log.i("yt-msd", "rows " + rows.size + " for " + (chain?.name ?: "no chain") + ": " +
            rows.joinToString(", ") { it.label })
        // The row the session is standing on is the row the list shows checked, and not the row the
        // list last showed checked: a tab switch moves the rows under the check.
        paintCheckedRow()
    }

    /**
     * The rows the list paints for the tracks it is showing, wearing the numbers of the held files.
     * The row carries what the phone is holding; the window says what the row says.
     * A held file's turn is asked of the chain tab the rows belong to: a name is only a name inside one
     * chain's folder, so the same name on two chains' tabs is two files, and the number belongs to the
     * tab the file was held from.
     */
    private fun paintRows(): List<TrackRow> {
        val chain = model.playingChain.value
        // The bytes and the tags are read off the row, and shown by this: the phone's own answer about
        // its own numbers, asked once per paint so every row on the screen is standing on the same side
        // of the setting.
        val developer = model.developerMode.value
        val shown = model.selectedTabKey.value.orEmpty()
        val held = queue.held
        return trackRows.map { track ->
            val number = held.numberFor(shown, track.name)
            val length = track.tags.durationWords()
            if (track.isOnPhone) {
                val full = FileSize.isFullCopyOf(
                    askedAsSmallCopy = chain != null && chain.quality.isNotEmpty() && track.sha256.isNotEmpty(),
                    heldBytes = track.heldBytes,
                    hostBytes = track.size,
                )
                val shape = if (full) ", the host's full copy" else ""
                val heldBytes = "(" + FileSize.words(track.heldBytes) + " on the phone" + shape + ")"
                TrackRow(
                    label = if (developer) track.name + "  " + heldBytes else track.tags.label(track.name),
                    duration = length,
                    queueNumber = number,
                )
            } else {
                val wanted = "(" + FileSize.words(track.size) + " on the host)"
                TrackRow(
                    label = track.tags.label(track.name) + "  - not on the phone" +
                        if (developer) "  " + wanted else "",
                    duration = "",
                    queueNumber = number,
                )
            }
        }
    }

    /**
     * The tab the player page is showing.
     * A chain tab is the list; the YouTube search tab is the plan's words, and nothing to press.
     */
    private fun showTab(key: String?) {
        tabStrip.show(model.tabs.value, key, model.pinnedTabs.value)
        val search = PlayerTabs.isSearch(key)
        trackList.visibility = if (search) View.GONE else View.VISIBLE
        searchPane.visibility = if (search) View.VISIBLE else View.GONE
        // The YouTube tab has its own search box, so the tab row's magnifying glass - the search of the
        // file list - is off on this tab: a tab with two search bars is a tab with one bar too many.
        searchButton.visibility = if (search) View.GONE else View.VISIBLE
        // The search field searches the list of a chain tab. Moving to a different tab is a different
        // list, so the field is cleared - a search typed against one tab's names does not carry onto
        // the next. The field goes away with the search tab, which has no list to search.
        if (key != lastShownKey) {
            lastShownKey = key
            if (searchField.text.isNotEmpty()) {
                searchField.setText("")
                model.setQuery("")
            }
        }
        if (search) {
            // The search tab has no list of files to search, so the field - and the play bar it hid -
            // come back to their resting state.
            closeSearch()
            // The list of rows is gone from the screen. The press pair is forgotten only then: the rows
            // of a chain that came back are the same rows, and a person mid-pair on a list that merely
            // repainted is a person whose second press means the same thing the first one meant.
            rowTaps.forget()
            // The search tab's rows are the session the bar walks. Re-seed it from the rows on the
            // screen so the bar's presses, a tab away from a chain, stand on the YouTube results and
            // not on the chain's files. The search tab's stream is a fresh session: its finished flag
            // goes with the chain's.
            youtubeCount = model.searchCount.value
            finishedHit = false
            ytChecked = -1
            renderYouTubeResults(model.searchRows.value)
        }
        applyPlaybarVisibility()
    }

    /**
     * Paint the YouTube tab's rows: one clickable line per search answer, in the order YouTube gave
     * them.
     * A row is the words the view model built - the title, and the channel and length under it - and a
     * press on a row plays the video behind that row.
     */
    private fun renderYouTubeResults(rows: List<String>) {
        ytResults.removeAllViews()
        ytRows.clear()
        rows.forEachIndexed { index, line ->
            val row = TextView(this).apply {
                text = line
                textSize = 15f
                setPadding(0, dp(8), 0, dp(8))
                isClickable = true
                isFocusable = true
                // A row is the words the view model built - the title, and the channel and length under
                // it - and it is pressed the way a chain row is: one press stands the bar on it, two
                // presses on the same row play it.
                setOnClickListener { ytRowPressed(index, line) }
            }
            ytRows.add(row)
            ytResults.addView(row)
        }
        // The rows on the screen are the list the bar walks. Seed the session with them the way the
        // chain's rows are seeded, keeping the row the session is standing on across a repaint; the
        // bar's shuffle and square say what this session is set to.
        if (PlayerTabs.isSearch(model.selectedTabKey.value)) {
            // The standing is kept across a repaint of the same answers, and dropped when the answers
            // are not the ones it belongs to: a chain file that the bar was standing on is not one of
            // the search's titles, and a session that kept it would walk a file the screen is not
            // showing.
            queue.reseed(rows, queue.current().takeIf { it in rows })
            ytChecked = queue.index
            paintYtChecked()
            // Results have answered, so the keyboard that was up to type the search is put away: the
            // bar steps aside while the keyboard is up, and the rows the search brought back are the
            // reason the bar is wanted. Putting the keyboard away here is what lets the controls onto
            // the results.
            if (youtubeCount > 0) {
                keyboardWasUp = false
                putKeyboardAway()
            }
            if (::playbar.isInitialized) {
                playbar.paintStopAfter(queue.stopAfter)
                playbar.paintShuffle(queue.shuffled)
                // The rows on the screen are the list the session draws out of, so a new tab's rows are
                // a new answer to "what is up next" - and a new name for the file the session stands
                // on, whose tags have only now been read.
                paintNowPlayingReadouts()
            }
        }
        if (::playbar.isInitialized) applyPlaybarVisibility()
    }

    /**
     * Hand the player a stream a search row asked for.
     * The signed URL is never put on a status line.
     */
    private fun playYouTubeStream(request: StreamPlay) {
        // The video's own frame, on the sheet's square: fetched by the id the play order carries,
        // because a video needs no search to find its picture (see [SyncViewModel.requestVideoCover]
        // and [YouTubeThumbs]).
        model.requestVideoCover(request.videoId, request.title)
        player.playStream(request.url, request.headers, request.type)
        playerLine.text = request.title
        PhonePlayback.soundStarted()
    }

    /** The window's own back press, so a relaunch after a system kill opens where it opened. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // The intent the window was opened with is kept, as the phone expects of a window that is
        // reused rather than rebuilt: a window that came from a link and is asked again answers the new
        // ask.
        setIntent(intent)
        val ask = VoiceLinks.parse(intent.dataString)
        if (ask != null) {
            // The bar, the line and the list an ask works on are the player page's, so the ask is
            // answered with the person looking at them rather than at the Settings page they had left
            // the window on.
            showPlayerPage()
            answerTheAsk(ask)
            return
        }
        // What else the phone is able to hand a standing window: its own notification's tap - a tap on
        // the sound, so the sound's page, as it has always been - and the launcher's icon, which is a
        // person coming back to wherever they had been.
        if (intent.action != Intent.ACTION_MAIN) showPlayerPage()
    }

    // -- a thing asked of this window from outside it -----------------------------------------

    /** The ask [intent] carries, which is nothing at all for an ordinary launch of this window. */
    private fun answerTheAsk(intent: Intent?) = answerTheAsk(VoiceLinks.parse(intent?.dataString))

    /**
     * The ask [ask], answered.
     * A link is the only thing that can ask this window for anything from outside itself: a shortcut
     * on a launcher, a widget, a press in another app, and later whatever the phone's own assistant is
     * wired to.
     */
    private fun answerTheAsk(ask: VoiceRequest?) {
        when (ask) {
            null -> return

            is VoiceRequest.Transport -> when (ask.action) {
                // The bar's presses, from outside the bar. `PLAY` onto a session that is already
                // playing is left alone on purpose: the middle button's rule is to pause a playing
                // track, and a person who says "play" over a track that is playing did not ask for it
                // to stop.
                VoiceTransport.PLAY -> if (!player.exo.isPlaying) pressPlayPause()
                VoiceTransport.PAUSE -> if (player.exo.isPlaying) {
                    player.pause()
                    say(VoiceWords.pausedWords)
                }
                VoiceTransport.NEXT -> pressNext()
                VoiceTransport.PREVIOUS -> pressPrevious()
                VoiceTransport.STOP -> PhonePlayback.sessionStopped()
            }

            is VoiceRequest.Shuffle -> if (queue.shuffled != ask.on) pressShuffle()
            else say(VoiceWords.shuffleWords(queue.shuffled, model.shuffleAcrossTabs.value))

            VoiceRequest.NowPlaying -> say(whatIsPlayingWords())

            is VoiceRequest.Search -> askYouTube(ask.words)

            is VoiceRequest.ShowCollection -> showWhatIsNamed(ask.key)

            is VoiceRequest.PlayWords -> {
                setShuffleThePersonAskedFor(ask.shuffle)
                playWhatIsNamed(ask.words, ask.shuffle)
            }

            is VoiceRequest.PlayCollection -> {
                val named = collectionNamed(ask.name)
                if (named == null) say(VoiceWords.nothingNamedWords(ask.name))
                else {
                    setShuffleThePersonAskedFor(ask.shuffle)
                    playTheCollection(named, ask.shuffle)
                }
            }
        }
    }

    /**
     * The recordings this phone can be asked for, in the names a person can say out loud.
     * Built from the pool the shuffle already walks - every chain tab's files, in the strip's order,
     * the search tab's rows left out - so a voice can only ever be offered files the app is itself
     * willing to play.
     */
    private fun voiceCollections(): List<VoiceCollection> {
        val pool = model.shuffleRowsAcrossTabs()
        return VoiceCollections.forTabs(model.tabs.value) { key ->
            pool.filter { it.chainKey == key }.map { it.track }
        }
    }

    /** The thing [words] names, played - or the phone's own YouTube search, which is what a miss is for. */
    private fun playWhatIsNamed(words: String, shuffle: Boolean?) {
        when (val chosen = VoiceResolver.choose(words, voiceCollections())) {
            is VoiceChoice.Recording -> {
                say(VoiceWords.playingWords(ChainSync.plainName(chosen.ref.name), chosen.collection.label))
                standOnAndPlay(chosen.ref)
            }

            is VoiceChoice.Named -> playTheCollection(chosen.collection, shuffle)

            VoiceChoice.Nothing -> {
                // A guess is the wrong answer. The phone has a YouTube search, and its rows are the
                // person's pick of them rather than this window's - so the words go there, and the
                // sentence says both what the phone does not have and what it is doing about it, in the
                // one line the person gets.
                say(VoiceWords.nothingWords(words))
                askYouTube(words, sayIt = false)
            }
        }
    }

    /**
     * A named set, from its first row.
     * The shuffle does not pick the first file: the person asked for a shuffle, the session is on one,
     * and the file after this one is the shuffle's draw.
     */
    private fun playTheCollection(collection: VoiceCollection, shuffle: Boolean?) {
        val first = collection.refs.firstOrNull()
        if (first == null) {
            say(VoiceWords.emptyWords(collection.label))
            return
        }
        say(VoiceWords.namedWords(collection.label, shuffle == true))
        standOnAndPlay(first)
    }

    /**
     * The collection [name] names: its label, or the key a link carried - `artist:ada` for an artist,
     * `everything` for the whole phone.
     */
    private fun collectionNamed(name: String): VoiceCollection? {
        val collections = voiceCollections()
        val said = VoiceResolver.normalize(name)
        return collections.firstOrNull { it.key == name || VoiceResolver.normalize(it.label) == said }
            ?: (VoiceResolver.choose(name, collections) as? VoiceChoice.Named)?.collection
            ?: VoiceCollections.everything(collections)?.takeIf {
                name.equals(it.key, ignoreCase = true) || said == VoiceResolver.normalize(it.label)
            }
    }

    /** Stand the window on [ref]'s tab, then on its row, and play it. */
    private fun standOnAndPlay(ref: VoiceRef): Boolean {
        if (ref.chainKey != model.selectedTabKey.value && model.tabs.value.any { it.key == ref.chainKey }) {
            model.selectTab(ref.chainKey)
            trackRows = model.tracks.value
        }
        reseedSession()
        paintCheckedRow()
        val row = trackRows.firstOrNull { it.name == ref.name }
            ?: shufflePool.firstOrNull { it.chainKey == ref.chainKey && it.track.name == ref.name }?.track
        if (row == null) {
            // The list moved under the ask - a sync, the search field hiding a row - between the words
            // and the play. The double press on a row is the press that takes a file, and a voice has
            // no press.
            say(VoiceWords.notOnPhoneWords)
            return false
        }
        val file = model.fileFor(row, ref.chainKey)
        if (!file.isFile) {
            say(VoiceWords.notOnPhoneWords)
            return false
        }
        startTrackFile(row, file)
        return true
    }

    /** The shuffle the person asked for, or the one they left the session with when they did not say. */
    private fun setShuffleThePersonAskedFor(shuffle: Boolean?) {
        if (shuffle != null && shuffle != queue.shuffled) pressShuffle()
    }

    /**
     * The search tab, with the words in its field and YouTube asked - and no row pressed.
     * [sayIt] is off when the caller has already said the whole of what happens next.
     */
    private fun askYouTube(words: String, sayIt: Boolean = true) {
        val said = words.trim()
        if (said.isEmpty()) return
        model.tabs.value.firstOrNull { it.isSearch }?.let { model.selectTab(it.key) }
        ytSearchField.setText(said)
        putKeyboardAway()
        if (sayIt) say(VoiceWords.searchingWords(said))
        model.searchYouTube(said)
    }

    /** The tab [name] names, stood on and shown, and no ask of the player at all. */
    private fun showWhatIsNamed(name: String) {
        val tabs = model.tabs.value
        val said = VoiceResolver.normalize(name)
        val tab = tabs.firstOrNull { it.key == name }
            ?: tabs.firstOrNull { !it.isSearch && VoiceResolver.normalize(it.label) == said }
        if (tab == null) {
            // A named set of files across the tabs has no tab of its own - the strip is the chains, and
            // only the chains (see [PlayerTabs]). The ask is answered with the truth and not with a
            // wrong tab.
            say(VoiceWords.noTabWords(name))
            return
        }
        model.selectTab(tab.key)
        showPlayerPage()
        say(VoiceWords.shownWords(tab.label))
    }

    /** What this phone is playing, in the now-playing sheet's own two sentences. */
    private fun whatIsPlayingWords(): String = VoiceWords.nowPlayingWords(
        playingTrack?.let { it.tags.label(it.name) } ?: PlaybackWords.nowPlayingNothing.substringAfter(": "),
        when {
            queue.shuffled -> PlaybackWords.upNextShuffle.substringAfter(": ")
            else -> nextQueuedFile()?.name?.let { ChainSync.plainName(it) }
                ?: PlaybackWords.upNextNothing.substringAfter(": ")
        },
    )

    // -- what the rotation checks read -----------------------------------------------------

    /** The page this window is standing on. */
    internal fun pageKeyForChecks(): String = pageKey()

    /** The highest YouTube play order this window has put on the player. */
    internal fun playedStreamOrderForChecks(): Long = playedStreamOrder

    /** How many reports this window has left on the player - the answer after it is destroyed is none. */
    internal fun openPlayerHooksForChecks(): Int = playerHooks.size

    /** The queue's session, as the window that is showing it. */
    internal fun stopAfterForChecks(): StopAfter = queue.stopAfter

    /** The files this session draws its shuffle out of, as the pool names it walks them by. */
    internal fun poolKeysForChecks(): List<String> = ShufflePool.keys(shufflePool)

    /** The file this session is standing on, named the way the list it walks names it. */
    internal fun standingForChecks(): String? = queue.current()

    /** The row the list on the screen shows checked. */
    internal fun checkedRowForChecks(): Int = trackList.checkedItemPosition

    /** The bar's shuffle square, the Next, and the previous, as the bar presses them. */
    internal fun pressShuffleForTest() {
        pressShuffle()
    }

    /** The Settings page's shuffle across tabs tick, as the window shows it. */
    internal fun shuffleAcrossTabsForChecks(): Boolean = model.shuffleAcrossTabs.value

    /**
     * An ask handed to this window exactly the way a link hands it - the same door the phone's launcher
     * shortcut, another app's press and the phone's own assistant all come through - so a check can ask
     * without needing a shortcut app to ask with it.
     */
    internal fun answerAskForChecks(link: String) = answerTheAsk(VoiceLinks.parse(link))

    /** Whether the session this window is driving is shuffled, which is the play bar's square and nothing else. */
    internal fun shuffleOnForChecks(): Boolean = queue.shuffled

    /** The Settings page's "Show playback notification" switch, as the window shows it. */
    internal fun playbackNotificationForChecks(): Boolean = model.playbackNotification.value

    /** What the app has asked the phone's playing service to do, oldest first. */
    internal fun playbackServiceCommandsForChecks(): List<String> = PhonePlayback.serviceCommandsForChecks()

    internal fun pressNextForTest() {
        pressNext()
    }

    internal fun pressPreviousForTest() {
        pressPrevious()
    }

    // -- the shuffle's pool: the tab it is on, or every chain tab ------------------------------------

    /**
     * The files this session draws its shuffle out of, when the phone shuffles across tabs, in the
     * order the tabs are in.
     * Empty is a session that draws out of the rows on the screen - which is what a phone with the
     * Settings tick off is, and what every session is before shuffle is pressed.
     */
    private var shufflePool: List<PoolRow> = emptyList()

    /** Is this session drawing out of every chain tab? Shuffle on, the tick on, and not on the search tab. */
    private fun shufflingAcrossTabs(): Boolean =
        queue.shuffled && model.shuffleAcrossTabs.value && !PlayerTabs.isSearch(model.selectedTabKey.value)

    /**
     * Tell the session what it draws out of - this tab's rows, or every chain tab's files - standing it
     * on the file it was standing on.
     */
    private fun reseedSession(rows: List<Track> = trackRows): Int {
        val pooled = shufflingAcrossTabs()
        shufflePool = if (pooled) model.shuffleRowsAcrossTabs() else emptyList()
        val standing = standingKey(pooled)
        return queue.reseed(
            if (pooled) ShufflePool.keys(shufflePool) else rows.map { it.name },
            if (standingIsOnTheShownTab(standing, pooled)) standing else null,
        )
    }

    /** Is the file the session stands on a file of the tab the window is showing? */
    private fun standingIsOnTheShownTab(standing: String?, pooled: Boolean): Boolean {
        val name = standing ?: return false
        // The search tab shows no chain's files, so no file of a chain is a file of the tab showing -
        // and a chain's file dragged into the search's list is a session walking a file the screen is
        // not showing.
        val shown = model.selectedTabKey.value
        if (PlayerTabs.isSearch(shown)) return false
        if (pooled) return true
        // The tab showing names the folder the file has to be in. The chain that is playing is a
        // different chain when the window has moved on from it, and the file of the chain left behind
        // is not a row of the tab that came in its place.
        val chain = PlayerTabs.chainFor(shown, model.chains.value) ?: return false
        return File(model.folderFor(chain), name).isFile
    }

    /** The file the session is standing on, named the way the pool names it or the way the tab names it. */
    private fun standingKey(pooled: Boolean): String? {
        val current = queue.current() ?: playingTrack?.name ?: return null
        val name = ShufflePool.nameOf(current)
        if (!pooled) return name
        // A session already standing on the pool is named by the pool, and that name is the one to keep.
        if (current.contains(ShufflePool.SEPARATOR)) return current
        // A session coming onto the pool stands on a file of the tab it is on, and the pool names its
        // chain. The chain named is the one holding the file: the tab showing when the file is one of
        // the tab's own, and the chain the window moved off when it is not.
        val home = homeChainOf(name) ?: model.playingChainOrNull() ?: return name
        return ShufflePool.key(home.key, name)
    }

    /**
     * The chain whose folder is holding [name], and null when no chain's folder holds it.
     * The tab showing answers first: a file of the tab is a file of that chain whatever else the phone
     * holds - two PCs' `Sermon 12.mp3` are two files, and the one on the screen is the one being
     * looked at.
     */
    private fun homeChainOf(name: String): PhoneChain? {
        val shown = PlayerTabs.chainFor(model.selectedTabKey.value, model.chains.value)
        if (shown != null && File(model.folderFor(shown), name).isFile) return shown
        return model.chains.value.firstOrNull { File(model.folderFor(it), name).isFile }
    }

    /**
     * The chain the file the session is standing on belongs to, and the tab a rebuilt window comes
     * back on.
     * A pooled session can stand on a file of a chain whose tab is not the one showing - the bar's
     * Next moved it there, and the person then pressed a tab of their own.
     */
    private fun standingChainKey(): String? {
        val current = queue.current()
        if (current != null && current.contains(ShufflePool.SEPARATOR)) return ShufflePool.chainOf(current)
        if (current != null) return model.selectedTabKey.value
        return playingTrack?.name?.let { model.playingChainOrNull()?.key }
    }
    /** The row of the list on the screen that the session's file is, and -1 when it is a file of another tab. */
    private fun rowIndexForSession(): Int {
        if (shufflePool.isEmpty()) return queue.index
        val picked = shufflePool.getOrNull(queue.index) ?: return -1
        return trackRows.indexOfFirst { it.name == picked.track.name }
    }

    /**
     * The row the list shows checked, worked out from where the session stands.
     * The list's check is a number in the rows on the screen and the session's standing is a number in
     * the list it draws out of, and those are the same number only while the session is drawing out of
     * the rows on the screen.
     */
    private fun paintCheckedRow() {
        trackList.clearChoices()
        val row = rowIndexForSession()
        if (row >= 0) trackList.setItemChecked(row, true)
    }

    /** The session's number of the row at [row] on the screen - the number the bar's presses walk from. */
    private fun sessionIndexForRow(row: Int): Int {
        val name = trackRows.getOrNull(row)?.name ?: return -1
        if (shufflePool.isEmpty()) return row
        val shown = model.selectedTabKey.value
        return shufflePool.indexOfFirst { it.track.name == name && it.chainKey == shown }
    }

    /** The file the session's [position]th name names, with the chain it belongs to. */
    private fun pickedAt(position: Int): PoolRow? {
        // The session's own list is what the bar's presses walk, so it is what a position is read out
        // of.
        val named = queue.names.getOrNull(position) ?: return null
        if (shufflePool.isEmpty()) {
            val shown = model.selectedTabKey.value ?: ""
            return trackRows.firstOrNull { it.name == named }?.let { PoolRow(shown, it) }
                ?: PoolRow(shown, Track(named, 0L, "", named))
        }
        return shufflePool.getOrNull(position)
            ?: ShufflePool.nameOf(named).let { PoolRow(ShufflePool.chainOf(named), Track(it, 0L, "", it)) }
    }

    /** The file the session's next name names, or null when the session has no next file to ask about. */
    private fun nextQueuedFile(): File? {
        if (queue.shuffled) return null
        val next = pickedAt(queue.index + 1) ?: return null
        return if (next.chainKey.isNotEmpty()) {
            model.fileFor(next.track, next.chainKey)
        } else {
            model.fileFor(next.track)
        }
    }

    /**
     * Stand the bar on the [position]th file of what the session draws out of, and play it.
     * Usually that is a file of the tab on the screen.
     */
    private fun playSessionAt(position: Int): Boolean {
        val picked = pickedAt(position) ?: return false
        if (picked.chainKey.isNotEmpty() && picked.chainKey != model.selectedTabKey.value) {
            model.selectTab(picked.chainKey)
            trackRows = model.tracks.value
        }
        paintCheckedRow()
        val file =
            if (picked.chainKey.isNotEmpty()) model.fileFor(picked.track, picked.chainKey)
            else model.fileFor(picked.track)
        if (!file.isFile) {
            playerLine.text = PlaybackWords.notOnPhoneYet(picked.track)
            return false
        }
        startTrackFile(picked.track, file)
        return true
    }

    internal fun shuffledForChecks(): Boolean = queue.shuffled
    internal fun finishedTrackNameForChecks(): String? = finishedTrack?.name
    internal fun youtubeFinishedForChecks(): Boolean = finishedHit

    companion object {
        /**
         * The view model a check builds the window with.
         * A window makes its view model inside its own `onCreate`, and the player is made inside the
         * view model - so a check that wants to read what a window asks a player to do, and what
         * survives a rotation, has to name the view model before the window is built.
         */
        internal var modelFactoryForChecks: ViewModelProvider.Factory? = null

        internal const val PAGE_PLAYER = "player"
        internal const val PAGE_SYNC = "sync"

        /**
         * The key the header's Sync press is remembered under, so [RowTaps] can tell a pair of presses
         * on it from a pair on anything else.
         * It is a name and not a file's name, which is what [RowTaps]'s rows are keyed by: the header
         * holds one control, and nothing a list can repaint under a person's finger.
         */
        private const val ALL_CHAINS_TAP_KEY = "sync every chain"

        internal const val PAGE_ADD_CHAIN = "add-chain"
        internal const val PAGE_SETTINGS = "settings"

        /**
         * The play bar's big form, laid over the player page.
         * It is a page in the one way the window's own session cares: a window rebuilt on the sheet
         * comes back on the sheet, and the phone's back press takes the sheet off before it takes a
         * page off.
         */
        internal const val PAGE_NOW_PLAYING = "now-playing"

        /** The colour a sheet is given on the day the theme answers its background with something unreadable. */
        private const val SHEET_FALLBACK: Int = 0xFF121212.toInt()

        /**
         * How long the now-playing sheet takes to travel across the window, whichever way it is going.
         * A fifth of a second: long enough for a thumb to follow where the sheet went, and short
         * enough that the list under it is there again before a person has decided to look for it.
         */
        internal const val SHEET_TRAVEL_MS = 240L

        private const val KEY_PAGE = "ytmsd.page"
        private const val KEY_PLAYING = "ytmsd.playing"

        /** The chain the playing file belongs to - the tab the window comes back on. */
        private const val KEY_PLAYING_CHAIN = "ytmsd.playing-chain"
        private const val KEY_FINISHED = "ytmsd.finished"
        private const val KEY_FINISHED_HIT = "ytmsd.finished-hit"
        private const val KEY_TRACK_INDEX = "ytmsd.track-index"
        private const val KEY_STOP_AFTER = "ytmsd.stop-after"
        private const val KEY_SHUFFLED = "ytmsd.shuffled"
        private const val KEY_YT_CHECKED = "ytmsd.youtube-checked"
        private const val KEY_PORT = "ytmsd.port"
        private const val KEY_SHAPE = "ytmsd.shape"
        private const val KEY_STREAM_ORDER = "ytmsd.stream-order"
        private const val KEY_SEARCH = "ytmsd.search"
        private const val KEY_SEARCH_OPEN = "ytmsd.search-open"

        /**
         * The lines of news each of the player page's two status lines keeps on a window with room: see
         * [applyWindowShape], which takes one of them away on a window that is sideways.
         */
        private const val STATUS_LINES = 2

        /**
         * Under this many dp of height a window lays its player page for itself - the phone lying
         * sideways, a window sharing its screen with another app, a foldable in the half of itself.
         */
        private const val SHORT_WINDOW_DP = 480
    }
}

/**
 * The player.
 * A file taken from a chain is played from where it lies on the phone - Media3 reads the local file,
 * so nothing about playback depends on the network, and a file taken in a session two weeks ago plays
 * exactly as one taken a second ago.
 */
open class PhonePlayer(
    context: Context,
    private val renderers: RenderersFactory = BoostedRenderersFactory(context),
) {

    /** The context the player was built with, kept so a stream's data source can be built with it. */
    private val appContext: Context = context

    /** The renderers this player plays with, which is what a check reads. */
    val renderersFactory: RenderersFactory get() = renderers

    /** How much louder a track is than the file on the phone, before the phone's dial does anything. */
    val boost: Float get() = BoostedAudio.GAIN

    /**
     * Raise the gain processor above the base boost, for a dial above 100 percent.
     * The processor is built lazily by the renderers factory - it appears when the player first plays
     * a file.
     */
    fun setVolumeGain(gain: Float) {
        (renderers as? BoostedRenderersFactory)?.gainProcessor?.gain = gain
    }

    val exo: ExoPlayer = ExoPlayer.Builder(context)
        .setRenderersFactory(renderers)
        .setAudioAttributes(
            // Media3's own attributes type, not `android.media.AudioAttributes`: the player takes its
            // own.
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

    open fun play(file: File) {
        exo.setMediaItem(MediaItem.fromUri(file.toURI().toString()))
        exo.prepare()
        exo.playWhenReady = true
    }

    /** Play a YouTube stream from a URL, sending the headers the extractor says must go with it. */
    open fun playStream(url: String, headers: Map<String, String>, type: String = "progressive") {
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(headers["User-Agent"] ?: "com.google.android.youtube")
            .setDefaultRequestProperties(headers)
        val dataSource = DefaultDataSource.Factory(appContext, http)
        // A direct signed url plays as a progressive stream; a DASH manifest (what a plain web client
        // is given, since the signed direct urls need a PO token) plays through Media3's own DASH
        // source.
        val mediaSource = when (type.lowercase()) {
            "dash" -> DashMediaSource.Factory(dataSource).createMediaSource(MediaItem.fromUri(url))
            else -> ProgressiveMediaSource.Factory(dataSource).createMediaSource(MediaItem.fromUri(url))
        }
        exo.setMediaSource(mediaSource)
        exo.prepare()
        exo.playWhenReady = true
    }

    /** Put the file on hold, with its place kept. The phone's focus loss does this, and Pause does it. */
    open fun pause() {
        exo.pause()
    }

    /**
     * Is the sound coming out of the phone right now? Getting ready counts: a track the player is
     * buffering is a track the person will hear in a moment, and a car arriving over it is a re-route
     * and not a start.
     */
    open val isMakingSound: Boolean
        get() = exo.playWhenReady &&
            (exo.playbackState == Player.STATE_READY || exo.playbackState == Player.STATE_BUFFERING)

    /**
     * Ask the phone for the stream again, as a player that was never paused would have it.
     * `open` so a check can count the one thing the car's route guard is allowed to do (see
     * [PhonePlayback.putSoundBackOnForCar]) without a decoder running underneath it.
     */
    open fun resumeForCar() {
        exo.playWhenReady = true
    }

    /** Let go of the file and the decoder. Play picks a file up again from the top. */
    open fun stop() {
        exo.stop()
    }

    /**
     * Say the playing's name out to the phone, so the play bar in the shade and the lock screen say
     * *Lore - Track 7* and not *yt-msd*.
     */
    open fun namePlaying(name: String) = Unit

    /**
     * Every reason the player stops, in the words Media3 gives.
     * A `Source error` alone is the message the first emulator run produced and taught nothing; the
     * cause underneath it - the file that was not there, the bytes that are not audio, the decoder
     * that refused - is the part a person needs.
     */
    fun reportErrors(report: (String) -> Unit): AutoCloseable {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                val reason = error.cause?.message ?: error.message ?: "the player refused the file"
                report("${error.errorCodeName} - $reason")
            }
        }
        exo.addListener(listener)
        return AutoCloseable { exo.removeListener(listener) }
    }

    /**
     * Which state the player is in, in words.
     * A player that lost audio focus is sitting there looking ready and is not playing; without this,
     * a pause, a lost stream, and a finished file are the same silent window, which is the "buggy
     * state" the first emulator run was in.
     */
    fun reportState(report: (String) -> Unit): AutoCloseable {
        val listener = object : Player.Listener {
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
        }
        exo.addListener(listener)
        return AutoCloseable { exo.removeListener(listener) }
    }

    /**
     * Which of the states a play bar cares about the player is in.
     * The bar's middle button says what pressing it would do, so it has to be told when the player
     * starts, pauses, finishes, and stops - the same four facts the desktop's `_update_play_button` is
     * called for.
     */
    fun reportPlayback(report: (Playback) -> Unit): AutoCloseable {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                report(classify(state, exo.playWhenReady))
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                report(classify(exo.playbackState, playWhenReady))
            }
        }
        exo.addListener(listener)
        return AutoCloseable { exo.removeListener(listener) }
    }

    /**
     * The one fact a playing session runs on: a file ran to its end.
     * Advancing to the next track, stopping because "stop after current" is armed, and spending a
     * "once" are all decided by whoever is watching for this.
     */
    fun reportFinished(report: () -> Unit): AutoCloseable {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) report()
            }
        }
        exo.addListener(listener)
        return AutoCloseable { exo.removeListener(listener) }
    }

    /** The phone taking the sound away because it believes the sound has nowhere to go. */
    fun reportRouteLoss(report: () -> Unit): AutoCloseable {
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady) return
                if (reason != Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) return
                report()
            }
        }
        exo.addListener(listener)
        return AutoCloseable { exo.removeListener(listener) }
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
     * Three named reasons and a number.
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

    open fun release() {
        exo.release()
    }
}

/**
 * The four states a phone's player is in, and the only states a play bar is built on.
 * The four are the desktop's play button's four rules verbatim.
 */
enum class Playback { GETTING_READY, PLAYING, PAUSED, ENDED, STOPPED }
