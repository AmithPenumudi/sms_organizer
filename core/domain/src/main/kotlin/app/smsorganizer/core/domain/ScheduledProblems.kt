package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.ScheduledMessage
import kotlin.coroutines.cancellation.CancellationException

/**
 * What the fire and re-arm paths say when a scheduled message does not go (FR-M21, step 2.6c).
 *
 * **Fail-open, always**: a notification that cannot be posted, or a contact lookup that throws, is reported and
 * changes nothing. The row's state is the truth and has already been written by the time this is called; losing the
 * words must never undo or block it.
 */
class ScheduledProblems(
    private val scheduledNotifier: ScheduledNotifier,
    private val notifier: Notifier,
    private val contacts: ContactRepository,
    private val reportFailure: (String, Throwable) -> Unit,
) {
    /** [row] did not go, for [problem]. The name is the saved contact's, or none: never the number (CLAUDE.md). */
    suspend fun notSent(
        row: ScheduledMessage,
        problem: ScheduledProblem,
    ) {
        guarded("notifyScheduled") {
            scheduledNotifier.notifyNotSent(row.id, problem, contacts.lookup(row.address)?.name, row.fireAt)
        }
    }

    /** An alarm fired for [id] and there is no row: no name, no time, only that it happened. */
    fun vanished(id: Long) {
        guarded("notifyScheduled") { scheduledNotifier.notifyNotSent(id, ScheduledProblem.VANISHED, null, null) }
    }

    /**
     * The message was handed over and the radio then refused it: it is **an ordinary outgoing message with a failed
     * bubble**, so it gets the ordinary failure notification (with its own Retry) and the scheduled row is `SENT`
     * (ADR-0024 decision 7). The user was not looking at the screen, which is why this is said here at all.
     */
    suspend fun handedOffButRefused(
        stored: Message,
        retryNow: Boolean,
    ) {
        guarded("notifyScheduledRefused") {
            notifier.notifySendFailed(stored, contacts.lookup(stored.address)?.name ?: stored.address, retryNow)
        }
    }

    fun clear(id: Long) {
        guarded("clearScheduledNotification") { scheduledNotifier.cancelNotSent(id) }
    }

    private inline fun guarded(
        stage: String,
        work: () -> Unit,
    ) {
        try {
            work()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (
            @Suppress("TooGenericExceptionCaught") failure: Exception,
        ) {
            reportFailure(stage, failure)
        }
    }
}
