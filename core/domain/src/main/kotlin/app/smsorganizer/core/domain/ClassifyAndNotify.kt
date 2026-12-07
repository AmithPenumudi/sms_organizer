package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.SmsInput

/**
 * What happens to a received message once it is safely stored: look the sender
 * up, classify it, tell the user, mark the row seen -- in that order
 * (`02-architecture.md` §4.1).
 *
 * Shared by [ProcessIncomingSms] and [ProcessIncomingMms], because the order is
 * the part of the receive path with consequences and an order written out twice
 * is an order that drifts. What differs between an SMS and an MMS is where the
 * words come from and which table they were written to, and that is the caller's
 * half.
 *
 * Internal: it is a step inside the two use cases, not a third one for anything
 * else to call.
 *
 * @param classify the classifier's `classify`, passed as a function rather than
 *   as the `Classifier` class, which keeps `core:classifier` out of this
 *   module's API.
 * @param reportFailure where a swallowed failure goes. No default: the one thing
 *   worse than a misclassified message is a misclassification nobody can see
 *   afterwards.
 */
internal class ClassifyAndNotify(
    private val messages: MessageRepository,
    private val contacts: ContactRepository,
    private val classify: (SmsInput) -> Classification,
    private val notifier: Notifier,
    private val reportFailure: (String, Throwable) -> Unit,
) {
    /**
     * @param stored the row as the provider now holds it -- what the
     *   notification is built from and what gets marked seen.
     * @param address the sender, for the lookup and for the classifier.
     * @param body the words to classify, which for an MMS are its text parts.
     */
    suspend operator fun invoke(
        stored: Message,
        address: String,
        body: String,
    ) {
        val contact = contacts.lookup(address)
        val classification =
            runCatching {
                classify(
                    SmsInput(
                        address = address,
                        body = body,
                        isContact = contact != null,
                        // Always null until 2.1: overrides live in a table that
                        // does not exist yet.
                        senderOverride = null,
                    ),
                )
            }.getOrElse { failure ->
                reportFailure("classify", failure)
                UNCLASSIFIED
            }

        notifier.notifyIncoming(
            message = stored,
            // The same rule `nameFor` applies -- name if saved, address if not
            // -- using the lookup already done above rather than calling it and
            // paying for a second IPC round trip per received message. Its
            // group-joining half has nothing to do here: a notification is from
            // one sender.
            displayName = contact?.name ?: address,
            classification = classification,
        )

        // After notifying, not before: `seen` says the user has been told about
        // this message, and docs/10 §4 wants it set so that some Android
        // versions do not add a "new message" notification of their own beside
        // ours. A failure here costs that flag and nothing else -- the message
        // is stored and the notification is up -- so it is reported rather than
        // thrown.
        runCatching { messages.markSeen(stored) }
            .onFailure { failure -> reportFailure("markSeen", failure) }
    }

    private companion object {
        /**
         * What a message gets when classification failed.
         *
         * PERSONAL, not a "could not classify" category: the categories are the
         * three tabs a user looks in, and a message hidden in a fourth place
         * nobody opens is a message lost. [Reason.DEFAULT] already means "nothing
         * matched; fall back to PERSONAL rather than hide a message", which is
         * exactly what happened. Confidence 0 says the verdict carries no
         * information, so `ScanInbox` will redo it.
         */
        val UNCLASSIFIED = Classification(Category.PERSONAL, Reason.DEFAULT, confidence = 0f)
    }
}
