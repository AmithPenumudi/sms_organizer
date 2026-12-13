package app.smsorganizer.core.data

import androidx.room.withTransaction
import app.smsorganizer.core.database.AppDatabase
import app.smsorganizer.core.domain.LabelMaintenance
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.LabelRef
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * [LabelMaintenance] over the encrypted database (ADR-0019). Failures are not
 * caught here: the callers decide what they cost (`ForgetLabels` reports, reconcile
 * ends the run).
 */
class RoomLabelMaintenance(
    private val database: () -> AppDatabase,
    private val io: CoroutineDispatcher,
) : LabelMaintenance {
    override suspend fun labelCount(): Int = withContext(io) { database().labelMaintenance().labelCount() }

    override suspend fun labelRefsAfter(
        kind: MessageKind,
        afterId: Long,
        limit: Int,
    ): List<LabelRef> =
        withContext(io) {
            database().labelMaintenance().labelRefsAfter(kind.name, afterId, limit).map {
                LabelRef(MessageRef(it.providerId, MessageKind.valueOf(it.kind)), it.threadId)
            }
        }

    /** In batches of [BATCH]: SQLite caps the variables in one statement. */
    override suspend fun deleteLabels(refs: List<MessageRef>): Set<Long> =
        withContext(io) {
            val db = database()
            val threads = mutableSetOf<Long>()
            db.withTransaction {
                for (kind in MessageKind.entries) {
                    for (ids in refs.filter { it.kind == kind }.map { it.id }.chunked(BATCH)) {
                        threads += db.labelMaintenance().threadsOf(kind.name, ids)
                        db.labelMaintenance().deleteLabels(kind.name, ids)
                    }
                }
            }
            threads
        }

    override suspend fun deleteLabelsOfThread(threadId: Long) =
        withContext(io) { database().labelMaintenance().deleteLabelsOfThread(threadId) }

    override suspend fun setConversationCache(
        threadId: Long,
        category: Category?,
        categoryAt: Long?,
    ) = withContext(io) {
        database().labelMaintenance().setConversationCache(threadId, category?.name, categoryAt)
    }

    private companion object {
        const val BATCH = 500
    }
}
