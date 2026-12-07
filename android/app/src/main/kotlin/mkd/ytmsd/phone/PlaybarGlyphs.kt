// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The desktop's play-bar icons, drawn. The desktop has no icon files: its bar spells its controls as codepoints
// in its captions - `QPushButton("\uE768")` and friends - and Segoe MDL2 Assets is the font that turns them into
// shapes. That font is a Windows font, it is on no Android device, and it cannot be shipped here: its licence is
// Microsoft's. A private-use codepoint with no glyph in the font that receives it draws a box - the tofu box the
// desktop itself hit and wrote down twice, once for the stop-after caption (`U+E76A`) and once for a theme chip
// (`U+E771`).
//
// So the shapes are drawn, in paths, from the six codepoints the desktop's bar uses. The name of each glyph below
// *is* the codepoint the desktop puts in its caption. Drawing them needs no licence, costs nothing at run time,
// scales to any density, and takes the colour the bar asks for - which is what the desktop's `color:` line does
// to a glyph.
package mkd.ytmsd.phone

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/** One of the desktop's play-bar shapes. The KDoc names the codepoint the desktop spells it with. */
enum class Glyph {

    /** `U+E768` - the triangle the desktop's play button carries when a track is stopped. */
    PLAY,

    /** `U+E769` - the two bars it carries while a track is playing. */
    PAUSE,

    /** `U+E72C` - the circular arrow it carries when the file ran to its end and a press means "from the top". */
    REPLAY,

    /** `U+E892` - Previous track. */
    PREVIOUS,

    /** `U+E893` - Next track. */
    NEXT,

    /** `U+E8B1` - Shuffle Playback (Toggle). */
    SHUFFLE,

    /** `U+25A0` - the black square of "stop after current". */
    SQUARE,

    /**
     * `U+E713` - the gear the desktop's settings button is captioned with (`topIconBtn` in
     * `GUI Source Code/yt-msd-gui.pyw`, `QPushButton("\uE713")`). Segoe MDL2 Assets is a Windows font and
     * draws a tofu box here, so the cog is drawn: a ring with teeth and a hole, the same reading the
     * header's play-bar controls get.
     */
    GEAR,

    /**
     * `U+E721` - the magnifying glass the desktop's search box is captioned with (Segoe MDL2 Assets'
     * `Search`). The player page's tabs carry a press to open a search field, and the phone has the font
     * no more than it has the gear's, so the glass is drawn: a lens and a handle, the same reading the
     * gear and the play-bar shapes get.
     */
    SEARCH,

    /**
     * `U+E894` - the X the desktop uses for clearing/closing (`Cancel` in Segoe MDL2 Assets). The search
     * field carries a press at its right end that empties it; the phone has no font for the codepoint, so
     * the cross is drawn: two strokes crossing, the same reading the gear and the glass get.
     */
    CLEAR;

    companion object {

        /**
         * Paint [glyph] centred in a square box of [size] pixels, in [colour].
         *
         * Shapes are drawn in a 24-unit box and scaled, so they keep their proportions at the three sizes the bar
         * uses: a 20-unit glyph in a 36-unit button, a 30-unit glyph in the 44-unit play button, and the 20-unit
         * square in its 24-unit button.
         */
        fun draw(canvas: Canvas, glyph: Glyph, colour: Int, size: Float) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val scale = size / 24f
            canvas.save()
            canvas.scale(scale, scale)
            val path = Path()
            when (glyph) {
                PLAY -> {
                    path.moveTo(6.2f, 3.6f); path.lineTo(20.4f, 12f); path.lineTo(6.2f, 20.4f); path.close()
                    paint.style = Paint.Style.FILL; paint.color = colour
                    canvas.drawPath(path, paint)
                }
                PAUSE -> {
                    paint.style = Paint.Style.FILL; paint.color = colour
                    canvas.drawRoundRect(RectF(5.6f, 3.6f, 10.2f, 20.4f), 1.4f, 1.4f, paint)
                    canvas.drawRoundRect(RectF(13.8f, 3.6f, 18.4f, 20.4f), 1.4f, 1.4f, paint)
                }
                REPLAY -> {
                    // A circular arrow, the way the desktop's `U+E72C` reads: a near-complete ring open at
                    // the top, with the arrowhead at the upper-left end of the ring pointing clockwise, so
                    // the shape says "go round, from the top". A ring with the gap at the bottom reads as a
                    // broken circle, not a replay, which is what the previous drawing looked like.
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 2.2f
                    paint.strokeCap = Paint.Cap.ROUND
                    paint.color = colour
                    canvas.drawArc(RectF(4f, 4f, 20f, 20f), 305f, 290f, false, paint)
                    // The head sits at the arc's end (235 degrees, upper-left) aimed along the clockwise
                    // tangent - up and to the right, into the gap at the top of the ring.
                    path.moveTo(10.0f, 3.6f); path.lineTo(8.8f, 7.4f); path.lineTo(6.0f, 3.5f); path.close()
                    paint.style = Paint.Style.FILL
                    canvas.drawPath(path, paint)
                }
                PREVIOUS -> {
                    paint.style = Paint.Style.FILL; paint.color = colour
                    canvas.drawRoundRect(RectF(3.6f, 4f, 6.4f, 20f), 1f, 1f, paint)
                    path.moveTo(20.4f, 4f); path.lineTo(20.4f, 20f); path.lineTo(8.2f, 12f); path.close()
                    canvas.drawPath(path, paint)
                }
                NEXT -> {
                    paint.style = Paint.Style.FILL; paint.color = colour
                    canvas.drawRoundRect(RectF(17.6f, 4f, 20.4f, 20f), 1f, 1f, paint)
                    path.moveTo(3.6f, 4f); path.lineTo(3.6f, 20f); path.lineTo(15.8f, 12f); path.close()
                    canvas.drawPath(path, paint)
                }
                SHUFFLE -> {
                    // Two tracks that swap ends: in at the left on both levels, out at the right crossed over.
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 2f
                    paint.strokeCap = Paint.Cap.ROUND
                    paint.strokeJoin = Paint.Join.ROUND
                    paint.color = colour
                    val upper = Path()
                    upper.moveTo(2.6f, 5.4f); upper.lineTo(6.6f, 5.4f)
                    upper.lineTo(17.4f, 18.6f); upper.lineTo(21.4f, 18.6f)
                    canvas.drawPath(upper, paint)
                    val lower = Path()
                    lower.moveTo(2.6f, 18.6f); lower.lineTo(6.6f, 18.6f)
                    lower.lineTo(17.4f, 5.4f); lower.lineTo(21.4f, 5.4f)
                    canvas.drawPath(lower, paint)
                    arrowHead(canvas, 21.4f, 18.6f, colour, paint)
                    arrowHead(canvas, 21.4f, 5.4f, colour, paint)
                }
                SQUARE -> {
                    paint.style = Paint.Style.FILL; paint.color = colour
                    canvas.drawRoundRect(RectF(4.6f, 4.6f, 19.4f, 19.4f), 1f, 1f, paint)
                }
                GEAR -> {
                    // A cog drawn as an outline: a ring of eight teeth and a centre hole, so it reads on
                    // any background the way the desktop's gear reads on its pane. The cog is one closed
                    // polygon; the first tooth vertex must MOVE the pen there, not draw to it - a Path
                    // starts at (0,0), and with no moveTo the first lineTo stencils a stroke from the
                    // top-left corner across the gear, which read as a fat slash through the cog.
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 2f
                    paint.strokeJoin = Paint.Join.ROUND
                    paint.color = colour
                    val cx = 12f; val cy = 12f
                    val teeth = 8
                    val outer = 10.6f
                    val inner = 7.4f
                    val step = (2.0 * Math.PI) / teeth
                    val half = step * 0.30
                    val cog = Path()
                    var first = true
                    for (i in 0 until teeth) {
                        val a = i * step
                        val x0 = cx + (outer * kotlin.math.cos(a - half)).toFloat()
                        val y0 = cy + (outer * kotlin.math.sin(a - half)).toFloat()
                        val x1 = cx + (outer * kotlin.math.cos(a + half)).toFloat()
                        val y1 = cy + (outer * kotlin.math.sin(a + half)).toFloat()
                        val x2 = cx + (inner * kotlin.math.cos(a + half)).toFloat()
                        val y2 = cy + (inner * kotlin.math.sin(a + half)).toFloat()
                        val x3 = cx + (inner * kotlin.math.cos(a + step - half)).toFloat()
                        val y3 = cy + (inner * kotlin.math.sin(a + step - half)).toFloat()
                        if (first) { cog.moveTo(x0, y0); first = false } else { cog.lineTo(x0, y0) }
                        cog.lineTo(x1, y1); cog.lineTo(x2, y2); cog.lineTo(x3, y3)
                    }
                    cog.close()
                    canvas.drawPath(cog, paint)
                    canvas.drawCircle(cx, cy, 3.1f, paint)
                }
                SEARCH -> {
                    // A magnifying glass: the lens is a stroked circle and the handle a short stroke from
                    // its lower-right, the way the desktop's `U+E721` reads. Drawn with strokes so it keeps
                    // the same weight as the gear's outline at every scale.
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 2.2f
                    paint.strokeCap = Paint.Cap.ROUND
                    paint.color = colour
                    canvas.drawCircle(10.2f, 10.2f, 6.0f, paint)
                    path.moveTo(14.6f, 14.6f); path.lineTo(20.4f, 20.4f)
                    canvas.drawPath(path, paint)
                }
                CLEAR -> {
                    // An X: two strokes crossing the box corner to corner, the way the desktop's `U+E894`
                    // reads as "clear". Strokes with round caps, the same weight as the glass and the gear.
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 2.4f
                    paint.strokeCap = Paint.Cap.ROUND
                    paint.color = colour
                    path.moveTo(6f, 6f); path.lineTo(18f, 18f)
                    canvas.drawPath(path, paint)
                    path.reset()
                    path.moveTo(18f, 6f); path.lineTo(6f, 18f)
                    canvas.drawPath(path, paint)
                }
            }
            canvas.restore()
        }

        /** The head of a shuffle arrow, pointing out to the right at (`x`, `y`). */
        private fun arrowHead(canvas: Canvas, x: Float, y: Float, colour: Int, paint: Paint) {
            val head = Path()
            head.moveTo(x - 3.4f, y - 2.8f)
            head.lineTo(x, y)
            head.lineTo(x - 3.4f, y + 2.8f)
            head.close()
            paint.style = Paint.Style.FILL
            paint.color = colour
            canvas.drawPath(head, paint)
        }
    }
}

/**
 * A [Glyph] as a `Drawable`, centred in its bounds at [sizePx] pixels.
 *
 * The header's settings press is a framework `Button`, and a `Button` takes a drawable, not a `View`;
 * this wraps the drawn gear so the header's settings button carries the desktop's `U+E713` cog and not a
 * codepoint that draws a tofu box without the Windows font.
 */
class GlyphDrawable(
    private val glyph: Glyph,
    private val colour: Int,
    private val sizePx: Int,
) : Drawable() {

    override fun draw(canvas: Canvas) {
        val b = bounds
        canvas.save()
        canvas.translate(b.exactCenterX() - sizePx / 2f, b.exactCenterY() - sizePx / 2f)
        Glyph.draw(canvas, glyph, colour, sizePx.toFloat())
        canvas.restore()
    }

    // The gear rides in a framework Button as a top compound drawable. A TextView places a compound drawable
    // by its intrinsic size: the base Drawable reports its bounds (0x0 for a fresh one), so a compound
    // drawable built from this class was given a 0x0 footprint pinned to the top of the content, and the
    // gear - drawn centred in that 0x0 box - sat on the top edge, its top half clipped off the header.
    // Naming the intrinsic size the size it is drawn at gives the compound drawable a real 24-unit square,
    // so the Button's content is that square and Gravity.CENTER drops it onto the box's middle line.
    override fun getIntrinsicWidth(): Int = sizePx
    override fun getIntrinsicHeight(): Int = sizePx

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
