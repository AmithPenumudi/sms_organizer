# 0033. The scan looks again above its checkpoint
Date: 2026-12-16 · Status: Accepted · Amends ADR-0016 (a completed scan is no longer the end of it)

## Context
ADR-0016 made the scan a function of its checkpoint: no completed scan, or one from other rules, and it runs; otherwise it never does. Only three things write a label
(`ScanInbox`, `ImportMessages`, and this app's own receiver, `ClassifyAndNotify`). So **every message that entered the provider after the scan completed, by any other path, was
never labelled**: the commonest is every message another app receives while it holds the SMS role (the owner's phone, where Google Messages is the default), and the sharpest is a
restore from another app's backup (`docs/04` "Keeping the two stores in sync").
The consequence is not "every thread drifts to Personal". The conversation category cache is **keyed by thread**, so a thread labelled during the first scan keeps its category as
new unlabelled messages arrive. **What is invisible to the classifier, for ever, is every conversation that began after the scan completed**: no label, no cache entry, Personal.
`ExplainCategory` already returns `Basis.NOT_SORTED_YET` for exactly this state and there is a string for it: someone anticipated the condition, named it, and nothing was ever built
to leave it, which is evidence the gap was known and lost and not newly introduced.

## Decision
**1. A completed scan looks again, forward only.** `ScanInbox.catchUp()` reads each table in pages from **its own checkpoint** (`last_sms_id`, `last_mms_id`), labels what it finds
with the same `MessageLabeller` the scan uses, writes each page in one transaction and moves the checkpoint past it. It is resumable by that checkpoint, like the scan.
It needs no assumption about what the platform does with ids.

**2. It never un-completes a scan and deletes nothing.** `completedAt` is left exactly as it was, so `isNeeded` stays false and nothing queues a visible scan. It runs only for a
scan that is **complete and current**: an unfinished one, or one from older rules, is `invoke`'s job, and a catch-up writing labels behind its back would race it. A message this app's
receiver already labelled is labelled again (a label is replaced, not appended): once, because the checkpoint then passes it.

**3. It runs in the background, silently, once per process, after a delay.** `InboxCatchUpWorker`, its **own unique work name that nothing observes**, so the inbox's progress bar
(which watches `inbox-scan`) never shows for it. Queued from the same call that queues the scan, **only when no scan is needed** and **once per process** (`CatchUpGate`), not on every
resume. **Delayed by 60 s** so its two page reads stay out of the cold open's way (the owner's open already waits on the provider, docs/07 row 2.8-f); the delay is a choice to stay
out of that path, **not a measurement**.

**4. What a user finds out:** nothing, by design. The tabs fill as labels land (the inbox observes the label table). No dialog and no notification: it is work the user would expect to
have been done already.

## Consequences
- **Provider cost, named and not measured.** It adds two page reads (one per table, at most `batchSize` rows each) once per process, in a worker, after a delay; plus, when
  something is new, one label write per page. Whether that is visible on a large inbox is **not measured**: `docs/07` §5 says CI cannot see provider-bound cost, and this adds some.
- **Not covered: a message whose id is *at or below* the checkpoint.** A provider that reuses ids after a delete can put a genuinely new message below it, and this does not see it.
  **What the platform does with ids after a delete-all is not established**; that is step 2.8f (the restore rebuild), which also owns the orphan labels. Device row 2.8d-a measures it.
  **Update, step 2.31:** device row 2.8d-a answered the first half on an emulator -- `content://sms` reuses ids -- and the case is **not** step 2.8f's (its restore check samples the lowest labels and triggers on a majority; this makes one wrong label at the top). `catchUp` now also reads a bounded window under each checkpoint (docs/06 §2.31). This decision, *when* the scan looks again, is unchanged.
- **Not covered: a conversation that began before the checkpoint and was never labelled.** A forward gap does not look backwards.
- **Not covered: a label that exists and is wrong.** That is `CLASSIFIER_VERSION`'s job.

## Alternatives considered
- **Reset the checkpoint** (ADR-0019's rejected alternative): re-labels everything and does not terminate while old orphans sit over the mass-delete refusal. Not this.
- **Run it from `ReconcileLabels`:** reconcile deliberately labels nothing (ADR-0019 §5) and is the one job that deletes; a second failure mode does not belong there.
- **Every resume, or a periodic worker:** more provider reads for a benefit a once-per-process pass already gives, since the user opens the app to look.
- **A `ContentObserver` on the provider:** a long-lived registration for a job that is rare and background; not worth the permission and lifecycle cost for v1.
