package app.smsorganizer.core.telephony

/**
 * A downloaded multimedia message: what the sender composed, as the carrier's
 * `M-Retrieve.conf` hands it back.
 *
 * Both this and [MmsPart] replace their `toString`, for one reason: a generated
 * one prints every field, and these two hold a subject, a full number and the
 * message body. One `Log.d(TAG, "$message")` anywhere in the receive path would
 * put all three in logcat, which CLAUDE.md forbids outside debug builds. What
 * they print instead names the shape of the message and nothing a person wrote.
 *
 * @param contentType the body's own `Content-Type`. The spec makes it the last
 *   header and so the frame of the body, and the provider keeps it in a column
 *   of its own (`ct_t`, docs/04 §2) -- which is what a reader uses to tell a
 *   multipart from a bare photo without re-deriving it from the parts.
 */
internal data class MmsMessage(
    val transactionId: String?,
    val messageId: String?,
    val from: String?,
    val to: List<String>,
    val subject: String?,
    val sentAt: Long,
    val contentType: String,
    val parts: List<MmsPart>,
) {
    override fun toString(): String = "MmsMessage(parts=${parts.size}, sentAt=$sentAt)"
}

/**
 * One part of a message: a line of text, a photo, or the SMIL document that
 * says how the sender arranged them.
 *
 * @param name what to call the part -- its `Content-Location`, or the `name`
 *   its content type carried. Goes in the provider's `cl` column, which is
 *   what [TelephonyMmsDataSource] reads back.
 * @param text the decoded text, for a text part only; `null` for a photo.
 * @param data the bytes as they arrived, after any transfer encoding is undone.
 *
 * Not a `data class`, unlike [MmsMessage]: it holds a `ByteArray`, whose
 * generated `equals` would compare identities while looking as though it
 * compared bytes.
 */
internal class MmsPart(
    val contentType: String,
    val name: String?,
    val contentId: String?,
    val text: String?,
    val data: ByteArray,
) {
    override fun toString(): String = "MmsPart(contentType=$contentType, bytes=${data.size})"
}
