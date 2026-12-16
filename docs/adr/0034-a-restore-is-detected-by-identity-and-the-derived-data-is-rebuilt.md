# 0034. A restore is detected by identity, and the derived data is rebuilt from scratch
Date: 2026-12-16 · Status: Accepted · Closes ADR-0019 §5 (the restore row, "a later step")

## Context
A restore from another app's backup changes the provider's ids. `docs/04`'s row said every label is orphaned and nothing re-labels. **That understates it: a restore can leave labels *wrong*, not merely orphaned.**
If the platform reuses ids, label 5 now describes a *different* message that happens to have id 5: `existingIds` answers "present", reconcile keeps it, and that message wears another message's category.
Counting orphans (what reconcile's refusal does) cannot see that, so detecting a restore needs an **identity** check, not an existence check. The rows the docs ruled out stay ruled out: reconcile cannot reset the checkpoint (the
old orphans are still there and over the refusal, so it would re-trigger for ever), and reconcile still labels nothing (ADR-0019 §5). **What the platform does with ids after a delete-all is not established** (device row
2.8d-a); this design works for both outcomes (every old id gone, or old ids reused) and the row only says which one a user will meet.

## Decision
**1. Detection compares the thread each label was filed under with the thread its message is in now.** `RebuildAfterRestore` samples the **lowest** 200 labels per table, asks the provider (one `_id IN (...)` read per table,
selecting the id and the thread only) and counts a label **wrong** when its message is gone (an orphan) or is in another thread. A thread of 0 or below is "not filed" and is **excluded**, not counted as agreement: **a sample
that empties out reads as nothing to judge, never as unanimity.** A restore is declared when **more than half of the judged sample is wrong**, the simple majority ADR-0019 already uses, because a threshold that cannot be
justified is worse than a crude one that can. **Thread, not address:** an MMS's address is a per-message read of another table, so identity by address would be up to 200 reads per night; the thread is in the row already read.

**2. Provider alive, or nothing happens.** The provider must hold messages (a count above 0) **and** return one when asked (a probe page); a table that counts rows and returns none is not alive. A user who deleted everything
(count 0) and a provider that cannot answer (an exception) are **not** a restore, and nothing is deleted for either. The check runs only for a scan that is complete and current and only when there are labels.

**3. The rebuild deletes everything derived, in one transaction, and restarts the ordinary scan.** `LabelRebuildDao` deletes every `message_label` row, nulls the two cache columns of `conversation_meta`, and resets `scan_state` to
the start with no completion time. **It names those three tables and no others**: `sender_profile` (overrides and blocks) and the user columns of `conversation_meta` (pins, archives, mutes) are unreachable from it, and a test
holds that as behaviour. Overrides survive because the scan re-reads them from `sender_profile`. The closed loop is closed because after the transaction there are no orphans left to be over any refusal; **a second run
reads zero wrong and cannot re-trigger** (tested). It runs in `ReconcileWorker` **before** reconcile, which then has nothing to do; **reconcile and its refusals are unchanged**.

**4. It is delete-and-rescan, not mark-and-sweep.** The rejected alternative rewrote the labels first and then deleted whatever the pass had not rewritten. It needs a persisted sweep marker (a migration on `scan_state`, the table
that decides whether the scan runs), and it introduces a **selective-loss mode**: a label survives only if the pass rewrites it, and a message whose classification throws is not rewritten, so the sweep deletes a label
that was perfectly good, exactly the labels whose rebuild failed. Delete-and-rescan loses everything uniformly and the next scan retries all of it. **Pinned by a test**: a message whose classification fails after a rebuild
ends with **no** label, never a stale or wrong one, so that nobody "improves" this into the sweep.
**What the user sees:** the tabs read Personal until the scan finishes. **That is not a new state: it is exactly what a first install shows**, and the scan's progress bar is the existing explanation. For a user who has just
restored thousands of messages in another app it is the expected aftermath. If the provider then refuses (the role was lost), FR-M13's banner is already on screen. A failed `enqueue` after the rebuild is harmless:
the scan is state-driven (ADR-0016), `scan_state` now says no completed scan, and the next launch queues it.

## Consequences
- **Bounded, and unlike `newestByThread`:** the sample read is `_id IN (<= 500 ids)`, **one row per id asked about**, so its size is set by the id list and not by the table. (`newestByThread`'s `thread_id IN (...)` returns every row of
  every thread named, which is why `docs/07` §5's "bounded by the number of queries" was true of the count and wrong about the work.) Per night: two counts, up to two probe reads of one row, two id-bounded reads. **Unmeasured.**
- **A mass delete made in another app looks like a restore** when it removes most of the oldest labels (the sample is the lowest ids). It costs one re-scan and also clears the orphans reconcile refuses to delete.
- **Residual risk, unfixable without a fingerprint: a restore whose reused ids happen to carry the same threads for more than half the sample is missed.** `docs/04` makes a label fingerprint conditional on "testing shows
  reuse"; **row 2.8d-a is that test.** If it shows the platform reuses ids, a fingerprint stops being barred by `docs/10` §4 rule 11 and becomes justified work with an observation behind it. Not built.
- **Not covered, and created by this choice: a message whose classification throws during the rebuild scan is unlabelled indefinitely.** Nothing re-reads a message the scan passed over: step 2.8d's catch-up looks only *above* the checkpoint, so it never revisits it, and nothing else will until a `CLASSIFIER_VERSION` bump or another rebuild. The thread reads as Personal, the state this step exists to reduce, and only the messages whose classification threw are affected. (An earlier draft of this note said the next scan retries it; it does not.)
- **Not covered:** a partial restore that changes fewer than half of the sampled (oldest) labels leaves stale or wrong labels for the rest; messages that exist but carry no label are the scan-again path of ADR-0033.
