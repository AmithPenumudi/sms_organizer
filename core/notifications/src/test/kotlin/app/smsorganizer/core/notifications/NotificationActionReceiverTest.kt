package app.smsorganizer.core.notifications

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.domain.MarkConversationRead
import app.smsorganizer.core.domain.RetrySend
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.SendOutcome
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import app.smsorganizer.core.testing.FakeSmsGateway
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The receiver behind the Mark read action.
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
        override lateinit var retrySend: RetrySend
        override lateinit var applicationScope: CoroutineScope
    }

    private val app = ApplicationProvider.getApplicationContext<HostApplication>()
    private val messages = FakeMessageRepository()
    private val notifier = FakeNotifier()
    private val gateway = FakeSmsGateway()
    private val receiver = NotificationActionReceiver()

    private fun CoroutineScope.hostWith() {
        app.markConversationRead = MarkConversationRead(messages, notifier)
        app.retrySend = RetrySend(messages, gateway, notifier)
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
}
