// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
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
package dev.ytmsd.phone

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout

/** The player page's tabs: one caption per chain, and the search tab. */
class TabStrip(context: Context) : HorizontalScrollView(context) {

    private val row = LinearLayout(context)
    private var keys: List<String> = emptyList()

    /** The tab a press named. The window hands it to the view-model, which is where a tab being the
     *  player's list is decided. */
    var onPick: ((String) -> Unit)? = null

    /** The tab the strip is painting as the one showing. */
    var selectedKey: String? = null
        private set

    init {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        setPadding(0, dp(2), 0, dp(2))
        addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    /** Paint the tabs, with [selectedKey] as the one showing. */
    fun show(tabs: List<PlayerTab>, selectedKey: String?) {
        this.selectedKey = selectedKey
        keys = tabs.map { it.key }
        row.removeAllViews()
        tabs.forEach { tab -> row.addView(tabButton(tab, tab.key == selectedKey)) }
    }

    /** What the tabs say, left to right - what a check reads, and what a walk of the screen sees. */
    val captions: List<String>
        get() = (0 until row.childCount).map { (row.getChildAt(it) as Button).text.toString() }

    /** The caption of the tab showing, or null when the strip is empty. */
    val selectedCaption: String?
        get() = keys.indexOf(selectedKey).takeIf { it >= 0 }?.let { captions.getOrNull(it) }

    /** The press a caption names, for a check that presses a tab by its name the way a person does. */
    fun buttonFor(caption: String): Button? =
        (0 until row.childCount).map { row.getChildAt(it) as Button }
            .firstOrNull { it.text.toString() == caption }

    private fun tabButton(tab: PlayerTab, selected: Boolean): Button = Button(context).apply {
        text = tab.label
        contentDescription = tab.label
        textSize = 14f
        // A tab's caption is a name a person typed, and a name in capitals is a name shouted. `isAllCaps`
        // is API 28 and this app's floor is 26, so a phone older than that keeps a button's own capitals.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAllCaps = false
        setPadding(dp(12), dp(6), dp(12), dp(6))
        // `[active="true"]` in the desktop's stylesheet is the accent field with the accent's own
        // foreground on it; a tab that is not the showing one is a control at rest, which is the pane's
        // colour and the secondary foreground the bar's square rests at.
        background = GradientDrawable().apply {
            setColor(if (selected) DesktopPalette.accent else DesktopPalette.FRAME)
            cornerRadius = dp(6).toFloat()
        }
        setTextColor(if (selected) DesktopPalette.accentForeground else DesktopPalette.SECONDARY)
        setOnClickListener { onPick?.invoke(tab.key) }
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics
    ).toInt()
}
