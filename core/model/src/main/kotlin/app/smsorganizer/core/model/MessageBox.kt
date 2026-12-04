package app.smsorganizer.core.model

/**
 * Where a message sits, from the provider's `type` column
 * (`04-data-storage.md` §2).
 */
enum class MessageBox {
    INBOX,
    SENT,
    DRAFT,
    OUTBOX,
    FAILED,
    QUEUED,

    /** A `type` this version of Android has and we do not know about. */
    UNKNOWN,
}
