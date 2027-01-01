package app.smsorganizer.core.data

import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.provider.Telephony
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.DeliveryStatus
import app.smsorganizer.core.model.ImportedSms
import app.smsorganizer.core.model.IncomingSms
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.OutgoingSms
import app.smsorganizer.core.model.SendOutcome

/**
 * How many ids go in one `IN (...)` of a preview query (docs/04 §2). SQLite binds at most 999 variables per statement,
 * which is the ceiling on Android's older platform builds; 500 stays well under it, matches the batch the Room
 * repositories already use, and keeps a statement small. 175 blank threads is one chunk, 501 is two: the last, short
 * chunk is a real query and must not be dropped.
 */
internal const val PREVIEW_CHUNK = 500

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
 *
 * `TooManyFunctions` is suppressed for the reason [TelephonyMmsDataSource]
 * suppresses it, and the rule is right about the count: step 1.6a's search is
 * the eleventh query this table is asked for. Each is one statement the
 * repository needs, and splitting reads from writes would put the column names
 * of one table in two classes -- being the single place that knows them is why
 * this one exists (`02-architecture.md` §3.3). `duplicateOf` is the proof that
 * the split is not even clean: it is a read that exists for a write.
 */
@Suppress("TooManyFunctions")
internal class TelephonySmsDataSource(
    private val contentResolver: ContentResolver,
) {
    private val newestPerThread = NewestPerThread(contentResolver, Telephony.Sms.CONTENT_URI, SMS_TABLE)

    /**
     * Conversations, each with its recipients' addresses filled in.
     *
     * The thread rows carry recipient *ids*; the addresses behind them live in a
     * second table (docs/04 §2). It is read once for the whole list, because
     * reading it per thread is the N+1 query that turns an inbox of 200 threads
     * into 201 IPC round trips.
     */
    fun readConversations(): List<Conversation> {
        val conversations = contentResolver.queryConversations()
        val addresses = contentResolver.canonicalAddresses(conversations.flatMapTo(mutableSetOf()) { it.recipientIds })
        return conversations.map { conversation ->
            // mapNotNull, not a placeholder: a recipient row that has gone leaves
            // the other names in a group thread readable.
            conversation.copy(addresses = conversation.recipientIds.mapNotNull(addresses::get))
        }
    }

    /**
     * How many **received, unread** SMS each thread holds (FR-M19, step 2.5b): **one query**
     * selecting the unread inbox rows with `thread_id` as the only column, counted here. Never one
     * query per thread -- the N+1 [readConversations] is built to avoid -- and the set is small:
     * unread rows are few in any normal inbox, and far fewer than the pages the scan reads.
     *
     * `type = inbox`, so a thread's unread drafts or failed sends do not add to a number the user
     * could not explain. A provider that answers nothing is "no unread", and the row falls back
     * to the thread's own flag.
     */
    fun unreadByThread(): Map<Long, Int> =
        contentResolver
            .query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(Telephony.Sms.THREAD_ID),
                "${Telephony.Sms.READ} = ? AND ${Telephony.Sms.TYPE} = ?",
                arrayOf(UNREAD, Telephony.Sms.MESSAGE_TYPE_INBOX.toString()),
                null,
            )?.use { cursor ->
                val thread = cursor.getColumnIndexOrThrow(Telephony.Sms.THREAD_ID)
                buildMap<Long, Int> {
                    while (cursor.moveToNext()) merge(cursor.getLong(thread), 1, Int::plus)
                }
            }.orEmpty()

    /** Every unsent draft as `_id` to `thread_id`: one query, no body. A provider that answers nothing has none. */
    fun drafts(): Map<Long, Long> =
        contentResolver
            .query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(Telephony.Sms._ID, Telephony.Sms.THREAD_ID),
                "${Telephony.Sms.TYPE} = ?",
                arrayOf(Telephony.Sms.MESSAGE_TYPE_DRAFT.toString()),
                null,
            )?.use { it.readIdToThread() }
            .orEmpty()

    /** For each of [threadIds] its newest message as (`_id`, date), by [plainNewestByDate]. */
    fun datesIn(threadIds: List<Long>): Map<Long, Pair<Long, Long>> =
        contentResolver.plainNewestByDate(Telephony.Sms.CONTENT_URI, threadIds)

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

    /** The number of rows in the table; only `_id` is read, never a body. A null cursor throws: it is not "none". */
    fun count(): Int =
        checkNotNull(
            contentResolver.query(Telephony.Sms.CONTENT_URI, arrayOf(Telephony.Sms._ID), null, null, null),
        ) { "the provider returned no cursor" }.use { it.count }

    /** The rows with `_id` above [afterId], for the scan's progress; only `_id` is read. A null cursor throws. */
    fun countAbove(afterId: Long): Int =
        checkNotNull(
            contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(Telephony.Sms._ID),
                "${Telephony.Sms._ID} > ?",
                arrayOf(afterId.toString()),
                null,
            ),
        ) { "the provider returned no cursor" }.use { it.count }

    /**
     * Up to [limit] messages with `_id` above [afterId], lowest id first, for
     * `ScanInbox`. The cap is applied while reading the cursor, not as a `LIMIT`
     * in the sort order (see [search]).
     */
    fun readPage(
        afterId: Long,
        limit: Int,
    ): List<Message> =
        contentResolver
            .query(
                Telephony.Sms.CONTENT_URI,
                MESSAGE_COLUMNS,
                "${Telephony.Sms._ID} > ?",
                arrayOf(afterId.toString()),
                "${Telephony.Sms._ID} ASC",
            )?.use { it.readMessages(limit) }
            .orEmpty()

    /**
     * The messages whose body or sender contains [query], or that came from one
     * of [numbers], newest first, at most [limit] of them (FR-M11, docs/04 §7).
     *
     * Body and address in one selection rather than two queries: `address` is
     * where a DLT header like `AX-HDFCBK-T` lives, so for an Indian inbox it is
     * as much a part of what the user remembers about a message as the body is.
     *
     * [numbers] are the contacts the query names, and they are ORed onto the
     * same selection for the same reason -- one row that matches two ways is one
     * result, where two queries concatenated would show the user the same
     * message twice. Each becomes a `LIKE` on the tail of `address` rather than
     * an `=`, because the two providers disagree about how to write a phone
     * number; `addressSuffixPatterns` is where that is argued, and ADR-0010 is
     * what it costs.
     *
     * The selection is therefore built and not a constant, which is new here --
     * every other statement in this class is fixed text with `?` in it. It stays
     * safe because the only thing concatenated is the fixed clause
     * [ADDRESS_SUFFIX_CLAUSE], once per pattern: the patterns themselves are
     * bound arguments like any other.
     *
     * The cap is applied while **reading the cursor** and not as a `LIMIT`
     * smuggled into the sort order. A provider is free to quote or reject what
     * it is handed as `sortOrder`, and the ones that accept the trick are not
     * the ones a bug here would be found on; stopping after [limit] rows costs
     * one comparison per row and works everywhere, because a cursor fills its
     * window lazily.
     */
    fun search(
        query: String,
        numbers: List<String>,
        limit: Int,
    ): List<Message> {
        val pattern = likeContains(query)
        val suffixes = addressSuffixPatterns(numbers)
        return contentResolver
            .query(
                Telephony.Sms.CONTENT_URI,
                MESSAGE_COLUMNS,
                SEARCH_SELECTION + ADDRESS_SUFFIX_CLAUSE.repeat(suffixes.size),
                (listOf(pattern, pattern) + suffixes).toTypedArray(),
                "${Telephony.Sms.DATE} DESC",
            )?.use { it.readMessages(limit) }
            .orEmpty()
    }

    /**
     * Writes the row and returns the `_id` the provider gave it, or null if it
     * refused.
     *
     * Neither `_id` nor `thread_id` is sent: the provider assigns both, and
     * threading in particular is its decision -- it owns the canonical-address
     * table that decides which conversation an address belongs to.
     */
    fun insert(sms: IncomingSms): Long? =
        contentResolver
            .insert(Telephony.Sms.Inbox.CONTENT_URI, sms.toContentValues())
            .id()

    /**
     * Writes [batch] as it is, in **one `applyBatch`**, and returns the `_id` of each row in order (step 2.7b). The
     * provider assigns the thread. A refusal throws (`OperationApplicationException`, `SecurityException`): nothing
     * is invented, and the rows written before it stay, which the import's de-duplication is built to recover from.
     */
    fun insertBatch(batch: List<ImportedSms>): List<Long> {
        val operations =
            ArrayList(
                batch.map {
                    ContentProviderOperation
                        .newInsert(
                            Telephony.Sms.CONTENT_URI,
                        ).withValues(it.toContentValues())
                        .build()
                },
            )
        return contentResolver.applyBatch(SMS_AUTHORITY, operations).map {
            checkNotNull(it.uri.id()) { "the provider returned no row for an inserted message" }
        }
    }

    /** The rows with these ids, in id order. */
    fun readMessages(ids: List<Long>): List<Message> =
        if (ids.isEmpty()) {
            emptyList()
        } else {
            contentResolver
                .query(
                    Telephony.Sms.CONTENT_URI,
                    MESSAGE_COLUMNS,
                    "${Telephony.Sms._ID} IN (${ids.placeholders()})",
                    ids.asArguments(),
                    "${Telephony.Sms._ID} ASC",
                )?.use { it.readMessages() }
                .orEmpty()
        }

    /**
     * Writes the message the user composed into the outbox and returns its
     * `_id`, or null if the provider refused it.
     *
     * `Sms.Outbox.CONTENT_URI` rather than `Sms.CONTENT_URI` with an explicit
     * `type`: the provider sets `type` from the table the URI names, which is
     * the same reason [insert] uses `Sms.Inbox.CONTENT_URI`. One documented
     * column fewer to send also matters on the MIUI builds that reject unknown
     * columns on insert (docs/04 §2).
     */
    fun insert(sms: OutgoingSms): Long? =
        contentResolver
            .insert(Telephony.Sms.Outbox.CONTENT_URI, sms.toContentValues())
            .id()

    /**
     * One row by `_id`, or null if there is none.
     *
     * Used to read back what the provider assigned after an insert, and -- from
     * 1.4c -- to answer a status report, which arrives with an id and nothing
     * else: the conversation a failed send belongs to, and what a retry is
     * going to send again (`02-architecture.md` §4.2).
     */
    fun readMessage(messageId: Long): Message? =
        contentResolver
            .query(ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, messageId), MESSAGE_COLUMNS, null, null, null)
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
     * Removes every SMS of one thread, and returns how many rows went
     * (FR-M10, step 1.6c).
     *
     * `thread_id = ?` and nothing else in the selection: no box, no read flag,
     * no date. The user asked for the conversation, which is every row in it --
     * a failed send and a message still in the outbox included. Filtering on
     * `type` would leave rows the conversation screen draws and the inbox
     * counts, so the thread would come back half-deleted, which looks exactly
     * like a delete that did not work.
     *
     * The MMS half is [TelephonyMmsDataSource.deleteThread], and the two are
     * deliberately not one method, for the reason the two `markThreadRead`s are
     * not: different tables, different column names, and this class is the only
     * place that knows these ones (docs/02 §3.3).
     */
    fun deleteThread(threadId: Long): Int =
        contentResolver.delete(
            Telephony.Sms.CONTENT_URI,
            "${Telephony.Sms.THREAD_ID} = ?",
            arrayOf(threadId.toString()),
        )

    /**
     * Records a send outcome against one row, and returns how many rows changed.
     *
     * Which column each outcome touches is decided here, because column names
     * live in this class and nowhere else (docs/02 §3.3). `_id = ?` and nothing
     * else: every part of a multipart message reports separately and several
     * messages can be in flight at once, so anything wider would mark a message
     * sent that nothing sent.
     *
     * A success carries a guard with it, in the `WHERE` rather than in a read
     * beforehand: `_id = ? AND type != 5`. The parts report in any order, so
     * "mark it sent once the last part is out" would otherwise claim a message
     * was sent when an earlier part had already failed. As one statement there
     * is no read-modify-write and no window between the two
     * (`02-architecture.md` §4.2). [SendOutcome.Delivered] carries the same
     * guard on `status`, for the same reason on the other column.
     */
    fun recordSendOutcome(
        messageId: Long,
        outcome: SendOutcome,
    ): Int {
        val guard = outcome.guard()
        return contentResolver.update(
            Telephony.Sms.CONTENT_URI,
            outcome.toContentValues(),
            "${Telephony.Sms._ID} = ?" + guard?.let { " AND ${it.first} != ?" }.orEmpty(),
            listOfNotNull(messageId.toString(), guard?.second?.toString()).toTypedArray(),
        )
    }

    /**
     * Shared by the thread query, the read-back after an insert, the duplicate
     * check and the search.
     *
     * @param limit how many rows to take before giving up on the rest. Applied
     *   while reading the cursor rather than as a `LIMIT` smuggled into the sort
     *   order, which a provider may quote or reject. The default reads the
     *   cursor out, which is what a thread read wants: a conversation is as long
     *   as it is.
     */
    private fun Cursor.readMessages(limit: Int = Int.MAX_VALUE): List<Message> {
        val id = getColumnIndexOrThrow(Telephony.Sms._ID)
        val thread = getColumnIndexOrThrow(Telephony.Sms.THREAD_ID)
        val address = getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
        val body = getColumnIndexOrThrow(Telephony.Sms.BODY)
        val date = getColumnIndexOrThrow(Telephony.Sms.DATE)
        val sent = getColumnIndexOrThrow(Telephony.Sms.DATE_SENT)
        val type = getColumnIndexOrThrow(Telephony.Sms.TYPE)
        val read = getColumnIndexOrThrow(Telephony.Sms.READ)
        val subId = getColumnIndexOrThrow(Telephony.Sms.SUBSCRIPTION_ID)
        val status = getColumnIndexOrThrow(Telephony.Sms.STATUS)
        return buildList {
            while (size < limit && moveToNext()) {
                add(
                    Message(
                        id = getLong(id),
                        threadId = getLong(thread),
                        address = getString(address).orEmpty(),
                        body = getString(body).orEmpty(),
                        timestamp = getLong(date),
                        sentAt = sentAtOf(sent),
                        box = getInt(type).toMessageBox(),
                        isRead = getInt(read) != 0,
                        subscriptionId = getInt(subId),
                        delivery = deliveryStatusAt(status),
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
        const val ALREADY_READ = "1"
        const val UNSEEN = "0"

        /** `error_code` 0 is the provider's "nothing went wrong". */
        const val NO_ERROR = 0

        /**
         * What a search matches on (step 1.6a): what the message says, and who
         * it is from. `ESCAPE` on both, or a query containing `%` matches the
         * whole inbox -- see `likeContains`.
         */
        val SEARCH_SELECTION =
            "${Telephony.Sms.BODY} LIKE ?$LIKE_ESCAPE_CLAUSE OR " +
                "${Telephony.Sms.ADDRESS} LIKE ?$LIKE_ESCAPE_CLAUSE"

        /**
         * One saved contact's number, ORed onto [SEARCH_SELECTION] (step 1.6b).
         *
         * No `ESCAPE` after it, alone among the `LIKE`s in this app, because the
         * pattern bound to it is a `%` and ten digits and has nothing in it to
         * escape -- `addressSuffixPatterns` says why that is true by
         * construction rather than by luck.
         *
         * A trailing wildcard, so SQLite cannot use an index on `address` for
         * it. Neither could it for the two clauses above, which are
         * `%...%`: this adds comparisons to a scan that was already happening,
         * and the number of them is why the caller caps how many numbers arrive
         * (ADR-0010).
         */
        val ADDRESS_SUFFIX_CLAUSE = " OR ${Telephony.Sms.ADDRESS} LIKE ?"

        val DUPLICATE_SELECTION =
            "${Telephony.Sms.ADDRESS} = ? AND ${Telephony.Sms.BODY} = ? AND " +
                "${Telephony.Sms.DATE_SENT} >= ? AND ${Telephony.Sms.DATE_SENT} <= ? AND " +
                "${Telephony.Sms.DATE} >= ?"

        val MESSAGE_COLUMNS =
            arrayOf(
                Telephony.Sms._ID,
                Telephony.Sms.THREAD_ID,
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE,
                // The sender's network's claim about when it was sent, which
                // FR-M20 shows beside `date` and 1.3a's duplicate check has
                // only ever used in a `WHERE` (step 1.7a).
                Telephony.Sms.DATE_SENT,
                Telephony.Sms.TYPE,
                Telephony.Sms.READ,
                Telephony.Sms.SUBSCRIPTION_ID,
                Telephony.Sms.STATUS,
            )

        /**
         * The `status` column as a [DeliveryStatus].
         *
         * Read by range, not by equality, and that is not defensiveness: the
         * column holds a 3GPP TS 23.040 TP-Status, and `STATUS_COMPLETE`,
         * `STATUS_PENDING` and `STATUS_FAILED` are the first value of three
         * ranges rather than the only values in them. The platform writes the
         * raw status when another app sends a message, `SmsStatusReceiver` maps
         * the same ranges on the way in, and both have to agree.
         *
         * A null column reads as [DeliveryStatus.NONE], which is the one case
         * worth stating: `getInt` on a null returns 0, and 0 is
         * `STATUS_COMPLETE`, so the obvious reading would put "Delivered" under
         * every message that never asked for a report -- the whole inbox
         * included.
         */

        fun Cursor.deliveryStatusAt(column: Int): DeliveryStatus =
            if (isNull(column)) DeliveryStatus.NONE else getInt(column).toDeliveryStatus()

        /**
         * The `date_sent` column as a time, or null where the column says
         * nothing (step 1.7a).
         *
         * Three different things read as "nothing" and all three are ordinary:
         * the column is null (the carrier sent no timestamp), it is 0 (the
         * platform's own placeholder, and what `Cursor.getLong` returns for a
         * null anyway), or the row is a message this phone composed, for which
         * `OutgoingSms` deliberately writes no `date_sent` at all.
         *
         * Zero is folded in with null rather than passed up, because the one
         * thing a details screen must not do is render it: 0 formats as
         * 1 January 1970 and a screen that prints it has invented a fact
         * (TC-DET-01). Negative is treated the same way -- a clock before the
         * epoch is a broken column, not a time.
         */
        fun Cursor.sentAtOf(column: Int): Long? = if (isNull(column)) null else getLong(column).takeIf { it > 0 }

        fun Int.toDeliveryStatus(): DeliveryStatus =
            when {
                this < Telephony.Sms.STATUS_COMPLETE -> DeliveryStatus.NONE
                this < Telephony.Sms.STATUS_PENDING -> DeliveryStatus.DELIVERED
                this < Telephony.Sms.STATUS_FAILED -> DeliveryStatus.PENDING
                else -> DeliveryStatus.NOT_DELIVERED
            }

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

        /** History, as it was: its own date, box and read state, and seen, so a restore does not light up the
         * badges. */
        fun ImportedSms.toContentValues() =
            ContentValues().apply {
                put(Telephony.Sms.ADDRESS, address)
                put(Telephony.Sms.BODY, body)
                put(Telephony.Sms.DATE, date)
                dateSent?.let { put(Telephony.Sms.DATE_SENT, it) }
                put(Telephony.Sms.TYPE, box.toProviderType())
                put(Telephony.Sms.READ, if (isRead) 1 else 0)
                put(Telephony.Sms.SEEN, 1)
                if (subscriptionId != Message.UNKNOWN_SUBSCRIPTION) put(Telephony.Sms.SUBSCRIPTION_ID, subscriptionId)
            }

        fun MessageBox.toProviderType(): Int =
            when (this) {
                MessageBox.INBOX -> Telephony.Sms.MESSAGE_TYPE_INBOX
                MessageBox.SENT -> Telephony.Sms.MESSAGE_TYPE_SENT
                MessageBox.DRAFT -> Telephony.Sms.MESSAGE_TYPE_DRAFT
                MessageBox.OUTBOX -> Telephony.Sms.MESSAGE_TYPE_OUTBOX
                MessageBox.FAILED -> Telephony.Sms.MESSAGE_TYPE_FAILED
                MessageBox.QUEUED -> Telephony.Sms.MESSAGE_TYPE_QUEUED
                MessageBox.UNKNOWN -> error("a message of an unknown box cannot be written")
            }

        private const val SMS_AUTHORITY = "sms"

        fun OutgoingSms.toContentValues() =
            ContentValues().apply {
                put(Telephony.Sms.ADDRESS, address)
                put(Telephony.Sms.BODY, body)
                put(Telephony.Sms.DATE, createdAt)
                // Read and seen on the way in: the user wrote it, so there is
                // nothing to tell them about. An unread outgoing row would put
                // its own thread in bold (docs/04 §2).
                put(Telephony.Sms.READ, 1)
                put(Telephony.Sms.SEEN, 1)
                put(Telephony.Sms.SUBSCRIPTION_ID, subscriptionId)
                // `date_sent` is deliberately absent. It is the network's claim
                // about when a message was sent, nothing has sent this one, and
                // the de-duplication check for incoming messages reads it.
            }

        fun SendOutcome.toContentValues() =
            ContentValues().apply {
                when (this@toContentValues) {
                    SendOutcome.Sent -> {
                        put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT)
                        // A retry that succeeds would otherwise keep the old
                        // error on the row, and the UI offers Retry off exactly
                        // that (docs/02 §4.2).
                        put(Telephony.Sms.ERROR_CODE, NO_ERROR)
                    }

                    is SendOutcome.Failed -> {
                        put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_FAILED)
                        put(Telephony.Sms.ERROR_CODE, errorCode)
                    }

                    is SendOutcome.Sending -> {
                        put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_OUTBOX)
                        put(Telephony.Sms.DATE, this@toContentValues.at)
                        // Cleared, or the Retry button the UI draws from this
                        // would still be there while the message is in flight.
                        put(Telephony.Sms.ERROR_CODE, NO_ERROR)
                    }

                    // `type` is untouched by both of these: the message did
                    // leave the phone, whatever the report says about its
                    // arrival.
                    SendOutcome.Delivered -> {
                        put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_COMPLETE)
                    }

                    SendOutcome.NotDelivered -> {
                        put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_FAILED)
                    }
                }
            }

        /**
         * The `_id` the provider put in the URI it returned from an insert, or
         * null if it returned nothing usable.
         *
         * Callers get an id rather than a `Uri` so that provider URIs stay in
         * this class, for the same reason column names do (docs/02 §3.3).
         */
        fun Uri?.id(): Long? = this?.lastPathSegment?.toLongOrNull()

        /**
         * The column this outcome must not overwrite, and the value that means
         * "already failed" -- or null for an outcome that always wins.
         *
         * Only the two optimistic outcomes have one. A failure is written
         * unconditionally: one part that did not go out means the message did
         * not go out, whichever part reports first.
         */
        fun SendOutcome.guard(): Pair<String, Int>? =
            when (this) {
                SendOutcome.Sent -> Telephony.Sms.TYPE to Telephony.Sms.MESSAGE_TYPE_FAILED
                SendOutcome.Delivered -> Telephony.Sms.STATUS to Telephony.Sms.STATUS_FAILED
                is SendOutcome.Failed, SendOutcome.NotDelivered, is SendOutcome.Sending -> null
            }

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

    /**
     * Removes the SMS named, and returns how many rows went (FR-M18, 1.7d).
     *
     * `_id IN (...)` with a placeholder per id. The ids come from a selection
     * the user made in a list this app drew, so they are `Long`s and not text;
     * they go in as placeholders anyway, because a selection assembled by hand
     * is the habit that eventually meets a value that is not a number.
     *
     * An empty list is answered without asking the provider: `IN ()` is a
     * syntax error, not an empty match, so the guard is the behaviour and not a
     * shortcut.
     */
    fun deleteMessages(ids: List<Long>): Int {
        if (ids.isEmpty()) return 0
        return contentResolver.delete(
            Telephony.Sms.CONTENT_URI,
            "${Telephony.Sms._ID} IN (${ids.placeholders()})",
            ids.asArguments(),
        )
    }

    /**
     * Marks the SMS named read and seen, and returns how many rows changed.
     *
     * Both flags, as [markThreadRead] sets both and for the same reason. The
     * `read = 0` filter is also [markThreadRead]'s: a no-op update still
     * notifies the `ContentObserver`, so re-marking a message that is already
     * read would re-run every open query for nothing.
     */
    fun markRead(ids: List<Long>): Int {
        if (ids.isEmpty()) return 0
        val values =
            ContentValues().apply {
                put(Telephony.Sms.READ, 1)
                put(Telephony.Sms.SEEN, 1)
            }
        return contentResolver.update(
            Telephony.Sms.CONTENT_URI,
            values,
            "${Telephony.Sms._ID} IN (${ids.placeholders()}) AND ${Telephony.Sms.READ} = ?",
            ids.asArguments() + UNREAD,
        )
    }

    /**
     * Marks the SMS named **unread**, and returns how many rows changed (FR-M10, step 2.35).
     *
     * `read` only -- `seen` stays as it is, so the platform does not announce the message again. The
     * `read = 1` filter is [markRead]'s mirror: a no-op update still notifies the `ContentObserver`.
     */
    fun markUnread(ids: List<Long>): Int {
        if (ids.isEmpty()) return 0
        return contentResolver.update(
            Telephony.Sms.CONTENT_URI,
            ContentValues().apply { put(Telephony.Sms.READ, 0) },
            "${Telephony.Sms._ID} IN (${ids.placeholders()}) AND ${Telephony.Sms.READ} = ?",
            ids.asArguments() + ALREADY_READ,
        )
    }

    /**
     * The newest **received** SMS of [threadId] as (`_id`, date in milliseconds), or null: `type = inbox`, so a
     * sent message, a draft or a failed send is never the one marked unread. A null cursor throws, as above.
     */
    fun latestReceivedStamp(threadId: Long): Pair<Long, Long>? {
        val cursor =
            checkNotNull(
                contentResolver.query(
                    Telephony.Sms.CONTENT_URI,
                    arrayOf(Telephony.Sms._ID, Telephony.Sms.DATE),
                    "${Telephony.Sms.THREAD_ID} = ? AND ${Telephony.Sms.TYPE} = ?",
                    arrayOf(threadId.toString(), Telephony.Sms.MESSAGE_TYPE_INBOX.toString()),
                    "${Telephony.Sms.DATE} DESC",
                ),
            ) { "the provider returned no cursor" }
        return cursor.use {
            if (it.moveToFirst()) it.getLong(0) to it.getLong(1) else null
        }
    }

    /**
     * Marks every unread SMS read and seen -- *Mark everything read* (TC-SEL-03).
     *
     * No thread in the selection, so this is the one write here that is not
     * about a thread or a row: `read = 0` is the whole of it. One statement
     * rather than one per thread, so there is no list for a message arriving
     * mid-sweep to be missing from.
     */
    fun markAllRead(): Int {
        val values =
            ContentValues().apply {
                put(Telephony.Sms.READ, 1)
                put(Telephony.Sms.SEEN, 1)
            }
        return contentResolver.update(
            Telephony.Sms.CONTENT_URI,
            values,
            "${Telephony.Sms.READ} = ?",
            arrayOf(UNREAD),
        )
    }

    /**
     * Which of [ids] are in the table (reconcile, ADR-0019). **A null cursor is a
     * failure and not an empty answer**: the provider returns null when it cannot
     * serve the query, and reading that as "none exist" would have reconcile
     * delete every label.
     */
    fun existingIds(ids: List<Long>): Set<Long> {
        if (ids.isEmpty()) return emptySet()
        val cursor =
            checkNotNull(
                contentResolver.query(
                    Telephony.Sms.CONTENT_URI,
                    arrayOf(Telephony.Sms._ID),
                    "${Telephony.Sms._ID} IN (${ids.placeholders()})",
                    ids.asArguments(),
                    null,
                ),
            ) { "the provider returned no cursor" }
        return cursor.use {
            buildSet { while (it.moveToNext()) add(it.getLong(0)) }
        }
    }

    /** The newest message of [threadId] as (`_id`, date in milliseconds), or null; null cursor throws, as above. */
    fun latestStamp(threadId: Long): Pair<Long, Long>? {
        val cursor =
            checkNotNull(
                contentResolver.query(
                    Telephony.Sms.CONTENT_URI,
                    arrayOf(Telephony.Sms._ID, Telephony.Sms.DATE),
                    "${Telephony.Sms.THREAD_ID} = ?",
                    arrayOf(threadId.toString()),
                    "${Telephony.Sms.DATE} DESC",
                ),
            ) { "the provider returned no cursor" }
        return cursor.use {
            if (it.moveToFirst()) it.getLong(0) to it.getLong(1) * 1L else null
        }
    }

    /**
     * The thread each of [ids] is filed under now, for the restore check (step 2.8f, ADR-0034): **one row per id asked
     * about**, so the answer is bounded by the id list and not by the table, in chunks of [PREVIEW_CHUNK]. Only the id
     * and
     * the thread are selected. An id that is not there is absent from the map; a null cursor throws, as above.
     */
    fun threadIdsOf(ids: List<Long>): Map<Long, Long> {
        val threads = mutableMapOf<Long, Long>()
        for (chunk in ids.chunked(PREVIEW_CHUNK)) {
            val cursor =
                checkNotNull(
                    contentResolver.query(
                        Telephony.Sms.CONTENT_URI,
                        arrayOf(Telephony.Sms._ID, Telephony.Sms.THREAD_ID),
                        "${Telephony.Sms._ID} IN (${chunk.placeholders()})",
                        chunk.asArguments(),
                        null,
                    ),
                ) { "the provider returned no cursor" }
            cursor.use { while (it.moveToNext()) threads[it.getLong(0)] = it.getLong(1) }
        }
        return threads
    }

    /**
     * For each of [threadIds], the newest message as (`_id`, date), in as many queries as there are chunks of
     * [PREVIEW_CHUNK] ids -- never one per thread -- **chosen by newest date**, one row per thread where the provider
     * allows it ([NewestPerThread]; [queryNewestPerThread] says why not `MAX(_id)`). **No body is selected**: only the
     * thread, the row and the date, so nothing large is held and no text is read that the preview will not use. A
     * thread with no row here is absent from the map. A null cursor throws, as above.
     */
    fun newestByThread(threadIds: List<Long>): Map<Long, Pair<Long, Long>> = newestPerThread.of(threadIds)

    /**
     * The text of exactly these messages, for previews: one query per chunk of [PREVIEW_CHUNK] ids, matched on the
     * **row id** (so an older message of the same thread can never be read). A row that is gone is absent. A null
     * cursor throws.
     */
    fun bodiesOf(ids: List<Long>): Map<Long, String> {
        val bodies = mutableMapOf<Long, String>()
        for (chunk in ids.chunked(PREVIEW_CHUNK)) {
            val cursor =
                checkNotNull(
                    contentResolver.query(
                        Telephony.Sms.CONTENT_URI,
                        arrayOf(Telephony.Sms._ID, Telephony.Sms.BODY),
                        "${Telephony.Sms._ID} IN (${chunk.placeholders()})",
                        chunk.asArguments(),
                        null,
                    ),
                ) { "the provider returned no cursor" }
            cursor.use { while (it.moveToNext()) bodies[it.getLong(0)] = it.getString(1).orEmpty() }
        }
        return bodies
    }

    private fun List<Long>.placeholders() = joinToString(separator = ",") { "?" }

    private fun List<Long>.asArguments() = map { it.toString() }.toTypedArray()
}
