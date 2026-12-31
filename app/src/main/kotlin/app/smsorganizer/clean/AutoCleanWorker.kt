package app.smsorganizer.clean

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
import app.smsorganizer.core.domain.AutoClean
import app.smsorganizer.core.model.AutoCleanSettings
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import androidx.work.ListenableWorker.Result as WorkResult

/**
 * Auto-clean as daily WorkManager work (FR-S8, step 2.3c, ADR-0021): `AutoClean.run`
 * with the settings **as they are when it runs**, and a log line of counts. Ordinary
 * work (ADR-0018). What can be decided without a `Context` is in [runAutoClean].
 */
class AutoCleanWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): WorkResult {
        val container = (applicationContext as SmsOrganizerApp).container
        val outcome =
            runAutoClean(
                attempt = runAttemptCount,
                settings = { container.settingsRepository.autoClean.first() },
                clean = container.autoClean::run,
                reportFailure = container.reportFailure,
                log = { line -> Log.i("SmsOrg/Db", line) },
            )
        return when (outcome) {
            CleanOutcome.DONE -> WorkResult.success()
            CleanOutcome.TRY_AGAIN -> WorkResult.retry()
            CleanOutcome.GIVE_UP -> WorkResult.failure()
        }
    }

    companion object {
        const val DAILY = "auto-clean"
        const val NOW = "auto-clean-now"

        /** Every 24 hours, kept if already queued so a second call does not reset the clock. */
        fun enqueue(context: Context) {
            WorkManager
                .getInstance(context)
                .enqueueUniquePeriodicWork(
                    DAILY,
                    ExistingPeriodicWorkPolicy.KEEP,
                    PeriodicWorkRequestBuilder<AutoCleanWorker>(1, TimeUnit.DAYS).build(),
                )
        }

        /**
         * One run now, for a confirmed count: [enqueue] keeps the daily work already queued, so it cannot do it
         * (step 2.33). Appended, so a second confirmation does not cancel a run half way through its deletes.
         */
        fun enqueueNow(context: Context) {
            WorkManager
                .getInstance(context)
                .enqueueUniqueWork(
                    NOW,
                    ExistingWorkPolicy.APPEND_OR_REPLACE,
                    OneTimeWorkRequestBuilder<AutoCleanWorker>().build(),
                )
        }

        /** Both switches are off: the daily work is not even queued. */
        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(DAILY)
        }
    }
}

/** What a clean-up attempt came to. */
enum class CleanOutcome {
    /** It ran, or there was nothing switched on to run. */
    DONE,

    /** It failed in a way that may pass. */
    TRY_AGAIN,

    /** It cannot succeed now; the next daily run asks again. */
    GIVE_UP,
}

/** Attempts before a run stops being retried: tomorrow's run tries again. */
internal const val MAX_CLEAN_ATTEMPTS = 3

/**
 * Runs [clean] if anything is switched on, and decides what its failure means.
 *
 * **Settings are read when the work runs**, not when it was queued: a worker queued
 * yesterday must not delete for a switch the user turned off today. **A
 * `SecurityException` is not retried** (the SMS role is gone or the permission is): nothing
 * was deleted by the call that failed, and tomorrow asks again. Counts only are logged
 * (CLAUDE.md).
 */
internal suspend fun runAutoClean(
    attempt: Int,
    settings: suspend () -> AutoCleanSettings,
    clean: suspend (AutoCleanSettings) -> AutoClean.Result,
    reportFailure: (String, Throwable) -> Unit,
    log: (String) -> Unit,
): CleanOutcome =
    try {
        val now = settings().coerced()
        if (now.anyEnabled) {
            val result = clean(now)
            val counts = "otps=${result.otps} promotions=${result.promotions} blocked=${result.blocked}"
            log(result.refused?.let { "auto-clean did not run: $it" } ?: "auto-clean deleted $counts")
        }
        CleanOutcome.DONE
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (denied: SecurityException) {
        reportFailure("autoCleanDenied", denied)
        CleanOutcome.GIVE_UP
    } catch (
        @Suppress("TooGenericExceptionCaught") failure: Exception,
    ) {
        reportFailure("autoClean", failure)
        if (attempt + 1 < MAX_CLEAN_ATTEMPTS) CleanOutcome.TRY_AGAIN else CleanOutcome.GIVE_UP
    }
