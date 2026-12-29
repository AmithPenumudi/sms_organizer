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
import java.util.concurrent.TimeUnit

/**
 * Re-arming (FR-M21, step 2.6a, ADR-0024): **TC-SCHED-03** -- what a reboot, an update or a process start does with
 * the table -- and the overdue rule, the interrupted send and the retention, each on both sides of its boundary.
 */
class RearmScheduledMessagesTest {
    private val repo = FakeScheduledMessageRepository()
    private val alarms = FakeAlarmScheduler()
    private val messages = FakeMessageRepository()
    private val failures = mutableListOf<String>()
    private var now = NOW
    private val scheduledNotifier = FakeScheduledNotifier()
    private val problems =
        ScheduledProblems(scheduledNotifier, FakeNotifier(), FakeContactRepository()) { s, _ -> failures += s }
    private val fire =
        FireScheduledMessage(
            repo,
            SendMessage(
                messages,
                FakeSmsGateway(),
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
    private val rearm = RearmScheduledMessages(repo, alarms, fire, problems, { now }) { stage, _ -> failures += stage }

    private fun row(
        id: Long,
        state: ScheduledState = ScheduledState.PENDING,
        fireAt: Long = NOW + 60_000,
        createdAt: Long = NOW - 1_000,
        claimedAt: Long? = null,
    ) = ScheduledMessage(id, "+919876500000", "body $id", 1, fireAt, state, createdAt, claimedAt).also {
        repo.rows[id] =
            it
    }

    // ---- TC-SCHED-03 ----

    @Test
    fun `every pending message is armed again for its own time after a reboot`() =
        runTest {
            row(1, fireAt = NOW + 60_000)
            row(2, fireAt = NOW + 3_600_000)

            val result = rearm()

            assertThat(alarms.armed).containsExactly(1L, NOW + 60_000, 2L, NOW + 3_600_000)
            assertThat(result.armed).isEqualTo(2)
            assertThat(messages.sent).isEmpty()
        }

    @Test
    fun `only pending messages are armed -- not sent, cancelled, failed or missed ones`() =
        runTest {
            row(1)
            row(2, ScheduledState.SENT)
            row(3, ScheduledState.CANCELLED)
            row(4, ScheduledState.FAILED)
            row(5, ScheduledState.MISSED)

            rearm()

            assertThat(alarms.armed.keys).containsExactly(1L)
        }

    @Test
    fun `re-arming twice arms the same alarms and sends nothing`() =
        runTest {
            row(1)

            rearm()
            rearm()

            assertThat(alarms.armed).containsExactly(1L, NOW + 60_000)
            assertThat(messages.sent).isEmpty()
        }

    // ---- overdue ----

    @Test
    fun `a message due now, or less than an hour overdue, is sent at once`() =
        runTest {
            row(1, fireAt = NOW)
            row(2, fireAt = NOW - 59 * 60_000)
            row(3, fireAt = NOW - FireScheduledMessage.OVERDUE_LIMIT_MS)

            val result = rearm()

            assertThat(messages.sent).hasSize(3)
            assertThat(result.fired).isEqualTo(3)
            assertThat(
                repo.rows.values
                    .map { it.state }
                    .toSet(),
            ).containsExactly(ScheduledState.SENT)
        }

    @Test
    fun `a message more than an hour overdue is missed and not sent`() =
        runTest {
            row(1, fireAt = NOW - FireScheduledMessage.OVERDUE_LIMIT_MS - 1)

            val result = rearm()

            assertThat(repo.rows.getValue(1).state).isEqualTo(ScheduledState.MISSED)
            assertThat(messages.sent).isEmpty()
            assertThat(result.missed).isEqualTo(1)
            assertThat(alarms.armed).isEmpty()
        }

    // ---- an interrupted send ----

    @Test
    fun `a send that was claimed minutes ago and never finished is failed, not sent again`() =
        runTest {
            row(1, ScheduledState.SENDING, claimedAt = NOW - RearmScheduledMessages.STALE_CLAIM_MS - 1)

            val result = rearm()

            assertThat(repo.rows.getValue(1).state).isEqualTo(ScheduledState.INTERRUPTED)
            assertThat(result.interrupted).isEqualTo(1)
            assertThat(messages.sent).isEmpty()
        }

    @Test
    fun `a claim made a moment ago is a send in flight in this process and is left alone`() =
        runTest {
            row(1, ScheduledState.SENDING, claimedAt = NOW - RearmScheduledMessages.STALE_CLAIM_MS)

            rearm()

            assertThat(repo.rows.getValue(1).state).isEqualTo(ScheduledState.SENDING)
        }

    @Test
    fun `a sending row with no claim time is treated as interrupted`() =
        runTest {
            row(1, ScheduledState.SENDING, claimedAt = null)

            rearm()

            assertThat(repo.rows.getValue(1).state).isEqualTo(ScheduledState.INTERRUPTED)
        }

    @Test
    fun `in plain minutes, claimed three minutes ago is abandoned and claimed one minute ago is in flight`() =
        runTest {
            row(1, ScheduledState.SENDING, claimedAt = NOW - 3 * 60_000)
            row(2, ScheduledState.SENDING, claimedAt = NOW - 60_000)

            rearm()

            assertThat(repo.rows.getValue(1).state).isEqualTo(ScheduledState.INTERRUPTED)
            assertThat(repo.rows.getValue(2).state).isEqualTo(ScheduledState.SENDING)
        }

    // ---- retention ----

    @Test
    fun `final rows older than thirty days are dropped and newer ones are kept`() =
        runTest {
            val cutoff = NOW - TimeUnit.DAYS.toMillis(30)
            row(1, ScheduledState.SENT, createdAt = cutoff - 1)
            row(2, ScheduledState.CANCELLED, createdAt = cutoff - 1)
            row(3, ScheduledState.SENT, createdAt = cutoff)
            row(4, ScheduledState.FAILED, createdAt = cutoff + 1)

            rearm()

            assertThat(repo.rows.keys).containsExactly(3L, 4L)
        }

    @Test
    fun `an old pending or sending message is never purged`() =
        runTest {
            val old = NOW - TimeUnit.DAYS.toMillis(90)
            row(1, ScheduledState.PENDING, fireAt = NOW + 60_000, createdAt = old)
            row(2, ScheduledState.SENDING, createdAt = old, claimedAt = NOW)

            rearm()

            assertThat(repo.rows.keys).containsExactly(1L, 2L)
        }

    // ---- failure injection ----

    @Test
    fun `a message that cannot be armed is reported and the others still are`() =
        runTest {
            row(1)
            row(2, fireAt = NOW + 120_000)
            var calls = 0
            val flaky =
                object : AlarmScheduler by alarms {
                    override fun arm(
                        id: Long,
                        fireAt: Long,
                    ): Boolean = if (calls++ == 0) throw SecurityException("refused") else alarms.arm(id, fireAt)
                }
            val partial = RearmScheduledMessages(repo, flaky, fire, problems, { now }) { stage, _ -> failures += stage }

            val result = partial()

            assertThat(failures).containsExactly("rearmScheduled")
            assertThat(alarms.armed.keys).containsExactly(2L)
            assertThat(result.armed).isEqualTo(1)
        }

    @Test
    fun `a store that cannot be read is reported and does not throw -- this runs at process start`() =
        runTest {
            repo.failure = IllegalStateException("not opened")

            val result = rearm()

            assertThat(failures).contains("readScheduled")
            assertThat(result).isEqualTo(RearmResult(0, 0, 0, 0))
        }

    // ---- what the user is told (step 2.6c) ----

    @Test
    fun `an overdue message found at start is told as missed, once`() =
        runTest {
            row(1, fireAt = NOW - 61 * 60_000)

            rearm()
            rearm()

            assertThat(scheduledNotifier.told.map { it.problem }).containsExactly(ScheduledProblem.MISSED)
        }

    @Test
    fun `a message 59 minutes late is sent and told nothing`() =
        runTest {
            row(1, fireAt = NOW - 59 * 60_000)

            rearm()

            assertThat(messages.sent).hasSize(1)
            assertThat(scheduledNotifier.told).isEmpty()
        }

    @Test
    fun `an interrupted send is told as interrupted, with words that do not say it failed`() =
        runTest {
            row(1, ScheduledState.SENDING, claimedAt = NOW - 3 * 60_000)

            rearm()

            assertThat(scheduledNotifier.told.map { it.problem }).containsExactly(ScheduledProblem.INTERRUPTED)
            assertThat(repo.rows.getValue(1).state).isEqualTo(ScheduledState.INTERRUPTED)
        }

    @Test
    fun `a send still in flight is told nothing`() =
        runTest {
            row(1, ScheduledState.SENDING, claimedAt = NOW - 60_000)

            rearm()

            assertThat(scheduledNotifier.told).isEmpty()
        }

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
