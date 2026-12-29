package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ScheduledMessage
import app.smsorganizer.core.model.ScheduledState
import app.smsorganizer.core.testing.FakeAlarmScheduler
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import app.smsorganizer.core.testing.FakeScheduledMessageRepository
import app.smsorganizer.core.testing.FakeScheduledNotifier
import app.smsorganizer.core.testing.FakeSmsGateway
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * Retry, Send now and Send again (FR-M21, step 2.6c): the user's go-ahead, in each of the three states, and **what a
 * stale tap does** (nothing). The overdue rule stops what the app does alone, not what the user says.
 */
class SendScheduledNowTest {
    private val repo = FakeScheduledMessageRepository()
    private val alarms = FakeAlarmScheduler()
    private val messages = FakeMessageRepository()
    private val gateway = FakeSmsGateway()
    private val scheduledNotifier = FakeScheduledNotifier()
    private val failures = mutableListOf<String>()
    private var now = NOW
    private val problems =
        ScheduledProblems(scheduledNotifier, FakeNotifier(), FakeContactRepository()) { s, _ ->
            failures += s
        }
    private val fire =
        FireScheduledMessage(
            repo,
            SendMessage(
                messages,
                gateway,
                RecipientGuard {
                    true
                },
            ) { now },
            alarms,
            problems,
            DeleteWindow(),
            { now },
        ) { s, _ ->
            failures += s
        }
    private val sendNow = SendScheduledNow(repo, fire, problems, RecipientGuard { true }) { now }

    private fun row(
        id: Long,
        state: ScheduledState,
        fireAt: Long = NOW - 3 * 3_600_000,
    ) = ScheduledMessage(
        id,
        "+919876500000",
        "text $id",
        4,
        fireAt,
        state,
        NOW - 10_000_000,
    ).also { repo.rows[id] = it }

    @Test
    fun `a missed message goes when the user says so, however late it is`() =
        runTest {
            row(1, ScheduledState.MISSED)

            assertThat(sendNow(1, ScheduledState.MISSED)).isTrue()

            assertThat(messages.sent.map { it.body }).containsExactly("text 1")
            assertThat(repo.rows.getValue(1).state).isEqualTo(ScheduledState.SENT)
            assertThat(scheduledNotifier.cleared).containsExactly(1L)
        }

    @Test
    fun `a failed message is retried and an interrupted one is sent again`() =
        runTest {
            row(1, ScheduledState.FAILED)
            row(2, ScheduledState.INTERRUPTED)

            assertThat(sendNow(1, ScheduledState.FAILED)).isTrue()
            assertThat(sendNow(2, ScheduledState.INTERRUPTED)).isTrue()

            assertThat(messages.sent.map { it.body }).containsExactly("text 1", "text 2").inOrder()
        }

    @Test
    fun `it goes out on the SIM it was scheduled for`() =
        runTest {
            row(1, ScheduledState.MISSED)

            sendNow(1, ScheduledState.MISSED)

            assertThat(messages.sent.single().subscriptionId).isEqualTo(4)
        }

    @Test
    fun `a stale tap does nothing, because the state shown is not the state it is in`() =
        runTest {
            row(1, ScheduledState.MISSED)

            assertThat(sendNow(1, ScheduledState.FAILED)).isFalse()

            assertThat(messages.sent).isEmpty()
            assertThat(repo.rows.getValue(1).state).isEqualTo(ScheduledState.MISSED)
            assertThat(scheduledNotifier.cleared).isEmpty()
        }

    @Test
    fun `a message that already went or was cancelled cannot be sent again from here`() =
        runTest {
            row(1, ScheduledState.SENT)
            row(2, ScheduledState.CANCELLED)
            row(3, ScheduledState.PENDING)

            assertThat(sendNow(1, ScheduledState.SENT)).isFalse()
            assertThat(sendNow(2, ScheduledState.CANCELLED)).isFalse()
            assertThat(sendNow(3, ScheduledState.PENDING)).isFalse()

            assertThat(messages.sent).isEmpty()
        }

    @Test
    fun `a double tap sends once`() =
        runTest {
            row(1, ScheduledState.MISSED)

            assertThat(sendNow(1, ScheduledState.MISSED)).isTrue()
            assertThat(sendNow(1, ScheduledState.MISSED)).isFalse()

            assertThat(messages.sent).hasSize(1)
        }

    @Test
    fun `a retry the provider refuses again is failed again and told again`() =
        runTest {
            row(1, ScheduledState.FAILED)
            messages.insertOutgoingFailure = SecurityException("no SMS role")

            assertThat(sendNow(1, ScheduledState.FAILED)).isTrue()

            assertThat(repo.rows.getValue(1).state).isEqualTo(ScheduledState.FAILED)
            assertThat(scheduledNotifier.told.map { it.problem }).containsExactly(ScheduledProblem.FAILED)
        }

    @Test
    fun `a retry whose radio refuses after the hand-off leaves one bubble to retry, not two`() =
        runTest {
            row(1, ScheduledState.FAILED)
            gateway.failure = UnsupportedOperationException("no telephony")

            sendNow(1, ScheduledState.FAILED)

            assertThat(repo.rows.getValue(1).state).isEqualTo(ScheduledState.SENT)
            assertThat(sendNow(1, ScheduledState.FAILED)).isFalse()
            assertThat(messages.sent).hasSize(1)
        }

    private companion object {
        const val NOW = 1_797_238_800_000L
    }
}
