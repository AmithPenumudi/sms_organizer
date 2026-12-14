package app.smsorganizer.core.domain

/**
 * Pin or unpin conversations (FR-M16, step 2.5a): they sort above the rest, newest first, in
 * every tab. **Per conversation**, unlike *Move to…* and *Block*, which are the sender's.
 *
 * Takes a list so the inbox's selection mode has one call rather than a loop, as
 * [DeleteMessages] does. Undoing a pin is unpinning it, and the other way round.
 */
class PinConversation(
    private val meta: ConversationMetaRepository,
    private val now: () -> Long,
) {
    suspend operator fun invoke(
        threadIds: List<Long>,
        pinned: Boolean,
    ) {
        if (threadIds.isEmpty()) return
        meta.setPinned(threadIds, pinned, now())
    }
}
