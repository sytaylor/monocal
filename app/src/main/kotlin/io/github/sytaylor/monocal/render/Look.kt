package io.github.sytaylor.monocal.render

import android.graphics.Canvas
import android.graphics.Paint
import io.github.sytaylor.monocal.core.DisplayEvent
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

/** Shared drawing context: how an event looks is decided here, once, for every view. */
class Look(
    val g: Gfx,
    val zone: ZoneId,
    val is24h: Boolean,
    /** Colour for a calendar id. */
    var colorOf: (Long) -> Int,
    /** Show a dot per extra calendar an event lives in. */
    var showCopies: Boolean = true,
    val locale: Locale = Locale.getDefault(),
    /** Monday in most of the world, Sunday in the US, Saturday in parts of the Middle East. Taken from the phone's region. */
    val weekStart: DayOfWeek = WeekFields.of(locale).firstDayOfWeek,
    /**
     * How this region writes a date: "Monday 14 December" or "Monday, December 14". The app asks
     * Android for these (see [io.github.sytaylor.monocal.data.Snapshot.look]). The defaults serve the desktop preview.
     */
    fullDayPattern: String = "EEEE d MMMM",
    monthDayPattern: String = "d MMM",
) {
    private val fFullDay = DateTimeFormatter.ofPattern(fullDayPattern, locale)
    private val fMonthDay = DateTimeFormatter.ofPattern(monthDayPattern, locale)

    fun fullDay(d: LocalDate): String = fFullDay.format(d)
    fun monthDay(d: LocalDate): String = fMonthDay.format(d)

    private val f24 = DateTimeFormatter.ofPattern("HH:mm", locale)
    private val f12 = DateTimeFormatter.ofPattern("h:mm a", locale)
    private val f12short = DateTimeFormatter.ofPattern("h a", locale)

    fun time(ms: Long): String {
        val t = Instant.ofEpochMilli(ms).atZone(zone).toLocalTime()
        return if (is24h) f24.format(t) else if (t.minute == 0) f12short.format(t) else f12.format(t)
    }

    /** The label beside an hour line. The morning and afternoon markers come from the locale, not from English. */
    fun hourLabel(h: Int): String = (if (is24h) f24 else f12short).format(java.time.LocalTime.of(h % 24, 0))

    fun weekday(d: LocalDate): String = d.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)

    /** Time line for an event as it appears on one day. */
    fun timeLabel(ev: DisplayEvent, day: LocalDate): String {
        val p = ev.primary
        if (p.allDay) return ""
        val first = p.startDay(zone); val last = p.endDay(zone)
        return when {
            first == last -> "${time(p.begin)} – ${time(p.end)}"
            day == first -> "${time(p.begin)} →"
            day == last -> "→ ${time(p.end)}"
            else -> "All day"
        }
    }

    class Colors(val fill: Int, val text: Int, val outline: Boolean)

    fun colors(ev: DisplayEvent, now: Long): Colors {
        val base = colorOf(ev.primary.calId)
        // An all-day event is stored as midnight to midnight UTC. Judge it by the local date, or it
        // greys out at four in the afternoon in California and stays lit until late morning in Sydney.
        val past = if (ev.primary.allDay) ev.primary.endDay(zone).isBefore(Instant.ofEpochMilli(now).atZone(zone).toLocalDate()) else ev.primary.end <= now
        if (ev.isLoneHold) return Colors(Theme.mix(base, Theme.BG, 0.82f), Theme.mix(base, Theme.TEXT, 0.5f), true)
        val fill = if (past) Theme.mix(base, Theme.BG, 0.55f) else base
        val text = if (past) Theme.mix(Theme.onColor(base), fill, 0.25f) else Theme.onColor(base)
        return Colors(fill, text, false)
    }

    /** Dots for the other calendars holding this event. Returns the width used. */
    fun copyDots(c: Canvas, ev: DisplayEvent, right: Float, cy: Float, ringColor: Int, max: Int = 4): Float {
        if (!showCopies) return 0f
        val others = ev.calIds.drop(1).take(max)
        if (others.isEmpty()) return 0f
        val r = g.dp(4.5f); val step = g.dp(7f)
        var x = right - r
        for (id in others.reversed()) {
            g.circle(c, x, cy, r, colorOf(id))
            g.ring(c, x, cy, r, ringColor, g.dp(1.25f))
            x -= step
        }
        return (others.size - 1) * step + 2 * r + g.dp(6f)
    }

    fun title(ev: DisplayEvent): String = ev.primary.title.ifBlank { "(No title)" }

    val left: Paint.Align get() = Paint.Align.LEFT
    val center: Paint.Align get() = Paint.Align.CENTER
    val rightAlign: Paint.Align get() = Paint.Align.RIGHT
}
