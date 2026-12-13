package app.smsorganizer.core.model

/**
 * Which message, and when: the least the conversation category cache needs to
 * know about a thread's newest message (ADR-0017, ADR-0019).
 *
 * @param date epoch milliseconds, the unit the cache is ordered in. An MMS's
 *   provider date is in seconds and is converted before it gets here.
 */
data class MessageStamp(
    val ref: MessageRef,
    val date: Long,
)

/** One stored label's place in the provider: its message, and the thread it was filed under. */
data class LabelRef(
    val ref: MessageRef,
    val threadId: Long,
)
