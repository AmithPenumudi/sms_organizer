package app.smsorganizer.core.domain

import app.smsorganizer.core.model.SendOutcome

/**
 * Writes down one status report, and tells the user about it if it is bad news
 * (`02-architecture.md` §4.2).
 *
 * There is no aggregation here, and that is the design rather than an omission.
 * Each part of a multipart message reports separately and the reports arrive in
 * any order, so "mark it sent once the last part is out" needs state that a
 * killed process loses -- and a message stranded at OUTBOX never recovers,
 * because nothing will report on it again. Instead each report is one guarded
 * `UPDATE`: a failure always wins, a success only applies while the row has not
 * already failed. `TelephonySmsDataSource.recordSendOutcome` holds the guard.
 *
 * So this use case keeps nothing and counts nothing. What it decides is which
 * reports are the user's business: a send that failed is, because they believe
 * they have said something they have not. Everything else is the conversation
 * screen's to draw.
 */
class RecordSendStatus(
    private val messages: MessageRepository,
    private val contacts: ContactRepository,
    private val notifier: Notifier,
) {
    /**
     * The row is read back rather than passed in, because a status report
     * arrives carrying an id and nothing else: it is a broadcast the platform
     * sends, possibly into a process that has started since the message was
     * written. A null row means the conversation was deleted while the radio was
     * still trying, which is not an error -- the guarded write simply matches
     * nothing, and there is nothing left to notify about.
     *
     * Several failing parts post the notification several times. That is one
     * notification, replaced: it is keyed on the message id, which is also why
     * it is not keyed on the part.
     */
    suspend operator fun invoke(
        messageId: Long,
        outcome: SendOutcome,
    ) {
        messages.recordSendOutcome(messageId, outcome)
        if (outcome !is SendOutcome.Failed) return

        val message = messages.message(messageId) ?: return
        val contact = contacts.lookup(message.address)
        notifier.notifySendFailed(message, contact?.name ?: message.address)
    }
}
