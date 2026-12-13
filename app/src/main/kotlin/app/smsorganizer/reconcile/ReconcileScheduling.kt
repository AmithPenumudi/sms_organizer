package app.smsorganizer.reconcile

/**
 * Queues reconcile (ADR-0019): nightly always, and once now **only if the first
 * scan has completed**. Before it has, the label table is half-built and an
 * orphan count means nothing.
 *
 * A check that cannot be answered (the database is unavailable) queues the
 * nightly run and not the immediate one: the nightly run asks again for itself.
 *
 * @param isScanNeeded `ScanInbox.isNeeded`: true while no scan has completed.
 */
internal suspend fun scheduleReconcileIfScanned(
    isScanNeeded: suspend () -> Boolean,
    enqueueNow: () -> Unit,
    enqueueNightly: () -> Unit,
    reportFailure: (String, Throwable) -> Unit,
) {
    enqueueNightly()
    val needed =
        try {
            isScanNeeded()
        } catch (
            @Suppress("TooGenericExceptionCaught") failure: Exception,
        ) {
            reportFailure("reconcileScanCheck", failure)
            return
        }
    if (!needed) enqueueNow()
}
