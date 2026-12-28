package app.smsorganizer.core.notifications

import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.core.app.RemoteInput
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.domain.DiscardScheduled
import app.smsorganizer.core.domain.FireScheduledMessage
import app.smsorganizer.core.domain.MarkConversationRead
import app.smsorganizer.core.domain.RefuseComposeWhileLocked
import app.smsorganizer.core.domain.ReplyToConversation
import app.smsorganizer.core.domain.RetrySend
import app.smsorganizer.core.domain.ScheduledProblems
import app.smsorganizer.core.domain.SendMessage
import app.smsorganizer.core.domain.SendScheduledNow
import app.smsorganizer.core.model.AppLockSettings
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.ScheduledState
import app.smsorganizer.core.model.SendOutcome
import app.smsorganizer.core.testing.FakeAlarmScheduler
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import app.smsorganizer.core.testing.FakeScheduledMessageRepository
import app.smsorganizer.core.testing.FakeScheduledNotifier
import app.smsorganizer.core.testing.FakeSettingsRepository
import app.smsorganizer.core.testing.FakeSmsGateway
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * The receiver behind the actions on a notification.
 *
 * Android instantiates a manifest receiver itself, with no arguments, so it
 * cannot be handed its dependencies: it asks the `Application` for them. And it
 * cannot name `AppContainer` either, because `core:notifications` may depend on
 * `model` and `domain` and nothing else (docs/03 §1). So the `Application`
 * implements [NotificationActionHost], and the test supplies one that does the
 * same -- the seam under test is the real one, not a constructor the app never
 * uses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = NotificationActionReceiverTest.HostApplication::class)
class NotificationActionReceiverTest {
    class HostApplication :
        Application(),
        NotificationActionHost {
        override lateinit var markConversationRead: MarkConversationRead
        override lateinit var replyToConversation: ReplyToConversation
        override lateinit var refuseComposeWhileLocked: RefuseComposeWhileLocked
        override lateinit var retrySend: RetrySend
        override lateinit var sendScheduledNow: SendScheduledNow
        override lateinit var discardScheduled: DiscardScheduled
        override lateinit var applicationScope: CoroutineScope
        val copied = mutableListOf<String>()

        override suspend fun copyOtp(code: String) {
            copied += code
        }
    }

    private val app = ApplicationProvider.getApplicationContext<HostApplication>()
    private val messages = FakeMessageRepository()
    private val notifier = FakeNotifier()
    private val gateway = FakeSmsGateway()
    private val receiver = NotificationActionReceiver()
    private val scheduled = FakeScheduledMessageRepository()
    private val alarms = FakeAlarmScheduler()
    private val scheduledNotifier = FakeScheduledNotifier()
    private val settings = FakeSettingsRepository()
    private var deviceLocked = false

    private fun CoroutineScope.hostWith() {
        val markRead = MarkConversationRead(messages, notifier)
        app.markConversationRead = markRead
        app.refuseComposeWhileLocked = RefuseComposeWhileLocked({ deviceLocked }, settings, notifier)
        app.replyToConversation =
            ReplyToConversation(
                sendMessage = SendMessage(messages, gateway, now = { SENT_AT }),
                markConversationRead = markRead,
            )
        app.retrySend = RetrySend(messages, gateway, notifier)
        val problems = ScheduledProblems(scheduledNotifier, notifier, FakeContactRepository()) { _, _ -> }
        val fire =
            FireScheduledMessage(
                scheduled,
                SendMessage(messages, gateway) { SENT_AT },
                alarms,
                problems,
                { SENT_AT },
            ) { _, _ -> }
        app.sendScheduledNow = SendScheduledNow(scheduled, fire, problems) { SENT_AT }
        app.discardScheduled = DiscardScheduled(scheduled, alarms, problems) { _, _ -> }
        app.applicationScope = this
    }

    private fun markReadIntent(threadId: Long) =
        Intent(NotificationActionReceiver.ACTION_MARK_READ)
            .putExtra(NotificationActionReceiver.EXTRA_THREAD_ID, threadId)

    @Test
    fun `Mark read marks the thread read and takes the notification down`() =
        runTest {
            hostWith()

            receiver.onReceive(app, markReadIntent(threadId = 77L))
            testScheduler.advanceUntilIdle()

            assertThat(messages.markedRead).containsExactly(77L)
            assertThat(notifier.cancelled).containsExactly(77L)
        }

    // ---- scheduled messages that did not go (FR-M21, step 2.6c) ----

    private fun scheduledRow(state: ScheduledState): Long {
        val id =
            kotlinx.coroutines.runBlocking {
                scheduled.add(
                    "+919876500000",
                    "text",
                    3,
                    SENT_AT - 3_600_000L,
                    SENT_AT - 4_000_000L,
                )
            }
        scheduled.rows[id] = scheduled.rows.getValue(id).copy(state = state)
        return id
    }

    private fun retryScheduled(id: Long?) =
        Intent(NotificationActionReceiver.ACTION_SCHEDULED_RETRY).apply {
            id?.let { putExtra(NotificationActionReceiver.EXTRA_SCHEDULED_ID, it) }
        }

    private fun discardScheduled(
        id: Long,
        state: String?,
    ) = Intent(NotificationActionReceiver.ACTION_SCHEDULED_DISCARD)
        .putExtra(NotificationActionReceiver.EXTRA_SCHEDULED_ID, id)
        .apply { state?.let { putExtra(NotificationActionReceiver.EXTRA_SCHEDULED_STATE, it) } }

    @Test
    fun `Retry on a scheduled message that never reached the provider sends it once`() =
        runTest {
            hostWith()
            val id = scheduledRow(ScheduledState.FAILED)

            receiver.onReceive(app, retryScheduled(id))
            testScheduler.advanceUntilIdle()

            assertThat(messages.sent.map { it.body }).containsExactly("text")
            assertThat(scheduled.rows.getValue(id).state).isEqualTo(ScheduledState.SENT)
            assertThat(scheduledNotifier.cleared).containsExactly(id)
        }

    @Test
    fun `Retry never sends a message that was only missed, because Send now is not on a notification`() =
        runTest {
            hostWith()
            val id = scheduledRow(ScheduledState.MISSED)

            receiver.onReceive(app, retryScheduled(id))
            testScheduler.advanceUntilIdle()

            assertThat(messages.sent).isEmpty()
            assertThat(scheduled.rows.getValue(id).state).isEqualTo(ScheduledState.MISSED)
        }

    @Test
    fun `Retry on a message that is gone or moved on does nothing`() =
        runTest {
            hostWith()
            val sent = scheduledRow(ScheduledState.SENT)

            receiver.onReceive(app, retryScheduled(sent))
            receiver.onReceive(app, retryScheduled(null))
            testScheduler.advanceUntilIdle()

            assertThat(messages.sent).isEmpty()
        }

    @Test
    fun `Discard deletes the row it was shown for, and only from the state it was shown in`() =
        runTest {
            hostWith()
            val missed = scheduledRow(ScheduledState.MISSED)
            val interrupted = scheduledRow(ScheduledState.INTERRUPTED)

            receiver.onReceive(app, discardScheduled(missed, "INTERRUPTED"))
            testScheduler.advanceUntilIdle()
            assertThat(scheduled.rows).containsKey(missed)

            receiver.onReceive(app, discardScheduled(missed, "MISSED"))
            receiver.onReceive(app, discardScheduled(interrupted, "INTERRUPTED"))
            testScheduler.advanceUntilIdle()

            assertThat(scheduled.rows).isEmpty()
        }

    @Test
    fun `Discard with no state, or one nobody knows, deletes nothing`() =
        runTest {
            hostWith()
            val id = scheduledRow(ScheduledState.MISSED)

            receiver.onReceive(app, discardScheduled(id, null))
            receiver.onReceive(app, discardScheduled(id, "NO_SUCH_STATE"))
            testScheduler.advanceUntilIdle()

            assertThat(scheduled.rows).containsKey(id)
        }

    // ---- Copy OTP (FR-S4, TC-RX-07) ----

    private fun copyIntent(
        threadId: Long?,
        code: String?,
    ) = Intent(NotificationActionReceiver.ACTION_COPY_OTP).apply {
        threadId?.let { putExtra(NotificationActionReceiver.EXTRA_THREAD_ID, it) }
        code?.let { putExtra(NotificationActionReceiver.EXTRA_OTP, it) }
    }

    @Test
    fun `Copy OTP hands the code to the host, and only the code`() =
        runTest {
            hostWith()

            receiver.onReceive(app, copyIntent(threadId = 77L, code = "483921"))
            testScheduler.advanceUntilIdle()

            assertThat(app.copied).containsExactly("483921")
            // Copying a code is not reading the conversation: nothing is marked and no
            // notification is taken down.
            assertThat(messages.markedRead).isEmpty()
            assertThat(notifier.cancelled).isEmpty()
        }

    @Test
    fun `Copy OTP with no code, or a blank one, copies nothing`() =
        runTest {
            hostWith()

            receiver.onReceive(app, copyIntent(threadId = 77L, code = null))
            receiver.onReceive(app, copyIntent(threadId = 77L, code = "   "))
            testScheduler.advanceUntilIdle()

            assertThat(app.copied).isEmpty()
        }

    @Test
    fun `Copy OTP with no thread id copies nothing`() =
        runTest {
            hostWith()

            receiver.onReceive(app, copyIntent(threadId = null, code = "483921"))
            testScheduler.advanceUntilIdle()

            assertThat(app.copied).isEmpty()
        }

    @Test
    fun `an intent for some other action is ignored`() =
        runTest {
            hostWith()

            // Carries a perfectly good thread id, so the action is the only
            // thing that can stop it. Without one, the missing-extra guard
            // further down would reject this intent too and the test would pass
            // whether the action was checked or not.
            receiver.onReceive(
                app,
                Intent("app.smsorganizer.SOMETHING_ELSE")
                    .putExtra(NotificationActionReceiver.EXTRA_THREAD_ID, 77L),
            )
            testScheduler.advanceUntilIdle()

            assertThat(messages.markedRead).isEmpty()
            assertThat(notifier.cancelled).isEmpty()
        }

    @Test
    fun `an intent with no thread id does nothing rather than acting on thread zero`() =
        runTest {
            hostWith()

            receiver.onReceive(app, Intent(NotificationActionReceiver.ACTION_MARK_READ))
            testScheduler.advanceUntilIdle()

            // A missing extra reads as 0 from `getLongExtra`, and thread 0 is a
            // real thread on some devices. Marking it read because an extra went
            // missing would be a silent wrong write.
            assertThat(messages.markedRead).isEmpty()
            assertThat(notifier.cancelled).isEmpty()
        }

    @Test
    fun `Retry puts the message back in the outbox and sends it again`() =
        runTest {
            hostWith()
            messages.rows[42L] = failed()

            receiver.onReceive(app, retryIntent(messageId = 42L))
            testScheduler.advanceUntilIdle()

            assertThat(messages.outcomes).containsExactly(42L to SendOutcome.Sending)
            assertThat(gateway.sent).containsExactly(failed())
            assertThat(notifier.cancelledSendFailures).containsExactly(42L)
        }

    @Test
    fun `an intent with no message id does nothing rather than retrying message zero`() =
        runTest {
            hostWith()
            messages.rows[0L] = failed()

            receiver.onReceive(app, Intent(NotificationActionReceiver.ACTION_RETRY_SEND))
            testScheduler.advanceUntilIdle()

            // A missing extra reads as 0, and `_id` 0 is a row the provider can
            // mint. Resending a message the user never pointed at would put a
            // second copy of it on somebody's phone.
            assertThat(gateway.sent).isEmpty()
            assertThat(messages.outcomes).isEmpty()
        }

    @Test
    fun `a retry the radio refuses does not take the app down with it`() =
        runTest {
            hostWith()
            messages.rows[42L] = failed()
            gateway.failure = IllegalStateException("no SIM")

            receiver.onReceive(app, retryIntent(messageId = 42L))
            testScheduler.advanceUntilIdle()

            // `RetrySend` rethrows so its caller can log, and that caller is a
            // coroutine on an application-scoped scope -- an exception escaping
            // it reaches the scope's handler and ends the process. Tapping Retry
            // must not be able to crash the app.
            assertThat(messages.outcomes.last())
                .isEqualTo(42L to SendOutcome.Failed(SendOutcome.Failed.GENERIC_FAILURE))
        }

    @Test
    fun `a provider write that fails still takes the notification down`() =
        runTest {
            hostWith()
            messages.markReadFailure = IllegalStateException("provider refused")

            receiver.onReceive(app, markReadIntent(threadId = 77L))
            testScheduler.advanceUntilIdle()

            assertThat(notifier.cancelled).containsExactly(77L)
        }

    @Test
    fun `a reply typed in the shade goes out to the sender, on the SIM it arrived on`() =
        runTest {
            hostWith()

            receiver.onReceive(app, replyIntent(threadId = 500L, text = "On my way"))
            testScheduler.advanceUntilIdle()

            assertThat(messages.sent.single().address).isEqualTo("+919876500000")
            assertThat(messages.sent.single().body).isEqualTo("On my way")
            assertThat(messages.sent.single().subscriptionId).isEqualTo(2)
            assertThat(messages.markedRead).containsExactly(500L)
            assertThat(notifier.cancelled).containsExactly(500L)
        }

    @Test
    fun `a reply with no thread id does nothing rather than replying into thread zero`() =
        runTest {
            hostWith()

            receiver.onReceive(
                app,
                replyIntent(threadId = 500L, text = "On my way")
                    .also { intent -> intent.removeExtra(NotificationActionReceiver.EXTRA_THREAD_ID) },
            )
            testScheduler.advanceUntilIdle()

            // The reply itself would still reach the right phone -- the address
            // is its own extra -- but thread 0 would be marked read and its
            // notification taken down, for a conversation the user never touched.
            assertThat(messages.sent).isEmpty()
            assertThat(messages.markedRead).isEmpty()
        }

    @Test
    fun `a reply with no address does nothing`() =
        runTest {
            hostWith()

            receiver.onReceive(
                app,
                replyIntent(threadId = 500L, text = "On my way")
                    .also { intent -> intent.removeExtra(NotificationActionReceiver.EXTRA_ADDRESS) },
            )
            testScheduler.advanceUntilIdle()

            assertThat(messages.sent).isEmpty()
            assertThat(notifier.cancelled).isEmpty()
        }

    @Test
    fun `the Reply action carrying no typed text at all sends nothing`() =
        runTest {
            hostWith()

            // No `RemoteInput` results on the intent, which is what arrives if
            // the action is dispatched by anything other than the reply field --
            // a stale `PendingIntent`, or a companion surface that fired it
            // without collecting input.
            receiver.onReceive(
                app,
                Intent(NotificationActionReceiver.ACTION_REPLY)
                    .putExtra(NotificationActionReceiver.EXTRA_THREAD_ID, 500L)
                    .putExtra(NotificationActionReceiver.EXTRA_ADDRESS, "+919876500000"),
            )
            testScheduler.advanceUntilIdle()

            assertThat(messages.sent).isEmpty()
            assertThat(messages.markedRead).isEmpty()
            assertThat(notifier.cancelled).isEmpty()
        }

    @Test
    fun `a reply the radio refuses does not take the app down with it`() =
        runTest {
            hostWith()
            gateway.failure = IllegalStateException("no SIM")

            receiver.onReceive(app, replyIntent(threadId = 500L, text = "On my way"))
            testScheduler.advanceUntilIdle()

            // `SendMessage` rethrows, and this runs on an application-scoped
            // scope where an escaping exception ends the process. The row is left
            // failed, with Retry on it in the thread.
            assertThat(messages.outcomes.last())
                .isEqualTo(1L to SendOutcome.Failed(SendOutcome.Failed.GENERIC_FAILURE))
            assertThat(notifier.cancelled).containsExactly(500L)
        }

    @Test
    fun `a reply that goes nowhere leaves a line in the log, with nothing private in it`() =
        runTest {
            hostWith()

            receiver.onReceive(
                app,
                Intent(NotificationActionReceiver.ACTION_REPLY)
                    .putExtra(NotificationActionReceiver.EXTRA_THREAD_ID, 500L)
                    .putExtra(NotificationActionReceiver.EXTRA_ADDRESS, "+919876500000"),
            )
            testScheduler.advanceUntilIdle()

            // An action that does nothing and says nothing is the bug docs/08 §7
            // is about: there has to be something to find afterwards.
            val logged = ShadowLog.getLogsForTag("SmsOrg/Notify").single().msg

            assertThat(logged).contains("500")
            // CLAUDE.md: never log a body or a full number. The address is on the
            // intent here, so it is the one that could leak.
            assertThat(logged).doesNotContain("919876500000")
        }

    private suspend fun lockAppAndPhone() {
        settings.setAppLock(AppLockSettings(enabled = true))
        deviceLocked = true
    }

    @Test
    fun `TC-LOCK-07 - with the lock on a Reply from a locked phone sends and stores nothing, and says so`() =
        runTest {
            hostWith()
            lockAppAndPhone()

            receiver.onReceive(app, replyIntent(500L, "On my way"))
            advanceUntilIdle()

            assertThat(gateway.sent).isEmpty()
            // Nothing stored: a failed row would hand the words to Retry, which is allowed while locked.
            assertThat(messages.sent).isEmpty()
            assertThat(notifier.unlockToSend).containsExactly("+919876500000" to "On my way")
            // The reply field stops spinning; the message stays unread.
            assertThat(notifier.cancelled).containsExactly(500L)
            assertThat(messages.markedRead).isEmpty()
        }

    @Test
    fun `TC-LOCK-09 - with the lock on Retry still works from a locked phone`() =
        runTest {
            hostWith()
            lockAppAndPhone()
            messages.rows[42L] = failed()

            receiver.onReceive(app, retryIntent(42L))
            advanceUntilIdle()

            assertThat(gateway.sent.map { it.body }).containsExactly("On my way")
            assertThat(notifier.unlockToSend).isEmpty()
        }

    private fun replyIntent(
        threadId: Long,
        text: String,
    ): Intent {
        val intent =
            Intent(NotificationActionReceiver.ACTION_REPLY)
                .putExtra(NotificationActionReceiver.EXTRA_THREAD_ID, threadId)
                .putExtra(NotificationActionReceiver.EXTRA_ADDRESS, "+919876500000")
                .putExtra(NotificationActionReceiver.EXTRA_SUBSCRIPTION_ID, 2)

        // How the platform itself hands a typed reply to a `PendingIntent`, so
        // the test exercises the same read the shade produces rather than an
        // extra of its own invention.
        RemoteInput.addResultsToIntent(
            arrayOf(RemoteInput.Builder(NotificationActionReceiver.KEY_REPLY_TEXT).build()),
            intent,
            Bundle().apply { putCharSequence(NotificationActionReceiver.KEY_REPLY_TEXT, text) },
        )
        return intent
    }

    private fun retryIntent(messageId: Long) =
        Intent(NotificationActionReceiver.ACTION_RETRY_SEND)
            .putExtra(NotificationActionReceiver.EXTRA_MESSAGE_ID, messageId)

    private fun failed() =
        Message(
            id = 42L,
            threadId = 500L,
            address = "+919876500000",
            body = "On my way",
            timestamp = 1_700_000_000_000L,
            box = MessageBox.FAILED,
            isRead = true,
        )

    private companion object {
        const val SENT_AT = 1_764_000_000_000L
    }
}
