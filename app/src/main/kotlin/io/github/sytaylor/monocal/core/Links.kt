package io.github.sytaylor.monocal.core

/** Pulls a join link out of the mess that Meet, Zoom and Teams leave in descriptions. */
object Links {
    /**
     * A calendar entry's text is written by whoever sent the invitation, so a link found in it is
     * only offered when its host is one of these, or a subdomain of one. The host must match in full:
     * "notzoom.us" and "zoom.us.example.com" are other people's sites.
     */
    private class Service(val label: String, val hosts: List<String>, path: String) {
        val path = Regex("^(?:$path)", RegexOption.IGNORE_CASE)
    }

    /** What may follow the host. Capped, so a page of back-to-back addresses cannot make the search slow. */
    private const val REST = "[^\\s\"'<>)\\\\]{1,2000}"
    private val SERVICES = listOf(
        Service("Google Meet", listOf("meet.google.com"), "(?:lookup/)?[a-z0-9\\-]+"),
        Service("Zoom", listOf("zoom.us", "zoom.com", "zoomgov.com"), "(?:j|my|w|s)/$REST"),
        Service("Teams", listOf("teams.microsoft.com", "teams.live.com"), "(?:meet|l/meetup-join)/$REST"),
        Service("Webex", listOf("webex.com"), REST),
    )

    /**
     * Any https address. Deliberately plain: one character class after another, no nested repeats.
     * A cleverer pattern here overflowed the stack on a long run of "a.a.a." and would have
     * crashed the app when such an event was tapped. Which site it is gets decided in [onHost].
     */
    private val URL = Regex("https://([a-z0-9.\\-]{1,253}(?::443)?)/($REST)", RegexOption.IGNORE_CASE)

    private const val MAX_ADDRESSES = 300

    data class Join(val label: String, val url: String)

    fun find(vararg texts: String): Join? {
        val found = ArrayList<Pair<String, String>>()
        for (raw in texts) {
            if (raw.isEmpty()) continue
            val t = raw.replace("&nbsp;", " ").replace("&amp;", "&")
            // Try every place an address starts, not only the first: Google wraps links as
            // https://www.google.com/url?q=https://zoom.us/j/..., and the one we want is the inner one.
            var k = t.indexOf("://")
            var tries = 0
            // No real invitation holds hundreds of addresses. One built to waste time does, so stop looking.
            while (k >= 0 && tries++ < MAX_ADDRESSES) {
                val start = k - 5
                if (start >= 0 && t.regionMatches(start, "https", 0, 5, ignoreCase = true)) {
                    URL.matchAt(t, start)?.let { found.add(it.groupValues[1] to it.groupValues[2]) }
                }
                k = t.indexOf("://", k + 3)
            }
        }
        for (s in SERVICES) for ((authority, rest) in found) {
            if (!onHost("https://$authority/", s.hosts)) continue
            val path = s.path.find(rest)?.value?.trimEnd('.', ',', ';', ':', '!', '?') ?: continue
            if (path.isNotEmpty()) return Join(s.label, "https://${authority.lowercase().removeSuffix(":443")}/$path")
        }
        return null
    }

    /** The one place that decides whether an address belongs to a service. */
    internal fun onHost(url: String, hosts: List<String>): Boolean {
        if (!url.startsWith("https://", ignoreCase = true)) return false
        val rest = url.substring(8)
        val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
        var authority = (if (end < 0) rest else rest.substring(0, end)).lowercase()
        if (authority.endsWith(":443")) authority = authority.dropLast(4)
        if (authority.isEmpty() || authority.any { !(it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-') }) return false
        return hosts.any { authority == it || authority.endsWith(".$it") }
    }

    private const val FENCE = "-::~:~::~"
    private const val FENCE_END = "~:~::-"
    private val BREAK = Regex("<br\\s*/?>|</p>|</div>|</li>", RegexOption.IGNORE_CASE)
    /** Only things shaped like an HTML tag. "Bob <bob@example.com>" and "x < 3 and y > 2" are text and stay. */
    private val TAG = Regex("</?[a-zA-Z][a-zA-Z0-9]*(?:\\s[^<>]*)?/?>")
    private val BLANK_LINES = Regex("\\n{3,}")

    /** Description with HTML tags and the "do not edit this section" conference boilerplate removed. */
    fun cleanDescription(d: String): String {
        var s = stripFenced(d)
        s = TAG.replace(BREAK.replace(s, "\n"), "")
        s = s.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")
        return BLANK_LINES.replace(s, "\n\n").trim()
    }

    /**
     * Removes each block that Google Calendar fences with a row of "-::~:~::~ ... ~:~::-".
     * Written as a single forward pass. The pattern this replaces could be made to backtrack for
     * minutes by a description built for the purpose, freezing the app when the event was tapped.
     */
    private fun stripFenced(d: String): String {
        var out: StringBuilder? = null
        var pos = 0
        while (true) {
            val open = d.indexOf(FENCE, pos)
            if (open < 0) break
            val openTail = d.indexOf(FENCE_END, open + FENCE.length)
            if (openTail < 0) break
            // The closing fence: the next one that ends on its own line.
            var from = openTail + FENCE_END.length
            var closeEnd = -1
            while (true) {
                val close = d.indexOf(FENCE, from)
                if (close < 0) break
                val lineEnd = d.indexOf('\n', close).let { if (it < 0) d.length else it }
                // Last fence ending on this line. Looks no further back than the line itself.
                var tail = lineEnd - FENCE_END.length
                while (tail >= close + FENCE.length && !d.startsWith(FENCE_END, tail)) tail--
                if (tail >= close + FENCE.length) { closeEnd = tail + FENCE_END.length; break }
                from = lineEnd
            }
            if (closeEnd < 0) break
            (out ?: StringBuilder(d.length).also { out = it }).append(d, pos, open)
            pos = closeEnd
        }
        return out?.append(d, pos, d.length)?.toString() ?: d
    }
}
