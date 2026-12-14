package io.github.sytaylor.monocal.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.sytaylor.monocal.core.Cal
import io.github.sytaylor.monocal.render.Theme

internal fun Context.dp(v: Float): Int = Math.round(v * resources.displayMetrics.density)
internal fun Context.dp(v: Int): Int = dp(v.toFloat())

internal fun Context.label(text: CharSequence, sizeSp: Float, color: Int = Theme.TEXT, bold: Boolean = false): TextView =
    TextView(this).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

internal fun rounded(color: Int, radius: Float, strokeColor: Int = 0, strokeWidth: Int = 0) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radius
    if (strokeWidth > 0) setStroke(strokeWidth, strokeColor)
}

/** Side panel: pick a view, switch calendars on and off. Same job as Google Calendar's. */
@SuppressLint("ViewConstructor")
class Drawer(
    ctx: Context,
    private val onMode: (String) -> Unit,
    private val onToggle: (Cal) -> Unit,
    private val onSettings: () -> Unit,
    /** Null when the home screen cannot take a widget on request. */
    private val onWidget: (() -> Unit)? = null,
) : FrameLayout(ctx) {

    companion object {
        val MODES = listOf("schedule" to "Schedule", "day" to "Day", "3day" to "3 days", "week" to "Week", "month" to "Month")
    }

    private val scrim = View(ctx).apply { setBackgroundColor(0x99000000.toInt()); alpha = 0f; setOnClickListener { close() } }
    private val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, ctx.dp(12), 0, ctx.dp(24)) }
    private val panel = ScrollView(ctx).apply {
        background = rounded(Theme.SURFACE, 0f).apply { cornerRadii = floatArrayOf(0f, 0f, ctx.dp(20f).toFloat(), ctx.dp(20f).toFloat(), ctx.dp(20f).toFloat(), ctx.dp(20f).toFloat(), 0f, 0f) }
        addView(list)
        isClickable = true
    }
    private val panelWidth = ctx.dp(304)
    var isOpen = false
        private set

    init {
        addView(scrim, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(panel, LayoutParams(panelWidth, MATCH_PARENT, Gravity.START))
        panel.translationX = -panelWidth.toFloat()
        visibility = GONE
    }

    fun open() {
        isOpen = true
        visibility = VISIBLE
        scrim.animate().alpha(1f).setDuration(180).start()
        panel.animate().translationX(0f).setDuration(180).start()
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        scrim.animate().alpha(0f).setDuration(150).start()
        panel.animate().translationX(-panelWidth.toFloat()).setDuration(150).withEndAction { visibility = GONE }.start()
    }

    fun bind(cals: List<Cal>, accountOrder: List<String>, hidden: Set<Long>, colorOf: (Long) -> Int, mode: String, summary: String) {
        val ctx = context
        list.removeAllViews()
        list.addView(ctx.label("Monocal", 22f).apply { setPadding(ctx.dp(24), ctx.dp(12), ctx.dp(24), ctx.dp(2)) })
        list.addView(ctx.label(summary, 12f, Theme.TEXT_FAINT).apply { setPadding(ctx.dp(24), 0, ctx.dp(24), ctx.dp(12)) })

        for ((key, name) in MODES) {
            val on = key == mode
            list.addView(ctx.label(name, 14f, if (on) Theme.ACCENT else Theme.TEXT, bold = true).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(ctx.dp(24), 0, ctx.dp(24), 0)
                if (on) background = rounded(Theme.mix(Theme.ACCENT, Theme.SURFACE, 0.82f), ctx.dp(24f).toFloat())
                setOnClickListener { close(); onMode(key) }
            }, LinearLayout.LayoutParams(MATCH_PARENT, ctx.dp(48)).apply { marginEnd = ctx.dp(12) })
        }
        divider()

        val accounts = cals.map { it.account }.distinct().sortedBy { a -> accountOrder.indexOf(a).let { if (it < 0) 999 else it } }
        for (account in accounts) {
            list.addView(ctx.label(account, 12f, Theme.TEXT_FAINT, bold = true).apply { setPadding(ctx.dp(24), ctx.dp(14), ctx.dp(24), ctx.dp(4)) })
            val own = cals.filter { it.account == account }
            // Some sync adapters mark every calendar in an account as its main one. Name them, then, or they all read "Events".
            val oneMain = own.count { it.primary } == 1
            for (cal in own.sortedBy { !it.primary }) {
                val shown = cal.id !in hidden
                val color = colorOf(cal.id)
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(ctx.dp(24), 0, ctx.dp(16), 0)
                    setOnClickListener { onToggle(cal) }
                }
                row.addView(View(ctx).apply {
                    background = if (shown) rounded(color, ctx.dp(4f).toFloat()) else rounded(0, ctx.dp(4f).toFloat(), color, ctx.dp(2))
                }, LinearLayout.LayoutParams(ctx.dp(18), ctx.dp(18)))
                row.addView(ctx.label(if (cal.primary && oneMain) "Events" else cal.name, 14f, if (shown) Theme.TEXT else Theme.TEXT_FAINT).apply {
                    setPadding(ctx.dp(18), 0, 0, 0); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                })
                list.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, ctx.dp(44)))
            }
        }
        divider()
        if (onWidget != null) list.addView(ctx.label("Add widget to home screen", 14f, bold = true).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dp(24), 0, ctx.dp(24), 0)
            setOnClickListener { close(); onWidget.invoke() }
        }, LinearLayout.LayoutParams(MATCH_PARENT, ctx.dp(48)))
        list.addView(ctx.label("Settings", 14f, bold = true).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dp(24), 0, ctx.dp(24), 0)
            setOnClickListener { close(); onSettings() }
        }, LinearLayout.LayoutParams(MATCH_PARENT, ctx.dp(48)))
    }

    private fun divider() {
        list.addView(View(context).apply { setBackgroundColor(Theme.LINE) },
            LinearLayout.LayoutParams(MATCH_PARENT, context.dp(1)).apply { topMargin = context.dp(8); bottomMargin = context.dp(4) })
    }
}
