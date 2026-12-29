package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ScheduledMessage
import app.smsorganizer.core.model.ScheduledState
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import app.smsorganizer.core.testing.FakeAlarmScheduler
import app.smsorganizer.core.testing.FakeScheduledMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * Step 2.18, owner decision 2026-12-28: a deleted conversation's scheduled messages go with it -- pending and failed
 * alike -- and nobody else's do.
 */
class ForgetScheduledTest {
    private val repo = FakeScheduledMessageRepository()
    private val alarms = FakeAlarmScheduler()
    private val reported = mutableListOf<String>()
    private val schedule =
        ScheduleMessage(repo, alarms, RecipientGuard { true }, { 0L }) { stage, _ ->
            reported +=
                stage
        }
    private val forget = ForgetScheduled(repo, schedule) { stage, _ -> reported += stage }
    private val asha = SenderBlockKey(SenderBlockKind.NUMBER, "9876500000")

    private fun row(
        id: Long,
        address: String = "+919876500000",
        state: ScheduledState = ScheduledState.PENDING,
    ) {
        repo.rows[id] =
            ScheduledMessage(
                id = id,
                address = address,
                body = "happy birthday",
                subscriptionId = 1,
                fireAt = 1_000L + id,
                state = state,
                createdAt = 1L,
            )
    }

    @Test
    fun `a pending message to that person is cancelled and its alarm taken down`() =
        runTest {
            row(1)
            alarms.arm(1, 1_001L)

            forget.of(asha)

            assertThat(repo.rows.getValue(1).state).isEqualTo(ScheduledState.CANCELLED)
            assertThat(repo.rows.getValue(1).body).isEmpty()
            assertThat(alarms.cancelled).containsExactly(1L)
        }

    @Test
    fun `a message that did not go to that person is deleted with its text, whichever way it did not`() =
        runTest {
            row(1, state = ScheduledState.FAILED)
            row(2, state = ScheduledState.MISSED)
            row(3, state = ScheduledState.INTERRUPTED)

            forget.of(asha)

            assertThat(repo.rows).isEmpty()
        }

    @Test
    fun `a message to anyone else is left exactly as it was`() =
        runTest {
            row(1, address = "+919876500001")
            row(2, address = "+919876500001", state = ScheduledState.FAILED)

            forget.of(asha)

            assertThat(repo.rows.getValue(1).state).isEqualTo(ScheduledState.PENDING)
            assertThat(repo.rows.getValue(2).state).isEqualTo(ScheduledState.FAILED)
            assertThat(alarms.cancelled).isEmpty()
        }

    @Test
    fun `the same person is the same person however the number was typed`() =
        runTest {
            row(1, address = "+91 98765 00000")
            row(2, address = "09876500000", state = ScheduledState.FAILED)

            forget.of(asha)

            assertThat(repo.rows.getValue(1).state).isEqualTo(ScheduledState.CANCELLED)
            assertThat(repo.rows).doesNotContainKey(2L)
        }

    /** A message in the hands of the phone cannot be recalled, and a final row is a tombstone that stays (ADR-0024). */
    @Test
    fun `a message in flight and the final rows are not touched`() =
        runTest {
            row(1, state = ScheduledState.SENDING)
            row(2, state = ScheduledState.SENT)
            row(3, state = ScheduledState.CANCELLED)

            forget.of(asha)

            assertThat(repo.rows.getValue(1).state).isEqualTo(ScheduledState.SENDING)
            assertThat(repo.rows.getValue(2).state).isEqualTo(ScheduledState.SENT)
            assertThat(repo.rows.getValue(3).state).isEqualTo(ScheduledState.CANCELLED)
        }

    @Test
    fun `a store that cannot be read is reported and does not fail the delete`() =
        runTest {
            row(1)
            repo.failure = IllegalStateException("database unreadable")

            forget.of(asha)

            assertThat(reported).containsExactly("forgetScheduled")
        }
}
