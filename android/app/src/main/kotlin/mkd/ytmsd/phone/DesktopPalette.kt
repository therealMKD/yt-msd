// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The desktop's own colours, lifted from the desktop's own stylesheet, so the phone's play bar is painted with
// the same values the PC is painted with rather than with an Android theme's idea of what a dark app looks
// like. The source is `yt_msd/ui/stylesheet.py::apply_theme`, whose dark branch is what `mode` resolves to on
// this machine (`AppsUseLightTheme` is 0, and `appearance_mode` is "System"); the values below are that branch,
// copied with their names, and the accent rule is the one written beside it.
//
// What a phone cannot do is read the Windows accent. The desktop asks the registry (`Software\Microsoft\Windows
// \DWM`, `AccentColor`) and falls back to `#0067c0` when the key is not there; a phone has no registry and no
// business dialling a PC to ask what colour its owner chose. So the accent here is the desktop's own shipped
// fallback - the Blue of `THEME_COLORS` - and it is a value the bar will take from a host that names one,
// through [Playbar.setAccent], which is how a phone standing next to a PC with a purple bar gets a purple bar.
package mkd.ytmsd.phone

import android.content.Context
import android.graphics.Color
import android.util.TypedValue

/**
 * The desktop's dark-theme palette, in Android's own colour ints.
 *
 * Every value names the line in `stylesheet.py` it came from. The bar paints with these and with nothing else,
 * so a change to the desktop's colours is a change here, and the diff says which line moved.
 */
object DesktopPalette {

    /** `bg` - the window behind everything. */
    val WINDOW = Color.parseColor("#1e1e1e")

    /** `frame_bg` - the pane a control sits in, and the tooltip's own background. */
    val FRAME = Color.parseColor("#2a2a2a")

    /** `fg` - the colour of the glyphs and of the time the bar reads out. */
    val FOREGROUND = Color.parseColor("#ffffff")

    /** `secondary_fg` - the square of "stop after current" when it is off. */
    val SECONDARY = Color.parseColor("#999999")

    /** `slider_bg` - the groove a slider is drawn on, the part that is not filled. */
    val GROOVE = Color.parseColor("#333333")

    /** `btn_hover` - the colour a press leaves behind, `rgba(255, 255, 255, 0.1)`. */
    val HOVER = Color.parseColor("#1AFFFFFF")

    /** `QPushButton:disabled` - a bar with nothing to press. */
    val DISABLED = Color.parseColor("#555555")

    /** The desktop's `THEME_COLORS["Blue"]`, its shipped accent. */
    var accent: Int = Color.parseColor("#3B8ED0")
        private set

    /**
     * The colour that sits on the accent: the desktop's own brightness rule -
     * `(r*299 + g*587 + b*114) / 1000 > 150` is black, and everything else is white.
     */
    var accentForeground: Int = Color.parseColor("#ffffff")
        private set

    /** `#FF8C00` - the orange of "this track is the last one", and of a volume above 100. */
    val AMBER = Color.parseColor("#FF8C00")

    /** `#E31E24` - the red of "every track stops when it ends", of a volume above 115, and of a loud dial. */
    val RED = Color.parseColor("#E31E24")

    /**
     * `#1abd33` - the green the desktop's `THEME_COLORS["Green"]` and its sync status line use for a
     * message that says a thing finished: `Sync Chain '…': N updated, M removed.` and a count that reads
     * "✔ N audio files detected" are both written in it. A phone's status line takes the same three
     * colours the desktop writes its sync messages in - this green for a finished sync, [RED] for a
     * failure, and [SECONDARY]'s grey for everything that is only information.
     */
    val SUCCESS = Color.parseColor("#1abd33")

    /** Take the accent a host named, and paint the bar with it. See the note above on what a phone can read. */
    fun setAccent(hex: String) {
        val parsed = runCatching { Color.parseColor(hex) }.getOrNull() ?: return
        accent = parsed
        accentForeground = if (brightness(parsed) > 150) Color.parseColor("#000000") else Color.parseColor("#ffffff")
    }

    /**
     * The accent the phone's own theme carries: `android.R.attr.colorAccent`, which is the colour the
     * framework paints a progress bar, a selected tab and a picked row with. The header note above can read a
     * PC's registry no more than it can read a PC's colours, and it does not need to: a phone can read its
     * own accent, and the bar, the tab strip, the volume slider, the shuffle and the square are all painted
     * from [accent] - so this one reading, taken from the window's theme before the window is built, is what
     * makes the app's accent the phone's accent and not the desktop's blue.
     */
    fun useSystemAccent(context: Context) {
        val taken = TypedValue()
        if (!context.theme.resolveAttribute(android.R.attr.colorAccent, taken, true)) return
        setAccent("#%06X".format(taken.data and 0xFFFFFF))
    }

    /** The volume's colour at a percent, the desktop's two thresholds and nothing else. */
    fun volumeColour(percent: Int): Int = when {
        percent > 115 -> RED
        percent > 100 -> AMBER
        else -> accent
    }

    /**
     * The colour the percent is written in. The dial is filled with the accent and only goes amber and red at
     * the thresholds; `QLineEdit#volPct` is written in `fg` and goes amber and red at the same two places, so
     * the number at 80 percent is white, not blue.
     */
    fun volumeWordsColour(percent: Int): Int = when {
        percent > 115 -> RED
        percent > 100 -> AMBER
        else -> FOREGROUND
    }

    private fun brightness(colour: Int): Double =
        (Color.red(colour) * 299.0 + Color.green(colour) * 587.0 + Color.blue(colour) * 114.0) / 1000.0
}
