package app.smsorganizer.core.database

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** A label and the date of the message it labels, for [MessageLabelDao.saveAll]. */
data class DatedLabelEntity(
    val label: MessageLabelEntity,
    val messageDate: Long,
)

/**
 * Only what has a production caller. Reading labels back, deleting them and
 * the reconcile query arrive with the steps that call them; a DAO method
 * declared before its caller is one nothing but a test reaches (docs/06 §2.1).
 */
@Dao
abstract class MessageLabelDao {
    /**
     * Stores the labels, in one transaction.
     *
     * **A verdict never displaces the user's:** a label whose stored reason is
     * `USER_OVERRIDE` is left alone by one that is not, and the whole write is
     * skipped -- including the conversation's cached category, so the cache
     * cannot take an answer the label refused.
     *
     * The category cache moves only forward in time: a message older than the
     * one the cache came from does not change it (ADR-0017).
     */
    @Transaction
    open suspend fun saveAll(writes: List<DatedLabelEntity>) {
        for ((label, messageDate) in writes) {
            val storedReason = reasonOf(label.kind, label.providerId)
            if (storedReason == USER_OVERRIDE && label.reason != USER_OVERRIDE) continue
            upsert(label)
            insertMetaIfAbsent(ConversationMetaEntity(threadId = label.threadId))
            moveCategory(label.threadId, label.category, messageDate)
        }
    }

    /** The labels of these messages of one table, for auto-clean; at most a batch of ids at a time. */
    @Query("SELECT * FROM message_label WHERE kind = :kind AND provider_id IN (:providerIds)")
    abstract suspend fun labelsOf(
        kind: String,
        providerIds: List<Long>,
    ): List<MessageLabelEntity>

    /** The code each message of a thread has, for the OTP chip (FR-S4); re-emitted on any label write. */
    @Query("SELECT kind, provider_id, otp FROM message_label WHERE thread_id = :threadId AND otp IS NOT NULL")
    abstract fun observeOtps(threadId: Long): Flow<List<OtpRow>>

    /** One message's label, for "Why this category?"; null when it has none. */
    @Query("SELECT * FROM message_label WHERE kind = :kind AND provider_id = :providerId")
    abstract suspend fun labelOf(
        kind: String,
        providerId: Long,
    ): MessageLabelEntity?

    /** Every conversation that has a cached category; re-emitted on any write to the table. */
    @Query("SELECT thread_id, category FROM conversation_meta WHERE category IS NOT NULL")
    abstract fun observeCategories(): Flow<List<ThreadCategoryRow>>

    @Upsert
    protected abstract suspend fun upsert(label: MessageLabelEntity)

    @Query("SELECT reason FROM message_label WHERE kind = :kind AND provider_id = :providerId")
    protected abstract suspend fun reasonOf(
        kind: String,
        providerId: Long,
    ): String?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertMetaIfAbsent(meta: ConversationMetaEntity)

    /** `>=`, so of two messages with one date the one written last decides. */
    @Query(
        "UPDATE conversation_meta SET category = :category, category_at = :messageDate " +
            "WHERE thread_id = :threadId AND (category_at IS NULL OR category_at <= :messageDate)",
    )
    protected abstract suspend fun moveCategory(
        threadId: Long,
        category: String,
        messageDate: Long,
    )

    private companion object {
        const val USER_OVERRIDE = "USER_OVERRIDE"
    }
}

@Dao
interface ScanStateDao {
    @Query("SELECT * FROM scan_state WHERE id = 1")
    suspend fun state(): ScanStateEntity?

    @Upsert
    suspend fun save(state: ScanStateEntity)
}

/** A conversation's cached category, as `conversation_meta` stores it. */
data class OtpRow(
    val kind: String,
    @ColumnInfo(name = "provider_id") val providerId: Long,
    val otp: String,
)

data class ThreadCategoryRow(
    @ColumnInfo(name = "thread_id") val threadId: Long,
    @ColumnInfo(name = "category") val category: String,
)

/** A sender the user moved, as `sender_profile` stores it. */
data class SenderOverrideRow(
    @ColumnInfo(name = "sender_kind") val senderKind: String,
    @ColumnInfo(name = "sender_key") val senderKey: String,
    @ColumnInfo(name = "override_category") val category: String,
)

/** A blocked sender's key, as the two columns it is stored in. */
data class BlockedKeyRow(
    @ColumnInfo(name = "sender_kind") val senderKind: String,
    @ColumnInfo(name = "sender_key") val senderKey: String,
)

/**
 * The queries behind "Move to..." and its undo (`SenderMoves.kt`): a sender's
 * labels, the threads it is alone in, and those threads' cached categories.
 */
@Dao
abstract class SenderMoveDao {
    /** Every label of one sender, for a move's snapshot. */
    @Query("SELECT * FROM message_label WHERE sender_kind = :senderKind AND sender_key = :senderKey")
    abstract suspend fun labelsOfSender(
        senderKind: String,
        senderKey: String,
    ): List<MessageLabelEntity>

    /**
     * The user's verdict for every label of one sender, at once: its category, reason
     * `USER_OVERRIDE`, certainty 1. The OTP, the version and the thread stay.
     */
    @Query(
        "UPDATE message_label SET category = :category, reason = 'USER_OVERRIDE', confidence = 1.0, " +
            "classified_at = :now WHERE sender_kind = :senderKind AND sender_key = :senderKey",
    )
    abstract suspend fun relabelSender(
        senderKind: String,
        senderKey: String,
        category: String,
        now: Long,
    )

    /**
     * The threads in which **every** label is this sender's -- the conversations a
     * move can change the cached category of. A thread with another sender's label
     * in it is a thread whose latest message may not be this sender's, and the
     * cache is the latest message's category (ADR-0017).
     */
    @Query(
        "SELECT DISTINCT thread_id FROM message_label WHERE sender_kind = :senderKind AND sender_key = :senderKey " +
            "AND thread_id NOT IN (SELECT thread_id FROM message_label " +
            "WHERE NOT (sender_kind = :senderKind AND sender_key = :senderKey))",
    )
    abstract suspend fun threadsOnlyFrom(
        senderKind: String,
        senderKey: String,
    ): List<Long>

    /** Puts labels back exactly as they were, **without** the user's-verdict guard: this is the undo. */
    @Upsert
    abstract suspend fun restore(labels: List<MessageLabelEntity>)

    @Query("SELECT * FROM conversation_meta WHERE thread_id IN (:threadIds)")
    abstract suspend fun conversationsOf(threadIds: List<Long>): List<ConversationMetaEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun createConversation(meta: ConversationMetaEntity)

    /** Sets the cached category of these threads **without** touching the date it came from. */
    @Query("UPDATE conversation_meta SET category = :category WHERE thread_id IN (:threadIds)")
    abstract suspend fun setConversationCategory(
        threadIds: List<Long>,
        category: String,
    )

    /** Puts one conversation's cached category and its date back as they were. */
    @Query("UPDATE conversation_meta SET category = :category, category_at = :categoryAt WHERE thread_id = :threadId")
    abstract suspend fun restoreConversationCategory(
        threadId: Long,
        category: String?,
        categoryAt: Long?,
    )
}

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

    /** Every sender with an override; re-emitted on any write to the table. */
    @Query("SELECT sender_kind, sender_key, override_category FROM sender_profile WHERE override_category IS NOT NULL")
    abstract fun observeOverrides(): Flow<List<SenderOverrideRow>>

    /**
     * Sets, or with null clears, the sender's override, creating the row if there
     * is none and **leaving `blocked` alone**: moving a sender to another tab must
     * not unblock it.
     */
    @Transaction
    open suspend fun setOverride(
        senderKind: String,
        senderKey: String,
        category: String?,
        now: Long,
    ) {
        insertIfAbsent(SenderProfileEntity(senderKind, senderKey, updatedAt = now))
        updateOverride(senderKind, senderKey, category, now)
    }

    @Query(
        "UPDATE sender_profile SET override_category = :category, updated_at = :now " +
            "WHERE sender_kind = :senderKind AND sender_key = :senderKey",
    )
    protected abstract suspend fun updateOverride(
        senderKind: String,
        senderKey: String,
        category: String?,
        now: Long,
    )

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
