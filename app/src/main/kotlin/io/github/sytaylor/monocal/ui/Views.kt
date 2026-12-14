package io.github.sytaylor.monocal.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.OverScroller
import io.github.sytaylor.monocal.core.DisplayEvent
import io.github.sytaylor.monocal.render.ChromeRenderer
import io.github.sytaylor.monocal.render.GridRenderer
import io.github.sytaylor.monocal.render.Look
import io.github.sytaylor.monocal.render.MonthRenderer
import io.github.sytaylor.monocal.render.ScheduleRenderer
import io.github.sytaylor.monocal.render.ScheduleRenderer.Row
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import kotlin.math.abs

/** What every calendar view tells the activity. */
interface CalendarHost {
    fun onEvent(ev: DisplayEvent, day: LocalDate)
    /** The date the user is now looking at changed (scroll, swipe). */
    fun onAnchor(date: LocalDate)
    fun onDayChosen(date: LocalDate)
    /** The user tapped a "+N" for all-day events that did not fit. Show that day in full. */
    fun onMore(date: LocalDate)
}

@SuppressLint("ViewConstructor")
class TopBarView(ctx: Context, private val chrome: ChromeRenderer, private val onZone: (ChromeRenderer.Zone) -> Unit) : View(ctx) {
    var title = ""
        set(v) { if (field != v) { field = v; invalidate() } }
    var subtitle = ""
        set(v) { if (field != v) { field = v; invalidate() } }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), chrome.barHeight.toInt())
    override fun onDraw(c: Canvas) = chrome.drawBar(c, width.toFloat(), title, subtitle, LocalDate.now().dayOfMonth)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_UP) onZone(chrome.zoneAt(e.x, width.toFloat()))
        return true
    }
}

@SuppressLint("ViewConstructor")
class FabView(ctx: Context, private val chrome: ChromeRenderer) : View(ctx) {
    init { contentDescription = "New event"; elevation = 12f }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(chrome.fabSize.toInt(), chrome.fabSize.toInt())
    override fun onDraw(c: Canvas) = chrome.drawFab(c, 0f, 0f)
}

/** Agenda list. A stock ListView does the scrolling; each item draws itself with ScheduleRenderer. */
@SuppressLint("ViewConstructor")
class ScheduleView(ctx: Context, look: Look, private val host: CalendarHost) : ListView(ctx) {
    private val renderer = ScheduleRenderer(look)
    private var rows: List<Row> = emptyList()
    private val zone: ZoneId = look.zone
    private val weekStart: DayOfWeek = look.weekStart

    private val rowAdapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(i: Int) = rows[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun isEnabled(i: Int) = rows.getOrNull(i) is Row.Event
        override fun areAllItemsEnabled() = false
        override fun getView(i: Int, v: View?, parent: ViewGroup): View = ((v as? RowView) ?: RowView(context)).also { it.row = rows[i] }
    }

    private inner class RowView(ctx: Context) : View(ctx) {
        var row: Row? = null
            set(v) { field = v; requestLayout(); invalidate() }
        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), Math.round(row?.let { renderer.height(it) } ?: 0f))
        override fun onDraw(c: Canvas) { row?.let { renderer.draw(c, it, width.toFloat(), System.currentTimeMillis()) } }
    }

    init {
        divider = null
        dividerHeight = 0
        selector = android.graphics.drawable.ColorDrawable(0)
        isVerticalScrollBarEnabled = false
        clipToPadding = false
        setPadding(0, 0, 0, (look.g.dp(96)).toInt())
        setAdapter(rowAdapter)
        setOnItemClickListener { _, _, i, _ -> (rows.getOrNull(i) as? Row.Event)?.let { host.onEvent(it.ev, it.date) } }
        setOnScrollListener(object : AbsListView.OnScrollListener {
            // Only report scrolling the user did. Reporting our own jumps would loop back into a reload.
            private var byUser = false
            override fun onScrollStateChanged(view: AbsListView?, state: Int) { byUser = state != AbsListView.OnScrollListener.SCROLL_STATE_IDLE }
            override fun onScroll(view: AbsListView?, first: Int, visible: Int, total: Int) {
                if (byUser) dateOf(rows.getOrNull(first))?.let { host.onAnchor(it) }
            }
        })
    }

    private fun dateOf(r: Row?): LocalDate? = when (r) {
        is Row.Month -> r.ym.atDay(1)
        is Row.Week -> r.from
        is Row.Event -> r.date
        is Row.Nothing -> r.date
        null -> null
    }

    fun show(events: List<DisplayEvent>, from: LocalDate, to: LocalDate, jumpTo: LocalDate?) {
        // A reload can start the list on a different day (the loaded window follows the user), so
        // "the same row number" is not "the same place". Remember which day is at the top, how many
        // rows into that day, and how far that row had been scrolled, and go back to exactly there.
        val first = firstVisiblePosition
        val topDate = if (jumpTo == null) dateOf(rows.getOrNull(first)) else null
        val rowsIntoDay = if (topDate != null) first - rows.indexOfFirst { dateOf(it) == topDate } else 0
        val topOffset = getChildAt(0)?.top ?: 0
        rows = ScheduleRenderer.buildRows(events, from, to, LocalDate.now(), zone, weekStart)
        rowAdapter.notifyDataSetChanged()
        if (jumpTo != null) jump(jumpTo)
        else if (topDate != null) {
            val start = rows.indexOfFirst { r -> dateOf(r)?.let { !it.isBefore(topDate) } == true }
            if (start >= 0) {
                // The day may have gained or lost rows. Stay inside it.
                var end = start
                while (end + 1 < rows.size && dateOf(rows[end + 1]) == topDate) end++
                val i = if (dateOf(rows[start]) == topDate) minOf(start + rowsIntoDay, end) else start
                setSelectionFromTop(i, topOffset)
            }
        }
    }

    fun jump(date: LocalDate) {
        var i = ScheduleRenderer.indexOf(rows, date)
        // Pull the week header into view when it sits right above.
        if (i > 0 && rows[i - 1] is Row.Week) i--
        setSelection(i)
    }
}

/** Day, 3-day and week. Vertical drag scrolls the hours; a sideways fling turns the page. */
@SuppressLint("ViewConstructor")
class TimeGridView(ctx: Context, look: Look, private val dayCount: Int, private val host: CalendarHost) : View(ctx) {
    private val renderer = GridRenderer(look)
    private val g = look.g
    private val weekStart: DayOfWeek = look.weekStart
    private var events: List<DisplayEvent> = emptyList()
    private var start: LocalDate = LocalDate.now()
    private var scroll = -1f
    private val scroller = OverScroller(ctx)

    private val days: List<LocalDate> get() = (0 until dayCount).map { start.plusDays(it.toLong()) }

    private val tick = object : Runnable {
        override fun run() { invalidate(); postDelayed(this, 60_000) }
    }

    private val gestures = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean { scroller.forceFinished(true); return true }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            scroll = clamp(scroll + dy); invalidate(); return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            val travelled = if (e1 != null) e2.x - e1.x else 0f
            if (abs(vx) > abs(vy) * 1.5f && abs(travelled) > g.dp(48)) {
                setStart(start.plusDays((if (vx < 0) dayCount else -dayCount).toLong()))
                host.onAnchor(start)
            } else {
                scroller.fling(0, scroll.toInt(), 0, -vy.toInt(), 0, 0, 0, maxScroll().toInt())
                postInvalidateOnAnimation()
            }
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            renderer.moreAt(e.x, e.y)?.let { host.onMore(it); return true }
            val ev = renderer.hit(e.x, e.y) ?: return false
            val colW = (width - g.dp(52)) / dayCount
            val i = ((e.x - g.dp(52)) / colW).toInt().coerceIn(0, dayCount - 1)
            host.onEvent(ev, start.plusDays(i.toLong()))
            return true
        }
    })

    fun show(events: List<DisplayEvent>, anchor: LocalDate) {
        this.events = events
        setStart(anchor)
    }

    private fun setStart(anchor: LocalDate) {
        start = if (dayCount == 7) anchor.with(TemporalAdjusters.previousOrSame(weekStart)) else anchor
        invalidate()
    }

    private fun maxScroll(): Float = maxOf(0f, renderer.contentHeight - (height - renderer.measureHeader(days, events)))
    private fun clamp(v: Float) = v.coerceIn(0f, maxScroll())

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) { scroll = clamp(scroller.currY.toFloat()); postInvalidateOnAnimation() }
    }

    override fun onDraw(c: Canvas) {
        if (scroll < 0f) {
            // First draw: open an hour and a bit before now.
            val t = java.time.LocalTime.now()
            scroll = clamp((t.hour + t.minute / 60f - 1.5f) * renderer.hourHeight)
        }
        scroll = clamp(scroll)
        renderer.draw(c, width.toFloat(), height.toFloat(), days, events, scroll, LocalDate.now(), System.currentTimeMillis())
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean = gestures.onTouchEvent(e) || true

    override fun onAttachedToWindow() { super.onAttachedToWindow(); postDelayed(tick, 60_000) }
    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }
}

@SuppressLint("ViewConstructor")
class MonthView(ctx: Context, look: Look, private val host: CalendarHost) : View(ctx) {
    private val renderer = MonthRenderer(look)
    private val g = look.g
    private var events: List<DisplayEvent> = emptyList()
    private var ym: YearMonth = YearMonth.now()

    private val gestures = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            val horizontal = abs(vx) > abs(vy)
            val v = if (horizontal) vx else vy
            if (abs(v) < g.dp(200)) return false
            ym = ym.plusMonths(if (v < 0) 1 else -1)
            host.onAnchor(ym.atDay(1))
            invalidate()
            return true
        }
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            renderer.hit(e.x, e.y)?.let { host.onDayChosen(it) }
            return true
        }
    })

    fun show(events: List<DisplayEvent>, anchor: LocalDate) {
        this.events = events
        ym = YearMonth.from(anchor)
        invalidate()
    }

    override fun onDraw(c: Canvas) =
        renderer.draw(c, width.toFloat(), height.toFloat() - g.dp(8), ym, events, LocalDate.now(), System.currentTimeMillis())

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean = gestures.onTouchEvent(e) || true
}
