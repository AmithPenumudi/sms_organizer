# 0008. The delivery report's `PendingIntent` is mutable; every other one stays immutable
Date: 2026-12-05 · Status: Accepted

## Context
`02-architecture.md` §4.2 says, of the status callbacks a send attaches: "All
`PendingIntent`s are `FLAG_IMMUTABLE` and explicit (component set)." That is the
right default and matches `10-privacy-security.md` §2.7 on keeping the exported
surface and the capabilities handed out as small as the app can work with.

Step 1.4c implements the receiver behind those callbacks, and the two callbacks
turn out not to be the same shape:

- The **sent** result is the broadcast's own `resultCode`:
  `Activity.RESULT_OK`, or one of `SmsManager.RESULT_ERROR_*`. A result code is
  a parameter of `PendingIntent.send`, not part of the intent, so an immutable
  `PendingIntent` carries it perfectly well.
- The **delivery** result is a raw SMS-STATUS-REPORT PDU. The platform puts it
  on the intent as the `pdu` extra through the fill-in intent of
  `PendingIntent.send(Context, int, Intent)`, and the TP-Status byte inside it is
  the only place the delivered-or-not answer exists (3GPP TS 23.040 §9.2.3.15).
  The broadcast's result code for a delivery report is `RESULT_OK` whatever the
  report says.

`FLAG_IMMUTABLE` is documented as: "the additional intent argument passed to the
send methods to fill in unpopulated properties of this intent will be ignored."
So an immutable delivery `PendingIntent` arrives with no `pdu` extra, and the
receiver has nothing to read. Every delivery report then looks identical --
which means the app would write `STATUS_COMPLETE` for reports that say the
message never arrived, and show a delivered tick on a message that was never
delivered. docs/02 §4.2 asks for "status COMPLETE or FAILED"; immutability makes
only COMPLETE reachable.

This is not visible in a unit test that stubs the delivery broadcast, because a
test constructs the intent with the extra already on it. It is only visible on a
handset, and only when a report says the message failed -- which is rare enough
that it would have shipped.

## Decision
`SmsStatusReceiver.sentIntent` stays immutable. `SmsStatusReceiver.deliveredIntent`
is **mutable**: `PendingIntent.FLAG_MUTABLE` from API 31, and no flag below 31,
where a `PendingIntent` is mutable unless asked not to be.

Both keep everything else docs/02 §4.2 asks for and more:

- Explicit, with the component set to `SmsStatusReceiver`.
- An action, `ACTION_SEND_STATUS`, so the broadcast says what it is.
- A data URI, `smsorganizer://send-status/{kind}/{messageId}/{partIndex}`, which
  is where the part and the message live -- not in extras, because
  `Intent.filterEquals` ignores extras and two parts whose intents differed only
  in an extra would be **one** `PendingIntent`.
- `SmsStatusReceiver` is declared `android:exported="false"`.

What a fill-in can do to an intent whose action, data and component are all
already set is add extras. It cannot replace a populated property, and
`FILL_IN_COMPONENT` is only honoured when the original has no component -- so it
cannot be redirected at another component either. The receiver reads two extras,
`pdu` and `format`, parses the PDU inside a `runCatching`, and uses nothing else
from the intent but its data URI.

The holder is the platform's own SMS stack, in the phone process. A
`PendingIntent` is sent with this app's identity, so the question this ADR
answers is not "who can reach the receiver" -- nobody else can -- but "what can
the holder change about the intent", and the answer is: add extras this app
either parses defensively or ignores.

## Consequences
- A delivery report that says the message did not arrive is recorded as
  `SendOutcome.NotDelivered` -- `status` to `STATUS_FAILED`, `type` untouched --
  instead of being silently recorded as a success.
- A temporary-error report (TP-Status 0x20-0x3F: the service centre is still
  trying) writes nothing at all, rather than a failure that a later report would
  have to undo.
- docs/02 §4.2's sentence about all `PendingIntent`s being `FLAG_IMMUTABLE` is
  now wrong as written, and is corrected there with a pointer here.
- One more API-level split in `core:telephony`, after
  `PlatformDefaultSmsAppRepository`'s and `SmsSender`'s. `SmsStatusIntentsTest`
  runs on API 26 and 36 for that reason.
- The two factories live on `SmsStatusReceiver`'s companion rather than in
  `AppContainer`, so the URI, the request code and the mutability sit next to the
  code that parses them. `AppContainer` passes the two functions to `SmsSender`.

## Alternatives considered
- **Keep both immutable and treat the arrival of a delivery broadcast as
  delivery.** No capability handed out at all, and the delivered tick works for
  the common case. Rejected: it reports a definite failure as a success, which is
  worse than reporting nothing, and FR-M20's point is that the user can trust
  what the app says about a message.
- **Keep both immutable and ask for no delivery reports.** Honest, but drops a
  feature docs/02 §4.2 and FR-M3 both specify.
- **A second, mutable `PendingIntent` wrapping an inner immutable one.** There is
  no such construction: mutability is a property of the `PendingIntent` the
  sender holds.
- **Make the sent intent mutable too, for symmetry.** Symmetry is not a reason to
  hand out a capability nothing needs. The sent result is a result code, and an
  immutable `PendingIntent` delivers it.
