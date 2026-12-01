// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
//
// The rows of the player's list: a recording's name at the left, its length at the right. One text view
// cannot put two words at two ends of a line, and the length is a thing a person reads at the end of the
// line - the desktop's own bar reads `position / length` the same way, and a list of files that all end at
// the same place is a list that can be run down with the eye.
//
// The rows are built in code, like every other view in this app, because the app has no resource files:
// the row is a weighted label and a length pinned to the right end, and the framework's row background for
// a picked row is read out of the theme so the picked row is still findable in a list of text.
package dev.ytmsd.phone

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.TextView

/** One row of the player's list: what the recording is called, and how long it is. */
data class TrackRow(
    val label: String,
    val duration: String,
)

/**
 * The player's list of rows.
 *
 * The name takes the room and the length takes the end of the line: the label is the weighted column and
 * the length is `END`, so a list of a hundred files has a column of lengths a thumb can run down. A row
 * with no length to state - a file the phone is not holding, a file that would not say - writes nothing at
 * its right end and keeps the same line the label is.
 */
class TrackRowAdapter(
    private val context: Context,
    private val labelSizeSp: Float,
    private val durationSizeSp: Float,
    private val sidePaddingPx: Int,
    private val rowPaddingPx: Int,
    private val durationInsetPx: Int = 0,
    private val labelGapPx: Int = 0,
) : ArrayAdapter<TrackRow>(context, android.R.layout.simple_list_item_activated_1, ArrayList()) {

    /**
     * The background a picked row wears, read out of the theme the window is standing in.
     *
     * Stored as the `ConstantState` — the immutable template behind the drawable — and not as the drawable
     * itself, because a `Drawable` is stateful: its state (activated, checked, pressed, …) is a field on the
     * instance. Every row built from the same instance shares that field, so a `ListView` that activates one
     * row changes the state of every row that shares it, and the window shows half its list as checked —
     * exactly the "randomly highlighting a bunch of tracks" the list was showing. Each row is given its own
     * drawable from the same template, so activating one row touches only that row.
     */
    private val pickedRowBackgroundState: android.graphics.drawable.Drawable.ConstantState? = runCatching {
        val taken = context.theme.obtainStyledAttributes(intArrayOf(android.R.attr.activatedBackgroundIndicator))
        try {
            taken.getDrawable(0)?.constantState
        } finally {
            taken.recycle()
        }
    }.getOrNull()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val row = (convertView as? LinearLayout) ?: LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(sidePaddingPx, rowPaddingPx, sidePaddingPx, rowPaddingPx)
            background = pickedRowBackgroundState?.newDrawable(context.resources)?.mutate()
            val label = TextView(context).apply {
                id = LABEL_ID
                textSize = labelSizeSp
                maxLines = 2
            }
            val duration = TextView(context).apply {
                id = DURATION_ID
                textSize = durationSizeSp
                includeFontPadding = false
            }
            // The 10 dp buffer: a title long enough to wrap onto two lines fills the weighted column,
            // and without a gap its lower line crowds the length pinned at the row's right end. The
            // buffer is the label's own end margin, so a two-line name stops short of the duration badge.
            addView(
                label,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = labelGapPx
                },
            )
            addView(
                duration,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                    // The length sits at the very right edge, where the list's scroll bar is painted over
                    // it as the person runs down the list. An inset of the length's own width pulls it off
                    // the bar so the number a thumb is reading is never under the bar.
                    marginEnd = durationInsetPx
                },
            )
        }
        val item = getItem(position)
        val label = row.findViewById<TextView>(LABEL_ID)
        val duration = row.findViewById<TextView>(DURATION_ID)
        label.text = item?.label.orEmpty()
        duration.text = item?.duration.orEmpty()
        val words = listOf(item?.label.orEmpty(), item?.duration.orEmpty()).filter { it.isNotEmpty() }
        row.contentDescription = words.joinToString(", ")
        return row
    }

    companion object {
        /** The row's two views, found by the window's checks as well as by the row's own painting. */
        val LABEL_ID = View.generateViewId()
        val DURATION_ID = View.generateViewId()
    }
}
