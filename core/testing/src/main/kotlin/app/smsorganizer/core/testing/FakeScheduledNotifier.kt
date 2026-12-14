package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.ScheduledNotifier
import app.smsorganizer.core.domain.ScheduledProblem

/** Records what the user would have been told about a scheduled message that did not go. */
class FakeScheduledNotifier : ScheduledNotifier {
    data class Told(
        val id: Long,
        val problem: ScheduledProblem,
        val savedName: String?,
        val fireAt: Long?,
    )

    val told = mutableListOf<Told>()
    val cleared = mutableListOf<Long>()

    /** Set to make posting throw, as a notification system that is gone does. */
    var failure: Throwable? = null

    override fun notifyNotSent(
        id: Long,
        problem: ScheduledProblem,
        savedName: String?,
        fireAt: Long?,
    ) {
        failure?.let { throw it }
        told += Told(id, problem, savedName, fireAt)
    }

    override fun cancelNotSent(id: Long) {
        failure?.let { throw it }
        cleared += id
    }
}
