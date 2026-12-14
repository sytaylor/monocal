package io.github.sytaylor.monocal.render

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface

/**
 * Everything on screen is drawn through this class, against a small slice of android.graphics.
 * Keeping the slice small is what lets tools/preview render real screenshots on a desktop JVM.
 */
object Theme {
    const val BG = 0xFF131314.toInt()
    const val SURFACE = 0xFF1E1F20.toInt()
    const val SURFACE_HI = 0xFF2A2B2D.toInt()
    const val TEXT = 0xFFE3E3E3.toInt()
    const val TEXT_DIM = 0xFFC4C7C5.toInt()
    const val TEXT_FAINT = 0xFF8E918F.toInt()
    const val LINE = 0xFF333537.toInt()
    const val ACCENT = 0xFFA8C7FA.toInt()
    const val ON_ACCENT = 0xFF062E6F.toInt()
    const val NOW = 0xFFEA4335.toInt()
    const val FAB = 0xFF1F3760.toInt()

    /** Google Calendar's event colours, in the order we hand them out when accounts clash. */
    val PALETTE = intArrayOf(
        0xFF039BE5.toInt(), 0xFF8E24AA.toInt(), 0xFF33B679.toInt(), 0xFFF4511E.toInt(), 0xFFF6BF26.toInt(), 0xFFE67C73.toInt(),
        0xFF7986CB.toInt(), 0xFF0B8043.toInt(), 0xFFD50000.toInt(), 0xFF3F51B5.toInt(), 0xFF616161.toInt(),
    )
    val PALETTE_NAMES = arrayOf("Peacock", "Grape", "Sage", "Tangerine", "Banana", "Flamingo", "Lavender", "Basil", "Tomato", "Blueberry", "Graphite")

    fun luminance(c: Int): Float {
        val r = (c shr 16 and 0xFF) / 255f; val g = (c shr 8 and 0xFF) / 255f; val b = (c and 0xFF) / 255f
        return 0.299f * r + 0.587f * g + 0.114f * b
    }

    fun onColor(c: Int): Int = if (luminance(c) > 0.6f) 0xFF1B1B1F.toInt() else 0xFFFFFFFF.toInt()

    /** t = 0 gives a, t = 1 gives b. */
    fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int): Int {
            val x = a shr shift and 0xFF; val y = b shr shift and 0xFF
            return (x + (y - x) * t + 0.5f).toInt() and 0xFF
        }
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}

class Gfx(val density: Float, fontScale: Float = 1f) {
    /**
     * The boxes on screen are fixed sizes, so text may only grow so far before it spills out of
     * them. Larger system font settings are honoured up to this point and no further.
     */
    val fontScale: Float = fontScale.coerceIn(0.85f, 1.3f)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val path = Path()
    private val regular: Typeface = Typeface.DEFAULT
    private val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    init {
        fill.style = Paint.Style.FILL
        stroke.style = Paint.Style.STROKE
    }

    fun dp(v: Float): Float = v * density
    fun dp(v: Int): Float = v * density

    fun rect(c: Canvas, l: Float, t: Float, r: Float, b: Float, color: Int) {
        fill.color = color
        c.drawRect(l, t, r, b, fill)
    }

    fun rrect(c: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) {
        fill.color = color
        rect.set(l, t, r, b)
        c.drawRoundRect(rect, radius, radius, fill)
    }

    fun rrectStroke(c: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int, width: Float) {
        stroke.color = color
        stroke.strokeWidth = width
        rect.set(l + width / 2, t + width / 2, r - width / 2, b - width / 2)
        c.drawRoundRect(rect, radius, radius, stroke)
    }

    fun circle(c: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        fill.color = color
        c.drawCircle(cx, cy, r, fill)
    }

    fun ring(c: Canvas, cx: Float, cy: Float, r: Float, color: Int, width: Float) {
        stroke.color = color
        stroke.strokeWidth = width
        c.drawCircle(cx, cy, r, stroke)
    }

    fun line(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, color: Int, width: Float) {
        stroke.color = color
        stroke.strokeWidth = width
        c.drawLine(x1, y1, x2, y2, stroke)
    }

    fun triangle(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float, color: Int) {
        fill.color = color
        path.reset()
        path.moveTo(x1, y1); path.lineTo(x2, y2); path.lineTo(x3, y3); path.close()
        c.drawPath(path, fill)
    }

    private fun setText(sizeSp: Float, color: Int, bold: Boolean, align: Paint.Align) {
        text.textSize = sizeSp * density * fontScale
        text.color = color
        text.typeface = if (bold) medium else regular
        text.textAlign = align
    }

    fun measure(s: String, sizeSp: Float, bold: Boolean = false): Float {
        setText(sizeSp, 0, bold, Paint.Align.LEFT)
        return text.measureText(s)
    }

    /** Draws one line, cut with an ellipsis if it would pass maxWidth. y is the baseline. */
    fun text(c: Canvas, s: String, x: Float, y: Float, sizeSp: Float, color: Int, bold: Boolean = false,
             align: Paint.Align = Paint.Align.LEFT, maxWidth: Float = Float.MAX_VALUE) {
        setText(sizeSp, color, bold, align)
        c.drawText(fit(s, maxWidth), x, y, text)
    }

    /** Baseline that centres text of this size on cy. */
    fun baseline(cy: Float, sizeSp: Float): Float {
        setText(sizeSp, 0, false, Paint.Align.LEFT)
        return cy - (text.ascent() + text.descent()) / 2
    }

    private fun fit(s: String, maxWidth: Float): String {
        if (maxWidth == Float.MAX_VALUE || text.measureText(s) <= maxWidth) return s
        if (maxWidth <= 0f) return ""
        var lo = 0; var hi = s.length
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (text.measureText(s.substring(0, mid) + "…") <= maxWidth) lo = mid else hi = mid - 1
        }
        // Never cut an emoji or other paired character in half.
        if (lo > 0 && Character.isHighSurrogate(s[lo - 1])) lo--
        return if (lo == 0) "" else s.substring(0, lo).trimEnd() + "…"
    }
}
