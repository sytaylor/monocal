package io.github.sytaylor.monocal.ui

import android.app.Activity
import android.app.AlertDialog
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import io.github.sytaylor.monocal.core.Cal
import io.github.sytaylor.monocal.core.Holds
import io.github.sytaylor.monocal.data.CalendarRepo
import io.github.sytaylor.monocal.data.Prefs
import io.github.sytaylor.monocal.render.Theme
import io.github.sytaylor.monocal.widget.AgendaWidget

/** Three decisions: which copy wins, what counts as a duplicate, and which colour is whose. */
class SettingsActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var col: LinearLayout
    private var cals: List<Cal> = emptyList()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        prefs = Prefs(this)
        col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(40)) }
        val scroll = ScrollView(this).apply { setBackgroundColor(Theme.BG); addView(col) }
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(b.left, b.top, b.right, b.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        setContentView(scroll)
        build()
        // One short-lived thread, gone when the read is done. (An executor made here would never be shut down.)
        if (CalendarRepo.hasPermission(this)) Thread({
            val list = try { CalendarRepo.calendars(applicationContext) } catch (e: Exception) { emptyList() }
            runOnUiThread { if (!isDestroyed) { cals = list; prefs.reconcile(list); build() } }
        }, "monocal-calendars").start()
    }

    override fun onPause() { super.onPause(); AgendaWidget.refreshAll(this) }

    private fun build() {
        col.removeAllViews()
        col.addView(label("Settings", 24f).apply { setPadding(dp(24), dp(16), dp(24), dp(8)) })

        if (AgendaWidget.canPin(this)) {
            header("Home screen")
            col.addView(label("Add the agenda widget", 15f).apply {
                setPadding(dp(24), dp(10), dp(24), dp(10))
                setOnClickListener { AgendaWidget.pin(this@SettingsActivity) }
            })
        }

        header("Duplicates")
        toggle("Merge look-alikes", "Same title, same start and end, in different calendars.", prefs.mergeLookalikes) { prefs.mergeLookalikes = it }
        toggle("Fold holds into the real event", "Placeholders written by calendar-sync tools hide behind the event they stand for.", prefs.foldHolds) { prefs.foldHolds = it }
        col.addView(label("Hold markers:  " + prefs.holdMarkers.joinToString(",  ").ifEmpty { "none" }, 13f, Theme.TEXT_DIM).apply {
            setPadding(dp(24), dp(6), dp(24), dp(10))
            setOnClickListener { editMarkers() }
        })
        toggle("Hide holds with nothing behind them", "A hold whose real event is in a calendar you switched off.", prefs.hideLoneHolds) { prefs.hideLoneHolds = it }
        toggle("Hide events I declined", "", prefs.hideDeclined) { prefs.hideDeclined = it }
        toggle("Show a dot per extra calendar", "So you can see at a glance where else an event lives.", prefs.showCopies) { prefs.showCopies = it }

        header("Slim side strips")
        note("Long background blocks, like a commute or a stretch of focus time, show as a thin bar at the edge of the day so meetings keep the full width. Any event whose title contains one of these words becomes a strip.")
        val words = prefs.stripWords
        col.addView(label(if (words.isEmpty()) "No words set. Tap to add." else words.joinToString(",  "), 15f).apply {
            setPadding(dp(24), dp(10), dp(24), dp(10))
            setOnClickListener { editWords() }
        })
        for (t in prefs.stripTitles.sorted()) {
            col.addView(label("Pinned:  $t   ✕", 14f, Theme.TEXT_DIM).apply {
                setPadding(dp(24), dp(10), dp(24), dp(10))
                setOnClickListener { prefs.stripTitles = prefs.stripTitles - t; build() }
            })
        }

        header("Which copy to show")
        note("When an event sits in several calendars, the one highest in this list is shown and sets the colour.")
        val order = prefs.accountOrder
        for ((i, account) in order.withIndex()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(24), 0, dp(12), 0) }
            row.addView(label("${i + 1}", 14f, Theme.TEXT_FAINT), LinearLayout.LayoutParams(dp(28), WRAP_CONTENT))
            row.addView(label(account, 15f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            row.addView(arrow("▲", i > 0) { move(order, i, -1) })
            row.addView(arrow("▼", i < order.size - 1) { move(order, i, 1) })
            col.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, dp(48)))
        }

        if (cals.isNotEmpty()) {
            header("Colours")
            val colorOf = prefs.colorOf(cals)
            for (cal in cals.sortedBy { c -> order.indexOf(c.account).let { if (it < 0) 999 else it } }) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(24), 0, dp(24), 0)
                    setOnClickListener { pickColor(cal) }
                }
                row.addView(View(this).apply { background = rounded(colorOf(cal.id), dp(6f).toFloat()) }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(18) })
                row.addView(label(if (cal.primary) cal.account else "${cal.name}  ·  ${cal.account}", 15f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE })
                col.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, dp(48)))
            }
        }

        header("Privacy")
        note("Monocal reads the calendars Android already syncs to this phone. It asks for read access only, so it cannot edit or delete anything. It has no internet permission, so it sends nothing anywhere itself. When you tap a place or a Join button, that one address is handed to your maps or browser app.")
    }

    private fun move(order: List<String>, i: Int, by: Int) {
        val m = order.toMutableList()
        val x = m.removeAt(i); m.add(i + by, x)
        prefs.accountOrder = m
        build()
    }

    private fun editWords() {
        val input = EditText(this).apply { setText(prefs.stripWords.joinToString(", ")); setSelection(text.length); hint = "commute, focus time" }
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(input) }
        AlertDialog.Builder(this).setTitle("Words that make a slim strip").setMessage("Separate with commas.")
            .setView(box)
            .setPositiveButton("Save") { _, _ -> prefs.stripWords = input.text.toString().split(',').map { it.trim() }.filter { it.isNotEmpty() }; build() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun editMarkers() {
        val input = EditText(this).apply { setText(prefs.holdMarkers.joinToString(", ")); setSelection(text.length); hint = Holds.KNOWN.take(2).joinToString(", ") }
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(input) }
        AlertDialog.Builder(this).setTitle("Text that marks a hold")
            .setMessage("A sync tool leaves the same text, usually its web address, in the notes of every placeholder it makes. List one per tool, separated by commas. Anything under ${Holds.MIN_MARKER} characters is ignored: it would match real meetings.")
            .setView(box)
            .setPositiveButton("Save") { _, _ -> prefs.holdMarkers = input.text.toString().split(','); build() }
            .setNeutralButton("Reset") { _, _ -> prefs.holdMarkers = Holds.KNOWN; build() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pickColor(cal: Cal) {
        AlertDialog.Builder(this).setTitle(if (cal.primary) cal.account else cal.name)
            .setItems(Theme.PALETTE_NAMES + "Calendar's own colour") { _, which ->
                val c = prefs.colors.toMutableMap()
                if (which < Theme.PALETTE.size) c[cal.key] = Theme.PALETTE[which] else c.remove(cal.key)
                prefs.colors = c
                build()
            }.show()
    }

    private fun header(text: String) =
        col.addView(label(text, 13f, Theme.ACCENT, bold = true).apply { setPadding(dp(24), dp(28), dp(24), dp(8)) })

    private fun note(text: String) =
        col.addView(label(text, 13f, Theme.TEXT_DIM).apply { setPadding(dp(24), 0, dp(24), dp(8)) })

    private fun toggle(title: String, sub: String, on: Boolean, set: (Boolean) -> Unit) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(24), dp(10), dp(16), dp(10)) }
        val text = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        text.addView(label(title, 15f))
        if (sub.isNotEmpty()) text.addView(label(sub, 12.5f, Theme.TEXT_FAINT))
        val sw = Switch(this).apply { isChecked = on; setOnCheckedChangeListener { _, v -> set(v) } }
        row.addView(text, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        row.addView(sw)
        row.setOnClickListener { sw.toggle() }
        col.addView(row)
    }

    private fun arrow(glyph: String, enabled: Boolean, act: () -> Unit) =
        label(glyph, 14f, if (enabled) Theme.TEXT_DIM else Theme.LINE).apply {
            gravity = Gravity.CENTER
            minWidth = dp(44); minHeight = dp(44)
            if (enabled) setOnClickListener { act() }
        }
}
