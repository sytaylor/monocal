package io.github.sytaylor.monocal.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import android.text.format.DateFormat
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import io.github.sytaylor.monocal.R
import io.github.sytaylor.monocal.core.DisplayEvent
import io.github.sytaylor.monocal.data.CalendarRepo
import io.github.sytaylor.monocal.data.Prefs
import io.github.sytaylor.monocal.data.Snapshot
import io.github.sytaylor.monocal.render.Gfx
import io.github.sytaylor.monocal.render.Look
import io.github.sytaylor.monocal.render.Theme
import io.github.sytaylor.monocal.sync.RefreshJob
import io.github.sytaylor.monocal.ui.MainActivity
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val TAG = "Monocal"

/** Home screen agenda: the next three weeks, folded the same way as the app. Scrolls, and each event opens in the app. */
class AgendaWidget : AppWidgetProvider() {

    companion object {
        const val DAYS_AHEAD = 21L

        /**
         * Ask every placed widget to re-read the calendars.
         * Runs inside broadcast receivers and jobs, where an uncaught error would take the whole app down, so it never throws.
         */
        fun refreshAll(ctx: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(ctx)
                val ids = mgr.getAppWidgetIds(ComponentName(ctx, AgendaWidget::class.java))
                if (ids.isEmpty()) return
                update(ctx, mgr, ids)
            } catch (e: RuntimeException) {
                Log.w(TAG, "widget refresh failed: ${e.javaClass.simpleName}")
            }
        }

        private fun update(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
            for (id in ids) mgr.updateAppWidget(id, build(ctx, id))
            @Suppress("DEPRECATION")
            mgr.notifyAppWidgetViewDataChanged(ids, R.id.widget_list)
        }

        /** True when the home screen will place a widget for us, so the user need not hunt through the widget picker. */
        fun canPin(ctx: Context): Boolean =
            try { AppWidgetManager.getInstance(ctx).isRequestPinAppWidgetSupported } catch (e: RuntimeException) { false }

        fun pin(ctx: Context) {
            try {
                AppWidgetManager.getInstance(ctx).requestPinAppWidget(ComponentName(ctx, AgendaWidget::class.java), null, null)
            } catch (e: RuntimeException) {
                Log.w(TAG, "could not offer the widget: ${e.javaClass.simpleName}")
            }
        }

        private fun build(ctx: Context, id: Int): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget)
            // "Mon 14 Dec" or "Mon, Dec 14": Android knows which order this region writes a date in.
            val locale = Locale.getDefault()
            rv.setTextViewText(R.id.widget_title, DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEdMMM"), locale).format(LocalDate.now()))

            // Every intent below names its target or cannot be altered, so no other app can redirect a tap.
            val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            rv.setOnClickPendingIntent(R.id.widget_title, open)

            val add = PendingIntent.getActivity(ctx, 1, Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            rv.setOnClickPendingIntent(R.id.widget_add, add)

            // The data Uri makes the intent unique per widget, or Android reuses one factory for all.
            val svc = Intent(ctx, AgendaService::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            svc.data = Uri.parse(svc.toUri(Intent.URI_INTENT_SCHEME))
            @Suppress("DEPRECATION")
            rv.setRemoteAdapter(R.id.widget_list, svc)
            rv.setEmptyView(R.id.widget_list, R.id.widget_empty)
            rv.setOnClickPendingIntent(R.id.widget_empty, open)
            rv.setTextViewText(R.id.widget_empty, if (CalendarRepo.hasPermission(ctx)) "Nothing coming up" else "Open Monocal to allow calendar access")

            // Rows fill this template in with their own event. It must be mutable for that, and it names MainActivity outright.
            val row = PendingIntent.getActivity(ctx, 2, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            rv.setPendingIntentTemplate(R.id.widget_list, row)
            return rv
        }
    }

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        try {
            update(ctx, mgr, ids)
            if (CalendarRepo.hasPermission(ctx)) RefreshJob.schedule(ctx)
        } catch (e: RuntimeException) {
            Log.w(TAG, "widget update failed: ${e.javaClass.simpleName}")
        }
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        // This receiver is open to other apps. Whatever arrives, the most it can do is redraw the widget.
        super.onReceive(ctx, intent)
        when (intent.action) {
            Intent.ACTION_PROVIDER_CHANGED, Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_LOCALE_CHANGED -> refreshAll(ctx)
        }
    }
}

class AgendaService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Factory(applicationContext)

    private class Row(val ev: DisplayEvent, val day: LocalDate, val firstOfDay: Boolean)

    /** What the widget shows, swapped in one piece so a row is never drawn from a half-built list. */
    private class State(val rows: List<Row>, val look: Look?, val failed: Boolean)

    private class Factory(private val ctx: Context) : RemoteViewsFactory {
        @Volatile private var state = State(emptyList(), null, failed = false)
        private val zone: ZoneId get() = ZoneId.systemDefault()

        override fun onCreate() {}
        override fun onDestroy() {}

        /** Runs on a binder thread, so blocking reads are fine here. */
        override fun onDataSetChanged() { state = read() }

        private fun read(): State {
            val prefs = Prefs(ctx)
            val today = LocalDate.now()
            val snap = try { Snapshot.load(ctx, prefs, today, today.plusDays(AgendaWidget.DAYS_AHEAD)) } catch (e: Exception) {
                // A failed read must not look like a free day. Keep the last list and say it is stale.
                Log.w(TAG, "widget could not read calendars: ${e.javaClass.simpleName}")
                return State(state.rows, state.look, failed = true)
            }
            val look = Look(Gfx(1f), zone, DateFormat.is24HourFormat(ctx), snap.colorOf, prefs.showCopies)
            val now = System.currentTimeMillis()
            val out = ArrayList<Row>()
            var d = today
            while (!d.isAfter(today.plusDays(AgendaWidget.DAYS_AHEAD)) && out.size < 80) {
                val dayEvents = snap.events.filter { e ->
                    val p = e.primary
                    !d.isBefore(p.startDay(zone)) && !d.isAfter(p.endDay(zone)) && (p.allDay || p.end > now)
                }.sortedWith(compareBy({ !(it.primary.allDay || it.primary.startDay(zone) != d) }, { it.primary.begin }))
                for ((i, e) in dayEvents.withIndex()) out.add(Row(e, d, i == 0))
                d = d.plusDays(1)
            }
            return State(out, look, failed = false)
        }

        override fun getCount() = state.let { it.rows.size + if (it.failed) 1 else 0 }
        override fun getViewTypeCount() = 1
        override fun getItemId(i: Int) = i.toLong()
        override fun hasStableIds() = false
        override fun getLoadingView(): RemoteViews? = null

        override fun getViewAt(i: Int): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_row)
            val st = state
            if (st.failed && i == 0) return notice(rv)
            val row = st.rows.getOrNull(if (st.failed) i - 1 else i) ?: return rv
            val look = st.look ?: return rv
            val p = row.ev.primary
            val today = row.day == LocalDate.now()

            if (row.firstOfDay) {
                rv.setViewVisibility(R.id.row_day, View.VISIBLE)
                rv.setTextViewText(R.id.row_day, look.weekday(row.day) + "\n" + row.day.dayOfMonth)
                rv.setTextColor(R.id.row_day, if (today) Theme.ACCENT else Theme.TEXT_DIM)
            } else rv.setViewVisibility(R.id.row_day, View.INVISIBLE)

            val time = look.timeLabel(row.ev, row.day)
            // A tap carries two numbers, the event id and its start. The app looks them up again; it trusts nothing else.
            val tap = Intent().putExtra(MainActivity.EXTRA_EVENT_ID, p.eventId).putExtra(MainActivity.EXTRA_BEGIN, p.begin)
            if (row.ev.strip) {
                // Side-strip events take one quiet line.
                rv.setInt(R.id.row_bg, "setColorFilter", Theme.mix(look.colorOf(p.calId), Theme.BG, 0.72f))
                rv.setTextViewText(R.id.row_title, look.title(row.ev) + "  ·  " + time)
                rv.setTextColor(R.id.row_title, Theme.TEXT_DIM)
                rv.setViewVisibility(R.id.row_time, View.GONE)
                rv.setOnClickFillInIntent(R.id.row_root, tap)
                return rv
            }
            val col = look.colors(row.ev, 0L) // the widget only lists what is still ahead, so nothing is dimmed
            rv.setInt(R.id.row_bg, "setColorFilter", col.fill)
            rv.setTextViewText(R.id.row_title, look.title(row.ev))
            rv.setTextColor(R.id.row_title, col.text)
            val extra = if (row.ev.calIds.size > 1 && look.showCopies) "  ·  ${row.ev.calIds.size} calendars" else ""
            if (time.isEmpty() && extra.isEmpty()) rv.setViewVisibility(R.id.row_time, View.GONE) else {
                rv.setViewVisibility(R.id.row_time, View.VISIBLE)
                rv.setTextViewText(R.id.row_time, (if (time.isEmpty()) "All day" else time) + extra)
                rv.setTextColor(R.id.row_time, Theme.mix(col.text, col.fill, 0.2f))
            }
            rv.setOnClickFillInIntent(R.id.row_root, tap)
            return rv
        }

        /** First row when the last read failed: says so, and opens the app when tapped. */
        private fun notice(rv: RemoteViews): RemoteViews {
            rv.setViewVisibility(R.id.row_day, View.INVISIBLE)
            rv.setInt(R.id.row_bg, "setColorFilter", Theme.SURFACE_HI)
            rv.setTextViewText(R.id.row_title, "Could not read calendars")
            rv.setTextColor(R.id.row_title, Theme.TEXT)
            rv.setViewVisibility(R.id.row_time, View.VISIBLE)
            rv.setTextViewText(R.id.row_time, "This list may be out of date. Tap to open Monocal.")
            rv.setTextColor(R.id.row_time, Theme.TEXT_DIM)
            rv.setOnClickFillInIntent(R.id.row_root, Intent())
            return rv
        }
    }
}
