package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ScheduledState
import app.smsorganizer.core.testing.FakeAlarmScheduler
import app.smsorganizer.core.testing.FakeScheduledMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * Schedule, edit and cancel (FR-M21, step 2.6a; **TC-SCHED-04's domain half**): the row is stored first and the
 * alarm armed second, and cancel and edit change the row before the alarm, in both directions.
 */
class ScheduleMessageTest {
    private val repo = FakeScheduledMessageRepository()
    private val alarms = FakeAlarmScheduler()
    private val failures = mutableListOf<String>()
    private var now = NOW
    private val schedule =
        ScheduleMessage(repo, alarms, RecipientGuard { true }, { now }) { stage, _ ->
            failures +=
                stage
        }

    private suspend fun scheduled(fireAt: Long = NOW + 120_000) =
        schedule.schedule("+919876500000", "hello", 3, fireAt)!!

    // ---- schedule ----

    @Test
    fun `a message is stored pending and its alarm is armed for the time chosen`() =
        runTest {
            val id = scheduled(NOW + 120_000)

            val row = repo.rows.getValue(id)
            assertThat(row.state).isEqualTo(ScheduledState.PENDING)
            assertThat(row.address).isEqualTo("+919876500000")
            assertThat(row.body).isEqualTo("hello")
            assertThat(row.subscriptionId).isEqualTo(3)
            assertThat(row.fireAt).isEqualTo(NOW + 120_000)
            assertThat(row.createdAt).isEqualTo(NOW)
            assertThat(alarms.armed).containsExactly(id, NOW + 120_000)
        }

    @Test
    fun `a blank recipient, a blank body and a time that is not ahead store and arm nothing`() =
        runTest {
            assertThat(schedule.schedule(" ", "hello", 1, NOW + 1)).isNull()
            assertThat(schedule.schedule("+919876500000", "  ", 1, NOW + 1)).isNull()
            assertThat(schedule.schedule("+919876500000", "hello", 1, NOW)).isNull()
            assertThat(schedule.schedule("+919876500000", "hello", 1, NOW - 1)).isNull()

            assertThat(repo.rows).isEmpty()
            assertThat(alarms.armCalls).isEmpty()
        }

    @Test
    fun `the earliest time that is allowed is one millisecond ahead`() =
        runTest {
            assertThat(schedule.schedule("+919876500000", "hello", 1, NOW + 1)).isNotNull()
        }

    @Test
    fun `an alarm the platform refuses leaves the message pending, reported -- the next start arms it`() =
        runTest {
            alarms.armFailure = SecurityException("exact alarms not allowed")

            val id = schedule.schedule("+919876500000", "hello", 1, NOW + 60_000)

            assertThat(id).isNotNull()
            assertThat(repo.rows.getValue(id!!).state).isEqualTo(ScheduledState.PENDING)
            assertThat(failures).containsExactly("armAlarm")
        }

    @Test
    fun `a store that cannot be written is an error and nothing is armed`() =
        runTest {
            repo.failure = IllegalStateException("not opened")

            assertThat(runCatching { schedule.schedule("+919876500000", "hello", 1, NOW + 60_000) }.isFailure).isTrue()
            assertThat(alarms.armCalls).isEmpty()
        }

    // ---- edit ----

    @Test
    fun `editing changes the text, the time and the SIM, and moves the alarm`() =
        runTest {
            val id = scheduled(NOW + 60_000)

            assertThat(schedule.edit(id, "new text", NOW + 300_000, 7)).isTrue()

            val row = repo.rows.getValue(id)
            assertThat(row.body).isEqualTo("new text")
            assertThat(row.fireAt).isEqualTo(NOW + 300_000)
            assertThat(row.subscriptionId).isEqualTo(7)
            assertThat(row.state).isEqualTo(ScheduledState.PENDING)
            // One alarm for the message, at the new time: the old one does not still stand.
            assertThat(alarms.armed).containsExactly(id, NOW + 300_000)
        }

    @Test
    fun `a message that has left pending cannot be edited, and nothing is armed`() =
        runTest {
            val id = scheduled()
            repo.transition(id, ScheduledState.PENDING, ScheduledState.SENT)
            alarms.armCalls.clear()

            assertThat(schedule.edit(id, "late edit", NOW + 500_000, 1)).isFalse()

            // Not edited: the text it had when it was sent is gone (a tombstone), and "late edit" never arrived.
            assertThat(repo.rows.getValue(id).body).isEmpty()
            assertThat(alarms.armCalls).isEmpty()
        }

    @Test
    fun `an edit to a time that is not ahead, or to nothing, changes nothing`() =
        runTest {
            val id = scheduled(NOW + 60_000)
            alarms.armCalls.clear()

            assertThat(schedule.edit(id, "ok", NOW, 1)).isFalse()
            assertThat(schedule.edit(id, "   ", NOW + 90_000, 1)).isFalse()

            assertThat(repo.rows.getValue(id).body).isEqualTo("hello")
            assertThat(repo.rows.getValue(id).fireAt).isEqualTo(NOW + 60_000)
            assertThat(alarms.armCalls).isEmpty()
        }

    @Test
    fun `editing a message that is not there is false`() =
        runTest {
            assertThat(schedule.edit(99, "x", NOW + 60_000, 1)).isFalse()
        }

    @Test
    fun `an edit whose alarm cannot be set is still made, and reported`() =
        runTest {
            val id = scheduled(NOW + 60_000)
            alarms.armFailure = IllegalStateException("no alarm service")

            assertThat(schedule.edit(id, "new", NOW + 90_000, 1)).isTrue()

            assertThat(repo.rows.getValue(id).fireAt).isEqualTo(NOW + 90_000)
            assertThat(failures).containsExactly("armAlarm")
        }

    // ---- cancel ----

    @Test
    fun `cancelling marks it cancelled and takes the alarm down`() =
        runTest {
            val id = scheduled()

            assertThat(schedule.cancel(id)).isTrue()

            assertThat(repo.rows.getValue(id).state).isEqualTo(ScheduledState.CANCELLED)
            assertThat(alarms.cancelled).containsExactly(id)
            assertThat(alarms.armed).isEmpty()
        }

    @Test
    fun `a cancelled row is kept, so an absent one never means cancelled`() =
        runTest {
            val id = scheduled()

            schedule.cancel(id)

            assertThat(repo.rows).containsKey(id)
        }

    @Test
    fun `a cancelled message keeps its row and loses its text`() =
        runTest {
            val id = scheduled()

            schedule.cancel(id)

            assertThat(repo.rows.getValue(id).body).isEmpty()
            assertThat(repo.rows.getValue(id).address).isEqualTo("+919876500000")
        }

    @Test
    fun `a message that is only edited keeps its text`() =
        runTest {
            val id = scheduled()

            schedule.edit(id, "new text", NOW + 300_000, 1)

            assertThat(repo.rows.getValue(id).body).isEqualTo("new text")
        }

    @Test
    fun `cancelling twice, or a message already sent, is false and cancels no alarm`() =
        runTest {
            val id = scheduled()
            schedule.cancel(id)
            alarms.cancelled.clear()
            val sent = scheduled()
            repo.transition(sent, ScheduledState.PENDING, ScheduledState.SENT)

            assertThat(schedule.cancel(id)).isFalse()
            assertThat(schedule.cancel(sent)).isFalse()

            assertThat(repo.rows.getValue(sent).state).isEqualTo(ScheduledState.SENT)
            assertThat(alarms.cancelled).isEmpty()
        }

    @Test
    fun `an alarm that cannot be taken down still cancels the message, reported`() =
        runTest {
            val id = scheduled()
            alarms.cancelFailure = IllegalStateException("no alarm service")

            assertThat(schedule.cancel(id)).isTrue()

            assertThat(repo.rows.getValue(id).state).isEqualTo(ScheduledState.CANCELLED)
            assertThat(failures).containsExactly("cancelAlarm")
        }

    @Test
    fun `cancelling a message that is not there is false`() =
        runTest {
            assertThat(schedule.cancel(99)).isFalse()
        }

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
