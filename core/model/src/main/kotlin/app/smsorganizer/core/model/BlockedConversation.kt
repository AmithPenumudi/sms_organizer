package app.smsorganizer.core.model

/**
 * One row of the Blocked folder (FR-M12, step 1.6d): a conversation every one
 * of whose senders is blocked, and the keys that put it there.
 *
 * The keys travel with the row because unblocking happens from this list and a
 * [ConversationSummary] does not carry an address -- and because deriving them
 * again in the screen would need the parser, which a feature module cannot see
 * (`03-code-structure.md` §1).
 *
 * A list and not one key: a group thread is in this folder only when *all* of
 * its senders are blocked, and letting it back into the inbox means unblocking
 * each of them.
 */
data class BlockedConversation(
    val conversation: ConversationSummary,
    val senders: List<SenderBlockKey>,
)
