package app.smsorganizer.core.domain

import app.smsorganizer.core.model.MessageRef

/**
 * Marks a selection of messages read (FR-M18, step 1.7d).
 *
 * **It does not touch the notification shade, and that is the decision.**
 * [MarkConversationRead] cancels a thread's notification because it has marked
 * the whole thread read; a selection is a handful of messages *inside* a
 * thread, so cancelling would take the badge down for the ones still unread.
 * The conversation-level action remains the one that clears a notification.
 */
class MarkRead(
    private val messages: MessageRepository,
) {
    suspend operator fun invoke(refs: List<MessageRef>) {
        if (refs.isEmpty()) return
        messages.markMessagesRead(refs)
    }
}
