package app.smsorganizer.core.model

/**
 * One multimedia message as it was downloaded, before anything has been stored
 * or decided (`02-architecture.md` §4.1).
 *
 * The MMS counterpart of [IncomingSms], and deliberately not the same type: an
 * MMS has several parts, several recipients and a subject, and its timestamps
 * are kept in seconds once they reach the provider. What it has in common with
 * an SMS is the order it is handled in -- store, classify, notify -- and that
 * order lives in the use cases rather than in the shape of the message.
 *
 * Nothing here is an Android type: a photo arrives as a `ByteArray`, and the
 * parser that produced it lives in `core:telephony` (docs/03 §1).
 *
 * @param from the sender, as the PDU gave it and with `/TYPE=PLMN` already
 *   stripped -- or **null** where the carrier left `From` for the network to
 *   fill in, which the spec allows. Nothing above the data layer may act on a
 *   null: the sender is then taken from the notification row this download
 *   replaces (step 1.5d-i), and a message with neither is not stored at all,
 *   because there is nothing to ask `getOrCreateThreadId` for.
 * @param to every recipient the message names, which on a one-to-one message is
 *   this phone and nobody else. Kept whole, because which conversation a group
 *   message belongs to is decided from it (docs/04 §2).
 * @param subject what the sender titled it, if anything. Rare, and never the
 *   body: a message with a subject and no text part still has no text.
 * @param sentAt the `Date` the sender's network stamped on it, epoch
 *   milliseconds, or the arrival time where the carrier omitted it.
 * @param receivedAt when this phone finished downloading it, epoch
 *   milliseconds, from our clock.
 * @param messageId the carrier's own `Message-ID`. The only field in a
 *   downloaded MMS that identifies the message, and so what the de-duplication
 *   check uses -- an SMS has to be matched on its own content because it has
 *   nothing better (docs/02 §4.1).
 * @param transactionId the `X-Mms-Transaction-ID` that tied the WAP push to this
 *   download. Stored because the provider has a column for it and another app
 *   may read it; this app does not.
 * @param bodyContentType the content type of the body as a whole, e.g.
 *   `application/vnd.wap.multipart.related`. The provider keeps it in `ct_t`.
 */
data class IncomingMms(
    val from: String?,
    val to: List<String>,
    val subject: String?,
    val parts: List<IncomingMmsPart>,
    val sentAt: Long,
    val receivedAt: Long,
    val messageId: String?,
    val transactionId: String?,
    val bodyContentType: String,
    val subscriptionId: Int = Message.UNKNOWN_SUBSCRIPTION,
) {
    /**
     * The message as the classifier sees it: every `text/plain` part, in order,
     * joined with a newline.
     *
     * The same rule the read path applies on the way back out of the provider,
     * and the same join, so that a message is never classified on one body and
     * displayed with another -- and so the SMIL layout part, which is markup and
     * not words, is in neither. A photo with no caption has an empty body, which
     * is a real answer: there is nothing in it to classify on but the sender.
     */
    val text: String get() = parts.filter { it.isBody }.mapNotNull { it.text }.joinToString(separator = "\n")

    /**
     * Whether this message is addressed to a group rather than to this phone
     * alone (step 2.20).
     *
     * More than one recipient, which is AOSP's own rule and already the one
     * this app threads by: a one-to-one message names exactly one recipient and
     * that recipient is us, so two or more are people and the message belongs
     * to all of them (`04-data-storage.md` §2). Written here, on the message,
     * rather than a second time wherever it is asked -- `TelephonyMmsDataSource`
     * decides the thread by it and `ClassifyAndNotify` decides a block by it,
     * and those two must never be able to disagree about what a group is.
     *
     * **Only a downloaded message can answer this.** The push that announced it
     * carries no recipients at all ([IncomingMmsNotification]), which is why a
     * block is applied when the message lands and not when it is announced
     * (ADR-0048).
     */
    val isGroup: Boolean get() = to.size > 1
}

/**
 * One part of a downloaded message: a line of text, a photo, or the SMIL
 * document that says how the sender arranged them.
 *
 * Not a `data class`: it holds a `ByteArray`, whose generated `equals` would
 * compare identities while looking as though it compared bytes. [toString] is
 * replaced for the reason the parser's own types replace theirs -- a generated
 * one prints the text and the bytes, and `CLAUDE.md` forbids a message body in
 * a log outside debug builds.
 *
 * @param name what to call it: its `Content-Location`, or the `name` its content
 *   type carried. Goes in the provider's `cl` and `name` columns. This app does
 *   not read it back -- an [Attachment] is a uri and a content type -- but it is
 *   the only record of what the sender called the file, and other messaging apps
 *   show it.
 * @param text the decoded text, where the part has any. The provider stores a
 *   text part's content in a column rather than in a file, so a part with text
 *   is a different write from a part without -- which is the whole reason this
 *   is `null` rather than an empty string for a photo.
 * @param data the bytes as they arrived, after any transfer encoding was undone.
 */
class IncomingMmsPart(
    val contentType: String,
    val name: String?,
    val contentId: String?,
    val text: String?,
    val data: ByteArray,
) {
    /**
     * Whether this part is the message's words.
     *
     * `text/plain` exactly, because that is what the read path joins into a
     * body: the SMIL part is text too and is markup rather than words, and a
     * `text/html` part no phone sends would be an attachment on the way back in
     * either case. Write and read have to agree on this or a message would be
     * classified on words it does not show.
     */
    val isBody: Boolean get() = contentType == TEXT_PLAIN

    override fun toString(): String = "IncomingMmsPart(contentType=$contentType, bytes=${data.size})"

    private companion object {
        const val TEXT_PLAIN = "text/plain"
    }
}
