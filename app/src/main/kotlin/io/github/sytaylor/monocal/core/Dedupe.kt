package io.github.sytaylor.monocal.core

/**
 * Folds duplicate calendar entries into one. Reads only. Never touches the calendars.
 *
 * Three kinds of duplicate show up when one person runs several Google accounts:
 *
 *  1. The same meeting, invited to two of your addresses. Same Google event id.
 *  2. Look-alikes. Someone made the event twice, or forwarded it. Same title, same start, same end.
 *  3. Holds. A sync tool (Reclaim, Clockwise) wrote "Busy" into calendar B because
 *     calendar A has a meeting then. Same start and end as the real event, different title.
 *
 * Kinds 1 and 2 merge into one entry. Kind 3 hides behind the real event it shadows.
 *
 * One guard. Kind 2 matches on text that a stranger can choose: anyone who knows a meeting's
 * title and time can send an invitation that looks the same. So:
 *
 *  - an entry you have not vouched for (an invitation still waiting, or one you declined) folds
 *    into a look-alike only when the look-alike is one you have vouched for, and then it folds
 *    behind it: it is never the copy shown and never supplies the join link;
 *  - two entries that merely look alike, neither vouched for, are not folded at all. Both show.
 *
 * Copies that share a Google event id and an organiser are the same event, so vouching for one
 * vouches for all of them and the account order alone picks which is shown. That link is as
 * strong as the id: someone already invited to a meeting, forging both its id and its organiser,
 * is outside what this guard can catch.
 */
object Dedupe {

    data class Options(
        val mergeLookalikes: Boolean = true,
        val foldHolds: Boolean = true,
        val hideDeclined: Boolean = true,
        /** Drop holds that shadow nothing we can see. */
        val hideLoneHolds: Boolean = false,
        /** Marks events to draw as slim side strips. See [Strips]. */
        val strip: (Instance) -> Boolean = { false },
        /**
         * The user's own addresses: every account on the phone and every calendar's own address,
         * lower case. An organiser not in here is somebody else. See the look-alike rule in [run].
         */
        val mine: Set<String> = emptySet(),
    )

    /**
     * @param rank lower wins. Decides which copy we show when several calendars hold the event.
     */
    fun run(all: List<Instance>, opt: Options = Options(), rank: (Instance) -> Int = { 0 }): List<DisplayEvent> {
        val live = if (opt.hideDeclined) all.filter { it.rsvp != Rsvp.DECLINED } else all
        val real = live.filter { !it.isHold }
        val holds = live.filter { it.isHold }

        // Union-find over the real events.
        val parent = IntArray(real.size) { it }
        fun find(x: Int): Int {
            var r = x
            while (parent[r] != r) r = parent[r]
            var c = x
            while (parent[c] != r) { val n = parent[c]; parent[c] = r; c = n }
            return r
        }
        val seen = HashMap<String, Int>()
        fun link(key: String?, i: Int) {
            if (key == null) return
            val prev = seen.putIfAbsent(key, i) ?: return
            parent[find(i)] = find(prev)
        }
        // Event ids that some copy is vouched for. Every copy with that id is the same event, so all of them are trusted.
        val vouchedIds = HashSet<String>()
        for ((i, e) in real.withIndex()) {
            val id = idKey(e)
            link(id, i)
            if (id != null && e.vouched) vouchedIds.add(id)
        }
        fun trusted(e: Instance): Boolean = e.vouched || idKey(e)?.let { it in vouchedIds } == true

        if (opt.mergeLookalikes) {
            // A daily meeting is hundreds of entries with one title. Tidy each distinct title once.
            val tidy = HashMap<String, String>()
            val alike = HashMap<String, MutableList<Int>>()
            for ((i, e) in real.withIndex()) lookKey(e, tidy.getOrPut(e.title) { normTitle(e.title) })?.let { alike.getOrPut(it) { ArrayList() }.add(i) }
            // Two meetings with the same title at the same time, each organised by a different
            // outside person, are two meetings: a double-booking, and the one thing a calendar
            // must not hide. So look-alikes fold freely only when at most one outside organiser
            // is involved (you made it twice, or it reached you twice). With two or more, each
            // organiser's entries fold among themselves and no further.
            fun outsider(e: Instance): String? = e.organizer.lowercase().takeIf { it.isNotEmpty() && it !in opt.mine }
            // Fold a set of look-alikes only when you have vouched for one of them. See the guard above.
            fun fold(set: List<Int>) { if (set.size > 1 && set.any { trusted(real[it]) }) for (i in set) parent[find(i)] = find(set[0]) }
            for (set in alike.values) {
                if (set.size < 2) continue
                val by = set.groupBy { outsider(real[it]) }
                if (by.keys.count { it != null } <= 1) fold(set) else by.values.forEach(::fold)
            }
        }

        val groups = LinkedHashMap<Int, MutableList<Instance>>()
        for ((i, e) in real.withIndex()) groups.getOrPut(find(i)) { ArrayList() }.add(e)

        val order = compareBy<Instance>({ if (trusted(it)) 0 else 1 }, { rank(it) }, { rsvpOrder(it.rsvp) }, { it.calId }, { it.eventId })
        class Building(val copies: List<Instance>) { val holds = ArrayList<Instance>() }
        val built = groups.values.map { Building(it.sortedWith(order)) }

        // Attach each hold to a real event in the same slot.
        val bySlot = HashMap<String, MutableList<Building>>()
        for (b in built) bySlot.getOrPut(slotKey(b.copies[0])) { ArrayList() }.add(b)
        val lone = LinkedHashMap<String, MutableList<Instance>>()
        for (h in holds) {
            val hosts = if (opt.foldHolds) bySlot[slotKey(h)] else null
            // Prefer a host in another calendar: a hold shadows something elsewhere.
            val host = hosts?.firstOrNull { b -> b.copies.any { it.calId != h.calId } } ?: hosts?.firstOrNull()
            if (host != null) host.holds.add(h)
            else lone.getOrPut(if (opt.foldHolds) slotKey(h) else "${h.calId}/${h.eventId}/${h.begin}") { ArrayList() }.add(h)
        }

        val out = ArrayList<DisplayEvent>(built.size + lone.size)
        for (b in built) {
            // May be empty: an invitation nobody has answered is shown, but nothing in it is trusted.
            val sure = b.copies.filter(::trusted)
            out.add(DisplayEvent(b.copies[0], b.copies, b.holds, strip = b.copies.any(opt.strip), trusted = sure))
        }
        if (!opt.hideLoneHolds) for (g in lone.values) {
            // Two tools holding the same slot for a source we cannot see: show one.
            val s = g.sortedWith(order)
            out.add(DisplayEvent(s[0], listOf(s[0]), s.drop(1)))
        }
        return out.sortedWith(compareBy<DisplayEvent>({ it.primary.begin }, { !it.primary.allDay }, { it.primary.end.inv() }, { it.primary.title }))
    }

    private val RECUR_SUFFIX = Regex("_\\d{8}(T\\d{6}Z)?$")
    private val SPACES = Regex("\\s+")

    /** Same Google event, same occurrence. */
    fun idKey(e: Instance): String? {
        val id = e.syncId?.takeIf { it.isNotBlank() }?.replace(RECUR_SUFFIX, "") ?: e.uid?.takeIf { it.isNotBlank() } ?: return null
        // The organiser is part of the key: an id alone can be copied by anyone who has seen it.
        return "id|$id|${e.begin}|${e.organizer.lowercase()}"
    }

    fun lookKey(e: Instance): String? = lookKey(e, normTitle(e.title))

    private fun lookKey(e: Instance, tidyTitle: String): String? =
        if (tidyTitle.isEmpty()) null else "look|$tidyTitle|${slotKey(e)}"

    fun slotKey(e: Instance): String = "${e.begin}|${e.end}|${e.allDay}"

    /** Titles that look the same compare the same: case, spacing and invisible characters are ignored. */
    fun normTitle(s: String): String = Clean.visible(s).lowercase().replace(SPACES, " ").trim()

    private fun rsvpOrder(r: Int) = when (r) {
        Rsvp.ACCEPTED -> 0; Rsvp.NONE -> 1; Rsvp.TENTATIVE -> 2; Rsvp.INVITED -> 3; else -> 4
    }
}
