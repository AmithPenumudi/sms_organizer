package app.smsorganizer.core.model

/**
 * Whether a message this phone sent arrived, from the provider's `status`
 * column (`04-data-storage.md` §2).
 *
 * Not the same question as [MessageBox]: `type` says whether the message left
 * this phone and `status` says whether it reached the other one, and a message
 * can perfectly well be `SENT` and never delivered. [SendOutcome] keeps the two
 * apart on the way in for the same reason.
 *
 * [NONE] is the normal state of almost every row. A received message has no
 * delivery status at all, and a sent one has none until its report comes back --
 * which, on a carrier that does not return reports, is never.
 */
enum class DeliveryStatus {
    /** Nothing is known: no report was asked for, or none has come back yet. */
    NONE,

    /** The service centre has the message and is still trying to hand it over. */
    PENDING,

    /** A report said it arrived. */
    DELIVERED,

    /** A report said it did not. The message still left this phone. */
    NOT_DELIVERED,
}
