package app.smsorganizer.core.data

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri

/**
 * A Telephony provider **backed by a real SQLite database**, for the one question [FakeTelephonyProvider] cannot
 * answer:
 * what a selection *means* when an engine runs it. The fake parses a narrow grammar and applies it in Kotlin; a sub-
 * select
 * that picks "the newest row per thread" is exactly where a Kotlin re-implementation and SQLite could disagree, and a
 * test
 * that only the fake ran would then be testing the fake (docs/07 §3.6, §5.1).
 *
 * It models only what the inbox's preview path reads: the `sms` table, the `pdu` table (the provider's own name for the
 * MMS rows behind `content://mms`), the `part` table, and static `conversations` and `canonical-addresses` lists. The
 * table names are the real provider's, because the narrow read names them. Every row is synthetic.
 *
 * It records each query's rows returned, so a test can say how many rows a read cost and not only how many reads
 * there were.
 */
class SqliteTelephonyProvider : ContentProvider() {
    private val db: SQLiteDatabase = SQLiteDatabase.create(null)

    /** (uri authority + path, selection template, rows returned) for every query, in order. */
    val recorded = mutableListOf<Triple<String, String?, Int>>()

    /** The thread list the provider reports, as rows keyed by column. */
    var conversations: List<Map<String, Any?>> = emptyList()

    /** When set, any selection containing a sub-select is refused, as a provider that does not allow one would. */
    var refuseSubselects = false

    /** How many selections were refused for that reason. */
    var refusals = 0

    init {
        db.execSQL(
            "CREATE TABLE sms (_id INTEGER PRIMARY KEY, thread_id INTEGER, address TEXT, body TEXT, " +
                "date INTEGER, type INTEGER, read INTEGER)",
        )
        db.execSQL(
            "CREATE TABLE pdu (_id INTEGER PRIMARY KEY, thread_id INTEGER, date INTEGER, " +
                "msg_box INTEGER, read INTEGER)",
        )
        db.execSQL("CREATE TABLE part (_id INTEGER PRIMARY KEY, mid INTEGER, ct TEXT, text TEXT)")
    }

    fun insertSms(
        id: Long,
        thread: Long,
        date: Long,
        body: String,
    ) {
        db.insert(
            "sms",
            null,
            ContentValues().apply {
                put("_id", id)
                put("thread_id", thread)
                put("address", "AX-SYNTH-T")
                put("body", body)
                put("date", date)
                put("type", 1)
                put("read", 1)
            },
        )
    }

    /** [dateSeconds] is in seconds, as the MMS table holds it. */
    fun insertMms(
        id: Long,
        thread: Long,
        dateSeconds: Long,
        text: String,
    ) {
        db.insert(
            "pdu",
            null,
            ContentValues().apply {
                put("_id", id)
                put("thread_id", thread)
                put("date", dateSeconds)
                put("msg_box", 1)
                put("read", 1)
            },
        )
        db.insert(
            "part",
            null,
            ContentValues().apply {
                put("mid", id)
                put("ct", "text/plain")
                put("text", text)
            },
        )
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        if (refuseSubselects && selection.orEmpty().contains("SELECT")) {
            refusals++
            throw IllegalArgumentException("this provider does not take a sub-select")
        }
        val cursor =
            when (uri.authority) {
                "mms-sms" -> {
                    staticRows(uri, projection)
                }

                "sms" -> {
                    db.query("sms", projection, selection, selectionArgs, null, null, sortOrder)
                }

                else -> {
                    if (uri.pathSegments == listOf("part")) {
                        db.query("part", projection, selection, selectionArgs, null, null, sortOrder)
                    } else {
                        db.query("pdu", projection, selection, selectionArgs, null, null, sortOrder)
                    }
                }
            }
        recorded += Triple("${uri.authority}${uri.path.orEmpty()}", selection, cursor.count)
        return cursor
    }

    private fun staticRows(
        uri: Uri,
        projection: Array<out String>?,
    ): Cursor {
        val columns = projection?.toList().orEmpty()
        val rows =
            if (uri.pathSegments.firstOrNull() == "canonical-addresses") {
                listOf(mapOf("_id" to 1L, "address" to "AX-SYNTH-T"))
            } else {
                conversations
            }
        return MatrixCursor(columns.toTypedArray()).also { cursor ->
            rows.forEach { row -> cursor.addRow(columns.map { row[it] }) }
        }
    }

    override fun getType(uri: Uri): String? = null

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? = null

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}
