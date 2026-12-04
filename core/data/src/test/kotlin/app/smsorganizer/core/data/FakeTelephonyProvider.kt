package app.smsorganizer.core.data

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri

/**
 * A stand-in for the system Telephony provider, serving rows this test put there.
 *
 * Robolectric has no Telephony provider, and a fake *repository* would test
 * nothing worth testing: the whole job of [TelephonyMessageRepository] is column
 * names, cursor handling and the two date units, so the test has to go through a
 * real `ContentResolver` and a real `Cursor` to touch any of it. The rows are
 * synthetic (CLAUDE.md), and the column list is the one `04-data-storage.md` §2
 * says we use.
 */
class FakeTelephonyProvider : ContentProvider() {
    /** Rows keyed by column name, in the order the provider should return them. */
    var conversations: List<Map<String, Any?>> = emptyList()
    var messages: List<Map<String, Any?>> = emptyList()

    /** The `canonical-addresses` table: recipient id to address. */
    var canonicalAddresses: Map<Long, String> = emptyMap()

    /** Every `query` this provider has served, so a test can count re-queries. */
    val queriedUris = mutableListOf<Uri>()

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
            when {
                uri.pathSegments.firstOrNull() == "conversations" -> {
                    conversations
                }

                uri.pathSegments.firstOrNull() == "canonical-addresses" -> {
                    canonicalAddresses.map { (id, address) ->
                        mapOf(CANONICAL_ID to id, CANONICAL_ADDRESS to address)
                    }
                }

                else -> {
                    // Honouring the thread filter rather than ignoring it is the
                    // only way a test can tell whether the repository passes the
                    // right selection; a fake that returns everything would pass
                    // either way.
                    messages.filterByThreadId(selection, selectionArgs)
                }
            }
        val columns = projection ?: rows.firstOrNull()?.keys?.toTypedArray() ?: emptyArray()
        return MatrixCursor(columns).apply {
            rows.forEach { row -> addRow(columns.map { row[it] }) }
        }
    }

    override fun getType(uri: Uri): String? = null

    private fun List<Map<String, Any?>>.filterByThreadId(
        selection: String?,
        selectionArgs: Array<out String>?,
    ): List<Map<String, Any?>> {
        val wanted = selectionArgs?.firstOrNull()?.toLongOrNull()
        if (selection == null || !selection.contains(THREAD_ID) || wanted == null) return this
        return filter { row -> (row[THREAD_ID] as? Long) == wanted }
    }

    private companion object {
        const val THREAD_ID = "thread_id"
        const val CANONICAL_ID = "_id"
        const val CANONICAL_ADDRESS = "address"
    }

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
