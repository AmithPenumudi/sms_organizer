package app.smsorganizer.core.model

/**
 * What a composer tells the user right after they asked to schedule a message (FR-M21, step 2.6b): that it is set for a
 * time, or that it could not be. Shown for a few seconds and then gone; the lasting record is the Scheduled screen.
 */
sealed interface ScheduleNotice {
    /** Stored, and armed for [fireAt] (epoch milliseconds). */
    data class Scheduled(
        val fireAt: Long,
    ) : ScheduleNotice

    /** Nothing was scheduled: the store could not be written, or the time had already passed. The draft is kept. */
    data object Failed : ScheduleNotice
}
