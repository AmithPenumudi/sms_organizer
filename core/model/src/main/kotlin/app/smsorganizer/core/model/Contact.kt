package app.smsorganizer.core.model

/**
 * A saved contact behind a phone number, for FR-M14.
 *
 * [photoUri] is the provider's `content://` string, not a loaded image: the
 * screens hand it to the image loader, and nothing below the UI holds a bitmap.
 */
data class Contact(
    val name: String,
    val photoUri: String? = null,
    /**
     * `ContactsContract.Contacts.CONTENT_LOOKUP_URI` for this contact, as a
     * string, or null when the provider gave nothing to build one from
     * (step 1.7c, FR-M17).
     *
     * It rides along with the name rather than being fetched when somebody wants
     * to open the contact, because it comes out of the same `PhoneLookup` row
     * and asking again would be a second IPC round trip for two columns the
     * first query could have carried. The cache this repository keeps therefore
     * holds it too, and the contacts `ContentObserver` invalidates all of it
     * together -- a contact that is renamed, merged or deleted must not leave a
     * stale uri behind.
     *
     * Null is not a failure anyone has to be told about: it means the one action
     * that needs it (open the contact) is not offered, which `ContactTarget`
     * states. The name and the photo are unaffected.
     */
    val lookupUri: String? = null,
)
