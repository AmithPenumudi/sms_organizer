package app.smsorganizer.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity

/**
 * One row of `sender_profile` (`04-data-storage.md` §3).
 *
 * **The key is the pair `(sender_kind, sender_key)`**, not the name and not a
 * name with the kind glued on as a prefix: the short code `56767` and the brand
 * of `AX-56767-T` are two senders with one spelling (TC-BLK-03), and a prefix
 * would be a second encoding of `SenderBlockKey` to keep in step with the first.
 * The same pair keys the override, which had the same collision since 0.2a.
 *
 * `muted` has **no writer yet**: it is per *sender* and silences a sender
 * wherever it appears, which is a different thing from `conversation_meta.muted`
 * (per thread, FR-M19, step 2.5). The column exists because adding one later
 * is a migration on a table that holds people's blocks; nothing reads or writes
 * it before the mute feature.
 */
@Entity(
    tableName = "sender_profile",
    primaryKeys = ["sender_kind", "sender_key"],
)
data class SenderProfileEntity(
    @ColumnInfo(name = "sender_kind") val senderKind: String,
    @ColumnInfo(name = "sender_key") val senderKey: String,
    @ColumnInfo(name = "override_category") val overrideCategory: String? = null,
    @ColumnInfo(name = "blocked", defaultValue = "0") val blocked: Boolean = false,
    @ColumnInfo(name = "muted", defaultValue = "0") val muted: Boolean = false,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
