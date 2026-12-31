package app.smsorganizer.core.domain

import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.SendOutcome
import app.smsorganizer.core.model.isStalledSend

/**
 * Sends a message that failed, again (`02-architecture.md` §4.2) -- the second
 * half of TC-TX-02, and what the Retry action on the send-failure notification
 * does.
 *
 * Not [SendMessage] with a flag: the row already exists, and it has to stay the
 * same row. Its id is what every status report is keyed on and what the bubble
 * the user is looking at is drawn from, so inserting a second one would leave
 * the failed copy sitting in the conversation for ever.
 */
class RetrySend(
    private val messages: MessageRepository,
    private val gateway: SmsGateway,
    private val notifier: Notifier,
    private val recipients: RecipientGuard,
    private val now: () -> Long,
) {
    /**
     * Only a message that actually failed is sent again. Retry can be tapped
     * twice, and a notification can sit in the shade long after the retry behind
     * it succeeded; without this check either one puts a second copy of the
     * message on the recipient's phone.
     *
     * The outbox write comes *before* the radio is asked, and that order is the
     * point of [SendOutcome.Sending] existing at all: a success is recorded with
     * a guard against overwriting a failure, so a report arriving while the row
     * still read FAILED would be thrown away and the bubble would stay failed
     * after a retry that worked.
     */
    suspend operator fun invoke(messageId: Long) {
        val message = messages.message(messageId) ?: return
        // Or one whose answer is lost (step 2.33): the user has been told it may have gone, and asks anyway.
        if (message.box != MessageBox.FAILED && !message.isStalledSend(now())) return

        // The other door to the radio (step 2.19, ADR-0047): a failed bubble's Retry and the notification's Retry go
        // straight to the gateway, so a contact blocked since the message failed must be refused here too. The row
        // stays
        // failed, untouched.
        if (!recipients.allows(message.address)) throw RecipientBlockedException()

        messages.recordSendOutcome(messageId, SendOutcome.Sending(now()))
        notifier.cancelSendFailed(messageId)

        runCatching { gateway.send(message) }
            .onFailure { failure ->
                // Refused outright, so no status report will ever arrive and the
                // row would sit in the outbox for ever. The same contract
                // `SendMessage` has: record it, then let the caller log it.
                messages.recordSendOutcome(messageId, SendOutcome.Failed(SendOutcome.Failed.GENERIC_FAILURE))
                throw failure
            }
    }
}
