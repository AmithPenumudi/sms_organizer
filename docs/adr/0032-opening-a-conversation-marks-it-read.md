# 0032. Opening a conversation marks it read
Date: 2026-12-16 · Status: Accepted

## Context
The owner reported an unread count that would not clear: a conversation read in the app still showed its badge. The first explanation offered was wrong -- that
`MarkConversationRead`'s provider write is a silent no-op while the app is not the default SMS app, which is true (observed in the step 2.8 emulator probe, run
49684110118: the call returns normally and the provider reports `rows=0`) but is **not** this. The owner's app **is** the default.

The actual cause, **established by reading `main` at `8b25dee` and not by running it**: nothing marks a thread read when it is opened. `MarkConversationRead` has exactly two
production call sites -- `InboxViewModel.onMarkSelectedRead`, which is select-rows-then-tap-mark-read, and `NotificationActionReceiver`, which is the shade's Mark read button.
`ConversationViewModel` does not take it; it takes `MarkRead`, which `MessageSelection` uses for messages the user has deliberately selected *inside* a thread. The view model's
`init` loads the active SIMs and nothing else, and the conversation screen's only `LaunchedEffect` is the scroll-to-message one.

**This is a requirements gap, not a regression.** `01` FR-M10 says "Mark read/unread" as an explicit user action, and no document has ever said that opening a thread marks it
read. No step built it because no requirement asked for it, and no test failed because nothing was specified to fail. The reply path was specified (`02` §6: "Sending a reply
marks the conversation read and takes its notification down") and the open path was not, which is why the asymmetry survived nine steps of a feature area that touches read
state constantly.

## Decision
**1. Opening a conversation marks the whole thread read, through `MarkConversationRead`.** Not a new use case: the existing one, given to `ConversationViewModel`. That it also
cancels the thread's notification is wanted -- a thread the user is reading should not still be in the shade -- and is the same bargain the reply path already makes.

**2. On open, not on scroll.** The alternative is below. On open means: once, when the view model for that thread is created.

**3. It stays a no-op while the app is not the default.** The provider refuses the write (run 49684110118) and the app does not pretend otherwise: no local read marker, no
second source of truth for read state. `04` already puts read/seen in the provider and nowhere else, and a read flag that disagrees with the provider is worse than a badge
that will not clear in read-only mode, where FR-M13's banner already tells the user the app cannot write.

## Consequences
- **Not built, and deliberately: a message arriving while the thread is already open stays unread.** Marking happens when the thread is opened, which was the question the owner
  answered; re-marking on arrival was not asked for and is not here. **The predicted consequence, written down before anyone meets it:** a user looking at an open thread when a
  message lands sees the badge come back for a message on their screen, which reads as the same defect this ADR closes. If that is reported, it is this paragraph and not a new
  discovery. Doing it would need the thread's *resumed* lifecycle, not just its open-ness -- a thread left open in a backgrounded app must not swallow what arrives in it -- and
  that lifecycle condition is the part that would be got wrong, which is a second reason not to add it unasked.
- **More messages become eligible for auto-clean.** FR-S8 deletes only *read* messages. Marking on open means a one-time code the user glanced at is now clean-eligible after
  N days where before it was not, unless they had explicitly marked it read. The switch is off by default and shows a count before it ever deletes, so the user still sees the
  number change; it is a real widening of what that feature can remove and is recorded here rather than discovered later.
- **The shade empties faster.** Opening a thread cancels its notification even if the user opened it from the launcher and never looked at the newest message.
- The unread *conversation* counts on the three tabs (FR-S2) fall as threads are opened, which is the point, and the per-row unread message count (FR-M19) goes to zero for the
  opened thread. A muted thread keeps its count only until it is opened, same as any other.
- **Not measured:** the write is one provider statement per table on open. Nothing here times it, and the gate's first named gap (`07` §5) is that provider cost is invisible to
  the benchmark build, so a claim either way would be unfounded. The thread screen already reads both tables on open.

## Alternatives considered
- **Mark read only once the newest message has been scrolled into view.** Honest -- it marks read what was actually on screen -- and it is what a strict reading of "read"
  implies. Rejected: it needs the list's scroll state wired into a use case, it is surprising (every SMS app on the phone marks on open, so a count that lingers reads as the
  same bug the owner just reported), and a short thread that fits on one screen makes the two behaviours identical anyway. The gap it closes is a user who opens a long thread,
  reads nothing and leaves; that user has still seen the newest message, because the screen opens at the bottom.
- **Keep our own read marker in the encrypted database, so the badge clears even in read-only mode.** Rejected under decision 3: a second source of truth for a provider column,
  diverging the moment another app marks something read, for the sake of a mode in which the app already tells the user it cannot write.
- **Leave it as specified and tell the user to use Mark read.** Rejected: the owner found the behaviour by being confused by it, which is the evidence the specification was
  wrong rather than the user.
