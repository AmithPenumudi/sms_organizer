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
)
