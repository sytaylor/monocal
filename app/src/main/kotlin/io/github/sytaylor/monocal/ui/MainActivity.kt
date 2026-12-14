package io.github.sytaylor.monocal.ui

import android.Manifest
import android.app.Activity
import android.app.DatePickerDialog
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.CalendarContract
import android.provider.Settings
import android.text.format.DateFormat
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import io.github.sytaylor.monocal.core.Cal
import io.github.sytaylor.monocal.core.DisplayEvent
import io.github.sytaylor.monocal.data.CalendarRepo
import io.github.sytaylor.monocal.data.Prefs
import io.github.sytaylor.monocal.data.Snapshot
import io.github.sytaylor.monocal.render.ChromeRenderer
import io.github.sytaylor.monocal.render.Gfx
import io.github.sytaylor.monocal.render.Look
import io.github.sytaylor.monocal.render.Theme
import io.github.sytaylor.monocal.sync.RefreshJob
import io.github.sytaylor.monocal.widget.AgendaWidget
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

class MainActivity : Activity(), CalendarHost {

    companion object {
        const val EXTRA_EVENT_ID = "eventId"
        const val EXTRA_BEGIN = "begin"
        private const val REQ_CALENDAR = 1
        private const val STATE_ANCHOR = "anchor"
        private const val TAG = "Monocal"
    }

    private lateinit var prefs: Prefs
    private lateinit var topBar: TopBarView
    private lateinit var content: FrameLayout
    private lateinit var drawer: Drawer
    private lateinit var fab: FabView

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var snap: Snapshot = Snapshot.empty()
    private var look: Look? = null
    private var anchor: LocalDate = LocalDate.now()
    private var loading = false
    /** A load asked for while one was running. Holds its keepPlace. Never dropped: it runs next. */
    private var queued: Boolean? = null
    private var loadedOnce = false
    private var schedule: ScheduleView? = null
    private var shownMode = ""
    private var pendingEvent: Pair<Long, Long>? = null
    private var sheet: Dialog? = null
    private var picker: Dialog? = null
    /** Set when a tap on a month cell opened the Day view, so Back returns to the month and does not leave the app. */
    private var cameFromMonth = false
    private var askedAt = 0L
    private var askedByUser = false
    /** Android will no longer show the permission dialog. The only way forward is the system settings page. */
    private var blocked = false
    private var watching = false

    private val reload = Runnable { load(keepPlace = true) }
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            main.removeCallbacks(reload)
            main.postDelayed(reload, 600)
        }
    }

    /** Midnight, a new time zone or a corrected clock all change what "today" and "10:00" mean. */
    private val clock = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { load(keepPlace = true) }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        prefs = Prefs(this)
        if (state != null && state.containsKey(STATE_ANCHOR)) {
            anchor = try { LocalDate.ofEpochDay(state.getLong(STATE_ANCHOR)) } catch (e: RuntimeException) { LocalDate.now() }
        }
        val chrome = ChromeRenderer(Gfx(resources.displayMetrics.density, resources.configuration.fontScale))

        topBar = TopBarView(this, chrome) { zone ->
            when (zone) {
                ChromeRenderer.Zone.MENU -> drawer.open()
                ChromeRenderer.Zone.TODAY -> goTo(LocalDate.now())
                ChromeRenderer.Zone.TITLE -> pickDate()
            }
        }
        content = FrameLayout(this)
        fab = FabView(this, chrome).apply { setOnClickListener { newEvent() } }
        drawer = Drawer(this, onMode = { cameFromMonth = false; prefs.view = it; render(jump = true) }, onToggle = ::toggle,
            onSettings = { startActivity(Intent(this, SettingsActivity::class.java)) },
            onWidget = if (AgendaWidget.canPin(this)) ({ AgendaWidget.pin(this) }) else null)

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(topBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(content, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(Theme.BG)
            addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(fab, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = dp(16); bottomMargin = dp(20)
            })
            addView(drawer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        // Android 15 draws apps edge to edge. Keep our content clear of the system bars.
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(b.left, b.top, b.right, b.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        setContentView(root)
        // Only on a fresh start. After a rotation the same intent comes round again, and reading it
        // then would drag the user back to an event they opened and closed long ago.
        if (state == null) readIntent(intent)

        if (CalendarRepo.hasPermission(this)) RefreshJob.schedule(this)
        // Ask once, on a fresh start. After a rotation the screen below explains and offers the button.
        else if (state == null) askPermission(byUser = false)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putLong(STATE_ANCHOR, anchor.toEpochDay())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readIntent(intent)
        // The event may have arrived while the app was in the background, or lie outside the months
        // loaded. Read again around its date first, then open it: looking it up in what is already
        // in memory would miss it and silently drop the tap.
        val asked = pendingEvent
        if (loadedOnce && asked != null) {
            if (asked.second > 0) anchor = try { java.time.Instant.ofEpochMilli(asked.second).atZone(ZoneId.systemDefault()).toLocalDate() } catch (e: RuntimeException) { anchor }
            load(keepPlace = false)
        }
    }

    private fun readIntent(i: Intent?) {
        // Any app can start this screen, so the extras are a request to look something up, never data to trust.
        val id = try { i?.getLongExtra(EXTRA_EVENT_ID, -1L) ?: -1L } catch (e: RuntimeException) { -1L }
        if (id >= 0) pendingEvent = id to (try { i!!.getLongExtra(EXTRA_BEGIN, 0L) } catch (e: RuntimeException) { 0L })
        // Used once. Take it off the intent so nothing can act on it a second time.
        try { i?.removeExtra(EXTRA_EVENT_ID); i?.removeExtra(EXTRA_BEGIN) } catch (e: RuntimeException) { /* an intent we cannot unpack carries nothing we want */ }
    }

    override fun onResume() {
        super.onResume()
        if (CalendarRepo.hasPermission(this)) {
            blocked = false
            if (prefs.deniedOnce) prefs.deniedOnce = false
            // Android refuses this outright when the phone's calendar storage is disabled. Carry on
            // without live updates then: the read that follows reports the real problem on screen.
            try { contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer) } catch (e: SecurityException) {
                Log.w(TAG, "cannot watch the calendar store: ${e.javaClass.simpleName}")
            }
            val f = IntentFilter().apply {
                addAction(Intent.ACTION_DATE_CHANGED); addAction(Intent.ACTION_TIMEZONE_CHANGED); addAction(Intent.ACTION_TIME_CHANGED)
            }
            // These three are sent only by the system. The receiver is closed to every other app.
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(clock, f, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(clock, f)
            watching = true
            load(keepPlace = loadedOnce)
        } else showGate()
    }

    override fun onPause() {
        super.onPause()
        if (watching) {
            watching = false
            contentResolver.unregisterContentObserver(observer)
            unregisterReceiver(clock)
        }
        main.removeCallbacks(reload)
    }

    override fun onDestroy() {
        sheet?.dismiss()
        sheet = null
        picker?.dismiss()
        picker = null
        io.shutdown()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (drawer.isOpen) drawer.close()
        else if (cameFromMonth && prefs.view == "day") { cameFromMonth = false; prefs.view = "month"; render(jump = true) }
        else @Suppress("DEPRECATION") super.onBackPressed()
    }

    // ---- permission ----

    private fun askPermission(byUser: Boolean = true) {
        if (blocked) { openAppSettings(); return }
        askedAt = SystemClock.elapsedRealtime()
        askedByUser = byUser
        requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), REQ_CALENDAR)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        if (code != REQ_CALENDAR) return
        if (CalendarRepo.hasPermission(this)) {
            blocked = false
            RefreshJob.schedule(this)
            AgendaWidget.refreshAll(this)
            load(keepPlace = false)
            return
        }
        // Refused twice, Android stops showing the dialog and answers "no" by itself. Without this the
        // button would do nothing for ever. Send the user to the one place that can undo it.
        val mayAskAgain = shouldShowRequestPermissionRationale(Manifest.permission.READ_CALENDAR)
        val answeredByAndroid = results.isNotEmpty() && SystemClock.elapsedRealtime() - askedAt < 500
        if (mayAskAgain) prefs.deniedOnce = true
        else if (results.isNotEmpty() && (prefs.deniedOnce || answeredByAndroid)) {
            blocked = true
            if (askedByUser && answeredByAndroid) openAppSettings()
        }
        showGate()
    }

    private fun openAppSettings() {
        val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        try { startActivity(i) } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Open Settings, Apps, Monocal, Permissions and allow Calendar", Toast.LENGTH_LONG).show()
        }
    }

    private fun showGate() {
        showPanel(
            "One calendar, no repeats",
            "Monocal reads the calendars already on this phone and folds the duplicates. It cannot change them and has no internet access." +
                if (blocked) "\n\nCalendar access was turned down. Allow it under Permissions on the next screen." else "",
            if (blocked) "Open settings" else "Allow calendar access") { askPermission() }
        topBar.title = "Monocal"
    }

    /** A centred message with one button. Used when there is no calendar to draw: no permission, or a failed read. */
    private fun showPanel(title: String, body: String, button: String, action: () -> Unit) {
        content.removeAllViews()
        schedule = null
        shownMode = ""
        fab.visibility = View.GONE
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(32), 0, dp(32), dp(48)) }
        box.addView(label(title, 22f).apply { gravity = Gravity.CENTER })
        box.addView(label(body, 14f, Theme.TEXT_DIM).apply { gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(24)) })
        box.addView(label(button, 14f, Theme.ON_ACCENT, bold = true).apply {
            gravity = Gravity.CENTER
            background = rounded(Theme.ACCENT, dp(24f).toFloat())
            setOnClickListener { action() }
        }, LinearLayout.LayoutParams(dp(240), dp(48)))
        content.addView(box, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    // ---- data ----

    private fun load(keepPlace: Boolean) {
        if (isDestroyed || !CalendarRepo.hasPermission(this)) return
        if (loading) {
            // Remember it. A toggle or a jump made during a read must still take effect.
            queued = (queued ?: true) && keepPlace
            return
        }
        loading = true
        val around = anchor
        val from = around.minusDays(60); val to = around.plusDays(240)
        val work = Runnable {
            val s = try { Snapshot.load(applicationContext, prefs, from, to) } catch (e: Exception) {
                // The kind of failure and where, never the provider's own message, which could quote data.
                Log.e(TAG, "load failed: ${e.javaClass.simpleName} at ${e.stackTrace.firstOrNull()}"); null
            }
            main.post { loaded(s, keepPlace, around) }
        }
        try { io.execute(work) } catch (e: RejectedExecutionException) { loading = false }
    }

    private fun loaded(s: Snapshot?, keepPlace: Boolean, around: LocalDate) {
        loading = false
        if (isDestroyed) return
        val next = queued
        queued = null
        if (!CalendarRepo.hasPermission(this)) { showGate(); return }
        if (s == null) {
            // Never leave a failed read looking like an empty calendar.
            if (loadedOnce) Toast.makeText(this, "Could not read calendars. Showing the last copy.", Toast.LENGTH_LONG).show()
            else {
                showPanel("Could not read your calendars", "Android's calendar storage did not answer. Nothing is shown rather than a calendar that looks empty.", "Try again") { load(keepPlace = false) }
                topBar.title = "Monocal"
            }
        } else {
            snap = s
            // One Look while the zone, clock style and language hold, so views survive a reload and keep their scroll.
            // When any of them changes, every label on screen is stale: start the views again.
            val now = look
            if (now == null || now.zone != ZoneId.systemDefault() || now.is24h != DateFormat.is24HourFormat(this) || now.locale != Locale.getDefault()) {
                look = s.look(this, prefs)
                content.removeAllViews()
                schedule = null
                shownMode = ""
            } else { now.colorOf = s.colorOf; now.showCopies = prefs.showCopies }
            val first = !loadedOnce
            loadedOnce = true
            render(jump = first || !keepPlace)
            openPending()
        }
        // The read asked for meanwhile. If the date in view has not moved since this one began,
        // there is nothing to jump to: keep the user's place rather than snap the list back.
        if (next != null) load(next || (s != null && anchor == around))
    }

    private fun openPending() {
        val (id, begin) = pendingEvent ?: return
        pendingEvent = null
        val ev = snap.events.firstOrNull { e -> (e.copies + e.holds).any { it.eventId == id && it.begin == begin } } ?: return
        goTo(ev.primary.startDay(ZoneId.systemDefault()))
        showSheet(ev)
    }

    private fun showSheet(ev: DisplayEvent) {
        val look = look ?: return
        if (isFinishing || isDestroyed) return
        sheet?.dismiss()
        sheet = EventSheet.show(this, ev, snap, look, prefs, ::onStripChanged)
    }

    private fun toggle(cal: Cal) {
        val h = prefs.hidden
        prefs.hidden = if (prefs.isHidden(cal, h)) h - cal.key - cal.legacyKey else h + cal.key
        bindDrawer()
        AgendaWidget.refreshAll(this)
        load(keepPlace = true)
    }

    // ---- views ----

    private fun render(jump: Boolean) {
        val look = look ?: return
        val mode = prefs.view
        fab.visibility = View.VISIBLE
        val current = if (shownMode == mode && content.childCount == 1) content.getChildAt(0) else null
        when (mode) {
            "day", "3day", "week" -> {
                val n = when (mode) { "day" -> 1; "3day" -> 3; else -> 7 }
                val v = current as? TimeGridView ?: TimeGridView(this, look, n, this).also(::swap)
                v.show(snap.events, anchor)
            }
            "month" -> (current as? MonthView ?: MonthView(this, look, this).also(::swap)).show(snap.events, anchor)
            else -> {
                val fresh = current !is ScheduleView
                val v = current as? ScheduleView ?: ScheduleView(this, look, this).also(::swap)
                v.show(snap.events, snap.from, snap.to, if (jump || fresh) anchor else null)
                schedule = v
            }
        }
        shownMode = mode
        setTitleFor(anchor)
        bindDrawer()
    }

    private fun swap(v: View) {
        content.removeAllViews()
        schedule = null
        content.addView(v, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun bindDrawer() {
        // Counted from the folds themselves. (Read minus shown would also count declined invitations.)
        val folded = snap.events.sumOf { it.hiddenCount }
        val summary = if (snap.rawCount == 0) "No events loaded" else "${snap.rawCount} entries read, $folded folded away"
        drawer.bind(snap.cals, prefs.accountOrder, prefs.hiddenIds(snap.cals), snap.colorOf, prefs.view, summary)
    }

    private fun setTitleFor(d: LocalDate) {
        val name = d.month.getDisplayName(TextStyle.FULL_STANDALONE, Locale.getDefault())
        topBar.title = if (d.year == LocalDate.now().year) name else "$name ${d.year}"
    }

    private fun goTo(date: LocalDate) {
        anchor = date
        if (date.isBefore(snap.from.plusDays(7)) || date.isAfter(snap.to.minusDays(45))) load(keepPlace = false)
        else if (prefs.view == "schedule" && schedule != null) { schedule!!.jump(date); setTitleFor(date) }
        else render(jump = true)
    }

    private fun pickDate() {
        if (isFinishing || isDestroyed) return
        picker?.dismiss()
        picker = DatePickerDialog(this, { _, y, m, d ->
            // The picker hands back numbers. Refuse a date that does not exist rather than crash on it.
            try { goTo(LocalDate.of(y, m + 1, d)) } catch (e: java.time.DateTimeException) { Log.w(TAG, "date picker returned an impossible date") }
        }, anchor.year, anchor.monthValue - 1, anchor.dayOfMonth).also { it.show() }
    }

    private fun newEvent() {
        // The next full hour on the day in view. Adding the hour to the date as well as the time lets 23:40 roll into tomorrow.
        val start = anchor.atTime(LocalTime.now().truncatedTo(ChronoUnit.HOURS)).plusHours(1).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val i = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start + 3_600_000L)
        try { startActivity(i) } catch (e: ActivityNotFoundException) { Toast.makeText(this, "No calendar app to create events", Toast.LENGTH_SHORT).show() }
    }

    // ---- CalendarHost ----

    override fun onEvent(ev: DisplayEvent, day: LocalDate) = showSheet(ev)

    private fun onStripChanged() {
        AgendaWidget.refreshAll(this)
        load(keepPlace = true)
    }

    override fun onAnchor(date: LocalDate) {
        if (date == anchor) return
        anchor = date
        setTitleFor(date)
        // Near the edge of what we loaded: fetch a fresh window around the new date.
        if (loadedOnce && (date.isBefore(snap.from.plusDays(7)) || date.isAfter(snap.to.minusDays(45)))) load(keepPlace = false)
    }

    override fun onDayChosen(date: LocalDate) {
        anchor = date
        cameFromMonth = prefs.view == "month"
        prefs.view = "day"
        render(jump = true)
    }

    override fun onMore(date: LocalDate) {
        anchor = date
        prefs.view = "schedule"
        render(jump = true)
    }
}
