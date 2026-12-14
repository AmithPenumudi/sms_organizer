package app.smsorganizer.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One row of `scheduled_message` (`04-data-storage.md` §3, step 2.6, ADR-0024). [state] stores the name of
 * `ScheduledState`, as `message_label.category` stores a `Category`'s.
 */
@Entity(
    tableName = "scheduled_message",
    indices = [Index(value = ["state", "fire_at"])],
)
data class ScheduledMessageEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "address") val address: String,
    @ColumnInfo(name = "body") val body: String,
    @ColumnInfo(name = "sub_id") val subId: Int,
    @ColumnInfo(name = "fire_at") val fireAt: Long,
    @ColumnInfo(name = "state") val state: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "claimed_at") val claimedAt: Long? = null,
)
