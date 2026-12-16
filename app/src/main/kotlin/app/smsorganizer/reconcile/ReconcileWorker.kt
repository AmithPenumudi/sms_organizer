package app.smsorganizer.reconcile

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.smsorganizer.SmsOrganizerApp
import app.smsorganizer.core.domain.RebuildAfterRestore
import app.smsorganizer.core.domain.ReconcileLabels
import app.smsorganizer.scan.InboxScanWorker
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import androidx.work.ListenableWorker.Result as WorkResult

/**
 * Reconcile as WorkManager work (docs/02 §3.3, step 2.2e, ADR-0019): `ReconcileLabels`
 * and a log line of counts. Ordinary work, not expedited (ADR-0018): no new
 * permission. What can be decided without a `Context` is in [runReconcile].
 */
class ReconcileWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): WorkResult {
        val container = (applicationContext as SmsOrganizerApp).container
        // A restore first (step 2.8f, ADR-0034): if the labels are no longer the provider's, they are discarded and the
        // scan queued again, and there is nothing for reconcile to do this run.
        val rebuilt =
            runRestoreCheck(
                check = { container.rebuildAfterRestore() },
                enqueueScan = { InboxScanWorker.enqueue(applicationContext) },
                reportFailure = container.reportFailure,
                log = { line -> Log.i("SmsOrg/Db", line) },
            )
        if (rebuilt) return WorkResult.success()
        val outcome =
            runReconcile(
                attempt = runAttemptCount,
                reconcile = { container.reconcileLabels() },
                reportFailure = container.reportFailure,
                log = { line -> Log.i("SmsOrg/Db", line) },
            )
        return when (outcome) {
            ReconcileOutcome.DONE -> WorkResult.success()
            ReconcileOutcome.TRY_AGAIN -> WorkResult.retry()
            ReconcileOutcome.GIVE_UP -> WorkResult.failure()
        }
    }

    companion object {
        const val NIGHTLY = "reconcile-nightly"
        const val NOW = "reconcile-now"

        /** Every 24 hours, kept if already queued: a second `enqueue` at the next launch must not reset the clock. */
        fun enqueueNightly(context: Context) {
            WorkManager
                .getInstance(context)
                .enqueueUniquePeriodicWork(
                    NIGHTLY,
                    ExistingPeriodicWorkPolicy.KEEP,
                    PeriodicWorkRequestBuilder<ReconcileWorker>(1, TimeUnit.DAYS).build(),
                )
        }

        /** Once, now; `KEEP` so that a run in progress is not restarted. */
        fun enqueueNow(context: Context) {
            WorkManager
                .getInstance(context)
                .enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<ReconcileWorker>().build())
        }
    }
}

/** What a reconcile attempt came to. */
enum class ReconcileOutcome {
    /** It ran: nothing, or only orphans, was deleted. */
    DONE,

    /** It failed in a way that may pass. */
    TRY_AGAIN,

    /** It cannot succeed now, or refused a mass delete; the next run asks again. */
    GIVE_UP,
}

/** Attempts before a run stops being retried: the next scheduled run tries again. */
internal const val MAX_RECONCILE_ATTEMPTS = 3

/**
 * Runs [reconcile] and decides what its failure means.
 *
 * **A `SecurityException` is the provider refusing a read** (no role, no
 * permission) and is not retried: nothing was deleted, and the next run asks
 * again. Any other failure is retried a few times. In every failing case the
 * labels are as they were, because `ReconcileLabels` deletes only after it has
 * heard from the provider about every label.
 *
 * **A refused mass delete is reported as a failure and not as success** -- a run
 * that deleted nothing because it would have deleted most of the table is the
 * one outcome someone should be able to find in the log. Counts only: never an id,
 * an address or a body (CLAUDE.md).
 */
internal suspend fun runReconcile(
    attempt: Int,
    reconcile: suspend () -> ReconcileLabels.Result,
    reportFailure: (String, Throwable) -> Unit,
    log: (String) -> Unit,
): ReconcileOutcome =
    try {
        val result = reconcile()
        log("reconcile ${result.outcome} ${result.counts()}")
        if (result.outcome == ReconcileLabels.Outcome.REFUSED) {
            reportFailure(
                "reconcileRefused",
                IllegalStateException("${result.orphans} of ${result.examined} labels have no message; none deleted"),
            )
            ReconcileOutcome.GIVE_UP
        } else {
            ReconcileOutcome.DONE
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (denied: SecurityException) {
        reportFailure("reconcileDenied", denied)
        ReconcileOutcome.GIVE_UP
    } catch (
        @Suppress("TooGenericExceptionCaught") failure: Exception,
    ) {
        reportFailure("reconcile", failure)
        if (attempt + 1 < MAX_RECONCILE_ATTEMPTS) ReconcileOutcome.TRY_AGAIN else ReconcileOutcome.GIVE_UP
    }

private fun ReconcileLabels.Result.counts() = "examined=$examined orphans=$orphans deleted=$deleted"

/**
 * The restore check before reconcile (step 2.8f, ADR-0034). Returns true only when the labels were discarded and the
 * scan was
 * queued again; **every other answer, including a failure, returns false and reconcile runs as it always did**: a check
 * that
 * cannot be answered (no role, no permission) is the same provider reconcile is about to ask, and reconcile has its own
 * handling of it. Counts only are logged: never an id, an address or a body (CLAUDE.md).
 */
internal suspend fun runRestoreCheck(
    check: suspend () -> RebuildAfterRestore.Result,
    enqueueScan: () -> Unit,
    reportFailure: (String, Throwable) -> Unit,
    log: (String) -> Unit,
): Boolean =
    try {
        val result = check()
        if (result.outcome == RebuildAfterRestore.Outcome.REBUILT) {
            log("restore REBUILT sampled=${result.sampled} wrong=${result.wrong} unknown=${result.unknown}")
            enqueueScan()
            true
        } else {
            false
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (
        @Suppress("TooGenericExceptionCaught") failure: Exception,
    ) {
        reportFailure("restoreCheck", failure)
        false
    }
