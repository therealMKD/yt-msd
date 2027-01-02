// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The phone's play bar: the desktop's bar, in the desktop's order, with the desktop's shapes, on the
// desktop's colours, and always on screen.
package mkd.ytmsd.phone

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import kotlin.math.roundToInt

/** The phone's play bar. One row of controls, the progress strip under them, both always on screen. */
class Playbar(context: Context) : LinearLayout(context) {

    /** The bar's own parts, named: a check and an accessibility read both want to point at them. */
    val volumeDial: BarSlider
    val volumePercent: TextView
    val prevButton: GlyphButton
    val playButton: GlyphButton
    val nextButton: GlyphButton
    val shuffleButton: GlyphButton
    val stopAfterButton: GlyphButton
    val timeLabel: TextView
    val progress: BarSlider

    /**
     * The strip's own row: the groove, and nothing else - the numbers that name it stand on the row
     * above it (see [readoutRow]), as they do on the desktop.
     */
    val progressRow: LinearLayout

    /**
     * The duration numbers' own row: the line above the strip they name, as the desktop puts them above
     * its progress slider.
     */
    val readoutRow: LinearLayout

    /**
     * The row of controls, exposed for the checks that read the order the controls are in - the row now
     * sits inside the frame the transport and the strip share, so it is not a direct child of the bar.
     */
    val controlRow: LinearLayout

    /** The popup a press on the volume number opens: the dial, at the size a thumb works at. */
    var volumePopup: PopupWindow? = null
        private set

    /**
     * The band the row of controls rides in, with the invisible open lying under it.
     * Named, because the bar's two forms move it (see [applyNowPlaying]).
     */
    val controlsAndReadout: FrameLayout

    /**
     * The invisible press in the band's blank air, above the duration numbers: the way the bar is
     * opened into the now-playing sheet.
     * It is the band's bottom layer, so a button still answers a press on itself and only the air that
     * belongs to none of them opens the sheet.
     */
    val openSheetButton: View

    /**
     * The picture of what is playing, and the note the bar draws in its place when there is none.
     * The pane is the weighted member of the bar's column in the now-playing form, and out of the way
     * in the bar as built.
     */
    val coverPane: FrameLayout
    val albumCover: ImageView
    val coverMissing: TextView

    /**
     * The line the queue's two states and the volume ride in the now-playing form - the row the bar
     * under the list of files has no room for.
     */
    val extrasRow: LinearLayout

    /**
     * The line naming the track after this one, at the very top of the window and above the picture.
     * It is the one readout that stayed where it was when the recording's own name moved under the
     * picture: what is coming is read at the top of the sheet, and what is being heard is read off the
     * picture it is wearing.
     */
    val upNextReadout: LinearLayout
    val upNextLine: TextView

    /**
     * The sheet's readout of the recording itself, under the picture: its name, and the album it came
     * off when its tags name one.
     * The name is the size the player page writes its own status lines, because this app has one size
     * for a readout and not one per page; the album is written a step under it, being the answer to a
     * question nobody is asking.
     */
    val trackReadout: LinearLayout
    val nowPlayingLine: TextView
    val albumLine: TextView

    /**
     * The line the bar says what it is hearing with, over the controls it belongs to.
     * The sheet reads the recording off the picture it is wearing and the list of files names every file
     * the tab holds; but the file being heard is not the file a thumb is looking at, and while the bar is
     * the bar it is the one thing on the page that knows the difference. So the bar says the recording's
     * name - its artist and its title, in the words the rows themselves use - and says nothing beside it,
     * and goes quiet for the sheet, where the picture says it better.
     */
    val barTrackLine: TextView

    /**
     * The words the bar's own line is holding, kept for the next time the bar is laid out.
     * [applyNowPlaying] rebuilds the bar's column whenever the window changes shape, and a readout that
     * forgot what it was saying would come back blank from a keyboard or a rotation.
     */
    private var barTrackWords = ""

    /**
     * The height the progress strip's box is, in dp: the touch floor standing up, the strip's own ink
     * lying down.
     * See [setBand].
     */
    private var stripBoxDp = MIN_TOUCH_DP

    /**
     * Whether the window the bar is standing in is short.
     * A short window is the one that cannot pay for a line of its own under the controls, so it is the
     * window that decides where the duration numbers live (see [applyNowPlaying]). Set by [setBand].
     */
    private var compactBand = false

    /**
     * Which form the bar is in: the bar under the list of files, or the bar filling a window as the
     * now-playing sheet.
     */
    var expanded: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            applyNowPlaying()
        }

    /** The ask for a form. The bar says which form it wants; the window decides where the bar goes. */
    var onExpand: ((Boolean) -> Unit)? = null

    private val swipeGate = SwipeGate.forMetrics(resources.displayMetrics)
    private var swiping = false

    /**
     * Whether the bar is the one asking for a cancel right now, in [handTheGestureToOurselves].
     * The cancel a bar sends is answered by the bar itself when it holds the press - the phone hands a
     * `ViewGroup` its own cancel back through `onTouchEvent` - and only a cancel from the phone is the
     * person putting a swipe down.
     */
    private var handingTheGesture = false

    /** The percent written in the open popup, painted with the dial and the number on the bar. */
    private var volumePopupCaption: TextView? = null

    var onPlayPause: (() -> Unit)? = null
    var onPrevious: (() -> Unit)? = null
    var onNext: (() -> Unit)? = null
    var onShuffle: (() -> Unit)? = null
    var onStopAfter: (() -> Unit)? = null

    /** A place in the file, in milliseconds - the progress strip's press, converted from its 0-10000 axis. */
    var onSeek: ((Long) -> Unit)? = null

    /** A volume on the desktop's 0-150 percent axis. */
    var onVolume: ((Int) -> Unit)? = null

    init {
        orientation = VERTICAL
        val edge = dp(8)
        // The bar carries the row, the time, and the strip.

        setPadding(edge, edge, edge, dp(4))
        // `QFrame {{ background-color: frame_bg; border-radius: 6px; }}` - the pane is a rounded rect,
        // which is the one shape a flat `setBackgroundColor` cannot make.
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(DesktopPalette.FRAME)
            cornerRadius = dp(6).toFloat()
        }

        // The row: the volume number at the desktop's end of it, the queue's two states flanking the
        // three transport buttons in the desktop's order, and a spacer that keeps the time out of the
        // row.
        controlRow = LinearLayout(context)
        val row = controlRow.apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // The desktop writes the word `Volume` beside the dial because its window is a metre wide. A
        // phone's panel is 411 dp and the same row has five controls and a time in it, so the word is
        // dropped, the number is what the row carries, and the dial lives in the popup a press on the
        // number opens - [openVolumeMenu].

        // The desktop's dial is 0-150 because libVLC will take a stream past its own maximum. A phone's
        // media stream has a maximum, and the phone's thirty percent of gain lives above it (see
        // BoostedAudio), so the dial here is the desktop's axis and the phone's level is what is
        // written on it.
        volumeDial = BarSlider(
            context,
            maximum = 150,
            seekable = true,
            grooveHeightPx = dp(VOLUME_GROOVE_DP),
            handlePx = dp(VOLUME_HANDLE_DP),
            fillColour = { DesktopPalette.volumeColour(volumePercentValue) },
        ).apply {
            contentDescription = "Volume"
            onValueChanged = { percent ->
                paintPercent(percent)
                onVolume?.invoke(percent)
            }
        }

        // `QLineEdit#volPct` - `background: transparent; border: none; padding: 0px`, centred, and
        // coloured by the same thresholds the dial is. A `TextView` is that, exactly; on the phone it
        // carries the number closed and opens the dial on a press, which is the whole of the desktop's
        // dial in the space a phone's row has.
        volumePercent = TextView(context).apply {
            text = "100%"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(DesktopPalette.FOREGROUND)
            contentDescription = "Volume 100% - press to set the volume"
            isClickable = true
            setOnClickListener { openVolumeMenu() }
        }
        // The box hugs the number - `WRAP_CONTENT`, so it is just wider than the characters it carries
        // - and keeps the 44 dp height, which is the touch floor a thumb needs to land on.
        row.addView(volumePercent, LayoutParams(LayoutParams.WRAP_CONTENT, dp(MIN_TOUCH_DP)))

        row.addView(View(context), LayoutParams(0, 1, 1f))

        // The transport a thumb works on: a quarter larger than the desktop's mouse-driven boxes - 45
        // and 55 against 36 and 44.
        prevButton = glyph(Glyph.PREVIOUS, "Previous track", 45, 25, 7) { onPrevious?.invoke() }
        // The play button's field is drawn close around the play glyph - an outline nearer the icon's
        // own size than the wide 66 dp box - so the field's bottom sits close under the glyph and the
        // button reads lower in the row.
        playButton = glyph(Glyph.PLAY, "Play / Pause", 66, 44, 12, outline = 52) { onPlayPause?.invoke() }
        nextButton = glyph(Glyph.NEXT, "Next track", 45, 25, 7) { onNext?.invoke() }
        shuffleButton = glyph(Glyph.SHUFFLE, "Shuffle Playback (Toggle)", 36, 20, 6) { onShuffle?.invoke() }
        // The square is the desktop's 24 px control, 20 px of ink. The field is taken 4 dp smaller than
        // the 44 dp touch box it sat in, and the glyph is centred in that box with no bottom offset, so
        // the square reads in the middle of its outline and not parked at the bottom.
        stopAfterButton = glyph(
            Glyph.SQUARE,
            PlaybackWords.stopAfterTooltips.getValue(StopAfter.OFF),
            24, 20, 6,
            outline = 40,
            // `#stopAfterBtn {{ color: {secondary_fg}; }}` - the square rests grey, not white, because
            // it is a mode and not a command.
            atRest = DesktopPalette.SECONDARY,
        ) {
            onStopAfter?.invoke()
        }
        // Shuffle sits to the left of the transport, stop-after to the right: the row is read left to
        // right as the queue's two states flanking the three transport buttons.
        for (button in listOf(prevButton, playButton, nextButton, stopAfterButton)) {
            (button.layoutParams as LinearLayout.LayoutParams).marginStart = dp(2)
        }
        row.addView(shuffleButton)
        row.addView(prevButton)
        row.addView(playButton)
        row.addView(nextButton)
        row.addView(stopAfterButton)

        // The play button is centred on the bar. Two weighted spacers of their own would centre the
        // whole row, and the row is not symmetric: the volume number and the shuffle sit left of the
        // transport and only stop-after sits right of it, so a play button between two equal spacers
        // lands 22 dp left of the bar's middle.
        row.addView(View(context), LayoutParams(dp(44), 1))
        row.addView(View(context), LayoutParams(0, 1, 1f))

        // The strip: the desktop's `ClickableSlider`, 20 px, 0-10000, press anywhere to seek. A press
        // paints the bar where the finger is at once; the file is seeked where the finger let go.
        progress = BarSlider(
            context,
            maximum = 10000,
            seekable = true,
            grooveHeightPx = dp(4),
            handlePx = dp(16),
        ).apply {
            contentDescription = "Position in the track - press to seek"
            onValueChanged = { tenThousandths -> paintScrub(tenThousandths) }
            onScrubFinish = { tenThousandths -> onSeek?.invoke((tenThousandths.toLong() * durationMs) / 10000L) }
        }

        // The row of controls is one band, the numbers another line, and the strip is under them.

        // The band the row of controls rides in, and the invisible press that lies under it.
        controlsAndReadout = FrameLayout(context)
        openSheetButton = View(context).apply {
            contentDescription = "Now playing - press to open"
            isClickable = true
            setOnClickListener { if (!expanded) onExpand?.invoke(true) }
        }
        // The press is as tall as the band it lies in - which is a number the bar has to give it.
        controlsAndReadout.addView(
            openSheetButton,
            FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(BAR_PLAY_DP - ROW_OVERHANG_DP)),
        )
        controlsAndReadout.addView(row, FrameLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM,
        ).apply { bottomMargin = -dp(ROW_OVERHANG_DP) })

        timeLabel = TextView(context).apply {
            text = Playbar.wordsOf(0L, 0L)
            textSize = 11f
            gravity = Gravity.END
            setTextColor(DesktopPalette.FOREGROUND)
            contentDescription = "Position and length of the track"
        }
        // The numbers' own line, above the strip: `layout.py` gives the controls' row its
        // `addStretch(1)` and then its `time_label`, and the progress slider is the member of the
        // column under that row.
        readoutRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.END
        }
        readoutRow.addView(timeLabel, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        progressRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        progressRow.addView(progress, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(controlsAndReadout, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // The cover pane: the picture of what is playing, taking whatever room the window gives it,
        // with the note drawn behind it.
        coverPane = FrameLayout(context)
        coverMissing = TextView(context).apply {
            text = "No album cover"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(DesktopPalette.SECONDARY)
            contentDescription = "No album cover for this track"
        }
        // The picture is a square, and it is shown whole. The pane it rides in takes whatever room the
        // sheet has left, which standing up is a tall rectangle; a square cover scaled to cover that
        // rectangle is a cover with its sides cut off and blown up to the height of the window.
        albumCover = SquareImageView(context).apply {
            contentDescription = "Album cover"
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        coverPane.addView(
            coverMissing,
            FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        // The square sits in the middle of the pane it was given: the pane is the sheet's leftover, and
        // the picture is the largest square in it, so the air left over belongs equally to every side.
        coverPane.addView(
            albumCover,
            FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )

        // The line the queue's two states and the volume ride in the now-playing form.
        extrasRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }

        // The sheet's readout of the recording itself, and the block it travels in.
        nowPlayingLine = TextView(context).apply {
            text = PlaybackWords.nowPlayingNothing
            textSize = READOUT_SP
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setTextColor(DesktopPalette.FOREGROUND)
            contentDescription = "Now playing"
        }
        // The album is written off the sheet altogether for a file whose tags name none, so the picture
        // takes the line's room back rather than sitting over a gap that says nothing.
        albumLine = TextView(context).apply {
            textSize = ALBUM_SP
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setTextColor(DesktopPalette.SECONDARY)
            contentDescription = "Album"
            visibility = View.GONE
        }
        trackReadout = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = View.GONE
        }
        trackReadout.addView(nowPlayingLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        trackReadout.addView(albumLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // The bar's own one line of readout: what it is hearing, and nothing else. It is the bar's form
        // that needs it - the sheet has the picture and the two lines under it, and the bar has neither.
        barTrackLine = TextView(context).apply {
            textSize = BAR_TRACK_SP
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setTextColor(DesktopPalette.SECONDARY)
            visibility = View.GONE
        }

        // The line about the track after this one, in the block it travels in on its own: it stays at
        // the top of the sheet while the recording's own name goes under the picture.
        upNextLine = TextView(context).apply {
            text = PlaybackWords.upNextNothing
            textSize = READOUT_SP
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setTextColor(DesktopPalette.SECONDARY)
            contentDescription = "Up next"
        }
        upNextReadout = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = View.GONE
        }
        upNextReadout.addView(upNextLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // The numbers' line is the line above the strip, and the strip is the last line of the bar.
        addView(readoutRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(progressRow, LayoutParams(LayoutParams.MATCH_PARENT, dp(MIN_TOUCH_DP)))

        // The bar's parts are put where a form wants them, and the bar as built is the collapsed form
        // putting them there. One place says where every part of a bar goes, in both forms.
        applyNowPlaying()
    }

    /**
     * The bar as a band across a short window - the phone lying sideways, the window sharing a screen
     * with another app, a foldable in the half of itself.
     */
    fun setBand(compact: Boolean) {
        // The strip's box is remembered, because the bar's two forms each lay the strip out again (see
        // [applyNowPlaying]) and a form that laid the strip out at the touch floor would undo what a
        // short window just asked for.
        stripBoxDp = if (compact) STRIP_BAND_DP else MIN_TOUCH_DP
        compactBand = compact
        val box = dp(stripBoxDp)
        val params = progressRow.layoutParams
        if (params.height != box) {
            params.height = box
            progressRow.layoutParams = params
        }
        // The numbers' line is the other thing a short window takes back (see [applyNowPlaying]), and
        // it is asked for here, where the window's shape is known.
        applyNowPlaying()
    }

    /**
     * One of the bar's buttons, at the desktop's box and ink sizes, with the touch target the phone
     * needs.
     * The desktop's box sizes (36 px for prev/next/shuffle, 24 px for the square) are sizes for a
     * window driven by a mouse.
     */
    private fun glyph(
        shape: Glyph,
        tooltip: String,
        box: Int,
        ink: Int,
        radius: Int,
        bottomPadding: Int = 0,
        topOffset: Int = 0,
        outline: Int = 0,
        atRest: Int = DesktopPalette.FOREGROUND,
        action: () -> Unit,
    ): GlyphButton = GlyphButton(context, shape, tooltip, dp(ink), dp(radius), bottomPadding).apply {
        atRestColour = atRest
        setOnClickListener { action() }
        // The outline is the field the button draws, which fills the view's own bounds. `outline` names
        // that box directly when a control wants one closer to its glyph than the 44 dp touch floor;
        // left at 0 it is the larger of the box and the touch floor, as the transport has always been.
        val sizeDp = if (outline > 0) outline else maxOf(box, MIN_TOUCH_DP)
        layoutParams = LayoutParams(dp(sizeDp), dp(sizeDp)).apply { topMargin = topOffset }
    }

    /** The play button's shape and tooltip - the desktop's rule for the same button. */
    fun paintPlay(state: Playback) {
        playButton.glyph = when (state) {
            Playback.PLAYING -> Glyph.PAUSE
            Playback.ENDED -> Glyph.REPLAY
            else -> Glyph.PLAY
        }
        val tooltip =
            if (state == Playback.ENDED) "Replay - play this track again from the beginning" else "Play / Pause"
        playButton.tooltipText = tooltip
        playButton.contentDescription = tooltip
        playButton.invalidate()
    }

    /** Shuffle says "on" the way the desktop does - the accent field, `[active="true"]` - and no caption. */
    fun paintShuffle(on: Boolean) {
        shuffleButton.active = on
    }

    /**
     * The square's three states, straight out of `stylesheet.py`: nothing at off, the accent field with
     * the accent's own foreground at once (`[stop_after_state="once"]`), and `#E31E24` with `white` at
     * always - the red is written in the rule and does not go through the accent's brightness rule.
     */
    fun paintStopAfter(state: StopAfter) {
        val words = PlaybackWords.stopAfterTooltips.getValue(state)
        stopAfterButton.contentDescription = words
        stopAfterButton.tooltipText = words
        val colour: Int = when (state) {
            StopAfter.OFF -> DesktopPalette.accent
            StopAfter.ONCE -> DesktopPalette.accent
            StopAfter.ALWAYS -> DesktopPalette.RED
        }
        stopAfterButton.fieldColour = { colour }
        stopAfterButton.fieldForeground =
            if (state == StopAfter.ALWAYS) Color.WHITE else DesktopPalette.accentForeground
        stopAfterButton.active = state != StopAfter.OFF
        stopAfterButton.invalidate()
    }

    /**
     * The volume, opened.
     * The row carries the number; the dial it names opens when the number is pressed - the desktop's
     * 0-150 axis at the size a thumb works at, in a popup with the percent written beside it.
     */
    fun openVolumeMenu() {
        // The percent reads horizontally, centred under the bar - the desktop writes the number beside
        // its slider; stacked at the phone's bottom edge it reads as a vertical strip, so it is kept on
        // one line.
        val caption = TextView(context).apply {
            text = "$volumePercentValue%"
            textSize = 18f
            maxLines = 1
            gravity = Gravity.CENTER
            contentDescription = "Volume"
        }
        volumePopupCaption = caption
        // A horizontal slider, the way the desktop's volume slider reads: a long groove the thumb drags
        // along, and the number to its right.
        val body = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        (volumeDial.parent as? ViewGroup)?.removeView(volumeDial)
        body.addView(volumeDial, LinearLayout.LayoutParams(dp(220), LinearLayout.LayoutParams.WRAP_CONTENT))
        body.addView(caption, LinearLayout.LayoutParams(
            LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
        ).apply { leftMargin = dp(14) })
        val popup = PopupWindow(
            body,
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
            /* focusable = */ true,
        ).apply {
            elevation = dp(8).toFloat()
            setBackgroundDrawable(android.graphics.drawable.GradientDrawable().apply {
                setColor(DesktopPalette.FRAME)
                cornerRadius = dp(6).toFloat()
            })
            setOnDismissListener { volumePopupCaption = null }
        }
        volumePopup = popup
        // The bar sits at the bottom of the window, so the dial must open upward.
        body.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val popupHeight = body.measuredHeight
        val where = IntArray(2)
        volumePercent.getLocationInWindow(where)
        val numberTop = where[1]
        val numberLeft = where[0]
        val popupWidth = body.measuredWidth
        val windowWidth = volumePercent.rootView.width
        val x = numberLeft.coerceAtMost(windowWidth - popupWidth).coerceAtLeast(0)
        val y = (numberTop - popupHeight - dp(6)).coerceAtLeast(0)
        popup.showAtLocation(volumePercent, Gravity.TOP or Gravity.START, x, y)
    }

    /**
     * The bar in the form it is in: the parts put where that form wants them, at the sizes that form
     * draws them.
     */
    private fun applyNowPlaying() {
        val big = expanded
        // The sheet's control boxes, in the dp this phone's sheet is drawn at. A big phone takes a
        // little off them (see [sheetScale]); every other phone is laid out at the boxes the sheet was
        // built with, at a shrink of 1.
        val shrink = if (big) sheetScale() else 1f
        val playDp = (NOW_PLAYING_PLAY_DP * shrink).roundToInt()
        val prevDp = (NOW_PLAYING_PREV_DP * shrink).roundToInt()
        val transportInk = NOW_PLAYING_TRANSPORT_FRACTION * shrink

        // The invisible open is stretched to the band this form gives the row of controls: the row's
        // own box - the play button's - taken [ROW_OVERHANG_DP] shorter, which is how tall the band
        // comes to.
        val air = openSheetButton.layoutParams as FrameLayout.LayoutParams
        val bandHeight = dp(if (big) playDp else BAR_PLAY_DP) - dp(ROW_OVERHANG_DP)
        if (air.height != bandHeight) {
            air.height = bandHeight
            openSheetButton.layoutParams = air
        }

        // The row of controls, in the order this form reads them, left to right.
        controlRow.removeAllViews()
        if (big) {
            ink(prevButton, transportInk)
            ink(playButton, transportInk)
            ink(nextButton, transportInk)
            // Two equal spacers around a symmetric transport: the play button lands dead-centre on a
            // sheet of any width, which is what the fixed 44 dp block on the row's right does for the
            // bar.
            controlRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            controlRow.addView(prevButton, rowSlot(prevDp, 2))
            controlRow.addView(playButton, rowSlot(playDp, 2))
            controlRow.addView(nextButton, rowSlot(prevDp, 2))
            controlRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        } else {
            for (button in listOf(prevButton, playButton, nextButton, shuffleButton, stopAfterButton)) {
                ink(button, 1f)
            }
            // The three widgets the sheet form moved onto [extrasRow] come back here. `controlRow` was
            // emptied above, and that is the row's own contents: it says nothing about the row these
            // three are standing in when the sheet form is the form they came out of.
            detach(volumePercent)
            controlRow.addView(volumePercent, LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, dp(MIN_TOUCH_DP),
            ))
            controlRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            detach(shuffleButton)
            controlRow.addView(shuffleButton, rowSlot(BAR_SHUFFLE_DP))
            controlRow.addView(prevButton, rowSlot(BAR_PREV_DP, 2))
            controlRow.addView(playButton, rowSlot(BAR_PLAY_DP, 2))
            controlRow.addView(nextButton, rowSlot(BAR_PREV_DP, 2))
            detach(stopAfterButton)
            controlRow.addView(stopAfterButton, rowSlot(BAR_STOP_DP, 2))
            controlRow.addView(View(context), LinearLayout.LayoutParams(dp(44), 1))
            controlRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        }

        // The bar's own column. The dial leaves the bar in the collapsed form: the popup owns it there,
        // and a dial left in the row that carries the number opening the popup is the dial the row
        // never had room for.
        removeAllViews()
        detach(volumeDial)
        // Both of the sheet's readouts are away with the picture in the bar: the sheet is the form a
        // person reads a recording's name and its album from, and the bar answers that question with one
        // line of its own (see [barTrackLine]).
        // The track after this one leads the sheet from the top. The recording's own name - and the
        // album it came off - ride under the picture it is wearing, which is where a person looking at
        // what they are hearing looks; the picture is the column's weighted member, so the two lines
        // under it are paid for out of the picture's own height, and its middle comes up as they go in.
        upNextReadout.visibility = if (big) View.VISIBLE else View.GONE
        addView(upNextReadout, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        coverPane.visibility = if (big) View.VISIBLE else View.GONE
        addView(coverPane, LayoutParams(LayoutParams.MATCH_PARENT, 0, if (big) 1f else 0f))
        trackReadout.visibility = if (big) View.VISIBLE else View.GONE
        addView(trackReadout, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = if (big) dp(NOW_PLAYING_TITLE_GAP_DP) else 0
        })
        // The bar's own line goes over the controls it belongs to, and is away on the sheet - which is
        // where the picture and the two lines under it already say the same thing better (see
        // [layBarTrack]).
        layBarTrack()
        addView(barTrackLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(controlsAndReadout, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        // The extras row rides directly under the first row of controls, the numbers' line is under
        // that, and the strip is under the numbers.
        if (big) addView(extrasRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        // The numbers, in the one line they can be paid for. A window that stands up has room for a
        // line of their own, and the numbers take it, above the groove they name.
        if (big || !compactBand) {
            // The air the enlarged row needs before the numbers and their strip begin goes above the
            // numbers, so the line stays glued to the groove it names in both forms.
            addView(readoutRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = if (big) dp((NOW_PLAYING_READOUT_SHIFT_DP * shrink).roundToInt()) else 0
            })
        } else {
            controlRow.addView(readoutRow, LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
            ).apply { leftMargin = dp(8) })
        }
        addView(progressRow, LayoutParams(LayoutParams.MATCH_PARENT, dp(stripBoxDp)))
        if (big) {
            // The volume - the number, and the dial beside it - and then the queue's two modes, at the
            // right end of the line.
            ink(shuffleButton, NOW_PLAYING_MODE_FRACTION)
            ink(stopAfterButton, NOW_PLAYING_MODE_FRACTION)
            extrasRow.removeAllViews()
            volumePercent.textSize = 20f
            extrasRow.addView(volumePercent, LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, dp(NOW_PLAYING_VOLUME_DP),
            ))
            // The dial takes every pixel of width the number and the modes leave it, and none of this
            // row's own weight.
            volumeDial.grooveHeightPx = dp(NOW_PLAYING_VOLUME_GROOVE_DP)
            volumeDial.handlePx = dp(NOW_PLAYING_VOLUME_HANDLE_DP)
            extrasRow.addView(volumeDial, LinearLayout.LayoutParams(0, dp(NOW_PLAYING_VOLUME_DP), 1f)
                .apply { leftMargin = dp(12); rightMargin = dp(16) })
            extrasRow.addView(shuffleButton, rowSlot(NOW_PLAYING_SHUFFLE_DP, 16))
            extrasRow.addView(stopAfterButton, rowSlot(NOW_PLAYING_STOP_DP, 12))
            extrasRow.visibility = View.VISIBLE
            volumeDial.invalidate()
        } else {
            extrasRow.removeAllViews()
            extrasRow.visibility = View.GONE
            volumePercent.textSize = 18f
            // The dial is drawn at the size the bar's popup has, the size its groove and handle were built with.
            volumeDial.grooveHeightPx = dp(VOLUME_GROOVE_DP)
            volumeDial.handlePx = dp(VOLUME_HANDLE_DP)
        }
        // The duration numbers grow with the rest of the sheet, and ride the strip's own row.
        timeLabel.textSize = if (big) 14f else 11f
        requestLayout()
        invalidate()
    }

    /** Whether the window this bar is standing in belongs to one of the big phones. */
    private fun bigScreen(): Boolean = resources.configuration.let {
        it.smallestScreenWidthDp >= BIG_PHONE_SMALL_WIDTH_DP &&
            maxOf(it.screenWidthDp, it.screenHeightDp) >= BIG_PHONE_HEIGHT_DP
    }

    /**
     * The sheet's boxes on this phone, as a fraction of the boxes the sheet was built with.
     * One phone's answer, and the collapsed bar never asks: what the person called too big is the
     * transport of the now-playing sheet, and the bar under the list of files was never part of the
     * complaint.
     */
    private fun sheetScale(): Float = if (bigScreen()) BIG_PHONE_SHEET_SCALE else 1f

    /**
     * A widget taken off the row it is standing in, for the form that wants it in a different row.
     * The bar's two forms are assembled from the same widgets, and the widgets move between the bar's
     * row and the sheet's line.
     */
    private fun detach(widget: View) {
        (widget.parent as? ViewGroup)?.removeView(widget)
    }

    /** A control's ink, drawn at a fraction of the size the control was built with. */
    private fun ink(button: GlyphButton, fraction: Float) {
        button.fraction = fraction
    }

    /** A control's place in a row: the box the form gives it, and the spread the transport is set at. */
    private fun rowSlot(boxDp: Int, startDp: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(dp(boxDp), dp(boxDp)).apply { marginStart = dp(startDp) }

    /** The phone's dial, written on the desktop's percent axis. */
    fun showVolume(level: Int, maxLevel: Int) {
        val percent = if (maxLevel <= 0) 0 else (level * 100 + maxLevel / 2) / maxLevel
        volumePercentValue = percent
        volumeDial.value = percent
        paintPercent(percent)
        volumePercent.contentDescription =
            if (percent == 0) "Volume 0% - muted - press to set the volume" else "Volume $percent% - press to set the volume"
    }

    /** Where the file is, and how long it is. */
    fun showProgress(positionMs: Long, durationMs: Long) {
        this.durationMs = durationMs
        position = positionMs
        progress.value = if (durationMs <= 0L) 0 else ((positionMs * 10000L) / durationMs).toInt()
        timeLabel.text = Playbar.wordsOf(positionMs, durationMs)
    }

    /** The recording the sheet names under its picture. */
    fun showNowPlaying(words: String) {
        nowPlayingLine.text = words
        nowPlayingLine.contentDescription = words
    }

    /**
     * The album the recording came off, written under its name.
     * Nothing to say is nothing to show: a file whose tags name no album leaves the line off the sheet
     * entirely, and the picture keeps the room it would have taken.
     */
    fun showAlbum(words: String) {
        albumLine.text = words
        albumLine.contentDescription = if (words.isEmpty()) "No album tag for this track" else words
        albumLine.visibility = if (words.isEmpty()) View.GONE else View.VISIBLE
    }

    /**
     * The recording the bar says it is hearing: the artist and the title, in the words the rows of the
     * list themselves use (see [FileTags.label]), and nothing else.
     * Nothing to say is nothing to show, the way a file whose tags name no album leaves its line off the
     * sheet (see [showAlbum]) - the line does not take a row off the strip to write nothing in it.
     */
    fun showBarTrack(words: String) {
        barTrackWords = words
        barTrackLine.text = words
        barTrackLine.contentDescription = if (words.isEmpty()) "Nothing playing" else words
        layBarTrack()
    }

    /**
     * Where the bar's own line belongs: on the bar, over its controls, and only with a name on it.
     * A window the phone has made short - the phone lying sideways, a foldable in the half of itself -
     * does not get it either: that window already gives the duration numbers' line back to the list of
     * files (see [applyNowPlaying]), and a line of the bar's is a row of the list off the same budget.
     */
    private fun layBarTrack() {
        barTrackLine.visibility = if (expanded || compactBand || barTrackWords.isEmpty()) {
            View.GONE
        } else {
            View.VISIBLE
        }
    }

    /**
     * The track the sheet says comes after this one, or the reason there is no such thing to say while
     * shuffle is on (see [PlaybackWords.upNextShuffle]).
     */
    fun showUpNext(words: String) {
        upNextLine.text = words
        upNextLine.contentDescription = words
    }

    /**
     * The picture of what is playing.
     * Null is no picture, and the pane says so in words.
     */
    fun showCover(bytes: ByteArray?) {
        val picture = if (bytes == null || bytes.isEmpty()) null
        else runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
        albumCover.setImageBitmap(picture)
        coverMissing.visibility = if (picture == null) View.VISIBLE else View.GONE
    }

    /**
     * The sheet's swipe down, taken off the controls under it.
     * Only the sheet takes a gesture at all.
     */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swipeGate.onDown(event.x, event.y)
                swiping = false
            }
            MotionEvent.ACTION_MOVE -> {
                val way = swipeWanted()
                if (!swiping && way != null && swipeGate.crossed(event.x, event.y, way)) {
                    swiping = true
                    handTheGestureToOurselves(event)
                }
            }
        }
        if (swiping) return onTouchEvent(event)
        return super.dispatchTouchEvent(event)
    }

    /**
     * The direction a swipe on this bar has somewhere to go, and null for a bar that has nothing to
     * give: the bar standing on the sheet has the player page below it, and the bar riding at the bottom
     * of the player page is opened by a press and so takes no gesture at all.
     */
    private fun swipeWanted(): Swipe? = if (expanded) Swipe.DOWN else null

    /**
     * Tell the control under the finger that the gesture is the bar's now, the way a parent that
     * intercepts tells it - with a cancel.
     * A swipe that began on the play button is a swipe and not a press on the play button, and a swipe
     * that began on a slider is a swipe and not a volume.
     */
    private fun handTheGestureToOurselves(event: MotionEvent) {
        val cancel = MotionEvent.obtain(
            event.downTime, event.eventTime, MotionEvent.ACTION_CANCEL, event.x, event.y, event.metaState,
        )
        handingTheGesture = true
        try {
            super.dispatchTouchEvent(cancel)
        } finally {
            handingTheGesture = false
        }
        cancel.recycle()
    }

    /**
     * The sheet takes a press in its own air, because a press nobody takes is a gesture the phone sends
     * to nobody - and a gesture the sheet never sees is a swipe it can never answer.
     */
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!swiping) {
            if (expanded && event.actionMasked == MotionEvent.ACTION_DOWN) return true
            return super.onTouchEvent(event)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_UP -> {
                val way = swipeGate.onUp(event.x, event.y)
                swiping = false
                when (way) {
                    Swipe.UP -> if (!expanded) onExpand?.invoke(true)
                    Swipe.DOWN -> if (expanded) onExpand?.invoke(false)
                    Swipe.NONE -> {}
                }
            }
            MotionEvent.ACTION_CANCEL -> if (!handingTheGesture) swiping = false
        }
        return true
    }

    /** Take an accent a host named, and paint the bar with it. */
    fun setAccent(hex: String) = DesktopPalette.setAccent(hex)

    /** The bar's own running facts: how long the file is, where it is, and what the dial is at. */
    var durationMs: Long = 0L
        private set
    var position: Long = 0L
        private set
    var volumePercentValue: Int = 100
        private set

    /**
     * The percent, written the way `layout.py` writes it - plain `fg` at and under 100, `#FF8C00` bold
     * above 100, `#E31E24` bold above 115.
     * The two inline styles in that file are `color:` and `font-weight:`.
     */
    private fun paintPercent(percent: Int) {
        volumePercent.text = "$percent%"
        volumePopupCaption?.text = "$percent%"
        volumePercent.setTextColor(DesktopPalette.volumeWordsColour(percent))
        volumePercent.typeface =
            if (percent > 100) Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else Typeface.DEFAULT
    }

    private fun paintScrub(tenThousandths: Int) {
        if (durationMs <= 0L) return
        showProgress((tenThousandths.toLong() * durationMs) / 10000L, durationMs)
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics
    ).toInt()

    companion object {

        /**
         * The minimum touch target a phone needs. 44 dp on each axis is the phone's own accessibility
         * floor for a control a thumb presses; the desktop's mouse-driven sizes (24 px, 36 px) are
         * smaller, and a phone that ships them has controls a thumb cannot land on reliably.
         */
        const val MIN_TOUCH_DP = 44

        /**
         * The box the progress strip sits in on a window that is short - the phone lying sideways, a
         * window sharing its screen.
         * The strip's ink is a 4 dp groove with a 16 dp handle, so 24 dp is the box it draws in, and a
         * press on a strip that runs the width of a sideways window is taken along its length. See
         * [setBand].
         */
        const val STRIP_BAND_DP = 24

        /**
         * The bar's own boxes: the transport a thumb works on, the play button 20% larger than the
         * transport beside it, and the queue's two modes at the desktop's sizes on the phone's touch
         * floor.
         * Named, so the form the bar returns to is the form it was built in and not a form that reads
         * close to it.
         */
        const val BAR_PLAY_DP = 52
        const val BAR_PREV_DP = 45
        const val BAR_SHUFFLE_DP = MIN_TOUCH_DP
        const val BAR_STOP_DP = MIN_TOUCH_DP

        /** How far the row of controls hangs past the bottom of the band it rides in. */
        const val ROW_OVERHANG_DP = 4

        /**
         * The now-playing sheet's control boxes: the transport twice the bar's, and the queue's two
         * modes held at the phone's touch floor.
         * The sheet is the bar's controls enlarged for the arm's length a phone on a mount is worked
         * at, and the transport's boxes are doubled along with its ink.
         */
        const val NOW_PLAYING_PLAY_DP = 104
        const val NOW_PLAYING_PREV_DP = 90

        /**
         * The phone that counts as big: [BIG_PHONE_SMALL_WIDTH_DP] dp across its narrower edge and
         * [BIG_PHONE_HEIGHT_DP] dp up its taller one.
         * The pair is the six-and-a-half-inch-and-up flagships: a Pixel 6a's 411 x 914 dp is the phone
         * these boxes were chosen on, and a 6.9-inch Ultra is 438 x 950 dp of the same dp.
         */
        const val BIG_PHONE_SMALL_WIDTH_DP = 420
        const val BIG_PHONE_HEIGHT_DP = 900

        /**
         * The now-playing sheet's boxes on such a phone, as a fraction of the boxes every other phone
         * gets.
         */
        const val BIG_PHONE_SHEET_SCALE = 0.85f

        /**
         * The two modes' boxes: the phone's 44 dp touch floor, in the sheet as in the bar, with the
         * sheet's larger glyph drawn inside it.
         */
        const val NOW_PLAYING_SHUFFLE_DP = MIN_TOUCH_DP
        const val NOW_PLAYING_STOP_DP = MIN_TOUCH_DP

        /**
         * The height the volume's number and dial are laid out at in the sheet - the 44 dp touch floor,
         * and not taller.
         */
        const val NOW_PLAYING_VOLUME_DP = MIN_TOUCH_DP

        /** The volume dial's own ink, in the two sizes it is drawn at. */
        const val NOW_PLAYING_VOLUME_GROOVE_DP = 8

        /**
         * The blob on the sheet's volume bar: half the 34 dp it was, and nothing else about the bar
         * changed.
         */
        const val NOW_PLAYING_VOLUME_HANDLE_DP = 17
        const val VOLUME_GROOVE_DP = 6
        const val VOLUME_HANDLE_DP = 28

        /**
         * The size the sheet's readout lines are written at - the size the player page writes its
         * status line and its player line, so the app has one size for a readout and not one per page
         * (see [upNextReadout] and [trackReadout]).
         */
        const val READOUT_SP = 14f

        /** The album under the recording's name: a step under the readout it answers to. */
        const val ALBUM_SP = 12f

        /**
         * The size the collapsed bar writes the recording it is hearing at.
         * A step under the sheet's readout ([READOUT_SP]): this line has to pay for itself out of the
         * height the controls and the strip were using, and it is a line of one sentence and not two.
         */
        const val BAR_TRACK_SP = 13f

        /**
         * The air between the picture and the recording's name under it.
         * The picture is the sheet's weighted member and the name is the line that pays for itself out
         * of its height, so without a gap of its own the name is written against the bottom edge of
         * the artwork.
         */
        const val NOW_PLAYING_TITLE_GAP_DP = 10

        /** The sheet draws the transport's ink twice as large as the bar's, and the modes' half again. */
        const val NOW_PLAYING_TRANSPORT_FRACTION = 2f
        const val NOW_PLAYING_MODE_FRACTION = 1.5f

        /**
         * How far the numbers' line - and the strip under it - sits below the controls in the sheet.
         * The enlarged row needs air beneath it before the seeking half of the sheet begins: 15 dp is
         * the amount that keeps a thumb reaching for a 104 dp play button off the strip a seek works
         * on.
         */
        const val NOW_PLAYING_READOUT_SHIFT_DP = 15

        /**
         * `0:00 / 0:00` in the desktop's own time shape - `M:SS` under an hour, `H:MM:SS` at an hour or
         * more, which is `_format_audio_duration` in `yt_msd/util/timefmt.py`.
         */
        fun wordsOf(positionMs: Long, durationMs: Long): String = "${clock(positionMs)} / ${clock(durationMs)}"

        private fun clock(ms: Long): String {
            val seconds = (ms / 1000L).coerceAtLeast(0L)
            val hours = seconds / 3600L
            val minutes = (seconds % 3600L) / 60L
            val rest = seconds % 60L
            return if (hours > 0L) "$hours:${"%02d".format(minutes)}:${"%02d".format(rest)}"
            else "$minutes:${"%02d".format(rest)}"
        }
    }
}
