package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ScheduledMessage
import app.smsorganizer.core.model.ScheduledState
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/**
 * What a re-arm did, for the log and for the tests.
 */
data class RearmResult(
    val armed: Int,
    val fired: Int,
    val missed: Int,
    val interrupted: Int,
)

/**
 * Puts every scheduled message back on the clock (FR-M21, step 2.6, ADR-0024). Run on `BOOT_COMPLETED`, on
 * `MY_PACKAGE_REPLACED`, when the user grants or revokes exact alarms, and at process start. **None of those is a
 * poll** (NFR-5), and the work is idempotent, so running it twice costs a query.
 *
 * In order:
 * 1. final rows past their retention are dropped (a row that is absent must never mean "sent");
 * 2. a `SENDING` row **older than [STALE_CLAIM_MS]** is `INTERRUPTED`: a process died after the claim, and the message
 *    may or may not have gone. A claim younger than that is a send in flight in *this* process and is left alone;
 * 3. each `PENDING` row is armed if its time is ahead, **fired now if it is overdue by at most an hour**, and
 *    `MISSED` if more (never auto-sent). The boundary is [FireScheduledMessage.OVERDUE_LIMIT_MS].
 *
 * Every row is handled on its own: one that cannot be armed is reported and the rest are still done.
 */
class RearmScheduledMessages(
    private val messages: ScheduledMessageRepository,
    private val alarms: AlarmScheduler,
    private val fire: FireScheduledMessage,
    private val problems: ScheduledProblems,
    private val now: () -> Long,
    private val reportFailure: (String, Throwable) -> Unit,
) {
    suspend operator fun invoke(): RearmResult {
        guarded("purgeScheduled") {
            messages.purgeFinalBefore(now() - TimeUnit.DAYS.toMillis(ScheduledState.RETENTION_DAYS.toLong()))
        }
        val interrupted = interrupted()

        var armed = 0
        var fired = 0
        var missed = 0
        for (row in pending()) {
            val late = now() - row.fireAt
            guarded("rearmScheduled") {
                when {
                    late > FireScheduledMessage.OVERDUE_LIMIT_MS -> {
                        if (messages.transition(row.id, ScheduledState.PENDING, ScheduledState.MISSED)) {
                            missed++
                            problems.notSent(row, ScheduledProblem.MISSED)
                        }
                    }

                    late >= 0 -> {
                        fire(row.id)
                        fired++
                    }

                    else -> {
                        alarms.arm(row.id, row.fireAt)
                        armed++
                    }
                }
            }
        }
        return RearmResult(armed, fired, missed, interrupted)
    }

    /** An unreadable store is "nothing to re-arm", reported: this runs at process start and must not throw. */
    private suspend fun pending(): List<ScheduledMessage> =
        try {
            messages.pending()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (
            @Suppress("TooGenericExceptionCaught") failure: Exception,
        ) {
            reportFailure("readScheduled", failure)
            emptyList()
        }

    private suspend fun interrupted(): Int {
        var count = 0
        guarded("interruptedScheduled") {
            for (row in messages.sending()) {
                val claimed = row.claimedAt ?: 0L
                if (now() - claimed > STALE_CLAIM_MS &&
                    messages.transition(row.id, ScheduledState.SENDING, ScheduledState.INTERRUPTED)
                ) {
                    count++
                    problems.notSent(row, ScheduledProblem.INTERRUPTED)
                }
            }
        }
        return count
    }

    private suspend fun guarded(
        stage: String,
        work: suspend () -> Unit,
    ) {
        try {
            work()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (
            @Suppress("TooGenericExceptionCaught") failure: Exception,
        ) {
            reportFailure(stage, failure)
        }
    }

    companion object {
        /** A send takes seconds; a claim older than this belongs to a process that is gone. */
        const val STALE_CLAIM_MS = 2L * 60 * 1_000
    }
}
