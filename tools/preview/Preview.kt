import android.graphics.Canvas
import io.github.sytaylor.monocal.core.Cal
import io.github.sytaylor.monocal.core.Dedupe
import io.github.sytaylor.monocal.core.DisplayEvent
import io.github.sytaylor.monocal.core.Instance
import io.github.sytaylor.monocal.core.Rsvp
import io.github.sytaylor.monocal.core.Strips
import io.github.sytaylor.monocal.render.ChromeRenderer
import io.github.sytaylor.monocal.render.Gfx
import io.github.sytaylor.monocal.render.GridRenderer
import io.github.sytaylor.monocal.render.Look
import io.github.sytaylor.monocal.render.MonthRenderer
import io.github.sytaylor.monocal.render.ScheduleRenderer
import io.github.sytaylor.monocal.render.Theme
import java.awt.image.BufferedImage
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.TextStyle
import java.util.Locale
import javax.imageio.ImageIO

/**
 * Renders the app's real drawing code to PNG on a desktop JVM. No emulator, no device.
 * Every name, place and meeting below is invented. The data has the shape of the problem:
 * one invite landing on several addresses, and a sync tool writing holds into the work calendar.
 */

private val ZONE: ZoneId = ZoneId.of("UTC")
private val TODAY: LocalDate = LocalDate.of(2026, 12, 14)
private val NOW: Long = LocalDateTime.of(TODAY, LocalTime.of(10, 20)).atZone(ZONE).toInstant().toEpochMilli()

// An invented person with a day job, some freelance work, a club committee, and two personal accounts.
private const val WORK = 1L; private const val SHARED = 2L; private const val CLUB = 3L; private const val HOME = 4L; private const val FREELANCE = 5L
private val CALS = listOf(
    Cal(WORK, "you@work.example", "Work", Theme.PALETTE[0]),
    Cal(FREELANCE, "you@freelance.example", "Freelance", Theme.PALETTE[4]),
    Cal(CLUB, "you@club.example", "Club", Theme.PALETTE[2]),
    Cal(SHARED, "shared@home.example", "Shared", Theme.PALETTE[3]),
    Cal(HOME, "you@home.example", "Home", Theme.PALETTE[1]),
)
private val ORDER = CALS.map { it.id }
private const val HOLD = "<i>This event was created by <a href=\"https://app.reclaim.ai/signup\">Reclaim</a>.</i>"

private var nextId = 1L
private val all = ArrayList<Instance>()

private fun at(day: Int, hm: String): Long = LocalDateTime.of(TODAY.plusDays(day.toLong()), LocalTime.parse(hm)).atZone(ZONE).toInstant().toEpochMilli()

/** One commitment, copied into each listed calendar, plus a hold in WORK when held = true. */
private fun meet(day: Int, a: String, b: String, title: String, cals: List<Long>, where: String = "", held: Boolean = false, holdTitle: String = "Meeting") {
    val id = "g${nextId}"
    for (c in cals) all.add(Instance(nextId++, c, title, at(day, a), at(day, b), location = where, syncId = id, rsvp = Rsvp.ACCEPTED))
    if (held) all.add(Instance(nextId++, WORK, holdTitle, at(day, a), at(day, b), description = HOLD))
}

private fun allDay(day: Int, days: Int, title: String, cal: Long) {
    val b = TODAY.plusDays(day.toLong()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    all.add(Instance(nextId++, cal, title, b, b + days * 86_400_000L, allDay = true))
}

private fun seed() {
    allDay(-2, 21, "Office closed", HOME)
    allDay(3, 1, "Invoices due", SHARED)
    for (d in listOf(0, 1, 2, 3, 4, 7, 8, 9)) {
        meet(d, "08:00", "08:30", "Commute", listOf(HOME, SHARED), held = false)
        meet(d, "12:00", "13:00", "Gym", listOf(WORK))
    }
    // Background blocks worth seeing, but slim.
    for (d in 0..3) meet(d, "09:00", "15:00", "On call", listOf(SHARED), "Remote", held = true)
    meet(0, "15:00", "17:30", "Focus time", listOf(SHARED), held = true)
    meet(1, "15:00", "18:00", "Focus time", listOf(SHARED, HOME), held = true)
    // Monday
    meet(0, "09:00", "09:30", "Weekly planning", listOf(FREELANCE, SHARED), held = true)
    meet(0, "10:30", "12:00", "Quarterly review", listOf(SHARED, HOME, FREELANCE), "Room 2", held = true, holdTitle = "Personal Commitment")
    meet(0, "13:00", "14:00", "Write-up", listOf(WORK))
    meet(0, "14:00", "14:30", "Committee check-in", listOf(CLUB), held = true)
    meet(0, "14:30", "15:30", "Client workshop", listOf(SHARED, FREELANCE), "Google Meet", held = true)
    meet(0, "15:30", "16:15", "Release review", listOf(WORK), "Room 4")
    meet(0, "17:30", "19:00", "Dinner with Sam", listOf(HOME), "Station Road", held = true, holdTitle = "Personal Commitment")
    // Tuesday
    meet(1, "10:00", "11:00", "Train to client", listOf(SHARED), held = true, holdTitle = "Travel")
    meet(1, "13:30", "14:00", "Design standup", listOf(SHARED, FREELANCE), held = true)
    meet(1, "14:00", "14:30", "Mentoring 1:1", listOf(FREELANCE, SHARED), held = true)
    meet(1, "15:00", "16:00", "Migration update", listOf(WORK), "Room 1")
    meet(1, "16:30", "17:00", "Intro call", listOf(WORK, HOME), "Google Meet")
    meet(1, "17:30", "18:00", "Support handover", listOf(WORK))
    // Wednesday on
    meet(2, "09:30", "10:30", "Workshop rehearsal", listOf(SHARED, FREELANCE, HOME), "Room B", held = true)
    meet(2, "11:00", "11:45", "Fundraising call", listOf(CLUB, SHARED), held = true)
    meet(2, "14:00", "15:00", "Product council", listOf(WORK))
    meet(2, "16:00", "16:30", "Dentist", listOf(HOME), held = true, holdTitle = "Personal Commitment")
    meet(3, "09:00", "10:00", "Hall booking visit", listOf(CLUB), "Community hall", held = true)
    meet(3, "10:30", "11:30", "Advisory session", listOf(FREELANCE, SHARED), held = true)
    meet(3, "15:00", "15:45", "Roadmap review", listOf(WORK))
    meet(4, "10:00", "10:30", "Team retro", listOf(WORK))
    meet(4, "11:00", "12:00", "Talk prep", listOf(CLUB, HOME), held = true)
    meet(4, "15:00", "17:00", "Choir practice", listOf(HOME), "Community hall", held = true, holdTitle = "Personal Commitment")
    meet(7, "09:00", "09:30", "Weekly planning", listOf(FREELANCE, SHARED), held = true)
    meet(7, "14:00", "15:00", "Budget prep", listOf(FREELANCE), held = true)
    meet(8, "11:00", "12:00", "Year-end wrap", listOf(WORK, SHARED, FREELANCE, CLUB))
    meet(9, "18:00", "21:00", "Team dinner", listOf(WORK, HOME), "Town centre")
    all.add(Instance(nextId++, WORK, "Meeting", at(3, "13:00"), at(3, "13:30"), description = HOLD)) // source calendar not on this phone
}

private const val W = 1080
private const val H = 2280
private const val D = 2.75f

private class Screen(fold: Boolean) {
    val img = BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB)
    val c = Canvas(img)
    val g = Gfx(D)
    // The language and the first day of the week are fixed here so the pictures do not depend on the machine that renders them.
    val look = Look(g, ZONE, true, { id -> CALS.first { it.id == id }.color }, locale = Locale.ENGLISH, weekStart = DayOfWeek.MONDAY)
    val chrome = ChromeRenderer(g)
    val events: List<DisplayEvent> = Dedupe.run(all,
        if (fold) Dedupe.Options(strip = Strips.matcher(listOf("focus time", "on call", "commute"), emptySet()))
        else Dedupe.Options(mergeLookalikes = false, foldHolds = false),
        rank = { ORDER.indexOf(it.calId) }).let { list ->
        // "Before" is every entry as the calendar store holds it: one per calendar, holds included.
        if (fold) list else list.flatMap { e -> e.copies.map { DisplayEvent(it, listOf(it), emptyList()) } }
            .sortedWith(compareBy({ it.primary.begin }, { ORDER.indexOf(it.primary.calId) }))
    }
    val top: Float

    init {
        c.drawColor(Theme.BG)
        // status bar mock
        g.text(c, "10:20", g.dp(24), g.baseline(g.dp(18), 13f), 13f, Theme.TEXT, bold = true)
        top = g.dp(36)
    }

    fun bar(title: String, sub: String = "") {
        c.save(); c.translate(0f, top); chrome.drawBar(c, W.toFloat(), title, sub, TODAY.dayOfMonth); c.restore()
    }

    fun body(draw: (w: Float, h: Float) -> Unit) {
        val y = top + chrome.barHeight
        c.save(); c.translate(0f, y); c.clipRect(0f, 0f, W.toFloat(), H - y); draw(W.toFloat(), H - y); c.restore()
        chrome.drawFab(c, W - g.dp(16) - chrome.fabSize, H - g.dp(28) - chrome.fabSize)
    }

    fun save(name: String) { ImageIO.write(img, "png", File(name)); println("wrote $name") }
}

private fun schedule(fold: Boolean): Screen {
    val s = Screen(fold)
    val r = ScheduleRenderer(s.look)
    val rows = ScheduleRenderer.buildRows(s.events, TODAY, TODAY.plusDays(20), TODAY, ZONE, DayOfWeek.MONDAY)
    s.bar("December")
    s.body { w, h ->
        var y = 0f
        for (row in rows) {
            if (y > h) break
            s.c.save(); s.c.translate(0f, y); r.draw(s.c, row, w, NOW); s.c.restore()
            y += r.height(row)
        }
    }
    return s
}

private fun grid(days: Int, start: LocalDate, name: String) {
    val s = Screen(true)
    val r = GridRenderer(s.look)
    val list = (0 until days).map { start.plusDays(it.toLong()) }
    s.bar("December")
    s.body { w, h ->
        r.measureHeader(list, s.events)
        r.draw(s.c, w, h, list, s.events, 0f, TODAY, NOW)
        val scroll = r.scrollFor(7.4f, h)
        s.c.drawColor(Theme.BG)
        r.draw(s.c, w, h, list, s.events, scroll, TODAY, NOW)
    }
    s.save(name)
}

private fun month() {
    val s = Screen(true)
    val r = MonthRenderer(s.look)
    s.bar(YearMonth.from(TODAY).month.getDisplayName(TextStyle.FULL, Locale.ENGLISH))
    s.body { w, h -> r.draw(s.c, w, h - s.g.dp(8), YearMonth.from(TODAY), s.events, TODAY, NOW) }
    s.save("month.png")
}

private fun beforeAfter(before: Screen, after: Screen) {
    val pad = 60; val head = 200
    val out = BufferedImage(W * 2 + pad * 3, H + head + pad, BufferedImage.TYPE_INT_ARGB)
    val c = Canvas(out)
    val g = Gfx(D)
    c.drawColor(0xFF0B0B0C.toInt())
    val raw = before.events.count { it.primary.startDay(ZONE) == TODAY || (it.primary.allDay && !it.primary.startDay(ZONE).isAfter(TODAY) && !it.primary.endDay(ZONE).isBefore(TODAY)) }
    val folded = after.events.count { it.primary.startDay(ZONE) == TODAY || (it.primary.allDay && !it.primary.startDay(ZONE).isAfter(TODAY) && !it.primary.endDay(ZONE).isBefore(TODAY)) }
    g.text(c, "Five accounts, nothing folded", pad.toFloat(), 95f, 17f, Theme.TEXT, bold = true)
    g.text(c, "Monday shows $raw entries", pad.toFloat(), 155f, 13f, Theme.TEXT_FAINT)
    g.text(c, "Same calendars, duplicates folded", (W + pad * 2).toFloat(), 95f, 17f, Theme.TEXT, bold = true)
    g.text(c, "Monday shows $folded. Nothing deleted.", (W + pad * 2).toFloat(), 155f, 13f, Theme.TEXT_FAINT)
    val gr = out.createGraphics()
    gr.drawImage(before.img, pad, head, null)
    gr.drawImage(after.img, W + pad * 2, head, null)
    gr.dispose()
    ImageIO.write(out, "png", File("before-after.png")); println("wrote before-after.png ($raw -> $folded)")
}

fun main() {
    seed()
    val before = schedule(false)
    val after = schedule(true)
    after.save("schedule.png")
    beforeAfter(before, after)
    grid(1, TODAY, "day.png")
    grid(3, TODAY, "three-day.png")
    grid(7, TODAY, "week.png")
    month()
}
