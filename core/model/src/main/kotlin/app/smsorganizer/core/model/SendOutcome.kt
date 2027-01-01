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
    ) : SendOutcome {
        companion object {
            /**
             * `SmsManager.RESULT_ERROR_GENERIC_FAILURE`, for a send the platform
             * refused outright -- it threw instead of accepting the message, so
             * there is no per-part result to read a code from.
             *
             * Duplicated rather than referenced because this module is pure JVM
             * and cannot see `android.telephony` (docs/03 §1). `SmsSenderTest`
             * asserts the two are still the same number, and the platform's own
             * code is used rather than one of our own so that the error-code
             * column holds only values another SMS app would also write.
             */
            const val GENERIC_FAILURE = 1
        }
    }

    /**
     * It is on its way, or on its way again.
     *
     * Back to the outbox with no error. Written by a retry rather than by a
     * first send -- the insert already lands in the outbox -- and it is what
     * makes [Sent]'s rule safe: a success never overwrites a [Failed] row, so a
     * message that failed has to be put back here before it can be sent again.
     */
    data class Sending(
        /** When this attempt started: the row's date, so that a retry does not look stalled while it is in flight. */
        val at: Long,
    ) : SendOutcome

    /** A delivery report said it arrived. */
    data object Delivered : SendOutcome

    /** A delivery report said it did not. The message still left this phone. */
    data object NotDelivered : SendOutcome
}
