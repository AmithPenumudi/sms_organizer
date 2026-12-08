package app.smsorganizer.feature.inbox

import app.smsorganizer.core.model.ConversationSummary

/**
 * Immutable state of the inbox (docs/03 §2).
 *
 * @param conversations newest first, as the provider sorted them. A
 *   conversation whose delete is waiting out its undo window is **not** in this
 *   list: it is still in the provider, and the one place that fact is hidden is
 *   here (step 1.6c, ADR-0009).
 * @param isLoading true until the first read of the provider comes back. It is
 *   not the same as an empty inbox, and the screen shows different things for
 *   the two: a spinner you can wait out, or "no messages yet".
 * @param isDeletePending a delete has been asked for and has not happened yet,
 *   which is also exactly when undo is on offer -- one fact, not two, because
 *   two could disagree and the one that decides is the one holding the timer.
 */
data class InboxUiState(
    val conversations: List<ConversationSummary> = emptyList(),
    val isLoading: Boolean = true,
    val isDeletePending: Boolean = false,
) {
    val isEmpty: Boolean get() = !isLoading && conversations.isEmpty()
}

/** What the user can do in the inbox; events go up (docs/03 §2). */
sealed interface InboxEvent {
    /** Open a conversation. Navigation is the route's job, not the ViewModel's. */
    data class OpenConversation(
        val threadId: Long,
    ) : InboxEvent

    /**
     * Write to somebody who is not already a thread (FR-M8, step 1.4e). It
     * carries nothing: the recipient is what the new-message screen asks for.
     */
    data object ComposeNew : InboxEvent

    /**
     * Search every message (FR-M11, step 1.6a). It carries nothing either: the
     * search screen opens with an empty field, and what to look for is the
     * question it asks.
     */
    data object Search : InboxEvent

    /**
     * Open the Blocked folder (FR-M12, step 1.6d). It carries nothing: the
     * folder reads the whole blocked set, and there is nothing about this
     * screen's state that narrows it.
     */
    data object OpenBlocked : InboxEvent

    /**
     * Delete a conversation (FR-M10, step 1.6c).
     *
     * @param lastMessageAt what the row said the newest message's time was when
     *   the user asked. It travels with the request because the delete does not
     *   happen yet: a message arriving inside the undo window has to be told
     *   apart from the thread as the user saw it, and this is what it is
     *   compared against (ADR-0009).
     */
    data class DeleteConversation(
        val threadId: Long,
        val lastMessageAt: Long,
    ) : InboxEvent

    /**
     * Keep the conversation whose delete has not happened yet (step 1.6c).
     *
     * It carries nothing because at most one delete is ever pending: a second
     * one replaces the offer, which is also what it does to the snackbar.
     */
    data object UndoDelete : InboxEvent
}
