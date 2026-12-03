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

    /** Decided by the on-device model (phase 2.4). */
    ML,

    /** The sender is a plain phone number and the body held no OTP. */
    PHONE_NUMBER,

    /** Nothing matched; we fall back to PERSONAL rather than hide a message. */
    DEFAULT,
}
