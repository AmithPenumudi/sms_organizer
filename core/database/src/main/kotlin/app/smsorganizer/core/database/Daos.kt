package app.smsorganizer.core.database

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * Only what has a production caller. Reading labels back, deleting them and
 * the scan's "older than this version" query arrive with 2.2 and the reconcile
 * worker; a DAO method declared before its caller is one nothing but a test
 * reaches (docs/06 §2.1).
 */
@Dao
interface MessageLabelDao {
    /** Insert, or replace the label already there for this message. */
    @Upsert
    suspend fun upsert(label: MessageLabelEntity)
}

/** A blocked sender's key, as the two columns it is stored in. */
data class BlockedKeyRow(
    @ColumnInfo(name = "sender_kind") val senderKind: String,
    @ColumnInfo(name = "sender_key") val senderKey: String,
)

@Dao
abstract class SenderProfileDao {
    /**
     * The category name the user moved this sender to; null when there is no
     * row, and null when there is a row with no override.
     */
    @Query(
        "SELECT override_category FROM sender_profile " +
            "WHERE sender_kind = :senderKind AND sender_key = :senderKey",
    )
    abstract suspend fun overrideCategory(
        senderKind: String,
        senderKey: String,
    ): String?

    /** Asked once per arriving message, so a `WHERE` and not a loaded table. */
    @Query(
        "SELECT EXISTS(SELECT 1 FROM sender_profile " +
            "WHERE sender_kind = :senderKind AND sender_key = :senderKey AND blocked = 1)",
    )
    abstract suspend fun isBlocked(
        senderKind: String,
        senderKey: String,
    ): Boolean

    @Query("SELECT sender_kind, sender_key FROM sender_profile WHERE blocked = 1")
    abstract fun observeBlocked(): Flow<List<BlockedKeyRow>>

    /**
     * Blocks the sender, creating the row if there is none and **leaving any
     * override on it alone**: a replace-style write here would unmove a sender
     * the user had moved to another tab.
     */
    @Transaction
    open suspend fun block(
        senderKind: String,
        senderKey: String,
        now: Long,
    ) {
        insertIfAbsent(SenderProfileEntity(senderKind, senderKey, updatedAt = now))
        setBlocked(senderKind, senderKey, blocked = true, now = now)
    }

    /** Unblocking a sender with no row changes nothing, and makes no row. */
    @Query(
        "UPDATE sender_profile SET blocked = 0, updated_at = :now " +
            "WHERE sender_kind = :senderKind AND sender_key = :senderKey",
    )
    abstract suspend fun unblock(
        senderKind: String,
        senderKey: String,
        now: Long,
    )

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertIfAbsent(profile: SenderProfileEntity)

    @Query(
        "UPDATE sender_profile SET blocked = :blocked, updated_at = :now " +
            "WHERE sender_kind = :senderKind AND sender_key = :senderKey",
    )
    protected abstract suspend fun setBlocked(
        senderKind: String,
        senderKey: String,
        blocked: Boolean,
        now: Long,
    )
}
