package app.smsorganizer.core.model

/**
 * One conversation, open: who it is with and every message in it, oldest first.
 *
 * [displayName] follows the same rule as `ConversationSummary.displayName` --
 * contact names where the recipients are saved, their addresses otherwise, and
 * empty when there is nobody to name.
 */
data class ConversationDetail(
    val threadId: Long,
    val displayName: String,
    val messages: List<Message> = emptyList(),
)
