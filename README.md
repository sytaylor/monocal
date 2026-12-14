# Monocal

One calendar view for a person with too many Google accounts. Dark, laid out like a familiar calendar app, with duplicates folded away. Android app plus a home screen widget.

It reads the calendars already on the phone. It needs no sign-in, has no internet permission, and never changes an event.

![Before and after](docs/screens/before-after.png)

Most of the code, tests and scripts here were written by an AI model (Claude) directed by the author, reviewed by other model instances told to find fault with it, and tested as described under [What has and has not been tested](#what-has-and-has-not-been-tested). Judge it by that section and by [Limits](#limits). Not affiliated with Google or with any of the tools named below.

## Get it

**Download.** Take `Monocal.apk` from the [latest release](../../releases/latest), open it on the phone and tap Install. Android will ask you to allow your browser or file manager to install apps. The release notes give the file's SHA-256 and the signing certificate's fingerprint.

**Or build it.** See [Build it yourself](#build-it-yourself).

On first run tap Allow when it asks for calendar access. To add the widget, open the menu (top left) and choose "Add widget to home screen", or add it from your home screen's widget list.

Needs Android 8.0 or later. The first run shows every calendar on the phone, including ones you have hidden in your calendar app: switch those off in the menu.

## The problem

Run several Google accounts and the same commitment shows up again and again:

1. **The same invite on several addresses.** Someone invites your work, side-project and personal emails. Three entries.
2. **Look-alikes.** You made the event twice, or it reached you twice. Same title, same time, different calendars.
3. **Holds.** A calendar-sync tool (Reclaim, Clockwise and similar) writes "Meeting" or "Personal Commitment" into the work calendar so colleagues see you as busy. Useful to them. Noise to you.

In the sample week pictured above, one Monday holds 24 entries across five accounts. Folded: 12.

## How it works

**No Google sign-in. No API keys. No server.** Android already syncs every account on the phone into one local store, the calendar provider (`CalendarContract`). That includes work accounts behind single sign-on, because the phone signed in to those when the account was added. Monocal reads that store.

It then folds what it read, in memory, on each load:

| Kind | Signal | Result |
| --- | --- | --- |
| Same event | Same event id (`_sync_id`), organiser and start | Merged |
| Look-alike | Same normalised title, start and end, and not two different outside organisers | Merged, if you have vouched for one of them |
| Hold | Notes carry a sync tool's marker, it has no guests, and its start and end match a real event | Hidden behind the real event |

The copy shown comes from the account highest in your priority list, among the copies you have vouched for. Small dots on the event show which other calendars hold it. Tap an event to see every copy and hold, and open any of them in your calendar app.

Three rules keep folding from hiding something real:

- **Vouched for** means you accepted it, said maybe, or it has no invitation to answer. Calendar text is written by other people: anyone who knows a meeting's title and time can send you an invitation that looks the same. So an invitation you have not answered can fold away behind an event you have vouched for, but it is never the copy shown, and its link is only ever offered as a plainly labelled second choice. Two look-alike invitations with neither answered are not folded at all.
- **Two outside organisers means two meetings.** "Standup" at 09:00 from one company and "Standup" at 09:00 from another is a double-booking, not a duplicate. Both show.
- **A hold has no guests.** A meeting booked through a sync tool's scheduling link carries the same marker in its notes, but it has a guest list and your reply, so it is treated as a meeting.

**Nothing is written, and Monocal sends nothing.** The only permission is `READ_CALENDAR`. There is no `INTERNET` permission, so the app itself cannot reach the network. The build fails if either of those ever stops being true. Two things do leave the app, as they must: the widget's rows go to your home screen app, like any widget's, and when you tap a place or a Join button that one address is handed to your maps or browser app.

**Side strips.** Some blocks are worth seeing but not at full size: a commute, a stretch of focus time, an on-call shift that spans the working day. Any event whose title contains one of your chosen words draws as a slim bar at the left edge of the day, and meetings keep the full width. In the agenda and the widget it becomes one quiet line. Set the words in Settings, or tap an event and pin its title. None are set to begin with.

![Three-day view with side strips](docs/screens/three-day.png)

The pictures are drawn by the app's own rendering code running on a desktop (`tools/preview`), from invented data, in a desktop font and with a painted-on clock. They show the layout faithfully. They are not phone screenshots.

## What is in the app

- Schedule, Day, 3 days, Week and Month views. The week starts on the day your region uses, and dates are written in your region's order.
- Side drawer to switch views and turn calendars on and off
- Event sheet: time, place, notes, a Join button for Meet, Zoom, Teams and Webex links, and the list of folded copies
- Resizable agenda widget: scrolls, three weeks ahead, tap an event to open it
- The widget refreshes when any calendar changes, on a time zone or clock change, and every 30 minutes
- Settings: account priority, the folding rules, which text marks a hold, side-strip words, a colour per calendar
- New events are handed to your calendar app. Monocal does not edit.

## Build it yourself

You need a JDK (17 or newer) and the Android SDK with platform 35 and build tools 35.0.0. Point `ANDROID_HOME` at the SDK or put `sdk.dir=/path/to/sdk` in `local.properties`. Gradle itself runs on Java 17: if your JDK is a different version it downloads one for its own use (`gradle/gradle-daemon-jvm.properties`).

```
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk, ready to install
./gradlew installDebug         # the same, straight onto a connected phone
./gradlew testDebugUnitTest    # 44 unit tests
./gradlew lintDebug lintRelease
```

CI runs exactly this on Linux and Windows on every push, from a clean machine. Releases are built on macOS. The debug build is larger and debuggable. For the small release build:

```
./gradlew assembleRelease
keytool -genkeypair -keystore my.p12 -storetype PKCS12 -alias monocal -keyalg RSA -keysize 4096 -validity 10950
apksigner sign --ks my.p12 --out Monocal.apk app/build/outputs/apk/release/app-release-unsigned.apk
```

Android only installs an update over an app signed with the same key, so your own build will not install over the released one, or the reverse, without uninstalling first.

**Pinned dependencies.** Every build dependency is pinned by SHA-256 in `gradle/verification-metadata.xml`, so an artifact that changes later stops the build. The hashes are what was first downloaded, checked against nothing else. After changing a plugin or dependency version, re-pin from an empty Gradle cache. With a warm cache Gradle skips files it already holds, and the next clean machine fails on them:

```
GRADLE_USER_HOME="$(mktemp -d)" ./gradlew --write-verification-metadata sha256 --rerun-tasks clean testDebugUnitTest testReleaseUnitTest lintDebug lintRelease assembleDebug assembleRelease
```

That records the `aapt2` build for the system you ran it on. The entries for the other two systems were added by hand from Google's Maven repository: do the same for the new version, and let CI confirm it.

**Personal defaults (optional).** Copy `personal.properties.example` to `personal.properties` to choose which accounts are switched on at first run and which words make side strips. The file is ignored by git. Without it you get a generic build.

**On a Mac, one command.** `./install.sh` checks for Java and the SDK and asks before installing either with Homebrew, makes a signing key on first run, tests, builds, signs, checks the finished APK, and installs it.

- `./install.sh` installs over USB if a phone with USB debugging is plugged in.
- `./install.sh --wireless` pairs with the phone over Wi-Fi using Android's Wireless debugging and a six-digit code, then installs the same checked way. Phone and Mac must be on a network that lets devices reach each other, which guest and hotel Wi-Fi often do not.
- `./install.sh --qr` serves the APK on your local network and shows a QR code (needs `qrencode`). This is plain HTTP and the phone cannot check where the file came from. Home network only.
- `./install.sh --build` stops once the APK is signed and checked.
- Add `--generic` to leave your personal defaults out. That build is `dist/Monocal.apk`. A build that carries them is named `dist/Monocal-personal.apk` and is not for anyone else.

**Undo.** What `install.sh` leaves on the Mac, and how to remove it:

| What | Remove with |
| --- | --- |
| Signing key | `rm -rf ~/.monocal` |
| Its password | `security delete-generic-password -s monocal-signing-key` |
| Gradle and its downloads | `rm -rf ~/.gradle` (shared with other Gradle projects) |
| Java 17, Android tools, if it installed them | `brew uninstall openjdk@17`, `brew uninstall --cask android-commandlinetools` |
| On the phone | Turn USB or Wireless debugging back off in Developer options |

The signing key is kept apart from the build, not hidden from your own account: the password is in your login keychain, where anything running as you could ask for it.

## Safeguards

What stands between a bad input and a wrong calendar. Each came from a test, a measurement or a hostile review.

| Risk | What stops it |
| --- | --- |
| The app gains a permission, or a component other apps can start | `verifyReleasePromises` in `app/build.gradle.kts` reads the final merged manifest whenever an APK is packaged and fails the build. |
| A build dependency changing after it was pinned | Checksums, as above. GitHub Actions pinned to commits. |
| A link dressed up as a meeting link | A Join button appears only for the real hosts of Meet, Zoom, Teams and Webex, matched in full. A host that merely ends in `zoom.us`, or `zoom.us.example.com`, gets nothing. |
| A stranger's invitation standing in for a real meeting | The vouching and organiser rules above. |
| Text built to freeze or crash the app | Titles, places and notes are capped and cleaned where they are read. Link and notes parsing run in one pass with fixed limits. Invisible characters that reverse or hide text are removed. |
| A failed read that looks like a free day | The app shows "Could not read your calendars" with a retry, never an empty calendar. The widget keeps its last list and says it may be out of date. |
| Times in the wrong zone after travel | The app and widget rebuild on a time zone, clock or date change. |
| A setting hiding the wrong calendar | Hidden calendars and colours are saved against the calendar's account, address and name, not the phone's row number, which can be handed to a different calendar when an account is re-added. |
| Settings in cloud backup | Off. Settings may still move directly from an old phone to a new one. |

## What has and has not been tested

Done:
- 44 unit tests, lint clean with warnings as errors, debug and release builds.
- The signed release build on Android 8.0, 11 and 15 emulators, driven by `tools/device-test/run.sh` against planted calendars: 5 calendars and 59 events expanding to about 5,800 entries. They cover every folding case plus a fake meeting link, look-alike and copied-id invitations, text built to hang a parser, a cancelled and a declined event, a zero-length event and one that ends before it starts. The script checks the exact number read and the exact number left after folding.
- By hand on the emulators: the permission flow including a permanent refusal, the widget placed from the app and opened from a widget row, rotation, a time zone change with the app in front and in the background, the agenda keeping its place across reloads, the month view in landscape.
- Random-input stress (Android's `monkey`), about 75,000 events across Android 11 and 15: no crash in Monocal. Two runs reported "not responding" once each during rapid screen rotation on software-rendered emulators. The same inputs did not repeat it, and the traces show the app's main thread idle or waiting on the renderer.
- A read of 5,800 entries takes about 0.15 seconds once warm.
- It is installed on one physical phone. Nothing has been measured there.

Not done:
- Phones from specific makers. Samsung, Xiaomi and others ship their own calendar storage. The code falls back when one refuses a column, but that path has not been exercised.
- Accounts that are not Google: Exchange, CalDAV, local calendars.
- Real holds from each sync tool. The Reclaim marker matches the text Reclaim writes. The other starting markers are the tools' web addresses and are unconfirmed. All are editable in Settings.
- Screen readers. The calendar views are drawn by hand and expose nothing to TalkBack yet.
- Languages other than English, and right-to-left layouts. Dates, times and the week follow your region. The app's own labels are English and its layout is left to right.
- Very large system font sizes. Text grows to 1.3 times and stops there, because the boxes do not grow with it.

`adb logcat -s Monocal` shows what it read: counts, timings and the names of errors. It does not log event text.

## Working on it

Bug reports and fixes are welcome. Before a change to a folding rule, read the three rules under How it works: the app's one job is never to show fewer commitments than you have.

`tools/device-test/run.sh path/to.apk` drives the app on an emulator. It needs exactly one running emulator on an image that allows root (the "default" and "Google APIs" images do), and it **wipes that emulator's calendar store** before planting invented test calendars. It refuses to run against anything that is not an emulator.

```
app/src/main/kotlin/io/github/sytaylor/monocal/
  core/     Pure Kotlin. Dedupe, overlap layout, join links, text cleaning. No Android imports. Unit tested.
  render/   All drawing. Touches only Canvas, Paint, RectF, Path, Typeface.
  data/     CalendarContract queries, preferences, the Snapshot that ties them together.
  ui/       Activities and thin Views that scroll and hit-test, then call render/.
  widget/   AppWidgetProvider and RemoteViewsService.
  sync/     JobService that wakes on calendar changes.
install.sh           macOS: build, sign, check, install.
tools/serve_apk.py   The Wi-Fi hand-off used by install.sh --qr.
tools/device-test/   Plants test calendars on an emulator and drives the app through every view.
tools/preview/       Desktop stand-in for android.graphics plus a script that renders the pictures above.
```

No runtime dependencies: no AndroidX, no Compose, no Material library. Framework and Kotlin stdlib only. About 3,100 lines. The release APK is about 110 KB.

## Limits

- Android only shows accounts that are added to the phone and set to sync Calendar.
- A work profile keeps its calendars from personal-profile apps. Install Monocal in the profile that holds the accounts.
- A hold is matched on exact start and end. A hold that pads the real event with travel time will show on its own, drawn as an outline.
- A hold folds behind whatever real event shares its exact slot, whether or not that is the event it was made for.
- A hold is recognised by text in its notes. A tool that writes nothing there cannot be recognised.
- An invitation you have not answered does not fold into another unanswered look-alike, so an invite sent separately to two of your addresses can show twice until you answer one.
- Copies fold by event id only when the organiser matches too. Someone already invited to a meeting who forges both is outside what the app can catch.
- "Not answered" comes from the status Android stores for you on each event. A calendar provider that does not report it makes every entry count as vouched for. Events on a shared or subscribed calendar have no reply to give and count as vouched for.
- Releases are signed with one key kept on the maintainer's computer. If it is ever lost, the next release will need the old app uninstalled first.
- On the night the clocks go back, events in the repeated hour draw on top of each other in the day views.
- Search, event editing and drag to reschedule are not built.

## Licence and security

MIT. See [LICENSE](LICENSE). To report a security problem, see [SECURITY.md](SECURITY.md).
