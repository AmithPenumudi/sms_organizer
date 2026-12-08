# 0009. Undo delays the delete; it does not restore what was deleted
Date: 2026-12-07 · Status: Accepted

## Context
FR-M10 asks for "delete conversation (with undo snackbar)", and `10-best-practices.md`
§5 makes undo the project's answer to destructive actions in general: "Undo
instead of confirmation dialogs for delete and move." Neither says what undo
undoes, and for a delete that is the whole design.

A provider delete is irreversible and it is not only rows. Deleting a thread's
MMS takes its `part` rows with it, and the files behind `part._data` with those
(docs/04 §2.1) -- files this app may not open and could not have copied even if
it wanted to. There is no transaction across `content://sms` and
`content://mms`, and nothing above the provider to roll back to.

So there are two shapes an undo can have, and they are not variations on each
other.

**Restore by re-insert.** Delete at once; put the messages back if the user asks.
What comes back is not what went:

- `_id` is the provider's to assign and cannot be asked for. Every label the app
  database keys on (kind, provider_id) in phase 2.1 would be orphaned by its own
  undo.
- `thread_id` is the provider's too, and for a re-inserted SMS it is **re-decided**
  from the address (docs/04 §2: "threading in particular is its decision"). If
  the thread row has gone with its last message, the restored conversation is a
  new conversation that merely looks like the old one.
- The row this app can rebuild is the row this app *reads*. `Message` carries no
  `date_sent` and no `error_code`, so a restored message loses the field the
  incoming de-duplication window matches on and the one a failed send's Retry
  reads. An MMS loses more: its parts would have to be read out of the provider
  and held in memory -- the whole of somebody's photo, in the clear, in this
  app's heap, for as long as a snackbar is on screen, which is exactly the
  property docs/04 §1 spends a section avoiding for the one unavoidable case.

That is not an undo. It is a lossy copy presented as one, and it contradicts
ADR-0002: the provider is the source of truth for messages, and this would have
the app overwrite the user's messages with its own approximations of them.

**Defer the delete.** Hide the conversation, offer undo, and delete nothing until
the offer expires. Undo is then genuinely free -- there is nothing to put back,
because nothing was taken -- but it owes three answers, which §Consequences
gives: what the inbox shows meanwhile, what happens if the process dies first,
and what happens if a message arrives in the thread while the delete is pending.

## Decision
**Undo is a delay.** The delete does not reach the provider until the undo
window has run out.

- The window is ten seconds, Material's own "long" snackbar duration, and it is
  one number in one place: the snackbar is drawn from the pending delete rather
  than shown through a `SnackbarHostState`, so the offer and the thing it is an
  offer about cannot expire at different moments.
- The window lives in `InboxViewModel`, which is where the screen that made the
  offer lives. Nothing is persisted, because there is nothing to persist: the
  provider is untouched and the only state is "a timer is running".
- A conversation whose delete is pending is filtered out of `InboxUiState`. It is
  hidden in exactly one place, and the provider never hears about it.
- **A message arriving in that thread cancels the delete.** The thread comes
  back, with the new message in it, and the user may delete it again having seen
  what they are deleting. This is the rule archiving already gets for the same
  reason in docs/06 2.5, and the reason is NFR-3: a delete that swallowed a
  message the user has never seen is indistinguishable from losing one.
- A second delete while one is pending **commits** the first. Its offer has just
  been taken off the screen, and an offer the user can no longer accept has
  expired.
- When the window does run out, `DeleteConversation` deletes both tables and
  cancels the conversation's notification -- the notification id is the thread
  id (docs/02 §3.4), so one left showing is a tappable way into a conversation
  that is not there.

## Consequences
- **What the inbox shows meanwhile:** the conversation is gone from the list and
  the undo bar is up. The thread is still in the provider, so every other app on
  the phone -- and this app's own search -- still sees it for those ten seconds.
  That is honest: it has not been deleted.
- **If the process dies first, the delete does not happen** and the conversation
  comes back on the next read. This is the price, and it is the direction it is
  safe to fail in: the user loses a tap, not their messages. Making it survive
  needs somewhere durable to record the intent, and the only candidate is the app
  database, which does not exist until step 2.1 -- and a durable pending-delete
  is a second source of truth about what the inbox contains, which is a design
  with its own ADR rather than a line in this one.
- **A message arriving in the last moments can still be deleted.** The cancel
  above acts on the provider's change notification, so what is left is the gap
  between that notification and the delete statement. No API available to this
  app closes it; what the rule buys is turning a ten-second exposure into a
  millisecond one.
- The delete this defers is still the irreversible one. Everything in
  `DeleteConversation` and below is written on the assumption that by the time it
  runs, the decision is final -- which is why there is no "soft delete" column
  anywhere and no second chance after it.
- 1.6c's undo is the pattern docs/06 2.5 says swipe-to-archive will match. It
  will not match it exactly: archiving is reversible by construction
  (`CONVERSATION_META.archived`), so its undo can be a restore and does not need
  to defer anything. What carries over is the shape on screen, not the mechanism.

## Alternatives considered
- **Delete then restore by re-insert.** Above: it loses `_id`, re-decides
  `thread_id`, cannot rebuild the columns this app does not read, and would hold
  a photo message in the clear in memory to be able to put it back. Rejected.
- **A confirmation dialogue instead of undo.** Allowed by nothing in this
  project: docs/10 §5 chose undo over dialogues deliberately, and a dialogue puts
  the cost on every delete rather than on the rare mistaken one.
- **Delete at once and offer no undo.** Simplest and what FR-M10 forbids.
- **A tombstone column in the provider.** There is none to use. `Telephony` has
  no "deleted" flag any other app would honour, and writing one into an unused
  column would leave a message every other SMS app on the phone still shows.
- **Deleting the rows the thread held at the moment the user asked, by id,
  instead of by `thread_id` at the end.** It closes the arrival gap exactly. It
  also means reading every message of the thread into memory to delete it --
  bodies included, up to the 10,000 of NFR-4's budget -- to answer a question the
  cancel rule already answers for all but a millisecond. Rejected on both counts.
- **Sending the delete to `content://mms-sms/conversations/{id}`,** which would
  take both tables in one statement. Rejected in docs/04 §2.1: the part files are
  `content://mms`'s, and this is the one write where which provider is asked may
  decide whether a deleted photo is still on the disk.
