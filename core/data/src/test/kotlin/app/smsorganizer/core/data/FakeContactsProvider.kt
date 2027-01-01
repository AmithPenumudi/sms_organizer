package app.smsorganizer.core.data

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract

/**
 * A stand-in for the system Contacts provider, answering `PhoneLookup` and
 * `Phone.CONTENT_FILTER_URI` queries.
 *
 * Robolectric has no Contacts provider. A fake *repository* would test nothing:
 * the job of [PhoneLookupContactRepository] is the two filter URIs, the column
 * names and the caching around them, so the test has to go through a real
 * `ContentResolver` and a real `Cursor`. The numbers are synthetic (CLAUDE.md).
 *
 * Neither direction's **matching** is emulated, and both are keyed by the exact
 * filter term a test asks for. `PhoneLookup` matches number formats and
 * `Phone.CONTENT_FILTER_URI` matches display names by a rule the platform never
 * documents -- prefix, substring or token -- so a fake that picked one would be
 * asserting on a platform behaviour this repo has invented. What the tests pin
 * instead is the URI asked for, and docs/07 §7.2 carries what a phone still
 * owes.
 */
class FakeContactsProvider : ContentProvider() {
    /** The contact saved under each exact number a test looks up. */
    var contacts: Map<String, SavedContact> = emptyMap()

    /** Phone numbers, keyed by the exact name a test filters on. */
    var numbersByName: Map<String, List<String>> = emptyMap()

    /** The number on each row the contact picker can hand back, by that row's uri. */
    var pickedRows: Map<String, String?> = emptyMap()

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
        if (uri.toString() in pickedRows) return pickedCursor(uri, projection)
        return if (PHONE_PATH in uri.pathSegments) nameFilterCursor(uri, projection) else lookupCursor(uri, projection)
    }

    private fun lookupCursor(
        uri: Uri,
        projection: Array<out String>?,
    ): Cursor {
        val columns = projection ?: arrayOf(DISPLAY_NAME, PHOTO_URI)
        val match = contacts[uri.lastPathSegment]
        return MatrixCursor(columns).apply {
            match?.let { contact -> addRow(columns.map(contact::valueOf)) }
        }
    }

    /**
     * One row per number, which is what the phone table is: a contact with a
     * mobile and a landline is two rows under one name, and that is the shape
     * that makes de-duplicating the suffixes worth anything.
     */
    private fun nameFilterCursor(
        uri: Uri,
        projection: Array<out String>?,
    ): Cursor {
        val columns = projection ?: arrayOf(NUMBER)
        return MatrixCursor(columns).apply {
            numbersByName[uri.lastPathSegment].orEmpty().forEach { number ->
                addRow(columns.map { if (it == NUMBER) number else null })
            }
        }
    }

    private fun pickedCursor(
        uri: Uri,
        projection: Array<out String>?,
    ): Cursor {
        val columns = projection ?: arrayOf(NUMBER)
        val number = pickedRows[uri.toString()]
        return MatrixCursor(columns).apply { addRow(columns.map { if (it == NUMBER) number else null }) }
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

    /**
     * One row of `PhoneLookup`, in the four columns this app reads.
     *
     * [lookupKey] and [contactId] are what a lookup uri is built from (step
     * 1.7c). They are defaulted so that the tests about names and photos say
     * nothing about them, and [lookupKey] is nullable so that one test can be a
     * provider that answers with a name and no way to address the contact.
     */
    data class SavedContact(
        val name: String,
        val photoUri: String? = null,
        val lookupKey: String? = "lookup:$name",
        val contactId: Long = 7,
    ) {
        /** The value this row carries in [column], by name, so a projection in any order is served correctly. */
        fun valueOf(column: String): Any? =
            when (column) {
                PHOTO_URI -> photoUri
                LOOKUP_KEY -> lookupKey
                CONTACT_ID -> contactId
                else -> name
            }
    }

    private companion object {
        const val DISPLAY_NAME = ContactsContract.PhoneLookup.DISPLAY_NAME
        const val PHOTO_URI = ContactsContract.PhoneLookup.PHOTO_URI
        const val LOOKUP_KEY = ContactsContract.PhoneLookup.LOOKUP_KEY
        const val CONTACT_ID = ContactsContract.PhoneLookup.CONTACT_ID
        val NUMBER: String = ContactsContract.CommonDataKinds.Phone.NUMBER

        /**
         * `content://com.android.contacts/data/phones/filter/Sakura`, as against
         * `content://com.android.contacts/phone_lookup/+919876500000`. Matched on
         * a path segment rather than on the last one, because the last one is the
         * filter term and that is whatever a test typed.
         */
        val PHONE_PATH: String =
            ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI
                .lastPathSegment
                .orEmpty()
    }
}
