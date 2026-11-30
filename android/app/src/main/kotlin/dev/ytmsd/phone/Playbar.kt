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
// quarter larger than the desktop's mouse-driven boxes. Shuffle and "stop after current" stand in a column at
// the row's end - the square directly above the shuffle - because a phone's row of six side-by-side controls
// is a line a thumb picks along. And the volume is the number on the row: a press on it opens the dial in a
// popup, because a 411 dp panel has no room for the desktop's 100 px dial beside a whole transport.
// The accent of everything on the bar is the phone's own system accent - see [DesktopPalette.useSystemAccent].
//
// And it is always visible. `PlayerView` is out of this app: its controller is a bar that hides itself, and
// its surface is a black box that draws a progress line for a file with no picture in it.
package dev.ytmsd.phone

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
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

    /** The popup a press on the volume number opens: the dial, at the size a thumb works at. */
    var volumePopup: AlertDialog? = null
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
        // The top padding carries the lifted transport: the play button stands 6 dp above where centring it
        // in the row would put it, and the pane has to be deep enough for it to sit in and not on the edge of.
        setPadding(edge, dp(10), edge, dp(4))
        // `QFrame {{ background-color: frame_bg; border-radius: 6px; }}` - the pane is a rounded rect, which
        // is the one shape a flat `setBackgroundColor` cannot make.
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(DesktopPalette.FRAME)
            cornerRadius = dp(6).toFloat()
        }

        // The row: the volume at the desktop's end of it, the controls in the desktop's order in the middle,
        // and the time it reads out at the other.
        val row = LinearLayout(context).apply {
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
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(DesktopPalette.FOREGROUND)
            contentDescription = "Volume 100% - press to set the volume"
            isClickable = true
            setOnClickListener { openVolumeMenu() }
        }
        row.addView(volumePercent, LayoutParams(dp(44), dp(MIN_TOUCH_DP)))

        row.addView(View(context), LayoutParams(0, 1, 1f))

        // The transport a thumb works on: a quarter larger than the desktop's mouse-driven boxes - 45 and 55
        // against 36 and 44 - and lifted 6 dp in the row, which is where the eye expects the enlarged play
        // button against the strip under it.
        prevButton = glyph(Glyph.PREVIOUS, "Previous track", 45, 25, 7, topOffset = -dp(6)) { onPrevious?.invoke() }
        playButton = glyph(Glyph.PLAY, "Play / Pause", 55, 37, 10, topOffset = -dp(6)) { onPlayPause?.invoke() }
        nextButton = glyph(Glyph.NEXT, "Next track", 45, 25, 7, topOffset = -dp(6)) { onNext?.invoke() }
        shuffleButton = glyph(Glyph.SHUFFLE, "Shuffle Playback (Toggle)", 36, 20, 6) { onShuffle?.invoke() }
        // `#stopAfterBtn` is 24 px, 20 px of ink and 6 px of padding under it: the square sits low in its own
        // line box, and that padding keeps it from looking parked at the bottom of the box that draws it.
        stopAfterButton = glyph(
            Glyph.SQUARE,
            PlaybackWords.stopAfterTooltips.getValue(StopAfter.OFF),
            24, 20, 6, dp(6),
            // `#stopAfterBtn {{ color: {secondary_fg}; }}` - the square rests grey, not white, because it is a
            // mode and not a command.
            atRest = DesktopPalette.SECONDARY,
        ) {
            onStopAfter?.invoke()
        }
        row.addView(prevButton)
        row.addView(playButton)
        row.addView(nextButton)

        // The two modes the bar carries stand in a column at the row's end: the square directly above the
        // shuffle. Side by side they make the row six controls a thumb picks along; in a column they are the
        // two states of the queue, read top to bottom, and the row keeps its transport for the middle of it.
        val modes = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
        }
        modes.addView(stopAfterButton)
        modes.addView(shuffleButton)
        row.addView(modes)

        row.addView(View(context), LayoutParams(0, 1, 1f))

        timeLabel = TextView(context).apply {
            text = Playbar.wordsOf(0L, 0L)
            textSize = 11f
            setTextColor(DesktopPalette.FOREGROUND)
            contentDescription = "Position and length of the track"
        }
        row.addView(timeLabel)
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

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
        addView(progress, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))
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
        atRest: Int = DesktopPalette.FOREGROUND,
        action: () -> Unit,
    ): GlyphButton = GlyphButton(context, shape, tooltip, dp(ink), dp(radius), bottomPadding).apply {
        atRestColour = atRest
        setOnClickListener { action() }
        val touchSize = maxOf(box, MIN_TOUCH_DP)
        layoutParams = LayoutParams(dp(touchSize), dp(touchSize)).apply { topMargin = topOffset }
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
     * axis at the size a thumb works at, in a popup with the percent written above it. The bar's number
     * paints with the slider and the slider paints with the bar's number, and a volume the phone's own keys
     * moved arrives in an open popup the same way, because [showVolume] paints this very widget.
     */
    fun openVolumeMenu() {
        val caption = TextView(context).apply {
            text = "$volumePercentValue%"
            textSize = 20f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(12))
            contentDescription = "Volume"
        }
        volumePopupCaption = caption
        val body = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(10))
        }
        body.addView(caption, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        (volumeDial.parent as? ViewGroup)?.removeView(volumeDial)
        body.addView(volumeDial, LayoutParams(LayoutParams.MATCH_PARENT, dp(56)))
        volumePopup = AlertDialog.Builder(context)
            .setTitle("Volume")
            .setView(body)
            .setPositiveButton("Done") { dialog, _ -> dialog.dismiss() }
            .setOnDismissListener { volumePopupCaption = null }
            .show()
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


