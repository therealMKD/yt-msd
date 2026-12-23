// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The phone's play bar: the desktop's bar, in the desktop's order, with the desktop's shapes, on the desktop's
// colours, and always on screen.
//
// The desktop's bar is built in `yt_msd/ui/layout.py` under `# Bottom Player`, in one row and one strip:
//
//     Volume | 0-150 dial (100 px) | 100% box (50 px) | … | Prev 36 | Play 44 | Next 36 | Shuffle 36 | ■ 24 | …
//     0:00 / 0:00
//     progress - ClickableSlider, 20 px, range 0-10000, click to seek
//
// What the phone changes is only what a phone has to change: the glyphs are drawn (see [Glyph]) because Segoe
// MDL2 Assets is a Windows font; the volume is the phone's own dial read out on the desktop's percent axis
// because a phone's stream tops out at its own maximum; and the bar sits at the bottom of the window's own
// column, where the phone's thumb is, instead of under a video pane the phone has no use for.
//
// Three more things move at the request of the person using it. The play, prev and next buttons are drawn a
// quarter larger than the desktop's mouse-driven boxes - the play button 20% larger than prev and next.
// Shuffle sits to the left of the transport and "stop after current" to its right: the queue's two states
// flank the three transport buttons, read left to right in one row. The volume is the number on the row:
// a press on it opens the dial in a dropdown popup anchored to the number, because a 411 dp panel has no
// room for the desktop's 100 px dial beside a whole transport. The time keeps the desktop's own line: the
// numbers stand above the strip they name - on a line of their own when the window has one to give, and at
// the right end of the row of controls, which is where the desktop's `addStretch(1)` puts them, when the
// window is short and every line the bar takes is a row off the list of files above it.
//
// The bar is opened into the now-playing sheet by a press on its own blank air: the invisible
// [openSheetButton] lies under the row of controls, in the band's space that belongs to no button. A swipe up
// used to be the way it opened, and a swipe up on the bar is a gesture the bar cannot have: the strip's drag
// down the file and the dial's drag along its groove both live under a thumb there, and a bar that takes the
// gesture before it knows what it is answers them with nothing. The sheet a person is looking at still takes a
// swipe down to put itself away - nothing under that gesture but the sheet - along with the phone's back press.
//
// The accent of everything on the bar is the phone's own system accent - see [DesktopPalette.useSystemAccent].
//
// And it is always visible. `PlayerView` is out of this app: its controller is a bar that hides itself, and
// its surface is a black box that draws a progress line for a file with no picture in it.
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

    /** The strip's own row: the groove, and nothing else - the numbers that name it stand on the row above it
     *  (see [readoutRow]), as they do on the desktop. */
    val progressRow: LinearLayout

    /** The duration numbers' own row: the line above the strip they name, as the desktop puts them above its
     *  progress slider. A short window cannot pay a line of the list of files for them, and takes the row back
     *  into the right end of the row of controls, which is the line the desktop's own `time_label` stands on
     *  (see [applyNowPlaying] and [setBand]). */
    val readoutRow: LinearLayout

    /** The row of controls, exposed for the checks that read the order the controls are in - the row now
     *  sits inside the frame the transport and the strip share, so it is not a direct child of the bar. */
    val controlRow: LinearLayout

    /** The popup a press on the volume number opens: the dial, at the size a thumb works at. */
    var volumePopup: PopupWindow? = null
        private set

    /** The band the row of controls rides in, with the invisible open lying under it. Named, because the bar's
     *  two forms move it (see [applyNowPlaying]). */
    val controlsAndReadout: FrameLayout

    /** The invisible press in the band's blank air, above the duration numbers: the way the bar is opened into
     *  the now-playing sheet. It is the band's bottom layer, so a button still answers a press on itself and
     *  only the air that belongs to none of them opens the sheet. */
    val openSheetButton: View

    /** The picture of what is playing, and the note the bar draws in its place when there is none. The pane is
     *  the weighted member of the bar's column in the now-playing form, and out of the way in the bar as built. */
    val coverPane: FrameLayout
    val albumCover: ImageView
    val coverMissing: TextView

    /** The line the queue's two states and the volume ride in the now-playing form - the row the bar under the
     *  list of files has no room for. */
    val extrasRow: LinearLayout

    /**
     * The sheet's two readout lines, at the very top of the window and above the picture: the recording that
     * is playing, and the one after it. They are the size the player page writes its own two status lines,
     * because this app has one size for a readout and not one per page.
     *
     * They are the sheet's and the sheet's only. The bar under the list of files stands above the very rows
     * that name every file, and a bar that repeated the row's words over the top of the page would be two
     * lines about one file and a shorter list of files to choose from. The pair travels in one block so the
     * bar's two forms can put them away together (see [applyNowPlaying]).
     */
    val readoutHeader: LinearLayout
    val nowPlayingLine: TextView
    val upNextLine: TextView

    /** The height the progress strip's box is, in dp: the touch floor standing up, the strip's own ink lying
     *  down. See [setBand]. */
    private var stripBoxDp = MIN_TOUCH_DP

    /** Whether the window the bar is standing in is short. A short window is the one that cannot pay for a line
     *  of its own under the controls, so it is the window that decides where the duration numbers live (see
     *  [applyNowPlaying]). Set by [setBand]. */
    private var compactBand = false

    /**
     * Which form the bar is in: the bar under the list of files, or the bar filling a window as the now-playing
     * sheet.
     *
     * One bar and two forms, and not two bars, because everything that drives a bar is wired once - the play
     * press, the volume, the ticker that paints the strip, the square's three states - and a second bar is a
     * second set of those wires, a second volume control, and a widget the window's checks would have to say
     * `single()` about and could not. So the bar is built once, and moved.
     *
     * The window owns this. The bar asks for a form through [onExpand] - a press on its blank air asks for the
     * sheet, and the sheet's swipe down asks for the bar back - and the window puts the bar where that form is and
     * sets this; the bar lays itself out in answer.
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
     * Whether the bar is the one asking for a cancel right now, in [handTheGestureToOurselves]. The cancel a
     * bar sends is answered by the bar itself when it holds the press - the phone hands a `ViewGroup` its own
     * cancel back through `onTouchEvent` - and only a cancel from the phone is the person putting a swipe down.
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
        // The bar carries the row, the time, and the strip. The lifted transport this bar used to have - the
        // play button pulled 6 dp up off the strip - is gone, so the row sits on the same padding as the rest
        // of the bar's edges.

        setPadding(edge, edge, edge, dp(4))
        // `QFrame {{ background-color: frame_bg; border-radius: 6px; }}` - the pane is a rounded rect, which
        // is the one shape a flat `setBackgroundColor` cannot make.
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(DesktopPalette.FRAME)
            cornerRadius = dp(6).toFloat()
        }

        // The row: the volume number at the desktop's end of it, the queue's two states flanking the three
        // transport buttons in the desktop's order, and a spacer that keeps the time out of the row.
        controlRow = LinearLayout(context)
        val row = controlRow.apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // The desktop writes the word `Volume` beside the dial because its window is a metre wide. A phone's
        // panel is 411 dp and the same row has five controls and a time in it, so the word is dropped, the
        // number is what the row carries, and the dial lives in the popup a press on the number opens -
        // [openVolumeMenu]. The number is a 44 dp square: the thumb has to land on it, since it is the only
        // way the volume is reached from this row.

        // The desktop's dial is 0-150 because libVLC will take a stream past its own maximum. A phone's media
        // stream has a maximum, and the phone's thirty percent of gain lives above it (see BoostedAudio), so
        // the dial here is the desktop's axis and the phone's level is what is written on it. In the popup it
        // is the size a thumb works at - a 6 dp groove and a 28 dp handle - and not the desktop's 4 px groove
        // and 16 px handle, which are sizes for a mouse.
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

        // `QLineEdit#volPct` - `background: transparent; border: none; padding: 0px`, centred, and coloured
        // by the same thresholds the dial is. A `TextView` is that, exactly; on the phone it carries the
        // number closed and opens the dial on a press, which is the whole of the desktop's dial in the space
        // a phone's row has.
        volumePercent = TextView(context).apply {
            text = "100%"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(DesktopPalette.FOREGROUND)
            contentDescription = "Volume 100% - press to set the volume"
            isClickable = true
            setOnClickListener { openVolumeMenu() }
        }
        // The box hugs the number - `WRAP_CONTENT`, so it is just wider than the characters it carries -
        // and keeps the 44 dp height, which is the touch floor a thumb needs to land on. The desktop's
        // `QLineEdit#volPct` is a 50 px box because its window is a metre wide; on a phone the number is
        // the press that opens the dial, and a box wider than the digits is a press that reaches past it.
        row.addView(volumePercent, LayoutParams(LayoutParams.WRAP_CONTENT, dp(MIN_TOUCH_DP)))

        row.addView(View(context), LayoutParams(0, 1, 1f))

        // The transport a thumb works on: a quarter larger than the desktop's mouse-driven boxes - 45 and 55
        // against 36 and 44. It sits low in the row - the lifted transport this bar used to have, which pulled
        // the play button 6 dp up off the strip under it, is gone: the play button is centred on the row and
        // reads level with the progress strip, which is where the eye puts it.
        prevButton = glyph(Glyph.PREVIOUS, "Previous track", 45, 25, 7) { onPrevious?.invoke() }
        // The play button's field is drawn close around the play glyph - an outline nearer the icon's own
        // size than the wide 66 dp box - so the field's bottom sits close under the glyph and the button
        // reads lower in the row.
        playButton = glyph(Glyph.PLAY, "Play / Pause", 66, 44, 12, outline = 52) { onPlayPause?.invoke() }
        nextButton = glyph(Glyph.NEXT, "Next track", 45, 25, 7) { onNext?.invoke() }
        shuffleButton = glyph(Glyph.SHUFFLE, "Shuffle Playback (Toggle)", 36, 20, 6) { onShuffle?.invoke() }
        // The square is the desktop's 24 px control, 20 px of ink. The field is taken 4 dp smaller than the
        // 44 dp touch box it sat in, and the glyph is centred in that box with no bottom offset, so the
        // square reads in the middle of its outline and not parked at the bottom.
        stopAfterButton = glyph(
            Glyph.SQUARE,
            PlaybackWords.stopAfterTooltips.getValue(StopAfter.OFF),
            24, 20, 6,
            outline = 40,
            // `#stopAfterBtn {{ color: {secondary_fg}; }}` - the square rests grey, not white, because it is a
            // mode and not a command.
            atRest = DesktopPalette.SECONDARY,
        ) {
            onStopAfter?.invoke()
        }
        // Shuffle sits to the left of the transport, stop-after to the right: the row is read left to
        // right as the queue's two states flanking the three transport buttons. The play button is 20%
        // larger than its neighbours, and carries the desktop's three shapes: play, pause, and the
        // circular replay arrow (U+E72C) when the file ran to its end.
        // The transport is spread 2 dp wider between each button - play to next, next to stop-after, and
        // so on - while keeping the play button centred: every button right of the volume/shuffle pair
        // gains the same 2 dp on its left edge, so the left and right of the play button grow equally and
        // the fixed 44 dp block on the right keeps it dead-centre.
        for (button in listOf(prevButton, playButton, nextButton, stopAfterButton)) {
            (button.layoutParams as LinearLayout.LayoutParams).marginStart = dp(2)
        }
        row.addView(shuffleButton)
        row.addView(prevButton)
        row.addView(playButton)
        row.addView(nextButton)
        row.addView(stopAfterButton)

        // The play button is centred on the bar. Two weighted spacers of their own would centre the whole
        // row, and the row is not symmetric: the volume number and the shuffle sit left of the transport
        // and only stop-after sits right of it, so a play button between two equal spacers lands 22 dp left
        // of the bar's middle. A fixed 44 dp block on the right - the width the volume number and shuffle
        // carry on the left - makes the two spacers equal in effect, and the play button lands dead-centre
        // on any bar width.
        row.addView(View(context), LayoutParams(dp(44), 1))
        row.addView(View(context), LayoutParams(0, 1, 1f))

        // The strip: the desktop's `ClickableSlider`, 20 px, 0-10000, press anywhere to seek. A press paints
        // the bar where the finger is at once; the file is seeked where the finger let go.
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

        // The row of controls is one band, the numbers another line, and the strip is under them. The desktop
        // puts its `0:00 / 0:00` at the right end of the controls' row and its slider under that row; the phone
        // keeps that order and gives the numbers a line of their own, because a phone's row is 411 dp wide and
        // already carries five controls and a volume in it. The strip has the width to itself, so a thumb aiming
        // at a place in the file never lands on the numbers, and the numbers never ride over the groove.

        // The band the row of controls rides in, and the invisible press that lies under it. The press is
        // added first, so the row is the band's top layer: a press on a button is taken by the button, and a
        // press in the air beside one - the air that belongs to no control and has nothing else to answer it -
        // comes through to the press and asks the window for the sheet. It is asked for only while the bar is
        // the bar: the sheet does not open a second sheet.
        controlsAndReadout = FrameLayout(context)
        openSheetButton = View(context).apply {
            contentDescription = "Now playing - press to open"
            isClickable = true
            setOnClickListener { if (!expanded) onExpand?.invoke(true) }
        }
        // The press is as tall as the band it lies in - which is a number the bar has to give it. A child that
        // asks to match its parent's height is measured against the room the parent's own parent offered, so a
        // `MATCH_PARENT` here measured the invisible press against the whole player page and made a play bar as
        // tall as the window. The band's height is the row of controls taken 4 dp shorter (see
        // [ROW_OVERHANG_DP]), so the press is named at that height and the two cannot drift apart.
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
        // The numbers' own line, above the strip: `layout.py` gives the controls' row its `addStretch(1)` and
        // then its `time_label`, and the progress slider is the member of the column under that row. So the
        // numbers keep the desktop's right end and the desktop's place - the line above the groove they name,
        // and not the line beside it or the line under it.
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

        // The cover pane: the picture of what is playing, taking whatever room the window gives it, with the
        // note drawn behind it. Behind the image and not swapped for it, so a track with no cover is a pane
        // showing the note: the bar does not switch two widgets to say it has no picture, and a cover that
        // arrives after the track started paints over the note with nothing else moving.
        coverPane = FrameLayout(context)
        coverMissing = TextView(context).apply {
            text = "No album cover"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(DesktopPalette.SECONDARY)
            contentDescription = "No album cover for this track"
        }
        // The picture is a square, and it is shown whole. The pane it rides in takes whatever room the sheet has
        // left, which standing up is a tall rectangle; a square cover scaled to cover that rectangle is a cover
        // with its sides cut off and blown up to the height of the window. So the view is a [SquareImageView] -
        // the largest square the pane can pay for - and it draws the artwork with FIT_CENTER, which is the same
        // thing for a square picture in a square view and the whole picture for anything else.
        albumCover = SquareImageView(context).apply {
            contentDescription = "Album cover"
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        coverPane.addView(
            coverMissing,
            FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        // The square sits in the middle of the pane it was given: the pane is the sheet's leftover, and the
        // picture is the largest square in it, so the air left over belongs equally to every side. The
        // parameters are the pane's own - a `LinearLayout.LayoutParams` handed to a `FrameLayout` is quietly
        // thrown away for its default, which is how this pane's note came to be laid at its top-left instead
        // of across the whole of it.
        coverPane.addView(
            albumCover,
            FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )

        // The line the queue's two states and the volume ride in the now-playing form. The bar's row carries
        // five controls, a number and two spacers on a panel 411 dp wide; the sheet has the width the desktop's
        // own line wants - the modes, the number, and the dial beside them, which the row has no room for and
        // sends to a popup.
        extrasRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }

        // The sheet's two readout lines, and the block they travel in. Written at the size the player page
        // writes its two status lines, centred, and cut off at the end of a line rather than wrapped: these
        // are a line apiece in a sheet whose height the picture wants, and a recording's name that runs long
        // is a recording still named by the half of it that shows.
        nowPlayingLine = TextView(context).apply {
            text = PlaybackWords.nowPlayingNothing
            textSize = READOUT_SP
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setTextColor(DesktopPalette.FOREGROUND)
            contentDescription = "Now playing"
        }
        upNextLine = TextView(context).apply {
            text = PlaybackWords.upNextNothing
            textSize = READOUT_SP
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setTextColor(DesktopPalette.SECONDARY)
            contentDescription = "Up next"
        }
        readoutHeader = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = View.GONE
        }
        readoutHeader.addView(nowPlayingLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        readoutHeader.addView(upNextLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // The numbers' line is the line above the strip, and the strip is the last line of the bar.
        addView(readoutRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(progressRow, LayoutParams(LayoutParams.MATCH_PARENT, dp(MIN_TOUCH_DP)))

        // The bar's parts are put where a form wants them, and the bar as built is the collapsed form putting
        // them there. One place says where every part of a bar goes, in both forms.
        applyNowPlaying()
    }

    /**
     * The bar as a band across a short window - the phone lying sideways, the window sharing a screen with
     * another app, a foldable in the half of itself.
     *
     * The strip's press is taken along its length, and in a window that is sideways the length is the wide
     * axis: the box it sits in comes down from the 44 dp touch floor of a window standing up to the 24 dp its
     * groove and its handle are drawn in. The row of controls keeps its 44 dp floor - a thumb lands on a
     * button from any direction, and a button under 44 dp is a button a palm presses by accident - and the
     * bar's edges keep their padding, so the empty air above and below the strip is what a short window takes
     * back first.
     *
     * The duration numbers give up their own line to the same budget. A short window's bar is the height the
     * list of files standing above it does not get, and a line of numbers is a row of files; the numbers go
     * back onto the right end of the row of controls, which is the line the desktop itself writes them on.
     *
     * This is the half of the landscape layout the bar has a say in. The rest is the page's weights: the bar
     * is `WRAP_CONTENT` and the list above it is the weighted child, so the height this takes off is a height
     * the list of files gets.
     */
    fun setBand(compact: Boolean) {
        // The strip's box is remembered, because the bar's two forms each lay the strip out again (see
        // [applyNowPlaying]) and a form that laid the strip out at the touch floor would undo what a short
        // window just asked for. The box is the row's, not the groove's: the strip is the one line a short
        // window can take back to its ink, without touching the controls a thumb aims at.
        stripBoxDp = if (compact) STRIP_BAND_DP else MIN_TOUCH_DP
        compactBand = compact
        val box = dp(stripBoxDp)
        val params = progressRow.layoutParams
        if (params.height != box) {
            params.height = box
            progressRow.layoutParams = params
        }
        // The numbers' line is the other thing a short window takes back (see [applyNowPlaying]), and it is
        // asked for here, where the window's shape is known.
        applyNowPlaying()
    }

    /**
     * One of the bar's buttons, at the desktop's box and ink sizes, with the touch target the phone needs.
     *
     * The desktop's box sizes (36 px for prev/next/shuffle, 24 px for the square) are sizes for a window
     * driven by a mouse. A phone's touch target has to be at least 44 dp on both axes so a thumb lands on
     * the control and not on the pane beside it. The box in [glyph] carries the desktop's visual size; the
     * `LayoutParams` take the larger of the two so the touch area is 44 dp and the glyph stays centered.
     * The phone's transport - play, prev and next - is a quarter larger than the desktop's boxes and carries
     * a negative top offset, which is the "slightly up" that keeps an enlarged button where the eye expects
     * it in a row whose height the mode column decides.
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
        // The outline is the field the button draws, which fills the view's own bounds. `outline` names that
        // box directly when a control wants one closer to its glyph than the 44 dp touch floor; left at 0 it
        // is the larger of the box and the touch floor, as the transport has always been.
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
     * The square's three states, straight out of `stylesheet.py`: nothing at off, the accent field with the
     * accent's own foreground at once (`[stop_after_state="once"]`), and `#E31E24` with `white` at always -
     * the red is written in the rule and does not go through the accent's brightness rule.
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
     *
     * The row carries the number; the dial it names opens when the number is pressed - the desktop's 0-150
     * axis at the size a thumb works at, in a popup with the percent written beside it. The bar's number
     * paints with the slider and the slider paints with the bar's number, and a volume the phone's own keys
     * moved arrives in an open popup the same way, because [showVolume] paints this very widget.
     */
    fun openVolumeMenu() {
        // The percent reads horizontally, centred under the bar - the desktop writes the number beside its
        // slider; stacked at the phone's bottom edge it reads as a vertical strip, so it is kept on one line.
        val caption = TextView(context).apply {
            text = "$volumePercentValue%"
            textSize = 18f
            maxLines = 1
            gravity = Gravity.CENTER
            contentDescription = "Volume"
        }
        volumePopupCaption = caption
        // A horizontal slider, the way the desktop's volume slider reads: a long groove the thumb drags
        // along, and the number to its right. The [BarSlider] draws its groove along its layout width and
        // measures its own height to the handle (28 dp), so a 220 dp-wide slot gives a 220 dp bar 28 dp
        // tall - a real slider, short and wide. The 44-long stub in a 255-tall box it was in read as a
        // tall, narrow, near-empty slab, which is what this replaces.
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
        // The bar sits at the bottom of the window, so the dial must open upward. A dropdown is used to
        // decide where a popup lands, and on this bar - pinned to the bottom edge - it has repeatedly put
        // the dial *below* the number and off the bottom of the screen. So the popup is not dropped from the
        // number at all: it is placed by hand, high above it. The body is measured, the number's place in
        // the window is read, and the popup is shown at an absolute point whose bottom edge sits just above
        // the top of the number - so the dial is always above the volume, on any screen.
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
     * The bar in the form it is in: the parts put where that form wants them, at the sizes that form draws them.
     *
     * Both forms are assembled here, out of the same widgets, starting by taking the parts off - a bar that moved
     * one widget at a time is two code paths that drift apart, and the drift is the bar under the list of files
     * gaining a spacer the sheet left behind. The collapsed form assembled here is the bar as this class has
     * always built it: the row's order, the boxes the checks read, the number that opens a popup, the strip at the
     * touch floor.
     *
     * The sheet's sizes are the phone's and not the desktop's. The transport is twice the bar's boxes and twice
     * its ink: the sheet is the control a person works at arm's length, in a car, with the phone on a mount, and
     * 52 dp is a box for a thumb aimed at a button beside a list. The queue's two states are drawn half again
     * as large as the bar's, but their boxes stay at the phone's 44 dp touch floor: they are set once and
     * pressed rarely, and the field a mode wears when it is in a state is what a person reads as the size of the
     * button, so the wide field of nothing they used to be laid out in read as the loudest thing on the page.
     * The numbers' line and the
     * strip under it go 15 dp lower together: the air the enlarged row needs
     * beneath it before the strip's band begins, so a thumb reaching for the play button is not on the strip it
     * would seek with.
     */
    private fun applyNowPlaying() {
        val big = expanded
        // The sheet's control boxes, in the dp this phone's sheet is drawn at. A big phone takes a little off
        // them (see [sheetScale]); every other phone is laid out at the boxes the sheet was built with, at a
        // shrink of 1. The ink, the field's corners and the air under the row come in by the same amount, so a
        // smaller box is a smaller button and not a small glyph parked inside the field it already had.
        val shrink = if (big) sheetScale() else 1f
        val playDp = (NOW_PLAYING_PLAY_DP * shrink).roundToInt()
        val prevDp = (NOW_PLAYING_PREV_DP * shrink).roundToInt()
        val transportInk = NOW_PLAYING_TRANSPORT_FRACTION * shrink

        // The invisible open is stretched to the band this form gives the row of controls: the row's own box -
        // the play button's - taken [ROW_OVERHANG_DP] shorter, which is how tall the band comes to.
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
            // Two equal spacers around a symmetric transport: the play button lands dead-centre on a sheet of any
            // width, which is what the fixed 44 dp block on the row's right does for the bar.
            controlRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            controlRow.addView(prevButton, rowSlot(prevDp, 2))
            controlRow.addView(playButton, rowSlot(playDp, 2))
            controlRow.addView(nextButton, rowSlot(prevDp, 2))
            controlRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        } else {
            for (button in listOf(prevButton, playButton, nextButton, shuffleButton, stopAfterButton)) {
                ink(button, 1f)
            }
            // The three widgets the sheet form moved onto [extrasRow] come back here. `controlRow` was emptied
            // above, and that is the row's own contents: it says nothing about the row these three are standing
            // in when the sheet form is the form they came out of. A bar that collapsed with its shuffle button
            // still in the sheet's line is a bar whose collapse the window sees as a crash, so each one is taken
            // off the row it is in before it is put in the row this form wants.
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

        // The bar's own column. The dial leaves the bar in the collapsed form: the popup owns it there, and a dial
        // left in the row that carries the number opening the popup is the dial the row never had room for.
        removeAllViews()
        detach(volumeDial)
        // The two readout lines are the top of the sheet, and away with the picture in the bar: the sheet is
        // the form a person reads the recording's name from, and the bar's form has the list of files under
        // the player page naming every one of them already.
        readoutHeader.visibility = if (big) View.VISIBLE else View.GONE
        addView(readoutHeader, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        coverPane.visibility = if (big) View.VISIBLE else View.GONE
        addView(coverPane, LayoutParams(LayoutParams.MATCH_PARENT, 0, if (big) 1f else 0f))
        addView(controlsAndReadout, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        // The extras row rides directly under the first row of controls, the numbers' line is under that, and
        // the strip is under the numbers. In the big form the shuffle, the stop-after box and the volume are
        // read and worked while the person reads the title, so they belong under the transport; the numbers
        // come next because they name the line under them, and a line of numbers below the strip would be a
        // line a thumb reaches only by crossing the strip it seeks with.
        if (big) addView(extrasRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        // The numbers, in the one line they can be paid for. A window that stands up has room for a line of
        // their own, and the numbers take it, above the groove they name. A short window does not: what the bar
        // takes off a short window comes off the list of files standing above it, and a list a person cannot
        // read is the price of a line the bar did not need. So a short window puts the numbers back where the
        // desktop writes them - `addStretch(1)` and then `time_label`, at the right end of the row of controls -
        // which is one line above the strip all the same, and one the bar already carries.
        if (big || !compactBand) {
            // The air the enlarged row needs before the numbers and their strip begin goes above the numbers, so
            // the line stays glued to the groove it names in both forms.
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
            // The volume - the number, and the dial beside it - and then the queue's two modes, at the right
            // end of the line. The order is the one the person asked for: the control a thumb actually drags is
            // the one that leads the line, and the two modes that are set once and forgotten sit at the end of
            // it, where they used to be the volume.
            ink(shuffleButton, NOW_PLAYING_MODE_FRACTION)
            ink(stopAfterButton, NOW_PLAYING_MODE_FRACTION)
            extrasRow.removeAllViews()
            volumePercent.textSize = 20f
            extrasRow.addView(volumePercent, LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, dp(NOW_PLAYING_VOLUME_DP),
            ))
            // The dial takes every pixel of width the number and the modes leave it, and none of this row's own
            // weight. It used to be flanked by two weighted spacers, and a weight is a share of what is left
            // over: after the shuffle, the square and the number there was little left, three shares of it, and
            // the dial came out some 60 dp wide. A slider 60 dp wide drawn with a 48 dp handle has 15 dp of
            // groove behind a disc - which is not a slider a person reads as a slider, and is what they were
            // looking at. So the row is the volume's row, unchanged and un-pushed: what the number and the modes
            // do not take is the dial's, all of it, drawn on a handle and a groove small enough to leave a
            // length of groove showing.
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

    /**
     * Whether the window this bar is standing in belongs to one of the big phones.
     *
     * Both measures are asked for, because either one alone answers for a window that is not a big phone
     * standing up: a wide window is a foldable, a tablet, or a phone lying sideways, and a tall one is a phone
     * whose person has set its display small. The narrower edge is the device's own and does not move when the
     * phone turns, and the taller one is taken from whichever way round the window happens to be, so the sheet
     * is the same size in the phone's two orientations - which is the pair the sheet is worked in.
     *
     * Everything is measured in the dp the window is laid out in, so a person who has already grown the phone's
     * whole display with the display-size setting is not asked to lose these boxes all over again.
     */
    private fun bigScreen(): Boolean = resources.configuration.let {
        it.smallestScreenWidthDp >= BIG_PHONE_SMALL_WIDTH_DP &&
            maxOf(it.screenWidthDp, it.screenHeightDp) >= BIG_PHONE_HEIGHT_DP
    }

    /**
     * The sheet's boxes on this phone, as a fraction of the boxes the sheet was built with.
     *
     * One phone's answer, and the collapsed bar never asks: what the person called too big is the transport of
     * the now-playing sheet, and the bar under the list of files was never part of the complaint.
     */
    private fun sheetScale(): Float = if (bigScreen()) BIG_PHONE_SHEET_SCALE else 1f

    /**
     * A widget taken off the row it is standing in, for the form that wants it in a different row.
     *
     * The bar's two forms are assembled from the same widgets, and the widgets move between the bar's row and
     * the sheet's line. A `removeAllViews` on the row a widget is going to is not a way of taking the widget
     * off the row it is in - a widget with a parent is a widget `addView` refuses, and the bar is asked to
     * change form with the window's press and swipe, so the refusal is a crash a person would feel as the app
     * closing.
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

    /**
     * The recording the sheet names at its top.
     *
     * The words are the window's (see [PlaybackWords.nowPlayingWords]) - the recording's own two names when
     * its file carries them and the file's name when it does not - and the bar writes them and nothing else,
     * because which file the session stands on is the window's fact and not the bar's.
     */
    fun showNowPlaying(words: String) {
        nowPlayingLine.text = words
        nowPlayingLine.contentDescription = words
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
     * The picture of what is playing. Null is no picture, and the pane says so in words.
     *
     * The bytes are decoded here, on the window's thread, because a front image is asked for at the Cover Art
     * Archive's 250 px size: tens of kilobytes and a 250 px square of pixels, a decode of a millisecond and not a
     * thing a second thread is needed for. A picture that cannot be decoded is no picture, which is what the note
     * behind the image is for.
     */
    fun showCover(bytes: ByteArray?) {
        val picture = if (bytes == null || bytes.isEmpty()) null
        else runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
        albumCover.setImageBitmap(picture)
        coverMissing.visibility = if (picture == null) View.VISIBLE else View.GONE
    }

    /**
     * The sheet's swipe down, taken off the controls under it.
     *
     * Only the sheet takes a gesture at all. A bar riding at the bottom of the player page is opened by a press
     * in its own blank air (see [openSheetButton]) and asks for nothing else, because the direction a bar at the
     * bottom of the window would open in is the direction a seek travels in: the strip's drag down the file and
     * the dial's drag along its groove both live under a thumb there, and a bar that claimed a swipe in that
     * place would answer a seek with a sheet and a volume with nothing.
     *
     * A bar takes a gesture away from its own buttons only once it knows the gesture is a swipe, because a bar
     * that intercepts early is a bar whose play button never presses. The rule is [SwipeGate]'s, and it is asked
     * while the finger is still down: the first move that has fallen past the threshold, and gone the way a
     * swipe goes rather than the way a drag along something goes, is the moment the bar takes the rest of the
     * gesture, and the button under the finger gets the cancel a take hands it and does not press.
     *
     * The take is asked in [dispatchTouchEvent] and not in [onInterceptTouchEvent], and that is the phone's rule
     * and not a preference: a parent's `onInterceptTouchEvent` is not asked about a gesture a child has already
     * taken, so a swipe that landed on the play button - the biggest thing on the sheet, and the place a thumb
     * is when a person decides to put the sheet away - is a swipe a bar that only asks the intercept question
     * never hears about. Dispatch is asked about every event, whoever it is heading to.
     *
     * The direction is part of the question, because a bar has one direction to give: the bar standing on the
     * sheet has the player page below it and nothing above. A swipe the way the bar cannot go is left where it
     * landed - the strip's drag down the file is the strip's, the dial's drag is the dial's, and a bar that ate
     * them would answer them with nothing.
     *
     * The cancel a take hands the child travels through [onInterceptTouchEvent] on its way, so the bar leaves
     * that answer to the phone: the gesture is measured here, once, and the release is answered in
     * [onTouchEvent]. A bar that measured the swipe in both places would clear its own swipe on the way to the
     * release, and answer the person's swipe with nothing.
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
     * The direction a swipe on this bar has somewhere to go, and null for a bar that has nothing to give: the
     * bar standing on the sheet has the player page below it, and the bar riding at the bottom of the player
     * page is opened by a press and so takes no gesture at all.
     */
    private fun swipeWanted(): Swipe? = if (expanded) Swipe.DOWN else null

    /**
     * Tell the control under the finger that the gesture is the bar's now, the way a parent that intercepts
     * tells it - with a cancel. A swipe that began on the play button is a swipe and not a press on the play
     * button, and a swipe that began on a slider is a swipe and not a volume.
     *
     * The bar is asked to answer its own cancel. A `ViewGroup` that holds a press itself - which is what a bar
     * that took a press out of its own air does - is handed back whatever it sends itself, through its own
     * [onTouchEvent], and a bar that read that cancel as the phone putting the gesture down would clear the
     * swipe it had only just measured and answer the person with nothing. So the cancel the bar asks for is
     * announced in [handingTheGesture] while it travels.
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
     * The sheet takes a press in its own air, because a press nobody takes is a gesture the phone sends to
     * nobody - and a gesture the sheet never sees is a swipe it can never answer.
     *
     * The swipe is measured in [dispatchTouchEvent], which the bar is asked about whoever the gesture is
     * heading to; but the phone only keeps handing a gesture to a window whose views took the press that
     * started it. Every control on this bar is clickable and takes its own press, so a swipe that began on the
     * play button was always measured and always worked - while a swipe that began on the picture, or on the
     * two readout lines above it, belongs to no control at all, nothing consumed the press, and the finger's
     * whole journey after it was delivered to nobody. The sheet closes from anywhere on it now.
     *
     * This is the sheet's air and no other's. A bar riding at the bottom of the player page takes nothing:
     * there, a press in the air is the press that asks for the sheet, and the strip's drag and the dial's drag
     * both live under a thumb. And a control that wants a press still has it, because the bar is offered the
     * press only after every child under the finger has refused it.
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
     * The percent, written the way `layout.py` writes it - plain `fg` at and under 100, `#FF8C00` bold above
     * 100, `#E31E24` bold above 115. The two inline styles in that file are `color:` and `font-weight:`.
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
         * The box the progress strip sits in on a window that is short - the phone lying sideways, a window
         * sharing its screen. The strip's ink is a 4 dp groove with a 16 dp handle, so 24 dp is the box it
         * draws in, and a press on a strip that runs the width of a sideways window is taken along its length.
         * See [setBand].
         */
        const val STRIP_BAND_DP = 24

        /**
         * The bar's own boxes: the transport a thumb works on, the play button 20% larger than the transport
         * beside it, and the queue's two modes at the desktop's sizes on the phone's touch floor. Named, so the
         * form the bar returns to is the form it was built in and not a form that reads close to it.
         */
        const val BAR_PLAY_DP = 52
        const val BAR_PREV_DP = 45
        const val BAR_SHUFFLE_DP = MIN_TOUCH_DP
        const val BAR_STOP_DP = MIN_TOUCH_DP

        /**
         * How far the row of controls hangs past the bottom of the band it rides in. The row is laid at the
         * band's bottom and 4 dp below it, which is what puts the buttons low in the bar and close to the
         * numbers' line under them, so the band comes to the row's own box taken 4 dp shorter - the height the
         * invisible open is named at, since a press that asked to match its parent's height would be measured
         * against the whole page instead (see [openSheetButton]).
         */
        const val ROW_OVERHANG_DP = 4

        /**
         * The now-playing sheet's control boxes: the transport twice the bar's, and the queue's two modes held
         * at the phone's touch floor. The sheet is the bar's controls enlarged for the arm's length a phone on a
         * mount is worked at, and the transport's boxes are doubled along with its ink. The modes' boxes are
         * not: the field a mode wears when it is in a state fills its box, so a box grown around a glyph reads
         * as a control grown past what it is - and these two are set once and pressed rarely.
         */
        const val NOW_PLAYING_PLAY_DP = 104
        const val NOW_PLAYING_PREV_DP = 90

        /**
         * The phone that counts as big: [BIG_PHONE_SMALL_WIDTH_DP] dp across its narrower edge and
         * [BIG_PHONE_HEIGHT_DP] dp up its taller one.
         *
         * The pair is the six-and-a-half-inch-and-up flagships: a Pixel 6a's 411 x 914 dp is the phone these
         * boxes were chosen on, and a 6.9-inch Ultra is 438 x 950 dp of the same dp. Both edges are asked for
         * so a foldable's wide half-open window and a phone whose display-size setting has flattened the dp
         * out of the numbers are not read as big phones.
         */
        const val BIG_PHONE_SMALL_WIDTH_DP = 420
        const val BIG_PHONE_HEIGHT_DP = 900

        /**
         * The now-playing sheet's boxes on such a phone, as a fraction of the boxes every other phone gets.
         *
         * Fifteen percent off the transport: the play button's field 104 dp to 88 dp and its neighbours' 90 dp
         * to 77 dp, the glyphs it draws inside them by the same amount, and the air the enlarged row keeps above
         * the strip it reaches past with it. The queue's two modes are not touched - they are already at the
         * phone's 44 dp touch floor, on this phone as on every other, and a mode a thumb misses is a mode made
         * smaller for no reason.
         */
        const val BIG_PHONE_SHEET_SCALE = 0.85f

        /**
         * The two modes' boxes: the phone's 44 dp touch floor, in the sheet as in the bar, with the sheet's
         * larger glyph drawn inside it. They were laid out at 66 dp and 60 dp, which is 18 dp and 15 dp of
         * nothing on each side of the 30 dp glyph the sheet draws them at - and that field of nothing is what
         * read as the size of the button. At the floor the field is 7 dp on each side, which is about half of
         * both of them and the smallest box a thumb lands on reliably. The glyphs are the sizes they were.
         */
        const val NOW_PLAYING_SHUFFLE_DP = MIN_TOUCH_DP
        const val NOW_PLAYING_STOP_DP = MIN_TOUCH_DP

        /**
         * The height the volume's number and dial are laid out at in the sheet - the 44 dp touch floor, and not
         * taller. A slider's height is the size of its handle plus the air around it; what a person actually
         * works on a slider is its length, and this row's length is fixed by the panel and shared with the
         * shuffle, the square and the number. Every dp this row took beyond the floor was a dp the handle grew
         * by, and a handle grown past the groove it rides is a dot and not a slider.
         */
        const val NOW_PLAYING_VOLUME_DP = MIN_TOUCH_DP

        /**
         * The volume dial's own ink, in the two sizes it is drawn at. The sheet's dial is drawn smaller than its
         * row on purpose: [BarSlider] insets its groove by half the handle at each end, so the groove a person
         * sees is the row's width minus a handle diameter, and the handle that leaves showing is the difference
         * between a slider and a blob. The bar's popup keeps the sizes the dial was built with - a 6 dp groove
         * and a 28 dp handle on a 220 dp groove.
         */
        const val NOW_PLAYING_VOLUME_GROOVE_DP = 8

        /**
         * The blob on the sheet's volume bar: half the 34 dp it was, and nothing else about the bar changed. The
         * groove is the same 8 dp and the row is the same touch floor, so the blob sits on a groove that now
         * shows further either side of it - [BarSlider] insets the groove by half the handle, so a smaller blob
         * is a longer groove for nothing.
         */
        const val NOW_PLAYING_VOLUME_HANDLE_DP = 17
        const val VOLUME_GROOVE_DP = 6
        const val VOLUME_HANDLE_DP = 28

        /**
         * The size the sheet's two readout lines are written at - the size the player page writes its status
         * line and its player line, so the app has one size for a readout and not one per page (see
         * [readoutHeader]).
         */
        const val READOUT_SP = 14f

        /** The sheet draws the transport's ink twice as large as the bar's, and the modes' half again. */
        const val NOW_PLAYING_TRANSPORT_FRACTION = 2f
        const val NOW_PLAYING_MODE_FRACTION = 1.5f

        /**
         * How far the numbers' line - and the strip under it - sits below the controls in the sheet. The
         * enlarged row needs air beneath it before the seeking half of the sheet begins: 15 dp is the amount
         * that keeps a thumb reaching for a 104 dp play button off the strip a seek works on.
         */
        const val NOW_PLAYING_READOUT_SHIFT_DP = 15

        /**
         * `0:00 / 0:00` in the desktop's own time shape - `M:SS` under an hour, `H:MM:SS` at an hour or more,
         * which is `_format_audio_duration` in `yt_msd/util/timefmt.py`.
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


