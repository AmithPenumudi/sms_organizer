package app.smsorganizer.core.data

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.Telephony

/**
 * A stand-in for the system Telephony provider, serving rows this test put there.
 *
 * Robolectric has no Telephony provider, and a fake *repository* would test
 * nothing worth testing: the whole job of [TelephonyMessageRepository] is column
 * names, cursor handling and the two date units, so the test has to go through a
 * real `ContentResolver` and a real `Cursor` to touch any of it. The rows are
 * synthetic (CLAUDE.md), and the column list is the one `04-data-storage.md` §2
 * says we use.
 *
 * It evaluates `selection` rather than ignoring it, and assigns `_id` and
 * `thread_id` on insert rather than letting the caller choose them, because both
 * are things the repository must get right and a lenient fake would pass either
 * way.
 */
class FakeTelephonyProvider : ContentProvider() {
    /** Rows keyed by column name, in the order the provider should return them. */
    var conversations: List<Map<String, Any?>> = emptyList()
    var messages: List<Map<String, Any?>> = emptyList()

    /** The `canonical-addresses` table: recipient id to address. */
    var canonicalAddresses: Map<Long, String> = emptyMap()

    /** Every `query` this provider has served, so a test can count re-queries. */
    val queriedUris = mutableListOf<Uri>()

    /** Every `insert`, as (uri, values). */
    val inserts = mutableListOf<Pair<Uri, ContentValues>>()

    /**
     * Makes every insert return null, the way the real provider does when it
     * rejects a row. There is no way to provoke that from the outside, and the
     * caller's behaviour when it happens is worth a test of its own.
     */
    var refuseInserts = false

    /** Every `update`, as (uri, values, selection, args). */
    val updates = mutableListOf<Update>()

    data class Update(
        val uri: Uri,
        val values: ContentValues,
        val selection: String?,
        val args: List<String>,
    )

    /** How many times the `canonical-addresses` table has been read. */
    fun canonicalAddressReads() = queriedUris.count { it.pathSegments.firstOrNull() == "canonical-addresses" }

    /** How many times the conversation list itself has been read. */
    fun conversationReads() = queriedUris.count { it.pathSegments.firstOrNull() == "conversations" }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        queriedUris += uri
        val rows =
            when (uri.pathSegments.firstOrNull()) {
                "conversations" -> {
                    conversations
                }

                "canonical-addresses" -> {
                    canonicalAddresses.map { (id, address) ->
                        mapOf(CANONICAL_ID to id, CANONICAL_ADDRESS to address)
                    }
                }

                else -> {
                    messages.withIdFrom(uri).matching(selection, selectionArgs)
                }
            }
        val columns = projection ?: rows.firstOrNull()?.keys?.toTypedArray() ?: emptyArray()
        return MatrixCursor(columns).apply {
            rows.forEach { row -> addRow(columns.map { row[it] }) }
        }
    }

    /**
     * Assigns `_id` and `thread_id`, the way the real provider does, and defaults
     * `type` from the URI the row was inserted under.
     *
     * One thread per address, which is what the provider does for a one-to-one
     * SMS conversation. Threads are minted in insert order from
     * [FIRST_THREAD_ID], so a test can predict them without the hash of an
     * address appearing in an assertion.
     */
    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? {
        values?.let { inserts += uri to ContentValues(it) }
        // One exit for both, because detekt allows a function two and the row
        // below needs one of them.
        if (values == null || refuseInserts) return null
        val provided = values
        val address = provided.getAsString(Telephony.Sms.ADDRESS).orEmpty()
        val id = nextRowId++
        val row =
            buildMap<String, Any?> {
                provided.keySet().forEach { key -> put(key, provided.get(key)) }
                put(Telephony.Sms._ID, id)
                put(Telephony.Sms.THREAD_ID, threadIds.getOrPut(address) { FIRST_THREAD_ID + threadIds.size })
                if (!containsKey(Telephony.Sms.TYPE)) {
                    put(Telephony.Sms.TYPE, typeFor(uri))
                }
            }
        messages = messages + row
        return ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, id)
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int {
        val provided = values ?: return 0
        updates += Update(uri, ContentValues(provided), selection, selectionArgs?.toList().orEmpty())
        val changes = provided.keySet().associateWith { key -> provided.get(key) }
        // By index, not by value: two rows of a conversation can be equal maps,
        // and updating "every row equal to this one" is not what a WHERE does.
        val wanted = messages.indicesMatching(selection, selectionArgs).toSet()
        messages = messages.mapIndexed { index, row -> if (index in wanted) row + changes else row }
        return wanted.size
    }

    override fun getType(uri: Uri): String? = null

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    /** `content://sms/7` addresses one row; `content://sms` and `content://sms/inbox` do not. */
    private fun List<Map<String, Any?>>.withIdFrom(uri: Uri): List<Map<String, Any?>> {
        val id = uri.lastPathSegment?.toLongOrNull() ?: return this
        return filter { row -> (row[Telephony.Sms._ID] as? Long) == id }
    }

    /**
     * Evaluates a `column <op> ?` selection, ANDed, against each row.
     *
     * Deliberately narrow: anything else throws rather than quietly matching
     * everything, because a selection this fake cannot read is a selection the
     * test is no longer checking. Widen it when a real query needs it.
     */
    private fun List<Map<String, Any?>>.matching(
        selection: String?,
        selectionArgs: Array<out String>?,
    ): List<Map<String, Any?>> = indicesMatching(selection, selectionArgs).map { this[it] }

    private fun List<Map<String, Any?>>.indicesMatching(
        selection: String?,
        selectionArgs: Array<out String>?,
    ): List<Int> {
        if (selection.isNullOrBlank()) return indices.toList()
        val args = selectionArgs?.toList().orEmpty()
        val clauses =
            selection.split(" AND ").mapIndexed { index, clause ->
                val match =
                    CLAUSE.matchEntire(clause.trim())
                        ?: error("FakeTelephonyProvider cannot evaluate '${clause.trim()}' in: $selection")
                val argument =
                    args.getOrNull(index)
                        ?: error("FakeTelephonyProvider: selection has more placeholders than arguments: $selection")
                Triple(match.groupValues[1], match.groupValues[2], argument)
            }
        return indices.filter { index ->
            clauses.all { (column, operator, argument) ->
                this[index][column].satisfies(operator, argument)
            }
        }
    }

    private fun Any?.satisfies(
        operator: String,
        argument: String,
    ): Boolean {
        val mine = (this as? Number)?.toLong() ?: this?.toString()?.toLongOrNull()
        val theirs = argument.toLongOrNull()
        if (mine == null || theirs == null) {
            // Not a number on at least one side, so only equality is meaningful.
            return when (operator) {
                "=" -> this?.toString() == argument
                "!=" -> this?.toString() != argument
                else -> false
            }
        }
        return when (operator) {
            "=" -> mine == theirs
            "!=" -> mine != theirs
            ">=" -> mine >= theirs
            "<=" -> mine <= theirs
            ">" -> mine > theirs
            "<" -> mine < theirs
            else -> error("FakeTelephonyProvider cannot evaluate operator '$operator'")
        }
    }

    private var nextRowId = FIRST_ROW_ID
    private val threadIds = mutableMapOf<String, Long>()

    private companion object {
        const val CANONICAL_ID = "_id"
        const val CANONICAL_ADDRESS = "address"

        /** Not 1, so a test cannot pass by confusing an id with a thread id. */
        const val FIRST_ROW_ID = 100L
        const val FIRST_THREAD_ID = 500L

        // `!=` first, or the `=` alternative would match its tail and leave a
        // stray `!` on the column name. Step 1.4c needed it: a success is
        // written with `AND type != ?` so it cannot overwrite a failure.
        val CLAUSE = Regex("""(\w+)\s*(!=|>=|<=|=|>|<)\s*\?""")

        /**
         * `content://sms/outbox` has one path segment, not two: this read
         * `getOrNull(1)` until step 1.4, so every insert defaulted to the inbox
         * and the `sent` branch below had never once matched.
         */
        fun typeFor(uri: Uri): Int =
            when (uri.pathSegments.firstOrNull()) {
                "sent" -> Telephony.Sms.MESSAGE_TYPE_SENT
                "outbox" -> Telephony.Sms.MESSAGE_TYPE_OUTBOX
                "queued" -> Telephony.Sms.MESSAGE_TYPE_QUEUED
                else -> Telephony.Sms.MESSAGE_TYPE_INBOX
            }
    }
}
