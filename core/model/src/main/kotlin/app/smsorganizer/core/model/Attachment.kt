package app.smsorganizer.core.model

/**
 * One part of an MMS that is not its text (`04-data-storage.md` §2): a photo,
 * usually, and in v1 that is all this app does anything with (FR-M5).
 *
 * [uri] is the part's own `content://mms/part/{id}`, which is what opens the
 * bytes. The `_data` column next to it holds a filesystem path inside the
 * messaging provider's own storage, which this app cannot read -- so the uri is
 * the only way in, and it is kept as a `String` because `core:model` is a pure
 * JVM module and `android.net.Uri` does not exist here (docs/03 §1).
 *
 * The SMIL part every phone-built MMS carries is not one of these: it is the
 * slideshow layout rather than content, and the data source drops it.
 */
data class Attachment(
    val uri: String,
    val contentType: String,
) {
    /**
     * Whether this is a picture, and so whether a screen can draw it.
     * Everything else -- video, audio, a vCard, a PDF -- is named rather than
     * shown until there is something to open it with (docs/06 §1.5b).
     *
     * On the prefix and not an exact type: the provider hands back whatever the
     * sending phone wrote in `ct`, which is `image/jpeg` and `image/png` most
     * of the time and `image/webp`, `image/heic` or `image/gif` the rest.
     */
    val isImage: Boolean get() = contentType.startsWith(IMAGE_PREFIX)

    private companion object {
        const val IMAGE_PREFIX = "image/"
    }
}
