package app.smsorganizer.core.domain

/**
 * Archive or un-archive conversations (FR-M15, step 2.5a). **Per conversation**, like a pin.
 *
 * **Undo needs no timer and no deferred write**, which is the one way this differs from
 * deleting (ADR-0009): an archive is a flag in this app's own database, so it can be put back
 * exactly -- un-archiving is the undo -- and nothing is lost in between. Do not copy the delete
 * window's machinery into it.
 *
 * What arrives in an archived thread is not this class's: a new message un-archives it in
 * [ClassifyAndNotify] (ADR-0022).
 */
class ArchiveConversation(
    private val meta: ConversationMetaRepository,
    private val now: () -> Long,
) {
    suspend operator fun invoke(
        threadIds: List<Long>,
        archived: Boolean,
    ) {
        if (threadIds.isEmpty()) return
        meta.setArchived(threadIds, archived, now())
    }
}
