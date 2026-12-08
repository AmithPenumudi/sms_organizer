package app.smsorganizer.feature.inbox

import app.smsorganizer.core.model.ConversationSummary

/**
 * Immutable state of the inbox (docs/03 §2).
 *
 * @param conversations newest first, as the provider sorted them.
 * @param isLoading true until the first read of the provider comes back. It is
 *   not the same as an empty inbox, and the screen shows different things for
 *   the two: a spinner you can wait out, or "no messages yet".
 */
data class InboxUiState(
    val conversations: List<ConversationSummary> = emptyList(),
    val isLoading: Boolean = true,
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
}
