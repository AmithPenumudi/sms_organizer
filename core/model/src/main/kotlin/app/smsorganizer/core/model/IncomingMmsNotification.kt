package app.smsorganizer.core.model

/**
 * The push that says a multimedia message is waiting, on its way to being
 * stored (step 1.5d-i).
 *
 * The MMS counterpart of [IncomingSms] for the half of a message that arrives
 * *first*. [IncomingMms] is what a download produced; this is what the carrier
 * announced, and the two are deliberately different types: this one has no body,
 * no parts and no `Message-ID`, and it is all the phone knows until the fetch
 * either works or does not.
 *
 * Nothing here is an Android type, and nothing here is a PDU: the codec that
 * read those bytes lives in `core:telephony` (docs/03 §1).
 *
 * @param from the sender, with `/TYPE=PLMN` already stripped. Not nullable,
 *   although the field is optional in the spec: with no address there is nothing
 *   to ask `getOrCreateThreadId` for, so a notification that names nobody is
 *   never built into one of these -- the receiver fetches it and hopes the
 *   downloaded message names its sender (docs/06 1.5d-i).
 * @param subject what the sender titled it, if anything. The one part of the
 *   message itself that arrives before the download.
 * @param contentLocation where the message can be fetched from. Stored because
 *   it is the only thing a later attempt needs; it goes to the platform and is
 *   never opened by this app, which has no `INTERNET` permission (NFR-1).
 * @param transactionId the carrier's name for this transfer, and the key a
 *   redelivered push is recognised by -- the only identifier a notification
 *   carries, where a downloaded message has the carrier's `Message-ID`.
 * @param sizeBytes the size the carrier claims, or 0 when it did not say.
 * @param expiresAt when the carrier stops holding it, epoch milliseconds, or
 *   null when the push did not say.
 * @param receivedAt when the push reached this phone, epoch milliseconds. A
 *   notification carries no `Date` of its own, so this is what the message is
 *   sorted by until the download gives it a better one.
 *
 * `toString` is replaced for the reason the parser's own types replace theirs:
 * this holds a sender and a subject, and a generated one would put both in
 * logcat the first time anything in the receive path interpolated it
 * (CLAUDE.md).
 */
data class IncomingMmsNotification(
    val from: String,
    val subject: String?,
    val contentLocation: String,
    val transactionId: String,
    val sizeBytes: Long,
    val expiresAt: Long?,
    val receivedAt: Long,
    val subscriptionId: Int = Message.UNKNOWN_SUBSCRIPTION,
) {
    override fun toString(): String =
        "IncomingMmsNotification(sizeBytes=$sizeBytes, expiresAt=$expiresAt, subscriptionId=$subscriptionId)"
}
