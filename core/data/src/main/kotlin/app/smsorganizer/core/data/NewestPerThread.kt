package app.smsorganizer.core.data

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.provider.Telephony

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
 * a selection, neither of which AOSP documents (ADR-0037 records the decision and the alternatives). **Observed:** the
 * API 34 emulator's provider (one image, software-emulated) accepted it on both tables (docs/07 TC-PERF-03).
 * **Not observed:** any other provider, the owner's phone included (device row 2.8j-a). **There is deliberately no
 * fallback read for a provider that refuses** (`docs/10` §4 rule 11: a guard for a fault nobody has seen is rejected).
 * A refusal is an `IllegalArgumentException` or a `SQLiteException`, which the preview's existing fail-open covers: the
 * snippet stays blank and the next emission tries again, as for any other refusal. If the row finds a provider that
 * refuses, the fallback comes back with that refusal quoted as its observation.
 */
internal fun ContentResolver.queryNewestPerThread(
    uri: Uri,
    table: String,
    chunk: List<Long>,
): Cursor =
    checkNotNull(
        query(
            uri,
            arrayOf(Telephony.Sms.THREAD_ID, Telephony.Sms._ID, Telephony.Sms.DATE),
            narrowSelection(table, chunk.size),
            chunk.map { it.toString() }.toTypedArray(),
            "${Telephony.Sms.DATE} DESC",
        ),
    ) { "the provider returned no cursor" }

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
 * Thread id to (`_id`, date) of its newest message by date, read with a **plain** selection and reduced here. Not
 * [queryNewestPerThread]: a real phone's provider refuses that sub-select (docs/07 row 2.8j-a), and a draft left
 * unmarked reads as sent. **Every row of every thread asked about comes back**, so this is for the few threads that
 * hold a draft and not for a whole inbox. A null cursor throws.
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
