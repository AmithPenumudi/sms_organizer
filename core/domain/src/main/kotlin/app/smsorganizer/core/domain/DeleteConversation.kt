package app.smsorganizer.core.domain

import app.smsorganizer.core.model.SenderBlockKey

/**
 * Deletes a conversation and takes its notification down (FR-M10, step 1.6c).
 *
 * The provider delete is irreversible, so what makes this safe to offer is
 * *when* it is called rather than anything it does: the undo window has already
 * run out by the time anything gets here (ADR-0009). Nothing in this class can
 * be undone and nothing in it tries.
 *
 * The notification is taken down because its id **is** the thread id (docs/02
 * §3.4). Leaving it up leaves a tappable notification for a conversation that no
 * longer exists, which opens an empty thread -- and a notification is the one
 * part of this app that survives the screen the user deleted from.
 *
 * The cancel is **not** in a `finally`, which is the one way this differs from
 * [MarkConversationRead], and deliberately. There, a provider write that failed
 * still had to take the notification down: the user had asked for the message to
 * be read and a notification left showing would be the app visibly disobeying
 * them. Here a delete that failed means the messages are still on the phone, so
 * the notification still points at something real and cancelling it would hide a
 * conversation the user can -- and now has to -- delete again.
 *
 * **The thread's labels go once the provider delete has answered** (ADR-0019,
 * docs/04 §3): the delete does happen at a definite moment, after the undo window,
 * and a failure to drop the labels is reported and never fails the delete. After
 * the notification, so that a failing label store cannot leave it up. **So do the pin and
 * the archive** (step 2.5a): a thread that is gone has nothing left to organise.
 */
class DeleteConversation(
    private val messages: MessageRepository,
    private val notifier: Notifier,
    private val forget: ForgetLabels,
    private val organised: ConversationMetaRepository,
    /** Step 2.18: the conversation's scheduled messages go with it (`ForgetScheduled.of`). */
    private val forgetScheduled: suspend (SenderBlockKey) -> Unit,
    private val reportFailure: (String, Throwable) -> Unit,
) {
    /**
     * @param sender who the conversation is with, as the app keys a sender, or null for a group and a thread with no
     * recipient left: a scheduled message is to one recipient, so a group has nothing to take with it.
     */
    suspend operator fun invoke(
        threadId: Long,
        sender: SenderBlockKey? = null,
    ) {
        messages.deleteConversation(threadId)
        notifier.cancel(threadId)
        forget.ofThread(threadId)
        // The pin and the archive go with the thread, and a failure to drop them is reported
        // and never fails a delete that has happened -- as the labels' is (ADR-0019).
        try {
            organised.forget(threadId)
        } catch (cancelled: kotlin.coroutines.cancellation.CancellationException) {
            throw cancelled
        } catch (
            @Suppress("TooGenericExceptionCaught") failure: Exception,
        ) {
            reportFailure("forgetOrganised", failure)
        }
        // Its scheduled messages, last: they are the one part that can still *send*, and a failure here is
        // `ForgetScheduled`'s
        // to report and not this delete's.
        sender?.let { forgetScheduled(it) }
    }
}
