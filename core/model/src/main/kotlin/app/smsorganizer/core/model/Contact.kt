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
)
