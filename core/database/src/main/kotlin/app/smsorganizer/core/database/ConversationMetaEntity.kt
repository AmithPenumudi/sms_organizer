package app.smsorganizer.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * One row of `conversation_meta` (`04-data-storage.md` §3).
 *
 * **Written in 2.2:** [category] and [categoryAt], the conversation's cached
 * category and the date of the message it came from (docs/05 §7, ADR-0017).
 * [categoryAt] is not drawn in docs/04's diagram: without it a scan, which
 * visits messages in id order across two tables, would leave the category of
 * whichever message it saw last, not of the latest one.
 *
 * **No writer yet:** [pinned], [pinnedAt], [archived], [archivedAt], [muted],
 * [hidden] and [lastSubId] are the later steps' (2.5, 2.8, phase 5). They are
 * here because adding a column later is a migration on a table that by then
 * holds people's pins, the reasoning `sender_profile.muted` gave in 2.1.
 */
@Entity(tableName = "conversation_meta")
data class ConversationMetaEntity(
    @PrimaryKey @ColumnInfo(name = "thread_id") val threadId: Long,
    @ColumnInfo(name = "category") val category: String? = null,
    @ColumnInfo(name = "category_at") val categoryAt: Long? = null,
    @ColumnInfo(name = "pinned", defaultValue = "0") val pinned: Boolean = false,
    @ColumnInfo(name = "pinned_at") val pinnedAt: Long? = null,
    @ColumnInfo(name = "archived", defaultValue = "0") val archived: Boolean = false,
    @ColumnInfo(name = "archived_at") val archivedAt: Long? = null,
    @ColumnInfo(name = "muted", defaultValue = "0") val muted: Boolean = false,
    @ColumnInfo(name = "hidden", defaultValue = "0") val hidden: Boolean = false,
    @ColumnInfo(name = "last_sub_id") val lastSubId: Int? = null,
)
