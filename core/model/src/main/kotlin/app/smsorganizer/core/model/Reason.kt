package app.smsorganizer.core.model

/**
 * Why a message landed in its category, so the UI can answer "Why this category?"
 * (FR-S9). The values are fixed by the `message_label.reason` column in
 * docs/04-data-storage.md §3 and must stay in sync with it.
 */
enum class Reason {
    /** The user moved this sender to a category themselves; outranks everything. */
    USER_OVERRIDE,

    /** The sender is a saved contact, so it is a person. */
    CONTACT,

    /** The India DLT header ended in -T, -S, -P or -G. */
    DLT_SUFFIX,

    /** Decided by what the message says: keyword scores, or an OTP in the body. */
    CONTENT,

    /**
     * A sender that is a plain number (no saved contact, no code in the body), decided by what the message says
     * **because the content was decisive** (step 2.8m, ADR-0039). Kept apart from [CONTENT] so the accuracy report and
     * "Why this category?" can tell it from a business sender's content score, and from [PHONE_NUMBER], which is
     * "a number, and nothing in the text overruled it".
     */
    NUMBER_CONTENT,

    /** Decided by the on-device model (phase 2.4). */
    ML,

    /** The sender is a plain phone number and the body held no OTP. */
    PHONE_NUMBER,

    /** Nothing matched; we fall back to PERSONAL rather than hide a message. */
    DEFAULT,
}
