package app.smsorganizer.scan

/**
 * Queues the scan if there is none that completed (ADR-0016).
 *
 * Called on **every** launch and every resume, and not only the first: a
 * database recreated on the fiftieth launch has no completed scan either, and
 * "first launch" would never have noticed. It costs one row read.
 *
 * @param isNeeded `ScanInbox.isNeeded`.
 * @param enqueue queues the work; it is idempotent (`KEEP`).
 * @param reportFailure where a failed check goes. A check that cannot be answered
 *   (the database is unavailable) schedules nothing and is tried again at the next
 *   launch: scanning blind would label into a database that cannot be read.
 */
internal suspend fun scheduleInboxScanIfNeeded(
    isNeeded: suspend () -> Boolean,
    enqueue: () -> Unit,
    reportFailure: (String, Throwable) -> Unit,
) {
    val needed =
        try {
            isNeeded()
        } catch (
            @Suppress("TooGenericExceptionCaught") failure: Exception,
        ) {
            reportFailure("scanNeeded", failure)
            return
        }
    if (needed) enqueue()
}
