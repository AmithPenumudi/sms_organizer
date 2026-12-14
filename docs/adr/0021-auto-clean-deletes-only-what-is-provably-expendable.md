# 0021. Auto-clean deletes only what is provably expendable, and shows the count before it starts
Date: 2026-12-14 · Status: Accepted

## Context
FR-S8: "Optional auto-clean: delete OTPs older than N days and promotions older than
N days (off by default)." Unlike reconcile (ADR-0019), which deletes derived data we
can rebuild, this deletes **the user's messages from the provider, with no undo**
(ADR-0009), and nothing can bring them back. Every predicate below is therefore
chosen by what its inversion destroys.

Two facts about the data decide the shape. docs/05 §5's own corpus holds "OTP 482913
for txn of Rs 1500": "has a one-time code" and "is only a code" are different sets, and
the difference is a transaction record. And a label has no message date: age can only
come from the provider's own row.

## Decision
**Two independent switches, each with its own N, both off by default** (FR-S8 read
honestly): OTPs, default 7 days, minimum 1; promotions, default 30 days, minimum 7. The
minimum is enforced in the use case, not only in the screen.

Every one of these must hold for a message to be deleted, checked per message at delete
time from the provider's row and our label:
- **Received** (box inbox): the user's own sent messages are never touched.
- **Read**: an unread message is the one the user has not had the chance to want.
- **A known date, after zero, before the cutoff**: a row with no date reads as 1970 and
  would be "old"; **an unknown date is never old.**
- **Not from a saved contact**, looked up at delete time.
- **Labelled**: an unlabelled message is nobody's verdict.
- **OTP switch**: the label holds a code, the category is Transactional, **and the body
  is only a code** -- no amount (`Rs`/`INR`/`₹` and a number), no masked account
  (`XX1234`), no debit/credit/balance words. The test lives beside `OtpExtractor` in
  `core:classifier` (one definition of what a code is, docs/05 §5). **This may
  legitimately match very few messages in an Indian inbox, because so many codes arrive
  with an amount attached**; that is the conservative direction on purpose
  (over-keeping costs bytes, under-keeping costs records), and a low count is not a bug to
  widen. Only the owner's corpus can say the real fraction.
- **Promotions switch**: the label is Promotional, holds no code, and the body has no
  amount or masked account (a promotional-labelled bill reminder is not marketing).

**`USER_OVERRIDE` promotional is excluded.** "Move to Promotions" is a *filing* decision,
not consent to deletion, and the two compound badly: a move is retrospective and
sender-wide (docs/02 §4.4), so one move silently enlarges the deletable set to include
that sender's whole history, and the only count the user ever saw was in a dialog before
the move. The failure would be irreversible and arrive weeks later without notice.
Hand-filed spam is therefore the one thing never auto-cleaned, which is slightly
backwards as a feature and reversible; the alternative was sensible and not. A later step
can widen it deliberately.

**The guard that is not a predicate: the user sees the number.** Turning a switch on, or
making a set larger (a switch going on, or N going down), first shows a dry-run count
from the **same predicate code** the worker runs ("Delete N messages now, and then
older ones daily? This cannot be undone") and changes nothing until confirmed. Changes that shrink the set (N up,
a switch off) are applied at once. A percentage refusal like reconcile's would block the
feature on the one run where it is doing exactly what was asked; a human at that moment
is the better check. Preview and run share one selection function, so they cannot
disagree, and a test fails if they do.

**Bounds that are not predicates.** At most **1,000 messages per switch per run** (the
rest next day): a clock set years ahead or a lying provider does bounded, not total,
damage in one run. Deletes go through `DeleteMessages` and so `ForgetLabels` (ADR-0019),
never the provider directly. It runs only as the SMS role holder; a refused read or
delete (`SecurityException`) deletes nothing and is not retried. It logs counts only.

## Alternatives considered
- **`otp != null` as the OTP predicate** (the letter of FR-S8): deletes "Your OTP is
  123456; a/c XX1234 debited Rs 5,000", the only record of that transaction.
- **A percentage refusal** (reconcile's): blocks the first run, which may legitimately
  remove years of codes; replaced by the count the user confirms.
- **Include `USER_OVERRIDE` promotional**: rejected above, and recorded so a later step
  can widen it knowingly.
- **A "clock is ahead" guard** (a run whose `now` is far beyond the newest message's date
  and which would delete at the cap): not built. The cap already bounds the damage, and
  a guard that cannot be tested cleanly is not worth its complexity. A clock set
  *behind* is harmless (fewer messages are old), and a message dated after `now` is
  never deleted.
- **Undo**: impossible for a background delete (ADR-0009); the count and the cap are the
  substitutes.

## Consequences
- FR-S8 is amended to say "OTPs" means messages that are only a code, and "promotions"
  means Promotional-labelled marketing the user did not file themselves.
- Step 2.5's pins and archives, when they exist, should be added to the guards: a pinned
  conversation is not auto-cleaned.
- A later widening (include amounts, include overrides) needs its own ADR, not a quiet
  predicate change.
