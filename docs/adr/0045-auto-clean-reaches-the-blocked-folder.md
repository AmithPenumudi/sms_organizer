# 0045. Auto-clean reaches the Blocked folder, where age alone decides
Date: 2026-12-29 · Status: Accepted · Amends ADR-0021

## Context
ADR-0021 never deletes an unread message. Blocked messages are stored unread, so auto-clean removed almost
nothing from the Blocked folder.

## Decision
**Inside Blocked, the protections that normally stop auto-clean are deliberately absent, because every one of them
exists to protect a message the user might still want, and blocking is the user saying they do not.** Do not
"repair" the difference.

The owner's decisions (2026-12-28):
- Blocked cleaning **rides the two existing switches**. No third switch and no third age. With neither on,
  Blocked is not cleaned.
- **Age alone decides, whatever the message is:** read or unread, advert or not, from a saved contact.
- **Pinned conversations, sent messages and undated messages go too.**
- **Undated goes, knowingly.** Its age was never established, in a feature whose whole rule is age. It is safe
  enough here because the user blocked this sender. **It is not a bug; add no guard.**

**Coordinator's decision, not the owner's, and reversible if they disagree (CD1):** with both switches on and
different ages, Blocked uses **the longer**, because the delete cannot be undone and reaches pinned and undated
messages.
- **Correction to CD1:** the longer age makes switching a switch **off** destructive. With OTP 7 and promotions 90,
  Blocked is 90; switching promotions off makes it 7 and more is deleted, from an action the user reads as "do
  less". So a change that shortens the Blocked age **is confirmed with a count**
  (`AutoCleanSettings.isEnlargedBy`). Do not simplify that away. Without contacts access nothing runs and no count
  can be made, so switching off is then stored at once (ADR-0044); if access returns, the shorter age applies
  without a count having been shown.

**The first Blocked clean asks** (coordinator, 2026-12-29). A switch turned on before this step was consented to
for less. Until the user has confirmed a count (`blockedCountSeen`), a run cleans what it did before and leaves
Blocked alone. Settings offers the count while a switch is on and it is unseen; any confirmed dialog records it.

**Drafts, outbox, queued, failed and unknown-box messages are kept.** Considered and left out: the decision named
received and sent messages, and nothing licenses deleting what the user wrote and did not send.

"In Blocked" is the folder's own rule (`blockedBy`): every participant of the thread is blocked. The role and
contacts preconditions (ADR-0021, ADR-0044) still apply, and Blocked has the same cap of 1,000 per run.

## Consequences
- Once a switch is on and the count seen, **blocking a sender makes their older history delete within a day**,
  pinned and saved-contact messages included. The Block action does not warn. **Open with the owner.**
- A block list that cannot be read is empty (`RoomBlockedSenderRepository`), so nothing is treated as Blocked;
  the ordinary rules then apply to those messages.
- Known interaction, **untested**: importing a backup (step 2.7) brings back what auto-clean removed, and the next
  run deletes it again.
