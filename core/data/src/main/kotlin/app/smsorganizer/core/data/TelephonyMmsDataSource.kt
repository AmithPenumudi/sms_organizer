package app.smsorganizer.core.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.Telephony
import app.smsorganizer.core.domain.MmsCounts
import app.smsorganizer.core.domain.PartRead
import app.smsorganizer.core.model.Attachment
import app.smsorganizer.core.model.ExportableMms
import app.smsorganizer.core.model.ExportablePart
import app.smsorganizer.core.model.IncomingMms
import app.smsorganizer.core.model.IncomingMmsNotification
import app.smsorganizer.core.model.IncomingMmsPart
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MmsAddress
import app.smsorganizer.core.model.MmsDownloadRequest
import app.smsorganizer.core.model.MmsWaiting
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.InputStream

/**
 * All reads of `content://mms` and the two tables under it, and the only class
 * that knows their column names (`02-architecture.md` §3.3).
 *
 * An MMS is three tables where an SMS is one (`04-data-storage.md` §2), and this
 * class exists because of the joins and conversions nothing else should have to
 * know about:
 *
 * - **The body is not on the message row.** It is in `content://mms/part`, as one
 *   row per slide, next to the attachments and next to the SMIL layout part that
 *   is neither.
 * - **`date` is in seconds** while `content://sms.date` is in milliseconds. Read
 *   raw, every MMS is dated 1970 and sorts to the top of its thread. Normalised
 *   here, which is where §2 says it belongs, so nothing above this line has to
 *   remember which table a timestamp came from. That is TC-READ-05.
 * - **The sender is in a third table.** `content://mms/{id}/addr` holds one row
 *   per party with a `type` saying which is which (137 from, 151 to), and which
 *   one is "the other party" depends on the direction the message went.
 *
 * Writing one adds a fourth thing nothing else should have to know (step
 * 1.5c-ii): **the message row has no address**, so the provider cannot work out
 * which conversation it belongs to and has to be asked, through
 * `Telephony.Threads.getOrCreateThreadId`. That is the only reason this class
 * holds a `Context`.
 *
 * Sending an MMS is not in v1 at all (FR-M5): these writes are for a message the
 * carrier sent us and `SmsManager` has downloaded.
 *
 * Every method blocks, as [TelephonySmsDataSource]'s do: being off the main
 * thread is the repository's job.
 *
 * `TooManyFunctions` is suppressed rather than obeyed, and the rule is right
 * about the count. Splitting the reads from the writes would put the column
 * names of three tables in two places, or in a third shared one -- and being the
 * single place that knows them is the whole reason this class exists
 * (`02-architecture.md` §3.3). Most of what the count sees is one private cursor
 * or mapping helper per table, which is the shape of the problem rather than an
 * accident of this file.
 */
@Suppress("TooManyFunctions")
internal class TelephonyMmsDataSource(
    private val context: Context,
) {
    private val contentResolver: ContentResolver = context.contentResolver

    /**
     * How many received, unread MMS each thread holds: the other half of
     * [TelephonySmsDataSource.unreadByThread], by the same one-query-counted-here shape. A message
     * still waiting at the carrier counts: it is an unread item the user can see and act on.
     */
    fun unreadByThread(): Map<Long, Int> =
        contentResolver
            .query(
                Telephony.Mms.CONTENT_URI,
                arrayOf(Telephony.Mms.THREAD_ID),
                "${Telephony.Mms.READ} = ? AND ${Telephony.Mms.MESSAGE_BOX} = ?",
                arrayOf(UNREAD, Telephony.Mms.MESSAGE_BOX_INBOX.toString()),
                null,
            )?.use { cursor ->
                val thread = cursor.getColumnIndexOrThrow(Telephony.Mms.THREAD_ID)
                buildMap<Long, Int> {
                    while (cursor.moveToNext()) merge(cursor.getLong(thread), 1, Int::plus)
                }
            }.orEmpty()

    /**
     * One thread's MMS, in no particular order -- the repository merges them with
     * the SMS and sorts the result, because neither half can order the other.
     *
     * [fill] is what reads the parts and the addresses, and says why it reads
     * them the way it does.
     */
    fun readMessages(threadId: Long): List<Message> =
        contentResolver
            .query(
                Telephony.Mms.CONTENT_URI,
                MESSAGE_COLUMNS,
                "${Telephony.Mms.THREAD_ID} = ?",
                arrayOf(threadId.toString()),
                null,
            )?.use { it.readRows() }
            .orEmpty()
            .let(::fill)

    /**
     * Up to [limit] messages with `_id` above [afterId], lowest id first, for
     * `ScanInbox` -- every row, waiting notifications included, because the
     * caller's checkpoint has to move past the ones it does not label.
     *
     * The cap is applied while reading the cursor, not as a `LIMIT` in the sort
     * order (see `search`).
     */
    fun readPage(
        afterId: Long,
        limit: Int,
    ): List<Message> =
        contentResolver
            .query(
                Telephony.Mms.CONTENT_URI,
                MESSAGE_COLUMNS,
                "${Telephony.Mms._ID} > ?",
                arrayOf(afterId.toString()),
                "${Telephony.Mms._ID} ASC",
            )?.use { it.readRows(limit) }
            .orEmpty()
            .let(::fill)

    /**
     * The messages whose **text** contains [query], at most [limit] of them
     * (FR-M11, step 1.6a).
     *
     * An MMS has no body column: its text is one or more part rows, so the
     * search runs on the part table and the ids it finds are read back as
     * messages (docs/04 §2, §7). Matching parts of one message collapse into one
     * result, because the user searched for a message and not for a slide.
     *
     * Only `text/plain` parts. Every MMS a phone builds also carries a
     * `application/smil` part, which is the slideshow's layout document -- and it
     * is full of words like `region`, `par` and `img`, so searching it would
     * answer a perfectly ordinary query with every photo the user has ever been
     * sent.
     *
     * **Not by sender.** An MMS row carries no address: the sender is in a third
     * table reachable only as `content://mms/{id}/addr`, one message at a time,
     * so there is nothing to put a `LIKE` on (docs/04 §7 says what that costs
     * and what would fix it).
     */
    fun search(
        query: String,
        limit: Int,
    ): List<Message> {
        val ids =
            contentResolver
                .query(
                    PART_URI,
                    arrayOf(Telephony.Mms.Part.MSG_ID),
                    PART_SEARCH_SELECTION,
                    arrayOf(TEXT_PLAIN, likeContains(query)),
                    // The part table has no date: a part belongs to a message
                    // and the message is what has one. `mid` descending is the
                    // closest thing available, and it is a good one -- the
                    // provider hands out `_id` in the order messages arrive --
                    // so a capped search keeps the latest conversations rather
                    // than an arbitrary 200.
                    "${Telephony.Mms.Part.MSG_ID} DESC",
                )?.use { cursor -> cursor.readMessageIds(limit) }
                .orEmpty()
        if (ids.isEmpty()) return emptyList()

        val placeholders = ids.joinToString(separator = ",") { "?" }
        return contentResolver
            .query(
                Telephony.Mms.CONTENT_URI,
                MESSAGE_COLUMNS,
                "${Telephony.Mms._ID} IN ($placeholders)",
                ids.map { it.toString() }.toTypedArray(),
                null,
            )?.use { it.readRows() }
            .orEmpty()
            .let(::fill)
    }

    /**
     * Rows turned into messages: their parts in **one** query, their addresses
     * one each.
     *
     * The parts of every message come back together because a thread of photos
     * is exactly where an N+1 read costs the most, and the part table takes a
     * `mid IN (...)` the way any table does. The addresses cannot be read that
     * way -- the provider offers no table-wide addr uri -- so those are one
     * query per message, which is the price of knowing who sent which message in
     * a group thread.
     */
    private fun fill(rows: List<MmsRow>): List<Message> {
        if (rows.isEmpty()) return emptyList()

        val parts = readParts(rows.map { it.id })
        return rows.map { row -> row.toMessage(parts[row.id].orEmpty(), readAddress(row)) }
    }

    /**
     * One message by `_id`, with its parts and its address, or null if the row
     * is not there.
     *
     * Used to read back what the provider assigned after an insert: `_id` and
     * `thread_id` are its to choose, and the id is what every later write and
     * the notification need.
     */
    fun readMessage(messageId: Long): Message? {
        val row =
            contentResolver
                .query(
                    ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, messageId),
                    MESSAGE_COLUMNS,
                    null,
                    null,
                    null,
                )?.use { it.readRows().firstOrNull() }
                ?: return null
        return row.toMessage(readParts(listOf(row.id))[row.id].orEmpty(), readAddress(row))
    }

    /**
     * The row this download would duplicate, or null if we have not got it.
     *
     * Matched on the carrier's own `Message-ID` and nothing else. An SMS has to
     * be matched on sender, body and time together because it carries no
     * identifier (docs/02 §4.1); a downloaded MMS carries one, so the check is
     * exact instead of a window. A message with no `Message-ID` has nothing to
     * match on and is treated as new: showing a photo twice is a far smaller
     * failure than deciding two unrelated messages are the same one.
     */
    fun duplicateOf(mms: IncomingMms): Message? =
        mms.messageId?.let { messageId ->
            contentResolver
                .query(
                    Telephony.Mms.CONTENT_URI,
                    MESSAGE_COLUMNS,
                    "${Telephony.Mms.MESSAGE_ID} = ?",
                    arrayOf(messageId),
                    null,
                )?.use { it.readRows().firstOrNull() }
                ?.let { row -> readMessage(row.id) }
        }

    /**
     * Writes the message, its parts and its addresses, and returns the `_id` the
     * provider gave the message -- or null if it refused the row.
     *
     * A thread lookup and then three inserts, in this order because each needs
     * the one before it: the conversation has to exist before the message row
     * can name it, and the message has to exist before a part or an address can
     * hang off it. `getOrCreateThreadId` is the only way an MMS gets a
     * `thread_id` at all, since its row carries no address for the provider to
     * thread on.
     *
     * It **throws** where the provider cannot allocate a conversation, and that
     * is left to propagate: a message with no thread is a message no screen in
     * this app can reach, so there is nothing to be gained by storing it, and
     * the exception says more about why than a null would.
     *
     * Not transactional, because the provider offers nothing that would make it
     * so. A failure part-way leaves the message in the thread without the rest
     * of itself, which is why it is reported rather than swallowed: the
     * alternative is a photo that silently never appears.
     */
    fun insert(
        mms: IncomingMms,
        from: String,
    ): Long? {
        val threadId = Telephony.Threads.getOrCreateThreadId(context, mms.threadRecipients(from))
        val messageId = contentResolver.insert(Telephony.Mms.CONTENT_URI, mms.toContentValues(threadId)).id()
        return messageId?.also { id ->
            writeParts(id, mms.parts)
            writeAddresses(id, from, mms.to)
        }
    }

    /**
     * Writes the row that stands for a message the carrier has announced and
     * nothing has fetched: `m_type = 130` and the push's own fields (docs/04 §2,
     * step 1.5d-i), plus one address row so the thread has a sender.
     *
     * The same thread lookup as [insert] and for the same reason, and the same
     * `null` when the provider refuses the row. No parts: there is no body.
     */
    fun insert(notification: IncomingMmsNotification): Long? {
        val threadId = Telephony.Threads.getOrCreateThreadId(context, setOf(notification.from))
        val messageId =
            contentResolver.insert(Telephony.Mms.CONTENT_URI, notification.toContentValues(threadId)).id()
        return messageId?.also { id ->
            contentResolver.insert(addressUri(id), addressValues(notification.from, ADDRESS_TYPE_FROM))
        }
    }

    /**
     * The row this push would duplicate, or null if there is none.
     *
     * Matched on the carrier's `tr_id`, which is the only identifier a
     * notification carries. It deliberately does **not** also require
     * `m_type = 130`: a push redelivered after the download already finished
     * should find the *downloaded* message and be recognised as old news, and
     * that row carries the same transaction id (docs/04 §2). What the caller
     * does with the two cases differs -- one is still waiting, the other is
     * here -- and [Message.waiting] is what says which.
     */
    fun duplicateOf(notification: IncomingMmsNotification): Message? =
        contentResolver
            .query(
                Telephony.Mms.CONTENT_URI,
                MESSAGE_COLUMNS,
                "${Telephony.Mms.TRANSACTION_ID} = ?",
                arrayOf(notification.transactionId),
                null,
            )?.use { it.readRows().firstOrNull() }
            ?.let { row -> readMessage(row.id) }

    /**
     * Who a message says it is from, straight out of the address table.
     *
     * The one thing a downloaded message needs from the notification row it
     * replaces: `From` is optional in a retrieve-conf, and the push that
     * preceded it almost always had one (step 1.5d-i). Cheaper than reading the
     * whole message back, and it is all the caller wants.
     */
    fun senderOf(messageId: Long): String? =
        contentResolver
            .query(addressUri(messageId), ADDRESS_COLUMNS, null, null, null)
            ?.use { cursor -> cursor.readAddresses() }
            ?.firstOrNull { it.type == ADDRESS_TYPE_FROM }
            ?.address

    /**
     * Records that a fetch failed, on the row that stands for the message.
     *
     * `retr_st` gets the spec's **transient** failure value: a retry is the
     * point of writing it at all (TC-MMS-03), and a permanent one would be a
     * claim about the carrier this app cannot make from a result code.
     *
     * Filtered on `m_type = 130` as well as the id, and that guard is not
     * decoration: SQLite reuses a deleted row's `_id`, so by the time a late
     * download result arrives the id it carries may belong to a message that is
     * *here*. Writing a retrieve failure onto that row would turn a message the
     * user can read into one the screen offers to download again.
     *
     * @return how many rows changed: 0 when the row is gone or is not a
     *   notification.
     */
    fun recordDownloadFailure(messageId: Long): Int =
        contentResolver.update(
            Telephony.Mms.CONTENT_URI,
            ContentValues().apply { put(Telephony.Mms.RETRIEVE_STATUS, RETRIEVE_STATUS_ERROR) },
            "${Telephony.Mms._ID} = ? AND ${Telephony.Mms.MESSAGE_TYPE} = ?",
            arrayOf(messageId.toString(), MESSAGE_TYPE_NOTIFICATION_IND.toString()),
        )

    /**
     * Forgets a recorded failure, leaving the row waiting (step 1.5d-ii).
     *
     * `putNull` rather than the spec's "Ok": a row whose fetch has been asked
     * for again has *no* retrieve status, and 0x80 would be a claim that one
     * worked. A null column reads back as 0 through `getInt`, which is below
     * the failure range and so already means "nothing has failed".
     *
     * Guarded on `m_type = 130` for the reason [recordDownloadFailure] is.
     *
     * @return how many rows changed, 0 when there was nothing waiting.
     */
    fun clearDownloadFailure(messageId: Long): Int =
        contentResolver.update(
            Telephony.Mms.CONTENT_URI,
            ContentValues().apply { putNull(Telephony.Mms.RETRIEVE_STATUS) },
            "${Telephony.Mms._ID} = ? AND ${Telephony.Mms.MESSAGE_TYPE} = ?",
            arrayOf(messageId.toString(), MESSAGE_TYPE_NOTIFICATION_IND.toString()),
        )

    /**
     * What a second attempt at this message would need, or null where there is
     * no longer a waiting row under that id (step 1.5d-ii).
     *
     * A read of its own rather than four more columns on [MESSAGE_COLUMNS]: the
     * MMSC url is of no use to anything above the data layer, and a thread read
     * runs on every provider change while this runs once, when a button is
     * tapped.
     *
     * `m_type = 130` is in the `WHERE` and not checked afterwards, so a tap
     * whose id now belongs to a message that arrived reads as null -- the same
     * guard, in the same place, as the two writes above.
     *
     * A row with no `ct_l` is null too: there is nowhere to fetch from, which
     * makes it a row no attempt can do anything with.
     */
    fun waitingMms(messageId: Long): MmsDownloadRequest? =
        contentResolver
            .query(
                Telephony.Mms.CONTENT_URI,
                WAITING_COLUMNS,
                "${Telephony.Mms._ID} = ? AND ${Telephony.Mms.MESSAGE_TYPE} = ?",
                arrayOf(messageId.toString(), MESSAGE_TYPE_NOTIFICATION_IND.toString()),
                null,
            )?.use { cursor -> cursor.readWaiting() }

    /**
     * Removes the notification row a downloaded message has replaced.
     *
     * Guarded on `m_type = 130` for the reason [recordDownloadFailure] is, and
     * here the guard is the difference between retiring a stale row and deleting
     * one of the user's messages.
     *
     * @return how many rows went, which is 0 when there was nothing to retire.
     */
    fun deleteWaiting(messageId: Long): Int =
        contentResolver.delete(
            Telephony.Mms.CONTENT_URI,
            "${Telephony.Mms._ID} = ? AND ${Telephony.Mms.MESSAGE_TYPE} = ?",
            arrayOf(messageId.toString(), MESSAGE_TYPE_NOTIFICATION_IND.toString()),
        )

    /**
     * Removes every MMS of one thread, and returns how many rows went
     * (FR-M10, step 1.6c).
     *
     * **No `m_type` guard**, unlike every other write in this class and unlike
     * [deleteWaiting] in particular. There the guard is what keeps a stale id
     * from deleting one of the user's messages; here the user asked for the
     * whole conversation, so a message that arrived (132) and one still at the
     * carrier (130) both go. A guard would leave the waiting rows behind, and a
     * waiting row is a thread in the inbox with a bold line in it -- the thread
     * the user just deleted, back with a message they cannot read.
     *
     * The part rows and the address rows are **not** deleted here, and that is
     * not an omission. They belong to the message above them -- they are
     * inserted under its own uri (docs/04 §2) -- and AOSP's provider deletes
     * them with it, along with the files behind `part._data`, which no app but
     * the provider can open or remove. So the delete is sent to `content://mms`,
     * the table those files hang off, rather than to the `mms-sms` union view:
     * which uri is asked is the only influence this app has over a deleted
     * photo's bytes on disk (docs/04 §2.1, and docs/07 §7.2 for the row that
     * confirms it on a phone).
     */
    fun deleteThread(threadId: Long): Int =
        contentResolver.delete(
            Telephony.Mms.CONTENT_URI,
            "${Telephony.Mms.THREAD_ID} = ?",
            arrayOf(threadId.toString()),
        )

    /**
     * The addresses that decide which conversation a received message is part of.
     *
     * The sender always; the other recipients only when there is more than one
     * of them. That is AOSP's own rule and it is a rule about this phone: a
     * one-to-one message names exactly one recipient and that recipient is us,
     * so threading on the pair would put a photo from a number the user has
     * texted for years into a conversation of its own. With two or more
     * recipients they are people, and the message belongs to all of them.
     *
     * This phone's own number is in that set and is not removed, because this
     * app does not read its own number: `SubscriptionInfo` carries it and
     * NFR-1 keeps it untouched. The cost is that a group thread we create holds
     * one participant too many -- recorded in docs/06 1.5c-ii, and it never
     * costs the user a message.
     */
    private fun IncomingMms.threadRecipients(from: String): Set<String> =
        buildSet {
            add(from)
            if (to.size > 1) addAll(to)
        }

    /**
     * Each part as its own row under the message, and a part with no text gets
     * its bytes written afterwards through the uri the provider hands back.
     *
     * Two writes for a photo and one for a line of text, because the provider
     * keeps text in a column and everything else in a file of its own that only
     * it may create (docs/04 §2).
     *
     * `seq` is -1 for the SMIL layout and counts from 0 for the slides, which is
     * what every other messaging app writes and what orders the slides on the
     * way back out.
     */
    private fun writeParts(
        messageId: Long,
        parts: List<IncomingMmsPart>,
    ) {
        var sequence = 0
        parts.forEach { part ->
            val position = if (part.contentType == APPLICATION_SMIL) LAYOUT_SEQUENCE else sequence++
            val uri = contentResolver.insert(partUri(messageId), part.toContentValues(position))
            if (uri != null && part.text == null) {
                contentResolver.openOutputStream(uri)?.use { it.write(part.data) }
            }
        }
    }

    /**
     * Who sent it and who it went to, one row each.
     *
     * 137 from and 151 to (docs/04 §2). The read path works out which of them is
     * "the other party" from those types, so a message stored without them has
     * no sender at all -- a bubble with no name in a group thread and an empty
     * address in the conversation list.
     */
    private fun writeAddresses(
        messageId: Long,
        from: String,
        to: List<String>,
    ) {
        val uri = addressUri(messageId)
        contentResolver.insert(uri, addressValues(from, ADDRESS_TYPE_FROM))
        to.forEach { recipient -> contentResolver.insert(uri, addressValues(recipient, ADDRESS_TYPE_TO)) }
    }

    /**
     * Sets `seen` on one MMS row and leaves `read` alone (docs/10 §4).
     *
     * Filtered on `seen = 0` for the same reason [markThreadRead] filters on
     * `read`: a no-op update still notifies the `ContentObserver`, and every
     * open query would re-run for a write that changed nothing.
     */
    fun markSeen(messageId: Long): Int =
        contentResolver.update(
            Telephony.Mms.CONTENT_URI,
            ContentValues().apply { put(Telephony.Mms.SEEN, 1) },
            "${Telephony.Mms._ID} = ? AND ${Telephony.Mms.SEEN} = ?",
            arrayOf(messageId.toString(), UNSEEN),
        )

    /**
     * Marks a thread's unread MMS read, and returns how many rows changed.
     *
     * The SMS half of this is [TelephonySmsDataSource.markThreadRead] and the two
     * are deliberately not one method: they are different tables with different
     * column names, and the thread's own unread flag -- what the inbox draws in
     * bold -- is computed by the provider from both. Marking only one leaves the
     * thread bold after the user has read it.
     *
     * Filtered on `read = 0` for the reason the SMS half is: a no-op update still
     * notifies the `ContentObserver`, and every open query re-runs for a write
     * that changed nothing. `seen` is not set here, because it is set once per
     * message by [markSeen] when we notify about it -- there is no notification
     * of ours to suppress for a message already in the thread the user is
     * reading.
     */
    fun markThreadRead(threadId: Long): Int =
        contentResolver.update(
            Telephony.Mms.CONTENT_URI,
            ContentValues().apply { put(Telephony.Mms.READ, 1) },
            "${Telephony.Mms.THREAD_ID} = ? AND ${Telephony.Mms.READ} = ?",
            arrayOf(threadId.toString(), UNREAD),
        )

    /**
     * Every part of the given messages, grouped by the message it belongs to.
     *
     * The `IN` list is built from ids this class has just read out of the
     * provider, so they are `Long`s and not user input; there is nothing to
     * escape and nothing a placeholder would protect against. They go in as
     * placeholders anyway, because a selection assembled by hand is the habit
     * that eventually meets a value that is not a number.
     */
    private fun readParts(messageIds: List<Long>): Map<Long, List<PartRow>> {
        val placeholders = messageIds.joinToString(separator = ",") { "?" }
        return contentResolver
            .query(
                PART_URI,
                PART_COLUMNS,
                "${Telephony.Mms.Part.MSG_ID} IN ($placeholders)",
                messageIds.map { it.toString() }.toTypedArray(),
                null,
            )?.use { cursor -> cursor.readParts() }
            .orEmpty()
            .groupBy { it.messageId }
    }

    /**
     * The other party's address, whichever direction the message went.
     *
     * `content://sms.address` is the other party for an incoming *and* an
     * outgoing message, and this has to read the same way or a sent MMS would be
     * attributed to `insert-address-token` -- the literal string the platform
     * writes as the sender of a message the phone sent itself.
     *
     * Null when the row is not there. A group MMS has several `to` rows and the
     * first is taken, which is all v1 does with it: showing every participant is
     * step 1.5b's job and it has the thread's recipients to do it from.
     */
    private fun readAddress(row: MmsRow): String? {
        val wanted = if (row.box == MessageBox.INBOX) ADDRESS_TYPE_FROM else ADDRESS_TYPE_TO
        return contentResolver
            .query(addressUri(row.id), ADDRESS_COLUMNS, null, null, null)
            ?.use { cursor -> cursor.readAddresses() }
            ?.firstOrNull { it.type == wanted }
            ?.address
    }

    private fun Cursor.readRows(limit: Int = Int.MAX_VALUE): List<MmsRow> {
        val id = getColumnIndexOrThrow(Telephony.Mms._ID)
        val thread = getColumnIndexOrThrow(Telephony.Mms.THREAD_ID)
        val date = getColumnIndexOrThrow(Telephony.Mms.DATE)
        val sent = getColumnIndexOrThrow(Telephony.Mms.DATE_SENT)
        val box = getColumnIndexOrThrow(Telephony.Mms.MESSAGE_BOX)
        val read = getColumnIndexOrThrow(Telephony.Mms.READ)
        val subId = getColumnIndexOrThrow(Telephony.Mms.SUBSCRIPTION_ID)
        val type = getColumnIndexOrThrow(Telephony.Mms.MESSAGE_TYPE)
        val messageSize = getColumnIndexOrThrow(Telephony.Mms.MESSAGE_SIZE)
        val expiry = getColumnIndexOrThrow(Telephony.Mms.EXPIRY)
        val retrieveStatus = getColumnIndexOrThrow(Telephony.Mms.RETRIEVE_STATUS)
        return buildList {
            while (size < limit && moveToNext()) {
                add(
                    MmsRow(
                        id = getLong(id),
                        threadId = getLong(thread),
                        // Seconds to milliseconds, once, here. TC-READ-05.
                        timestamp = getLong(date) * MILLIS_PER_SECOND,
                        // The other date column, in the same unit as the first
                        // and therefore needing the same multiplication: read
                        // raw and shown, an MMS would be dated to roughly the
                        // year 58,000 (step 1.7a, docs/04 §2). 0 is the sender's
                        // network not saying rather than a message sent in
                        // 1970, which is the same reading the SMS half of this
                        // column gets -- and the whole point of TC-DET-01.
                        sentAt = getLong(sent).takeIf { it > 0 }?.times(MILLIS_PER_SECOND),
                        box = getInt(box).toMessageBox(),
                        isRead = getInt(read) != 0,
                        subscriptionId = getInt(subId),
                        waiting =
                            if (getInt(type) == MESSAGE_TYPE_NOTIFICATION_IND) {
                                MmsWaiting(
                                    // By range and not by equality: the spec's
                                    // named values are the first of each range
                                    // (docs/04 §2), the same reading the SMS
                                    // `status` column needs. A null column reads
                                    // as 0 through `getInt`, which is "nothing
                                    // has failed" and is the right answer.
                                    failed = getInt(retrieveStatus) >= RETRIEVE_STATUS_ERROR,
                                    sizeBytes = getLong(messageSize),
                                    // Seconds, like `date`. 0 is the carrier not
                                    // saying, not an expiry in 1970.
                                    expiresAt = getLong(expiry).takeIf { it > 0 }?.times(MILLIS_PER_SECOND),
                                )
                            } else {
                                null
                            },
                    ),
                )
            }
        }
    }

    /**
     * The one row [waitingMms] asked for, or null when the query found none.
     *
     * The expiry is seconds here as everywhere in this table, and 0 is the
     * carrier not saying rather than an expiry in 1970 -- the same reading
     * [readRows] does of the same column.
     */
    private fun Cursor.readWaiting(): MmsDownloadRequest? {
        if (!moveToNext()) return null

        val contentLocation = getString(getColumnIndexOrThrow(Telephony.Mms.CONTENT_LOCATION)).orEmpty()

        // A row with no `ct_l` is not something a download can be asked for:
        // the url is the only thing a notification is for, and there is nowhere
        // to fetch from without it.
        return if (contentLocation.isEmpty()) {
            null
        } else {
            MmsDownloadRequest(
                messageId = getLong(getColumnIndexOrThrow(Telephony.Mms._ID)),
                contentLocation = contentLocation,
                subscriptionId = getInt(getColumnIndexOrThrow(Telephony.Mms.SUBSCRIPTION_ID)),
                expiresAt =
                    getLong(getColumnIndexOrThrow(Telephony.Mms.EXPIRY))
                        .takeIf { it > 0 }
                        ?.times(MILLIS_PER_SECOND),
            )
        }
    }

    /**
     * The distinct message ids a part query found, in the order they came back,
     * stopping at [limit].
     *
     * A set, because one message can hold several matching text parts and the
     * user searched for the message. Counted *after* de-duplication, so a cap of
     * 200 is 200 results rather than 200 rows.
     */
    private fun Cursor.readMessageIds(limit: Int): List<Long> {
        val messageId = getColumnIndexOrThrow(Telephony.Mms.Part.MSG_ID)
        return buildSet {
            while (size < limit && moveToNext()) {
                add(getLong(messageId))
            }
        }.toList()
    }

    private fun Cursor.readParts(): List<PartRow> {
        val id = getColumnIndexOrThrow(Telephony.Mms.Part._ID)
        val messageId = getColumnIndexOrThrow(Telephony.Mms.Part.MSG_ID)
        val contentType = getColumnIndexOrThrow(Telephony.Mms.Part.CONTENT_TYPE)
        val text = getColumnIndexOrThrow(Telephony.Mms.Part.TEXT)
        return buildList {
            while (moveToNext()) {
                add(
                    PartRow(
                        id = getLong(id),
                        messageId = getLong(messageId),
                        contentType = getString(contentType).orEmpty(),
                        text = getString(text),
                    ),
                )
            }
        }
    }

    private fun Cursor.readAddresses(): List<AddressRow> {
        val address = getColumnIndexOrThrow(Telephony.Mms.Addr.ADDRESS)
        val type = getColumnIndexOrThrow(Telephony.Mms.Addr.TYPE)
        return buildList {
            while (moveToNext()) {
                add(AddressRow(address = getString(address).orEmpty(), type = getInt(type)))
            }
        }
    }

    /** The message row, before its parts and its address have been read. */
    private data class MmsRow(
        val id: Long,
        val threadId: Long,
        val timestamp: Long,
        val sentAt: Long?,
        val box: MessageBox,
        val isRead: Boolean,
        val subscriptionId: Int,
        /** Non-null only for an `M-Notification.ind` row: a message not yet fetched. */
        val waiting: MmsWaiting?,
    )

    private data class PartRow(
        val id: Long,
        val messageId: Long,
        val contentType: String,
        val text: String?,
    )

    private data class AddressRow(
        val address: String,
        val type: Int,
    )

    private fun MmsRow.toMessage(
        parts: List<PartRow>,
        address: String?,
    ) = Message(
        id = id,
        threadId = threadId,
        address = address.orEmpty(),
        // Joined with a newline rather than concatenated: the parts are the
        // slides of a slideshow, and two sentences run together read as one.
        body = parts.filter { it.isText }.mapNotNull { it.text }.joinToString(separator = "\n"),
        timestamp = timestamp,
        sentAt = sentAt,
        box = box,
        isRead = isRead,
        subscriptionId = subscriptionId,
        kind = MessageKind.MMS,
        attachments = parts.filterNot { it.isText || it.isLayout }.map { it.toAttachment() },
        waiting = waiting,
    )

    private fun PartRow.toAttachment() =
        Attachment(
            // The part's own uri. `_data` next to it is a path in the messaging
            // provider's private storage, which this app cannot open.
            uri = ContentUris.withAppendedId(PART_URI, id).toString(),
            contentType = contentType,
        )

    private val PartRow.isText: Boolean get() = contentType == TEXT_PLAIN

    /**
     * The SMIL part is the slideshow layout, not content. Every MMS a phone
     * builds carries one, and shown as an attachment it is a file the user cannot
     * open and did not know they had been sent.
     */
    private val PartRow.isLayout: Boolean get() = contentType == APPLICATION_SMIL

    /**
     * `msg_box` is not the SMS `type` column and does not share its values
     * (`04-data-storage.md` §2): 1 inbox, 2 sent, 3 drafts, 4 outbox, and no
     * failed box at all -- a failed MMS stays in the outbox with an error on it.
     */
    private fun Int.toMessageBox(): MessageBox =
        when (this) {
            Telephony.Mms.MESSAGE_BOX_INBOX -> MessageBox.INBOX
            Telephony.Mms.MESSAGE_BOX_SENT -> MessageBox.SENT
            Telephony.Mms.MESSAGE_BOX_DRAFTS -> MessageBox.DRAFT
            Telephony.Mms.MESSAGE_BOX_OUTBOX -> MessageBox.OUTBOX
            else -> MessageBox.UNKNOWN
        }

    private companion object {
        /**
         * Both uris are built here rather than taken from the platform's own
         * constants, which are newer than this app's floor: `Mms.Part.CONTENT_URI`
         * is API 29 and `Mms.Addr.getAddrUriForMessage` is API 30, and minSdk is
         * 26 (NFR-6). The **tables** are not new -- only the constants are -- so
         * these are assembled from `Mms.CONTENT_URI`, which is API 19, rather
         * than from a hard-coded authority. `lint` is what caught it, which is
         * why it fails the build on `NewApi` (docs/08 §7).
         *
         * Nothing asserts these two strings directly, and nothing needs to:
         * `FakeTelephonyProvider` dispatches on the path, so a wrong one serves
         * no rows and every test in `TelephonyMessageRepositoryMmsTest` fails.
         */
        val PART_URI: Uri =
            Telephony.Mms.CONTENT_URI
                .buildUpon()
                .appendPath("part")
                .build()

        fun addressUri(messageId: Long): Uri =
            Telephony.Mms.CONTENT_URI
                .buildUpon()
                .appendPath(messageId.toString())
                .appendPath("addr")
                .build()

        /**
         * `content://mms/{id}/part`, which is where a part is *inserted* --
         * [PART_URI] is where the whole table is read. The message id is in the
         * path and not in the values because that is where the provider takes it
         * from, and a part inserted without it belongs to no message.
         */
        fun partUri(messageId: Long): Uri =
            Telephony.Mms.CONTENT_URI
                .buildUpon()
                .appendPath(messageId.toString())
                .appendPath("part")
                .build()

        const val MILLIS_PER_SECOND = 1_000L
        const val READ_CHUNK = 8_192

        /**
         * `m_type`: 132 is `M-Retrieve.conf`, the message the carrier hands back
         * when a download finishes (OMA-TS-MMS_ENC-V1_3 §6.3). There is no
         * platform constant for it -- `PduHeaders` is not in the public SDK,
         * which is the same gap step 1.5c-i's codec exists to fill. Without it
         * the platform and every other messaging app read the row as a message
         * of no known type.
         */
        const val MESSAGE_TYPE_RETRIEVE_CONF = 132

        /**
         * `m_type`: 130 is `M-Notification.ind`, the push that says a message is
         * waiting (OMA-TS-MMS_ENC-V1_3 §6.2). The row *is* the notification, and
         * 130 is what every other messaging app reads as "the bytes are not here
         * yet" -- so a row this app leaves behind is one the next default SMS app
         * can still fetch. No platform constant, for the reason 132 has none.
         */
        const val MESSAGE_TYPE_NOTIFICATION_IND = 130

        /**
         * `retr_st`: `X-Mms-Retrieve-Status` transient failure, 0xC0, and also
         * the bottom of the failure range. Everything from here up is a fetch
         * that did not work -- 0xC0..0xDF transient, 0xE0 and above permanent --
         * which is why the read is a comparison and not an equality (docs/04 §2).
         */
        const val RETRIEVE_STATUS_ERROR = 0xC0

        /**
         * UTF-8's IANA MIBenum, which is what the character-set columns hold.
         * The parser has already decoded every string by the time it gets here,
         * so this says what the text *is* rather than what arrived -- and a
         * column left empty is a string the next app to read it has to guess at.
         */
        const val CHARSET_UTF_8 = 106

        /**
         * `seq` for the SMIL layout part. -1 and not 0: it is the document that
         * arranges the slides rather than one of them, and every other messaging
         * app writes and reads it this way.
         */
        const val LAYOUT_SEQUENCE = -1

        /** As selection arguments; both are integer columns, not booleans. */
        const val UNREAD = "0"
        const val UNSEEN = "0"

        const val TEXT_PLAIN = "text/plain"
        const val APPLICATION_SMIL = "application/smil"

        /** `addr.type`, from the MMS encapsulation spec (`04-data-storage.md` §2). */
        const val ADDRESS_TYPE_FROM = 137
        const val ADDRESS_TYPE_TO = 151

        val MESSAGE_COLUMNS =
            arrayOf(
                Telephony.Mms._ID,
                Telephony.Mms.THREAD_ID,
                Telephony.Mms.DATE,
                // Beside `date` for FR-M20, which shows the two times a
                // message has (step 1.7a).
                Telephony.Mms.DATE_SENT,
                Telephony.Mms.MESSAGE_BOX,
                Telephony.Mms.READ,
                Telephony.Mms.SUBSCRIPTION_ID,
                // The four that say the bytes are not here yet, and what a
                // later attempt would need (step 1.5d-i, docs/04 §2).
                Telephony.Mms.MESSAGE_TYPE,
                Telephony.Mms.MESSAGE_SIZE,
                Telephony.Mms.EXPIRY,
                Telephony.Mms.RETRIEVE_STATUS,
            )

        /**
         * What a second attempt needs (step 1.5d-ii). Not on
         * [MESSAGE_COLUMNS], because `ct_l` has no reader above the data layer
         * and a thread read would carry it on every row.
         */
        val WAITING_COLUMNS =
            arrayOf(
                Telephony.Mms._ID,
                Telephony.Mms.CONTENT_LOCATION,
                Telephony.Mms.SUBSCRIPTION_ID,
                Telephony.Mms.EXPIRY,
            )

        /**
         * What a search matches in the part table (step 1.6a): the text of a
         * `text/plain` part, with the escape declared or a query holding `%`
         * matches every message with a caption.
         */
        val PART_SEARCH_SELECTION =
            "${Telephony.Mms.Part.CONTENT_TYPE} = ? AND " +
                "${Telephony.Mms.Part.TEXT} LIKE ?$LIKE_ESCAPE_CLAUSE"

        val EXPORT_COLUMNS =
            arrayOf(
                Telephony.Mms._ID,
                Telephony.Mms.DATE,
                Telephony.Mms.DATE_SENT,
                Telephony.Mms.MESSAGE_BOX,
                Telephony.Mms.READ,
                Telephony.Mms.SEEN,
                Telephony.Mms.SUBSCRIPTION_ID,
                Telephony.Mms.MESSAGE_TYPE,
                Telephony.Mms.MESSAGE_ID,
                Telephony.Mms.CONTENT_TYPE,
                Telephony.Mms.SUBJECT,
            )

        val EXPORT_PART_COLUMNS =
            arrayOf(
                Telephony.Mms.Part._ID,
                Telephony.Mms.Part.MSG_ID,
                Telephony.Mms.Part.SEQ,
                Telephony.Mms.Part.CONTENT_TYPE,
                Telephony.Mms.Part.NAME,
                Telephony.Mms.Part.CONTENT_LOCATION,
                Telephony.Mms.Part.CONTENT_ID,
                Telephony.Mms.Part.CHARSET,
                Telephony.Mms.Part.TEXT,
            )

        val EXPORT_ADDRESS_COLUMNS =
            arrayOf(Telephony.Mms.Addr.ADDRESS, Telephony.Mms.Addr.TYPE, Telephony.Mms.Addr.CHARSET)

        val PART_COLUMNS =
            arrayOf(
                Telephony.Mms.Part._ID,
                Telephony.Mms.Part.MSG_ID,
                Telephony.Mms.Part.CONTENT_TYPE,
                Telephony.Mms.Part.TEXT,
            )

        val ADDRESS_COLUMNS =
            arrayOf(
                Telephony.Mms.Addr.ADDRESS,
                Telephony.Mms.Addr.TYPE,
            )

        /**
         * The message row. Only columns `04-data-storage.md` §2 names, because
         * some MIUI builds reject an insert that carries one they do not know.
         *
         * Everything optional is written only when there is something to write:
         * a subject nobody set is absent rather than empty, so that another app
         * reading the row cannot tell the difference between "no subject" and
         * "a subject of no characters".
         */
        fun IncomingMms.toContentValues(threadId: Long) =
            ContentValues().apply {
                put(Telephony.Mms.THREAD_ID, threadId)
                // Seconds, not milliseconds. This column is the one place in the
                // app where a timestamp is not in milliseconds (docs/04 §2), and
                // written raw every message we store would be dated 56,000 years
                // from now -- the mirror image of TC-READ-05's 1970.
                put(Telephony.Mms.DATE, receivedAt / MILLIS_PER_SECOND)
                put(Telephony.Mms.DATE_SENT, sentAt / MILLIS_PER_SECOND)
                put(Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_BOX_INBOX)
                // Both, never one: `read` is what the inbox shows in bold and
                // `seen` is what suppresses the system's own badge (docs/04 §2).
                put(Telephony.Mms.READ, 0)
                put(Telephony.Mms.SEEN, 0)
                put(Telephony.Mms.SUBSCRIPTION_ID, subscriptionId)
                put(Telephony.Mms.MESSAGE_TYPE, MESSAGE_TYPE_RETRIEVE_CONF)
                put(Telephony.Mms.CONTENT_TYPE, bodyContentType)
                messageId?.let { put(Telephony.Mms.MESSAGE_ID, it) }
                transactionId?.let { put(Telephony.Mms.TRANSACTION_ID, it) }
                subject?.let {
                    put(Telephony.Mms.SUBJECT, it)
                    put(Telephony.Mms.SUBJECT_CHARSET, CHARSET_UTF_8)
                }
            }

        /**
         * The row for a message that has not been fetched (docs/04 §2).
         *
         * Shorter than the one above by everything the download would have
         * brought: no `ct_t`, no `m_id`, no parts. What it adds is the three
         * columns a later attempt needs -- where to fetch it, how big it is and
         * how long the carrier will hold it -- and `tr_id`, which is what says
         * two pushes are one message.
         *
         * `retr_st` is deliberately absent rather than written as 0: the column
         * means "how the last attempt went", and no attempt has been made.
         */
        fun IncomingMmsNotification.toContentValues(threadId: Long) =
            ContentValues().apply {
                put(Telephony.Mms.THREAD_ID, threadId)
                // Seconds, like every other date in this table, and the push's
                // arrival: a notification carries no `Date` of its own.
                put(Telephony.Mms.DATE, receivedAt / MILLIS_PER_SECOND)
                put(Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_BOX_INBOX)
                // Unread the moment it arrives, so the thread goes bold whether
                // or not the fetch that follows works.
                put(Telephony.Mms.READ, 0)
                put(Telephony.Mms.SEEN, 0)
                put(Telephony.Mms.SUBSCRIPTION_ID, subscriptionId)
                put(Telephony.Mms.MESSAGE_TYPE, MESSAGE_TYPE_NOTIFICATION_IND)
                put(Telephony.Mms.CONTENT_LOCATION, contentLocation)
                put(Telephony.Mms.TRANSACTION_ID, transactionId)
                put(Telephony.Mms.MESSAGE_SIZE, sizeBytes)
                // Seconds again, and absent where the carrier did not say --
                // which is not the same as an expiry at the epoch.
                expiresAt?.let { put(Telephony.Mms.EXPIRY, it / MILLIS_PER_SECOND) }
                subject?.let {
                    put(Telephony.Mms.SUBJECT, it)
                    put(Telephony.Mms.SUBJECT_CHARSET, CHARSET_UTF_8)
                }
            }

        /**
         * One part's row. `text` is set only for a part that has text, and that
         * is what decides whether bytes follow: the provider stores text in this
         * column and everything else in a file of its own.
         *
         * `name` and `cl` both carry the part's name. Neither is read back by
         * this app -- an [Attachment] is a uri and a content type -- but it is
         * the only record of what the sender called the file, and other
         * messaging apps show it.
         */
        fun IncomingMmsPart.toContentValues(sequence: Int) =
            ContentValues().apply {
                put(Telephony.Mms.Part.SEQ, sequence)
                put(Telephony.Mms.Part.CONTENT_TYPE, contentType)
                name?.let {
                    put(Telephony.Mms.Part.NAME, it)
                    put(Telephony.Mms.Part.CONTENT_LOCATION, it)
                }
                // What the SMIL layout refers to this part by, so the slideshow
                // still points at something after it has been stored.
                contentId?.let { put(Telephony.Mms.Part.CONTENT_ID, it) }
                text?.let {
                    put(Telephony.Mms.Part.TEXT, it)
                    put(Telephony.Mms.Part.CHARSET, CHARSET_UTF_8)
                }
            }

        fun addressValues(
            address: String,
            type: Int,
        ) = ContentValues().apply {
            put(Telephony.Mms.Addr.ADDRESS, address)
            put(Telephony.Mms.Addr.TYPE, type)
            put(Telephony.Mms.Addr.CHARSET, CHARSET_UTF_8)
        }

        /**
         * The `_id` the provider put in the uri it returned, or null if it
         * returned nothing usable -- the same shape [TelephonySmsDataSource]
         * uses, and for the same reason: callers get an id so that provider uris
         * stay inside the data sources (docs/02 §3.3).
         */
        fun Uri?.id(): Long? = this?.lastPathSegment?.toLongOrNull()
    }

    /**
     * Removes the MMS named, and returns how many rows went (FR-M18, 1.7d).
     *
     * Sent to `content://mms` and not to the `mms-sms` union view, for
     * [deleteThread]'s reason: the parts hang off this table and the files
     * behind `part._data` hang off those, and which uri is asked is the only
     * influence this app has over a deleted photo's bytes on disk
     * (docs/04 §2.1, docs/07 §7.2 row 1.6c-a).
     *
     * An empty list is answered without asking the provider -- `IN ()` is a
     * syntax error rather than an empty match.
     */
    fun deleteMessages(ids: List<Long>): Int {
        if (ids.isEmpty()) return 0
        return contentResolver.delete(
            Telephony.Mms.CONTENT_URI,
            "${Telephony.Mms._ID} IN (${ids.placeholders()})",
            ids.asArguments(),
        )
    }

    /**
     * Marks the MMS named read, and returns how many rows changed.
     *
     * `read` and not `seen`, exactly as [markThreadRead] does and for the
     * reason written there: `seen` is set once per message by [markSeen] when
     * we notify about it.
     */
    fun markRead(ids: List<Long>): Int {
        if (ids.isEmpty()) return 0
        return contentResolver.update(
            Telephony.Mms.CONTENT_URI,
            ContentValues().apply { put(Telephony.Mms.READ, 1) },
            "${Telephony.Mms._ID} IN (${ids.placeholders()}) AND ${Telephony.Mms.READ} = ?",
            ids.asArguments() + UNREAD,
        )
    }

    /** Marks every unread MMS read -- the MMS half of *Mark everything read*. */
    fun markAllRead(): Int =
        contentResolver.update(
            Telephony.Mms.CONTENT_URI,
            ContentValues().apply { put(Telephony.Mms.READ, 1) },
            "${Telephony.Mms.READ} = ?",
            arrayOf(UNREAD),
        )

    /**
     * Up to [limit] **downloaded** messages above [afterId] with what a backup writes (step 2.7d, ADR-0028): the row,
     * every address and every part's description, and **none of the parts' bytes**. A waiting notification is not a
     * message.
     */
    fun exportablePage(
        afterId: Long,
        limit: Int,
    ): List<ExportableMms> {
        val rows =
            contentResolver
                .query(
                    Telephony.Mms.CONTENT_URI,
                    EXPORT_COLUMNS,
                    "${Telephony.Mms._ID} > ? AND ${Telephony.Mms.MESSAGE_TYPE} != ?",
                    arrayOf(afterId.toString(), MESSAGE_TYPE_NOTIFICATION_IND.toString()),
                    "${Telephony.Mms._ID} ASC",
                )?.use { it.readExportRows(limit) }
                .orEmpty()
        if (rows.isEmpty()) return emptyList()
        val parts = readExportParts(rows.map { it.id })
        return rows.map { row ->
            row.copy(
                addresses = readExportAddresses(row.id),
                parts = parts[row.id].orEmpty().sortedBy { it.sequence },
            )
        }
    }

    /** Downloaded and waiting messages, counted without reading anything but `_id`. */
    fun counts(): MmsCounts {
        val downloaded = countWhere("${Telephony.Mms.MESSAGE_TYPE} != ?")
        val waiting = countWhere("${Telephony.Mms.MESSAGE_TYPE} = ?")
        return MmsCounts(downloaded, waiting)
    }

    private fun countWhere(selection: String): Int =
        checkNotNull(
            contentResolver.query(
                Telephony.Mms.CONTENT_URI,
                arrayOf(Telephony.Mms._ID),
                selection,
                arrayOf(MESSAGE_TYPE_NOTIFICATION_IND.toString()),
                null,
            ),
        ) { "the provider returned no cursor" }.use { it.count }

    /**
     * One part's bytes, read now. **At most [maxBytes] + 1 are read**, so a part too large for the bound is found out
     * without being held; a part with no file is [PartRead.Missing] and is not an error (the provider can lose one).
     */
    fun readPart(
        partId: Long,
        maxBytes: Int,
    ): PartRead {
        val stream =
            try {
                contentResolver.openInputStream(ContentUris.withAppendedId(PART_URI, partId))
            } catch (_: FileNotFoundException) {
                // Not an error: the provider can lose a part's file, and the message is still worth keeping.
                null
            } ?: return PartRead.Missing
        return stream.use { input ->
            val data = input.readAtMost(maxBytes + 1)
            if (data.size > maxBytes) PartRead.TooLarge else PartRead.Bytes(data)
        }
    }

    /** At most [limit] bytes of the stream (`readNBytes` needs API 33; this app's minimum is 26). */
    private fun InputStream.readAtMost(limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(READ_CHUNK)
        var total = 0
        while (total < limit) {
            val n = read(buffer, 0, minOf(buffer.size, limit - total))
            if (n < 0) break
            out.write(buffer, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    private fun readExportParts(messageIds: List<Long>): Map<Long, List<ExportablePart>> {
        val placeholders = messageIds.joinToString(separator = ",") { "?" }
        return contentResolver
            .query(
                PART_URI,
                EXPORT_PART_COLUMNS,
                "${Telephony.Mms.Part.MSG_ID} IN ($placeholders)",
                messageIds.map { it.toString() }.toTypedArray(),
                null,
            )?.use { cursor -> cursor.readExportParts() }
            .orEmpty()
            .groupBy { it.first }
            .mapValues { (_, parts) -> parts.map { it.second } }
    }

    private fun readExportAddresses(messageId: Long): List<MmsAddress> =
        contentResolver
            .query(addressUri(messageId), EXPORT_ADDRESS_COLUMNS, null, null, null)
            ?.use { cursor ->
                val address = cursor.getColumnIndexOrThrow(Telephony.Mms.Addr.ADDRESS)
                val type = cursor.getColumnIndexOrThrow(Telephony.Mms.Addr.TYPE)
                val charset = cursor.getColumnIndexOrThrow(Telephony.Mms.Addr.CHARSET)
                buildList {
                    while (cursor.moveToNext()) {
                        add(
                            MmsAddress(
                                address = cursor.getString(address).orEmpty(),
                                type = cursor.getInt(type),
                                charset = cursor.getInt(charset),
                            ),
                        )
                    }
                }
            }.orEmpty()

    private fun Cursor.readExportRows(limit: Int): List<ExportableMms> {
        val id = getColumnIndexOrThrow(Telephony.Mms._ID)
        val date = getColumnIndexOrThrow(Telephony.Mms.DATE)
        val sent = getColumnIndexOrThrow(Telephony.Mms.DATE_SENT)
        val box = getColumnIndexOrThrow(Telephony.Mms.MESSAGE_BOX)
        val read = getColumnIndexOrThrow(Telephony.Mms.READ)
        val seen = getColumnIndexOrThrow(Telephony.Mms.SEEN)
        val subId = getColumnIndexOrThrow(Telephony.Mms.SUBSCRIPTION_ID)
        val type = getColumnIndexOrThrow(Telephony.Mms.MESSAGE_TYPE)
        val messageId = getColumnIndexOrThrow(Telephony.Mms.MESSAGE_ID)
        val contentType = getColumnIndexOrThrow(Telephony.Mms.CONTENT_TYPE)
        val subject = getColumnIndexOrThrow(Telephony.Mms.SUBJECT)
        return buildList {
            while (size < limit && moveToNext()) {
                add(
                    ExportableMms(
                        id = getLong(id),
                        date = getLong(date) * MILLIS_PER_SECOND,
                        dateSent = getLong(sent).takeIf { it > 0 }?.times(MILLIS_PER_SECOND),
                        box = getInt(box),
                        messageId = getString(messageId)?.takeIf { it.isNotBlank() },
                        contentType = getString(contentType).orEmpty(),
                        messageType = getInt(type),
                        isRead = getInt(read) != 0,
                        isSeen = getInt(seen) != 0,
                        subscriptionId = getInt(subId),
                        subject = getString(subject)?.takeIf { it.isNotEmpty() },
                        addresses = emptyList(),
                        parts = emptyList(),
                    ),
                )
            }
        }
    }

    private fun Cursor.readExportParts(): List<Pair<Long, ExportablePart>> {
        val id = getColumnIndexOrThrow(Telephony.Mms.Part._ID)
        val messageId = getColumnIndexOrThrow(Telephony.Mms.Part.MSG_ID)
        val sequence = getColumnIndexOrThrow(Telephony.Mms.Part.SEQ)
        val contentType = getColumnIndexOrThrow(Telephony.Mms.Part.CONTENT_TYPE)
        val name = getColumnIndexOrThrow(Telephony.Mms.Part.NAME)
        val location = getColumnIndexOrThrow(Telephony.Mms.Part.CONTENT_LOCATION)
        val contentId = getColumnIndexOrThrow(Telephony.Mms.Part.CONTENT_ID)
        val charset = getColumnIndexOrThrow(Telephony.Mms.Part.CHARSET)
        val text = getColumnIndexOrThrow(Telephony.Mms.Part.TEXT)
        return buildList {
            while (moveToNext()) {
                add(
                    getLong(messageId) to
                        ExportablePart(
                            id = getLong(id),
                            sequence = getInt(sequence),
                            contentType = getString(contentType).orEmpty(),
                            name = getString(name),
                            contentLocation = getString(location),
                            contentId = getString(contentId),
                            charset = getInt(charset),
                            text = getString(text),
                        ),
                )
            }
        }
    }

    /** The number of rows in the table; only `_id` is read. A null cursor throws: it is not "none". */
    fun count(): Int =
        checkNotNull(
            contentResolver.query(Telephony.Mms.CONTENT_URI, arrayOf(Telephony.Mms._ID), null, null, null),
        ) { "the provider returned no cursor" }.use { it.count }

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
                    Telephony.Mms.CONTENT_URI,
                    arrayOf(Telephony.Mms._ID),
                    "${Telephony.Mms._ID} IN (${ids.placeholders()})",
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
                    Telephony.Mms.CONTENT_URI,
                    arrayOf(Telephony.Mms._ID, Telephony.Mms.DATE),
                    "${Telephony.Mms.THREAD_ID} = ?",
                    arrayOf(threadId.toString()),
                    "${Telephony.Mms.DATE} DESC",
                ),
            ) { "the provider returned no cursor" }
        return cursor.use {
            if (it.moveToFirst()) it.getLong(0) to it.getLong(1) * MILLIS_PER_SECOND else null
        }
    }

    private fun List<Long>.placeholders() = joinToString(separator = ",") { "?" }

    private fun List<Long>.asArguments() = map { it.toString() }.toTypedArray()
}
