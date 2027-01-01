# 0061. The catch-up looks a bounded window below its checkpoint, not at a fingerprint
Date: 2026-12-31 · Status: Accepted · Reverses a pre-commitment in `docs/04` §3 (a `label_fingerprint` column, "added if testing shows reuse"). Does not amend ADR-0016 (*when* a scan runs) or ADR-0033 (that it looks again), which are unchanged.

## Context
`content://sms` **reuses an id after a delete**, and `content://mms` does not: observed on an API 34 emulator on 2026-12-30 (`docs/07` row 2.8d-a). The scan's catch-up looked only above each table's checkpoint, so a message arriving on a reused id sat *below* it and was never classified; it kept the default label. Observed two-way, with a fresh id as the control: the fresh message was picked up and moved to its tab, the reused one stayed in Personal. **That observation is one emulator's.** Whether a Pixel's provider recycles ids the same way is not established, and an ADR cannot establish it; the observation lives in the step and its row, with its date and build.

`docs/04` §3 said of this case that a hash of (`address`, `date`) "**is checked** before trusting an old label". It was not: `label_fingerprint` is in no Kotlin file and no schema JSON (`core/database/schemas` holds versions 1 to 3), and `ALL_MIGRATIONS` is `MIGRATION_1_2` and `MIGRATION_2_3`. **The document claimed, in the present tense, a protection that never existed.** That sentence is corrected in the same change, and it is the worse half of this finding.

Step 2.8f does not cover the case, though a comment in the code handed it over: `RebuildAfterRestore` samples the lowest 200 labels per table and triggers on a simple majority being wrong, and this defect produces one wrong label at the **top** of the table.

## Decision
`ScanInbox.catchUp` also reads the `REUSE_WINDOW` (500) ids under each checkpoint, and relabels a message there whose label **cannot be about it**: no label stored, or a label written *before the message arrived* (`LabelRepository.classifiedAtOf` against the message's date). A label as new as its message is left alone. The checkpoint is never moved down and is saved only when it moved. No schema change, no migration.

Only ids at the **top** of a table are reused (the next id is the highest remaining plus one), which is what makes a bounded look valid: a reused id sits within as many ids of the checkpoint as there were newest messages deleted.

## What each claim rests on
Each is a test that fails if the claim is false (`ScanInboxReusedIdTest` unless stated), with the mutant that was applied recorded in `docs/07` §3.11, "Step 2.31".
- **A reused id with no label is labelled** -- `a message on a reused id below the checkpoint is labelled, as the fresh one above it is`; the same run that failed against the unchanged code (*expected [10, 11] but was [11]*).
- **A stale label is replaced**, because a relabel *replaces* -- `a label older than the message it sits against is replaced`. **This second case was not observed.** It is the case where another app deleted the message, leaving its label behind, and a new one took the id. It is covered because relabelling replaces at no extra cost, and **no guard exists whose only justification is that case**. A fixture shows the code does it; no phone has shown it happens.
- **The age boundary is the message's own date** -- `a label at least as new as its message is left alone`, `a label one millisecond older than its message is replaced`.
- **The window has a bound, and it is the stated precondition** -- `an id inside the window is seen and one just past it is not`.
- **A launch that finds nothing writes nothing** -- `ScanInboxCatchUpTest.with nothing above the checkpoint it writes nothing`, which also asserts the exact reads.
- **Both tables** -- `a reused id in the MMS table is caught as well`. Applied to MMS although only SMS was observed to reuse: it costs one more read of a small window, and no provider's behaviour is assumed from one emulator.
- **Unverified, and said so:** (a) the cost on a phone; (b) that the label's `classifiedAt` and the message's `date` come from one clock, so that a clock set backwards cannot make a fresh label look stale -- if it did, the result would be an idempotent relabel, not a wrong one, but no test sets a clock back; (c) any behaviour of a real provider other than the emulator's.

## Consequences
- **Gives up a guarantee for a bound.** A fingerprint (a hash of address and date stored on the label) would recognise a reuse at *any depth*; this misses a reuse **deeper than 500 ids below the checkpoint**, which takes deleting 500 of the newest messages and then receiving one. That is the price, stated as a precondition and tested at its edge.
- **Cost, unmeasured.** A launch used to make one empty read per table; it now makes, per table, one read of the window and the empty read above it, plus one `classifiedAtOf` query per page that reaches below the checkpoint (`TC-SCAN-05` asserts the exact reads, so the count is a fact and the time is not). **No timing was taken**: the JVM tests use fakes that cannot time a provider, and no phone was available. This is the most measured part of the app -- cold start on the owner's phone was 9.1-9.6 s against NFR-4's 1 s (rows 2.8e-a, 2.8k-a) -- so nobody may assume the extra reads are free. The pass is silent, once per process and 60 s after start (ADR-0033), which is why it is not on the cold-open path; that is a reason, not a measurement.
- `LabelRepository` gains `classifiedAtOf`, answered by the same query that already reads whole label rows. It is on `LabelRepository` and not `LabelMaintenance`, which is the port that can delete labels and which the scan must not be handed.

## Alternatives considered
- **A `label_fingerprint` column**, as `docs/04` pre-committed. A guarantee at any depth; costs a schema change, a migration and an instrumented `TC-DB-02`, for a case observed once on an emulator. Not taken *now*; this ADR is the record that testing showed reuse and the choice went the other way. It remains the answer if a reuse below the window is ever observed.
- **A time watermark in `ScanState`** ("everything dated after the last look"): exact and id-independent, but also a schema change.
- **Re-read and relabel the whole table every launch:** correct at any depth and unaffordable on 50,000 messages.
- **Leave it to step 2.8f:** it cannot see this defect (see Context).
