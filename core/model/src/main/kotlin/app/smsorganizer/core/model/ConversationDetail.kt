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
    /**
     * What to call the sender of each message, by address, in a thread with
     * more than one of them -- and **empty** in a one-to-one thread, where the
     * title and the side the bubble is on already say who is talking (FR-M6).
     *
     * Empty rather than a flag, so the screen has one question to ask: is there
     * a name for this message's address? A group thread whose members are all
     * unsaved still gets entries, holding their addresses.
     */
    val senderNames: Map<String, String> = emptyMap(),
)
