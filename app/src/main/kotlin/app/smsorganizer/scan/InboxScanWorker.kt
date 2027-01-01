package app.smsorganizer.scan

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.smsorganizer.SmsOrganizerApp
import app.smsorganizer.core.domain.ScanProgress
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import androidx.work.ListenableWorker.Result as WorkResult

/**
 * The first scan, as WorkManager work (docs/02 §3.3, step 2.2): [app.smsorganizer.core.domain.ScanInbox]
 * with a progress report after each page, and nothing else. Everything that can
 * be decided without a `Context` is in [runInboxScan], which is what the tests
 * reach.
 *
 * **Ordinary work, not expedited** (ADR-0018): below Android 12 expedited work
 * is a foreground service with a notification, and a scan that runs while the
 * user is looking at the progress bar does not need one.
 */
class InboxScanWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): WorkResult {
        val container = (applicationContext as SmsOrganizerApp).container
        val outcome =
            runInboxScan(
                attempt = runAttemptCount,
                scan = { publish -> container.scanInbox(publish) },
                publish = { progress -> setProgress(progress.toData()) },
                reportFailure = container.reportFailure,
            )
        return when (outcome) {
            ScanOutcome.DONE -> WorkResult.success()
            ScanOutcome.TRY_AGAIN -> WorkResult.retry()
            ScanOutcome.GIVE_UP -> WorkResult.failure()
        }
    }

    companion object {
        const val UNIQUE_NAME = "inbox-scan"
        const val KEY_PROCESSED = "processed"
        const val KEY_TOTAL = "total"

        /**
         * Queues the scan unless one is already queued or running. `KEEP`: a second
         * `enqueue` from the next `onResume` must not restart a scan that is on
         * page 5.
         */
        fun enqueue(context: Context) {
            WorkManager
                .getInstance(context)
                .enqueueUniqueWork(
                    UNIQUE_NAME,
                    ExistingWorkPolicy.KEEP,
                    OneTimeWorkRequestBuilder<InboxScanWorker>().build(),
                )
        }

        private fun ScanProgress.toData(): Data = workDataOf(KEY_PROCESSED to processed, KEY_TOTAL to total)
    }
}

/**
 * The scan looking again (step 2.8d, ADR-0033): [app.smsorganizer.core.domain.ScanInbox.catchUp], labelling what
 * entered the provider above the checkpoint of a completed scan. **Silent: its own unique work name, which nothing
 * observes**, so the inbox's "organising your messages" bar (which watches [InboxScanWorker.UNIQUE_NAME]) never shows
 * for it.
 *
 * Queued **once per process** and **after a delay**, so that the page reads it makes (per table, the window under the
 * checkpoint and the read above it, step 2.31) do not compete with the inbox's own first read, which is what a cold
 * open waits for. The delay is a choice to stay out of that path, not a
 * measurement.
 */
class InboxCatchUpWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): WorkResult {
        val container = (applicationContext as SmsOrganizerApp).container
        val outcome =
            runInboxScan(
                attempt = runAttemptCount,
                scan = { container.scanInbox.catchUp() },
                publish = {},
                reportFailure = container.reportFailure,
            )
        return when (outcome) {
            ScanOutcome.DONE -> WorkResult.success()
            ScanOutcome.TRY_AGAIN -> WorkResult.retry()
            ScanOutcome.GIVE_UP -> WorkResult.failure()
        }
    }

    companion object {
        const val UNIQUE_NAME = "inbox-catchup"

        /** How long after the process starts the pass runs: out of the cold open's way. */
        const val DELAY_SECONDS = 60L

        fun enqueue(context: Context) {
            WorkManager
                .getInstance(context)
                .enqueueUniqueWork(
                    UNIQUE_NAME,
                    ExistingWorkPolicy.KEEP,
                    OneTimeWorkRequestBuilder<InboxCatchUpWorker>()
                        .setInitialDelay(DELAY_SECONDS, TimeUnit.SECONDS)
                        .build(),
                )
        }
    }
}

/** What a scan attempt came to. */
enum class ScanOutcome {
    /** It ran to the end. */
    DONE,

    /** It failed in a way that may pass: WorkManager is asked to try again, with backoff. */
    TRY_AGAIN,

    /** It cannot succeed now. The next launch starts it again, because no scan completed. */
    GIVE_UP,
}

/** Attempts before a scan stops being retried in this run: the next launch tries again. */
internal const val MAX_ATTEMPTS = 5

/**
 * Runs [scan] and decides what its failure means.
 *
 * **A `SecurityException` is not retried**: it is the provider refusing a read
 * because the app is not (yet) the default SMS app, and nothing about waiting
 * changes that -- the scan starts again when the app next opens, which it does
 * every time a completed scan is missing (ADR-0016). Anything else is retried
 * up to [MAX_ATTEMPTS] times: a database that was locked a moment ago may not be.
 * Cancellation is not a failure and is rethrown.
 *
 * Nothing here marks a scan complete: only `ScanInbox` does, after the last page.
 */
internal suspend fun runInboxScan(
    attempt: Int,
    scan: suspend (publish: suspend (ScanProgress) -> Unit) -> Unit,
    publish: suspend (ScanProgress) -> Unit,
    reportFailure: (String, Throwable) -> Unit,
): ScanOutcome =
    try {
        scan(publish)
        ScanOutcome.DONE
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (denied: SecurityException) {
        reportFailure("scanDenied", denied)
        ScanOutcome.GIVE_UP
    } catch (
        @Suppress("TooGenericExceptionCaught") failure: Exception,
    ) {
        reportFailure("scan", failure)
        if (attempt + 1 < MAX_ATTEMPTS) ScanOutcome.TRY_AGAIN else ScanOutcome.GIVE_UP
    }
