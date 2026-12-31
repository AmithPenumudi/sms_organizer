package app.smsorganizer.core.model

/**
 * One thread as the Telephony provider's conversation list describes it
 * (`04-data-storage.md` §2: `content://mms-sms/conversations?simple=true`).
 *
 * [recipientIds] are the provider's canonical-address ids, not addresses. They
 * resolve through `content://mms-sms/canonical-addresses`, which the repository
 * does, because the ids mean nothing outside the provider.
 */
data class Conversation(
    val threadId: Long,
    val timestamp: Long,
    val snippet: String,
    val messageCount: Int,
    val isRead: Boolean,
    val recipientIds: List<Long> = emptyList(),
    val addresses: List<String> = emptyList(),
    /**
     * How many **received** messages in this thread are unread, SMS and MMS together
     * (FR-M19, step 2.5b). The provider's own thread flag says only *whether* there is one
     * ([isRead]); this says how many. 0 also when the count could not be read, and the row then
     * falls back to the flag, so an unreadable count never hides an unread thread.
     */
    val unreadCount: Int = 0,
    /** The thread's newest message is an unsent draft, and [snippet] is its text (docs/04 §2). */
    val isDraft: Boolean = false,
)
