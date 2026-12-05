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
    )

    val shown = mutableListOf<Shown>()

    override fun notifyIncoming(
        message: Message,
        displayName: String,
        classification: Classification,
    ) {
        shown += Shown(message, displayName, classification)
    }

    /** Thread ids this was asked to take down, in order. */
    val cancelled = mutableListOf<Long>()

    override fun cancel(threadId: Long) {
        cancelled += threadId
    }
}
