// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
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
// room for the desktop's 100 px dial beside a whole transport. The time sits between the row and the
// progress strip, close to the play head.
// The accent of everything on the bar is the phone's own system accent - see [DesktopPalette.useSystemAccent].
//
// And it is always visible. `PlayerView` is out of this app: its controller is a bar that hides itself, and
// its surface is a black box that draws a progress line for a file with no picture in it.
package dev.ytmsd.phone

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView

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

    /** The row of controls, exposed for the checks that read the order the controls are in - the row now
     *  sits inside the frame the transport and the strip share, so it is not a direct child of the bar. */
    val controlRow: LinearLayout

    /** The popup a press on the volume number opens: the dial, at the size a thumb works at. */
    var volumePopup: PopupWindow? = null
        private set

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
            grooveHeightPx = dp(6),
            handlePx = dp(28),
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

        // The play button's bottom lines up with the bottom of the duration readout - the `0:00 / 0:00`
        // numbers, not the thin strip. The row of controls and the time label are put in one FrameLayout,
        // both resting on its bottom edge, so the play button's lower edge and the numbers' lower edge read
        // on the same horizontal line. The progress strip is the line below them, on its own.
        val controlsAndReadout = FrameLayout(context)
        controlsAndReadout.addView(row, FrameLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM,
        ).apply { bottomMargin = -dp(4) })

        // The time sits at the right end of the same band as the controls, on the same bottom edge, so the
        // play button and the duration numbers share one line.
        timeLabel = TextView(context).apply {
            text = Playbar.wordsOf(0L, 0L)
            textSize = 11f
            gravity = Gravity.END
            setTextColor(DesktopPalette.FOREGROUND)
            contentDescription = "Position and length of the track"
        }
        controlsAndReadout.addView(timeLabel, FrameLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END,
        ).apply { bottomMargin = -dp(2) })
        addView(controlsAndReadout, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // The strip is the line under the controls and the readout: the desktop's `ClickableSlider`, 20 px,
        // 0-10000, press anywhere to seek. A press paints the bar where the finger is at once; the file is
        // seeked where the finger let go.
        addView(progress, LayoutParams(LayoutParams.MATCH_PARENT, dp(MIN_TOUCH_DP)))
    }

    /**
     * The bar as a band across a short window - the phone lying sideways, the window sharing a screen with
     * another app, a foldable in the half of itself.
     *
     * The strip's press is taken along its length, and in a window that is sideways the length is the wide
     * axis: the box it sits in comes down from the 44 dp touch floor of a window standing up to the 24 dp its
     * groove and its handle are drawn in. The row of controls keeps its 44 dp floor - a thumb lands on a
     * button from any direction, and a button under 44 dp is a button a palm presses by accident - and the
     * bar's edges keep their padding, so the whole of what a short window takes back from the bar is the
     * empty air above and below the strip.
     *
     * This is the half of the landscape layout the bar has a say in. The rest is the page's weights: the bar
     * is `WRAP_CONTENT` and the list above it is the weighted child, so the height this takes off is a height
     * the list of files gets.
     */
    fun setBand(compact: Boolean) {
        val box = dp(if (compact) STRIP_BAND_DP else MIN_TOUCH_DP)
        val params = progress.layoutParams
        if (params.height != box) {
            params.height = box
            progress.layoutParams = params
        }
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


