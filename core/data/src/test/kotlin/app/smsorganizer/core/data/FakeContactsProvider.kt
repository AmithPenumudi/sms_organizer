package app.smsorganizer.core.data

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract

/**
 * A stand-in for the system Contacts provider, answering `PhoneLookup` queries.
 *
 * Robolectric has no Contacts provider. A fake *repository* would test nothing:
 * the job of [PhoneLookupContactRepository] is the lookup URI, the column names
 * and the caching around them, so the test has to go through a real
 * `ContentResolver` and a real `Cursor`. The numbers are synthetic (CLAUDE.md).
 */
class FakeContactsProvider : ContentProvider() {
    /** Contact name and photo URI, keyed by the exact number a test looks up. */
    var contacts: Map<String, Pair<String, String?>> = emptyMap()

    /** Every `query` this provider has served, so a test can count lookups. */
    val queriedUris = mutableListOf<Uri>()

    /** Set when the test is standing in for a revoked `READ_CONTACTS`. */
    var denyAccess = false

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        queriedUris += uri
        if (denyAccess) throw SecurityException("Permission Denial: READ_CONTACTS")
        val columns = projection ?: arrayOf(DISPLAY_NAME, PHOTO_URI)
        val match = contacts[uri.lastPathSegment]
        return MatrixCursor(columns).apply {
            match?.let { (name, photo) ->
                addRow(columns.map { if (it == PHOTO_URI) photo else name })
            }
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

    private companion object {
        const val DISPLAY_NAME = ContactsContract.PhoneLookup.DISPLAY_NAME
        const val PHOTO_URI = ContactsContract.PhoneLookup.PHOTO_URI
    }
}
