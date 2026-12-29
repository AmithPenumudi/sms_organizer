package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ScheduledState

/**
 * The user's own go-ahead for a scheduled message that did not go (FR-M21, step 2.6c): **Retry** for `FAILED`,
 * **Send now** for `MISSED`, **Send again** for `INTERRUPTED`. One operation, because all three are the same act:
 * the row is put back to `PENDING` at this moment and fired like any other, so the claim still gives one winner
 * and a double tap sends once.
 *
 * [from] is the state **the screen showed**, and nothing happens if the row has since moved: a stale notification
 * or a second tap is a false, not a send. The overdue rule does not stop this, because the user has just vouched for
 * the text (ADR-0024 decision 6); it stops only what the app would do alone.
 *
 * Retrying `FAILED` cannot duplicate a send, because `FAILED` means the message never reached the provider (decision
 * 7). `INTERRUPTED` can, which is why its caller asks first. The text is on the screen that offers this, never in a
 * notification (the notification has no body to re-read).
 */
class SendScheduledNow(
    private val messages: ScheduledMessageRepository,
    private val fire: FireScheduledMessage,
    private val problems: ScheduledProblems,
    private val recipients: RecipientGuard,
    private val now: () -> Long,
) {
    /** True when the row was revived and fired. */
    suspend operator fun invoke(
        id: Long,
        from: ScheduledState,
    ): Boolean {
        // Refused **before** the revive (step 2.19, ADR-0047): D14 lets a blocked contact keep a failed message, and
        // reviving it makes a pending one, which is the state this rule forbids. The send boundary would refuse it a
        // moment later, but by then the state would have existed.
        val row = messages.find(id)
        if (row != null && row.state == from && !recipients.allows(row.address)) throw RecipientBlockedException()

        if (!messages.revive(id, from, now())) return false

        problems.clear(id)
        fire(id)
        return true
    }
}
