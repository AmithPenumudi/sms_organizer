package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.AlarmScheduler

/** [AlarmScheduler] that records what it was asked, and can be made to refuse. */
class FakeAlarmScheduler(
    var exact: Boolean = true,
) : AlarmScheduler {
    /** The alarm now set for each id, by time: what `AlarmManager` would hold. */
    val armed = mutableMapOf<Long, Long>()

    /** Every `arm`, in order, as (id, time, exact). */
    val armCalls = mutableListOf<Triple<Long, Long, Boolean>>()

    val cancelled = mutableListOf<Long>()

    /** Set to make [arm] throw, as a platform that refuses does. */
    var armFailure: Throwable? = null

    /** Set to make [cancel] throw. */
    var cancelFailure: Throwable? = null

    override fun canScheduleExact(): Boolean = exact

    override fun arm(
        id: Long,
        fireAt: Long,
    ): Boolean {
        armFailure?.let { throw it }
        armed[id] = fireAt
        armCalls += Triple(id, fireAt, exact)
        return exact
    }

    override fun cancel(id: Long) {
        cancelFailure?.let { throw it }
        cancelled += id
        armed.remove(id)
    }
}
