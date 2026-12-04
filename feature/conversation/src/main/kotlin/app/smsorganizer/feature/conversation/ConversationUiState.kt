package app.smsorganizer.feature.conversation

import app.smsorganizer.core.model.Message

/**
 * Immutable state of one open conversation (docs/03 §2).
 *
 * @param title the contact's name, the address it arrived from, or empty when
 *   there is nobody left to name -- the screen supplies the words for that case.
 * @param isLoading true until the first read comes back; an empty thread and an
 *   unread thread look different and must not be confused.
 */
data class ConversationUiState(
    val title: String = "",
    val messages: List<Message> = emptyList(),
    val isLoading: Boolean = true,
) {
    val isEmpty: Boolean get() = !isLoading && messages.isEmpty()
}
