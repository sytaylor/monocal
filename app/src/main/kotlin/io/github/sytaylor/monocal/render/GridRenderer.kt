package io.github.sytaylor.monocal.render

import android.graphics.Canvas
import android.graphics.RectF
import io.github.sytaylor.monocal.core.DisplayEvent
import io.github.sytaylor.monocal.core.Layout
import java.time.LocalDate

/** Day, 3-day and week views: an hour grid with events placed side by side where they overlap. */
class GridRenderer(private val look: Look) {
    private val g = look.g

    class Hit(val rect: RectF, val ev: DisplayEvent)

    /** Filled on every draw, in view coordinates. The view uses it to answer taps. */
    val hits = ArrayList<Hit>()

    /** The "+2" shown when a day has more all-day events than fit. Tapping one lists that day in full. */
    class More(val rect: RectF, val day: LocalDate)
    val more = ArrayList<More>()
    var headerHeight = 0f
        private set

    val hourHeight: Float get() = g.dp(56)
    val contentHeight: Float get() = hourHeight * 24
    private val gutter: Float get() = g.dp(52)
    private val allDayRow: Float get() = g.dp(24)

    /** Height of the fixed header for these days. Needed before drawing, to bound scrolling. */
    fun measureHeader(days: List<LocalDate>, events: List<DisplayEvent>): Float {
        val rows = days.maxOfOrNull { d -> minOf(allDay(events, d).size, 3) } ?: 0
        return g.dp(62) + if (rows > 0) rows * allDayRow + g.dp(6) else 0f
    }

    private fun allDay(events: List<DisplayEvent>, d: LocalDate) =
        events.filter { it.primary.allDay && !d.isBefore(it.primary.startDay(look.zone)) && !d.isAfter(it.primary.endDay(look.zone)) }

    fun draw(c: Canvas, w: Float, h: Float, days: List<LocalDate>, events: List<DisplayEvent>, scrollY: Float, today: LocalDate, now: Long) {
        hits.clear()
        more.clear()
        headerHeight = measureHeader(days, events)
        val colW = (w - gutter) / days.size

        // ---- body ----
        c.save()
        c.clipRect(0f, headerHeight, w, h)
        val top = headerHeight - scrollY
        for (hr in 0..24) {
            val y = top + hr * hourHeight
            if (y < headerHeight - g.dp(8) || y > h + g.dp(8)) continue
            g.line(c, gutter - g.dp(6), y, w, y, Theme.LINE, g.dp(1))
            if (hr in 1..23) g.text(c, look.hourLabel(hr), gutter - g.dp(10), g.baseline(y, 10.5f), 10.5f, Theme.TEXT_FAINT, align = look.rightAlign)
        }
        for ((i, d) in days.withIndex()) {
            val x0 = gutter + i * colW
            if (i > 0) g.line(c, x0, headerHeight, x0, h, Theme.LINE, g.dp(1))
            val dayStart = d.atStartOfDay(look.zone).toInstant().toEpochMilli()
            val dayEnd = d.plusDays(1).atStartOfDay(look.zone).toInstant().toEpochMilli()
            // Place by the clock on the wall, so the day the clocks change still lines up with the hour labels.
            fun y(ms: Long): Float = top + Layout.dayFraction(ms, dayStart, dayEnd, look.zone) * contentHeight
            // Side strips first: background blocks get a slim bar at the left edge of the day,
            // and real meetings share what is left of the column.
            val strips = Layout.columns(events.filter { it.strip }, dayStart, dayEnd, 25 * 60_000L)
            val stripW = when { colW >= g.dp(200) -> g.dp(20); colW >= g.dp(90) -> g.dp(14); else -> g.dp(5) }
            val stripStep = stripW + g.dp(2)
            val reserved = ((strips.maxOfOrNull { it.col } ?: -1) + 1) * stripStep
            for (p in strips) {
                val l = x0 + g.dp(1.5f) + p.col * stripStep
                val r = l + stripW
                val t = y(p.begin)
                val b = maxOf(y(p.end) - g.dp(1.5f), t + g.dp(10))
                if (b < headerHeight || t > h) continue
                val base = look.colorOf(p.ev.primary.calId)
                val past = p.ev.primary.end <= now
                g.rrect(c, l, t, r, b, minOf(stripW / 2, g.dp(5)), Theme.mix(base, Theme.BG, if (past) 0.72f else 0.5f))
                hits.add(Hit(RectF(l - g.dp(2), maxOf(t, headerHeight), r + g.dp(6), b), p.ev))
                if (stripW >= g.dp(14) && b - t > g.dp(44)) {
                    // Title runs down the bar. It stays in view while the block scrolls past the header.
                    val size = if (stripW >= g.dp(20)) 11f else 9.5f
                    val startY = maxOf(t, headerHeight) + g.dp(6)
                    c.save()
                    c.clipRect(l, t, r, b)
                    c.translate((l + r) / 2, startY)
                    c.rotate(90f)
                    g.text(c, look.title(p.ev), 0f, g.baseline(0f, size), size, Theme.mix(base, Theme.TEXT, if (past) 0.45f else 0.75f), bold = true, maxWidth = b - startY - g.dp(6))
                    c.restore()
                }
            }
            val placed = Layout.columns(events.filter { !it.strip }, dayStart, dayEnd, 25 * 60_000L)
            for (p in placed) {
                val slot = (colW - reserved - g.dp(3)) / p.cols
                val l = x0 + reserved + g.dp(1) + p.col * slot
                val r = l + slot - g.dp(1.5f)
                val t = y(p.begin)
                val b = maxOf(y(p.end) - g.dp(1.5f), t + g.dp(10))
                if (b < headerHeight || t > h) continue
                val col = look.colors(p.ev, now)
                g.rrect(c, l, t, r, b, g.dp(6), col.fill)
                if (col.outline) g.rrectStroke(c, l, t, r, b, g.dp(6), Theme.mix(look.colorOf(p.ev.primary.calId), Theme.BG, 0.45f), g.dp(1))
                hits.add(Hit(RectF(l, maxOf(t, headerHeight), r, b), p.ev))
                val pad = g.dp(6)
                if (r - l < g.dp(18)) continue
                c.save()
                c.clipRect(l, t, r, b)
                val tall = b - t >= g.dp(38)
                val dots = if (tall && r - l > g.dp(90)) look.copyDots(c, p.ev, r - g.dp(6), t + g.dp(12), col.fill, 3) else 0f
                g.text(c, look.title(p.ev), l + pad, t + g.dp(15), 12f, col.text, bold = true, maxWidth = r - l - pad * 2 - dots)
                if (tall) g.text(c, look.timeLabel(p.ev, d), l + pad, t + g.dp(30), 11f, Theme.mix(col.text, col.fill, 0.2f), maxWidth = r - l - pad * 2)
                c.restore()
            }
            if (d == today) {
                val line = y(now)
                g.line(c, x0, line, x0 + colW, line, Theme.NOW, g.dp(2))
                g.circle(c, x0, line, g.dp(5), Theme.NOW)
            }
        }
        c.restore()

        // ---- header ----
        g.rect(c, 0f, 0f, w, headerHeight, Theme.BG)
        for ((i, d) in days.withIndex()) {
            val x0 = gutter + i * colW
            val cx = if (days.size == 1) g.dp(26) else x0 + colW / 2
            val isToday = d == today
            g.text(c, look.weekday(d), cx, g.dp(18), 11f, if (isToday) Theme.ACCENT else Theme.TEXT_DIM, align = look.center)
            val cy = g.dp(40)
            if (isToday) g.circle(c, cx, cy, g.dp(16), Theme.ACCENT)
            g.text(c, d.dayOfMonth.toString(), cx, g.baseline(cy, 18f), 18f, if (isToday) Theme.ON_ACCENT else Theme.TEXT, bold = isToday, align = look.center)

            val list = allDay(events, d)
            var y = g.dp(62)
            for ((n, ev) in list.withIndex()) {
                if (n == 2 && list.size > 3) {
                    g.text(c, "+${list.size - 2}", x0 + g.dp(6), g.baseline(y + allDayRow / 2 - g.dp(1), 11f), 11f, Theme.TEXT_DIM)
                    more.add(More(RectF(x0, y, x0 + colW, y + allDayRow), d))
                    break
                }
                val col = look.colors(ev, now)
                val l = x0 + g.dp(1); val r = x0 + colW - g.dp(2); val b = y + allDayRow - g.dp(2)
                g.rrect(c, l, y, r, b, g.dp(5), col.fill)
                hits.add(Hit(RectF(l, y, r, b), ev))
                g.text(c, look.title(ev), l + g.dp(6), g.baseline((y + b) / 2, 11.5f), 11.5f, col.text, bold = true, maxWidth = r - l - g.dp(10))
                y += allDayRow
            }
        }
        g.line(c, 0f, headerHeight, w, headerHeight, Theme.LINE, g.dp(1))
    }

    /** Scroll offset that puts this hour at the top of the body. */
    fun scrollFor(hour: Float, viewHeight: Float): Float =
        (hour * hourHeight).coerceIn(0f, maxOf(0f, contentHeight - (viewHeight - headerHeight)))

    fun hit(x: Float, y: Float): DisplayEvent? = hits.lastOrNull { it.rect.contains(x, y) }?.ev

    fun moreAt(x: Float, y: Float): LocalDate? = more.firstOrNull { it.rect.contains(x, y) }?.day
}
