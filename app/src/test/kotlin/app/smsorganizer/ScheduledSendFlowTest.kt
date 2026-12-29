package app.smsorganizer

import android.app.AlarmManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.data.RoomScheduledMessageRepository
import app.smsorganizer.core.database.AppDatabase
import app.smsorganizer.core.database.buildAppDatabase
import app.smsorganizer.core.domain.DeleteWindow
import app.smsorganizer.core.domain.DiscardScheduled
import app.smsorganizer.core.domain.FireScheduledMessage
import app.smsorganizer.core.domain.RearmScheduledMessages
import app.smsorganizer.core.domain.RecipientGuard
import app.smsorganizer.core.domain.ScheduleMessage
import app.smsorganizer.core.domain.ScheduledProblem
import app.smsorganizer.core.domain.ScheduledProblems
import app.smsorganizer.core.domain.SendMessage
import app.smsorganizer.core.domain.SendScheduledNow
import app.smsorganizer.core.model.ScheduledState
import app.smsorganizer.core.telephony.ScheduledRearmReceiver
import app.smsorganizer.core.telephony.ScheduledSendReceiver
import app.smsorganizer.core.testing.FakeAlarmScheduler
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import app.smsorganizer.core.testing.FakeScheduledNotifier
import app.smsorganizer.core.testing.FakeSmsGateway
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * TC-SCHED-01..04 through the **real** pieces: real Room (**UNENCRYPTED**, docs/07 §3.10), the real use cases and
 * `SendMessage`; only the provider, the radio and the alarm clock are fakes. In `:app` because it is the one module
 * that sees all of them.
 *
 * **TC-SCHED-03 is the one a unit test cannot make**: "survives a reboot" is the database file and a fresh alarm
 * clock. A second `AppDatabase` over the same file stands for the process that comes up after boot, and a new
 * `FakeAlarmScheduler` for an `AlarmManager` that has forgotten everything.
 */
@RunWith(RobolectricTestRunner::class)
class ScheduledSendFlowTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val opened = mutableListOf<AppDatabase>()
    private val messages = FakeMessageRepository()
    private val gateway = FakeSmsGateway()
    private var now = START
    private val told = FakeScheduledNotifier()
    private val expectedReports = mutableSetOf<String>()
    private val appNotifier = FakeNotifier()

    @After
    fun close() = opened.forEach { it.close() }

    private fun open(): AppDatabase = buildAppDatabase(context, "scheduled-flow.db", null).also { opened += it }

    @Suppress("LongParameterList")
    private class Stack(
        val schedule: ScheduleMessage,
        val fire: FireScheduledMessage,
        val rearm: RearmScheduledMessages,
        val alarms: FakeAlarmScheduler,
        val repo: RoomScheduledMessageRepository,
        val sendNow: SendScheduledNow,
        val discard: DiscardScheduled,
    )

    private fun stackOver(database: AppDatabase): Stack {
        val repo = RoomScheduledMessageRepository({ database }, Dispatchers.Unconfined)
        val alarms = FakeAlarmScheduler()
        val report = { stage: String, failure: Throwable ->
            // Any failure is a bug, except the ones a test has said it is provoking.
            if (stage !in expectedReports) throw AssertionError("$stage failed", failure)
        }
        val problems = ScheduledProblems(told, appNotifier, FakeContactRepository(), report)
        val fire =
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
                report,
            )
        return Stack(
            ScheduleMessage(repo, alarms, RecipientGuard { true }, { now }, report),
            fire,
            RearmScheduledMessages(repo, alarms, fire, problems, { now }, report),
            alarms,
            repo,
            SendScheduledNow(repo, fire, problems, RecipientGuard { true }) { now },
            DiscardScheduled(repo, alarms, problems, report),
        )
    }

    @Test
    fun `two minutes ahead, it is not in the provider, then it is sent once with its SIM -- TC-SCHED-01 and 02`() =
        runBlocking<Unit> {
            val stack = stackOver(open())

            val id = stack.schedule.schedule("+919876500000", "happy birthday", 4, START + 120_000)!!
            assertThat(stack.alarms.armed).containsExactly(id, START + 120_000)
            assertThat(messages.sent).isEmpty()

            now = START + 120_000
            stack.fire(id)

            assertThat(messages.sent).hasSize(1)
            assertThat(messages.sent.single().body).isEqualTo("happy birthday")
            assertThat(messages.sent.single().subscriptionId).isEqualTo(4)
            stack.fire(id)
            assertThat(messages.sent).hasSize(1)
        }

    // ---- what the user is told, through the real store (step 2.6c) ----

    @Test
    fun `no service at the time is a failed message, told once, retried once, and never twice -- TC-SCHED-05`() =
        runBlocking<Unit> {
            val stack = stackOver(open())
            val id = stack.schedule.schedule("+919876500000", "hello", 1, START + 60_000)!!
            messages.insertOutgoingFailure = SecurityException("no SMS role")
            expectedReports += "scheduledSend"

            now = START + 60_000
            stack.fire(id)

            assertThat(stack.repo.find(id)!!.state).isEqualTo(ScheduledState.FAILED)
            assertThat(stack.repo.find(id)!!.body).isEqualTo("hello")
            assertThat(told.told.map { it.problem }).containsExactly(ScheduledProblem.FAILED)

            messages.insertOutgoingFailure = null
            assertThat(stack.sendNow(id, ScheduledState.FAILED)).isTrue()
            assertThat(stack.sendNow(id, ScheduledState.FAILED)).isFalse()

            assertThat(messages.sent.map { it.body }).containsExactly("hello")
            assertThat(stack.repo.find(id)!!.state).isEqualTo(ScheduledState.SENT)
            assertThat(stack.repo.find(id)!!.body).isEmpty()
            assertThat(told.cleared).containsExactly(id)
        }

    @Test
    fun `a message found two hours late at start is missed, told, and sent only when the user says so`() =
        runBlocking<Unit> {
            val first = stackOver(open())
            val id = first.schedule.schedule("+919876500000", "hello", 1, START + 60_000)!!

            now = START + 2 * 3_600_000
            val afterBoot = stackOver(open())
            afterBoot.rearm()
            afterBoot.rearm()

            assertThat(messages.sent).isEmpty()
            assertThat(afterBoot.repo.find(id)!!.state).isEqualTo(ScheduledState.MISSED)
            assertThat(told.told.map { it.problem }).containsExactly(ScheduledProblem.MISSED)

            assertThat(afterBoot.sendNow(id, ScheduledState.MISSED)).isTrue()
            assertThat(messages.sent.map { it.body }).containsExactly("hello")
        }

    @Test
    fun `a radio that refuses after the hand-off leaves one failed bubble and a quiet scheduled row`() =
        runBlocking<Unit> {
            val stack = stackOver(open())
            val id = stack.schedule.schedule("+919876500000", "hello", 1, START + 60_000)!!
            gateway.failure = UnsupportedOperationException("no telephony")
            expectedReports += "scheduledSendRefused"

            now = START + 60_000
            stack.fire(id)

            assertThat(stack.repo.find(id)!!.state).isEqualTo(ScheduledState.SENT)
            assertThat(messages.sent).hasSize(1)
            assertThat(appNotifier.sendFailures).hasSize(1)
            assertThat(told.told).isEmpty()
            assertThat(stack.sendNow(id, ScheduledState.FAILED)).isFalse()
            assertThat(messages.sent).hasSize(1)
        }

    @Test
    fun `an interrupted send is told with its own words, and discarding it takes the text off the disk`() =
        runBlocking<Unit> {
            val stack = stackOver(open())
            val id = stack.schedule.schedule("+919876500000", "hello", 1, START + 60_000)!!
            stack.repo.claim(id, START + 60_000)

            now = START + 60_000 + 3 * 60_000
            stack.rearm()

            assertThat(stack.repo.find(id)!!.state).isEqualTo(ScheduledState.INTERRUPTED)
            assertThat(told.told.map { it.problem }).containsExactly(ScheduledProblem.INTERRUPTED)
            assertThat(messages.sent).isEmpty()

            assertThat(stack.discard(id, ScheduledState.INTERRUPTED)).isTrue()
            assertThat(stack.repo.find(id)).isNull()
        }

    @Test
    fun `after a reboot the pending messages are armed again from the database -- TC-SCHED-03`() =
        runBlocking<Unit> {
            val first = open()
            val id = stackOver(first).schedule.schedule("+919876500000", "hello", 1, START + 3_600_000)!!
            val cancelled = stackOver(first).schedule.schedule("+919876500000", "never", 1, START + 7_200_000)!!
            stackOver(first).schedule.cancel(cancelled)
            first.close()

            // The reboot: a new process, a new database object over the same file, an alarm clock with nothing set.
            val afterBoot = stackOver(open())
            assertThat(afterBoot.alarms.armed).isEmpty()

            afterBoot.rearm()

            assertThat(afterBoot.alarms.armed).containsExactly(id, START + 3_600_000)
            assertThat(messages.sent).isEmpty()
        }

    @Test
    fun `a phone that was off sends what is 59 minutes late on boot and does not send what is 61 minutes late`() =
        runBlocking<Unit> {
            val first = open()
            val stack = stackOver(first)
            val missed = stack.schedule.schedule("+919876500000", "61 minutes late", 1, START + 60_000)!!
            val sent = stack.schedule.schedule("+919876500000", "59 minutes late", 1, START + 180_000)!!
            first.close()

            now = START + 60_000 + 61 * 60_000
            val afterBoot = stackOver(open())
            val result = afterBoot.rearm()

            assertThat(messages.sent.map { it.body }).containsExactly("59 minutes late")
            assertThat(result.fired).isEqualTo(1)
            assertThat(result.missed).isEqualTo(1)
            // Neither is armed: one went, and one was never attempted and waits for the user (step 2.6c).
            assertThat(afterBoot.alarms.armed).isEmpty()
            assertThat(missed).isNotEqualTo(sent)
        }

    @Test
    fun `a cancel before it fires is remembered across a restart and nothing ever sends -- TC-SCHED-04`() =
        runBlocking<Unit> {
            val first = open()
            val stack = stackOver(first)
            val id = stack.schedule.schedule("+919876500000", "hello", 1, START + 60_000)!!
            assertThat(stack.schedule.cancel(id)).isTrue()
            first.close()

            now = START + 60_000
            val afterBoot = stackOver(open())
            afterBoot.rearm()
            afterBoot.fire(id)

            assertThat(messages.sent).isEmpty()
            assertThat(afterBoot.alarms.armed).isEmpty()
        }

    @Test
    fun `an edit moves the time, and the old time never fires -- TC-SCHED-04`() =
        runBlocking<Unit> {
            val stack = stackOver(open())
            val id = stack.schedule.schedule("+919876500000", "first", 1, START + 60_000)!!
            stack.schedule.edit(id, "second", START + 600_000, 2)

            now = START + 60_000
            stack.fire(id)
            assertThat(messages.sent).isEmpty()

            now = START + 600_000
            stack.fire(id)
            assertThat(messages.sent.single().body).isEqualTo("second")
            assertThat(messages.sent.single().subscriptionId).isEqualTo(2)
        }

    @Test
    fun `an alarm for a row that is not there reports itself instead of vanishing`() =
        runBlocking<Unit> {
            val stack = stackOver(open())

            val failure = runCatching { stack.fire(404) }.exceptionOrNull()

            // The harness above turns every report into an error so that a silent failure cannot pass.
            assertThat(failure).isInstanceOf(AssertionError::class.java)
            assertThat(failure!!.message).contains("scheduledRowGone")
            assertThat(messages.sent).isEmpty()
        }

    @Test
    fun `the manifest declares the alarm receiver unexported and the re-arm receiver for the three broadcasts`() {
        val pm = context.packageManager

        val send = pm.getReceiverInfo(ComponentName(context, ScheduledSendReceiver::class.java), 0)
        assertThat(send.exported).isFalse()

        val rearm = pm.getReceiverInfo(ComponentName(context, ScheduledRearmReceiver::class.java), 0)
        assertThat(rearm.exported).isFalse()
        for (action in ScheduledRearmReceiver.ACTIONS) {
            val found =
                pm
                    .queryBroadcastReceivers(Intent(action).setPackage(context.packageName), PackageManager.MATCH_ALL)
                    .map { it.activityInfo.name }
            assertThat(found).contains(ScheduledRearmReceiver::class.java.name)
        }
        assertThat(
            ScheduledRearmReceiver.ACTIONS,
        ).contains(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)
        assertThat(ScheduledState.entries.filter { it.isFinal }).containsExactly(
            ScheduledState.SENT,
            ScheduledState.CANCELLED,
            ScheduledState.FAILED,
            ScheduledState.MISSED,
            ScheduledState.INTERRUPTED,
        )
    }

    private companion object {
        const val START = 1_800_000_000_000L
    }
}
