package app.smsorganizer.core.domain

/**
 * One alarm per scheduled message (ADR-0024). Implemented over `AlarmManager` in `core:telephony`.
 *
 * Alarms are **absolute epoch times**, replaced by arming the same id again, and a broadcast, not a poll (NFR-5).
 */
interface AlarmScheduler {
    /** Whether the user has allowed exact alarms: the picker says so when they have not (step 2.6b). */
    fun canScheduleExact(): Boolean

    /**
     * Sets, or replaces, the alarm for [id] at [fireAt]. Returns true when it is **exact**, false when it is the
     * inexact fallback. **Throws** if the platform refuses: the caller keeps the row `PENDING` and the next
     * start re-arms it.
     */
    fun arm(
        id: Long,
        fireAt: Long,
    ): Boolean

    fun cancel(id: Long)
}
