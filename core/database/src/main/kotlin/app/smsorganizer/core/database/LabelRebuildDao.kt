package app.smsorganizer.core.database

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction

/**
 * Throws away what the scan derived and restarts it (step 2.8f, ADR-0034).
 *
 * **Its statements name `message_label`, `conversation_meta` (the two cache columns only) and `scan_state`, and no
 * other table.** `sender_profile`, where an override and a block live, and the user columns of `conversation_meta`
 * (pins, archives, mutes), are not reachable from here; `RoomLabelRebuildUnencryptedTest` holds that as behaviour.
 */
@Dao
abstract class LabelRebuildDao {
    /** One transaction: all three statements happen, or none does. */
    @Transaction
    open suspend fun discardLabelsAndRestartScan(classifierVersion: Int) {
        deleteAllLabels()
        clearCategoryCache()
        restartScan(classifierVersion)
    }

    @Query("DELETE FROM message_label")
    protected abstract suspend fun deleteAllLabels()

    /** An UPDATE of the two cache columns: a thread's pin, archive and mute are not touched. */
    @Query("UPDATE conversation_meta SET category = NULL, category_at = NULL")
    protected abstract suspend fun clearCategoryCache()

    @Query(
        "INSERT OR REPLACE INTO scan_state (id, last_sms_id, last_mms_id, classifier_version, completed_at) " +
            "VALUES (1, 0, 0, :classifierVersion, NULL)",
    )
    protected abstract suspend fun restartScan(classifierVersion: Int)
}
