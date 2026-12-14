package io.github.sytaylor.monocal.render

import android.graphics.Canvas

/** The top bar and the + button, drawn the same way as the calendar so previews match the app. */
class ChromeRenderer(private val g: Gfx) {

    val barHeight: Float get() = g.dp(56)
    val fabSize: Float get() = g.dp(56)

    enum class Zone { MENU, TITLE, TODAY }

    fun zoneAt(x: Float, w: Float): Zone = when {
        x < g.dp(56) -> Zone.MENU
        x >= w - g.dp(64) -> Zone.TODAY
        else -> Zone.TITLE
    }

    fun drawBar(c: Canvas, w: Float, title: String, subtitle: String, dayOfMonth: Int) {
        val h = barHeight
        g.rect(c, 0f, 0f, w, h, Theme.BG)
        // menu
        val mx = g.dp(18); val my = h / 2
        for (i in -1..1) g.line(c, mx, my + i * g.dp(6), mx + g.dp(20), my + i * g.dp(6), Theme.TEXT_DIM, g.dp(2))
        // title
        val tx = g.dp(64)
        g.text(c, title, tx, g.baseline(my, 21f), 21f, Theme.TEXT)
        val tw = g.measure(title, 21f)
        if (subtitle.isNotEmpty()) g.text(c, subtitle, tx + tw + g.dp(10), g.baseline(my + g.dp(2), 12f), 12f, Theme.TEXT_FAINT, maxWidth = w - tx - tw - g.dp(90))
        // today: a little calendar page with the date on it
        val s = g.dp(22); val l = w - g.dp(40); val t = my - s / 2
        g.rrectStroke(c, l, t, l + s, t + s, g.dp(5), Theme.TEXT_DIM, g.dp(2))
        g.text(c, dayOfMonth.toString(), l + s / 2, g.baseline(my + g.dp(0.5f), 10.5f), 10.5f, Theme.TEXT_DIM, bold = true, align = android.graphics.Paint.Align.CENTER)
    }

    fun drawFab(c: Canvas, l: Float, t: Float) {
        val s = fabSize
        g.rrect(c, l, t, l + s, t + s, g.dp(16), Theme.FAB)
        val cx = l + s / 2; val cy = t + s / 2; val arm = g.dp(10)
        g.line(c, cx - arm, cy, cx + arm, cy, Theme.ACCENT, g.dp(2.5f))
        g.line(c, cx, cy - arm, cx, cy + arm, Theme.ACCENT, g.dp(2.5f))
    }
}
