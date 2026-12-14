package io.github.sytaylor.monocal.core

import java.time.Instant
import java.time.ZoneId

/** Side-by-side placement for events that overlap in a day column. */
object Layout {

    class Placed(val ev: DisplayEvent, val begin: Long, val end: Long) {
        var col = 0
        var cols = 1
    }

    /**
     * @param minLen shortest span an event may occupy, so a 5 minute event still gets a tappable box.
     * Spans are clipped to [dayStart, dayEnd).
     */
    fun columns(events: List<DisplayEvent>, dayStart: Long, dayEnd: Long, minLen: Long): List<Placed> {
        val items = events
            .filter {
                val p = it.primary
                val overlaps = p.begin < dayEnd && p.end > dayStart
                val instant = p.begin >= p.end && p.begin >= dayStart && p.begin < dayEnd
                !p.allDay && (overlaps || instant)
            }
            .map {
                val b = maxOf(it.primary.begin, dayStart)
                val e = minOf(maxOf(it.primary.end, b + minLen), dayEnd)
                Placed(it, b, e)
            }
            .sortedWith(compareBy<Placed>({ it.begin }, { it.end.inv() }))

        var cluster = ArrayList<Placed>()
        var clusterEnd = Long.MIN_VALUE
        fun close() {
            val n = (cluster.maxOfOrNull { it.col } ?: 0) + 1
            for (p in cluster) p.cols = n
            cluster = ArrayList()
        }
        for (p in items) {
            if (cluster.isNotEmpty() && p.begin >= clusterEnd) close()
            // Lowest column whose last event has ended.
            val busyUntil = HashMap<Int, Long>()
            for (q in cluster) busyUntil[q.col] = maxOf(busyUntil[q.col] ?: Long.MIN_VALUE, q.end)
            var c = 0
            while ((busyUntil[c] ?: Long.MIN_VALUE) > p.begin) c++
            p.col = c
            cluster.add(p)
            clusterEnd = maxOf(clusterEnd, p.end)
        }
        if (cluster.isNotEmpty()) close()
        return items
    }

    /**
     * Where an instant sits in a day column, 0 at the top and 1 at the bottom, by the clock on the wall.
     * A plain share of the day's length would be wrong twice a year: the day the clocks change is
     * 23 or 25 hours long, and every event after the change would be drawn up to an hour off the grid.
     */
    fun dayFraction(ms: Long, dayStart: Long, dayEnd: Long, zone: ZoneId): Float {
        if (ms <= dayStart) return 0f
        if (ms >= dayEnd) return 1f
        return Instant.ofEpochMilli(ms).atZone(zone).toLocalTime().toSecondOfDay() / 86_400f
    }
}
