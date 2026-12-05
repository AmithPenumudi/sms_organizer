package app.smsorganizer.core.model

/**
 * What happened to a message this app tried to send
 * (`02-architecture.md` §4.2).
 *
 * Two questions, not one, and the provider keeps them in two columns
 * (`04-data-storage.md` §2):
 *
 * - **Did it leave the phone?** `type`, which is what [Sent] and [Failed] move,
 *   and what the conversation screen draws a failed bubble from.
 * - **Did it arrive?** `status`, which is what [Delivered] and [NotDelivered]
 *   set, and which only exists at all because a delivery report was asked for.
 *
 * Keeping them apart matters: a delivery report that failed does not mean the
 * send failed, and writing it as one would offer the user a Retry button for a
 * message that is sitting on the recipient's phone.
 *
 * One sealed type rather than four repository methods, so the column names stay
 * in the data source and a caller cannot pass a `type` where a `status` belongs.
 */
sealed interface SendOutcome {
    /** Every part reached the network. */
    data object Sent : SendOutcome

    /**
     * It did not go out.
     *
     * @param errorCode what `SmsManager` reported, stored as the row's
     *   `error_code` so the UI can say more than "failed" and so a retry can
     *   tell a transient failure from a permanent one. Zero means no error,
     *   which is why [Sent] clears it rather than leaving an old value behind.
     */
    data class Failed(
        val errorCode: Int,
    ) : SendOutcome

    /** A delivery report said it arrived. */
    data object Delivered : SendOutcome

    /** A delivery report said it did not. The message still left this phone. */
    data object NotDelivered : SendOutcome
}
