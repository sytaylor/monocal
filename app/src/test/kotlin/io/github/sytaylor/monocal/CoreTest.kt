package io.github.sytaylor.monocal

import org.junit.Test
import io.github.sytaylor.monocal.core.Cal
import io.github.sytaylor.monocal.core.Clean
import io.github.sytaylor.monocal.core.Dedupe
import io.github.sytaylor.monocal.core.Instance
import io.github.sytaylor.monocal.core.Layout
import io.github.sytaylor.monocal.core.Links
import io.github.sytaylor.monocal.core.Rsvp
import io.github.sytaylor.monocal.core.Strips
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val H = 3_600_000L
private const val WORK = 1L
private const val SIDE = 2L
private const val HOME = 3L
private const val CLUB = 4L

private const val RECLAIM = "<i>This event was created by <a href=\"https://app.reclaim.ai/signup\">Reclaim</a>.</i>"

class CoreTest {
    private var nextId = 1L
    private fun ev(cal: Long, title: String, b: Long, e: Long, desc: String = "", sync: String? = null,
                   rsvp: Int = Rsvp.NONE, allDay: Boolean = false, by: String = "") =
        Instance(nextId++, cal, title, b, e, allDay, description = desc, organizer = by, syncId = sync, rsvp = rsvp)

    private fun join(e: io.github.sytaylor.monocal.core.DisplayEvent) =
        Links.find(*(e.trusted.map { it.location } + e.trusted.map { it.description }).toTypedArray())?.url

    private val rank: (Instance) -> Int = { listOf(WORK, SIDE, CLUB, HOME).indexOf(it.calId) }

    // ---- Dedupe ----

    @Test fun sameInviteOnTwoAddressesShowsOnce() {
        val out = Dedupe.run(listOf(
            ev(SIDE, "Pipeline review", 10 * H, 11 * H, sync = "abc"),
            ev(HOME, "Pipeline review", 10 * H, 11 * H, sync = "abc"),
        ), rank = rank)
        assertEquals(1, out.size)
        assertEquals(SIDE, out[0].primary.calId, "higher ranked calendar wins")
        assertEquals(listOf(SIDE, HOME), out[0].calIds)
        assertEquals(1, out[0].hiddenCount)
    }

    @Test fun sameIdMergesEvenWhenTitlesDiffer() {
        val out = Dedupe.run(listOf(
            ev(WORK, "Sync", 10 * H, 11 * H, sync = "abc"),
            ev(HOME, "Sync (moved)", 10 * H, 11 * H, sync = "abc"),
        ))
        assertEquals(1, out.size)
    }

    @Test fun recurringExceptionIdMatchesItsSeries() {
        val out = Dedupe.run(listOf(
            ev(WORK, "Standup", 10 * H, 11 * H, sync = "abc_20261215T100000Z"),
            ev(HOME, "Daily standup", 10 * H, 11 * H, sync = "abc"),
        ))
        assertEquals(1, out.size)
    }

    @Test fun lookalikesMergeOnTitleAndTime() {
        val out = Dedupe.run(listOf(
            ev(SIDE, "Team  lunch", 8 * H, 9 * H),
            ev(HOME, "team lunch ", 8 * H, 9 * H),
        ))
        assertEquals(1, out.size)
    }

    @Test fun lookalikesStayApartWhenSwitchedOff() {
        val out = Dedupe.run(listOf(
            ev(SIDE, "Lunch", 12 * H, 13 * H), ev(HOME, "Lunch", 12 * H, 13 * H),
        ), Dedupe.Options(mergeLookalikes = false))
        assertEquals(2, out.size)
    }

    @Test fun sameTitleDifferentTimeIsNotADuplicate() {
        val out = Dedupe.run(listOf(ev(WORK, "Gym", 9 * H, 10 * H), ev(HOME, "Gym", 11 * H, 12 * H)))
        assertEquals(2, out.size)
    }

    @Test fun sameTimeDifferentTitleIsAClashNotADuplicate() {
        val out = Dedupe.run(listOf(ev(WORK, "Board call", 9 * H, 10 * H), ev(HOME, "Dentist", 9 * H, 10 * H)))
        assertEquals(2, out.size)
    }

    @Test fun reclaimHoldHidesBehindTheEventItShadows() {
        val out = Dedupe.run(listOf(
            ev(SIDE, "Project check-in", 14 * H, 15 * H),
            ev(WORK, "Meeting", 14 * H, 15 * H, desc = RECLAIM),
        ), rank = rank)
        assertEquals(1, out.size)
        assertEquals("Project check-in", out[0].primary.title, "the real event shows, even though the hold's calendar ranks higher")
        assertEquals(1, out[0].holds.size)
    }

    @Test fun twoHoldsFromTwoToolsFoldIntoOneEvent() {
        val out = Dedupe.run(listOf(
            ev(HOME, "Dentist", 15 * H, 16 * H),
            ev(WORK, "Personal Commitment", 15 * H, 16 * H, desc = RECLAIM),
            ev(CLUB, "Busy", 15 * H, 16 * H, desc = "Synced by https://www.getclockwise.com"),
        ))
        assertEquals(1, out.size)
        assertEquals(2, out[0].holds.size)
    }

    @Test fun holdWithNoVisibleSourceStillShows() {
        val out = Dedupe.run(listOf(ev(WORK, "Meeting", 14 * H, 15 * H, desc = RECLAIM)))
        assertEquals(1, out.size)
        assertTrue(out[0].isLoneHold)
    }

    @Test fun loneHoldsCanBeHidden() {
        val out = Dedupe.run(listOf(ev(WORK, "Meeting", 14 * H, 15 * H, desc = RECLAIM)), Dedupe.Options(hideLoneHolds = true))
        assertEquals(0, out.size)
    }

    @Test fun realEventNamedBusyIsNotAHold() {
        val out = Dedupe.run(listOf(ev(WORK, "Busy", 17 * H, 18 * H), ev(HOME, "Dinner", 17 * H, 18 * H)))
        assertEquals(2, out.size)
    }

    @Test fun declinedCopiesDropOut() {
        val out = Dedupe.run(listOf(
            ev(WORK, "All hands", 10 * H, 11 * H, sync = "z", rsvp = Rsvp.DECLINED),
            ev(SIDE, "All hands", 10 * H, 11 * H, sync = "z", rsvp = Rsvp.ACCEPTED),
        ))
        assertEquals(1, out.size)
        assertEquals(SIDE, out[0].primary.calId)
    }

    @Test fun threeCopiesAndAHoldCollapseToOne() {
        val out = Dedupe.run(listOf(
            ev(SIDE, "Offsite", 10 * H, 13 * H, sync = "o"),
            ev(HOME, "Offsite", 10 * H, 13 * H, sync = "o"),
            ev(CLUB, "Offsite", 10 * H, 13 * H),
            ev(WORK, "Meeting", 10 * H, 13 * H, desc = RECLAIM),
        ), rank = rank)
        assertEquals(1, out.size)
        assertEquals(3, out[0].hiddenCount)
        assertEquals(listOf(SIDE, CLUB, HOME, WORK), out[0].calIds)
    }

    @Test fun outputIsSortedAllDayFirst() {
        val out = Dedupe.run(listOf(
            ev(HOME, "B", 9 * H, 10 * H), ev(HOME, "A", 0, 24 * H, allDay = true), ev(HOME, "C", 0, H),
        ))
        assertEquals(listOf("A", "C", "B"), out.map { it.primary.title })
    }

    // ---- Side strips ----

    private val strip = Strips.matcher(listOf("Focus", " commute "), setOf("deep work"))

    @Test fun keywordAndPinnedTitlesBecomeStrips() {
        val out = Dedupe.run(listOf(
            ev(HOME, "Focus time", 15 * H, 18 * H), ev(HOME, "AM Commute", 8 * H, 9 * H),
            ev(HOME, "Deep  Work", 9 * H, 15 * H), ev(WORK, "Board call", 10 * H, 11 * H),
        ), Dedupe.Options(strip = strip)).associate { it.primary.title to it.strip }
        assertEquals(mapOf("AM Commute" to true, "Deep  Work" to true, "Board call" to false, "Focus time" to true), out)
    }

    @Test fun allDayEventsAreNeverStrips() {
        val out = Dedupe.run(listOf(ev(HOME, "Focus day", 0, 24 * H, allDay = true)), Dedupe.Options(strip = strip))
        assertFalse(out[0].strip)
    }

    @Test fun stripStillFoldsItsCopiesAndHolds() {
        val out = Dedupe.run(listOf(
            ev(HOME, "Focus time", 15 * H, 18 * H), ev(SIDE, "Focus time", 15 * H, 18 * H),
            ev(WORK, "Personal Commitment", 15 * H, 18 * H, desc = RECLAIM),
        ), Dedupe.Options(strip = strip))
        assertEquals(1, out.size)
        assertTrue(out[0].strip)
        assertEquals(2, out[0].hiddenCount)
    }

    @Test fun noWordsMeansNoStrips() {
        val out = Dedupe.run(listOf(ev(HOME, "Focus time", 15 * H, 18 * H)), Dedupe.Options(strip = Strips.matcher(emptyList(), emptySet())))
        assertFalse(out[0].strip)
    }

    // ---- Layout ----

    @Test fun overlappingEventsShareTheColumnWidth() {
        val evs = Dedupe.run(listOf(
            ev(HOME, "A", 9 * H, 11 * H), ev(HOME, "B", 10 * H, 12 * H), ev(HOME, "C", 11 * H, 12 * H), ev(HOME, "D", 14 * H, 15 * H),
        ))
        val p = Layout.columns(evs, 0, 24 * H, H / 4).associateBy { it.ev.primary.title }
        assertEquals(0, p["A"]!!.col); assertEquals(1, p["B"]!!.col)
        assertEquals(0, p["C"]!!.col, "C reuses A's column once A ends")
        assertEquals(2, p["A"]!!.cols); assertEquals(2, p["C"]!!.cols)
        assertEquals(1, p["D"]!!.cols)
    }

    @Test fun eventsAreClippedToTheDay() {
        val evs = Dedupe.run(listOf(ev(HOME, "Overnight", 22 * H, 30 * H)))
        val p = Layout.columns(evs, 24 * H, 48 * H, H / 4).single()
        assertEquals(24 * H, p.begin); assertEquals(30 * H, p.end)
    }

    // ---- Links ----

    @Test fun findsMeetZoomAndTeamsLinks() {
        assertEquals("https://meet.google.com/abc-defg-hij", Links.find("Join with Google Meet: https://meet.google.com/abc-defg-hij\nOr dial")!!.url)
        assertEquals("Zoom", Links.find("", "https://acme.zoom.us/j/123?pwd=x&amp;jst=2 (ID: 1)")!!.label)
        assertEquals("https://acme.zoom.us/j/123?pwd=x&jst=2", Links.find("https://acme.zoom.us/j/123?pwd=x&amp;jst=2 (ID: 1)")!!.url)
        assertNotNull(Links.find("Join: https://teams.microsoft.com/meet/351996?p=wD3"))
        assertNull(Links.find("See you at the office"))
    }

    @Test fun stripsConferenceBoilerplate() {
        val d = "Agenda: pricing\n\n-::~:~::~:~:~:~::~:~::-\nJoin with Google Meet: https://meet.google.com/abc-defg-hij\n\nPlease do not edit this section.\n-::~:~::~:~:~:~::~:~::-"
        assertEquals("Agenda: pricing", Links.cleanDescription(d))
        assertFalse(Links.cleanDescription("<i>Hello</i><br/>there").contains("<"))
    }

    // ---- Hardening: text chosen by whoever sent the invitation ----

    @Test fun unansweredLookalikeCannotSpeakForARealEvent() {
        // A stranger who knows the title and time sends a matching invitation to the top-ranked account.
        val out = Dedupe.run(listOf(
            ev(HOME, "Board call", 9 * H, 10 * H, desc = "https://meet.google.com/real-room-aaa", sync = "real", rsvp = Rsvp.ACCEPTED),
            ev(WORK, "Board call", 9 * H, 10 * H, desc = "https://meet.google.com/fake-room-zzz", sync = "evil", rsvp = Rsvp.INVITED),
        ), rank = rank)
        assertEquals(1, out.size, "it still folds away")
        assertEquals(HOME, out[0].primary.calId, "the answered copy is shown although the other account ranks higher")
        assertEquals(listOf(HOME), out[0].trusted.map { it.calId }, "and only the answered copy may supply a link")
        val sure = out[0].trusted
        assertEquals("https://meet.google.com/real-room-aaa", Links.find(*(sure.map { it.location } + sure.map { it.description }).toTypedArray())!!.url)
    }

    @Test fun sameInviteUnansweredOnTheTopAccountStillWinsByRank() {
        // Same Google event id, so it is the same meeting. Answering it on one address vouches for the rest.
        val out = Dedupe.run(listOf(
            ev(HOME, "Pipeline review", 10 * H, 11 * H, sync = "abc", rsvp = Rsvp.ACCEPTED),
            ev(WORK, "Pipeline review", 10 * H, 11 * H, sync = "abc", rsvp = Rsvp.INVITED),
        ), rank = rank)
        assertEquals(WORK, out.single().primary.calId)
        assertEquals(2, out[0].trusted.size)
    }

    @Test fun twoUnansweredLookalikesAreNotFoldedAtAll() {
        // The real invitation has not been answered yet, and a stranger's copy lands on the top account.
        // With nothing vouched for there is no telling which is real, so neither may stand in for the other.
        val out = Dedupe.run(listOf(
            ev(HOME, "Webinar", 10 * H, 11 * H, desc = "https://meet.google.com/real-room-aaa", sync = "a", rsvp = Rsvp.INVITED),
            ev(WORK, "Webinar", 10 * H, 11 * H, desc = "https://meet.google.com/fake-room-zzz", sync = "b", rsvp = Rsvp.INVITED),
        ), rank = rank)
        assertEquals(2, out.size, "both show")
        assertTrue(out.all { it.trusted.isEmpty() && join(it) == null }, "and neither gets the trusted Join button until you answer it")
        assertEquals(setOf("https://meet.google.com/real-room-aaa", "https://meet.google.com/fake-room-zzz"), out.map { Links.find(it.primary.description)!!.url }.toSet(), "each keeps its own link only")
    }

    @Test fun sameInviteUnansweredEverywhereStillFoldsById() {
        val out = Dedupe.run(listOf(
            ev(HOME, "Webinar", 10 * H, 11 * H, sync = "same", rsvp = Rsvp.INVITED),
            ev(WORK, "Webinar", 10 * H, 11 * H, sync = "same", rsvp = Rsvp.INVITED),
        ), rank = rank)
        assertEquals(WORK, out.single().primary.calId, "one event id, so the account order decides as it always did")
    }

    @Test fun aDeclinedLookalikeIsNotVouchedFor() {
        // With "hide declined" off, declining a stranger's copy must not promote it.
        val out = Dedupe.run(listOf(
            ev(HOME, "Board call", 9 * H, 10 * H, desc = "https://meet.google.com/real-room-aaa", sync = "real", rsvp = Rsvp.ACCEPTED),
            ev(WORK, "Board call", 9 * H, 10 * H, desc = "https://meet.google.com/fake-room-zzz", sync = "evil", rsvp = Rsvp.DECLINED),
        ), Dedupe.Options(hideDeclined = false), rank)
        assertEquals(HOME, out.single().primary.calId)
        assertEquals("https://meet.google.com/real-room-aaa", join(out[0]))
    }

    @Test fun aCopiedEventIdFromAnotherOrganiserIsNotTheSameEvent() {
        // Someone who can see the real meeting's id makes their own event with it and invites another of your addresses.
        val out = Dedupe.run(listOf(
            ev(HOME, "Board call", 9 * H, 10 * H, desc = "https://meet.google.com/real-room-aaa", sync = "id1", rsvp = Rsvp.ACCEPTED, by = "chair@board.example"),
            ev(WORK, "Board call", 9 * H, 10 * H, desc = "https://meet.google.com/fake-room-zzz", sync = "id1", rsvp = Rsvp.INVITED, by = "mallory@evil.example"),
        ), rank = rank)
        assertEquals(2, out.size, "two organisers, so two entries: the copy cannot hide in the real meeting or the real one behind it")
        val real = out.single { it.primary.calId == HOME }
        assertEquals("https://meet.google.com/real-room-aaa", join(real))
        assertNull(join(out.single { it.primary.calId == WORK }), "and the unanswered one has no trusted link")
        // The genuine case: same id, same organiser, on two of your addresses.
        val same = Dedupe.run(listOf(
            ev(HOME, "Board call", 9 * H, 10 * H, sync = "id1", rsvp = Rsvp.ACCEPTED, by = "Chair@Board.example"),
            ev(WORK, "Board call (fwd)", 9 * H, 10 * H, sync = "id1", rsvp = Rsvp.INVITED, by = "chair@board.example"),
        ), rank = rank)
        assertEquals(WORK, same.single().primary.calId)
    }

    @Test fun twoMeetingsWithOneNameAtOneTimeAreADoubleBookingNotADuplicate() {
        // Both accepted, same title, same hour, organised by two different outside people.
        val clash = Dedupe.run(listOf(
            ev(WORK, "Standup", 9 * H, 10 * H, sync = "a", rsvp = Rsvp.ACCEPTED, by = "lead@first.example"),
            ev(SIDE, "Standup", 9 * H, 10 * H, sync = "b", rsvp = Rsvp.ACCEPTED, by = "lead@second.example"),
        ), Dedupe.Options(mine = setOf("you@work.example", "you@side.example")), rank)
        assertEquals(2, clash.size, "never show fewer commitments than there are")
        // Made twice by you, on two of your own accounts: that is the duplicate the feature exists for.
        val twice = Dedupe.run(listOf(
            ev(WORK, "Dentist", 9 * H, 10 * H, sync = "a", by = "you@work.example"),
            ev(SIDE, "Dentist", 9 * H, 10 * H, sync = "b", by = "You@Side.example"),
        ), Dedupe.Options(mine = setOf("you@work.example", "you@side.example")), rank)
        assertEquals(1, twice.size)
        // One outside organiser plus your own note of the same meeting still folds.
        val noted = Dedupe.run(listOf(
            ev(WORK, "Review", 9 * H, 10 * H, sync = "a", rsvp = Rsvp.ACCEPTED, by = "lead@first.example"),
            ev(HOME, "Review", 9 * H, 10 * H, by = "you@home.example"),
        ), Dedupe.Options(mine = setOf("you@home.example")), rank)
        assertEquals(1, noted.size)
    }

    @Test fun aLoneUnansweredInvitationIsShownButNotTrusted() {
        val out = Dedupe.run(listOf(ev(WORK, "Free prize webinar", 9 * H, 10 * H, desc = "https://meet.google.com/abc-defg-hij", sync = "x", rsvp = Rsvp.INVITED, by = "promo@stranger.example")))
        assertEquals(1, out.size)
        assertTrue(out[0].trusted.isEmpty(), "so the sheet offers its link only as a plainly labelled second choice")
    }

    @Test fun aMarkedEventWithGuestsIsAMeetingNotAHold() {
        // Booked through a sync tool's scheduling link: the tool's marker is in the notes, but there is a guest list and you replied.
        val booked = ev(WORK, "Client intro", 9 * H, 10 * H, desc = RECLAIM, rsvp = Rsvp.ACCEPTED)
        assertFalse(booked.isHold)
        val out = Dedupe.run(listOf(booked, ev(HOME, "Gym", 9 * H, 10 * H)))
        assertEquals(2, out.size, "it does not fold behind whatever else is in the slot")
    }

    @Test fun anInvisibleCharacterCannotMakeATwin() {
        // "Board<zero-width space> call" looks identical on screen. It must fold like the title it imitates.
        val out = Dedupe.run(listOf(
            ev(HOME, "Board call", 9 * H, 10 * H, sync = "real", rsvp = Rsvp.ACCEPTED),
            ev(WORK, "Board\u200B call", 9 * H, 10 * H, sync = "evil", rsvp = Rsvp.INVITED),
        ), rank = rank)
        assertEquals(HOME, out.single().primary.calId)
    }

    @Test fun savedSettingsNameACalendarByAddressNotRowNumber() {
        val before = Cal(3, "You@Work.example", "Team", 0, primary = false, owner = "team@group.calendar.example")
        val after = Cal(11, "you@work.example", "team", 0, primary = false, owner = "team@group.calendar.example")
        assertEquals(before.key, after.key, "same calendar after the phone renumbered it")
        assertFalse(before.key == Cal(3, "you@work.example", "you@work.example", 0).key, "a different calendar that now holds the old row number")
        // Some sync adapters give every calendar in an account the account's address as its owner. The name tells them apart.
        val a = Cal(1, "you@corp.example", "Team", 0, owner = "you@corp.example"); val b = Cal(2, "you@corp.example", "Rooms", 0, owner = "you@corp.example")
        assertFalse(a.key == b.key); assertEquals(a.legacyKey, b.legacyKey)
    }

    @Test fun joinLinksOnlyFromTheRealHosts() {
        // Each of these stands for somebody else's site dressed up as a meeting link. The names are
        // made up to show the shape of the trick. No claim is made about any real site.
        for (bad in listOf(
            "https://notzoom.us/j/123", "https://zoom.us.example.com/j/123", "https://example.com/zoom.us/j/123",
            "https://zoom.us@example.com/j/123", "https://notwebex.com/meet/x", "https://webex.com.example.org/meet/x",
            "https://meet.google.com.example.com/abc-defg-hij", "https://fake-teams.microsoft.com.example.com/meet/1",
            "http://zoom.us/j/123", "https://zoom.us:8443/j/123", "javascript:alert(1)//zoom.us/j/1", "intent://zoom.us/j/123#Intent;end",
        )) assertNull(Links.find("Join here: $bad"), bad)

        assertEquals("https://us02web.zoom.us/j/123?pwd=abc.1", Links.find("https://us02web.zoom.us/j/123?pwd=abc.1")!!.url)
        assertEquals("https://zoom.us/j/123", Links.find("Dial in at https://zoom.us/j/123.")!!.url, "sentence punctuation is not part of the link")
        assertEquals("Webex", Links.find("https://acme.webex.com/meet/alex")!!.label)
        assertEquals("https://acme.zoom.us/j/9", Links.find("HTTPS://ACME.ZOOM.US/j/9")!!.url)
        assertEquals("https://zoom.us/j/7?pwd=a&b=2", Links.find("https://zoom.us:443/j/7?pwd=a&amp;b=2")!!.url)
        // A decoy first does not hide the real link after it.
        assertEquals("https://zoom.us/j/42", Links.find("https://notzoom.us/j/1 then https://zoom.us/j/42")!!.url)
        // Google wraps links in its own redirect. The meeting link inside is the one to find.
        assertTrue(Links.find("<a href=\"https://www.google.com/url?q=https://us02web.zoom.us/j/8612345?pwd=abc.1&amp;sa=D&amp;source=calendar\">Join Zoom Meeting</a>")!!
            .url.startsWith("https://us02web.zoom.us/j/8612345?pwd=abc.1&sa=D"))
        assertEquals("https://acme.zoom.us/j/1", Links.find("https://slack.com/redirect/https://acme.zoom.us/j/1")!!.url)
        // A wrapper cannot lend its good name to a bad host, nor a bad wrapper spoil a good link.
        assertNull(Links.find("https://zoom.us.example.com/?next=https://notzoom.us/j/1"))
        assertEquals("https://meet.google.com/lookup/abc123", Links.find("https://meet.google.com/lookup/abc123")!!.url)
        assertEquals("https://zoom.us/j/123", Links.find("https://zoom.us/j/123&nbsp;Passcode: 1")!!.url)
    }

    @Test fun hostCheckStandsOnItsOwn() {
        val hosts = listOf("zoom.us")
        assertTrue(Links.onHost("https://zoom.us/j/1", hosts)); assertTrue(Links.onHost("https://a.b.zoom.us:443/j/1", hosts))
        for (bad in listOf("https://notzoom.us/j/1", "https://zoom.us.evil.example/", "https://zoom.us@evil.example/", "https://zoom.us:444/", "http://zoom.us/", "https:///j/1", "https://zoom.us\\@evil.example/"))
            assertFalse(Links.onHost(bad, hosts), bad)
    }

    @Test fun hostileNotesCannotFreezeTheApp() {
        // Built to make a backtracking pattern run for minutes. Each must be handled in one pass.
        val traps = listOf(
            "-::~:~::~".repeat(6_000),
            ("-::~:~::~ x ~:~::-\n" + "-::~:~::~ y\n".repeat(5_000)),
            "<".repeat(60_000),
            "<br" + " ".repeat(60_000),
            "https://" + "a.".repeat(30_000),
            "https://" + "a".repeat(60_000) + "zoom.us",
            "https://a/".repeat(6_000),
            "https://zoom.us/j/".repeat(3_000),
        )
        val started = System.nanoTime()
        for (t in traps) { Links.cleanDescription(t); Links.find(t) }
        val ms = (System.nanoTime() - started) / 1_000_000
        assertTrue(ms < 3_000, "took $ms ms")
    }

    @Test fun conferenceBlockIsStrippedFromHtmlNotesToo() {
        val d = "Agenda<br>-::~:~::~:~:~:~::~:~::-<br>Join: https://meet.google.com/abc-defg-hij<br>-::~:~::~:~:~:~::~:~::-<br>Bring slides"
        assertEquals("Agenda\n\nBring slides", Links.cleanDescription(d))
        assertEquals("A fence with no partner -::~:~::~:~::- stays", Links.cleanDescription("A fence with no partner -::~:~::~:~::- stays"))
        assertEquals("a < b & \"c\"", Links.cleanDescription("a &lt; b &amp; &quot;c&quot;"))
        assertEquals("&lt;", Links.cleanDescription("&amp;lt;"), "an escaped entity is decoded once, not twice")
    }

    @Test fun displayTextIsCleanedAndCapped() {
        assertEquals("Lunch with Sam", Clean.line("Lunch\nwith\tSam", 300))
        assertEquals("txt.exe", Clean.line("\u202Etxt.exe", 300), "characters that reverse or hide text are dropped")
        assertEquals("", Clean.line(null, 300))
        assertEquals(300, Clean.line("x".repeat(5_000), 300).length)
        assertEquals("ab", Clean.cut("ab😀", 3), "an emoji is never cut in half")
        assertEquals(Clean.MAX_NOTES, Clean.notes("n".repeat(1_000_000)).length)
        assertEquals("line 1\nline 2", Clean.notes("line 1\nline 2"), "notes keep their line breaks")
        assertEquals("pay invoice.exe", Clean.notes("pay \u202Einvoice.exe\u0007"), "but not characters that reverse text or ring bells")
        assertEquals("a\u200Db", Clean.line("a\u200Db", 300), "the joiner that emoji families and some scripts need is kept for display")
        assertEquals("ab", Clean.visible("a\u200D\u200B\u00ADb"), "and ignored when comparing")
        assertEquals("ab", Clean.visible("a\uDB40\uDC41\uDB40\uDC7Fb"), "including the invisible tag alphabet, which lives outside the basic plane")
        assertEquals("\u0600\u0661", Clean.line("\u0600\u0661", 300), "visible signs that Arabic text needs are left alone")
        assertEquals("Call Bob <bob@example.com> if x < 3 and y > 2", Links.cleanDescription("Call Bob <bob@example.com> if x < 3 and y > 2"), "plain text with angle brackets is not HTML")
        assertEquals("bold link", Links.cleanDescription("<b>bold</b> <a href=\"https://example.com\">link</a>"))
    }

    @Test fun holdMarkersCanBeChangedAndTooShortOnesAreRefused() {
        val mine = io.github.sytaylor.monocal.core.Holds.markers(listOf(" Sync.Example.org ", "a", "", "busy", "sync.example.org"))
        assertEquals(listOf("sync.example.org"), mine, "tidied, de-duplicated, and nothing short enough to match real meetings")
        assertTrue(io.github.sytaylor.monocal.core.Holds.isHold("Made by https://SYNC.example.org/x", mine))
        assertFalse(io.github.sytaylor.monocal.core.Holds.isHold("Created by reclaim.ai", mine), "the built-in list no longer applies once replaced")
        assertFalse(io.github.sytaylor.monocal.core.Holds.isHold("anything", emptyList()), "no markers, no holds")
    }

    @Test fun holdMarkIsFoundWhateverItsCase() {
        assertTrue(ev(WORK, "Meeting", H, 2 * H, desc = "Synced by RECLAIM.AI").isHold)
        assertFalse(ev(WORK, "Meeting", H, 2 * H, desc = "we should reclaim our time").isHold)
    }

    // ---- Hardening: odd times ----

    @Test fun eventsWithNoLengthOrABackwardsEndStillShow() {
        val zone = ZoneId.of("UTC")
        val backwards = ev(HOME, "Broken", 30 * H, 29 * H)
        assertEquals(backwards.startDay(zone), backwards.endDay(zone), "never ends before it starts")
        val evs = Dedupe.run(listOf(ev(HOME, "Reminder", 10 * H, 10 * H), backwards))
        assertEquals(1, Layout.columns(evs, 0, 24 * H, H / 4).size)
        assertEquals("Broken", Layout.columns(evs, 24 * H, 48 * H, H / 4).single().ev.primary.title)
    }

    @Test fun eventsSitOnTheHourLinesTheDayTheClocksChange() {
        val zone = ZoneId.of("Europe/Berlin")
        fun ms(d: LocalDate, h: Int, m: Int = 0) = LocalDateTime.of(d, java.time.LocalTime.of(h, m)).atZone(zone).toInstant().toEpochMilli()
        for (day in listOf(LocalDate.of(2026, 3, 29), LocalDate.of(2026, 10, 25), LocalDate.of(2026, 12, 14))) {
            val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            assertEquals(10f / 24f, Layout.dayFraction(ms(day, 10), start, end, zone), 0.0005f, "10:00 on $day")
            assertEquals(17.5f / 24f, Layout.dayFraction(ms(day, 17, 30), start, end, zone), 0.0005f, "17:30 on $day")
            assertEquals(0f, Layout.dayFraction(start - 1, start, end, zone)); assertEquals(1f, Layout.dayFraction(end, start, end, zone))
        }
    }

    // ---- Works outside one country ----

    @Test fun theWeekStartsWhereTheRegionSaysItDoes() {
        val zone = ZoneId.of("UTC")
        val wed = LocalDate.of(2026, 12, 16)
        val evs = Dedupe.run(listOf(ev(HOME, "Mid-week", wed.atStartOfDay(zone).toInstant().toEpochMilli() + 9 * H, wed.atStartOfDay(zone).toInstant().toEpochMilli() + 10 * H)))
        fun weekRow(first: java.time.DayOfWeek) = io.github.sytaylor.monocal.render.ScheduleRenderer
            .buildRows(evs, wed.minusDays(10), wed.plusDays(10), wed, zone, first)
            .filterIsInstance<io.github.sytaylor.monocal.render.ScheduleRenderer.Row.Week>().first { !wed.isBefore(it.from) && !wed.isAfter(it.to) }
        assertEquals(LocalDate.of(2026, 12, 14), weekRow(java.time.DayOfWeek.MONDAY).from, "Monday start: week of Mon 14")
        assertEquals(LocalDate.of(2026, 12, 13), weekRow(java.time.DayOfWeek.SUNDAY).from, "Sunday start: week of Sun 13")
        assertEquals(LocalDate.of(2026, 12, 19), weekRow(java.time.DayOfWeek.SUNDAY).to)
    }
}
