package app.smsorganizer.core.data

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.provider.BaseColumns
import android.provider.Telephony
import app.smsorganizer.core.model.Conversation

/**
 * The two reads that are not of `content://sms` itself: the conversation list,
 * and the `canonical-addresses` table that resolves its recipient ids.
 *
 * They live beside [TelephonySmsDataSource] rather than inside it because that
 * class crossed detekt's function limit when step 1.4 added the sending writes,
 * and these two were the honest thing to move out: everything left in it reads
 * or writes the one table, while these are a different table each and are only
 * ever used together, by `readConversations`.
 *
 * Extensions on `ContentResolver` rather than a class of their own, because
 * neither holds any state and a class would exist only to carry the resolver.
 * They stay in this module, so the rule that column names live in `core:data`
 * and nowhere else (docs/02 §3.3) is unchanged.
 */
internal fun ContentResolver.queryConversations(): List<Conversation> =
    query(
        CONVERSATIONS_URI,
        CONVERSATION_COLUMNS,
        null,
        null,
        "${Telephony.ThreadsColumns.DATE} DESC",
    )?.use { cursor ->
        val threadId = cursor.getColumnIndexOrThrow(Telephony.ThreadsColumns._ID)
        val date = cursor.getColumnIndexOrThrow(Telephony.ThreadsColumns.DATE)
        val snippet = cursor.getColumnIndexOrThrow(Telephony.ThreadsColumns.SNIPPET)
        val count = cursor.getColumnIndexOrThrow(Telephony.ThreadsColumns.MESSAGE_COUNT)
        val read = cursor.getColumnIndexOrThrow(Telephony.ThreadsColumns.READ)
        val recipients = cursor.getColumnIndexOrThrow(Telephony.ThreadsColumns.RECIPIENT_IDS)
        buildList {
            while (cursor.moveToNext()) {
                add(
                    Conversation(
                        threadId = cursor.getLong(threadId),
                        timestamp = cursor.getLong(date),
                        snippet = cursor.getString(snippet).orEmpty(),
                        messageCount = cursor.getInt(count),
                        isRead = cursor.getInt(read) != 0,
                        recipientIds = cursor.getString(recipients).toRecipientIds(),
                    ),
                )
            }
        }
    }.orEmpty()

/**
 * The whole `canonical-addresses` table, or nothing when there is nothing to
 * resolve, so an empty inbox costs no second query.
 *
 * The table holds one row per address the phone has ever messaged -- small
 * enough to read whole, and much cheaper than building an `IN (...)` clause of a
 * few hundred ids.
 */
internal fun ContentResolver.canonicalAddresses(ids: Set<Long>): Map<Long, String> {
    if (ids.isEmpty()) return emptyMap()
    return query(CANONICAL_ADDRESSES_URI, CANONICAL_ADDRESS_COLUMNS, null, null, null)
        ?.use { cursor ->
            val id = cursor.getColumnIndexOrThrow(BaseColumns._ID)
            val address = cursor.getColumnIndexOrThrow(Telephony.CanonicalAddressesColumns.ADDRESS)
            buildMap {
                while (cursor.moveToNext()) {
                    cursor
                        .getString(address)
                        ?.takeIf { it != UNKNOWN_SENDER_PLACEHOLDER }
                        ?.let { put(cursor.getLong(id), it) }
                }
            }
        }.orEmpty()
}

/** A cursor of (`_id`, `thread_id`) rows, in that order of columns. */
internal fun Cursor.readIdToThread(): Map<Long, Long> =
    buildMap {
        while (moveToNext()) put(getLong(0), getLong(1))
    }

/**
 * What the platform writes into a recipient's address when it has none (seen on a real phone, step 2.8l, ADR-0038):
 * quotes and exclamation mark included. It is a provider artifact, not an address, so it is dropped here and a thread
 * with no other recipient has no address -- which every screen already names "Unknown sender".
 */
private const val UNKNOWN_SENDER_PLACEHOLDER = "'UNKNOWN_SENDER!'"

/** `recipient_ids` is a space-separated list, even when it holds one id. */
private fun String?.toRecipientIds(): List<Long> = orEmpty().split(" ").mapNotNull { it.trim().toLongOrNull() }

/** `simple=true` is what gives the snippet and message count in one query. */
private val CONVERSATIONS_URI: Uri =
    Telephony.MmsSms.CONTENT_CONVERSATIONS_URI
        .buildUpon()
        .appendQueryParameter("simple", "true")
        .build()

private val CONVERSATION_COLUMNS =
    arrayOf(
        Telephony.ThreadsColumns._ID,
        Telephony.ThreadsColumns.DATE,
        Telephony.ThreadsColumns.SNIPPET,
        Telephony.ThreadsColumns.MESSAGE_COUNT,
        Telephony.ThreadsColumns.READ,
        Telephony.ThreadsColumns.RECIPIENT_IDS,
    )

private val CANONICAL_ADDRESSES_URI: Uri =
    Telephony.MmsSms.CONTENT_URI
        .buildUpon()
        .appendPath("canonical-addresses")
        .build()

private val CANONICAL_ADDRESS_COLUMNS =
    arrayOf(BaseColumns._ID, Telephony.CanonicalAddressesColumns.ADDRESS)
