package app.smsorganizer.core.data

import android.content.ContentResolver
import android.database.Cursor
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.provider.Telephony
import android.util.Log

/** The Telephony provider's own name for the table behind `content://sms`. An AOSP detail, not API. */
internal const val SMS_TABLE = "sms"

/** The Telephony provider's own name for the table behind `content://mms` (the PDU table). An AOSP detail, not API. */
internal const val MMS_TABLE = "pdu"

/**
 * A cursor of (`thread_id`, `_id`, `date`) rows, `date DESC`, holding **one row per thread of [chunk]: the newest by
 * date** (docs/04 §2, docs/07 TC-PERF-03, ADR-0037).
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
 * **It relies on the provider's private table names** ([SMS_TABLE], [MMS_TABLE]) and on it executing a sub-select in
 * a selection, neither of which AOSP documents (ADR-0037 records the decision and the alternatives). Not every
 * provider does: see [NewestPerThread], which is what callers use.
 */
internal fun ContentResolver.queryNewestPerThread(
    uri: Uri,
    table: String,
    chunk: List<Long>,
): Cursor? =
    query(
        uri,
        arrayOf(Telephony.Sms.THREAD_ID, Telephony.Sms._ID, Telephony.Sms.DATE),
        narrowSelection(table, chunk.size),
        chunk.map { it.toString() }.toTypedArray(),
        "${Telephony.Sms.DATE} DESC",
    )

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

/**
 * The preview's newest message of each thread in one table: [queryNewestPerThread] where the provider answers it, and
 * [plainNewestByDate] where it will not (ADR-0037).
 *
 * **It is not answered for every caller.** AOSP's provider refuses sub-queries from a caller with restricted access,
 * one that is neither system, phone nor the default SMS app. **Observed** from inside this app on the API 34
 * emulator: without the role `content://sms` returned **no cursor** and `content://mms` threw
 * `IllegalArgumentException: SELECT token not allowed in query`; holding it, both answered. The owner's phone was
 * asked only through `adb shell content query`, itself a restricted caller, which printed no rows for `sms` and the
 * same exception for `mms` (docs/07 row 2.8j-a); **what that phone answers this app is not observed.** So all three
 * forms fall back: an exception, no cursor, and no rows. No rows is also the honest answer for threads that have
 * nothing in this table; the plain read then returns nothing too, so nothing is lost by asking it.
 *
 * **Nothing is remembered**: the answer depends on who holds the role, which changes while the process lives. A refused
 * chunk costs one wasted query each time it is read. A plain read that fails too throws.
 */
internal class NewestPerThread(
    private val resolver: ContentResolver,
    private val uri: Uri,
    private val table: String,
) {
    /** Thread id to (`_id`, date as this table holds it). A thread with no message here is absent. */
    fun of(threadIds: List<Long>): Map<Long, Pair<Long, Long>> =
        threadIds.chunked(PREVIEW_CHUNK).fold(emptyMap()) { newest, chunk -> newest + ofChunk(chunk) }

    private fun ofChunk(chunk: List<Long>): Map<Long, Pair<Long, Long>> {
        val narrow =
            try {
                oneRowPerThread(chunk) ?: refused("no cursor")
            } catch (rejected: IllegalArgumentException) {
                refused(rejected.javaClass.simpleName)
            } catch (rejected: SQLiteException) {
                refused(rejected.javaClass.simpleName)
            }
        return narrow?.takeIf { it.isNotEmpty() } ?: resolver.plainNewestByDate(uri, chunk)
    }

    /** Null when the provider hands back no cursor. */
    private fun oneRowPerThread(chunk: List<Long>): Map<Long, Pair<Long, Long>>? =
        resolver.queryNewestPerThread(uri, table, chunk)?.use {
            buildMap { while (it.moveToNext()) putIfAbsent(it.getLong(0), it.getLong(1) to it.getLong(2)) }
        }

    /** Logs how the sub-select was refused, a type or a few fixed words and never a row, and answers "no rows". */
    private fun refused(how: String): Nothing? {
        Log.w(TAG, "$table: newest-per-thread sub-select refused ($how); reading every row")
        return null
    }

    private companion object {
        const val TAG = "SmsOrg/Db"
    }
}

/**
 * Thread id to (`_id`, date) of its newest message by date, read with a **plain** selection and reduced here: for the
 * drafts mark, where a missed row would let a draft read as sent, and for previews on a provider that will not run
 * [queryNewestPerThread] ([NewestPerThread]). **Every row of every thread asked about comes back**, so the rows read
 * grow with messages per thread (docs/07 TC-PERF-03). A null cursor throws.
 */
internal fun ContentResolver.plainNewestByDate(
    uri: Uri,
    threadIds: List<Long>,
): Map<Long, Pair<Long, Long>> {
    val newest = mutableMapOf<Long, Pair<Long, Long>>()
    for (chunk in threadIds.chunked(PREVIEW_CHUNK)) {
        val cursor =
            checkNotNull(
                query(
                    uri,
                    arrayOf(Telephony.Sms.THREAD_ID, Telephony.Sms._ID, Telephony.Sms.DATE),
                    "${Telephony.Sms.THREAD_ID} IN (${List(chunk.size) { "?" }.joinToString(",")})",
                    chunk.map { it.toString() }.toTypedArray(),
                    null,
                ),
            ) { "the provider returned no cursor" }
        cursor.use { while (it.moveToNext()) newest.keepNewer(it.getLong(0), it.getLong(1), it.getLong(2)) }
    }
    return newest
}

private fun MutableMap<Long, Pair<Long, Long>>.keepNewer(
    thread: Long,
    id: Long,
    date: Long,
) {
    val known = this[thread]
    if (known == null || date > known.second) this[thread] = id to date
}
