package app.smsorganizer.core.model

/**
 * What one "Move to..." changed, kept so that undo can put every part of it back
 * (`02-architecture.md` §4.4, FR-S5).
 *
 * A move is **three** writes in one transaction -- the sender's override, every
 * label of that sender, and the cached category of the threads that sender is
 * alone in (ADR-0017) -- so an undo that restored only the override would leave
 * the threads in the wrong tab until something else happened to write them.
 * This holds what each of the three was before, exactly.
 *
 * Held in memory for the length of the undo window and not stored: an undo that
 * outlived the process would be an undo of a state the user no longer remembers.
 *
 * @param previousOverride where the sender was moved to before, or null if the
 *   user had never moved it.
 * @param labels the sender's labels as they were.
 * @param conversations the cached category of each thread the move changed, as it was.
 */
data class SenderMove(
    val sender: SenderBlockKey,
    val to: Category,
    val previousOverride: Category?,
    val labels: List<MessageLabel>,
    val conversations: List<ConversationCategorySnapshot>,
)

/** One conversation's cached category and the date it came from, as they were (ADR-0017). */
data class ConversationCategorySnapshot(
    val threadId: Long,
    val category: Category?,
    val categoryAt: Long?,
)
