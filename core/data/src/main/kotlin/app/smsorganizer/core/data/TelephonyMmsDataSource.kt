package app.smsorganizer.core.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.provider.Telephony
import app.smsorganizer.core.model.Attachment
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind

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
 * Reads only. Writing a downloaded MMS is step 1.5c, and sending one is not in
 * v1 at all (FR-M5).
 *
 * Every method blocks, as [TelephonySmsDataSource]'s do: being off the main
 * thread is the repository's job.
 */
internal class TelephonyMmsDataSource(
    private val contentResolver: ContentResolver,
) {
    /**
     * One thread's MMS, in no particular order -- the repository merges them with
     * the SMS and sorts the result, because neither half can order the other.
     *
     * The parts of every message come back in **one** query, not one per message:
     * a thread of photos is exactly where an N+1 read costs the most, and the
     * part table takes a `mid IN (...)` the way any table does. The addresses
     * cannot be read that way -- the provider offers no table-wide addr uri, only
     * `content://mms/{id}/addr` -- so those are one query per message, which is
     * the price of knowing who sent which message in a group thread.
     */
    fun readMessages(threadId: Long): List<Message> {
        val rows =
            contentResolver
                .query(
                    Telephony.Mms.CONTENT_URI,
                    MESSAGE_COLUMNS,
                    "${Telephony.Mms.THREAD_ID} = ?",
                    arrayOf(threadId.toString()),
                    null,
                )?.use { it.readRows() }
                .orEmpty()
        if (rows.isEmpty()) return emptyList()

        val parts = readParts(rows.map { it.id })
        return rows.map { row -> row.toMessage(parts[row.id].orEmpty(), readAddress(row)) }
    }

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
     * that changed nothing. `seen` is not set here, because the MMS table's `seen`
     * belongs to the download path (step 1.5c) -- there is no notification of ours
     * to suppress for a message that is already in the thread the user is reading.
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

    private fun Cursor.readRows(): List<MmsRow> {
        val id = getColumnIndexOrThrow(Telephony.Mms._ID)
        val thread = getColumnIndexOrThrow(Telephony.Mms.THREAD_ID)
        val date = getColumnIndexOrThrow(Telephony.Mms.DATE)
        val box = getColumnIndexOrThrow(Telephony.Mms.MESSAGE_BOX)
        val read = getColumnIndexOrThrow(Telephony.Mms.READ)
        val subId = getColumnIndexOrThrow(Telephony.Mms.SUBSCRIPTION_ID)
        return buildList {
            while (moveToNext()) {
                add(
                    MmsRow(
                        id = getLong(id),
                        threadId = getLong(thread),
                        // Seconds to milliseconds, once, here. TC-READ-05.
                        timestamp = getLong(date) * MILLIS_PER_SECOND,
                        box = getInt(box).toMessageBox(),
                        isRead = getInt(read) != 0,
                        subscriptionId = getInt(subId),
                    ),
                )
            }
        }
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
        val box: MessageBox,
        val isRead: Boolean,
        val subscriptionId: Int,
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
        box = box,
        isRead = isRead,
        subscriptionId = subscriptionId,
        kind = MessageKind.MMS,
        attachments = parts.filterNot { it.isText || it.isLayout }.map { it.toAttachment() },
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

        const val MILLIS_PER_SECOND = 1_000L

        /** As a selection argument; `read` is an integer column, not a boolean. */
        const val UNREAD = "0"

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
                Telephony.Mms.MESSAGE_BOX,
                Telephony.Mms.READ,
                Telephony.Mms.SUBSCRIPTION_ID,
            )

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
    }
}
