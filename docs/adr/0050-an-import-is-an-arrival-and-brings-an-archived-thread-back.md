# 0050. An import is an arrival and brings an archived thread back
Date: 2026-12-29 · Status: Accepted · Extends [0043](0043-a-waiting-mms-is-an-arrival-and-brings-an-archived-thread-back.md), [0022](0022-an-archived-thread-comes-back-by-a-write-on-arrival-and-fails-open.md)

## Context
ADR-0022 made an archived thread come back by a write on arrival; ADR-0043 added the waiting MMS as a
second arrival site. An import (FR-B2, ADR-0025) writes received messages into the provider and was a third
arrival that nothing covered: a backup restored into an archived conversation left the conversation archived,
with new messages in it the user had not seen in the inbox. **Owner decision (2026-12-28): incoming messages,
imported ones included, bring an archived conversation back; the user's own activity does not.**

## Decision
Import applies the same rule, through the **same implementation**, not a copy of it:

- `ArrivalRule.kt` holds the one write (`unarchiveFailingOpen`: `unarchiveOnArrival`, fails open, reports the
  stage `unarchiveOnArrival`) and the one gated form (`bringBackOnArrival`: the shared
  `isBlockedFailingOpen` check, ADR-0015, then the write). `ClassifyAndNotify` and `StoreMmsNotification` were
  moved onto it in the same change, and their tests are unchanged.
- `ImportMessages` calls `bringBackOnArrival` for each message that was **received** (`INBOX`) and **actually
  written**. A message the user sent is their own activity; a duplicate was not written; a blocked sender's
  message does not bring the thread back.
- **Once per thread per run.** A blocked sender's message does not count as the thread's arrival, so an unblocked
  one after it in the same thread still does.
  **That is why `bringBackOnArrival` returns a Boolean:** the thread is recorded as brought back only when it
  returned true. Recording it unconditionally would let a blocked first message stop a thread ever returning ("import
  sometimes doesn't un-archive"). Do not simplify it to `Unit`; `ImportArrivalTest` pins it.
- **No notification.** An import is silent (TC-BAK-01..03); this change makes no exception.
- A store that cannot be written costs the un-archive only: the import carries on and the failure is reported.

**Why no notification** (agreed with the coordinator): TC-BAK-01..03 already assert that an import is silent; "comes
back" and "notifies" are already decided independently (a waiting MMS comes back and does not notify, ADR-0043); and
restoring ten thousand messages must not post ten thousand notifications.

## Context correction
ADR-0043 says "two write sites", which reads as one mechanism with two callers. It was two copies: a private
`unarchive()` in `ClassifyAndNotify` and an inline `runCatching` in `StoreMmsNotification`; only the blocked check was
shared. This ADR makes the write shared too.

## Consequences
- Three arrival sites, one write. `ClassifyAndNotify` still asks the blocked-sender question itself, because it
  needs the answer for the notification as well; it asks the same shared function.
- A restore of a backup into an archived conversation shows it in the inbox again. The user can archive it again.
- **Unverified:** nothing here runs the write against the encrypted database during a large import, or on a phone;
  the tests use the in-memory fake. The write itself is the one ADR-0022 already issues per arriving message.

## Alternatives considered
- **Un-archive on any imported message** -- would undo the user's own archive for history they sent.
- **A second copy of the rule in `ImportMessages`** -- the three-ways-to-do-one-thing the owner asked to avoid.
