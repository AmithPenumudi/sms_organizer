# 0036. The inbox waits for the encrypted database before it shows anything
Date: 2026-12-16 · Status: Proposed

## Context
The owner reports 5-10 seconds before a real inbox shows anything. The question this ADR asks is narrow: **can the inbox show a row before the encrypted database is open, and
should it?**

`ObserveInbox.invoke()` is a `combine` of five flows: `messages.observeConversations()` (the Telephony provider) and four Room-backed ones -- `blockedSenders.observeBlocked()`,
`labels.observeConversationCategories()`, `labels.observeSenderOverrides()`, `meta.observeOrganised()`. `combine` emits nothing until **every** source has emitted once, so the
first row waits on all five. `ObserveArchived` and `ObserveBlocked` combine subsets of the same sources. TC-READ-11 (step 2.8h) pins this: hold any one source and the inbox is
silent; release it and the row arrives. Five tests, one per source, each with its mutant (G1-G5, `07` §3.6).

**What is already true, and what this ADR does not claim.**
- `combine` collects all five concurrently and `InboxViewModel` is a plain `observeInbox().stateIn(...)`, so the provider read and the database work already run in parallel. First
  paint is the **maximum** of the two, not the sum. "Seed the decorative sources so we do not wait on them" therefore saves almost nothing: all four Room flows share **one**
  prerequisite, the database being open, and gating on any one of them pays the whole open. This ADR does not split the sources into "needed" and "decorative".
- Starting the open sooner is **done**. `AppContainer.database` is a `lazy` (`AppContainer.kt:155`); `SmsOrganizerApp.onCreate` launches `scheduleInboxScan()` (`:119`) and
  `scheduleReconcile()` (`:123`) on `Dispatchers.IO`, and `scheduleInboxScan` calls `scanInbox::isNeeded`, which reads `scanState`, a `RoomScanStateRepository` over `{ database }`
  (`:195-196`, wired `:213`). The open therefore starts from `Application.onCreate`, before any Activity. Kotlin's `lazy` is synchronized, so the inbox's Room flows wait on that
  same open rather than starting a second one.
- Step 2.8e (PR #102, not merged at the time of writing) measured that in a fresh process the whole first emission took about 14 times the repository's own provider read. So most of
  the wait is **not** the provider queries, and the database open is among the unseparated remainder. **Unseparated is the point: nobody has yet timed the open on its own.**

## Decision
**Option (a): keep the status quo -- the loading state lasts until the database answers -- and measure before changing anything.** The wait is the price of an encrypted store, and the
only thing that has not been done is finding out how large the open is on a phone.

`observeOrganised` mixes the subtractive archived flag with the decorative pinned and muted flags in one flow. **No split is needed for this design to be coherent.** A split would be
needed only if someone later wants pin *ordering* before the database answers; nobody does today, and it is recorded so that the day someone does, this is the paragraph they find.

## Consequences
- No production change. The inbox keeps showing its loading state until all five sources have emitted; TC-READ-11 makes that a stated property rather than an accident, and a later
  change that seeds a source fails its test on purpose.
- **Unproven, needs a device or #102's harness:** (1) how long the open takes on a phone, measured by itself; (2) whether the open is still running when the inbox first collects, or
  has finished during `Application.onCreate`'s work. If (2) is "finished already", the remaining wait is the provider and the Room queries, and this ADR's premise about the open is
  wrong; if (1) is small, (b) and (c) are pointless. Queued as device row 2.8h-a.
- **The follow-on step, if a measurement ever shows the open dominates:** show provider rows before the database answers. Its required property test is **TC-READ-12: no blocked or
  archived thread is visible in ANY emission during a cold open.** That is a property about every emission, not the final one -- a flow that ends correct and flashes a blocked
  thread on the way there passes any "final state" assertion and is exactly the failure. TC-READ-12 is reserved for that step and is not written here.

## Alternatives considered
- **(b) Start the open sooner, or make it cheaper.** "Sooner" is already done (above). "Cheaper" means changing SQLCipher's key derivation (iteration count or KDF), which is a security
  trade-off against ADR-0014's key handling, not a performance tweak, and nothing measured says it would help. Not chosen; not ruled out for ever.
- **(c) Keep a small index of blocked and archived thread ids outside the encrypted database, so the filter can run before it opens.** **Rejected unless a measurement shows the open
  dominates, and then only as a decision about disclosure.** "Which of my threads are hidden" is information **about the owner**: that they blocked a sender, that they archived a
  thread, and which. Putting it in a plain file or preferences store puts that outside the encrypted store the app exists to provide, where backups, device-to-device transfer and
  anyone with the unlocked filesystem can read it. That is a privacy decision for the owner, and it is not made by a speed-up.
- **Seed the Room-backed flows with an empty default (`onStart { emit(default) }`) so the provider's rows paint at once.** This is the shape of mutants G1-G5. It is rejected on the
  merits twice: it saves nothing, because the open is shared (above); and it makes the first emission **wrong** -- an empty block list shows blocked threads, an empty archive set
  shows archived ones -- until the database answers, which is the failure TC-READ-12 exists to forbid.
