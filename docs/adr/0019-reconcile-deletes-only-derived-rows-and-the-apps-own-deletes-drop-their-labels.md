# 0019. Reconcile deletes only derived rows, refuses a mass delete, and the app's own deletes drop their own labels
Date: 2026-12-13 · Status: Accepted

## Context
`docs/04` §3 ("Keeping the two stores in sync") gives two rows for a deleted
message: ours ("label deleted in the same use case", which 2.1 found **not right
as written**, because ADR-0009 defers the provider delete until the undo window
closes) and someone else's ("nightly `ReconcileWorker` removes labels whose
`provider_id` no longer exists"). ADR-0017 says the conversation category cache
**does not heal itself**: a thread whose newest message is deleted still names
that message's category.

Step 2.2e builds the worker. It is the one step in phase 2 whose job is to
**delete rows from the encrypted database on the strength of what the provider
says**, and the provider can be wrong in a way the app cannot see: a revoked
permission, the loss of the SMS role, or a provider mid-restore answers "no such
message" exactly as a user who deleted everything would.

## Decision
1. **Reconcile deletes only derived rows**: `message_label` rows, and the cache
   columns (`category`, `category_at`) of `conversation_meta`, which are *set to
   null*, never deleted with their row. Its DAO names no other table. In
   particular it cannot reach `sender_profile`, where a user's override and a
   block live and where nothing can rebuild them; `conversation_meta`'s later user
   columns (pins, archive, mute, step 2.5) are equally out of reach. This is
   tested, not promised: `sender_profile` is byte-identical after a run, including
   the run a lying provider causes.
2. **The provider is asked about our labels, never listed.** Reconcile reads a
   page of our label ids (500) **first**, then asks the provider which of those
   exist (`MessageRepository.existingIds`). A label written after the page was
   read is not in it, so a stale provider answer cannot delete a message that
   arrived meanwhile. A provider that cannot answer (a null cursor, a
   `SecurityException`, any exception) ends the run **with no delete**: an
   unreadable provider is never an empty one.
3. **A mass delete is refused, not performed**: a run that would remove more than
   half of all labels, and more than 100, deletes nothing, reports the counts
   (never an id or an address) and ends. Hard, not soft: the condition recurs
   every night, so a soft refusal is the same thing with a more hopeful name
   (`docs/10` §3: fail closed). The cost is that a real mass delete made in
   another app leaves its orphan labels in place: harmless to read (nothing asks
   for the label of a message that is not there; a reused id is overwritten by the
   next `save`) and a few bytes each.
   **And a run in which every label asked about is an orphan is refused whatever the
   count**, because the floor exists so a three-label table can lose two genuine
   labels, and "none of the messages you asked about exist" is the shape of every way
   the provider can lie. It costs nothing when true (a provider that really is empty
   leaves invisible stale labels, and once one message exists they are no longer
   all-orphans and go) and it heals where deleting would not.

4. **The app's own deletes drop their labels themselves, at the moment the
   provider delete runs** -- `DeleteConversation` and `DeleteMessages`, once the
   undo window has closed and the provider has answered. ADR-0009's "no single
   same-use-case moment" was about the *call site*; the delete does happen at a
   definite time, in a definite use case. A failure to drop the labels is
   reported and **does not fail the delete**: the provider is the truth, and the
   net below catches what this missed. This is what keeps reconcile's cap from
   colliding with **FR-S8**: auto-clean (step 2.3) legitimately deletes most of a
   user's messages, and if reconcile had to net those, the cap would refuse to
   clean up after our own feature every night, silently, for ever. **Step 2.3's
   `AutoCleanWorker` must delete through the same path** (`ForgetLabels`), and
   says so in its own step.
5. **Reconcile does not label.** `docs/04` also says reconcile "labels anything
   new"; it does not. The scan labels what arrives and what existed at the first
   scan; a second job with a different failure mode does not belong in the one step
   that deletes. The consequence is **open**: a restore from another app's
   backup changes provider ids, every label is orphaned and (past the cap) kept,
   the new ids carry none, and `scan_state` says complete, so nothing relabels.
   What would be needed is detecting an id discontinuity and resetting the scan
   checkpoint; that is left to a later step, and `docs/04` says so.
6. **The cache is recomputed from the provider's new newest message**, with that
   message's date, because ADR-0017 stores no per-message date. If the thread has
   no messages left the cache is set to null/null; if the newest message has no
   label the same; both read as Personal and the next label write fills them in.

## Consequences
- `MessageRepository` gains `existingIds(kind, ids)` and `latestOf(threadId)`;
  `LabelRepository` gains the page, the count, the two deletes and the cache write.
  The benchmark build's stores throw from all of them.
- Two paths reach the same recompute (own deletes and reconcile), so it is one use
  case (`RefreshConversationCategories`).
- Reconcile runs nightly and once at start after the scan has completed. It is
  ordinary work (ADR-0018): no new permission, no foreground service.
- **Not queued before the first scan has completed, nor when that cannot be
  checked** (the scan's own rule, ADR-0016).

## Alternatives considered
- **Reconcile as the only cleanup, with the cap a raw percentage.** Collides
  with FR-S8: auto-clean legitimately deletes most of the user's messages and the
  cap would refuse to clean up after our own feature, every night and silently.
- **A cap measured against something auto-clean cannot move.** Nothing in the
  schema is one; a counter would be one more thing to keep true.
- **Reconcile resets `scan_state` to rebuild after a mass delete.** The orphans
  are still there afterwards and still over the cap, so it re-triggers for ever.
- **List the provider's ids and compare.** A provider that answers an empty list
  is indistinguishable from an emptied one; asking about our own ids, a page at a
  time, makes "no answer" an error.
- **A soft refusal** (skip and retry next run): operationally identical, since the
  condition recurs; named as what it is instead.

## Notes
- **TC-DB-03** is ✓ with a device row (2.2-e): the logic, the cap and the lying
  provider are JVM tests on unencrypted Room; SQLCipher and the real provider are
  not.
