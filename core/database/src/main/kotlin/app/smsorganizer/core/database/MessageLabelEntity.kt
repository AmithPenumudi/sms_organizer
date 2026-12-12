package app.smsorganizer.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

/**
 * One row of `message_label` (`04-data-storage.md` §3): what the app knows
 * about one message, never the message.
 *
 * The primary key is `(kind, provider_id)` and not the id alone, because
 * `content://sms` and `content://mms` both count from 1.
 *
 * The sender is `(sender_kind, sender_key)` and not a bare string, for the
 * reason `SenderBlockKey` exists: the short code `56767` and the brand of
 * `AX-56767-T` are two senders with one spelling (docs/04 §3, TC-BLK-03).
 *
 * Enums are stored as their names, so the file reads in a `sqlite3` shell and a
 * reordered enum cannot silently re-label every row.
 */
@Entity(
    tableName = "message_label",
    primaryKeys = ["kind", "provider_id"],
    indices = [
        Index("thread_id"),
        Index("category", "thread_id"),
        Index("sender_kind", "sender_key"),
    ],
)
data class MessageLabelEntity(
    @ColumnInfo(name = "kind") val kind: String,
    @ColumnInfo(name = "provider_id") val providerId: Long,
    @ColumnInfo(name = "thread_id") val threadId: Long,
    @ColumnInfo(name = "sender_kind") val senderKind: String,
    @ColumnInfo(name = "sender_key") val senderKey: String,
    @ColumnInfo(name = "category") val category: String,
    @ColumnInfo(name = "reason") val reason: String,
    @ColumnInfo(name = "confidence") val confidence: Float,
    @ColumnInfo(name = "otp") val otp: String?,
    @ColumnInfo(name = "classifier_version") val classifierVersion: Int,
    @ColumnInfo(name = "classified_at") val classifiedAt: Long,
)
