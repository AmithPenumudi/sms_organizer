package app.smsorganizer.core.telephony

import android.app.AlarmManager
import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.domain.DeleteWindow
import app.smsorganizer.core.domain.FireScheduledMessage
import app.smsorganizer.core.domain.RearmScheduledMessages
import app.smsorganizer.core.domain.RecipientGuard
import app.smsorganizer.core.domain.ScheduledProblems
import app.smsorganizer.core.domain.SendMessage
import app.smsorganizer.core.model.ScheduledState
import app.smsorganizer.core.testing.FakeAlarmScheduler
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import app.smsorganizer.core.testing.FakeScheduledMessageRepository
import app.smsorganizer.core.testing.FakeScheduledNotifier
import app.smsorganizer.core.testing.FakeSmsGateway
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The two receivers of a scheduled send (step 2.6a, ADR-0024): the alarm going off, and the broadcasts that make the
 * app arm everything again. Each reaches the graph through the `Application`, the inversion `SmsStatusReceiver` uses,
 * so the test supplies an `Application` that is a host.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = ScheduledReceiversTest.HostApplication::class)
class ScheduledReceiversTest {
    class HostApplication :
        Application(),
        ScheduledSendHost {
        override lateinit var fireScheduledMessage: FireScheduledMessage
        override lateinit var rearmScheduledMessages: RearmScheduledMessages
        override lateinit var applicationScope: CoroutineScope
    }

    private val app = ApplicationProvider.getApplicationContext<HostApplication>()
    private val repo = FakeScheduledMessageRepository()
    private val alarms = FakeAlarmScheduler()
    private val messages = FakeMessageRepository()
    private val failures = mutableListOf<String>()

    private fun TestScope.host() {
        val send = SendMessage(messages, FakeSmsGateway(), RecipientGuard { true }) { NOW }
        val problems =
            ScheduledProblems(FakeScheduledNotifier(), FakeNotifier(), FakeContactRepository()) { stage, _ ->
                failures +=
                    stage
            }
        val fire =
            FireScheduledMessage(repo, send, alarms, problems, DeleteWindow(), { NOW }) { stage, _ ->
                failures += stage
            }
        app.fireScheduledMessage = fire
        app.rearmScheduledMessages =
            RearmScheduledMessages(repo, alarms, fire, problems, { NOW }) { stage, _ -> failures += stage }
        app.applicationScope = this
    }

    private suspend fun pending(fireAt: Long = NOW) = repo.add("+919876500000", "hello", 2, fireAt, NOW - 1_000)

    private fun fireIntent(id: Long) =
        Intent(AlarmManagerScheduler.ACTION_FIRE).setData(Uri.parse("sms-organizer-scheduled://$id"))

    // ---- the alarm ----

    @Test
    fun `an alarm sends the message it names and not another`() =
        runTest {
            host()
            // A decoy first, so the message under test is not the one with the first id.
            val decoy = repo.add("+919876500009", "decoy", 1, NOW, NOW - 1_000)
            val id = pending()
            assertThat(id).isNotEqualTo(decoy)

            ScheduledSendReceiver().onReceive(app, fireIntent(id))
            testScheduler.advanceUntilIdle()

            assertThat(messages.sent.single().body).isEqualTo("hello")
            assertThat(repo.rows.getValue(id).state).isEqualTo(ScheduledState.SENT)
            assertThat(repo.rows.getValue(decoy).state).isEqualTo(ScheduledState.PENDING)
        }

    @Test
    fun `an alarm for a message that is gone is reported and sends nothing`() =
        runTest {
            host()

            ScheduledSendReceiver().onReceive(app, fireIntent(404))
            testScheduler.advanceUntilIdle()

            assertThat(failures).containsExactly("scheduledRowGone")
            assertThat(messages.sent).isEmpty()
        }

    @Test
    fun `another action, or no message named, does nothing`() =
        runTest {
            host()
            val id = pending()

            ScheduledSendReceiver().onReceive(
                app,
                Intent("something.else").setData(Uri.parse("sms-organizer-scheduled://$id")),
            )
            ScheduledSendReceiver().onReceive(app, Intent(AlarmManagerScheduler.ACTION_FIRE))
            ScheduledSendReceiver().onReceive(
                app,
                Intent(AlarmManagerScheduler.ACTION_FIRE).setData(Uri.parse("x://notanumber")),
            )
            testScheduler.advanceUntilIdle()

            assertThat(messages.sent).isEmpty()
            assertThat(repo.rows.getValue(id).state).isEqualTo(ScheduledState.PENDING)
        }

    @Test
    fun `a fire that throws is caught, and the receiver finishes`() =
        runTest {
            host()
            val id = pending()
            repo.findFailure = IllegalStateException("not opened")

            ScheduledSendReceiver().onReceive(app, fireIntent(id))
            testScheduler.advanceUntilIdle()

            assertThat(messages.sent).isEmpty()
        }

    // ---- the re-arm broadcasts ----

    @Test
    fun `each of the three broadcasts arms every pending message again`() =
        runTest {
            host()
            val id = pending(fireAt = NOW + 60_000)

            for (action in ScheduledRearmReceiver.ACTIONS) {
                alarms.armed.clear()

                ScheduledRearmReceiver().onReceive(app, Intent(action))
                testScheduler.advanceUntilIdle()

                assertThat(alarms.armed).containsExactly(id, NOW + 60_000)
            }
        }

    @Test
    fun `the literal action is the platform's own constant`() {
        assertThat(ScheduledRearmReceiver.ACTION_EXACT_ALARM_PERMISSION_CHANGED)
            .isEqualTo(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)
    }

    @Test
    fun `the three actions are boot, an update and a change of the exact-alarm grant`() {
        assertThat(ScheduledRearmReceiver.ACTIONS)
            .containsExactly(
                Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_MY_PACKAGE_REPLACED,
                AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            )
    }

    @Test
    fun `any other broadcast arms nothing`() =
        runTest {
            host()
            pending(fireAt = NOW + 60_000)

            ScheduledRearmReceiver().onReceive(app, Intent(Intent.ACTION_TIME_CHANGED))
            testScheduler.advanceUntilIdle()

            assertThat(alarms.armed).isEmpty()
        }

    @Test
    fun `a store that cannot be read at boot is reported and does not crash the receiver`() =
        runTest {
            host()
            pending(fireAt = NOW + 60_000)
            repo.failure = IllegalStateException("not opened")

            ScheduledRearmReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
            testScheduler.advanceUntilIdle()

            assertThat(alarms.armed).isEmpty()
            assertThat(failures).contains("readScheduled")
        }

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
