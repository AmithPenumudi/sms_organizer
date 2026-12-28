# 0048. A block is judged when the message lands, not when it is announced
Date: 2026-12-28 · Status: Accepted · Extends [0015](0015-an-unreadable-block-list-fails-open.md)

## Context
FR-M12 silences a blocked sender. Two questions about its reach were open, and the answer to
the second decided the first.

**Does a block reach into a group?** It did, by accident. `ClassifyAndNotify` asks the block
about the message's sender, and an incoming MMS is stored under its `FROM` row
(`TelephonyMmsDataSource.readAddress`) whoever else is in the thread -- so a blocked person's
group message was silenced, and with it the part of that conversation other people were in.
The Blocked folder had already decided the other way: `Conversation.blockedBy` keeps a group
thread with one blocked member **in the inbox**, because hiding it would hide messages the user
never blocked. The two halves of one feature disagreed, and 1.6d's own comment argued for the
half that is now gone.

**Should a blocked sender's picture message be downloaded at all?** The wish is obvious -- no
mobile data spent on somebody the user has silenced. What makes it a decision rather than an
optimisation is *when* it would be taken.

A message is announced as a group one or a one-to-one one on the strength of its recipients.
Those arrive **with the download**: `IncomingMms.to`. The push that announces the message
carries none -- `IncomingMmsNotification` is a sender, a subject, a place to fetch from, a
transaction id, a size and an expiry -- and the row it writes is threaded on the sender alone
(`getOrCreateThreadId(context, setOf(notification.from))`). A group message can only be an MMS:
an SMS names one sender and the provider threads it one-to-one.

So the download decision is made at the only moment in the message's life when the phone
**cannot tell a group message from a one-to-one one**.

## Decision
**The block is judged when the message lands.**

- `ClassifyAndNotify` suppresses a notification for a blocked sender **unless the message is a
  group message** (`IncomingMms.isGroup`, more than one recipient -- the same rule the provider
  threads by, written once on the model so the two cannot disagree).
- **The push path asks the block nothing, and that is a choice rather than an omission.** A
  blocked sender's waiting message is fetched like anyone else's. A later reader will find no
  block check in the download path and may take it for an oversight; it is not, and this is the
  record. `StoreMmsNotification` still asks the block list for ADR-0043's un-archive, and this
  step adds no second call site: the shared `isBlockedFailingOpen` keeps its two callers.
  Carrying its answer on to the receiver was considered and rejected -- under this decision the
  receiver fetches whatever the answer is, so the wire would have no consumer.
- **The manual Download / "Try again" tap fetches too.** An explicit tap is the user asking for
  that one message, and under this decision it is no longer the only way one arrives. A
  coordinator's decision, not the owner's.

## Consequences
- **"No data spent on a blocked sender" is not met for MMS, and will not be.** A blocked
  person's picture message is downloaded before it is judged. The owner chose this knowing it;
  what the data buys is the ability to tell a group message from a one-to-one one at all. Said
  again as an accepted limit in docs/02 §4.1, beside the failed-download limit.
- A blocked person's **group** message now notifies, and their one-to-one message is still
  stored and still silent. The folder and the notification agree for the first time.
- A blocked sender can still cost the user data by sending pictures. Blocking is not a firewall
  and docs/01 FR-M12 now says so.
- TC-MMS-05 pins the fetch, and it is guarding this reasoning rather than only the behaviour:
  a change that refuses the download would not fail as "a message was not fetched" but as
  nothing at all -- a blocked person's group messages would simply stop arriving, and the rule
  above would quietly govern nothing.
- **`isGroup` is written once, on the model, and must stay that way.** The provider threads a
  message by it and the receive path judges a block by it, and the mutation campaign showed the
  two can be made to disagree: a second, divergent notion in `TelephonyMmsDataSource`
  (`to.size > 2`) is killed by `:core:data`'s own tests. Duplicating the rule for convenience --
  a local `to.size > 1` at either site -- would let the thread a message is filed in and the
  decision to announce it drift apart, and the drift would be silent in the module that did not
  change.
- Two cases never reach the rule and are left unguarded, per `docs/10` rule 11: a push that
  names nobody (there is no sender to ask about) and a store that failed (there is no row). Both
  fetch, as they did before this step, and neither has been observed to matter.

## Alternatives considered
- **Refuse the download for a blocked sender.** It is what "no data on a blocked sender" asks
  for, and it cancels the group rule: a message refused at the push is never known to have been
  a group one, so a blocked person's group messages would simply never arrive. Since group
  messages are MMS-only, the group rule would then govern nothing at all.
- **Decide the group question at the push.** Nothing to decide it with; see Context.
- **Ask the thread instead of the message.** The thread a waiting row lands in is the sender's
  own, and the downloaded message re-threads it. Reading the thread would answer a question
  about where the row *was*, not about who the message is for.
