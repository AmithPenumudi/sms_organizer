# 0022. An archived thread comes back by a write on arrival, which fails open; archive is not derived and its undo is not deferred
Date: 2026-12-14 · Status: Accepted

## Context
FR-M15: "a new message in an archived thread brings it back to the inbox and notifies
normally." docs/06 §2.5 gives the reason: an archive that silently swallowed messages
would be indistinguishable from losing them (NFR-3). That is the interaction most likely
to be got wrong, and it crosses into the receive path (`ClassifyAndNotify`), which the
archive feature otherwise has nothing to do with.

Three decisions are in it, and each has a plausible wrong answer that a later step will
be tempted by.

## Decision
**1. The thread is un-archived by a write in `ClassifyAndNotify`, after the notification.**
It is the one place the SMS and MMS arrival paths both pass through, so the rule is
written once. `ConversationMetaRepository.unarchiveOnArrival(threadId)` is a single
`UPDATE ... WHERE archived = 1`: one statement per received message that changes no row
in the common case and creates no row (the `conversation_meta` row is not made for every
thread there is). **Archiving never suppresses a notification**, so "notifies normally"
holds by construction rather than by a test of the un-archive.

Order is **notify first, un-archive second**, and the write is **fail-open**: a store that
cannot be written costs the un-archive and nothing else -- the failure is reported
(`unarchiveOnArrival`) and the message is still stored, announced and marked seen. A
blocked sender's message returns early and does not un-archive: blocking hides the thread
whatever the archive says, and nothing was announced.

**2. "Archived" is a stored flag, not derived at read time from `archived_at` against the
thread's newest message.** The derivation looks attractive: no write on arrival, so no
write that can fail. It was rejected because **both timestamps come from the same clock**:
the provider's `date` for an incoming message is this phone's receive time, and
`archived_at` is this phone's time when the user archived. A clock stepped backwards
(a manual change, a bad network time sync, a SIM swap that resets it) gives a new message
a date *older* than `archived_at`, and the derived rule would then keep the thread
archived with **no notification-adjacent signal at all** -- precisely the silent swallow
the requirement exists to prevent. A stored flag cleared by an explicit event has no such
dependence on ordering.

**The residual risk, stated:** if the un-archive write fails, the thread stays in the
Archived folder while its notification stands. The message cannot vanish without a
trace -- the notification is up, the message is in the provider and searchable -- but the
thread is not in the inbox until the next arrival or until the user opens Archived. This
is accepted because the alternative that closes it is the one above. **A future step that
looks at this write failing and thinks "we could just derive it" should read this section
first.**

**3. Undo of an archive needs no timer and no deferred write.** The flag is in this app's
own database and can be put back exactly, so un-archiving *is* the undo, and the archive is
made at once. This is the opposite of deleting (ADR-0009), where the provider's delete is
irreversible and the undo is therefore a delay. The ten seconds the undo bar stands only
decide how long the *bar* is on screen; nothing depends on them. Do not copy 1.6c's
delete-window machinery into archive.

**Archiving keeps the pin** (`pinned` is a separate column and neither write touches the
other's): undoing an archive, or a message arriving, puts a pinned thread back pinned.

**Auto-clean never deletes a pinned conversation's messages** (ADR-0021's hand-off, step
2.5a). It reads the pins with a call that **fails** rather than defaulting: "nothing is
pinned" is the one wrong answer that deletes what the user said to keep, so an unreadable
store fails the run (retried by the worker). An archived conversation is still cleaned: an
archive says "out of the way", not "keep".

## Consequences
- `ClassifyAndNotify` and the two `ProcessIncoming*` use cases take a
  `ConversationMetaRepository`; there is no default, so an unwired composition root fails
  to build rather than quietly never un-archiving.
- `observeOrganised()` fails **open** for the inbox (an unreadable store means every
  conversation shown, none pinned: an archive that cannot be read must not hide a thread),
  and `pinnedAmong` fails **closed** for auto-clean. Same table, two readers, opposite
  directions, each chosen by what its wrong answer costs.
- A pin or an archive is this app's own: another SMS app does not see it, and an export
  does not carry it (docs/04 §3).

## Alternatives considered
- **Derive "archived" from `archived_at` vs the newest message** -- rejected above.
- **Un-archive before notifying** -- a failing store would then be on the path to the
  notification. The user learning of the message outranks the housekeeping.
- **Archive suppresses the notification until opened** -- it is exactly the silent swallow
  the requirement forbids, and it would make "mute" and "archive" the same thing.
- **A deferred archive with an undo window, like delete** -- machinery for an irreversibility
  this action does not have.
