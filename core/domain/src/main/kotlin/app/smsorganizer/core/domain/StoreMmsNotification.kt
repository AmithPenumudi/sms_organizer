package app.smsorganizer.core.domain

import app.smsorganizer.core.model.IncomingMmsNotification
import app.smsorganizer.core.model.StoredMessage

/**
 * Writes the row that stands for a message the carrier has announced, before
 * anything tries to fetch it (step 1.5d-i, `02-architecture.md` §4.1).
 *
 * One call and no classification, which is the whole difference from
 * [ProcessIncomingMms]: there is nothing to classify -- no body has arrived --
 * and nothing to notify about yet. The user learns of the message when it lands,
 * in one notification rather than two; what this buys them is that a fetch which
 * never lands leaves a bold thread and a row to tap instead of silence.
 *
 * A use case of its own rather than a method on [ProcessIncomingMms] because it
 * is reached by a different receiver, at a different moment, with a different
 * type -- and because what the caller does next depends on its answer.
 */
class StoreMmsNotification(
    private val messages: MessageRepository,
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
    suspend operator fun invoke(notification: IncomingMmsNotification): StoredMessage =
        messages.insertWaitingMms(notification)
}
