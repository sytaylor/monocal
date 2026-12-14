package io.github.sytaylor.monocal.ui

import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.github.sytaylor.monocal.core.Clean
import io.github.sytaylor.monocal.core.Dedupe
import io.github.sytaylor.monocal.core.DisplayEvent
import io.github.sytaylor.monocal.core.Instance
import io.github.sytaylor.monocal.core.Links
import io.github.sytaylor.monocal.data.Prefs
import io.github.sytaylor.monocal.data.Snapshot
import io.github.sytaylor.monocal.render.Look
import io.github.sytaylor.monocal.render.Theme

/** Bottom sheet for one event. Shows every copy we folded away, so nothing is ever hidden for good. */
object EventSheet {

    fun show(a: Activity, ev: DisplayEvent, snap: Snapshot, look: Look, prefs: Prefs, onChanged: () -> Unit): Dialog {
        val p = ev.primary
        val d = Dialog(a)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(24), a.dp(20), a.dp(24), a.dp(20)) }

        // Title
        val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(View(a).apply { background = rounded(look.colorOf(p.calId), a.dp(5f).toFloat()) },
            LinearLayout.LayoutParams(a.dp(18), a.dp(18)).apply { topMargin = a.dp(6); marginEnd = a.dp(16) })
        // An invitation's sender chooses the title and the place. Neither may take over the sheet.
        head.addView(a.label(look.title(ev), 22f).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END })
        col.addView(head)

        // When
        val first = p.startDay(look.zone); val last = p.endDay(look.zone)
        val whenText = when {
            p.allDay && first == last -> look.fullDay(first)
            p.allDay -> "${look.fullDay(first)} – ${look.fullDay(last)}"
            first == last -> "${look.fullDay(first)}  ·  ${look.time(p.begin)} – ${look.time(p.end)}"
            else -> "${look.fullDay(first)} ${look.time(p.begin)} – ${look.fullDay(last)} ${look.time(p.end)}"
        }
        col.addView(a.label(whenText, 14f, Theme.TEXT_DIM).apply { setPadding(a.dp(34), a.dp(4), 0, 0) })
        if (p.location.isNotBlank()) col.addView(line(a, p.location.trim(), Theme.TEXT_DIM).apply {
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
            setOnClickListener { open(a, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(p.location)))) }
        })

        // Join. The main button only ever uses a link from a copy you have vouched for.
        val sure = ev.trusted
        val join = Links.find(*texts(sure))
        if (join != null) col.addView(a.label("Join with ${join.label}", 14f, Theme.ON_ACCENT, bold = true).apply {
            gravity = Gravity.CENTER
            background = rounded(Theme.ACCENT, a.dp(22f).toFloat())
            setOnClickListener { open(a, Intent(Intent.ACTION_VIEW, Uri.parse(join.url))) }
        }, LinearLayout.LayoutParams(a.dp(220), a.dp(44)).apply { topMargin = a.dp(16); marginStart = a.dp(34) })
        else {
            // The only link is in a look-alike invitation you have not answered. It may well be the
            // real one, so it is offered, but plainly labelled and never dressed as the main button.
            val loose = Links.find(*texts(ev.copies.filter { it !in sure }))
            if (loose != null) col.addView(a.label("Join with ${loose.label}  ·  link from an invitation you have not answered", 13f, Theme.TEXT_DIM, bold = true).apply {
                gravity = Gravity.CENTER
                maxLines = 2
                setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8))
                background = rounded(0, a.dp(22f).toFloat(), Theme.LINE, a.dp(1))
                setOnClickListener { open(a, Intent(Intent.ACTION_VIEW, Uri.parse(loose.url))) }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = a.dp(16); marginStart = a.dp(34) })
        }

        // Where it lives
        section(a, col, if (ev.hiddenCount == 0) "Calendar" else "On ${ev.calIds.size} calendars  ·  ${ev.hiddenCount} hidden here")
        val shownId = Dedupe.idKey(p)
        for (i in ev.copies) col.addView(copyRow(a, i, snap, look, hold = false, shown = i === p,
            note = when {
                i === p -> "shown"
                i !in sure -> "look-alike, not answered"
                shownId != null && Dedupe.idKey(i) == shownId -> "same event"
                else -> "same title and time"
            }))
        for (h in ev.holds) col.addView(copyRow(a, h, snap, look, hold = true, shown = false, note = "hold: \"${h.title.trim()}\""))

        // Notes
        // Fourteen lines are shown, so there is no reason to lay out sixty thousand characters to find them.
        val notes = Clean.cut(Links.cleanDescription(p.description), 2_000)
        if (notes.isNotEmpty() && !p.isHold) {
            section(a, col, "Notes")
            col.addView(a.label(notes, 14f, Theme.TEXT_DIM).apply {
                maxLines = 14; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(a.dp(34), 0, 0, 0)
                // Fourteen lines to start with. Tap for the rest.
                setOnClickListener { maxLines = if (maxLines == 14) Int.MAX_VALUE else 14 }
            })
        }

        // Side strip: let long background blocks (a commute, focus time) step aside for meetings.
        if (!p.allDay && !p.isHold) {
            val key = Dedupe.normTitle(p.title)
            val pinned = key in prefs.stripTitles
            val text = when {
                pinned -> "Show at full size again"
                ev.strip -> "Slim strip set by a keyword  ·  edit in Settings"
                else -> "Show events with this title as a slim strip"
            }
            col.addView(a.label(text, 14f, Theme.TEXT_DIM, bold = true).apply {
                gravity = Gravity.CENTER
                background = rounded(0, a.dp(22f).toFloat(), Theme.LINE, a.dp(1))
                setOnClickListener {
                    if (ev.strip && !pinned) a.startActivity(Intent(a, SettingsActivity::class.java))
                    else { prefs.stripTitles = if (pinned) prefs.stripTitles - key else prefs.stripTitles + key; onChanged() }
                    d.dismiss()
                }
            }, LinearLayout.LayoutParams(MATCH_PARENT, a.dp(44)).apply { topMargin = a.dp(24) })
        }

        col.addView(a.label("Open in calendar app", 14f, Theme.ACCENT, bold = true).apply {
            gravity = Gravity.CENTER
            background = rounded(0, a.dp(22f).toFloat(), Theme.LINE, a.dp(1))
            setOnClickListener { openEvent(a, p) }
        }, LinearLayout.LayoutParams(MATCH_PARENT, a.dp(44)).apply { topMargin = a.dp(12) })

        d.setContentView(ScrollView(a).apply { addView(col) })
        d.window?.apply {
            val r = a.dp(28f).toFloat()
            setBackgroundDrawable(rounded(Theme.SURFACE, 0f).apply { cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) })
            setLayout(MATCH_PARENT, WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
        }
        d.show()
        return d
    }

    private fun texts(from: List<Instance>): Array<String> = (from.map { it.location } + from.map { it.description }).toTypedArray()

    private fun section(a: Activity, col: LinearLayout, text: String) =
        col.addView(a.label(text, 12f, Theme.TEXT_FAINT, bold = true).apply { setPadding(a.dp(34), a.dp(22), 0, a.dp(6)) })

    private fun line(a: Activity, text: String, color: Int): TextView =
        a.label(text, 14f, color).apply { setPadding(a.dp(34), a.dp(6), 0, 0) }

    private fun copyRow(a: Activity, i: Instance, snap: Snapshot, look: Look, hold: Boolean, shown: Boolean, note: String): View {
        val cal = snap.calById[i.calId]
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(a.dp(34), a.dp(7), 0, a.dp(7))
            setOnClickListener { openEvent(a, i) }
        }
        row.addView(View(a).apply { background = rounded(look.colorOf(i.calId), a.dp(6f).toFloat()) },
            LinearLayout.LayoutParams(a.dp(12), a.dp(12)).apply { marginEnd = a.dp(12) })
        val who = cal?.account ?: "Unknown calendar"
        row.addView(a.label("$who  ·  $note", 14f, if (shown) Theme.TEXT else Theme.TEXT_DIM).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE })
        return row
    }

    private fun openEvent(a: Activity, i: Instance) {
        val intent = Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, i.eventId))
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, i.begin)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, i.end)
            .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, i.allDay)
        open(a, intent)
    }

    private fun open(a: Activity, intent: Intent) {
        try { a.startActivity(intent) } catch (e: ActivityNotFoundException) {
            Toast.makeText(a, "No app can open this", Toast.LENGTH_SHORT).show()
        }
    }
}
