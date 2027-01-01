package app.smsorganizer.core.domain

/**
 * Marks a conversation unread (FR-M10, step 2.35): its **newest received message** goes back to unread, so the
 * row is bold again and counts one.
 *
 * One message and not every message: what the user means is "come back to this", not "I have not read any of
 * it", and marking a thread of 400 messages unread would show a count of 400. A thread with nothing received in
 * it has nothing to mark and is left alone. It does nothing to the notification shade, for [MarkUnread]'s reason.
 */
class MarkConversationUnread(
    private val messages: MessageRepository,
) {
    suspend operator fun invoke(threadId: Long) {
        val newest = messages.latestReceivedOf(threadId) ?: return
        messages.markMessagesUnread(listOf(newest.ref))
    }
}
