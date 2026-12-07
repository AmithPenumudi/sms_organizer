package app.smsorganizer.core.model

/**
 * Everything a second attempt at a waiting message needs (step 1.5d-ii).
 *
 * Read out of the `M-Notification.ind` row rather than carried down from the
 * screen, for the reason `RetrySend` re-reads the message it is asked to send
 * again: the tap acts on what the provider says *now*. Between the bubble being
 * drawn and the user tapping it, the message may have arrived, the row may have
 * been deleted, or the carrier's expiry may have passed -- and the row is the
 * only thing that knows.
 *
 * It is also why the MMSC url is not in [MmsWaiting] and so not in the UI
 * state. Nothing above the data layer has any use for it: it goes from the
 * provider to the platform's own MmsService and is never parsed, followed or
 * logged by this app (docs/02 §4.1).
 *
 * @param messageId the `_id` of the row that stands for the message. It travels
 *   into the download's result so that a failure can be written back onto it
 *   (step 1.5d-i).
 * @param contentLocation `ct_l`, the carrier's own url for the message.
 * @param subscriptionId which SIM the push arrived on, because the message
 *   belongs to that SIM's conversation and the downloaded PDU does not say
 *   (docs/04 §2).
 * @param expiresAt when the carrier stops holding the message, in milliseconds,
 *   or null where it never said. Past it there is nothing left to fetch.
 */
data class MmsDownloadRequest(
    val messageId: Long,
    val contentLocation: String,
    val subscriptionId: Int,
    val expiresAt: Long? = null,
)
