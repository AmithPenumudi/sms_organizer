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
 * @param catchUpDue true **once per process**, and only asked when no scan is needed (step 2.8d, ADR-0033): a
 *   completed scan still has to look again for what another app wrote while it held the SMS role.
 * @param enqueueCatchUp queues that silent pass; idempotent (`KEEP`).
 * @param reportFailure where a failed check goes. A check that cannot be answered
 *   (the database is unavailable) schedules nothing and is tried again at the next
 *   launch: scanning blind would label into a database that cannot be read.
 */
internal suspend fun scheduleInboxScanIfNeeded(
    isNeeded: suspend () -> Boolean,
    enqueue: () -> Unit,
    catchUpDue: () -> Boolean,
    enqueueCatchUp: () -> Unit,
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
    if (needed) {
        enqueue()
    } else if (catchUpDue()) {
        enqueueCatchUp()
    }
}

/**
 * "Once per process" for the scan's catch-up pass (step 2.8d): true the first time it is asked and false every time
 * after,
 * however many resumes follow. One instance lives as long as the container, which is as long as the process.
 */
internal class CatchUpGate {
    private val asked =
        java.util.concurrent.atomic
            .AtomicBoolean(false)

    fun due(): Boolean = asked.compareAndSet(false, true)
}
