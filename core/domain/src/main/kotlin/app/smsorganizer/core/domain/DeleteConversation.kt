package app.smsorganizer.core.domain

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
 * The label rows docs/04 §3 keeps beside each message are not deleted here,
 * because there is no app database until step 2.1. "Message deleted in our app →
 * label deleted in the same use case" is that table's rule and this is the use
 * case it means; until then the reconcile job docs/04 describes is the only
 * thing that would have to clear them, and it has nothing to clear.
 */
class DeleteConversation(
    private val messages: MessageRepository,
    private val notifier: Notifier,
) {
    suspend operator fun invoke(threadId: Long) {
        messages.deleteConversation(threadId)
        notifier.cancel(threadId)
    }
}
