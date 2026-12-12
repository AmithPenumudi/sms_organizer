package app.smsorganizer.scan

import android.content.Context
import androidx.work.WorkInfo
import androidx.work.WorkManager
import app.smsorganizer.core.domain.ScanProgress
import app.smsorganizer.core.domain.ScanProgressSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * [ScanProgressSource] over the unique `inbox-scan` work (step 2.2b): what the
 * worker publishes with `setProgress` after each page, read back out of
 * WorkManager so that the screen watching it never meets the worker.
 */
class WorkManagerScanProgress(
    context: Context,
) : ScanProgressSource {
    private val workManager = WorkManager.getInstance(context)

    override fun observe(): Flow<ScanProgress?> =
        workManager.getWorkInfosForUniqueWorkFlow(InboxScanWorker.UNIQUE_NAME).map { infos ->
            infos.firstOrNull()?.let { info ->
                scanProgressOf(
                    state = info.state,
                    processed = info.progress.getInt(InboxScanWorker.KEY_PROCESSED, 0),
                    total = info.progress.getInt(InboxScanWorker.KEY_TOTAL, 0),
                )
            }
        }
}

/**
 * What a work state means to a screen. Queued, blocked, or running without a
 * report yet is `ScanProgress(0, 0)`: a scan is coming and nothing says how far.
 * A finished one -- successfully or not -- is no progress at all: a failed scan
 * is started again at the next launch (ADR-0016) and a bar that stayed up for it
 * would claim work that is not happening.
 */
internal fun scanProgressOf(
    state: WorkInfo.State,
    processed: Int,
    total: Int,
): ScanProgress? =
    when (state) {
        WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> ScanProgress(0, 0)
        WorkInfo.State.RUNNING -> ScanProgress(processed, total)
        WorkInfo.State.SUCCEEDED, WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> null
    }
