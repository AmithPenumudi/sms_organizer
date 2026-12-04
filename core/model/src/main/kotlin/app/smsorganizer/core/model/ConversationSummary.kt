package app.smsorganizer.core.model

/**
 * One row of the inbox: a conversation with its recipients already resolved to
 * names (`02-architecture.md` §3.2).
 *
 * Built by `ObserveInbox`, never read from a provider. Categories and unread
 * counts per tab join this in phase 2.1, when labels exist.
 */
data class ConversationSummary(
    val threadId: Long,
    /**
     * Contact names where the recipients are saved, their addresses otherwise,
     * and **empty** when the thread has no recipient left to name -- the screen
     * decides what to show in that case, because a user-facing string does not
     * belong in a pure Kotlin module.
     */
    val displayName: String,
    val snippet: String,
    val timestamp: Long,
    val isRead: Boolean,
    /** Only for a one-to-one conversation with a saved photo; a group has none. */
    val photoUri: String? = null,
)
