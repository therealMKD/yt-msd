// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The rows of the player's list: a recording's name at the left, its length at the right.
package mkd.ytmsd.phone

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.TextView

/** One row of the player's list: what the recording is called, how long it is, and its turn if it was
 * held onto. */
data class TrackRow(
    val label: String,
    val duration: String,
    /**
     * The number the row wears for having been held onto, and 0 for a row nobody held.
     * 1 is the file that comes up after the one playing now, and the rest follow it in the order they
     * were held - the number is painted at the row's left edge, so the list says its own order without
     * anybody having to open a screen to read it.
     */
    val queueNumber: Int = 0,
)

/**
 * The player's list of rows.
 * The name takes the room and the length takes the end of the line: the label is the weighted column
 * and the length is `END`, so a list of a hundred files has a column of lengths a thumb can run down.
 * A row that was held onto wears its turn at the row's own left edge - the field of digits the name
 * then slides right of - so a list says which files it is going to play next without a screen being
 * opened to find the answer out.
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
     * The box the held row's number is written in - a circle, so it reads as a turn in a queue and not
     * as a track number the file's own name might be carrying.
     */
    private val heldBoxPx = (HELD_BOX_DP * context.resources.displayMetrics.density).toInt()

    /**
     * The background a picked row wears, read out of the theme the window is standing in.
     * Stored as the `ConstantState` — the immutable template behind the drawable — and not as the
     * drawable itself, because a `Drawable` is stateful: its state (activated, checked, pressed, …) is
     * a field on the instance.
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
            // The number a held row wears, at the row's own left edge. It is a member of the row and not
            // a margin painted with a digit: the name slides right of it on its own, and a row nobody
            // held takes the field away entirely, so the name goes back to the edge it rests at.
            val queue = TextView(context).apply {
                id = QUEUE_ID
                textSize = HELD_SP
                gravity = Gravity.CENTER
                includeFontPadding = false
                setTextColor(DesktopPalette.accentForeground)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(DesktopPalette.accent)
                }
                visibility = View.GONE
            }
            // The 10 dp buffer: a title long enough to wrap onto two lines fills the weighted column,
            // and without a gap its lower line crowds the length pinned at the row's right end. The
            // buffer is the label's own end margin, so a two-line name stops short of the duration
            // badge.
            addView(
                queue,
                LinearLayout.LayoutParams(heldBoxPx, heldBoxPx).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    marginEnd = labelGapPx
                },
            )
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
                    // The length sits at the very right edge, where the list's scroll bar is painted
                    // over it as the person runs down the list. An inset of the length's own width
                    // pulls it off the bar so the number a thumb is reading is never under the bar.
                    marginEnd = durationInsetPx
                },
            )
        }
        val item = getItem(position)
        val label = row.findViewById<TextView>(LABEL_ID)
        val duration = row.findViewById<TextView>(DURATION_ID)
        val queue = row.findViewById<TextView>(QUEUE_ID)
        label.text = item?.label.orEmpty()
        duration.text = item?.duration.orEmpty()
        val number = item?.queueNumber ?: 0
        // The number only paints when the row is in the queue, and it says so out loud with the rest of
        // the row: a person hearing the list read to them hears the turn the same way they see it.
        queue.text = number.toString()
        queue.visibility = if (number > 0) View.VISIBLE else View.GONE
        val words = listOf(item?.label.orEmpty(), item?.duration.orEmpty()).filter { it.isNotEmpty() }
        row.contentDescription = if (number > 0) words.joinToString(", ") + ", $number in the queue"
        else words.joinToString(", ")
        return row
    }

    companion object {
        /** The row's three views, found by the window's checks as well as by the row's own painting. */
        val LABEL_ID = View.generateViewId()
        val DURATION_ID = View.generateViewId()
        val QUEUE_ID = View.generateViewId()

        /** The circle a held row's turn is written in, and how big the digits inside it are. */
        private const val HELD_BOX_DP = 22f
        private const val HELD_SP = 12f
    }
}
