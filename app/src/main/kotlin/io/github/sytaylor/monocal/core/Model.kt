package io.github.sytaylor.monocal.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** One calendar on the phone, as the Android calendar provider reports it. */
data class Cal(
    val id: Long,
    val account: String,
    val name: String,
    val color: Int,
    val primary: Boolean = true,
    val writable: Boolean = true,
    /** The calendar's own address within the account. For the main calendar it equals the account. */
    val owner: String = account,
) {
    /**
     * Names the calendar in saved settings. Deliberately not [id]: that is a row number the phone
     * hands out, and it changes when an account is removed and added again or the settings move
     * to a new phone. A setting saved against a row number could then hide the wrong calendar.
     */
    val key: String get() = legacyKey + "|" + name.lowercase()

    /**
     * The key as first shipped, without the name. Some sync adapters give every calendar in an
     * account the account's own address as its owner, so this alone cannot tell them apart.
     * Still read, so settings saved under it keep working.
     */
    val legacyKey: String get() = account.lowercase() + "|" + owner.ifEmpty { name }.lowercase()
}

/** Self attendee status, mirroring CalendarContract.Attendees.ATTENDEE_STATUS_*. */
object Rsvp {
    const val NONE = 0
    const val ACCEPTED = 1
    const val DECLINED = 2
    const val INVITED = 3
    const val TENTATIVE = 4
}

/** One occurrence of one event in one calendar. Recurring events arrive already expanded. */
data class Instance(
    val eventId: Long,
    val calId: Long,
    val title: String,
    val begin: Long,
    val end: Long,
    val allDay: Boolean = false,
    val location: String = "",
    val description: String = "",
    val organizer: String = "",
    val rsvp: Int = Rsvp.NONE,
    /** Google event id. The same meeting carries the same id in every guest's calendar. */
    val syncId: String? = null,
    /** iCalendar UID, when the sync adapter exposes it. */
    val uid: String? = null,
    /**
     * A hold is a placeholder written by a sync tool to mark time as taken.
     * Worked out once and stored: the views ask on every frame, and searching the notes of every
     * occurrence of every recurring meeting was, measured on a phone, most of the load time.
     * It follows the description, so anything that copies an Instance with new notes must pass it too.
     *
     * A hold has no guests: the tool writes it straight into your calendar, so Android records no
     * reply from you. A meeting booked through the same tool's scheduling link carries the same
     * marker in its notes but has a guest list and your reply, and is a real meeting.
     */
    val isHold: Boolean = rsvp == Rsvp.NONE && Holds.isHold(description),
) {

    /**
     * True when you have stood behind this entry: you accepted it, said maybe, or it has no
     * invitation to answer because it is your own. False for an invitation still waiting and for
     * one you declined. Anyone can put an invitation in a calendar, so an entry you have not
     * vouched for is the one kind whose text Monocal does not take on trust.
     */
    val vouched: Boolean get() = rsvp == Rsvp.ACCEPTED || rsvp == Rsvp.TENTATIVE || rsvp == Rsvp.NONE

    fun startDay(zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(begin).atZone(if (allDay) ZoneOffset.UTC else zone).toLocalDate()

    /** Last day the event touches. An event ending at midnight does not touch the next day. */
    fun endDay(zone: ZoneId): LocalDate {
        val last = if (end > begin) end - 1 else begin
        return Instant.ofEpochMilli(last).atZone(if (allDay) ZoneOffset.UTC else zone).toLocalDate()
    }
}

/** What the user sees: one entry standing in for every copy of the same commitment. */
class DisplayEvent(
    /** The copy we show. */
    val primary: Instance,
    /** Every real copy, primary first. */
    val copies: List<Instance>,
    /** Placeholder holds that shadow this event and are hidden behind it. */
    val holds: List<Instance>,
    /**
     * A background block: true for long standing commitments (a commute, a block of focus time) that the user
     * wants to see but not at full size. Day views draw these as a slim bar at the edge of the day.
     */
    val strip: Boolean = false,
    /**
     * Copies whose text we may act on, such as a join link. Leaves out an unanswered invitation
     * that was folded in only because its title and time match. See [Dedupe].
     */
    val trusted: List<Instance> = copies,
) {
    val hiddenCount: Int = copies.size - 1 + holds.size
    val isLoneHold: Boolean = primary.isHold
    /** Calendars this commitment lives in, primary first, no repeats. */
    val calIds: List<Long> = (copies + holds).map { it.calId }.distinct()
}

object Holds {
    /**
     * Fingerprints of the tools that write placeholder events: a piece of text each one leaves in
     * the notes of every hold it makes, usually its web address. These are the starting list.
     * Settings lets the user change it without rebuilding.
     */
    val KNOWN = listOf("reclaim.ai", "getclockwise.com", "calendarbridge.com", "onecal.io", "syncthemcalendars.com")

    /** A marker shorter than this would match half the calendar and turn real meetings into holds. */
    const val MIN_MARKER = 5

    /** Tidies a list typed by a person: lower case, no blanks, nothing too short to be safe. */
    fun markers(typed: List<String>): List<String> = typed.map { it.trim().lowercase() }.filter { it.length >= MIN_MARKER }.distinct()

    fun isHold(description: String, markers: List<String> = KNOWN): Boolean {
        if (description.isEmpty() || markers.isEmpty()) return false
        val d = description.lowercase()
        return markers.any { d.contains(it) }
    }
}

/** Decides which events are drawn as slim side strips instead of full blocks. */
object Strips {
    /**
     * @param words any of these appearing in a title makes it a strip. Case is ignored.
     * @param titles exact titles the user pinned from the event sheet, already normalised.
     */
    fun matcher(words: List<String>, titles: Set<String>): (Instance) -> Boolean {
        val w = words.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (w.isEmpty() && titles.isEmpty()) return { false }
        // Remembers the answer per title. One matcher serves one load, on one thread.
        val known = HashMap<String, Boolean>()
        return { i ->
            !i.allDay && known.getOrPut(i.title) {
                val t = Dedupe.normTitle(i.title)
                t.isNotEmpty() && (t in titles || w.any { t.contains(it) })
            }
        }
    }
}

/**
 * Calendar text is written by other people: anyone who can send an invitation chooses the title,
 * the place and the notes. Everything read from the provider passes through here before it is
 * stored, measured or drawn.
 *
 * Characters are named by number throughout. Several of them are invisible, and a source file
 * with invisible characters in it is a trap for the next person to edit it.
 */
object Clean {
    const val MAX_TITLE = 300
    const val MAX_LOCATION = 500
    /** Google caps a description near 8,000 characters. This leaves room for other providers. */
    const val MAX_NOTES = 60_000

    private const val ZWNJ = 0x200C
    private const val ZWJ = 0x200D

    /**
     * Invisible characters that only steer how text is laid out, or that draw nothing at all:
     * direction overrides and marks, zero-width spaces, soft hyphens, the byte-order mark, the
     * invisible "tag" alphabet. They can reverse a file name on screen or make two different
     * titles look the same. Listed by range rather than by Unicode category, because that
     * category also holds visible signs that Arabic text needs.
     */
    private fun isInvisible(cp: Int): Boolean =
        cp == 0x00AD || cp == 0x061C || cp == 0x180E || cp in 0x200B..0x200F || cp in 0x202A..0x202E ||
            cp in 0x2060..0x2064 || cp in 0x2066..0x206F || cp == 0xFEFF || cp in 0xFFF9..0xFFFB ||
            cp in 0x1D173..0x1D17A || cp in 0xE0000..0xE007F

    /** A line or paragraph break, or a control character. */
    private fun isBreak(cp: Int): Boolean = cp < 0x20 || cp in 0x7F..0x9F || cp == 0x2028 || cp == 0x2029

    /** Rebuilds [src] one whole character at a time (not half of a pair), keeping, dropping or replacing each. */
    private inline fun rewrite(src: String, keep: (Int) -> Boolean, blank: (Int) -> Boolean): String {
        var out: StringBuilder? = null
        var i = 0
        while (i < src.length) {
            val cp = src.codePointAt(i)
            val n = Character.charCount(cp)
            if (keep(cp)) out?.appendCodePoint(cp)
            else {
                val b = out ?: StringBuilder(src.length).append(src, 0, i).also { out = it }
                if (blank(cp)) b.append(' ')
            }
            i += n
        }
        return out?.toString() ?: src
    }

    /**
     * One line of display text: breaks and control characters become spaces, invisible characters
     * are dropped, and the length is capped. The two joiners that emoji and some scripts need to
     * draw correctly are kept.
     */
    fun line(s: String?, max: Int): String {
        if (s.isNullOrEmpty()) return ""
        return rewrite(cut(s, max), keep = { !(isBreak(it) || (isInvisible(it) && it != ZWNJ && it != ZWJ)) }, blank = ::isBreak)
    }

    /** Free text that keeps its line breaks and tabs. Other control and invisible characters go, and the length is capped. */
    fun notes(s: String?, max: Int = MAX_NOTES): String {
        if (s.isNullOrEmpty()) return ""
        return rewrite(cut(s, max), keep = { it == '\n'.code || it == '\t'.code || it == ZWNJ || it == ZWJ || !(isBreak(it) || isInvisible(it)) }, blank = { false })
    }

    /** For comparing, not showing: every invisible character out, so a hidden one cannot make a twin of a title. */
    fun visible(s: String): String = rewrite(s, keep = { !isInvisible(it) }, blank = { false })

    /** First [max] characters, never ending on half of a surrogate pair. */
    fun cut(s: String, max: Int): String {
        if (s.length <= max) return s
        val end = if (max > 0 && Character.isHighSurrogate(s[max - 1])) max - 1 else max
        return s.substring(0, end)
    }
}
