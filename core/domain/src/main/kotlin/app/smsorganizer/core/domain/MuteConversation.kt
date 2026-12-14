package app.smsorganizer.core.domain

/**
 * Mute or unmute conversations (FR-M19, step 2.5b): no notification and no sound, while the thread
 * stays in the list and keeps its unread count. **Per conversation**: it does not silence the same
 * sender's other threads (TC-MUTE-02), and it is not blocking, which hides the messages (FR-M12).
 *
 * The rule itself is in `ClassifyAndNotify`, which asks the store at the moment a message arrives
 * (ADR-0023); this only writes the flag.
 */
class MuteConversation(
    private val meta: ConversationMetaRepository,
) {
    suspend operator fun invoke(
        threadIds: List<Long>,
        muted: Boolean,
    ) {
        if (threadIds.isEmpty()) return
        meta.setMuted(threadIds, muted)
    }
}
