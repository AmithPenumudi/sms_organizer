package app.smsorganizer.core.domain

import app.smsorganizer.core.model.SenderBlockKey

/**
 * Lets a conversation back into the inbox (FR-M12, step 1.6d).
 *
 * It takes the keys rather than an address because the Blocked folder is where
 * unblocking happens and that is what a row there carries
 * (`BlockedConversation`): the thread's messages are the only thing still
 * holding an address, and a thread is in that folder when *every* one of its
 * senders is blocked. Unblocking has to undo all of them, or the row would stay
 * where it is and the tap would look broken.
 */
class UnblockSenders(
    private val blockedSenders: BlockedSenderRepository,
) {
    suspend operator fun invoke(senders: List<SenderBlockKey>) {
        senders.forEach { blockedSenders.unblock(it) }
    }
}
