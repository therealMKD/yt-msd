// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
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
package dev.ytmsd.phone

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
    GEAR;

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
                    // A ring with a gap where the arrow head sits, and the head.
                    paint.style = Paint.Style.STROKE; paint.strokeWidth = 2.2f; paint.color = colour
                    canvas.drawArc(RectF(4f, 4f, 20f, 20f), -60f, 280f, false, paint)
                    path.moveTo(15.2f, 1.6f); path.lineTo(21.4f, 5.4f); path.lineTo(14.4f, 8.6f); path.close()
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
                    // any background the way the desktop's gear reads on its pane.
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
                    for (i in 0 until teeth) {
                        val a = i * step
                        cog.lineTo(cx + (outer * kotlin.math.cos(a - half)).toFloat(), cy + (outer * kotlin.math.sin(a - half)).toFloat())
                        cog.lineTo(cx + (outer * kotlin.math.cos(a + half)).toFloat(), cy + (outer * kotlin.math.sin(a + half)).toFloat())
                        cog.lineTo(cx + (inner * kotlin.math.cos(a + half)).toFloat(), cy + (inner * kotlin.math.sin(a + half)).toFloat())
                        cog.lineTo(cx + (inner * kotlin.math.cos(a + step - half)).toFloat(), cy + (inner * kotlin.math.sin(a + step - half)).toFloat())
                    }
                    cog.close()
                    canvas.drawPath(cog, paint)
                    canvas.drawCircle(cx, cy, 3.1f, paint)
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

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
