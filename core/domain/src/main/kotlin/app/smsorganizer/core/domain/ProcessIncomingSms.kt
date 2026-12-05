package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.IncomingSms
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.SmsInput

/**
 * Store, classify, notify -- in that order, and that order is the whole point
 * (`02-architecture.md` §4.1).
 *
 * **Write first, classify second.** The message is in the provider before
 * anything that can fail has run. Classification is a judgement about a message;
 * losing the message to protect the judgement would be exactly backwards, and an
 * unclassified message still shows up in the user's inbox.
 *
 * What it does *not* do yet, because there is nowhere to put it until 2.1 builds
 * the database: save the label. The verdict picks a notification channel and is
 * then forgotten, so [classify] is asked again by `ScanInbox` later. That also
 * means [SmsInput.senderOverride] is always null here -- a sender the user moved
 * to another tab is still notified on the category the rules give it. Recorded
 * in docs/06 §1.3 and in `docs/07` §3.7.
 *
 * @param classify the classifier's `classify`, passed as a function rather than
 *   as the `Classifier` class. The use case needs *something that classifies*,
 *   not that type: it keeps `core:classifier` out of this module's public API,
 *   and it lets the test for a classifier that throws be a one-line lambda
 *   instead of a mock.
 * @param reportFailure where a swallowed failure goes. Required, with no default:
 *   a default would make silence the easy path, and the one thing worse than a
 *   misclassified message is a misclassification nobody can see afterwards. The
 *   composition root passes the Android logger; `core:domain` is a pure JVM
 *   module and cannot reach one (docs/03 §1).
 */
class ProcessIncomingSms(
    private val messages: MessageRepository,
    private val contacts: ContactRepository,
    private val classify: (SmsInput) -> Classification,
    private val notifier: Notifier,
    private val reportFailure: (String, Throwable) -> Unit,
) {
    suspend operator fun invoke(sms: IncomingSms) {
        val stored = messages.insertIncoming(sms)
        if (!stored.isNew) {
            // Android redelivered a message we already have. It is already in the
            // inbox and the user has already been alerted; posting the
            // notification again would alert them a second time for one message.
            return
        }

        val contact = contacts.lookup(sms.address)
        val classification =
            runCatching {
                classify(
                    SmsInput(
                        address = sms.address,
                        body = sms.body,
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
            message = stored.message,
            // The same rule `nameFor` applies -- name if saved, address if not
            // -- using the lookup already done above rather than calling it and
            // paying for a second IPC round trip per received message. Its
            // group-joining half has nothing to do here: a notification is from
            // one sender.
            displayName = contact?.name ?: sms.address,
            classification = classification,
        )

        // After notifying, not before: `seen` says the user has been told about
        // this message, and docs/10 §4 wants it set so that some Android
        // versions do not add a "new message" notification of their own beside
        // ours. A failure here costs that flag and nothing else -- the message
        // is stored and the notification is up -- so it is reported rather than
        // thrown.
        runCatching { messages.markSeen(stored.message.id) }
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
