package app.smsorganizer.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * The one row of `scan_state` (`04-data-storage.md` §3). [id] is always 1; the
 * table is a row and not a preference because the scan checkpoint must move in
 * the same database, and the same file, as the labels it counts.
 */
@Entity(tableName = "scan_state")
data class ScanStateEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: Int = ONLY_ROW,
    @ColumnInfo(name = "last_sms_id") val lastSmsId: Long,
    @ColumnInfo(name = "last_mms_id") val lastMmsId: Long,
    @ColumnInfo(name = "classifier_version") val classifierVersion: Int,
    @ColumnInfo(name = "completed_at") val completedAt: Long?,
) {
    companion object {
        const val ONLY_ROW = 1
    }
}
