# 0037. Finding each blank thread's newest message with one sub-select per chunk, by newest date, and a plain read where it is not answered
Date: 2026-12-16 · Amended: 2026-12-30 (the fallback) · Status: Proposed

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

**Where the sub-select is not answered, the same chunk is read plain** (`thread_id IN (...)`, the newest by date kept in memory: `NewestPerThread`, over the
`plainNewestByDate` the drafts mark already uses), for that table and that read. Three answers fall back: an `IllegalArgumentException` or `SQLiteException`, **no cursor**, and
**no rows**. Zero rows is also the truth for threads that have nothing in that table; the plain read then finds nothing either. **Nothing is remembered.** If the plain read or the
text read is refused too, the preview fails open as before (`TelephonyMessageRepository.derivePreviews`): blank, not remembered, retried on the next emission.

As first written (2026-12-16) there was no fallback, on purpose: `docs/10` §4 rule 11 rejects a guard for a fault nobody has observed. A refusal has since been observed, and what it
is evidence of is set out next.

## What the fallback rests on (2026-12-30)

- **The owner's phone, through `adb shell`, not from inside this app** (`docs/07` row 2.8j-a; Pixel 9 Pro, Android 17): `content://sms` printed no rows and no error,
  `content://mms` threw `IllegalArgumentException: SELECT token not allowed in query`.
- **AOSP's provider asks who is calling.** It checks a selection for sub-queries only when the caller has restricted access, meaning neither system, phone nor the default SMS app
  (`ProviderUtil.isAccessRestricted`): `SmsProvider.query` then returns null and `MmsProvider.query` lets the exception out. A shell is such a caller. Read in the GitHub mirror
  `aosp-mirror/platform_packages_providers_telephonyprovider`, archived in 2023, so **it is not Android 17's code**.
- **Observed on the API 34 emulator** (2026-12-30): `adb shell content query` gave the phone's two answers. **From inside this app** (a temporary instrumented probe, not committed):
  without the role, `content://sms` returned no cursor, `content://mms` threw the same exception and the repository still filled the preview; holding the role, both were answered.

**So the likeliest reading of the phone's result is that it was the shell's answer, and that this app, holding the role, is answered there too. That is inference.** The fallback is kept
because what that phone answers the app has not been seen, and being wrong there puts "Attachment" over every blank thread. The refusal this app does meet, without the role, reaches no
screen today: `MainActivity` shows onboarding then, not the inbox. **To answer it on the phone:** open the app holding the role and read `adb logcat -d -s SmsOrg/Db`. A
`sub-select refused` line is an exception or no cursor; no such line means neither happened (an answer of no rows is not logged). If the phone proves to answer, removing the fallback
again is a fair choice.

## What it costs

- **Answered:** nothing new, except that a table holding no message of a chunk's blank threads is asked a second time, plain, and returns nothing.
- **Not answered:** every message row of the blank threads, and one wasted query per table and chunk each time they are derived. On the owner's inbox (`docs/07`, the run of
  2026-12-17) the 175 blank threads held **665 message rows** between both tables, the largest 60: 3.8 rows read for each one needed. A preview is remembered against the thread's date and
  count, so all of them are read on the first emission of a process and only changed threads after that. **Not timed.** The rows grow with the messages in blank threads, with no bound, and
  TC-PERF-03's P1 would be red on such a provider.
- **Not caught:** an answer that has rows but too few or the wrong ones. Never observed.

## Alternatives weighed
- **Remember a refusal for the life of the data source** (what this ADR first said a fallback would do, and what the code did before the fallback was taken out). Saves one query per table
  and chunk. Rejected: the answer follows the SMS role, which can be taken up while the process lives, and the memory would hold the unbounded read until a restart. An answer of no rows
  also cannot be told from a table that has none, so it could not be remembered safely on its own.
- **Always read plain and drop the sub-select.** Simplest, and no private table names. Not chosen: holding the role, the bounded read is answered wherever the app has been observed asking.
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
- **Two read paths for one question.** `NewestPerThread` is the only place that chooses, and the fake provider models all three refusals (`TelephonyConversationPreviewTest`).
- **Ties on date inside one thread** return either row, as the unbounded read did.
- **What a test must keep doing:** seed ids and dates in different orders and assert the TEXT shown (TC-READ-13), through a real SQLite engine, because the fake provider can only apply a Kotlin
  re-implementation of the selection. A green row count (P1) is not evidence the read is right.
