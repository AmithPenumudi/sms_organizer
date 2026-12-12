# 0017. The conversation's cached category carries the date of the message it came from
Date: 2026-12-12 · Status: Accepted

## Context
`docs/05` §7: a conversation's category is its sender override if set, and
otherwise the category of **its latest message**, "stored in
`conversation_meta.category` and updated on every new message, so the inbox query
does not need to scan messages".

"Updated on every new message" is right for the receive path, where each message
is newer than the last. It is wrong for a **scan**, which visits messages in
`_id` order, across two tables whose ids do not order against each other. The
last write wins, and it can be an older message: the SMS with the highest id is
not necessarily the newest message in its thread, and an MMS read after every SMS
overwrites a thread's category with a photo from last year.

## Decision
`conversation_meta` gets a column the diagram in `docs/04` did not draw,
**`category_at`**: the date of the message the cached category came from. A label
write moves the category **only if the new message's date is not older**:

```sql
UPDATE conversation_meta SET category = :category, category_at = :messageDate
WHERE thread_id = :threadId AND (category_at IS NULL OR category_at <= :messageDate)
```

in the same transaction as the label. `<=` and not `<`, so of two messages with
one date the one written last decides: deterministic, and the receive path's new
message wins a tie with the row the scan wrote a moment earlier.

The date is **not** stored on `message_label`. The alternative stored a date per
message and recomputed `max(date)` per thread on each write; this keeps the table
that has 50,000 rows as narrow as `docs/04` §6 budgeted, at the cost of one
column on a table with one row per conversation.

Two more rules of the same section, in the read path and not here: a conversation
with several recipients is always Personal, and a sender override beats the
cache.

## Consequences
- **It does not heal itself.** The cache says "the latest message I was told
  about"; if that message is deleted, the cache still names its category. The
  reconcile step (2.2e) recomputes a thread whose latest message has gone, from
  the provider's new latest one. Until then a deleted newest message leaves a
  stale category, bounded by one thread.
- **A label write the `USER_OVERRIDE` guard refuses does not touch the cache
  either -- for consistency, not because an override would mask it.** The read
  path does let a sender override beat the cache (docs/05 §7), so a cache that
  took the refused verdict would usually be invisible while the override stands.
  It is skipped anyway because the cache's job is to be *the category of the
  latest message's label*: a cache that holds an answer its own label refused
  disagrees with it the moment the override is undone (2.2c) or removed. The skip
  is per message, so it never holds back a **newer** message in the same thread
  (`a refused verdict leaves the thread free to follow its newer messages`), and
  `MoveConversation` (2.2c), which relabels with the user's verdict, must write
  the cache itself.
- Of two messages with one date the one written last decides (`<=`); nothing
  depends on which.
- The column is added to `docs/04` §3's diagram and `schemas/2.json`.
- `docs/04` §3 says that `pinned`, `archived`, `muted`, `hidden` and
  `last_sub_id` exist and have no writer: 2.5 and later.

## Alternatives considered
- **Recompute from labels** (a date per label and `max(date)`). Correct and
  recomputable after a delete, but an aggregate per write and a date on every
  row. It would have to supersede `docs/05` §7's storage line; this does not.
- **Order the scan by date.** The provider cannot be asked for one merged,
  date-ordered stream of two tables, and a scan that had to hold both in memory
  to sort them is the load this design avoids.
- **Last write wins, as `docs/05` says.** Wrong for a scan, as above.
