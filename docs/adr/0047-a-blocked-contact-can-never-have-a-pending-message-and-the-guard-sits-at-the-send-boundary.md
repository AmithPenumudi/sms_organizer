# 0047. A blocked contact can never have a pending message, and the guard sits at the send boundary
Date: 2026-12-29 · Status: Accepted · Extends [0024](0024-scheduled-send-fires-an-exact-alarm-when-granted-and-never-sends-twice.md), pairs with [0046](0046-deleting-a-conversation-takes-its-scheduled-messages-and-holds-any-that-fall-due-in-the-undo-window.md)

## Context
The owner did not define what happens to a blocked contact's pending scheduled message. **They made the state unreachable.** Owner decisions, 2026-12-28: you **cannot block** a contact while a message is scheduled to them (the block is refused, with a dialog); you **cannot schedule or send to** an already-blocked contact (refused too); and "pending" means a **genuinely scheduled** message only: a failed, missed or interrupted one does **not** prevent blocking, because the rule exists to stop a message reaching someone just blocked, not to make blocking conditional on tidying the outbox, and a user must always be able to block a spammer.

Forbidding a combination only works if **every route into it** is closed. Refusing the block closed one route; scheduling-then-blocking left the state reachable by doing the steps in the other order. And two individually sensible decisions are **jointly leaky**: D14 (failed messages do not prevent a block) and D5 (no blocking while something is pending) meet at a seam: a contact blocked while a *failed* message exists can have it revived to *pending* by Retry, Send now or Send again.

## Decision
**1. The routes were found from the writers, not from memory.** `blockedSenders.block` has one caller (`BlockSender`); `gateway.send` has two (`SendMessage`, `RetrySend`); `ScheduledMessageRepository.revive` has one (`SendScheduledNow`); `add` has one (`ScheduleMessage`); `ScheduleMessage.edit` cannot change a recipient. That is a closed argument about who can create the state, where a list of routes written from memory is an open one (the first list missed two). Each route has a case in `BlockedRecipientRoutesTest`, and **a route found later belongs there**:

| Route | Door | Closed by | Test id |
|---|---|---|---|
| R1 | schedule to a blocked contact | `ScheduleMessage.schedule` refuses; no row, no alarm | TC-BLK-04 |
| R2 | block while a message is pending | `BlockSender` returns `RefusedPending`; nothing is blocked | TC-BLK-05 |
| R3 | revive a failed, missed or interrupted message | `SendScheduledNow` refuses **before** the revive; the row never becomes `PENDING` | TC-BLK-06 |
| R4 | send (composer, new message, forward, notification reply, the call screen's quick reply) | `SendMessage.attempt` refuses before anything is stored | TC-BLK-07 |
| R5 | fire a pending message that predates the rule | the fire goes through `SendMessage.attempt`, so it is refused and the row becomes `FAILED`, not sent and not left pending | TC-BLK-10 |
| R6 | Retry on a failed bubble or in a notification | `RetrySend` refuses; the row stays failed, untouched | TC-BLK-08 |
| R7 | a message `SENDING` (claimed, in flight) when the block lands | **not closed, on purpose** (decision 4) | TC-BLK-11 |

**2. The guard sits at the send boundary, not the scheduling boundary.** Guarding where a message is *created* cannot catch one that is *resurrected*: R3 is the proof, a failed message revived to pending was never created again. And a message scheduled **before this rule existed** cannot have been prevented by a rule that did not exist, so only a guard at the moment of sending can catch it (R5). That second reason is the stronger one, because it is unavoidable rather than a design choice. The guards are `SendMessage` and `RetrySend` (the two callers of the radio), plus the two doors that make a pending row (`ScheduleMessage`, `SendScheduledNow`), plus the block itself.

**3. "To a blocked contact" is the app's own key.** `SenderParser.blockKey`, the identity a block and a label already use, on both sides; no new matching rule. Two spellings of one number are one person (tested).

**4. A message in flight is a stated gap, not a closed route (R7).** The owner's rule says pending means genuinely scheduled. `SENDING` is a state a message is in for well under a second, on its way to the phone; refusing a block for it would make blocking wait on a transient. `TC-BLK-11` pins this on purpose, so a later reader who finds `SENDING` unguarded finds a test saying so.

**5. Refusals fail open on an unreadable store, as arrivals do (ADR-0015), and are reported.** An unreadable block list lets a send through; an unreadable scheduled store lets a block through. Refusing every send because a table will not open would brick the app's core function to enforce a preference, and refusing a block because the outbox will not open is the opposite of the rule's purpose. Each is injected in a test.

**6. `BlockResult` is a sealed type, so another refusal can join it without reshaping a caller.** `Blocked` or `RefusedPending` today; a caller proceeds on `Blocked` and otherwise stays and says why. Step 2.29 adds a warning that blocking also deletes history, and that is a third outcome, not a change to how the callers branch.

**7. Refusals are visible, never silent.** A refused send or schedule keeps the user's words and says why (the existing notice mechanism, one string); a refused Retry / Send now says so; a refused block opens a dialog and the screen stays, because leaving would look like the block happened.

## Consequences
- **This is the other half of a pairing the owner chose on purpose with step 2.18 (ADR-0046):** *delete takes the scheduled message with it; block refuses while one exists.* Same question (what becomes of a pending message when something removes its recipient), two answers. They are not an inconsistency.
- A user with a pending message who wants to block someone **must first delete or cancel it** (or wait for it to send). That is the owner's choice and costs a step.
- Messages the user sends from **another app** are not governed by this one's block list, and are not claimed to be.
- `SendMessage` and `RetrySend` now take a `RecipientGuard`, so every construction site chooses one; the real one is `BlockedRecipientGuard`, wired once in `AppContainer`, and an instrumented test asks the **container** for each door so an unwired one fails (the JVM tests build their own).

- **Meeting step 2.29 (ADR-0053).** Block now also warns when auto-clean will go on to delete the sender's messages. **The refusal comes
  first**: a block that cannot happen must not first ask the user to confirm deletions that will not occur. `BlockWithWarning.ask`
  asks `BlockSender.wouldRefuse` before it counts, and asks again at confirmation (`BlockResult.RefusedPending` there keeps the
  screen and shows the refusal), because a message can be scheduled while the warning is up. Neither PR's own tests could see this:
  it is pinned by `BlockWithWarningTest` (4 tests, 4 distinct mutants killed).

## Alternatives considered
- **Guard only where messages are created** (`ScheduleMessage`, `SendMessage`). Rejected: revival (R3) and legacy rows (R5) never pass through creation.
- **Guard only the block**, and let scheduling and sending to a blocked contact through. Rejected: the other order of the same steps reaches the same state.
- **On a block, cancel the pending messages instead of refusing.** Rejected by the owner's decision: refuse, so nothing the user scheduled disappears without their doing it.
- **Fail closed on an unreadable list.** Rejected under decision 5.
