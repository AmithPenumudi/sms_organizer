package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ScheduledMessage
import app.smsorganizer.core.model.ScheduledState
import app.smsorganizer.core.testing.FakeAlarmScheduler
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeScheduledMessageRepository
import app.smsorganizer.core.testing.FakeSmsGateway
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * The fire path (FR-M21, step 2.6a, ADR-0024): **TC-SCHED-01** (it sends at that time, once, with the right
 * SIM), **TC-SCHED-02** (nothing is in the provider before it fires), and every refusal -- each in both
 * directions, because the row decides and not the alarm.
 */
class FireScheduledMessageTest {
    private val repo = FakeScheduledMessageRepository()
    private val alarms = FakeAlarmScheduler()
    private val messages = FakeMessageRepository()
    private val gateway = FakeSmsGateway()
    private val failures = mutableListOf<String>()
    private var now = FIRE_AT
    private val fire =
        FireScheduledMessage(repo, SendMessage(messages, gateway) { now }, alarms, { now }) { stage, _ ->
            failures +=
                stage
        }
    private val schedule = ScheduleMessage(repo, alarms, { now - 120_000 }) { _, _ -> }

    private suspend fun scheduled(
        address: String = "+919876500000",
        body: String = "happy birthday",
        sim: Int = 4,
    ): Long = schedule.schedule(address, body, sim, FIRE_AT)!!

    // ---- TC-SCHED-01 / 02 ----

    @Test
    fun `nothing is in the provider before it fires`() =
        runTest {
            scheduled()

            assertThat(messages.sent).isEmpty()
            assertThat(gateway.sent).isEmpty()
        }

    @Test
    fun `at its time it is sent once, with its text, its recipient and its SIM`() =
        runTest {
            val id = scheduled()

            assertThat(fire(id)).isEqualTo(FireOutcome.SENT)

            val sent = messages.sent.single()
            assertThat(sent.address).isEqualTo("+919876500000")
            assertThat(sent.body).isEqualTo("happy birthday")
            assertThat(sent.subscriptionId).isEqualTo(4)
            assertThat(gateway.sent).hasSize(1)
            assertThat(repo.rows.getValue(id).state).isEqualTo(ScheduledState.SENT)
        }

    @Test
    fun `a second fire sends nothing more -- a double fire sends once`() =
        runTest {
            val id = scheduled()

            fire(id)
            assertThat(fire(id)).isEqualTo(FireOutcome.SKIPPED)

            assertThat(messages.sent).hasSize(1)
        }

    // ---- the row decides ----

    @Test
    fun `a cancelled message does not send, quietly`() =
        runTest {
            val id = scheduled()
            schedule.cancel(id)

            assertThat(fire(id)).isEqualTo(FireOutcome.SKIPPED)

            assertThat(messages.sent).isEmpty()
            assertThat(failures).isEmpty()
        }

    @Test
    fun `a message that is not pending does not send`() =
        runTest {
            for (state in listOf(
                ScheduledState.SENDING,
                ScheduledState.SENT,
                ScheduledState.FAILED,
                ScheduledState.MISSED,
            )) {
                val id = scheduled()
                repo.rows[id] = repo.rows.getValue(id).copy(state = state)

                assertThat(fire(id)).isEqualTo(FireOutcome.SKIPPED)
            }
            assertThat(messages.sent).isEmpty()
        }

    @Test
    fun `an alarm for the old time of an edited message arms the new time and sends nothing`() =
        runTest {
            val id = scheduled()
            schedule.edit(id, "later text", FIRE_AT + 600_000, 4)
            alarms.armCalls.clear()

            assertThat(fire(id)).isEqualTo(FireOutcome.EARLY)

            assertThat(messages.sent).isEmpty()
            assertThat(alarms.armed).containsExactly(id, FIRE_AT + 600_000)
            assertThat(repo.rows.getValue(id).state).isEqualTo(ScheduledState.PENDING)
        }

    @Test
    fun `an early alarm for a message that is not pending sets nothing and says nothing`() =
        runTest {
            val id = scheduled()
            schedule.cancel(id)
            alarms.armCalls.clear()
            now = FIRE_AT - 10 * FireScheduledMessage.EARLY_TOLERANCE_MS

            assertThat(fire(id)).isEqualTo(FireOutcome.SKIPPED)

            assertThat(alarms.armCalls).isEmpty()
            assertThat(failures).isEmpty()
        }

    @Test
    fun `an edited message sends its new text and SIM`() =
        runTest {
            val id = scheduled()
            schedule.edit(id, "new text", FIRE_AT, 9)

            fire(id)

            assertThat(messages.sent.single().body).isEqualTo("new text")
            assertThat(messages.sent.single().subscriptionId).isEqualTo(9)
        }

    @Test
    fun `sixty seconds early is on time, a millisecond more is early`() =
        runTest {
            val id = scheduled()

            now = FIRE_AT - FireScheduledMessage.EARLY_TOLERANCE_MS - 1
            assertThat(fire(id)).isEqualTo(FireOutcome.EARLY)
            assertThat(messages.sent).isEmpty()

            now = FIRE_AT - FireScheduledMessage.EARLY_TOLERANCE_MS
            assertThat(fire(id)).isEqualTo(FireOutcome.SENT)
        }

    @Test
    fun `an early alarm that cannot be armed again is reported and sends nothing`() =
        runTest {
            val id = scheduled()
            now = FIRE_AT - 10 * FireScheduledMessage.EARLY_TOLERANCE_MS
            alarms.armFailure = IllegalStateException("no alarm service")

            assertThat(fire(id)).isEqualTo(FireOutcome.EARLY)

            assertThat(failures).containsExactly("armAlarm")
            assertThat(messages.sent).isEmpty()
        }

    // ---- overdue: the boundary on both sides ----

    @Test
    fun `exactly an hour overdue still sends, a millisecond more is missed and never sent`() =
        runTest {
            val onTime = scheduled()
            val tooLate = scheduled()

            now = FIRE_AT + FireScheduledMessage.OVERDUE_LIMIT_MS
            assertThat(fire(onTime)).isEqualTo(FireOutcome.SENT)

            now = FIRE_AT + FireScheduledMessage.OVERDUE_LIMIT_MS + 1
            assertThat(fire(tooLate)).isEqualTo(FireOutcome.MISSED)

            assertThat(messages.sent).hasSize(1)
            assertThat(repo.rows.getValue(tooLate).state).isEqualTo(ScheduledState.MISSED)
        }

    @Test
    fun `a missed message is not claimed or sent by a second fire either`() =
        runTest {
            val id = scheduled()
            now = FIRE_AT + 2 * FireScheduledMessage.OVERDUE_LIMIT_MS

            fire(id)
            assertThat(fire(id)).isEqualTo(FireOutcome.SKIPPED)

            assertThat(messages.sent).isEmpty()
        }

    @Test
    fun `in plain minutes, 61 minutes late is missed, 59 is sent, 61 seconds early is early, 59 is on time`() =
        runTest {
            val late61 = scheduled()
            val late59 = scheduled()
            val early61 = scheduled()
            val early59 = scheduled()

            now = FIRE_AT + 61 * 60_000
            assertThat(fire(late61)).isEqualTo(FireOutcome.MISSED)
            now = FIRE_AT + 59 * 60_000
            assertThat(fire(late59)).isEqualTo(FireOutcome.SENT)
            now = FIRE_AT - 61_000
            assertThat(fire(early61)).isEqualTo(FireOutcome.EARLY)
            now = FIRE_AT - 59_000
            assertThat(fire(early59)).isEqualTo(FireOutcome.SENT)
        }

    // ---- a tombstone keeps its row and not its text (ADR-0024) ----

    @Test
    fun `a sent message loses its text, because the provider has it`() =
        runTest {
            val id = scheduled()

            fire(id)

            assertThat(repo.rows.getValue(id).state).isEqualTo(ScheduledState.SENT)
            assertThat(repo.rows.getValue(id).body).isEmpty()
            assertThat(messages.sent.single().body).isEqualTo("happy birthday")
        }

    @Test
    fun `a message that failed or was missed keeps its text, because the user can still act on it`() =
        runTest {
            val failed = scheduled()
            messages.insertOutgoingFailure = SecurityException("not the default SMS app")
            fire(failed)
            messages.insertOutgoingFailure = null
            val missed = scheduled()
            now = FIRE_AT + 2 * FireScheduledMessage.OVERDUE_LIMIT_MS
            fire(missed)

            assertThat(repo.rows.getValue(failed).state).isEqualTo(ScheduledState.FAILED)
            assertThat(repo.rows.getValue(failed).body).isEqualTo("happy birthday")
            assertThat(repo.rows.getValue(missed).state).isEqualTo(ScheduledState.MISSED)
            assertThat(repo.rows.getValue(missed).body).isEqualTo("happy birthday")
        }

    // ---- failure injection ----

    @Test
    fun `no row at all is reported and sends nothing -- the one place a Keystore loss can be seen`() =
        runTest {
            assertThat(fire(42)).isEqualTo(FireOutcome.GONE)

            assertThat(failures).containsExactly("scheduledRowGone")
            assertThat(messages.sent).isEmpty()
        }

    @Test
    fun `a provider that refuses the write fails the message and sends nothing`() =
        runTest {
            val id = scheduled()
            messages.insertOutgoingFailure = SecurityException("not the default SMS app")

            assertThat(fire(id)).isEqualTo(FireOutcome.FAILED)

            assertThat(repo.rows.getValue(id).state).isEqualTo(ScheduledState.FAILED)
            assertThat(failures).containsExactly("scheduledSend")
            assertThat(gateway.sent).isEmpty()
        }

    @Test
    fun `a radio that refuses the send fails the row too, and the failed bubble is the message's own`() =
        runTest {
            val id = scheduled()
            gateway.failure = UnsupportedOperationException("no telephony")

            assertThat(fire(id)).isEqualTo(FireOutcome.FAILED)

            assertThat(repo.rows.getValue(id).state).isEqualTo(ScheduledState.FAILED)
            // `SendMessage` left the row in the outbox marked failed, which is what shows Retry.
            assertThat(messages.sent).hasSize(1)
        }

    @Test
    fun `a message with nothing to send fails, and is not marked sent`() =
        runTest {
            val id = scheduled()
            repo.rows[id] = repo.rows.getValue(id).copy(body = " ")

            assertThat(fire(id)).isEqualTo(FireOutcome.FAILED)

            assertThat(repo.rows.getValue(id).state).isEqualTo(ScheduledState.FAILED)
            assertThat(messages.sent).isEmpty()
        }

    @Test
    fun `a store that fails after the send leaves the row sending and sends nothing twice`() =
        runTest {
            val id = scheduled()
            repo.failTransitionTo = ScheduledState.SENT

            assertThat(runCatching { fire(id) }.isFailure).isTrue()

            // The text went; the row says it is mid-send, which RearmScheduledMessages turns into a failure
            // that says the message may or may not have gone. It is not sent again.
            assertThat(messages.sent).hasSize(1)
            assertThat(repo.rows.getValue(id).state).isEqualTo(ScheduledState.SENDING)
            repo.failTransitionTo = null
            assertThat(fire(id)).isEqualTo(FireOutcome.SKIPPED)
            assertThat(messages.sent).hasSize(1)
        }

    @Test
    fun `a store that cannot be read at all is an error for the caller, and nothing is sent`() =
        runTest {
            val id = scheduled()
            repo.findFailure = IllegalStateException("not opened")

            assertThat(runCatching { fire(id) }.isFailure).isTrue()
            assertThat(messages.sent).isEmpty()
        }

    private companion object {
        const val FIRE_AT = 1_800_000_000_000L
    }
}
