package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.LabelMaintenance
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.LabelRef
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef

/**
 * [LabelMaintenance] over a list a test fills, with the failures and the logs a
 * use-case test needs. The Room-backed one is tested on its own
 * (`RoomLabelMaintenanceUnencryptedTest`).
 */
class FakeLabelMaintenance : LabelMaintenance {
    /** The labels there are, in any order. */
    val labels = mutableListOf<LabelRef>()

    /** The cache a test reads back: thread to (category, date), only for the threads set. */
    val cache = mutableMapOf<Long, Pair<Category?, Long?>>()

    /** Every delete asked for, in order. */
    val deleteCalls = mutableListOf<List<MessageRef>>()

    val threadsDeleted = mutableListOf<Long>()

    var deleteFailure: Throwable? = null
    var cacheFailure: Throwable? = null

    /** How many pages were read: a reconcile that cannot find the end must fail a test, not hang it. */
    var pageCalls = 0
        private set

    override suspend fun labelCount(): Int = labels.size

    override suspend fun labelRefsAfter(
        kind: MessageKind,
        afterId: Long,
        limit: Int,
    ): List<LabelRef> {
        check(++pageCalls <= MAX_PAGE_CALLS) { "reconcile read $MAX_PAGE_CALLS pages and did not stop" }
        return labels.filter { it.ref.kind == kind && it.ref.id > afterId }.sortedBy { it.ref.id }.take(limit)
    }

    override suspend fun deleteLabels(refs: List<MessageRef>): Set<Long> {
        deleteFailure?.let { throw it }
        deleteCalls += refs
        val gone = labels.filter { it.ref in refs }
        labels.removeAll(gone)
        return gone.map { it.threadId }.toSet()
    }

    override suspend fun deleteLabelsOfThread(threadId: Long) {
        deleteFailure?.let { throw it }
        threadsDeleted += threadId
        labels.removeAll { it.threadId == threadId }
    }

    override suspend fun setConversationCache(
        threadId: Long,
        category: Category?,
        categoryAt: Long?,
    ) {
        cacheFailure?.let { throw it }
        cache[threadId] = category to categoryAt
    }

    private companion object {
        const val MAX_PAGE_CALLS = 1_000
    }
}

/**
 * A [ForgetLabels] over an empty fake store, for the many tests of the delete use
 * cases that are about the provider and the notification and not about labels.
 * The tests that are about labels build their own (`DeleteForgetsLabelsTest`).
 */
fun forgetNothing(
    messages: app.smsorganizer.core.domain.MessageRepository = FakeMessageRepository(),
): app.smsorganizer.core.domain.ForgetLabels {
    val maintenance = FakeLabelMaintenance()
    val ignore: (String, Throwable) -> Unit = { _, _ -> }
    return app.smsorganizer.core.domain.ForgetLabels(
        maintenance,
        app.smsorganizer.core.domain.RefreshConversationCategories(
            messages,
            FakeLabelRepository(),
            maintenance,
            ignore,
        ),
        ignore,
    )
}
