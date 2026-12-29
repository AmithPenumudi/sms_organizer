# 0046. Deleting a conversation takes its scheduled messages, and holds any that fall due in the undo window
Date: 2026-12-28 · Status: Accepted · Extends [0009](0009-delete-is-deferred-not-restored.md), [0024](0024-scheduled-send-fires-an-exact-alarm-when-granted-and-never-sends-twice.md)

## Context
A scheduled message (FR-M21) lives in the app's own store, apart from the provider, so deleting its recipient's conversation left it alone and it sent to a person
whose thread the user had just deleted. **Owner decision, 2026-12-28: if you delete a conversation that has a message scheduled to that number, the scheduled message does
not send and it vanishes; if it had already failed, it vanishes too.**

The delete is deferred ten seconds so it can be undone (ADR-0009). A scheduled message can come due **inside that window**, after the tap and before the delete lands. Neither
obvious answer is acceptable: cancelling it at the tap lets an Undo silently destroy a message the user wanted, and doing nothing lets the race send a message the delete is about to remove.

## Decision
**1. When the delete commits, the conversation's scheduled messages go with it.** `DeleteConversation` is given the conversation's sender (the app's own key for "the same person", `SenderParser.blockKey`, the identity a block and a label already use, with no new matching rule) and calls `ForgetScheduled` after the provider delete has answered:
a `PENDING` message is cancelled (its alarm taken down, leaving the tombstone ADR-0024 keeps so that an absent row never means "cancelled"), and a `FAILED`, `MISSED` or `INTERRUPTED` one is deleted with its text. A message `SENDING` is left alone (it is being handed to the phone and cannot be recalled); `SENT` and `CANCELLED` rows are tombstones with no text and stay.
A group has no single recipient, so it forgets nothing. A delete the provider refused forgets nothing, because the messages are still there.

**2. A message that falls due in the window is held, not sent and not cancelled.** A `DeleteWindow` (in memory, shared) holds the senders whose delete is waiting. The inbox holds them at the tap and releases them when the window's coroutine ends (commit, undo, or a message arriving), and
the fire path (`FireScheduledMessage`) does not claim a held message: it re-arms it for `RECHECK_MS` (11 s, just past the window) and reports `HELD`. If the delete commits, `ForgetScheduled` has taken the row before that alarm, which then finds nothing pending. If it is undone, the alarm sends it.
**The hold is released only after the delete has forgotten the scheduled messages**, so an alarm cannot fire between the delete and the discard.

**3. In memory, on purpose.** A process that dies in the window never ran the delete, so nothing was removed and nothing needs holding: the conversation and the message are both still there, which is consistent.

## Consequences
- **A cost, named:** if the user taps delete and then **undoes**, a scheduled message that came due in those ten seconds is sent up to about eleven seconds late. FR-M21 promises exact timing only "when the user has allowed exact alarms", and that promise is about the alarm, not about a delete the user chose to start; the alternative is a lost message.
- **The manual path is held too, and that is asserted, not assumed.** *Send now*, *Retry* and *Send again* (the Scheduled screen and the notification actions: `SendScheduledNow`) revive the row and fire it **through the same `FireScheduledMessage`** as the alarm, so the same check holds them: tap delete, open the Scheduled screen inside the ten seconds, tap Send now, and it does not send (it is `PENDING` again, re-armed past the window, and the commit then forgets it). **A hold that only one of two callers respects is not a hold**: an earlier draft of this ADR said the manual path did not consult the window, which was a claim made without a test, and writing the test showed it did; the lesson kept is to guard the state, not the caller you happened to be thinking about, and to assert each caller.
- **Not covered, and not claimed:** the matching is by the app's sender key, so two spellings of one number are one person, and a recipient the app cannot key (a short code written two ways) is as separate as it is for a block.
- This is the other half of a pairing the owner chose on purpose: **delete takes the scheduled message with it; block (step 2.19) refuses while one is pending.** Same question (what happens to a pending message when something removes its recipient), two answers.

## Alternatives considered
- **Cancel at the tap.** Rejected: an Undo would have destroyed the message silently.
- **Let the race decide.** Rejected: it sends a message the owner said must not send.
- **Mark the row as held in the database.** Rejected: a state that outlives a process for a ten-second window means a crash could strand a message in it; the in-memory hold has no such failure.
