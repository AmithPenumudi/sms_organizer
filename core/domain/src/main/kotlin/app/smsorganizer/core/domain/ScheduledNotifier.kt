package app.smsorganizer.core.domain

/** Why a scheduled message did not go, for what the user is told (FR-M21, step 2.6c). */
enum class ScheduledProblem {
    /** More than an hour late: never attempted, and never sent on its own (ADR-0024 decision 6). */
    MISSED,

    /** It never reached the provider (role lost, permission revoked): nothing was sent, so a retry cannot duplicate
     * it. */
    FAILED,

    /** The process died while sending: **it may or may not have gone**. */
    INTERRUPTED,

    /** An alarm fired and there is **no row at all**: the database was recreated or could not be read. */
    VANISHED,
}

/**
 * Tells the user that a scheduled message did not go (FR-M21, step 2.6c), on the `send_failed` channel.
 *
 * **What it is given is the whole of what it can say**: a saved contact's name or null, and a time. There is no body
 * and no address parameter, so a notification that leaks either (CLAUDE.md) cannot be written, not merely is not.
 * [id] is the scheduled message's own, never a conversation's or a message's.
 */
interface ScheduledNotifier {
    fun notifyNotSent(
        id: Long,
        problem: ScheduledProblem,
        savedName: String?,
        fireAt: Long?,
    )

    /** Takes the notification down once the message has left the state it described. */
    fun cancelNotSent(id: Long)
}
