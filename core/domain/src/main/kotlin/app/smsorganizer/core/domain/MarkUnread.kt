package app.smsorganizer.core.domain

import app.smsorganizer.core.model.MessageRef

/**
 * Marks a selection of messages **unread** (FR-M10, step 2.35): [MarkRead]'s other direction, for the same
 * selection and with the same rules. It does not touch the notification shade -- a message the user has
 * deliberately marked unread is not one the system should announce again.
 */
class MarkUnread(
    private val messages: MessageRepository,
) {
    suspend operator fun invoke(refs: List<MessageRef>) {
        if (refs.isEmpty()) return
        messages.markMessagesUnread(refs)
    }
}
