package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ScheduledState
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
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
 * Step 2.18: a message that comes due while its recipient's conversation is waiting out a delete's undo window is
 * **held**: not claimed, not sent, armed again for just after the window (ADR-0009). Not cancelled either, because the
 * user can still undo, and cancelling at the tap would have destroyed a message they wanted.
 */
class FireHeldByDeleteTest {
    private val repo = FakeScheduledMessageRepository()
    private val alarms = FakeAlarmScheduler()
    private val messages = FakeMessageRepository()
    private val gateway = FakeSmsGateway()
    private val failures = mutableListOf<String>()
    private var now = FIRE_AT
    private val window = DeleteWindow()
    private val problems =
        ScheduledProblems(FakeScheduledNotifier(), FakeNotifier(), FakeContactRepository()) { s, _ -> failures += s }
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
            window,
            { now },
        ) { s, _ ->
            failures += s
        }
    private val schedule = ScheduleMessage(repo, alarms, RecipientGuard { true }, { now - 120_000 }) { _, _ -> }
    private val sendNow = SendScheduledNow(repo, fire, problems, RecipientGuard { true }) { now }
    private val forget = ForgetScheduled(repo, schedule) { s, _ -> failures += s }
    private val asha = SenderBlockKey(SenderBlockKind.NUMBER, "9876500000")

    private suspend fun scheduled(address: String = "+919876500000") =
        schedule.schedule(address, "happy birthday", 4, FIRE_AT)!!

    @Test
    fun `a message due while its recipient's delete is waiting is not sent and not claimed`() =
        runTest {
            val id = scheduled()
            window.hold(listOf(asha))

            assertThat(fire(id)).isEqualTo(FireOutcome.HELD)

            assertThat(messages.sent).isEmpty()
            assertThat(gateway.sent).isEmpty()
            assertThat(repo.rows.getValue(id).state).isEqualTo(ScheduledState.PENDING)
        }

    @Test
    fun `it is armed again for just after the window`() =
        runTest {
            val id = scheduled()
            window.hold(listOf(asha))

            fire(id)

            assertThat(alarms.armed[id]).isEqualTo(FIRE_AT + DeleteWindow.RECHECK_MS)
        }

    /** The undo path: the window ended without the delete, so the re-armed alarm finds nothing holding it and sends. */
    @Test
    fun `once the sender is released the same message sends`() =
        runTest {
            val id = scheduled()
            window.hold(listOf(asha))
            fire(id)
            window.release(listOf(asha))
            now = FIRE_AT + DeleteWindow.RECHECK_MS

            assertThat(fire(id)).isEqualTo(FireOutcome.SENT)

            assertThat(messages.sent.single().body).isEqualTo("happy birthday")
        }

    /** The commit path: the delete took the row with it before the re-armed alarm, which then finds no pending row. */
    @Test
    fun `when the delete committed first the re-armed alarm sends nothing`() =
        runTest {
            val id = scheduled()
            window.hold(listOf(asha))
            fire(id)
            schedule.cancel(id)
            window.release(listOf(asha))
            now = FIRE_AT + DeleteWindow.RECHECK_MS

            assertThat(fire(id)).isEqualTo(FireOutcome.SKIPPED)

            assertThat(messages.sent).isEmpty()
        }

    @Test
    fun `a message to somebody else is sent as usual while one person's delete waits`() =
        runTest {
            val other = scheduled(address = "+919876500001")
            window.hold(listOf(asha))

            assertThat(fire(other)).isEqualTo(FireOutcome.SENT)
        }

    @Test
    fun `a platform that refuses the re-arm is reported and the row stays pending`() =
        runTest {
            val id = scheduled()
            window.hold(listOf(asha))
            alarms.armFailure = SecurityException("no exact alarms")

            assertThat(fire(id)).isEqualTo(FireOutcome.HELD)

            assertThat(failures).contains("armAlarm")
            assertThat(repo.rows.getValue(id).state).isEqualTo(ScheduledState.PENDING)
        }

    private fun didNotGo(state: ScheduledState): Long {
        repo.rows[9] =
            app.smsorganizer.core.model.ScheduledMessage(
                9,
                "+919876500000",
                "happy birthday",
                4,
                FIRE_AT - 5_000,
                state,
                1L,
            )
        return 9
    }

    /**
     * The second caller of the fire path: **Send now / Retry / Send again** on the Scheduled screen and in a
     * notification (`SendScheduledNow`). It revives the row and fires it **through the same `FireScheduledMessage`**,
     * so the hold applies to it as it does to the alarm. A hold that only one of two callers respects is not a hold,
     * so this is asserted, not assumed: tap delete, open the Scheduled screen inside the ten seconds, tap Send now,
     * and it does not send.
     */
    @Test
    fun `Send now inside the window is held like the alarm, and the delete then takes it`() =
        runTest {
            val id = didNotGo(ScheduledState.FAILED)
            window.hold(listOf(asha))

            assertThat(sendNow(id, ScheduledState.FAILED)).isTrue()

            assertThat(messages.sent).isEmpty()
            assertThat(gateway.sent).isEmpty()
            assertThat(repo.rows.getValue(id).state).isEqualTo(ScheduledState.PENDING)
            assertThat(alarms.armed[id]).isEqualTo(FIRE_AT + DeleteWindow.RECHECK_MS)

            // The delete commits: its scheduled messages go before the hold is released, and the re-armed alarm
            // finds nothing.
            forget.of(asha)
            window.release(listOf(asha))
            now = FIRE_AT + DeleteWindow.RECHECK_MS
            assertThat(fire(id)).isEqualTo(FireOutcome.SKIPPED)
            assertThat(messages.sent).isEmpty()
        }

    @Test
    fun `Send now inside the window sends after an undo`() =
        runTest {
            val id = didNotGo(ScheduledState.MISSED)
            window.hold(listOf(asha))
            sendNow(id, ScheduledState.MISSED)

            window.release(listOf(asha))
            now = FIRE_AT + DeleteWindow.RECHECK_MS

            assertThat(fire(id)).isEqualTo(FireOutcome.SENT)
            assertThat(messages.sent.single().body).isEqualTo("happy birthday")
        }

    private companion object {
        const val FIRE_AT = 1_700_000_000_000L
    }
}
