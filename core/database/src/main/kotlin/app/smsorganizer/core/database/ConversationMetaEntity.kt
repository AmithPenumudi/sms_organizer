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
 * **Written in 2.5a:** [pinned], [pinnedAt], [archived] and [archivedAt] (`ConversationMetaDao`).
 * [pinnedAt] is the tie-break between pinned threads whose newest messages share a date and a
 * record of when; FR-M16 orders pinned threads by their newest message, not by it.
 *
 * **Written in 2.5b:** [muted]. **No writer yet:** [lastSubId]. **Dead:** [hidden] was for FR-P2, removed with the
 * app lock. It stays because dropping it rebuilds this table, which holds pins and mutes that no backup carries
 * (ADR-0052).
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
