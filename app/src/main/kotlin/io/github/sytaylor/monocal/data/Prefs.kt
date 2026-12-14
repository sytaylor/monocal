package io.github.sytaylor.monocal.data

import android.content.Context
import android.content.SharedPreferences
import io.github.sytaylor.monocal.BuildConfig
import io.github.sytaylor.monocal.core.Cal
import io.github.sytaylor.monocal.core.Dedupe
import io.github.sytaylor.monocal.core.Holds
import io.github.sytaylor.monocal.core.Instance
import io.github.sytaylor.monocal.core.Strips
import io.github.sytaylor.monocal.render.Theme

/**
 * Starting values for a first run. None of them are in the source: they are read at build time
 * from `personal.properties`, a file that stays out of version control, so a public build
 * carries nothing about whoever built it. With no such file every list here is empty.
 */
object Defaults {
    private fun list(s: String): List<String> = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** Accounts shown on first run, in order of preference. Every other account starts switched off. Empty: all start on. */
    val ACCOUNTS: List<String> = list(BuildConfig.SEED_ACCOUNTS)

    /**
     * Words that turn an event into a slim side strip instead of a full block. Editable in Settings.
     * Empty in a public build: what counts as background is different for everybody.
     */
    val STRIP_WORDS: List<String> = list(BuildConfig.SEED_STRIP_WORDS)
}

class Prefs(ctx: Context) {
    companion object {
        val VIEWS = setOf("schedule", "day", "3day", "week", "month")
    }

    private val sp: SharedPreferences = ctx.applicationContext.getSharedPreferences("monocal", Context.MODE_PRIVATE)

    // A stored value of the wrong type must not crash every launch. Read it as missing instead.
    private fun str(key: String, def: String): String = try { sp.getString(key, def) ?: def } catch (e: ClassCastException) { def }
    private fun strs(key: String): Set<String> = try { sp.getStringSet(key, null)?.toSet() ?: emptySet() } catch (e: ClassCastException) { emptySet() }
    private fun bool(key: String, def: Boolean): Boolean = try { sp.getBoolean(key, def) } catch (e: ClassCastException) { def }

    var view: String
        get() = str("view", "schedule").takeIf { it in VIEWS } ?: "schedule"
        set(v) = sp.edit().putString("view", v).apply()

    var mergeLookalikes: Boolean by flag("mergeLookalikes", true)
    var foldHolds: Boolean by flag("foldHolds", true)
    var hideLoneHolds: Boolean by flag("hideLoneHolds", false)
    var hideDeclined: Boolean by flag("hideDeclined", true)
    var showCopies: Boolean by flag("showCopies", true)
    /** The permission dialog has been refused at least once. Lets us tell a second, final refusal from a dismissed dialog. */
    var deniedOnce: Boolean by flag("deniedOnce", false)

    /** Words that turn an event into a side strip. */
    var stripWords: List<String>
        get() = str("stripWords", Defaults.STRIP_WORDS.joinToString(", ")).split(',').map { it.trim() }.filter { it.isNotEmpty() }
        set(v) = sp.edit().putString("stripWords", v.joinToString(", ")).apply()

    /** Text that marks an event as a sync tool's hold. Starts as [Holds.KNOWN]. */
    var holdMarkers: List<String>
        get() = Holds.markers(str("holdMarkers", Holds.KNOWN.joinToString(", ")).split(','))
        set(v) = sp.edit().putString("holdMarkers", Holds.markers(v).joinToString(", ")).apply()

    /** Exact titles pinned as side strips from the event sheet, normalised. */
    var stripTitles: Set<String>
        get() = strs("stripTitles")
        set(v) = sp.edit().putStringSet("stripTitles", v).apply()

    val options: Dedupe.Options
        get() = Dedupe.Options(mergeLookalikes, foldHolds, hideDeclined, hideLoneHolds, Strips.matcher(stripWords, stripTitles))

    /**
     * Calendars switched off, by [Cal.key]. Saved against the calendar's account and address,
     * not its row number, which the phone can hand to a different calendar later.
     */
    var hidden: Set<String>
        get() = strs("hiddenCalendars")
        set(v) = sp.edit().putStringSet("hiddenCalendars", v).apply()

    /** Row ids of the calendars switched off, for the calendars now on the phone. */
    fun hiddenIds(cals: List<Cal>): Set<Long> = hidden.let { h -> cals.filter { isHidden(it, h) }.map { it.id }.toSet() }

    /** Settings saved before the calendar's name joined its key are still honoured. */
    fun isHidden(cal: Cal, h: Set<String> = hidden): Boolean = cal.key in h || cal.legacyKey in h

    var accountOrder: List<String>
        get() = str("accountOrder", "").split('\n').filter { it.isNotEmpty() }
        set(v) = sp.edit().putString("accountOrder", v.joinToString("\n")).apply()

    /** Colour chosen per calendar, by [Cal.key]. Stored as "colour key", one entry per calendar. */
    var colors: Map<String, Int>
        get() = strs("calendarColors").mapNotNull {
            val cut = it.indexOf(' '); if (cut <= 0) return@mapNotNull null
            it.substring(cut + 1) to (it.substring(0, cut).toIntOrNull() ?: return@mapNotNull null)
        }.toMap()
        set(v) = sp.edit().putStringSet("calendarColors", v.entries.map { "${it.value} ${it.key}" }.toSet()).apply()

    /**
     * Brings stored settings in line with the calendars now on the phone.
     * New accounts join the end of the order. A first run applies the seed.
     */
    fun reconcile(cals: List<Cal>) {
        val accounts = cals.map { it.account }.distinct()
        val known = accountOrder
        if (!bool("seeded", false) && cals.isNotEmpty()) {
            val seed = Defaults.ACCOUNTS.filter { s -> accounts.any { it.equals(s, true) } }.map { s -> accounts.first { it.equals(s, true) } }
            val order = seed + accounts.filter { it !in seed }
            accountOrder = order
            if (seed.isNotEmpty()) hidden = cals.filter { it.account !in seed }.map { it.key }.toSet()
            // Keep the colours already chosen in the calendar app. Only where two accounts' main
            // calendars share one (Google gives most the same default) is the later one handed its own.
            val c = HashMap<String, Int>()
            val taken = HashSet<Int>()
            for (a in order) for (cal in cals.filter { it.account == a && it.primary }) {
                val own = cal.color or (0xFF shl 24)
                if (taken.add(own)) continue
                val spare = Theme.PALETTE.firstOrNull { it !in taken } ?: continue
                taken.add(spare); c[cal.key] = spare
            }
            colors = c
            sp.edit().putBoolean("seeded", true).apply()
        } else {
            val fresh = accounts.filter { it !in known }
            if (fresh.isNotEmpty()) accountOrder = known + fresh
        }
    }

    fun colorOf(cals: List<Cal>): (Long) -> Int {
        val over = colors
        val base = cals.associate { it.id to (over[it.key] ?: over[it.legacyKey] ?: (it.color or (0xFF shl 24))) }
        return { id -> base[id] ?: Theme.PALETTE[10] }
    }

    /** Lower is better: the account order first, then an account's main calendar before its extras. */
    fun rank(cals: List<Cal>): (Instance) -> Int {
        val order = accountOrder
        val byId = cals.associateBy { it.id }
        return { i ->
            val c = byId[i.calId]
            val a = order.indexOf(c?.account).let { if (it < 0) 999 else it }
            a * 2 + if (c?.primary == true) 0 else 1
        }
    }

    private fun flag(key: String, def: Boolean) = object : kotlin.properties.ReadWriteProperty<Prefs, Boolean> {
        override fun getValue(thisRef: Prefs, property: kotlin.reflect.KProperty<*>) = bool(key, def)
        override fun setValue(thisRef: Prefs, property: kotlin.reflect.KProperty<*>, value: Boolean) = sp.edit().putBoolean(key, value).apply()
    }
}
