# Security

Monocal reads your calendars. If you find a way to make it show the wrong thing, leak what it reads, crash, or do anything its README says it cannot, that is a security problem and worth reporting.

## Reporting

Use GitHub's private reporting: the **Security** tab of this repository, then **Report a vulnerability**. That reaches the maintainer without making the details public. Please do not open a public issue for something exploitable.

Say what you did, what happened and what you expected. A calendar event that triggers it (title, notes, times) is the most useful thing you can include. Invent the details: do not send real calendar data.

This is a personal project maintained in spare time. There is no bounty and no promised response time.

## What the app promises

- It asks for `READ_CALENDAR` and nothing else. It has no network permission. The build fails if that changes (`verifyReleasePromises` in `app/build.gradle.kts`).
- It never writes to a calendar.
- Only the launcher activity and the widget receiver can be started by other apps.
- It has no network access of its own. Its widget rows go to your home screen app, and a place or link you tap is handed to your maps or browser app.
- It logs counts, timings and the names of errors, not event text.

## What it does not protect against

Read "Limits" in the README before relying on it. In short: text in a calendar event is written by whoever sent the invitation, the folding rules are heuristics, and an attacker who is already an invitee of a meeting has more room than a stranger.
