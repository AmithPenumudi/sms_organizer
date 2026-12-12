package app.smsorganizer.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity

/**
 * One row of `sender_profile` (`04-data-storage.md` §3), keyed on
 * `(sender_kind, sender_key)` -- the pair, not the name -- so an override on the
 * number `56767` does not move the brand `56767` (docs/04 §3, TC-BLK-03).
 *
 * Only the columns that have a caller exist. `blocked` and `muted` arrive with
 * the steps that write them; adding a column later is a migration, which is
 * what [ALL_MIGRATIONS] is for, and a column declared now would be one nothing
 * reads and nothing tests.
 */
@Entity(
    tableName = "sender_profile",
    primaryKeys = ["sender_kind", "sender_key"],
)
data class SenderProfileEntity(
    @ColumnInfo(name = "sender_kind") val senderKind: String,
    @ColumnInfo(name = "sender_key") val senderKey: String,
    @ColumnInfo(name = "override_category") val overrideCategory: String?,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
