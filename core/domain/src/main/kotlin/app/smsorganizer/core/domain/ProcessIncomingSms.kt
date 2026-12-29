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
 * Since step 2.1 the verdict is saved as a label and a sender the user moved to
 * another tab is classified as that tab; both are [ClassifyAndNotify]'s, so the
 * MMS path gets them too.
 *
 * @param classify the classifier's `classify`, passed as a function rather than
 *   as the `Classifier` class. The use case needs *something that classifies*,
 *   not that type: it keeps `core:classifier` out of this module's public API,
 *   and it lets the test for a classifier that throws be a one-line lambda
 *   instead of a mock.
 * @param labels where the verdict is kept and where an override is read.
 * @param now epoch milliseconds, for the label's `classifiedAt`.
 * @param blockedSenders who the user has silenced (FR-M12). Consulted after
 *   the write and before the notification, which is the order the requirement
 *   asks for: a blocked sender's message is still stored, it is only never
 *   announced.
 * @param reportFailure where a swallowed failure goes. Required, with no default:
 *   a default would make silence the easy path, and the one thing worse than a
 *   misclassified message is a misclassification nobody can see afterwards. The
 *   composition root passes the Android logger; `core:domain` is a pure JVM
 *   module and cannot reach one (docs/03 §1).
 *
 * `LongParameterList` is suppressed: the parameters are the pipeline's ports (the
 * provider, contacts, the classifier, the label store, the notifier, the block
 * list) plus the clock and the failure sink, and each is a different thing the
 * pipeline needs. Bundling them into a holder would only move the list, and
 * would hide from the composition root which of them a use case really uses.
 */
@Suppress("LongParameterList")
class ProcessIncomingSms(
    private val messages: MessageRepository,
    contacts: ContactRepository,
    classify: (SmsInput) -> Classification,
    labels: LabelRepository,
    now: () -> Long,
    notifier: Notifier,
    blockedSenders: BlockedSenderRepository,
    reportFailure: (String, Throwable) -> Unit,
    organised: ConversationMetaRepository,
    offerCopyOtp: suspend () -> Boolean = { true },
    /** FR-S12: whether this verdict's channel is one the user still wants announced (step 2.10). */
    channelEnabled: suspend (Classification) -> Boolean = { true },
) {
    private val classifyAndNotify =
        ClassifyAndNotify(
            messages,
            contacts,
            classify,
            labels,
            now,
            notifier,
            blockedSenders,
            reportFailure,
            organised,
            offerCopyOtp,
            channelEnabled,
        )

    suspend operator fun invoke(sms: IncomingSms) {
        val stored = messages.insertIncoming(sms)
        if (!stored.isNew) {
            // Android redelivered a message we already have. It is already in the
            // inbox and the user has already been alerted; posting the
            // notification again would alert them a second time for one message.
            return
        }

        // Never a group: an SMS names one sender and the provider threads it
        // one-to-one, so there is no group message for step 2.20's rule to be
        // about on this path.
        classifyAndNotify(stored.message, address = sms.address, body = sms.body, isGroup = false)
    }
}
