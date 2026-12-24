# ADR-0041: A notification switch suppresses by not posting, and shows the system's state

- **Status:** accepted
- **Date:** 2026-12-24
- **Step:** 2.10 (FR-S12)

## Context

FR-S12 asks for a switch per notification channel, in the app.

Android already has such switches. Every channel this app creates is a row in
the system's own notification settings, and FR-S7 leans on that: Promotional is
a channel of its own precisely so a user who wants offers to buzz can turn it
up without the app knowing. Adding switches in the app therefore means two
places that appear to answer the same question, and the question the user is
really asking a switch is not "what is stored" but **"will this arrive"**.

Two things constrain the answer.

**What Android lets an app change about an existing channel.** Our own
`MessageChannel` KDoc said Android "ignores anything we say" about importance
after creation. That is not quite the rule, and the real one is narrower.
`NotificationManager.createNotificationChannel` on an id that already exists
updates the name, the description and the group (the group only if the channel
is not in one yet) and ignores every other field, **except** that importance is
changed if the new value is *lower* than the current one **and** the user has
not altered any setting on that channel. So importance can be lowered, once,
for a user who has never opened it, and can **never be raised**. (Source: the
`NotificationManager` and `NotificationChannelCompat` API references. The
developer guide's flat "you can't change the importance" is the same rule read
loosely.)

**Which way the two controls compose.** The app's preference can only ever
suppress a notification the system would have allowed. It cannot restore one
the system blocks. It is a second gate, never a louder one.

## Decision

**A switch suppresses by not posting, never by rewriting the channel.** The
preference lives in `SettingsRepository`, and `ClassifyAndNotify` consults it
beside the block list and the mute, inside the same `if` -- not as a fourth
early `return`, because the label, the seen mark and the un-archive are about
the message existing and only the notification is about announcing it.

**Every row reads the system's state as well as the app's.** A channel Android
blocks reads off, is not tappable, and carries a note saying who turned it off
and that only they can undo it. The app's notifications being off entirely is
one banner rather than the same note five times.

**The preference fails open.** An unreadable preferences file means nothing is
switched off, and a read that throws is reported and treated as "announce it".

**`send_failed` gets a row and no switch**, for the asymmetry FR-S12 records.

## Why not the alternatives

**Set the channel's importance to `IMPORTANCE_NONE` when the switch goes off.**
This is the obvious implementation and it is the wrong one, and not only
because the rule above makes it unreliable. It is **one-way**: turning the
switch off might lower the importance, and turning it back on could never raise
it again. For any user who had ever opened that channel in the system's
settings, even the off would be ignored. A control that fires once, in one
direction, for some users is worse than no control, because it fails silently
and differently per user, and the user has no way to tell which kind they are.

**Deep links only -- no switches in the app, each row opening the system's own
screen.** One source of truth, incapable of lying, nothing to keep in step, and
FR-S7's "own notification channel the user can change" already points at the
system UI. Rejected because the owner asked for a toggle *in the app*, and
because the cost of the honest in-app version is two cheap reads per screen
opening. The deep link is kept as the way out of every row that the app cannot
act on.

**Switches in the app that show only the app's own preference.** Rejected: our
switch would read "on" for a channel the user had blocked in Android's
settings, and nothing would arrive. It would be telling the truth about the
preference and lying about the outcome, which is the only thing the user is
asking it.

## Consequences

- The channel identity moved to `core:model` as `MessageChannelId`, because
  three modules now name the same five channels and only `:app` may see
  `core:notifications` (docs/03 §1). `MessageChannel` keeps the Android half
  and keys off it, so each channel's id is written once.
- `feature:settings` carries its own strings for the four row labels, since it
  cannot read `core:notifications`' resources. They must stay word-for-word the
  channel names: `:app`'s `NotificationChannelContractTest` is the only place
  that can check it, and does (TC-NOTIF-10).
- A `NotificationCapability` port in `core:domain`, implemented in `:app` over
  `NotificationManagerCompat` -- the same shape as `LockCapability`, and read
  fresh every time the screen resumes, never cached.
- There are now three suppressions on the receive path -- a blocked sender, a
  muted thread, a switched-off channel. All three only suppress and none is a
  notify-despite, so **their order cannot change the outcome**; it decides only
  how much work is done. No precedence bug is reachable, and a later reader
  should not "fix" an order that was never wrong.
- The rule about importance is **not** confirmed by a test in this repository.
  A Robolectric test would evidence the shadow's behaviour, not Android's,
  which is the closed loop docs/07 §3.9 warns about and exactly the sort of
  platform rule a shadow simplifies. It is cited from the platform reference
  and belongs in a device row.
