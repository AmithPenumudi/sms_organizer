package app.smsorganizer.core.database

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert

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

@Dao
interface SenderProfileDao {
    /**
     * The category name the user moved this sender to; null when there is no
     * row, and null when there is a row with no override.
     */
    @Query(
        "SELECT override_category FROM sender_profile " +
            "WHERE sender_kind = :senderKind AND sender_key = :senderKey",
    )
    suspend fun overrideCategory(
        senderKind: String,
        senderKey: String,
    ): String?
}
