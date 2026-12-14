package app.smsorganizer.core.data

import androidx.room.withTransaction
import app.smsorganizer.core.database.AppDatabase
import app.smsorganizer.core.database.ConversationMetaDao
import app.smsorganizer.core.database.ConversationMetaEntity
import app.smsorganizer.core.domain.ConversationMetaRepository
import app.smsorganizer.core.model.ConversationOrganisation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * [ConversationMetaRepository] over `conversation_meta` in the encrypted database.
 *
 * [database] is a function for the reason [RoomLabelRepository] explains. Reading the
 * organised set fails open and reports; every other call throws and the caller decides what that
 * costs.
 *
 * Statements run in batches of [BATCH]: SQLite caps the variables in one statement.
 */
class RoomConversationMetaRepository(
    private val database: () -> AppDatabase,
    private val io: CoroutineDispatcher,
    private val reportFailure: (String, Throwable) -> Unit,
) : ConversationMetaRepository {
    override fun observeOrganised(): Flow<Map<Long, ConversationOrganisation>> =
        flow { emitAll(database().conversationMeta().observeOrganised()) }
            .map { rows ->
                rows.associate {
                    it.threadId to
                        ConversationOrganisation(it.pinned, it.pinnedAt, it.archived, it.archivedAt, it.muted)
                }
            }.catch { failure ->
                reportFailure("observeOrganised", failure)
                emit(emptyMap())
            }.flowOn(io)

    override suspend fun setPinned(
        threadIds: List<Long>,
        pinned: Boolean,
        now: Long,
    ) = write(threadIds) { dao, ids -> dao.setPinned(ids, pinned, if (pinned) now else null) }

    override suspend fun setArchived(
        threadIds: List<Long>,
        archived: Boolean,
        now: Long,
    ) = write(threadIds) { dao, ids -> dao.setArchived(ids, archived, if (archived) now else null) }

    /** Insert-if-absent, then the UPDATE, in one transaction: see `ConversationMetaDao`. */
    private suspend fun write(
        threadIds: List<Long>,
        update: suspend (ConversationMetaDao, List<Long>) -> Unit,
    ) = withContext(io) {
        val db = database()
        db.withTransaction {
            val dao = db.conversationMeta()
            threadIds.forEach { dao.createIfAbsent(ConversationMetaEntity(it)) }
            threadIds.chunked(BATCH).forEach { update(dao, it) }
        }
    }

    override suspend fun setMuted(
        threadIds: List<Long>,
        muted: Boolean,
    ) = write(threadIds) { dao, ids -> dao.setMuted(ids, muted) }

    /** A thread nobody has organised has no row, and is not muted. */
    override suspend fun isMuted(threadId: Long): Boolean =
        withContext(io) { database().conversationMeta().isMuted(threadId) == true }

    override suspend fun unarchiveOnArrival(threadId: Long) =
        withContext(io) { database().conversationMeta().unarchive(threadId) }

    override suspend fun pinnedAmong(threadIds: List<Long>): Set<Long> =
        withContext(io) {
            threadIds.chunked(BATCH).flatMap { database().conversationMeta().pinnedAmong(it) }.toSet()
        }

    override suspend fun forget(threadId: Long) = withContext(io) { database().conversationMeta().forget(threadId) }

    private companion object {
        const val BATCH = 500
    }
}
