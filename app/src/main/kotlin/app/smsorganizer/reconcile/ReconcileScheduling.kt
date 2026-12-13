package app.smsorganizer.reconcile

/**
 * Queues reconcile (ADR-0019), **only once the first scan has completed**: before
 * it has, the label table is half-built and an orphan count means nothing. Then
 * the nightly run, and one run now.
 *
 * A check that cannot be answered (the database is unavailable) schedules nothing
 * and is tried again at the next launch, as the scan's is (ADR-0016): reconciling
 * against a database that cannot be read is how rows get deleted by mistake.
 *
 * @param isScanNeeded `ScanInbox.isNeeded`: true while no scan has completed.
 */
internal suspend fun scheduleReconcileIfScanned(
    isScanNeeded: suspend () -> Boolean,
    enqueueNow: () -> Unit,
    enqueueNightly: () -> Unit,
    reportFailure: (String, Throwable) -> Unit,
) {
    val needed =
        try {
            isScanNeeded()
        } catch (
            @Suppress("TooGenericExceptionCaught") failure: Exception,
        ) {
            reportFailure("reconcileScanCheck", failure)
            return
        }
    if (needed) return
    enqueueNightly()
    enqueueNow()
}
