package app.smsorganizer.core.model

/**
 * A message the user has asked to send later (FR-M21, step 2.6, ADR-0024). It is **not** a message
 * yet: nothing is in the provider until it fires, so no other app reads it as sent (TC-SCHED-02).
 *
 * @property body the text. **Empty once the message is `CANCELLED` or `SENT`**: a final row is kept as a
 *   tombstone, so an absent row never means "sent", and keeps no text the user decided against or the
 *   provider already holds (ADR-0024).
 * @property fireAt epoch milliseconds, absolute, so a clock or timezone change needs no handling.
 * @property subscriptionId the SIM to send from, or `Message.UNKNOWN_SUBSCRIPTION` for the default.
 */
data class ScheduledMessage(
    val id: Long,
    val address: String,
    val body: String,
    val subscriptionId: Int,
    val fireAt: Long,
    val state: ScheduledState,
    val createdAt: Long,
    /** When a fire claimed it (`SENDING`), so a send in flight is not mistaken for an interrupted one. */
    val claimedAt: Long? = null,
)

/**
 * Where a scheduled message is. The first is the only one that can still fire; the last four are
 * final and are kept for [RETENTION_DAYS] so that **a row that is absent is never the result of a
 * cancel or a send** (ADR-0024 decision 5).
 */
enum class ScheduledState {
    PENDING,

    /** Claimed to fire. A process that dies here leaves it: the message may or may not have gone. */
    SENDING,

    /**
     * **The provider owns it now.** Not "it went": a message handed to the platform whose radio then refused is `SENT`
     * here, because it is an ordinary outgoing message with its own failed bubble and Retry, and a second Retry on this
     * row would send it twice (ADR-0024 decision 7). Do not read this as a delivery receipt.
     */
    SENT,
    CANCELLED,

    /**
     * **It never reached the provider**: the platform refused to take it (role lost, permission revoked, no text to
     * send). Nothing was sent and no bubble exists, so a retry cannot duplicate it.
     */
    FAILED,

    /** Found more than an hour overdue; never attempted, and not sent on its own (ADR-0024 decision 6). */
    MISSED,

    /**
     * A process died after the claim: **the message may or may not have gone**. Kept apart from [FAILED] because the
     * words differ and so does the advice -- a blind retry here can send twice.
     */
    INTERRUPTED,
    ;

    val isFinal: Boolean get() = this != PENDING && this != SENDING

    companion object {
        const val RETENTION_DAYS = 30
    }
}
