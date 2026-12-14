package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ScheduledState
import kotlin.coroutines.cancellation.CancellationException

/**
 * What a fire did, for the caller that has to tell the user (step 2.6c) and for the tests that have to tell the
 * outcomes apart.
 */
enum class FireOutcome {
    /** Handed to [SendMessage]: from here it is an ordinary outgoing message. */
    SENT,

    /** Nothing to do: cancelled, already sent, claimed by another caller, or no longer pending. */
    SKIPPED,

    /** The alarm fired before the (edited) time: it was armed again and nothing was sent. */
    EARLY,

    /** More than an hour overdue: never attempted (ADR-0024 decision 6). */
    MISSED,

    /** Could not be handed to the phone, or [SendMessage] had nothing to send. */
    FAILED,

    /** **No row at all**, which is never a cancel or a send: the database was recreated or could not be read. */
    GONE,
}

/**
 * The fire path of a scheduled send (FR-M21, step 2.6, ADR-0024), reached from the alarm and from the re-arm.
 *
 * The row decides, never the alarm:
 * - **no row** is [FireOutcome.GONE] and is reported (the one place a Keystore loss can be seen);
 * - a row that is not `PENDING` is [FireOutcome.SKIPPED], which is how a cancel that raced the alarm, and a
 *   second fire, end quietly;
 * - a row whose time is **later** than now (an alarm for the old time of an edited message) is armed again and
 *   not sent;
 * - a row more than [OVERDUE_LIMIT_MS] overdue is `MISSED` and **not** sent, however it got here;
 * - otherwise it is **claimed** (`PENDING` to `SENDING`, one conditional statement), so a double fire sends once.
 *
 * [SendMessage] then makes it an ordinary outgoing message. A failure after that is that message's (a failed bubble
 * with Retry); a failure *before* it is this row's, `FAILED`, and reported. **A process that dies between the claim
 * and the hand-off leaves `SENDING`**, which [RearmScheduledMessages] turns into `FAILED` with words that say the
 * message may or may not have gone: a duplicate text is worse than a doubt.
 */
class FireScheduledMessage(
    private val messages: ScheduledMessageRepository,
    private val send: SendMessage,
    private val alarms: AlarmScheduler,
    private val now: () -> Long,
    private val reportFailure: (String, Throwable) -> Unit,
) {
    suspend operator fun invoke(id: Long): FireOutcome {
        val row = messages.find(id) ?: return gone(id)
        val late = now() - row.fireAt
        return when {
            row.state != ScheduledState.PENDING -> FireOutcome.SKIPPED
            late < -EARLY_TOLERANCE_MS -> early(id, row.fireAt)
            late > OVERDUE_LIMIT_MS -> missed(id)
            else -> fire(id, row.address, row.body, row.subscriptionId)
        }
    }

    /** No row at all: never a cancel or a send (final rows are kept), so it is reported (ADR-0024 decision 5). */
    private fun gone(id: Long): FireOutcome {
        reportFailure("scheduledRowGone", IllegalStateException("alarm $id fired and there is no row"))
        return FireOutcome.GONE
    }

    private fun early(
        id: Long,
        fireAt: Long,
    ): FireOutcome {
        try {
            alarms.arm(id, fireAt)
        } catch (
            @Suppress("TooGenericExceptionCaught") failure: Exception,
        ) {
            reportFailure("armAlarm", failure)
        }
        return FireOutcome.EARLY
    }

    private suspend fun missed(id: Long): FireOutcome =
        if (messages.transition(id, ScheduledState.PENDING, ScheduledState.MISSED)) {
            FireOutcome.MISSED
        } else {
            FireOutcome.SKIPPED
        }

    private suspend fun fire(
        id: Long,
        address: String,
        body: String,
        subscriptionId: Int,
    ): FireOutcome {
        if (!messages.claim(id, now())) return FireOutcome.SKIPPED

        val stored =
            try {
                send(address, body, subscriptionId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (
                @Suppress("TooGenericExceptionCaught") failure: Exception,
            ) {
                reportFailure("scheduledSend", failure)
                null
            }
        val to = if (stored == null) ScheduledState.FAILED else ScheduledState.SENT
        messages.transition(id, ScheduledState.SENDING, to)
        return if (stored == null) FireOutcome.FAILED else FireOutcome.SENT
    }

    companion object {
        /** More than this overdue and a message is not sent on its own. A choice, not a derivation (ADR-0024). */
        const val OVERDUE_LIMIT_MS = 60L * 60 * 1_000

        /** An alarm this much before the time is a stale one, not a fire. */
        const val EARLY_TOLERANCE_MS = 60L * 1_000
    }
}
