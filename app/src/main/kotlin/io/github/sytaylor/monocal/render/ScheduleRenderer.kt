package io.github.sytaylor.monocal.render

import android.graphics.Canvas
import io.github.sytaylor.monocal.core.DisplayEvent
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters

/** The agenda list: Google Calendar's "Schedule" view. One Row per list item. */
class ScheduleRenderer(private val look: Look) {
    private val g = look.g

    sealed class Row {
        class Month(val ym: YearMonth) : Row()
        class Week(val from: LocalDate, val to: LocalDate, val hidden: Int) : Row()
        class Event(val date: LocalDate, val ev: DisplayEvent, val showDate: Boolean, val isToday: Boolean) : Row()
        class Nothing(val date: LocalDate) : Row()
    }

    companion object {
        fun buildRows(events: List<DisplayEvent>, from: LocalDate, to: LocalDate, today: LocalDate,
                      zone: java.time.ZoneId, weekStart: DayOfWeek): List<Row> {
            val byDay = HashMap<LocalDate, MutableList<DisplayEvent>>()
            for (ev in events) {
                var d = maxOf(ev.primary.startDay(zone), from)
                val last = minOf(ev.primary.endDay(zone), to)
                while (!d.isAfter(last)) { byDay.getOrPut(d) { ArrayList() }.add(ev); d = d.plusDays(1) }
            }
            val rows = ArrayList<Row>()
            var d = from
            while (!d.isAfter(to)) {
                if (d == from || d.dayOfMonth == 1) rows.add(Row.Month(YearMonth.from(d)))
                if (d == from || d.dayOfWeek == weekStart) {
                    val end = minOf(d.with(TemporalAdjusters.nextOrSame(weekStart.minus(1))), to)
                    var hidden = 0
                    val seen = HashSet<DisplayEvent>()
                    var x = d
                    while (!x.isAfter(end)) { byDay[x]?.forEach { if (seen.add(it)) hidden += it.hiddenCount }; x = x.plusDays(1) }
                    rows.add(Row.Week(d, end, hidden))
                }
                val list = byDay[d]
                if (list == null) {
                    if (d == today) rows.add(Row.Nothing(d))
                } else {
                    val sorted = list.sortedWith(compareBy({ !(it.primary.allDay || it.primary.startDay(zone) != d) }, { it.primary.begin }))
                    for ((i, ev) in sorted.withIndex()) rows.add(Row.Event(d, ev, i == 0, d == today))
                }
                d = d.plusDays(1)
            }
            return rows
        }

        /** First row on or after the date: where "jump to today" lands. */
        fun indexOf(rows: List<Row>, date: LocalDate): Int {
            for ((i, r) in rows.withIndex()) when (r) {
                is Row.Event -> if (!r.date.isBefore(date)) return i
                is Row.Nothing -> if (!r.date.isBefore(date)) return i
                else -> {}
            }
            return maxOf(0, rows.size - 1)
        }
    }

    fun height(row: Row): Float = when (row) {
        is Row.Month -> g.dp(76)
        is Row.Week -> g.dp(34)
        is Row.Event -> maxOf(chipHeight(row) + g.dp(4), if (row.showDate) g.dp(50) else 0f)
        is Row.Nothing -> g.dp(50)
    }

    private fun chipHeight(r: Row.Event) = if (r.ev.strip) g.dp(30) else if (twoLines(r)) g.dp(52) else g.dp(36)

    private fun twoLines(r: Row.Event) = !r.ev.primary.allDay && !r.ev.strip

    fun draw(c: Canvas, row: Row, w: Float, now: Long) {
        when (row) {
            is Row.Month -> drawMonth(c, row, w)
            is Row.Week -> drawWeek(c, row, w)
            is Row.Event -> drawEvent(c, row, w, now)
            is Row.Nothing -> {
                drawDate(c, row.date, true)
                g.text(c, "Nothing planned", g.dp(72), g.baseline(g.dp(31), 14f), 14f, Theme.TEXT_FAINT)
            }
        }
    }

    private fun drawMonth(c: Canvas, row: Row.Month, w: Float) {
        val h = height(row)
        val tint = Theme.PALETTE[(row.ym.monthValue - 1) % Theme.PALETTE.size]
        g.rrect(c, g.dp(12), g.dp(8), w - g.dp(12), h - g.dp(8), g.dp(16), Theme.mix(tint, Theme.BG, 0.78f))
        val name = row.ym.month.getDisplayName(TextStyle.FULL, look.locale) + " " + row.ym.year
        g.text(c, name, g.dp(72), g.baseline(h / 2, 20f), 20f, Theme.TEXT)
    }

    private fun drawWeek(c: Canvas, row: Row.Week, w: Float) {
        val h = height(row)
        val a = row.from; val b = row.to
        val label = "${look.monthDay(a)} – ${look.monthDay(b)}"
        g.text(c, label, g.dp(72), g.baseline(h / 2, 12f), 12f, Theme.TEXT_FAINT)
        if (row.hidden > 0) {
            val t = if (row.hidden == 1) "1 duplicate hidden" else "${row.hidden} duplicates hidden"
            g.text(c, t, w - g.dp(16), g.baseline(h / 2, 12f), 12f, Theme.TEXT_FAINT, align = look.rightAlign)
        }
    }

    private fun drawDate(c: Canvas, d: LocalDate, today: Boolean) {
        val cx = g.dp(36)
        g.text(c, look.weekday(d), cx, g.dp(13), 11f, if (today) Theme.ACCENT else Theme.TEXT_DIM, align = look.center)
        val cy = g.dp(31)
        if (today) g.circle(c, cx, cy, g.dp(15), Theme.ACCENT)
        g.text(c, d.dayOfMonth.toString(), cx, g.baseline(cy, 16f), 16f, if (today) Theme.ON_ACCENT else Theme.TEXT, bold = today, align = look.center)
    }

    private fun drawEvent(c: Canvas, row: Row.Event, w: Float, now: Long) {
        if (row.showDate) drawDate(c, row.date, row.isToday)
        val ev = row.ev
        if (ev.strip) { drawStrip(c, row, w, now); return }
        val col = look.colors(ev, now)
        val l = g.dp(72); val r = w - g.dp(12); val t = g.dp(2); val b = t + chipHeight(row)
        g.rrect(c, l, t, r, b, g.dp(10), col.fill)
        if (col.outline) g.rrectStroke(c, l, t, r, b, g.dp(10), Theme.mix(look.colorOf(ev.primary.calId), Theme.BG, 0.45f), g.dp(1))
        val pad = g.dp(12)
        val dots = look.copyDots(c, ev, r - g.dp(10), (t + b) / 2, col.fill)
        val maxW = r - l - pad * 2 - dots
        if (twoLines(row)) {
            g.text(c, look.title(ev), l + pad, t + g.dp(21), 14f, col.text, bold = true, maxWidth = maxW)
            val loc = ev.primary.location.trim()
            val second = look.timeLabel(ev, row.date) + if (loc.isNotEmpty()) "  ·  $loc" else ""
            g.text(c, second, l + pad, t + g.dp(40), 12f, Theme.mix(col.text, col.fill, 0.2f), maxWidth = maxW)
        } else {
            g.text(c, look.title(ev), l + pad, g.baseline((t + b) / 2, 14f), 14f, col.text, bold = true, maxWidth = maxW)
        }
    }

    /** A side-strip event in the agenda: one quiet line with a colour bar, no filled block. */
    private fun drawStrip(c: Canvas, row: Row.Event, w: Float, now: Long) {
        val ev = row.ev
        val base = look.colorOf(ev.primary.calId)
        val past = ev.primary.end <= now
        val l = g.dp(72); val t = g.dp(2); val b = t + chipHeight(row); val cy = (t + b) / 2
        g.rrect(c, l, t + g.dp(3), l + g.dp(5), b - g.dp(3), g.dp(2.5f), Theme.mix(base, Theme.BG, if (past) 0.6f else 0.2f))
        val time = look.timeLabel(ev, row.date)
        val tw = g.measure(time, 12f)
        val right = w - g.dp(16)
        g.text(c, time, right, g.baseline(cy, 12f), 12f, Theme.TEXT_FAINT, align = look.rightAlign)
        g.text(c, look.title(ev), l + g.dp(15), g.baseline(cy, 13.5f), 13.5f, if (past) Theme.TEXT_FAINT else Theme.TEXT_DIM, maxWidth = right - tw - g.dp(12) - (l + g.dp(15)))
    }
}
