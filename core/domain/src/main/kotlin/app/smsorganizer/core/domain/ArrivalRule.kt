package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.SenderBlockKey

/**
 * FR-M15, ADR-0022, ADR-0043, ADR-0050: **an incoming message brings an archived thread back; your own activity does
 * not.** The rule has three arrival sites (a received message, a waiting MMS notification, a message imported from a
 * backup), and **one implementation**: the write that does it, which fails open and reports one stage name, and the
 * blocked-sender check that gates it (`isBlockedFailingOpen`, ADR-0015). Three sites doing the same thing three ways is
 * how a rule diverges.
 *
 * A single `UPDATE ... WHERE archived = 1` underneath (`unarchiveOnArrival`): no row is made and none changes in the
 * common case, so it is safe to call once per arriving message.
 */
internal suspend fun ConversationMetaRepository.unarchiveFailingOpen(
    threadId: Long,
    reportFailure: (String, Throwable) -> Unit,
) {
    runCatching { unarchiveOnArrival(threadId) }
        .onFailure { failure -> reportFailure("unarchiveOnArrival", failure) }
}

/**
 * The blocked-sender check and the write, for a site that has nothing else to do between them. **True when the
 * sender was not blocked and the write was attempted**, which a site that arrives many messages (an import) uses to
 * touch each thread once without letting a blocked sender's message stand for the thread.
 */
internal suspend fun ConversationMetaRepository.bringBackOnArrival(
    threadId: Long,
    sender: SenderBlockKey,
    blockedSenders: BlockedSenderRepository,
    reportFailure: (String, Throwable) -> Unit,
): Boolean {
    if (blockedSenders.isBlockedFailingOpen(sender, reportFailure)) return false

    unarchiveFailingOpen(threadId, reportFailure)
    return true
}

/**
 * An import is content arriving (owner decision, 2026-12-28): a message **received** and **actually written** brings
 * an archived thread back, through [bringBackOnArrival]. A message the user sent is their own activity; a duplicate
 * was never written, so it is not in [stored]; a blocked sender's message does not. Once per thread per run
 * ([broughtBack]), silently: an import never notifies (TC-BAK-01).
 */
internal suspend fun ConversationMetaRepository.bringBackReceived(
    stored: List<Message>,
    broughtBack: MutableSet<Long>,
    blockedSenders: BlockedSenderRepository,
    reportFailure: (String, Throwable) -> Unit,
) {
    for (message in stored) {
        if (message.box != MessageBox.INBOX || message.threadId in broughtBack) continue

        val key = SenderParser.blockKey(message.address)
        if (bringBackOnArrival(message.threadId, key, blockedSenders, reportFailure)) broughtBack += message.threadId
    }
}
