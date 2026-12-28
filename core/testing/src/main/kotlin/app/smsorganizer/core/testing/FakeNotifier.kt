package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.Notifier
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Message

/** Records what it was asked to show, so a test can count notifications (docs/07 §1). */
class FakeNotifier : Notifier {
    data class Shown(
        val message: Message,
        val displayName: String,
        val classification: Classification,
        val offerCopyOtp: Boolean = true,
    )

    val shown = mutableListOf<Shown>()

    override fun notifyIncoming(
        message: Message,
        displayName: String,
        classification: Classification,
        offerCopyOtp: Boolean,
    ) {
        shown += Shown(message, displayName, classification, offerCopyOtp)
    }

    /** Thread ids this was asked to take down, in order. */
    val cancelled = mutableListOf<Long>()

    override fun cancel(threadId: Long) {
        cancelled += threadId
    }

    data class SendFailure(
        val message: Message,
        val displayName: String,
    )

    /** Send failures this was asked to show, in order. */
    val sendFailures = mutableListOf<SendFailure>()

    override fun notifySendFailed(
        message: Message,
        displayName: String,
    ) {
        sendFailures += SendFailure(message, displayName)
    }

    /** Message ids whose send-failure notification was taken down, in order. */
    val cancelledSendFailures = mutableListOf<Long>()

    override fun cancelSendFailed(messageId: Long) {
        cancelledSendFailures += messageId
    }

    /** Refused new messages this was asked to tell the user about, in order: recipient to body. */
    val unlockToSend = mutableListOf<Pair<String, String>>()

    override fun notifyUnlockToSend(
        recipient: String,
        body: String,
    ) {
        unlockToSend += recipient to body
    }

    var cancelledAllIncoming = 0
        private set

    override fun cancelAllIncoming() {
        cancelledAllIncoming++
    }
}
