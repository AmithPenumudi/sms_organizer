package app.smsorganizer.feature.settings

import app.smsorganizer.core.model.BlockedConversation
import app.smsorganizer.core.model.SenderBlockKey

/**
 * Immutable state of the Blocked folder (docs/03 §2, FR-M12).
 *
 * @param conversations the blocked threads, newest first, as the provider
 *   sorted them. Each carries the keys that put it here, because unblocking
 *   happens from this list (`BlockedConversation`).
 * @param isLoading true until the first read comes back. Not the same as
 *   nothing being blocked, and the screen says different things for the two.
 */
data class BlockedUiState(
    val conversations: List<BlockedConversation> = emptyList(),
    val isLoading: Boolean = true,
) {
    val isEmpty: Boolean get() = !isLoading && conversations.isEmpty()
}

/** What the user can do in the Blocked folder; events go up (docs/03 §2). */
sealed interface BlockedEvent {
    /** Out of the folder. Navigation is the route's job, not the ViewModel's. */
    data object Back : BlockedEvent

    /**
     * Read a blocked thread. Blocking hides a conversation from the inbox; it
     * does not make its messages unreadable, and this folder is where they are
     * (FR-M12).
     */
    data class OpenConversation(
        val threadId: Long,
    ) : BlockedEvent

    /**
     * Let a sender back in. It carries every key the row rests on: a thread is
     * in this folder only when all of its senders are blocked, so undoing one
     * of them would leave the row where it is.
     */
    data class Unblock(
        val senders: List<SenderBlockKey>,
    ) : BlockedEvent
}
