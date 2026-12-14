package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ScheduledMessage
import app.smsorganizer.core.model.ScheduledState
import app.smsorganizer.core.testing.FakeAlarmScheduler
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeNotifier
import app.smsorganizer.core.testing.FakeScheduledMessageRepository
import app.smsorganizer.core.testing.FakeScheduledNotifier
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** Discard (FR-M21, step 2.6c): the row goes with its text, only from the state shown, and nothing comes back. */
class DiscardScheduledTest {
    private val repo = FakeScheduledMessageRepository()
    private val alarms = FakeAlarmScheduler()
    private val scheduledNotifier = FakeScheduledNotifier()
    private val failures = mutableListOf<String>()
    private val problems =
        ScheduledProblems(scheduledNotifier, FakeNotifier(), FakeContactRepository()) { s, _ ->
            failures += s
        }
    private val discard = DiscardScheduled(repo, alarms, problems) { s, _ -> failures += s }

    private fun row(
        id: Long,
        state: ScheduledState,
    ) = ScheduledMessage(id, "+919876500000", "text $id", 4, 1_000, state, 1).also { repo.rows[id] = it }

    @Test
    fun `each state that did not go can be thrown away, with its text, its alarm and its notification`() =
        runTest {
            for ((id, state) in listOf(
                1L to ScheduledState.FAILED,
                2L to ScheduledState.MISSED,
                3L to ScheduledState.INTERRUPTED,
            )) {
                row(id, state)

                assertThat(discard(id, state)).isTrue()

                assertThat(repo.rows).doesNotContainKey(id)
                assertThat(alarms.cancelled).contains(id)
                assertThat(scheduledNotifier.cleared).contains(id)
            }
        }

    @Test
    fun `a stale tap deletes nothing and takes nothing down`() =
        runTest {
            row(1, ScheduledState.PENDING)

            assertThat(discard(1, ScheduledState.FAILED)).isFalse()

            assertThat(repo.rows).containsKey(1L)
            assertThat(alarms.cancelled).isEmpty()
            assertThat(scheduledNotifier.cleared).isEmpty()
        }

    @Test
    fun `a message that is pending, in flight, sent or cancelled is never discarded`() =
        runTest {
            for ((id, state) in listOf(
                1L to ScheduledState.PENDING,
                2L to ScheduledState.SENDING,
                3L to ScheduledState.SENT,
                4L to ScheduledState.CANCELLED,
            )) {
                row(id, state)
                assertThat(discard(id, state)).isFalse()
                assertThat(repo.rows).containsKey(id)
            }
        }

    @Test
    fun `discarding twice is a no and the second tap does nothing`() =
        runTest {
            row(1, ScheduledState.MISSED)

            assertThat(discard(1, ScheduledState.MISSED)).isTrue()
            assertThat(discard(1, ScheduledState.MISSED)).isFalse()
        }

    @Test
    fun `an alarm that will not cancel is reported and the row is still gone`() =
        runTest {
            row(1, ScheduledState.FAILED)
            alarms.cancelFailure = IllegalStateException("alarm service")

            assertThat(discard(1, ScheduledState.FAILED)).isTrue()

            assertThat(repo.rows).doesNotContainKey(1L)
            assertThat(failures).contains("cancelAlarm")
        }

    @Test
    fun `a notification that will not come down is reported and the row is still gone`() =
        runTest {
            row(1, ScheduledState.FAILED)
            scheduledNotifier.failure = IllegalStateException("notifications gone")

            assertThat(discard(1, ScheduledState.FAILED)).isTrue()

            assertThat(repo.rows).doesNotContainKey(1L)
            assertThat(failures).contains("clearScheduledNotification")
        }
}
