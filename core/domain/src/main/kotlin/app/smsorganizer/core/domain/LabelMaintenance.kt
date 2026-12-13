package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.LabelRef
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef

/**
 * What only the delete path and reconcile do to the label store (ADR-0019), kept
 * out of [LabelRepository] so that the one place that can **delete** labels is a
 * port that says so, and so that a screen or a use case that only reads and moves
 * cannot reach it.
 *
 * It names `message_label` and the cache columns of `conversation_meta`, and
 * nothing else. There is no method here that reaches a sender's override or a
 * block, and none can be added without this interface changing.
 */
interface LabelMaintenance {
    /** How many labels there are, for the mass-delete refusal. */
    suspend fun labelCount(): Int

    /**
     * Up to [limit] labels of [kind] with a provider id above [afterId], lowest
     * first. A page, not the table: 50,000 rows are not read at once.
     */
    suspend fun labelRefsAfter(
        kind: MessageKind,
        afterId: Long,
        limit: Int,
    ): List<LabelRef>

    /** Deletes these messages' labels; returns the threads they were filed under. */
    suspend fun deleteLabels(refs: List<MessageRef>): Set<Long>

    /** Deletes every label filed under [threadId]. */
    suspend fun deleteLabelsOfThread(threadId: Long)

    /**
     * Sets the cached category of a conversation and the date it came from, or
     * both to null. **Only a row that exists**: a thread with no `conversation_meta`
     * row gets none made, because there is nothing there to go stale.
     */
    suspend fun setConversationCache(
        threadId: Long,
        category: Category?,
        categoryAt: Long?,
    )
}
