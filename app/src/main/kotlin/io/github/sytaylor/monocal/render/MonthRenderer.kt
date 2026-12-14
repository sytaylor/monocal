package io.github.sytaylor.monocal.render

import android.graphics.Canvas
import android.graphics.RectF
import io.github.sytaylor.monocal.core.DisplayEvent
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters

/** Month grid: six weeks, event chips stacked in each day cell. */
class MonthRenderer(private val look: Look) {
    private val g = look.g

    class Cell(val rect: RectF, val date: LocalDate)

    val cells = ArrayList<Cell>()

    fun firstCell(ym: YearMonth, weekStart: DayOfWeek = look.weekStart): LocalDate =
        ym.atDay(1).with(TemporalAdjusters.previousOrSame(weekStart))

    fun draw(c: Canvas, w: Float, h: Float, ym: YearMonth, events: List<DisplayEvent>, today: LocalDate, now: Long,
             weekStart: DayOfWeek = look.weekStart) {
        cells.clear()
        val head = g.dp(28)
        val colW = w / 7
        val rowH = (h - head) / 6
        val first = firstCell(ym, weekStart)

        for (i in 0 until 7) {
            val d = first.plusDays(i.toLong())
            g.text(c, d.dayOfWeek.getDisplayName(TextStyle.NARROW, look.locale), i * colW + colW / 2, g.baseline(head / 2, 11f), 11f, Theme.TEXT_DIM, align = look.center)
        }

        val byDay = HashMap<LocalDate, MutableList<DisplayEvent>>()
        val last = first.plusDays(41)
        for (ev in events) {
            var d = maxOf(ev.primary.startDay(look.zone), first)
            val end = minOf(ev.primary.endDay(look.zone), last)
            while (!d.isAfter(end)) { byDay.getOrPut(d) { ArrayList() }.add(ev); d = d.plusDays(1) }
        }

        val chipH = g.dp(16); val gap = g.dp(2); val top = g.dp(30)
        val fit = maxOf(0, ((rowH - top - g.dp(2)) / (chipH + gap)).toInt())
        for (row in 0 until 6) {
            val y0 = head + row * rowH
            g.line(c, 0f, y0, w, y0, Theme.LINE, g.dp(1))
            for (i in 0 until 7) {
                val d = first.plusDays((row * 7 + i).toLong())
                val x0 = i * colW
                cells.add(Cell(RectF(x0, y0, x0 + colW, y0 + rowH), d))
                val inMonth = YearMonth.from(d) == ym
                val cx = x0 + colW / 2; val cy = y0 + g.dp(15)
                if (d == today) g.circle(c, cx, cy, g.dp(11), Theme.ACCENT)
                g.text(c, d.dayOfMonth.toString(), cx, g.baseline(cy, 12f), 12f,
                    if (d == today) Theme.ON_ACCENT else if (inMonth) Theme.TEXT else Theme.TEXT_FAINT, bold = d == today, align = look.center)

                val list = (byDay[d] ?: continue).sortedWith(compareBy({ it.strip }, { !it.primary.allDay }, { it.primary.begin }))
                if (fit == 0) {
                    // Landscape or split screen: no room for a chip. A dot per event beside the date, so a busy day never looks free.
                    for ((n, ev) in list.take(3).withIndex()) g.circle(c, cx + g.dp(15) + n * g.dp(7), cy, g.dp(2.5f), look.colors(ev, now).fill)
                    continue
                }
                var y = y0 + top
                for ((n, ev) in list.withIndex()) {
                    if (n >= fit) break
                    if (n == fit - 1 && list.size > fit) {
                        g.text(c, "+${list.size - n}", x0 + g.dp(5), g.baseline(y + chipH / 2, 10.5f), 10.5f, Theme.TEXT_DIM, bold = true)
                        break
                    }
                    val col = look.colors(ev, now)
                    val fill = if (ev.strip) Theme.mix(col.fill, Theme.BG, 0.6f) else if (inMonth) col.fill else Theme.mix(col.fill, Theme.BG, 0.5f)
                    g.rrect(c, x0 + g.dp(1.5f), y, x0 + colW - g.dp(1.5f), y + chipH, g.dp(4), fill)
                    g.text(c, look.title(ev), x0 + g.dp(4.5f), g.baseline(y + chipH / 2, 10.5f), 10.5f, if (ev.strip) Theme.TEXT_DIM else col.text, bold = true, maxWidth = colW - g.dp(7))
                    y += chipH + gap
                }
            }
        }
    }

    fun hit(x: Float, y: Float): LocalDate? = cells.firstOrNull { it.rect.contains(x, y) }?.date
}
