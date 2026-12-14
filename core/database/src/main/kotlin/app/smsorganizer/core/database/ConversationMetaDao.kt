package app.smsorganizer.core.database

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** The part of a `conversation_meta` row that organising writes (steps 2.5a and 2.5b). */
data class OrganisationRow(
    @ColumnInfo(name = "thread_id") val threadId: Long,
    @ColumnInfo(name = "pinned") val pinned: Boolean,
    @ColumnInfo(name = "pinned_at") val pinnedAt: Long?,
    @ColumnInfo(name = "archived") val archived: Boolean,
    @ColumnInfo(name = "archived_at") val archivedAt: Long?,
    @ColumnInfo(name = "muted") val muted: Boolean,
)

/**
 * Pin and archive: the writers `conversation_meta` has waited for since 2.2a.
 *
 * **Every write is an insert-if-absent and then an UPDATE of its own columns -- never a
 * replace of the row.** The row also holds the conversation's cached category and the date it
 * came from, which the scan owns (ADR-0017); a replace of a whole entity built for a pin would
 * set both to null and every conversation the user pinned would fall back to the Personal tab.
 *
 * Callers wrap the pair in one transaction; this DAO does not know about transactions.
 */
@Dao
abstract class ConversationMetaDao {
    /** Only the threads that are pinned, archived or muted: the rest are the default and need no row. */
    @Query(
        "SELECT thread_id, pinned, pinned_at, archived, archived_at, muted FROM conversation_meta " +
            "WHERE pinned = 1 OR archived = 1 OR muted = 1",
    )
    abstract fun observeOrganised(): Flow<List<OrganisationRow>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun createIfAbsent(meta: ConversationMetaEntity)

    @Query("UPDATE conversation_meta SET pinned = :pinned, pinned_at = :at WHERE thread_id IN (:threadIds)")
    abstract suspend fun setPinned(
        threadIds: List<Long>,
        pinned: Boolean,
        at: Long?,
    )

    @Query("UPDATE conversation_meta SET archived = :archived, archived_at = :at WHERE thread_id IN (:threadIds)")
    abstract suspend fun setArchived(
        threadIds: List<Long>,
        archived: Boolean,
        at: Long?,
    )

    @Query("UPDATE conversation_meta SET muted = :muted WHERE thread_id IN (:threadIds)")
    abstract suspend fun setMuted(
        threadIds: List<Long>,
        muted: Boolean,
    )

    @Query("SELECT muted FROM conversation_meta WHERE thread_id = :threadId")
    abstract suspend fun isMuted(threadId: Long): Boolean?

    /** Only an archived row changes; a thread with no row, or one not archived, is untouched. */
    @Query("UPDATE conversation_meta SET archived = 0, archived_at = NULL WHERE thread_id = :threadId AND archived = 1")
    abstract suspend fun unarchive(threadId: Long)

    @Query("SELECT thread_id FROM conversation_meta WHERE pinned = 1 AND thread_id IN (:threadIds)")
    abstract suspend fun pinnedAmong(threadIds: List<Long>): List<Long>

    /** The thread is gone from the provider, and with it everything the user did to it. */
    @Query("DELETE FROM conversation_meta WHERE thread_id = :threadId")
    abstract suspend fun forget(threadId: Long)
}
