package app.smsorganizer.core.data

import android.content.ContentResolver
import android.database.Cursor
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.provider.Telephony
import android.util.Log

private const val TAG = "SmsOrg/Db"

/** The Telephony provider's own name for the table behind `content://sms`. An AOSP detail, not API. */
internal const val SMS_TABLE = "sms"

/** The Telephony provider's own name for the table behind `content://mms` (the PDU table). An AOSP detail, not API. */
internal const val MMS_TABLE = "pdu"

/**
 * The newest row of each of a chunk of threads, read **as one row per thread** (docs/04 §2, docs/07 TC-PERF-03).
 *
 * The first version read `thread_id IN (...) ORDER BY date DESC` and kept the first row it saw per thread, which
 * returns **every message row of every thread asked about**: the rows read grew with messages per thread, and no
 * count of queries could see it. This asks the provider for one row per thread instead:
 *
 * ```
 * _id IN (SELECT _id FROM (SELECT _id, MAX(date) FROM <table> WHERE thread_id IN (...) GROUP BY thread_id))
 * ```
 *
 * In SQLite an aggregate query with a single `MAX()` gives every bare column the value from **the row that held the
 * maximum**, so the inner select is "the `_id` of the row with the newest **date**, per thread". **It is the newest
 * by date, deliberately not `MAX(_id)`**: the highest id is the newest *insert*, and after an import or a restore
 * the two orders differ, so `MAX(_id)` would show an older message's text and pass any test that counts rows
 * (docs/07 §3.23). Two rows of one thread with the same date: either may be returned, as before.
 *
 * **It relies on the provider's private table names** ([SMS_TABLE], [MMS_TABLE]) and on it accepting a sub-select in
 * the selection. A provider that does not (a vendor's, or another version) answers with an
 * [IllegalArgumentException] or a [SQLiteException]: the narrow read is then given up for good on this instance and
 * the old, unbounded read is used, so the preview is exactly as correct as before and only as cheap as before. The
 * exception's type is all that is logged.
 */
internal class NewestPerThread(
    private val contentResolver: ContentResolver,
    private val uri: Uri,
    private val table: String,
) {
    @Volatile
    private var rejected = false

    /**
     * A cursor of (`thread_id`, `_id`, `date`) rows, `date DESC`: one per thread, or every row of each if the
     * provider refuses the narrow read.
     */
    fun query(chunk: List<Long>): Cursor {
        if (!rejected) {
            try {
                contentResolver
                    .query(
                        uri,
                        PROJECTION,
                        narrowSelection(table, chunk.size),
                        chunk.map { it.toString() }.toTypedArray(),
                        "${Telephony.Sms.DATE} DESC",
                    )?.let { return it }
            } catch (refused: IllegalArgumentException) {
                giveUp(refused)
            } catch (refused: SQLiteException) {
                giveUp(refused)
            }
        }
        return checkNotNull(
            contentResolver.query(
                uri,
                PROJECTION,
                "${Telephony.Sms.THREAD_ID} IN (${chunk.joinToString(",") { "?" }})",
                chunk.map { it.toString() }.toTypedArray(),
                "${Telephony.Sms.DATE} DESC",
            ),
        ) { "the provider returned no cursor" }
    }

    private fun giveUp(refused: Exception) {
        rejected = true
        Log.w(TAG, "newest-per-thread read refused (${refused.javaClass.simpleName}); reading every row instead")
    }

    private companion object {
        val PROJECTION = arrayOf(Telephony.Sms.THREAD_ID, Telephony.Sms._ID, Telephony.Sms.DATE)
    }
}

/** The selection that picks one row per thread; [table] is the provider's private name for it. */
internal fun narrowSelection(
    table: String,
    threads: Int,
): String {
    val id = Telephony.Sms._ID
    val placeholders = List(threads) { "?" }.joinToString(",")
    return "$id IN (SELECT $id FROM (SELECT $id, MAX(${Telephony.Sms.DATE}) FROM $table " +
        "WHERE ${Telephony.Sms.THREAD_ID} IN ($placeholders) GROUP BY ${Telephony.Sms.THREAD_ID}))"
}
