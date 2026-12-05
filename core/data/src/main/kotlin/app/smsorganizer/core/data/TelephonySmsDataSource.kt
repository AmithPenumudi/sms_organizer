package app.smsorganizer.core.data

import android.content.ContentResolver
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.provider.BaseColumns
import android.provider.Telephony
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.IncomingSms
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox

/**
 * All reads and writes of `content://sms` and `content://mms-sms/conversations`,
 * and the only class that knows their column names (`02-architecture.md` §3.3).
 *
 * It does one thing and knows nothing about coroutines, Flows or the
 * `ContentObserver`: those belong to [TelephonyMessageRepository], which is the
 * facade over this. §3.3 always named the two separately; step 1.2 had only
 * reads and collapsed them into one class, and step 1.3's writes are what made
 * the collapse worth undoing.
 *
 * Every method here blocks. The caller is responsible for being off the main
 * thread, which is exactly what the repository's `withContext(io)` and
 * `flowOn(io)` are for.
 */
internal class TelephonySmsDataSource(
    private val contentResolver: ContentResolver,
) {
    /**
     * Conversations, each with its recipients' addresses filled in.
     *
     * The thread rows carry recipient *ids*; the addresses behind them live in a
     * second table (docs/04 §2). It is read once for the whole list, because
     * reading it per thread is the N+1 query that turns an inbox of 200 threads
     * into 201 IPC round trips.
     */
    fun readConversations(): List<Conversation> {
        val conversations = queryConversations()
        val addresses = canonicalAddresses(conversations.flatMapTo(mutableSetOf()) { it.recipientIds })
        return conversations.map { conversation ->
            // mapNotNull, not a placeholder: a recipient row that has gone leaves
            // the other names in a group thread readable.
            conversation.copy(addresses = conversation.recipientIds.mapNotNull(addresses::get))
        }
    }

    fun readMessages(threadId: Long): List<Message> =
        contentResolver
            .query(
                Telephony.Sms.CONTENT_URI,
                MESSAGE_COLUMNS,
                "${Telephony.Sms.THREAD_ID} = ?",
                arrayOf(threadId.toString()),
                "${Telephony.Sms.DATE} ASC",
            )?.use { it.readMessages() }
            .orEmpty()

    /**
     * Writes the row and returns the URI the provider gave it, or null if it
     * refused.
     *
     * Neither `_id` nor `thread_id` is sent: the provider assigns both, and
     * threading in particular is its decision -- it owns the canonical-address
     * table that decides which conversation an address belongs to.
     */
    fun insert(sms: IncomingSms): Uri? = contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, sms.toContentValues())

    fun readMessage(uri: Uri): Message? =
        contentResolver
            .query(uri, MESSAGE_COLUMNS, null, null, null)
            ?.use { it.readMessages().firstOrNull() }

    /**
     * The row this message would duplicate, if Android has redelivered it.
     *
     * Matched on sender, body and send-time together rather than on any one of
     * them: the provider has no unique key for a message, `date_sent` comes from
     * the sender's network and can be absent, equal for two messages or simply
     * wrong, and two genuinely different messages can share a body. The window is
     * the one `02-architecture.md` §4.1 specifies, and both of its edges are
     * tested -- too wide drops a message the user was sent, too narrow shows it
     * twice.
     */
    fun duplicateOf(sms: IncomingSms): Message? =
        contentResolver
            .query(
                Telephony.Sms.Inbox.CONTENT_URI,
                MESSAGE_COLUMNS,
                DUPLICATE_SELECTION,
                arrayOf(
                    sms.address,
                    sms.body,
                    (sms.sentAt - SENT_AT_TOLERANCE_MS).toString(),
                    (sms.sentAt + SENT_AT_TOLERANCE_MS).toString(),
                    (sms.receivedAt - REDELIVERY_WINDOW_MS).toString(),
                ),
                null,
            )?.use { it.readMessages().firstOrNull() }

    /**
     * Marks a thread's unread messages read and seen, and returns how many rows
     * changed.
     *
     * Only rows that are still unread are touched, so opening a thread of 10,000
     * messages does not rewrite 10,000 rows -- each of which would notify the
     * `ContentObserver` and re-run every open query.
     *
     * That leaves a row with `read = 1, seen = 0` unchanged. The only writer that
     * can produce one is an app that set `read` without `seen`; this one always
     * sets both, which is why the pair can be filtered on as if it were one flag.
     */
    fun markThreadRead(threadId: Long): Int {
        val values =
            ContentValues().apply {
                put(Telephony.Sms.READ, 1)
                put(Telephony.Sms.SEEN, 1)
            }
        return contentResolver.update(
            Telephony.Sms.CONTENT_URI,
            values,
            "${Telephony.Sms.THREAD_ID} = ? AND ${Telephony.Sms.READ} = ?",
            arrayOf(threadId.toString(), UNREAD),
        )
    }

    /**
     * Sets `seen` on one row and leaves `read` alone (docs/10 §4).
     *
     * Filtered on `seen = 0` for the same reason [markThreadRead] filters on
     * `read`: a no-op update still notifies the `ContentObserver`, and every
     * open query would re-run for a write that changed nothing.
     */
    fun markSeen(messageId: Long): Int =
        contentResolver.update(
            Telephony.Sms.CONTENT_URI,
            ContentValues().apply { put(Telephony.Sms.SEEN, 1) },
            "${Telephony.Sms._ID} = ? AND ${Telephony.Sms.SEEN} = ?",
            arrayOf(messageId.toString(), UNSEEN),
        )

    /**
     * The whole `canonical-addresses` table, or nothing when there is nothing to
     * resolve, so an empty inbox costs no second query.
     *
     * The table holds one row per address the phone has ever messaged -- small
     * enough to read whole, and much cheaper than building an `IN (...)` clause
     * of a few hundred ids.
     */
    private fun canonicalAddresses(ids: Set<Long>): Map<Long, String> {
        if (ids.isEmpty()) return emptyMap()
        return contentResolver
            .query(CANONICAL_ADDRESSES_URI, CANONICAL_ADDRESS_COLUMNS, null, null, null)
            ?.use { cursor ->
                val id = cursor.getColumnIndexOrThrow(BaseColumns._ID)
                val address = cursor.getColumnIndexOrThrow(Telephony.CanonicalAddressesColumns.ADDRESS)
                buildMap {
                    while (cursor.moveToNext()) {
                        cursor.getString(address)?.let { put(cursor.getLong(id), it) }
                    }
                }
            }.orEmpty()
    }

    private fun queryConversations(): List<Conversation> =
        contentResolver
            .query(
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

    /** Shared by the thread query, the read-back after an insert and the duplicate check. */
    private fun Cursor.readMessages(): List<Message> {
        val id = getColumnIndexOrThrow(Telephony.Sms._ID)
        val thread = getColumnIndexOrThrow(Telephony.Sms.THREAD_ID)
        val address = getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
        val body = getColumnIndexOrThrow(Telephony.Sms.BODY)
        val date = getColumnIndexOrThrow(Telephony.Sms.DATE)
        val type = getColumnIndexOrThrow(Telephony.Sms.TYPE)
        val read = getColumnIndexOrThrow(Telephony.Sms.READ)
        val subId = getColumnIndexOrThrow(Telephony.Sms.SUBSCRIPTION_ID)
        return buildList {
            while (moveToNext()) {
                add(
                    Message(
                        id = getLong(id),
                        threadId = getLong(thread),
                        address = getString(address).orEmpty(),
                        body = getString(body).orEmpty(),
                        timestamp = getLong(date),
                        box = getInt(type).toMessageBox(),
                        isRead = getInt(read) != 0,
                        subscriptionId = getInt(subId),
                    ),
                )
            }
        }
    }

    private companion object {
        /** `02-architecture.md` §4.1: `date_sent` within +/-2 s counts as the same message. */
        const val SENT_AT_TOLERANCE_MS = 2_000L

        /** `02-architecture.md` §4.1: and only if we received it in the last 5 minutes. */
        const val REDELIVERY_WINDOW_MS = 5 * 60_000L

        /** As a selection argument; `read` is an integer column, not a boolean. */
        const val UNREAD = "0"
        const val UNSEEN = "0"

        val DUPLICATE_SELECTION =
            "${Telephony.Sms.ADDRESS} = ? AND ${Telephony.Sms.BODY} = ? AND " +
                "${Telephony.Sms.DATE_SENT} >= ? AND ${Telephony.Sms.DATE_SENT} <= ? AND " +
                "${Telephony.Sms.DATE} >= ?"

        val CANONICAL_ADDRESSES_URI: Uri =
            Telephony.MmsSms.CONTENT_URI
                .buildUpon()
                .appendPath("canonical-addresses")
                .build()

        val CANONICAL_ADDRESS_COLUMNS =
            arrayOf(BaseColumns._ID, Telephony.CanonicalAddressesColumns.ADDRESS)

        /** `simple=true` is what gives the snippet and message count in one query. */
        val CONVERSATIONS_URI: Uri =
            Telephony.MmsSms.CONTENT_CONVERSATIONS_URI
                .buildUpon()
                .appendQueryParameter("simple", "true")
                .build()

        val CONVERSATION_COLUMNS =
            arrayOf(
                Telephony.ThreadsColumns._ID,
                Telephony.ThreadsColumns.DATE,
                Telephony.ThreadsColumns.SNIPPET,
                Telephony.ThreadsColumns.MESSAGE_COUNT,
                Telephony.ThreadsColumns.READ,
                Telephony.ThreadsColumns.RECIPIENT_IDS,
            )

        val MESSAGE_COLUMNS =
            arrayOf(
                Telephony.Sms._ID,
                Telephony.Sms.THREAD_ID,
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE,
                Telephony.Sms.TYPE,
                Telephony.Sms.READ,
                Telephony.Sms.SUBSCRIPTION_ID,
            )

        fun IncomingSms.toContentValues() =
            ContentValues().apply {
                put(Telephony.Sms.ADDRESS, address)
                put(Telephony.Sms.BODY, body)
                // `date` is when this phone got it, `date_sent` is the sender's
                // network's claim about when it was sent. Different clocks, and
                // only the first is ours to trust (docs/04 §2).
                put(Telephony.Sms.DATE, receivedAt)
                put(Telephony.Sms.DATE_SENT, sentAt)
                put(Telephony.Sms.READ, 0)
                put(Telephony.Sms.SEEN, 0)
                put(Telephony.Sms.SUBSCRIPTION_ID, subscriptionId)
            }

        /** `recipient_ids` is a space-separated list, even when it holds one id. */
        fun String?.toRecipientIds(): List<Long> = orEmpty().split(" ").mapNotNull { it.trim().toLongOrNull() }

        fun Int.toMessageBox(): MessageBox =
            when (this) {
                Telephony.Sms.MESSAGE_TYPE_INBOX -> MessageBox.INBOX
                Telephony.Sms.MESSAGE_TYPE_SENT -> MessageBox.SENT
                Telephony.Sms.MESSAGE_TYPE_DRAFT -> MessageBox.DRAFT
                Telephony.Sms.MESSAGE_TYPE_OUTBOX -> MessageBox.OUTBOX
                Telephony.Sms.MESSAGE_TYPE_FAILED -> MessageBox.FAILED
                Telephony.Sms.MESSAGE_TYPE_QUEUED -> MessageBox.QUEUED
                else -> MessageBox.UNKNOWN
            }
    }
}
