package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.IncomingMms
import app.smsorganizer.core.model.SmsInput

/**
 * The same three things in the same order as [ProcessIncomingSms] -- store,
 * classify, notify -- for a message that arrived as a photo rather than as text
 * (`02-architecture.md` §4.1, step 1.5c-ii).
 *
 * A separate use case and not a second method on the SMS one, because the two
 * differ in what they are handed and in which tables that lands in. What they
 * share is everything after the write, and that is [ClassifyAndNotify].
 *
 * **What the classifier sees is the message's text parts** and nothing else: not
 * the subject, which almost no phone sets, and not the photo, which v1 has no
 * way to read anything out of. So an image MMS from an unsaved number is
 * classified on its sender alone, which is the honest answer -- and the same
 * answer the rules give a text message with no keywords in it (docs/05 §2).
 *
 * @param classify the classifier's `classify`, as a function for the reason
 *   [ProcessIncomingSms] gives.
 * @param labels where the verdict is kept and where an override is read.
 * @param now epoch milliseconds, for the label's `classifiedAt`.
 * @param blockedSenders who the user has silenced (FR-M12). A blocked sender
 *   who sends a photo is not notified either, and the address it is asked about
 *   is the one the *stored* message came back with -- an MMS carries its sender
 *   in a table of its own and a carrier may leave it out altogether
 *   (`04-data-storage.md` §2), so that is the only address the thread is
 *   actually under.
 * @param reportFailure where a swallowed failure goes, with no default, for the
 *   reason [ProcessIncomingSms] gives.
 *
 * `LongParameterList` is suppressed: the parameters are the pipeline's ports (the
 * provider, contacts, the classifier, the label store, the notifier, the block
 * list) plus the clock and the failure sink, and each is a different thing the
 * pipeline needs. Bundling them into a holder would only move the list, and
 * would hide from the composition root which of them a use case really uses.
 */
@Suppress("LongParameterList")
class ProcessIncomingMms(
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

    /**
     * @param replacing the waiting row this download was asked for, where there
     *   was one (step 1.5d-i). The repository retires it once the message is
     *   stored, and takes the sender from it when the downloaded message names
     *   none -- which is why the classifier is given the address the *stored*
     *   message came back with rather than the one the PDU carried: after the
     *   fallback those are not always the same string, and the one in the
     *   provider is the one the conversation is under.
     */
    suspend operator fun invoke(
        mms: IncomingMms,
        replacing: Long? = null,
    ) {
        val stored = messages.insertIncomingMms(mms, replacing)
        if (!stored.isNew) {
            // Android redelivers the download result if the receiver dies before
            // finishing. The message is already in the thread and the user has
            // already been alerted; notifying again would alert them twice for
            // one photo.
            return
        }

        classifyAndNotify(
            stored.message,
            address = stored.message.address,
            body = mms.text,
            // The PDU's own recipients, not the stored thread's: this is the
            // message being judged, and `IncomingMms.isGroup` is the same rule
            // the thread was built by (step 2.20).
            isGroup = mms.isGroup,
        )
    }
}
