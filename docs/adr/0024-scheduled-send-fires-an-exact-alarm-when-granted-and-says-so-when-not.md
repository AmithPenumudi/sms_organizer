# 0024. A scheduled send fires an exact alarm when the user has granted it and says so when not; a vanished row, a missed time and an interrupted send are reported, never silent
Date: 2026-12-14 · Status: Accepted

## Context
FR-M21: schedule a message for a chosen time; it survives a reboot, can be edited or cancelled
before it fires, and says plainly when sending failed. **This is not a new direction**: docs/06
§2.6 already says "Exact alarms need a justification on Android 12+; a scheduled message is one of
the categories Google names, but check the policy before shipping". This ADR records *how*, and what
the plan did not say.

TC-SCHED-01 says a message scheduled for +2 minutes sends **at that time**. A window of tens of minutes
fails the test as written, and a text meant for midnight arriving at 00:40 is the wrong text. WorkManager
cannot honour that (Doze defers non-expedited work by minutes to hours) and NFR-5 allows it only as a job,
never as a clock.

## Decision
**1. The permission and its fork.** `SCHEDULE_EXACT_ALARM` joins the closed set in
`ManifestPermissionsTest`, with its sentence in the manifest. At arm time:
- `AlarmManager.canScheduleExactAlarms()` true: `setExactAndAllowWhileIdle`.
- false (the default for a new install on Android 14+): `setAndAllowWhileIdle`, which is **inexact**, and the
  picker says so in words ("may arrive a few minutes late") with a button to the system's exact-alarm page
  (2.6b). The message is not refused and the user is not blocked.

Rejected: **`USE_EXACT_ALARM`**, auto-granted but restricted by Play to alarm-clock and calendar apps;
**`setAlarmClock`**, exact and permission-free but it puts an alarm icon in the status bar and is for alarm
clocks; **WorkManager**, above. **I cannot verify Play's current wording on `SCHEDULE_EXACT_ALARM` from here
and do not claim it**: it is a phase-3 check (docs/06 §Phase 3), and the app is distributed personally today.
NFR-1 stands: no `INTERNET`. `RECEIVE_BOOT_COMPLETED` is already in the set.

**2. NFR-5: a scheduled send is a broadcast.** One alarm per `PENDING` row (request code = row id), delivered to
a non-exported manifest receiver that works in `goAsync()` as the SMS receiver does. **Re-arming** is by broadcast
and by process start, all idempotent, none a poll: `BOOT_COMPLETED`, `MY_PACKAGE_REPLACED` (an update clears
alarms), `ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` (a grant turns the fallback into exact), and
`SmsOrganizerApp.onCreate`. Alarms are absolute epoch times, so a clock or timezone change needs no handling.

**3. Where the message lives.** `scheduled_message` as docs/04 draws it (Room migration 2→3, same encrypted
database). States: `PENDING`, `SENDING`, `SENT`, `CANCELLED`, `FAILED`, `MISSED`. **The provider row is not
written until it fires** (TC-SCHED-02); at fire it goes through the existing `SendMessage`, so it becomes an
ordinary outgoing message and a *radio* failure afterwards is that message's (failed bubble, Retry, the existing
notification), not this row's. Terminal rows are kept 30 days and purged at process start: **a row that is absent
is therefore never the result of a cancel or a send**, which is what makes decision 5 possible.

**What is kept is a tombstone, not a message.** A row that becomes `CANCELLED` or `SENT` **loses its body in the same
statement** (one conditional `UPDATE`, so no code path can forget): the user decided against a cancelled message, and a
sent one is already in the provider, so its text would only be a second copy in a table the user cannot see or purge.
The detection in decision 5 needs a row's *existence and state*, never its text. **`FAILED` and `MISSED` keep their
body**, because 2.6c's *Retry* and *Send now* need it and those are rows the user still has an action on; discarding one
there deletes the row with its text instead of waiting out the retention. `SENDING` keeps it until it is sent.

**4. Fire is claimed, not assumed.** `PENDING` → `SENDING` is one conditional `UPDATE ... WHERE state = 'PENDING'`;
only the caller that changed a row proceeds, so a double fire (alarm and a re-arm, two broadcasts) sends once
(NFR-3: no duplicate). A process that dies between the claim and the hand-off leaves `SENDING`. **That is the
one state where the message may or may not have gone**, so at next start it becomes `FAILED` with words that say
so ("may or may not have been sent; check the conversation") and is **not** retried automatically: a duplicate
text is worse than a doubt the user can resolve in one look.

**5. A fire that finds no row reports itself.** A cancel or an edit cancels the alarm, and a cancelled row is
kept, so an alarm that fires for a row that is **absent** did not get there by cancellation: the database was
recreated under it (docs/04 §4, a lost Keystore key) or could not be read. It posts a body-free,
number-free notification ("A scheduled message was lost: a message you scheduled was due, but the app has no record of it. It was not
sent.") and does nothing else. **Why "it was not sent" is a fact and not a hope:** a `SENT` row is kept 30 days (decision 3), so a row that is
absent cannot be one that went, and a one-shot alarm that fires on an absent row never fired successfully before. **That is true because of
the tombstone decision**: a change to the retention would make the sentence a lie, so it is stated here beside the copy. The only
false positive is none of the normal paths; the cancel/fire race lands on a kept `CANCELLED` row and is silent.
This is the only place the silence of a key loss is breakable **without storing anything in plaintext**, and it
catches the window between the loss and the next reboot (a reboot clears the alarms, and boot re-arm reads an
empty table). Outside that window nothing can tell a recreated database from one where nothing was ever
scheduled, and the Scheduled screen cannot say why it is empty; **docs/04 §4's reason for accepting the loss of
blocks ("there is no screen for it") does not transfer, and this does not use it**.

**6. Overdue is a third thing.** A row found `PENDING` with `fire_at` in the past (at boot, at an update, at a
late wake) is: **sent at once if it is less than one hour overdue; otherwise `MISSED`**, never attempted, with a
notification ("scheduled for 09:00, not sent: the phone was off") offering *Send now* and *Discard*. **One hour is
a choice, not a derivation.** It sits on the cautious side on purpose: a text the user wrote for a moment, sent
hours later by itself, is content they can no longer vouch for, and an unsent one costs one tap. FR-M21's
"say plainly when sending failed" did not name this case because nothing *failed*: it was never attempted, so
FR-M21 now says it out loud.

**7. `SENT` means the provider owns it; a refusal after hand-off is the bubble's.** `SendMessage` stores the outgoing row first and
then hands it to the radio. If the radio then refuses, the message is an ordinary outgoing one with a failed bubble and its own Retry
(and the ordinary failure notification). The scheduled row goes `SENT` and quiet: a `FAILED` row on top would be **two Retries for
one message, and the second sends it twice**. `FAILED` therefore means exactly "never reached the provider" (the insert was refused: role
lost, permission revoked), which is the one case where a blind Retry is safe. **The name `SENT` stops matching its everyday meaning
here ("it went") and is written down in `ScheduledState`'s KDoc and docs/04 so a later step does not reintroduce the bug.** The
code seam is `SendMessage.attempt`, which returns a `Refused(stored, cause)` instead of throwing when the row already exists.

**8. What the user is told, and what they may do from the notification.** One channel, `send_failed` (the user's own outgoing message
not going is what that switch is for; a second channel splits the control). The notifier is never given a body or an address, so the
lock screen cannot show either. **`INTERRUPTED` is its own state**, because the list and the notification must be able to say "may not
have been sent" and a blind retry there can duplicate. **There is no Send now on a notification**: it carries no body, so one tap would
send text the user has not re-read, which is exactly what decision 6 exists to prevent. The notification offers **Open** and **Discard**
for `MISSED` and `INTERRUPTED`, **Retry** for `FAILED` (never reached the provider, text unchanged), and nothing for a vanished
message. *Send now* and *Send again* are on the Scheduled screen, where the words are visible, and *Send again* asks first. Discarding
deletes the row with its text and cancels any stale alarm, so it can never come back as a "vanished" report.

## Consequences
- Four ways a scheduled message can fail to go, each with words: **failed to hand off** (`FAILED`, role lost or
  `SEND_SMS` revoked, provider insert threw), **interrupted** (`INTERRUPTED`, from `SENDING`), **missed** (`MISSED`) and
  **vanished** (decision 5). A radio failure after hand-off is an ordinary failed message, and the scheduled row is `SENT` (decision 7).
- No notification or log line carries a body or a full number (CLAUDE.md): "a scheduled message", a time, and the
  contact name only if saved.
- No cancelled or sent message's text sits in the database: the retention keeps a tombstone (docs/01 NFR-2).
- A scheduled message is lost with the database on a Keystore loss, which docs/04 §4 and FR-M21 now state. It
  can be **reported** (decision 5) but not **recovered**.

## Alternatives considered
- **An inexact window for everyone** -- fails TC-SCHED-01 as written.
- **Exact only, refusing to schedule without the grant** -- blocks a feature on a switch most users never find; the
  fallback with an honest notice is better than a refusal.
- **Send anything overdue** -- sends stale content unasked. **Drop anything overdue** -- silently loses it.
- **Delete rows when they finish** -- then an absent row could mean "sent" and decision 5 would cry wolf.
