package app.smsorganizer.core.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.provider.Telephony
import app.smsorganizer.core.data.TelephonyMmsDataSource.Companion.ADDRESS_TOKEN
import app.smsorganizer.core.data.TelephonyMmsDataSource.Companion.ADDRESS_TYPE_FROM
import app.smsorganizer.core.data.TelephonyMmsDataSource.Companion.ADDRESS_TYPE_TO
import app.smsorganizer.core.data.TelephonyMmsDataSource.Companion.CHARSET_UTF_8
import app.smsorganizer.core.data.TelephonyMmsDataSource.Companion.MESSAGE_TYPE_NOTIFICATION_IND
import app.smsorganizer.core.data.TelephonyMmsDataSource.Companion.MILLIS_PER_SECOND
import app.smsorganizer.core.data.TelephonyMmsDataSource.Companion.PART_URI
import app.smsorganizer.core.data.TelephonyMmsDataSource.Companion.TEXT_PLAIN
import app.smsorganizer.core.data.TelephonyMmsDataSource.Companion.addressUri
import app.smsorganizer.core.data.TelephonyMmsDataSource.Companion.addressValues
import app.smsorganizer.core.data.TelephonyMmsDataSource.Companion.id
import app.smsorganizer.core.data.TelephonyMmsDataSource.Companion.partUri
import app.smsorganizer.core.domain.MmsCounts
import app.smsorganizer.core.domain.PartRead
import app.smsorganizer.core.model.ExportableMms
import app.smsorganizer.core.model.ExportablePart
import app.smsorganizer.core.model.ImportedMms
import app.smsorganizer.core.model.ImportedPart
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MmsAddress
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.InputStream

/**
 * What a backup does with the MMS tables (step 2.7d, ADR-0028): the reads an export needs (a page with no bytes, the
 * counts, one part's bytes up to a bound) and the write an import needs (one message, whole, or not at all). Apart from
 * [TelephonyMmsDataSource] only because that class is the one place that knows the reading of three tables for the
 * app's own screens, and these are a different job with a different shape.
 */
@Suppress("TooManyFunctions")
internal class MmsBackupDataSource(
    private val context: Context,
    private val reader: TelephonyMmsDataSource,
) {
    private val contentResolver: ContentResolver = context.contentResolver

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

    /**
     * Writes one message from a backup (step 2.7d, ADR-0028): its row, then its parts, then its addresses, and reads it
     * back. **A failure after the row exists removes the row**, so a re-run is not fooled by half a message into
     * thinking
     * it is already there, and a half message is never left for the user to find. Null when the provider refuses the
     * row.
     */
    @Suppress("TooGenericExceptionCaught")
    fun importMms(mms: ImportedMms): Message? {
        val threadId = Telephony.Threads.getOrCreateThreadId(context, mms.threadRecipients())
        val id = contentResolver.insert(Telephony.Mms.CONTENT_URI, mms.toContentValues(threadId)).id() ?: return null
        try {
            writeImportedParts(id, mms.parts)
            val addresses = addressUri(id)
            mms.addresses.forEach { contentResolver.insert(addresses, addressValues(it.address, it.type, it.charset)) }
        } catch (failure: Exception) {
            contentResolver.delete(ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, id), null, null)
            throw failure
        }
        return reader.readMessage(id)
    }

    /**
     * Each part under the message. **A part the backup left out is a line of text in its place** (ADR-0028 §4): the
     * message says an attachment was here and was not included, where it would otherwise look complete and not be.
     */
    private fun writeImportedParts(
        messageId: Long,
        parts: List<ImportedPart>,
    ) {
        parts.forEach { part ->
            val values = part.toContentValues(part.sequence)
            val uri = contentResolver.insert(partUri(messageId), values)
            val bytes = part.data
            if (uri != null && bytes != null) contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
        }
        val omitted = parts.filter { it.omitted }
        if (omitted.isNotEmpty()) {
            val next = (parts.maxOfOrNull { it.sequence } ?: -1) + 1
            omitted.forEachIndexed { i, part ->
                val note = ContentValues()
                note.put(Telephony.Mms.Part.SEQ, next + i)
                note.put(Telephony.Mms.Part.CONTENT_TYPE, TEXT_PLAIN)
                note.put(Telephony.Mms.Part.TEXT, omittedNote(part))
                note.put(Telephony.Mms.Part.CHARSET, CHARSET_UTF_8)
                contentResolver.insert(partUri(messageId), note)
            }
        }
    }

    private fun omittedNote(part: ImportedPart): String =
        "[An attachment was not included in the backup: ${part.name ?: part.contentType}]"

    /**
     * A received message belongs to the thread of its sender (and of the others, in a group); a sent one to its
     * recipients.
     */
    private fun ImportedMms.threadRecipients(): Set<String> {
        val real = addresses.map { it.address }.filter { it.isNotBlank() && it != ADDRESS_TOKEN }
        val from = addresses.firstOrNull { it.type == ADDRESS_TYPE_FROM }?.address
        val to = addresses.filter { it.type == ADDRESS_TYPE_TO }.map { it.address }
        return when {
            box == Telephony.Mms.MESSAGE_BOX_INBOX && from != null -> {
                buildSet {
                    add(from)
                    if (to.size >
                        1
                    ) {
                        addAll(to)
                    }
                }
            }

            to.isNotEmpty() -> {
                to.toSet()
            }

            else -> {
                real.toSet()
            }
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

    private companion object {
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

        /** The row for a message from a backup: the dates are seconds here and milliseconds in the file. */
        fun ImportedMms.toContentValues(threadId: Long) =
            ContentValues().apply {
                put(Telephony.Mms.THREAD_ID, threadId)
                put(Telephony.Mms.DATE, date / MILLIS_PER_SECOND)
                put(Telephony.Mms.DATE_SENT, (dateSent ?: 0L) / MILLIS_PER_SECOND)
                put(Telephony.Mms.MESSAGE_BOX, box)
                put(Telephony.Mms.READ, if (isRead) 1 else 0)
                put(Telephony.Mms.SEEN, if (isSeen) 1 else 0)
                put(Telephony.Mms.SUBSCRIPTION_ID, subscriptionId)
                put(Telephony.Mms.MESSAGE_TYPE, messageType)
                put(Telephony.Mms.CONTENT_TYPE, contentType)
                messageId?.let { put(Telephony.Mms.MESSAGE_ID, it) }
                subject?.let {
                    put(Telephony.Mms.SUBJECT, it)
                    put(Telephony.Mms.SUBJECT_CHARSET, CHARSET_UTF_8)
                }
            }

        fun ImportedPart.toContentValues(sequence: Int) =
            ContentValues().apply {
                put(Telephony.Mms.Part.SEQ, sequence)
                put(Telephony.Mms.Part.CONTENT_TYPE, contentType)
                name?.let { put(Telephony.Mms.Part.NAME, it) }
                contentLocation?.let { put(Telephony.Mms.Part.CONTENT_LOCATION, it) }
                contentId?.let { put(Telephony.Mms.Part.CONTENT_ID, it) }
                put(Telephony.Mms.Part.CHARSET, if (text != null) CHARSET_UTF_8 else charset)
                text?.let { put(Telephony.Mms.Part.TEXT, it) }
            }

        const val READ_CHUNK = 8_192
    }
}
