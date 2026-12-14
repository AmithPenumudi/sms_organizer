# 0020. While one-time codes are masked, the Copy OTP notification action is not offered, and it is not replaced by a confirmation
Date: 2026-12-14 · Status: Accepted

## Context
FR-S11 (Settings, off by default) read: "while a call is in progress, OTP codes are
masked until tapped, and the Copy OTP notification action asks for confirmation."

A notification action cannot show a dialog. "Asks for confirmation" therefore means
the action starts an activity that does: a translucent, dialog-themed activity that
the action's `PendingIntent` opens, says "Copy this code? Nobody legitimate asks for
it on a call", and has Copy and Cancel.

## Decision
**During a call with masking on, the action is not offered at all.** `OtpMasking`
(`core:domain`) answers "is masking on now" -- a call in progress **and** the
setting -- and the incoming-message pipeline asks it as the message arrives, passing
`offerCopyOtp` to the notifier. A tap on an action posted **before** the call began
re-checks at the tap (`SmsOrganizerApp.copyOtp`) and copies nothing. FR-S11 is
amended to say what is built.

The user who wants the code during a call opens the message, where the chip hides it
until tapped (the same switch they turned on, and the same tap it asks for).

## Alternatives considered
- **A confirmation activity behind the action** (what FR-S11 named). Rejected: a new
  activity and manifest entry (not exported, but one more component to keep closed,
  `docs/10` §3), a dialog that appears over whatever app is in front -- including the
  call screen -- and a confirmation the person on the line can simply talk the user
  through ("press Copy"). A prompt the caller can dictate protects less than an
  action that is not there.
- **Offering the action and masking nothing in it.** Rejected: it is the shortest path
  from a call to a copied code, and the thing FR-S11 exists to lengthen.

## Consequences
- **What is not masked, said plainly:** a notification's own text. The system draws
  the message in the shade and on the lock screen; an app cannot hide part of it
  after the fact. FR-S11 and the Settings row say so.
- The decision is made at **arrival** and again at **tap**, because the two can be on
  either side of a call's start.
- The chip's first tap while masked shows the code and copies nothing; a second tap
  copies. The bubble's own Copy and Forward act on the masked words until then, so
  neither is a way round (`docs/07` §3.21).
- Settings gains one switch, off by default; failing to read it is "off".
