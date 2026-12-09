package app.smsorganizer.core.model

/**
 * One message from `content://sms` (`04-data-storage.md` §2).
 *
 * [timestamp] is always epoch milliseconds. The provider is not consistent about
 * that -- SMS `date` is milliseconds and MMS `date` is seconds -- so the unit is
 * settled in the data source and never leaves it ambiguous. [sentAt] is the same
 * unit and the same promise, on the other of the two date columns.
 *
 * [id] identifies it only together with [kind]: the SMS and MMS tables both
 * count `_id` from 1 (`04-data-storage.md` §3).
 *
 * [box] and [delivery] answer two different questions -- did it leave this
 * phone, and did it reach the other one -- and the provider keeps them in two
 * columns. Collapsing them would offer a Retry button for a message sitting on
 * the recipient's phone.
 */
data class Message(
    val id: Long,
    val threadId: Long,
    val address: String,
    val body: String,
    val timestamp: Long,
    /**
     * When the *sender's* network says the message was sent -- the provider's
     * `date_sent` -- in epoch milliseconds, or null when there is no answer.
     *
     * A different question from [timestamp], and a different clock: `date` is
     * when this phone wrote the row and `date_sent` is a claim made by somebody
     * else's network (`04-data-storage.md` §2). FR-M20 asks for both, which is
     * why this is here at all; the de-duplication check in
     * `TelephonySmsDataSource` has read the column since 1.3a without ever
     * carrying it up.
     *
     * **Null is the ordinary case, not an error**, and it is why the type is
     * nullable rather than a `Long` defaulting to 0. A carrier may not populate
     * the column, the platform writes nothing into it for a message this phone
     * composed, and a null integer column reads back through `Cursor.getLong`
     * as 0 -- so a non-null type here would put "1 January 1970" on a details
     * screen and call it the time the sender sent it (TC-DET-01).
     */
    val sentAt: Long? = null,
    val box: MessageBox,
    val isRead: Boolean,
    val subscriptionId: Int = UNKNOWN_SUBSCRIPTION,
    val delivery: DeliveryStatus = DeliveryStatus.NONE,
    /**
     * Which table it came from. Defaulted, because everything that *writes* a
     * message writes an SMS: v1 receives MMS and does not send it (FR-M5).
     */
    val kind: MessageKind = MessageKind.SMS,
    /** Empty for every SMS, and for an MMS whose parts have not arrived yet. */
    val attachments: List<Attachment> = emptyList(),
    /**
     * Set only on an MMS the carrier has announced and the phone has not
     * fetched -- the `M-Notification.ind` row of `04-data-storage.md` §2. Null
     * is the ordinary case and means the message is here: every SMS, and every
     * MMS with its parts. A message with this set has an empty [body] and no
     * [attachments], because there is nothing yet to put in them.
     */
    val waiting: MmsWaiting? = null,
) {
    companion object {
        /** `sub_id` is -1 on single-SIM phones (`04-data-storage.md` §2). */
        const val UNKNOWN_SUBSCRIPTION = -1
    }
}
