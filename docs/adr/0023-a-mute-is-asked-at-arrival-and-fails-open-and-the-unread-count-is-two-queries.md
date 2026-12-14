# 0023. A mute is asked at arrival and fails open; the unread count is one query per table
Date: 2026-12-14 · Status: Accepted

## Context
FR-M19: a muted conversation produces **no notification and no sound** while it stays in the
list and **keeps its unread count**. Two decisions are in it. Where and how the mute is read on
the receive path has a wrong answer that loses a message's announcement. And "keeps its unread
count" asks for a **number**, which the app has never had: the provider's thread row says only
*whether* a thread has an unread message (`threads.read`), and FR-S2 deferred the number to this step.

## Decision
**1. The mute is asked in `ClassifyAndNotify`, at the moment the message arrives, and fails open.**
`ConversationMetaRepository.isMuted(threadId)` is read after the message is stored and
classified and before the notification. A muted message is **stored, classified and labelled,
marked seen, and un-archived** (ADR-0022) -- everything but announced. It is marked *seen* so that
the platform does not announce it itself, which would undo the mute; it is **not** marked *read*,
so the thread keeps its unread count (TC-MUTE-01).

**A mute that cannot be read means "not muted" and the notification is posted** (the failure is
reported as `isMuted`). This is the direction ADR-0015 chose for blocks, for the same reason: the
two goals conflict -- "never announce a muted conversation" against "the user learns of their
messages" -- and the cost of each wrong answer is not equal. A spurious notification costs a buzz
the user did not want; a swallowed one costs a message they never knew about. Same table, same
database, same direction as the archive's un-archive write.

A **blocked** sender returns before the mute is asked: blocking is stronger and the thread is
already silent. A **redelivered** message returns earlier still.

**2. Mute is per conversation.** `conversation_meta.muted`, not `sender_profile.muted`, which is
the sender's, a different thing on purpose (docs/04 §3) and still has no writer. Muting one thread
does not silence another thread of the same sender (TC-MUTE-02), and it is not blocking.

**3. The unread count is read with the conversation list, one query per table, counted in
memory.** `Conversation.unreadCount` is filled by the same provider read that builds the list:
one query over `content://sms` and one over `content://mms`, each selecting unread **received**
rows with `thread_id` as the only column, summed per thread. **Never one query per thread**
(the N+1 the list read is built to avoid); unread rows are a small set in any normal inbox.
- **Received only**: `type = inbox` / `msg_box = inbox`, so drafts and failed sends do not add to a
  number the user could not explain.
- **Both tables**, and a thread holding both gets the sum. A message still waiting at the carrier
  counts: it is an unread item the user can see and act on.
- Every row of every folder has it (inbox, Archived), not only muted ones: a muted thread showing
  "3" while the rest showed a dot would be worse than either consistent answer.
- **Falls back to the dot, never to nothing**: a count of 0 on a thread the provider flags unread
  (a count that could not be read) is drawn as the dot, so an unreadable count never hides an unread
  thread. The tab badge still counts unread **conversations**, muted or not (FR-S2).

## Consequences
- A muted thread's badge is drawn quietly (neutral colour) and carries a mute mark; it is still a
  count. "Mark everything read" clears it with every other (TC-SEL-03: muted and archived are this
  app's flags, not provider columns, so one provider statement reaches every thread).
- The list read now makes two more provider queries per change notification. They are the cheap kind
  (an indexed filter on a narrow column) and are debounced with the rest.

## Alternatives considered
- **Fail closed (a mute that cannot be read means silent)** -- loses announcements to a
  database fault, the exact failure ADR-0015 refused for blocks.
- **Derive the mute at read time** -- there is no read-time view of an arrival; the decision is made
  once, when the message comes in.
- **One count query per thread** -- N+1, and rejected by the coordinator's own check of the file's
  existing shape.
- **A dot for muted threads and a number for the rest** (or the reverse) -- inconsistent.
