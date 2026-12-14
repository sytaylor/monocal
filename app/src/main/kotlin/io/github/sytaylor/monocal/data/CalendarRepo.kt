package io.github.sytaylor.monocal.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.os.SystemClock
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import android.text.format.DateFormat
import android.util.Log
import io.github.sytaylor.monocal.core.Cal
import io.github.sytaylor.monocal.core.Clean
import io.github.sytaylor.monocal.core.Dedupe
import io.github.sytaylor.monocal.core.DisplayEvent
import io.github.sytaylor.monocal.core.Holds
import io.github.sytaylor.monocal.core.Instance
import io.github.sytaylor.monocal.core.Rsvp
import io.github.sytaylor.monocal.render.Gfx
import io.github.sytaylor.monocal.render.Look
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * Reads the calendars Android already syncs. No Google sign-in, no API keys, no network:
 * every account added to the phone (SSO ones included) is here already.
 *
 * Everything that comes back is other people's text. It is cleaned and capped here, at the
 * one door it comes through, so nothing further in has to wonder what it was handed.
 */
object CalendarRepo {
    private const val TAG = "Monocal"

    fun hasPermission(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun calendars(ctx: Context): List<Cal> {
        val out = ArrayList<Cal>()
        val cols = arrayOf(Calendars._ID, Calendars.ACCOUNT_NAME, Calendars.CALENDAR_DISPLAY_NAME, Calendars.CALENDAR_COLOR,
            Calendars.OWNER_ACCOUNT, Calendars.CALENDAR_ACCESS_LEVEL)
        ctx.contentResolver.query(Calendars.CONTENT_URI, cols, null, null, Calendars.ACCOUNT_NAME + ", " + Calendars._ID)?.use { c ->
            while (c.moveToNext()) {
                val account = Clean.line(c.getString(1), Clean.MAX_TITLE)
                val owner = c.getString(4) ?: ""
                out.add(Cal(c.getLong(0), account, Clean.line(c.getString(2), Clean.MAX_TITLE).ifEmpty { account }, c.getInt(3),
                    primary = owner.equals(account, ignoreCase = true),
                    writable = c.getInt(5) >= Calendars.CAL_ACCESS_CONTRIBUTOR,
                    owner = Clean.line(owner, Clean.MAX_TITLE)))
            }
        }
        return out
    }

    /** Every occurrence between the two instants, recurring events expanded by the provider. */
    fun instances(ctx: Context, from: Long, to: Long, hidden: Set<Long>, holdMarkers: List<String> = Holds.KNOWN): List<Instance> {
        val uri = Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, from); ContentUris.appendId(it, to) }.build()
        // The notes are not asked for here. A weekly meeting would carry the same notes on every
        // occurrence, and measured on a busy calendar that was most of the load time. They are
        // read once per event in attachDetails.
        val core = arrayOf(Instances.EVENT_ID, Instances.BEGIN, Instances.END, Events.TITLE, Events.EVENT_LOCATION, Events.ALL_DAY, Events.CALENDAR_ID)
        val extra = arrayOf(Events.ORGANIZER, Events.SELF_ATTENDEE_STATUS, Events.STATUS)
        val out = ArrayList<Instance>()
        // Some vendor calendar providers reject columns the stock one allows. Ask for everything, settle for the core.
        val cursor: Cursor? = try { ctx.contentResolver.query(uri, core + extra, null, null, Instances.BEGIN) } catch (e: IllegalArgumentException) {
            Log.w(TAG, "provider refused extra columns: ${e.javaClass.simpleName}")
            ctx.contentResolver.query(uri, core, null, null, Instances.BEGIN)
        }
        // A null cursor means the provider is down, not that the calendar is empty. Say so rather than show a free week.
        if (cursor == null) throw IllegalStateException("calendar provider returned no cursor")
        cursor.use { c ->
            // Columns are looked up by name. A provider is free to hand them back in another order.
            val iEvent = c.getColumnIndexOrThrow(Instances.EVENT_ID); val iBegin = c.getColumnIndexOrThrow(Instances.BEGIN); val iEnd = c.getColumnIndexOrThrow(Instances.END)
            val iTitle = c.getColumnIndexOrThrow(Events.TITLE); val iPlace = c.getColumnIndexOrThrow(Events.EVENT_LOCATION)
            val iAllDay = c.getColumnIndexOrThrow(Events.ALL_DAY); val iCal = c.getColumnIndexOrThrow(Events.CALENDAR_ID)
            val iOrganizer = c.getColumnIndex(Events.ORGANIZER); val iRsvp = c.getColumnIndex(Events.SELF_ATTENDEE_STATUS); val iStatus = c.getColumnIndex(Events.STATUS)
            val places = HashMap<Long, String>()
            while (c.moveToNext()) {
                val cal = c.getLong(iCal)
                if (cal in hidden) continue
                if (iStatus >= 0 && !c.isNull(iStatus) && c.getInt(iStatus) == Events.STATUS_CANCELED) continue
                val id = c.getLong(iEvent)
                val begin = c.getLong(iBegin)
                out.add(Instance(
                    eventId = id, calId = cal, title = Clean.line(c.getString(iTitle), Clean.MAX_TITLE),
                    begin = begin, end = maxOf(c.getLong(iEnd), begin),
                    allDay = c.getInt(iAllDay) != 0,
                    location = places.getOrPut(id) { Clean.line(c.getString(iPlace), Clean.MAX_LOCATION) },
                    organizer = if (iOrganizer >= 0) Clean.line(c.getString(iOrganizer), Clean.MAX_TITLE) else "",
                    rsvp = if (iRsvp >= 0) c.getInt(iRsvp) else 0))
            }
        }
        return attachDetails(ctx, out, holdMarkers)
    }

    /** One per event, shared by all of its occurrences. Whether it is a hold is worked out here, once. */
    private class Notes(val text: String, markers: List<String>) {
        val hold: Boolean = Holds.isHold(text, markers)
    }

    /**
     * Adds what is stored once per event: the Google event id, and the notes.
     *
     * The two are read separately so that trouble with one cannot take the other down. The id is
     * the strongest duplicate signal, but not every provider version lets an ordinary app read it:
     * without ids the engine matches on title and time. Without an event's notes Monocal cannot
     * tell whether it is a hold, so it shows it as a meeting. When in doubt it shows more, never less.
     */
    private fun attachDetails(ctx: Context, list: List<Instance>, holdMarkers: List<String>): List<Instance> {
        if (list.isEmpty()) return list
        val events = list.map { it.eventId }.distinct()
        val ids = readIds(ctx, events, arrayOf(Events._ID, Events._SYNC_ID, Events.UID_2445))
            ?: readIds(ctx, events, arrayOf(Events._ID, Events._SYNC_ID))
            ?: emptyMap<Long, Pair<String?, String?>>().also { Log.w(TAG, "event ids unavailable, matching on title and time only") }
        val notes = readNotes(ctx, events, holdMarkers)
        return list.map { i ->
            val id = ids[i.eventId]; val n = notes[i.eventId]
            if (id == null && n == null) i
            else i.copy(description = n?.text ?: "", syncId = id?.first, uid = id?.second, isHold = i.rsvp == Rsvp.NONE && n?.hold == true)
        }
    }

    private fun readIds(ctx: Context, events: List<Long>, cols: Array<String>): Map<Long, Pair<String?, String?>>? {
        val found = HashMap<Long, Pair<String?, String?>>()
        try {
            for (chunk in events.chunked(400)) {
                ctx.contentResolver.query(Events.CONTENT_URI, cols, inList(chunk), null, null)?.use { c ->
                    while (c.moveToNext()) found[c.getLong(0)] = cap(c.getString(1)) to (if (cols.size > 2) cap(c.getString(2)) else null)
                } ?: return null
            }
        } catch (e: Exception) {
            Log.w(TAG, "could not read ${cols.drop(1)}: ${e.javaClass.simpleName}")
            return null
        }
        return found
    }

    private fun readNotes(ctx: Context, events: List<Long>, markers: List<String>): Map<Long, Notes> {
        val found = HashMap<Long, Notes>()
        var missed = 0
        for (chunk in events.chunked(200)) {
            if (readNotesInto(ctx, chunk, found, markers)) continue
            // One event's notes can be too large for Android to hand over at all. Read the rest
            // of this batch one event at a time, so only that event goes without.
            for (id in chunk) if (id !in found && !readNotesInto(ctx, listOf(id), found, markers)) missed++
        }
        if (missed > 0) Log.w(TAG, "notes unreadable for $missed of ${events.size} events; those cannot be checked for holds or links")
        return found
    }

    private fun readNotesInto(ctx: Context, ids: List<Long>, into: MutableMap<Long, Notes>, markers: List<String>): Boolean = try {
        ctx.contentResolver.query(Events.CONTENT_URI, arrayOf(Events._ID, Events.DESCRIPTION), inList(ids), null, null)?.use { c ->
            while (c.moveToNext()) into[c.getLong(0)] = Notes(Clean.notes(c.getString(1)), markers)
        } != null
    } catch (e: Exception) {
        false
    }

    /** The ids are numbers we read from the provider ourselves, so building the list by hand is safe. */
    private fun inList(ids: List<Long>): String = Events._ID + " IN (" + ids.joinToString(",") + ")"

    private fun cap(s: String?): String? = s?.let { Clean.cut(it, 1024) }
}

/** One consistent read of the calendars, folded and ready to draw. */
class Snapshot(
    val cals: List<Cal>,
    val events: List<DisplayEvent>,
    val from: LocalDate,
    val to: LocalDate,
    val rawCount: Int,
    val colorOf: (Long) -> Int,
) {
    val calById: Map<Long, Cal> = cals.associateBy { it.id }

    fun look(ctx: Context, prefs: Prefs): Look {
        val dm = ctx.resources.displayMetrics
        val g = Gfx(dm.density, ctx.resources.configuration.fontScale)
        val locale = Locale.getDefault()
        return Look(g, ZoneId.systemDefault(), DateFormat.is24HourFormat(ctx), colorOf, prefs.showCopies, locale,
            fullDayPattern = DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM"),
            monthDayPattern = DateFormat.getBestDateTimePattern(locale, "dMMM"))
    }

    companion object {
        fun empty(): Snapshot = Snapshot(emptyList(), emptyList(), LocalDate.now(), LocalDate.now(), 0) { 0xFF616161.toInt() }

        /**
         * Blocking. Call off the main thread. Throws when the calendars cannot be read: a caller
         * must never mistake "could not read" for "nothing on".
         */
        fun load(ctx: Context, prefs: Prefs, from: LocalDate, to: LocalDate): Snapshot {
            if (!CalendarRepo.hasPermission(ctx)) return empty()
            val zone = ZoneId.systemDefault()
            val cals = CalendarRepo.calendars(ctx)
            prefs.reconcile(cals)
            // A day of slack either side so all-day events, stored in UTC, are never clipped.
            val a = from.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val b = to.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
            val t0 = SystemClock.elapsedRealtime()
            val raw = CalendarRepo.instances(ctx, a, b, prefs.hiddenIds(cals), prefs.holdMarkers)
            val t1 = SystemClock.elapsedRealtime()
            val mine = cals.flatMap { listOf(it.account, it.owner) }.map { it.lowercase() }.filter { it.isNotEmpty() }.toSet()
            val events = Dedupe.run(raw, prefs.options.copy(mine = mine), prefs.rank(cals))
            // Counts and durations only. Nothing from the calendar itself is ever logged.
            Log.i("Monocal", "read ${raw.size} entries in ${t1 - t0} ms, folded to ${events.size} in ${SystemClock.elapsedRealtime() - t1} ms")
            return Snapshot(cals, events, from, to, raw.size, prefs.colorOf(cals))
        }
    }
}
