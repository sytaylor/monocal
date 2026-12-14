#!/usr/bin/env python3
"""Writes a shell script that fills an EMULATOR's calendar store with test data.

Run it through tools/device-test/run.sh, which pushes it to the one running emulator.

Never run the output on a real phone: it wipes the device's calendar store. As a last line of
defence the script's own first step checks it is on an emulator and stops if not.

The data is invented. It has the shape of the problem Monocal solves (one invite on several
addresses, look-alikes, sync-tool holds) plus the entries an attacker or a broken sync could
plant: a fake meeting link, a look-alike invitation, text built to hang a parser, bad times.
Every case below names what the app should do with it.
"""
import datetime as dt
import sys

LOCAL = "LOCAL"
# Android's `content` tool cannot bind a value that holds a colon (it prints its usage and reports
# success). Colons travel as this marker and are put back with one SQL statement at the end.
COLON = "@@COLON@@"
DB = "/data/data/com.android.providers.calendar/databases/calendar.db"
RECLAIM = '<i>This event was created by <a href="https://app.reclaim.ai/signup">Reclaim</a>.</i>'


# The three main test accounts. They are the addresses in personal.properties.example, so an APK
# built with that example file exercises the first-run account list, and any other build shows
# all five test calendars. Nothing real is ever planted, whoever runs this.
ACCOUNTS = ["you@work.example", "you@side.example", "you@personal.example"]


def q(s: str) -> str:
    """Quote for the device shell."""
    return "'" + str(s).replace("'", "'\\''") + "'"


class Script:
    def __init__(self):
        self.lines = [
            "set -e",
            # The first thing the script does on the device: stop unless this is an emulator.
            '[ "$(getprop ro.kernel.qemu)" = "1" ] || { echo "REFUSING: this is not an emulator. Nothing was changed."; exit 1; }',
            "U=content://com.android.calendar",
            # Start from an empty calendar store, so the counts checked at the end are exact.
            "pm clear com.android.providers.calendar >/dev/null",
            "sleep 2",
        ]
        self.count = 0

    def add(self, line):
        self.lines.append(line)

    def calendar(self, var, account, name, color, owner=None):
        uri = f"$U/calendars?caller_is_syncadapter=true&account_name={account}&account_type={LOCAL}"
        binds = {
            "account_name:s": account, "account_type:s": LOCAL, "name:s": name, "calendar_displayName:s": name,
            "calendar_color:i": color, "calendar_access_level:i": 700, "ownerAccount:s": owner or account,
            "visible:i": 1, "sync_events:i": 1,
        }
        self.add("content insert --uri " + '"' + uri + '" ' + " ".join("--bind " + q(f"{k}:{v}") for k, v in binds.items()))
        where = f"account_name='{account}' AND name='{name}'"
        self.add(f'{var}=$(content query --uri $U/calendars --projection _id --where {q(where)} | sed -n \'s/.*_id=\\([0-9]*\\).*/\\1/p\' | head -1)')
        self.add(f'[ -n "${var}" ] || {{ echo "calendar {name} was not created"; exit 1; }}')
        self.accounts = getattr(self, "accounts", {})
        self.accounts[var] = account

    def event(self, cal, title, start, end=None, desc="", sync=None, rsvp=1, all_day=False, status=None, rrule=None, minutes=None, loc="", by=None):
        account = self.accounts[cal]
        uri = f"$U/events?caller_is_syncadapter=true&account_name={account}&account_type={LOCAL}"
        title, desc, loc = (x.replace(":", COLON) for x in (title, desc, loc))
        binds = [f"title:s:{title}", f"dtstart:l:{ms(start)}", "eventTimezone:s:UTC",
                 f"allDay:i:{1 if all_day else 0}", f"selfAttendeeStatus:i:{rsvp}", f"hasAttendeeData:i:1"]
        if rrule:
            binds += [f"rrule:s:{rrule}", f"duration:s:P{minutes * 60}S"]
        else:
            binds.append(f"dtend:l:{ms(end)}")
        if desc: binds.append(f"description:s:{desc}")
        if loc: binds.append(f"eventLocation:s:{loc}")
        if sync: binds.append(f"_sync_id:s:{sync}")
        # A synced invitation carries its real organiser in every guest's copy. Left unset, Android
        # fills in each calendar's own address, which no real pair of copies would have.
        if by: binds.append(f"organizer:s:{by}")
        if status is not None: binds.append(f"eventStatus:i:{status}")
        self.add("content insert --uri " + '"' + uri + '" --bind calendar_id:i:$' + cal + " " + " ".join("--bind " + q(b) for b in binds))
        self.count += 1


def ms(t) -> int:
    return int(t.timestamp() * 1000)


def main():
    work, side, home = ACCOUNTS
    other = "someone.else@example.org"
    today = dt.datetime.now().astimezone().replace(hour=0, minute=0, second=0, microsecond=0)

    def at(day, hm):
        h, m = map(int, hm.split(":"))
        return today + dt.timedelta(days=day, hours=h, minutes=m)

    def utc_day(day):
        d = (today + dt.timedelta(days=day)).date()
        return dt.datetime(d.year, d.month, d.day, tzinfo=dt.timezone.utc)

    s = Script()
    s.calendar("WORK", work, work, -16537100)
    s.calendar("SIDE", side, side, -7461718)
    s.calendar("HOME", home, home, -13388167)
    s.calendar("HOLS", home, "Holidays", -1086464, owner="holidays@group.calendar.example")
    s.calendar("OTHER", other, other, -2818048)

    for day in (0, 1):
        # 1. One invite on three addresses, same event id. Expect: one entry, two dots.
        for cal in ("WORK", "SIDE", "HOME"):
            s.event(cal, "Pipeline review", at(day, "10:00"), at(day, "11:00"), sync=f"evt-pipeline-{day}", by="sales.lead@client.example",
                    desc="Join with Google Meet: https://meet.google.com/abc-defg-hij", rsvp=1 if cal == "WORK" else 3)
        # 2. A sync-tool hold over a real meeting. Expect: the real meeting shows, the hold folds behind it.
        s.event("SIDE", "Project check-in", at(day, "14:00"), at(day, "15:00"), sync=f"evt-project-{day}")
        s.event("WORK", "Meeting", at(day, "14:00"), at(day, "15:00"), desc=RECLAIM, sync=f"hold-{day}", rsvp=0)
        # 3. Look-alike made twice, and a side-strip keyword. Expect: one slim strip.
        s.event("SIDE", "Morning commute", at(day, "08:00"), at(day, "08:30"), rsvp=0)
        s.event("HOME", "morning  commute", at(day, "08:00"), at(day, "08:30"), rsvp=0)
        # 4. A long background block. Expect: slim strip at the edge of the day.
        s.event("HOME", "Focus time", at(day, "15:30"), at(day, "19:00"), rsvp=0)

    # 5. All-day, and a two-day all-day.
    s.event("WORK", "Offsite", utc_day(0), utc_day(1), all_day=True, rsvp=0)
    s.event("HOLS", "Public holiday", utc_day(1), utc_day(3), all_day=True, rsvp=0)
    # 6. A real Zoom link. Expect: a "Join with Zoom" button.
    s.event("WORK", "Customer call", at(0, "16:00"), at(0, "16:30"), desc="Join: https://us02web.zoom.us/j/123456?pwd=abc.1", sync="evt-customer")
    # 7. A link dressed up as Zoom. Expect: NO join button.
    s.event("WORK", "Prize draw", at(0, "17:00"), at(0, "17:30"), desc="Join Zoom Meeting https://notzoom.us/j/999 or https://zoom.us.example.com/j/1", sync="evt-prize", rsvp=3)
    # 8. A stranger's invitation copying a real meeting's title and time, sent to the top account.
    #    Expect: the answered copy (HOME) is shown, and Join goes to real-room, never fake-room.
    s.event("HOME", "Board call", at(0, "11:30"), at(0, "12:00"), desc="https://meet.google.com/real-room-aaa", sync="evt-board-real", rsvp=1, by="chair@board.example")
    s.event("WORK", "Board call", at(0, "11:30"), at(0, "12:00"), desc="https://meet.google.com/fake-room-zzz", sync="evt-board-evil", rsvp=3, by="mallory@evil.example")
    # 9. Text built to break things: a newline and a direction-reversing character in a huge title,
    #    notes built to make a careless pattern run for minutes. Expect: one tidy row, and the sheet opens at once.
    s.event("WORK", "Hostile\ntitle \u202Eexe.txt " + "W" * 5000, at(0, "12:30"), at(0, "13:00"),
            desc="<" * 40000 + ("-::~:~::~ x ~:~::-\n" + "-::~:~::~ y\n" * 1500), sync="evt-hostile", loc="Room\t9\n" + "L" * 3000)
    # 10. Cancelled and declined. Expect: neither shows.
    s.event("WORK", "CANCELLED should not show", at(0, "13:00"), at(0, "13:30"), status=2, sync="evt-cancelled")
    s.event("WORK", "DECLINED should not show", at(0, "13:30"), at(0, "14:00"), rsvp=2, sync="evt-declined")
    # 11. An account that is not in the first-run list. Expect: hidden until switched on in the drawer.
    s.event("OTHER", "OTHER ACCOUNT should start hidden", at(0, "09:00"), at(0, "10:00"), rsvp=0)
    # 12. Bad times: no length at all, and an end before the start. Expect: both still show.
    s.event("HOME", "Zero length reminder", at(0, "09:00"), at(0, "09:00"), rsvp=0)
    s.event("HOME", "Ends before it starts", at(1, "12:00"), at(1, "11:00"), rsvp=0)
    # 13. Crossing midnight.
    s.event("SIDE", "Overnight flight", at(1, "22:00"), at(2, "06:00"), rsvp=0, loc="Terminal 2")
    # 15. Same event id, different titles. Only the id links these, so this proves the phone lets us read it.
    #     Expect: one entry at 18:00, not two side by side.
    s.event("WORK", "Quarterly plan", at(0, "18:00"), at(0, "18:30"), sync="evt-qplan", rsvp=1, by="coo@company.example")
    s.event("HOME", "Fwd: Quarterly plan (moved)", at(0, "18:00"), at(0, "18:30"), sync="evt-qplan", rsvp=3, by="coo@company.example")
    # 16. The same id copied by a different organiser, with a different title. Expect: NOT folded. Two entries at 19:00.
    s.event("HOME", "Budget sign-off", at(0, "19:00"), at(0, "19:30"), sync="evt-budget", rsvp=1, by="cfo@company.example")
    s.event("WORK", "Budget sign-off: new dial-in", at(0, "19:00"), at(0, "19:30"), sync="evt-budget", rsvp=3, by="mallory@evil.example",
            desc="https://meet.google.com/fake-room-zzz")
    # 17. Two invitations that look alike, neither answered, different ids. Expect: NOT folded. Two entries at 20:00.
    s.event("HOME", "Partner webinar", at(0, "20:00"), at(0, "20:30"), sync="evt-web-a", rsvp=3, by="events@partner.example")
    s.event("WORK", "Partner webinar", at(0, "20:00"), at(0, "20:30"), sync="evt-web-b", rsvp=3, by="mallory@evil.example")
    # 14. Volume: daily meetings for a year with long notes, doubled across two accounts.
    #     Expect: a quick load, and each pair folded to one.
    notes = "Agenda and background. " * 200
    for n in range(12):
        hm = f"{7 + n % 12:02d}:{(n * 5) % 60:02d}"
        for cal in ("WORK", "SIDE"):
            s.event(cal, f"Daily sync {n + 1}", at(2, hm), rrule="FREQ=DAILY;COUNT=330", minutes=20, desc=notes, sync=f"evt-daily-{n}", rsvp=1, by="team.lead@company.example")

    cols = ", ".join(f"{c}=replace({c},'{COLON}',':')" for c in ("title", "description", "eventLocation"))
    s.add(f'sqlite3 {DB} "UPDATE Events SET {cols};"')
    # An insert the provider refuses still exits 0, so count what actually arrived.
    s.add("N=$(content query --uri $U/events --projection _id | grep -c 'Row:')")
    s.add(f'[ "$N" = "{s.count}" ] || {{ echo "expected {s.count} events but the calendar store holds $N"; exit 1; }}')
    s.add(f'echo "seeded {s.count} events in 5 calendars"')
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stdout.write("\n".join(s.lines) + "\n")


if __name__ == "__main__":
    main()
