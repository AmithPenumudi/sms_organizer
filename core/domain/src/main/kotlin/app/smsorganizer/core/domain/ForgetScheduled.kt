package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.ScheduledState
import app.smsorganizer.core.model.SenderBlockKey
import kotlinx.coroutines.flow.first
import kotlin.coroutines.cancellation.CancellationException

/**
 * Takes a deleted conversation's scheduled messages with it (step 2.18, owner decision 2026-12-28).
 *
 * **A message scheduled to a person whose conversation is deleted does not send and does not stay**: the pending one is
 * cancelled (its alarm too) and the ones that did not go (failed, missed, interrupted) are deleted with their text.
 * Both states go because a failed message is still a message the user can revive, and reviving one to someone whose
 * conversation they deleted is the thing this rule is for.
 *
 * "To that person" is the app's own notion of the same sender, [SenderParser.blockKey], and nothing new: the key a
 * block
 * and a label already use. A message `SENDING` is left alone: it is already being handed to the phone and cannot be
 * recalled. Final rows (`SENT`, `CANCELLED`) are tombstones with no text and stay, so an absent row never means
 * "cancelled" (ADR-0024).
 *
 * A failure to read or remove them is reported and never fails a delete that has happened, as the labels' is.
 */
class ForgetScheduled(
    private val scheduled: ScheduledMessageRepository,
    private val schedule: ScheduleMessage,
    private val reportFailure: (String, Throwable) -> Unit,
) {
    suspend fun of(sender: SenderBlockKey) {
        try {
            scheduled
                .observeActionable()
                .first()
                .filter { SenderParser.blockKey(it.address) == sender }
                .forEach { row ->
                    when (row.state) {
                        ScheduledState.PENDING -> {
                            schedule.cancel(row.id)
                        }

                        ScheduledState.FAILED, ScheduledState.MISSED, ScheduledState.INTERRUPTED -> {
                            scheduled.discard(row.id, row.state)
                        }

                        else -> {
                            Unit
                        }
                    }
                }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (
            @Suppress("TooGenericExceptionCaught") failure: Exception,
        ) {
            reportFailure("forgetScheduled", failure)
        }
    }
}
