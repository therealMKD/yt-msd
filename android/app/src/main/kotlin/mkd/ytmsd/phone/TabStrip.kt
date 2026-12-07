// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The player page's tabs, in the same shape the app builds everything else in: framework views made in
// code. A chain's songs and the YouTube search tab are tabs, and a tab is a caption you press, so the
// strip is a row of buttons in a horizontal scroll view - the same construction the chain cards' presses
// use (`cardView` in `MainActivity`), and for the same reason: a phone has no tab widget that a thumb can
// hit at the size the framework's own tabs are.
//
// It is a reader of [PlayerTab]s and publishes presses. It decides nothing: which chain a tab is, and
// what its list holds, is `SyncViewModel`'s, and the strip paints the tabs it is given and says which one
// it thinks is on.
package mkd.ytmsd.phone

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/** The player page's tabs: one caption per chain, and the search tab. */
class TabStrip(context: Context) : HorizontalScrollView(context) {

    private val row = LinearLayout(context)
    private val column = LinearLayout(context)
    private var keys: List<String> = emptyList()
    private var pinned: Set<String> = emptySet()

    /** The tab a press named. The window hands it to the view-model, which is where a tab being the
     *  player's list is decided. */
    var onPick: ((String) -> Unit)? = null

    /** The tab a long press named: the strip asks the window to pin it, or to let it follow recency
     *  again. The order itself is the view-model's rule (see [PlayerTabs.orderByRecency]). */
    var onTogglePin: ((String) -> Unit)? = null

    /** The tab the strip is painting as the one showing. */
    var selectedKey: String? = null
        private set

    init {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        isFillViewport = true
        setPadding(0, dp(2), 0, 0)
        // A tab is a caption pressed, so the strip is a row of buttons - and it sits on a line, the way a
        // real tab sits on the edge of the pane it opens. The tabs have a flat, squared bottom edge resting
        // on that line and rounded tops, so they read as tabs and not as buttons floating on a page. The
        // line is the pane's edge and not the tabs' width, so it runs the whole width of the screen: the
        // column fills the viewport, the tabs keep their own width, and the line under them reaches both
        // edges.
        row.orientation = LinearLayout.HORIZONTAL
        column.orientation = LinearLayout.VERTICAL
        column.addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        column.addView(
            View(context).apply { setBackgroundColor(DesktopPalette.SECONDARY) },
            LayoutParams(LayoutParams.MATCH_PARENT, dp(2)),
        )
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    /** Paint the tabs, with [selectedKey] as the one showing and [pinnedKeys] as the ones pinned. */
    fun show(tabs: List<PlayerTab>, selectedKey: String?, pinnedKeys: List<String> = emptyList()) {
        this.selectedKey = selectedKey
        this.pinned = pinnedKeys.toSet()
        keys = tabs.map { it.key }
        row.removeAllViews()
        tabs.forEach { tab -> row.addView(tabButton(tab, tab.key == selectedKey)) }
    }

    /** What the tabs say, left to right - what a check reads, and what a walk of the screen sees. */
    val captions: List<String>
        get() = (0 until row.childCount).map { (row.getChildAt(it) as TextView).text.toString() }

    /** The caption of the tab showing, or null when the strip is empty. */
    val selectedCaption: String?
        get() = keys.indexOf(selectedKey).takeIf { it >= 0 }?.let { captions.getOrNull(it) }

    /** The press a caption names, for a check that presses a tab by its name the way a person does. */
    fun buttonFor(caption: String): TextView? =
        (0 until row.childCount).map { row.getChildAt(it) as TextView }
            .firstOrNull { it.text.toString() == caption }

    private fun tabButton(tab: PlayerTab, selected: Boolean): TextView = TextView(context).apply {
        // A pinned tab is a tab recency cannot move; a dot on its caption says so, the way a pinned
        // thing is marked everywhere else. The search tab is never pinned, so it never carries the dot.
        val pinnedThis = tab.key in pinned && !tab.isSearch
        text = if (pinnedThis) "• ${tab.label}" else tab.label
        contentDescription = tab.label
        textSize = 14f
        gravity = Gravity.CENTER
        // A tab's caption is a name a person typed, and a name in capitals is a name shouted. `isAllCaps`
        // is API 28 and this app's floor is 26, so a phone older than that keeps a button's own capitals.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAllCaps = false
        // The band above and below a tab's word is the framework Button's own inset, not its padding: a
        // Button under the app's theme carries about 6 dp of transparent inset above and below its box, and
        // it is folded into the view's padding where `setPadding` and `minHeight` cannot reach it. So the
        // tab is a plain `TextView`, which carries no inset - the only space around the word is the padding
        // named here, seven dp above and six below the letters.
        includeFontPadding = false
        setPadding(dp(12), dp(7), dp(12), dp(6))
        // The key rides on the tab so a drag can read the order off the row as the tabs move.
        tag = tab.key
        // `[active="true"]` in the desktop's stylesheet is the accent field with the accent's own
        // foreground on it; a tab that is not the showing one is a control at rest, which is the pane's
        // colour and the secondary foreground the bar's square rests at. The box is rounded at the top and
        // squared off at the bottom - the tab is flat where it meets the line under the strip.
        background = tabShape(selected, pinnedThis)
        setTextColor(if (selected) DesktopPalette.accentForeground else DesktopPalette.SECONDARY)
        isClickable = true
        setOnClickListener { onPick?.invoke(tab.key) }
        // A tab is pinned with a long press: it moves to the front of the strip and recency leaves it
        // where the person put it. A press that is not held stays a press that picks the tab.
        setOnLongClickListener { onTogglePin?.invoke(tab.key); true }
    }

    /** A tab's box: rounded at the top two corners, flat and squared at the bottom two, so it sits on the
     *  line under the strip. A pinned tab is outlined in the accent so it reads as locked. */
    private fun tabShape(selected: Boolean, pinned: Boolean): GradientDrawable = GradientDrawable().apply {
        setColor(if (selected) DesktopPalette.accent else DesktopPalette.FRAME)
        val r = dp(6).toFloat()
        // topLeft, topRight rounded; bottomRight, bottomLeft flat.
        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        if (pinned) setStroke(dp(1), DesktopPalette.accent)
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics
    ).toInt()
}
