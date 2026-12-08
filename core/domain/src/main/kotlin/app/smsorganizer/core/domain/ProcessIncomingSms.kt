package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.IncomingSms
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
 * Everything after the write is [ClassifyAndNotify], which the MMS path
 * (`ProcessIncomingMms`) runs too: the order is what has consequences, and an
 * order written out twice is an order that drifts.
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
 * @param blockedSenders who the user has silenced (FR-M12). Consulted after
 *   the write and before the notification, which is the order the requirement
 *   asks for: a blocked sender's message is still stored, it is only never
 *   announced.
 * @param reportFailure where a swallowed failure goes. Required, with no default:
 *   a default would make silence the easy path, and the one thing worse than a
 *   misclassified message is a misclassification nobody can see afterwards. The
 *   composition root passes the Android logger; `core:domain` is a pure JVM
 *   module and cannot reach one (docs/03 §1).
 */
class ProcessIncomingSms(
    private val messages: MessageRepository,
    contacts: ContactRepository,
    classify: (SmsInput) -> Classification,
    notifier: Notifier,
    blockedSenders: BlockedSenderRepository,
    reportFailure: (String, Throwable) -> Unit,
) {
    private val classifyAndNotify =
        ClassifyAndNotify(messages, contacts, classify, notifier, blockedSenders, reportFailure)

    suspend operator fun invoke(sms: IncomingSms) {
        val stored = messages.insertIncoming(sms)
        if (!stored.isNew) {
            // Android redelivered a message we already have. It is already in the
            // inbox and the user has already been alerted; posting the
            // notification again would alert them a second time for one message.
            return
        }

        classifyAndNotify(stored.message, address = sms.address, body = sms.body)
    }
}
