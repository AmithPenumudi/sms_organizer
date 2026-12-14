package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ScheduledState
import kotlin.coroutines.cancellation.CancellationException

/**
 * Throws away a scheduled message that did not go (FR-M21, step 2.6c): the row goes **with its text**, because the user
 * decided against it and a row left behind would keep words they threw away (ADR-0024).
 *
 * [from] is the state the screen or notification showed, and nothing is deleted if the row has since moved. The alarm
 * is cancelled as well, defensively: a stale one for a row that is gone would later be reported as a vanished message,
 * which this is not.
 */
class DiscardScheduled(
    private val messages: ScheduledMessageRepository,
    private val alarms: AlarmScheduler,
    private val problems: ScheduledProblems,
    private val reportFailure: (String, Throwable) -> Unit,
) {
    /** True when the row was deleted. */
    suspend operator fun invoke(
        id: Long,
        from: ScheduledState,
    ): Boolean {
        if (!messages.discard(id, from)) return false

        try {
            alarms.cancel(id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (
            @Suppress("TooGenericExceptionCaught") failure: Exception,
        ) {
            reportFailure("cancelAlarm", failure)
        }
        problems.clear(id)
        return true
    }
}
