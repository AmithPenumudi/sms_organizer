package app.smsorganizer.core.database

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query

/** One label's place in the provider, as the page query returns it. */
data class LabelRefRow(
    val kind: String,
    @ColumnInfo(name = "provider_id") val providerId: Long,
    @ColumnInfo(name = "thread_id") val threadId: Long,
)

/**
 * What reconcile and the delete path do to the store (ADR-0019): read labels'
 * places, delete labels, and set the cache columns of a conversation.
 *
 * **Its statements name `message_label` and `conversation_meta`, and no other
 * table.** `sender_profile`, where an override and a block live and where nothing
 * can rebuild them, is not reachable from here; `SenderProfileUntouchedTest`
 * holds that as behaviour and not as a promise.
 */
@Dao
abstract class LabelMaintenanceDao {
    @Query("SELECT COUNT(*) FROM message_label")
    abstract suspend fun labelCount(): Int

    @Query(
        "SELECT kind, provider_id, thread_id FROM message_label " +
            "WHERE kind = :kind AND provider_id > :afterId ORDER BY provider_id ASC LIMIT :limit",
    )
    abstract suspend fun labelRefsAfter(
        kind: String,
        afterId: Long,
        limit: Int,
    ): List<LabelRefRow>

    @Query("SELECT DISTINCT thread_id FROM message_label WHERE kind = :kind AND provider_id IN (:ids)")
    abstract suspend fun threadsOf(
        kind: String,
        ids: List<Long>,
    ): List<Long>

    @Query("DELETE FROM message_label WHERE kind = :kind AND provider_id IN (:ids)")
    abstract suspend fun deleteLabels(
        kind: String,
        ids: List<Long>,
    )

    @Query("DELETE FROM message_label WHERE thread_id = :threadId")
    abstract suspend fun deleteLabelsOfThread(threadId: Long)

    /** An UPDATE: a thread with no row gets none. */
    @Query("UPDATE conversation_meta SET category = :category, category_at = :categoryAt WHERE thread_id = :threadId")
    abstract suspend fun setConversationCache(
        threadId: Long,
        category: String?,
        categoryAt: Long?,
    )
}
