package app.smsorganizer.core.model

/**
 * The answer to "Why this category?" (docs/05 §7): where a conversation is, and
 * which signal put it there. Words are the screen's; this is only the fact.
 */
data class CategoryExplanation(
    val category: Category,
    val basis: Basis,
) {
    /** Which signal decided it: a [Reason], or one of the two answers that have none. */
    enum class Basis {
        /** The user moved this sender themselves (`Reason.USER_OVERRIDE`). */
        YOUR_CHOICE,

        /** The sender is a saved contact (`Reason.CONTACT`). */
        CONTACT,

        /** The DLT header's suffix (`Reason.DLT_SUFFIX`). */
        DLT_SUFFIX,

        /** What the message says (`Reason.CONTENT`). */
        CONTENT,

        /**
         * The sender is a plain number, but what the message says clearly pointed one way (`Reason.NUMBER_CONTENT`).
         */
        NUMBER_CONTENT,

        /** The on-device model (`Reason.ML`). */
        ML,

        /** A plain phone number with no OTP in it (`Reason.PHONE_NUMBER`). */
        PHONE_NUMBER,

        /** Nothing matched, so Personal (`Reason.DEFAULT`). */
        DEFAULT,

        /** A group is always Personal (docs/05 §7); it has no label to read. */
        GROUP,

        /**
         * A message that **can** be sorted has no label yet, so the conversation is shown under Personal until the scan or
         * the download reaches it.
         */
        NOT_SORTED_YET,

        /**
         * Nothing has been received in this conversation, only messages the user sent (or none at all), so nothing in it
         * is ever classified and it stays under Personal (step 2.34). Not [NOT_SORTED_YET]: that promises a sorting.
         */
        NOTHING_RECEIVED,
    }
}
