package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ScheduledState

/**
 * Schedule, edit and cancel a message for later (FR-M21, step 2.6, ADR-0024).
 *
 * **Store first, arm second**, the order `SendMessage` uses for the same reason: the row is the truth and the alarm
 * is a way of waking up to it. An alarm that cannot be set (the platform refused) leaves the row `PENDING`, reported,
 * and the next start arms it -- the message is not lost, and the user is not told it failed when it did not.
 *
 * **Cancel and edit change the row before the alarm.** A fire that races them finds either a `CANCELLED` row (and
 * does nothing, silently) or an edited one, and an alarm that fires for the *old* time of an edited message finds a
 * row whose time is later and re-arms it instead of sending. In every case the row, not the alarm, decides.
 *
 * @param now epoch milliseconds. No default, so a test cannot depend on the wall clock.
 */
class ScheduleMessage(
    private val messages: ScheduledMessageRepository,
    private val alarms: AlarmScheduler,
    private val recipients: RecipientGuard,
    private val now: () -> Long,
    private val reportFailure: (String, Throwable) -> Unit,
) {
    /** Whether a message armed now would fire at its exact time: the picker says so when it would not (ADR-0024). */
    fun canScheduleExact(): Boolean = alarms.canScheduleExact()

    /**
     * Returns the new id, or null when there is nothing to schedule: a blank recipient or body, or a time that is
     * not in the future. Null and not an exception, for the reason [SendMessage] gives: a blank body is an outcome.
     */
    suspend fun schedule(
        address: String,
        body: String,
        subscriptionId: Int,
        fireAt: Long,
    ): Long? {
        if (address.isBlank() || body.isBlank() || fireAt <= now()) return null
        // A blocked contact is not scheduled to (step 2.19): refused, and no row is made.
        if (!recipients.allows(address)) throw RecipientBlockedException()

        val id = messages.add(address, body, subscriptionId, fireAt, createdAt = now())
        arm(id, fireAt)
        return id
    }

    /** False when it is gone, already fired, or the new time is not in the future: nothing is changed then. */
    suspend fun edit(
        id: Long,
        body: String,
        fireAt: Long,
        subscriptionId: Int,
    ): Boolean {
        val edited = body.isNotBlank() && fireAt > now() && messages.edit(id, body, fireAt, subscriptionId)
        if (edited) arm(id, fireAt)
        return edited
    }

    /** False when it is gone or has already left `PENDING`: cancelling a sent message is not a thing, and says so. */
    suspend fun cancel(id: Long): Boolean {
        if (!messages.transition(id, ScheduledState.PENDING, ScheduledState.CANCELLED)) return false

        try {
            alarms.cancel(id)
        } catch (
            @Suppress("TooGenericExceptionCaught") failure: Exception,
        ) {
            // Harmless: the alarm will fire for a `CANCELLED` row and do nothing. Reported all the same.
            reportFailure("cancelAlarm", failure)
        }
        return true
    }

    private fun arm(
        id: Long,
        fireAt: Long,
    ) {
        try {
            alarms.arm(id, fireAt)
        } catch (
            @Suppress("TooGenericExceptionCaught") failure: Exception,
        ) {
            reportFailure("armAlarm", failure)
        }
    }
}
