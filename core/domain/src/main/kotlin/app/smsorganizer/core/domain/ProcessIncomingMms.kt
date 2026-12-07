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
 * @param reportFailure where a swallowed failure goes, with no default, for the
 *   reason [ProcessIncomingSms] gives.
 */
class ProcessIncomingMms(
    private val messages: MessageRepository,
    contacts: ContactRepository,
    classify: (SmsInput) -> Classification,
    notifier: Notifier,
    reportFailure: (String, Throwable) -> Unit,
) {
    private val classifyAndNotify = ClassifyAndNotify(messages, contacts, classify, notifier, reportFailure)

    suspend operator fun invoke(mms: IncomingMms) {
        val stored = messages.insertIncomingMms(mms)
        if (!stored.isNew) {
            // Android redelivers the download result if the receiver dies before
            // finishing. The message is already in the thread and the user has
            // already been alerted; notifying again would alert them twice for
            // one photo.
            return
        }

        classifyAndNotify(stored.message, address = mms.from, body = mms.text)
    }
}
