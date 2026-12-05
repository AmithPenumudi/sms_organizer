# 0007. A notification tap opens a conversation through an explicit intent, not a URI deep link
Date: 2026-12-05 · Status: Accepted

## Context
`03-code-structure.md` §3.4 says "Deep links from notifications open
`Conversation(threadId)`", and `09-tech-stack.md` lists "works with deep links
from notifications" among the reasons for choosing Navigation Compose. Step 1.3d
has to make a tap do that.

"Deep link" in Navigation Compose means a concrete mechanism: a route declares a
URI pattern, the activity declares a matching `<intent-filter>`, and
`NavController` resolves the incoming URI against the graph. The notification's
`PendingIntent` then carries, say, `smsorganizer://conversation/42`.

That intent-filter is the problem. It is a new **exported** entry point: any app
on the phone can fire `smsorganizer://conversation/42` and put a chosen
conversation of this app on screen. It cannot read the thread — the UI shows it
to whoever is holding the phone, not to the caller — but for an app whose whole
claim is that message data never leaves the device, adding a way for an
arbitrary caller to pick which of the user's conversations is displayed is
surface that buys nothing. `10-privacy-security.md` §2.7 asks for the smallest
exported surface the app can work with, and `02-architecture.md` §6 says the
exported components are only the four the SMS role requires.

The constraint that makes this a decision rather than a detail: `core:notifications`
builds the notification but may depend only on `core:model` and `core:domain`
(docs/03 §1), so it cannot name `MainActivity` either way. Something has to
cross that gap.

## Decision
The notification's content `PendingIntent` is an **explicit** intent at
`MainActivity`, carrying the thread id in an extra.

- `MainActivity.conversationIntent(context, threadId)` builds it, and
  `MainActivity.threadToOpen(intent)` is the only thing that reads it back. The
  extra's name appears in those two functions and nowhere else.
- `SystemNotifier` takes `conversationIntent: (Long) -> Intent` as a
  constructor parameter. `AppContainer` passes `MainActivity::conversationIntent`,
  which keeps the composition root the only place that knows both the
  notification and the nav graph — the same inversion `SmsReceiveHost` and
  `NotificationActionHost` use for manifest receivers.
- `MainActivity` is `singleTop`, so a tap while the app is open reaches
  `onNewIntent` instead of starting a second copy of the one activity.
- `SmsOrganizerNavHost` takes the requested thread as a parameter and navigates
  with `popUpTo<Inbox>`, so Back from a conversation reached by tapping a
  notification goes to the inbox rather than to whatever thread was open before.

No URI scheme is declared, and `MainActivity`'s exported filters stay the two it
already had: `MAIN`/`LAUNCHER` and `SENDTO`.

## Consequences
- The notification tap is reachable only by this app's own `PendingIntent`s, which
  the system delivers without the target being reachable by anything else.
- Navigation Compose's deep-link machinery is unused. Nothing else in the app
  wants it today; `09-tech-stack.md`'s reason for the library still holds for the
  day something does — app shortcuts, a widget, an `https` link — and adding a
  URI route then does not conflict with this ADR, which is about the notification
  only.
- Back-stack synthesis is this app's job rather than the library's. It is one
  `popUpTo<Inbox>` in one place, and the shallow graph (Inbox → Conversation) is
  why that is enough. A deeper graph would be a reason to revisit.
- The thread id crosses a process boundary as an untyped extra, so a mismatch
  between the two halves cannot fail to compile. `ConversationIntentTest` tests
  the round trip for that reason.
- `MainActivity` is `singleTop` for every entry, not just notifications. A
  `SENDTO` arriving while the app is foreground now reaches `onNewIntent` too,
  which step 1.4 has to handle when it builds the composer (it is logged and
  ignored today).

## Alternatives considered
- **A URI deep link, as docs/03 and docs/09 suggest.** Idiomatic, and the
  library handles back-stack synthesis. Rejected on the exported entry point
  above; the gain is machinery this graph does not need.
- **A URI deep link with the filter gated by a signature-level permission.**
  Keeps the mechanism and closes the surface, but a permission exists to be
  held by someone, and nothing would hold this one. Complexity for no caller.
- **An interface on the host application** (`ConversationIntentHost`, alongside
  `SmsReceiveHost`), with `SystemNotifier` casting `context` to it. Equivalent
  in effect; a one-function interface where a function parameter does the same
  job, and `SystemNotifier` is constructed by hand anyway, unlike a manifest
  receiver.
- **Let `core:notifications` depend on `:app`.** Would invert the module graph
  for one intent.
