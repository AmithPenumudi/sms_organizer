# 0037. Finding each blank thread's newest message with one sub-select per chunk, by newest date, with no fallback yet
Date: 2026-12-16 · Status: Proposed

## Context
The inbox derives a preview for every thread whose provider snippet is blank (TC-READ-07). It first finds each such thread's newest message in each table
(`newestByThread`), then reads the text of exactly those rows. As written, the finding query was `thread_id IN (...) ORDER BY date DESC`, keeping the first row
seen per thread in memory. **That returns every message row of every thread asked about.** Step 2.8e measured it on the real provider of an emulator: rows returned grew
x20.00 with messages per thread and x2.00 with threads, while the number of queries did not move, so the count-of-queries assertion of `docs/07` §5 could not see it.

**What 2.8e did not show, and this ADR does not claim:** that those rows cost time. x20 the rows moved the repository's own read about x1.08 to x1.20, and in a fresh process
the whole first emission was about fourteen times the repository's read. **No speed-up is claimed by this decision, in any wording.** The reason to bound the rows is that
the work grows with the owner's total message count when it need only grow with their thread count, and that a bounded read exists.

## Decision
**Ask the provider for one row per thread, chosen by the newest `date`, in one query per chunk of 500 threads:**

```
_id IN (SELECT _id FROM (SELECT _id, MAX(date) FROM <table> WHERE thread_id IN (...) GROUP BY thread_id))
```

with `<table>` the provider's own name: `sms` for `content://sms`, `pdu` for `content://mms`. In SQLite an aggregate query with one `MAX()` gives its bare columns the values
from the row that held the maximum, so the inner select is the `_id` of the newest-by-date row of each thread. **It is `MAX(date)`, not `MAX(_id)`**: the highest id is the
newest insert, and after an import or a restore the order of ids and the order of dates differ. A `MAX(_id)` read returns one row per thread and shows an older message's text; it
**passes any test that counts rows** (it was run against the text tests and failed them, `docs/07` §3.23).

**There is no fallback read for a provider that refuses it, on purpose.** `docs/10` §4 rule 11 rejects a guard for a fault nobody has observed. Observed: the API 34 emulator's provider
accepted the selection on both tables. **That is one provider: one software-emulated image in one container, read as "works on a real provider" it would overclaim.** Not observed: any other provider, the
owner's phone included (device row 2.8j-a). **What a refusal does, and the choice made:** it is an `IllegalArgumentException` or a `SQLiteException`, and `withPreviews()` runs inside
`observeConversations()`, so left uncaught it would take the **whole conversation list** down, not blank a preview, contradicting the preview's own documented "fails open and is not remembered". So the
**existing catch is widened to those two types** (`TelephonyMessageRepository.derivePreviews`): a refusal blanks the preview like any other, is not remembered, and is retried on the next emission. That
is the documented contract being kept, not a guard that second-guesses the provider or a retry with the old read. **If row 2.8j-a, or any phone, shows a refusal, the fallback (retry once with the old
unbounded read, remembered per instance, the exception's class logged) comes back with that refusal quoted as its observation.**

## Alternatives weighed
- **Keep it (every row, first per thread in memory).** Costs work proportional to the owner's total messages. Not shown to cost time; rejected because a bounded read exists, not on a timing.
- **One query per thread, `date DESC` with `LIMIT 1` in the sort order.** Exactly one row each, no sub-select, no table names. N round trips instead of one. Two observations weigh against it,
  and neither is a timing of this alternative: (1) the owner's phone already measured **525 provider queries on the first emission** (three one-row reads per blank thread, 175 threads) as not
  acceptable (`docs/07` §3.6, 2026-12-15); this is the same N-round-trips shape, two per blank thread (350 for the same inbox, fewer and **not measured**); (2) in 2.8e, x20 rows moved
  the read about x1.1 to x1.2 on the emulator, which says a round trip there costs more than rows, the opposite of "more queries is not automatically worse". It also leans on a `LIMIT`
  smuggled through `sortOrder`, which is as undocumented as a sub-select (the contacts repository's KDoc declines the same trick for the same reason).
- **The documented `QUERY_ARG_LIMIT` per thread.** Same N round trips as above; whether the Telephony provider honours it is unobserved. Better than the sort-order `LIMIT` if N queries were acceptable.
- **Stop walking the cursor once every thread has been seen.** Saves nothing at the provider, which has sorted and filled its window before the first row is read.

**Neither this nor the per-thread alternative has been timed.** The choice rests on the shape (one query per chunk and bounded rows) and on the two observations above, and is revisitable the
day a phone gives a number (device row 2.8e-a is where it would come from).

## Consequences
- **`core:data` now knows two of the provider's private table names** (`sms`, `pdu`) and relies on it executing a sub-select in a selection. `docs/10` §3 says only the data source knows provider
  *columns*; table names and sub-select execution are one step further, onto surface AOSP does not document and an OEM may not share. The names live in one file (`NewestPerThread.kt`).
- **No fallback read on purpose** (above); a refusal is a blank preview that retries each emission, logged by class, not an inbox failure.
- **Ties on date inside one thread** return either row, as the unbounded read did.
- **What a test must keep doing:** seed ids and dates in different orders and assert the TEXT shown (TC-READ-13), through a real SQLite engine, because the fake provider can only apply a Kotlin
  re-implementation of the selection. A green row count (P1) is not evidence the read is right.
