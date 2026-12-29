package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.SenderParser

/**
 * Whether a message may go **to** [address] (step 2.19, ADR-0047): false for a blocked contact.
 *
 * The rule the owner chose is that **a blocked contact can never have a pending message**, which is a statement about
 * every way a message can come to exist or to be sent, not about one screen. Guarding where a message is *created*
 * cannot catch one that is *resurrected* (a failed scheduled message revived by Retry), so the guard sits at the
 * **send boundary** -- [SendMessage], [RetrySend] -- and at the two doors that make a pending row: [ScheduleMessage]
 * and
 * [SendScheduledNow]. Blocking itself refuses while one is pending (the other half, in `BlockSender`).
 */
fun interface RecipientGuard {
    suspend fun allows(address: String): Boolean
}

/**
 * The real guard: the contact's sender key (`SenderParser.blockKey`, the one a block and a label use) is looked up in
 * the
 * block list. **Fails open** (ADR-0015): a block list that cannot be read means "not blocked" and is reported, because
 * refusing every send to repair a table the user cannot see would stop the phone texting. The failure is the arrival
 * paths' rule too, and one function serves them all.
 */
class BlockedRecipientGuard(
    private val blockedSenders: BlockedSenderRepository,
    private val reportFailure: (String, Throwable) -> Unit,
) : RecipientGuard {
    override suspend fun allows(address: String): Boolean =
        !blockedSenders.isBlockedFailingOpen(SenderParser.blockKey(address), reportFailure)
}

/**
 * A message to a blocked contact was **refused**: nothing was stored, nothing was sent, no pending row was made. A
 * dedicated type so a screen can tell it from a failure and say "this contact is blocked", rather than showing the same
 * "could not send" it shows for a radio that refused.
 */
class RecipientBlockedException : Exception("the recipient is blocked")
