package app.smsorganizer.core.telephony

/**
 * An MMS waiting at the carrier, as the `M-Notification.ind` describes it
 * (OMA-TS-MMS_ENC-V1_3 §6.2).
 *
 * This is all the phone knows before it downloads anything: who it is from,
 * roughly how big it is, where to fetch it and how long that is possible for.
 * The message itself -- the picture, the text -- is not in here.
 *
 * @param contentLocation where to fetch it from. Without this there is nothing
 *   to do with the notification, so the parser refuses one that lacks it.
 * @param transactionId the carrier's name for this transfer, which has to be
 *   quoted back when acknowledging it.
 * @param from the sender, or null when the PDU leaves it to the network to
 *   fill in -- the `insert-address-token` case, which is what a phone writes
 *   for a message it sent itself (docs/04 §2).
 * @param sizeBytes how big the waiting message is, or 0 when the carrier did
 *   not say. Only a hint: it is what a "download over mobile data?" prompt
 *   would show, not a figure to allocate against.
 * @param expiresAt when the carrier stops holding it, in epoch ms, or null
 *   when it did not say. Already resolved against the moment the notification
 *   arrived, because a relative expiry means nothing without it.
 *
 * `toString` is replaced for the reason [MmsMessage] is not a data class at
 * all: this holds a sender and a subject, and the generated one would put both
 * in logcat the first time anything in the receive path interpolated it
 * (CLAUDE.md). It is a data class because the parser's tests compare whole
 * notifications; nothing compares a downloaded message.
 */
internal data class MmsNotification(
    val contentLocation: String,
    val transactionId: String,
    val from: String?,
    val subject: String?,
    val sizeBytes: Long,
    val expiresAt: Long?,
    val messageClass: Int,
) {
    /**
     * Whether this is machine traffic rather than a message from a person.
     *
     * The spec's "auto" class is how a carrier pushes its own content, and a
     * phone is not meant to notify the user about one. Step 1.5c-ii is where
     * that costs it a notification; it is read here because the only place it
     * is written down is this PDU.
     */
    val isAutomatic: Boolean get() = messageClass == CLASS_AUTO

    override fun toString(): String =
        "MmsNotification(sizeBytes=$sizeBytes, expiresAt=$expiresAt, messageClass=$messageClass)"

    companion object {
        const val CLASS_PERSONAL = 0x80
        const val CLASS_ADVERTISEMENT = 0x81
        const val CLASS_INFORMATIONAL = 0x82
        const val CLASS_AUTO = 0x83
    }
}
