package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.IncomingMmsNotification
import app.smsorganizer.core.model.StoredMessage

/**
 * Writes the row that stands for a message the carrier has announced, before
 * anything tries to fetch it (step 1.5d-i, `02-architecture.md` §4.1).
 *
 * No classification and no notification, which is the difference from
 * [ProcessIncomingMms]: no body has arrived, and the user learns of the message
 * when it lands, in one notification rather than two.
 *
 * **It does bring an archived thread back** (FR-M15, ADR-0022). The fetch may
 * never succeed, and a row in an archived thread would then be seen by nobody.
 * Only for a new row, and not for a blocked sender -- the same two rules the
 * arrival paths follow. A muted thread is un-archived like any other.
 *
 * A use case of its own rather than a method on [ProcessIncomingMms] because it
 * is reached by a different receiver, at a different moment, with a different
 * type -- and because what the caller does next depends on its answer.
 */
class StoreMmsNotification(
    private val messages: MessageRepository,
    private val blockedSenders: BlockedSenderRepository,
    private val organised: ConversationMetaRepository,
    private val reportFailure: (String, Throwable) -> Unit,
) {
    /**
     * @return the row, and whether writing it was new work.
     *   [StoredMessage.isNew] false means this push has been seen before --
     *   Android redelivers a WAP push the way it redelivers `SMS_DELIVER` -- and
     *   the message that comes back is then either the row still waiting or the
     *   message that has since arrived. `Message.waiting` says which, and the
     *   caller needs to know: one of those means a download is already in hand
     *   and the other that there is nothing left to do.
     */
    suspend operator fun invoke(notification: IncomingMmsNotification): StoredMessage {
        val stored = messages.insertWaitingMms(notification)
        if (stored.isNew && !isBlocked(notification.from)) {
            // Fails open: the caller still needs the row to ask for the download.
            runCatching { organised.unarchiveOnArrival(stored.message.threadId) }
                .onFailure { failure -> reportFailure("unarchiveOnArrival", failure) }
        }
        return stored
    }

    /** Failing open, as `ClassifyAndNotify` does (ADR-0015). */
    private suspend fun isBlocked(address: String): Boolean =
        runCatching { blockedSenders.isBlocked(SenderParser.blockKey(address)) }
            .onFailure { failure -> reportFailure("isBlocked", failure) }
            .getOrDefault(false)
}
