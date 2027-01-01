package app.smsorganizer.core.notifications

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.Reason
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The send-failure notification (`02-architecture.md` §3.4, step 1.4c).
 *
 * Separate from `SystemNotifierTest` because what it has to get right is
 * different: an incoming notification is keyed on a conversation and these are
 * keyed on a *message*, and the two id spaces overlap -- `_id` and `thread_id`
 * are both SQLite rowids counted from 1, so message 42 and thread 42 both exist
 * on any phone. Read back out of the shade, for the same reason the other test
 * does it.
 */
@RunWith(RobolectricTestRunner::class)
class SystemNotifierSendFailedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val notifier = SystemNotifier(context, conversationIntent = ::openConversation)

    private fun openConversation(threadId: Long): Intent = Intent(OPEN_CONVERSATION).putExtra(EXTRA_THREAD, threadId)

    @Before
    fun grantNotificationPermission() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun posted(): Notification = manager.activeNotifications.single().notification

    @Test
    fun `a message that did not go out becomes one notification, identified by the message`() {
        notifier.notifySendFailed(failed(id = 42L), "Asha")

        val shown = manager.activeNotifications.single()
        assertThat(shown.id).isEqualTo(42)
        // Retrying the same message twice must replace rather than stack, which
        // is what keying it on the id buys.
        notifier.notifySendFailed(failed(id = 42L), "Asha")
        assertThat(manager.activeNotifications).hasLength(1)
    }

    @Test
    fun `a send failure and a conversation that share a number are two notifications, not one`() {
        // The bug this exists to stop: message `_id` 42 and `thread_id` 42 both
        // occur, so an id alone is not a key. A tag separates the two spaces.
        notifier.notifyIncoming(failed(id = 7L, threadId = 42L), "Asha", personal())
        notifier.notifySendFailed(failed(id = 42L, threadId = 9L), "Asha")

        assertThat(manager.activeNotifications).hasLength(2)
        assertThat(manager.activeNotifications.map { it.tag }).containsExactly(null, SEND_FAILED_TAG)
    }

    @Test
    fun `the failure is posted on the channel the user can silence separately`() {
        notifier.notifySendFailed(failed(), "Asha")

        // Not the conversation's channel: this is the app talking about itself,
        // and FR-S7's principle is that the user owns each kind's importance.
        assertThat(posted().channelId).isEqualTo(MessageChannel.SEND_FAILED.id)
    }

    @Test
    fun `the failure says who it was going to and what did not get there`() {
        notifier.notifySendFailed(failed(), "Asha")

        val shown = posted()
        assertThat(shown.extras.getString(Notification.EXTRA_TITLE)).contains("Asha")
        // The body, so the user knows which message of theirs is sitting unsent
        // without opening the app -- the same thing an incoming notification
        // shows, and under the user's control through the channel.
        assertThat(shown.extras.getString(Notification.EXTRA_TEXT)).isEqualTo("On my way")
    }

    /** TC-TX-11: a button that would do nothing is not drawn. */
    @Test
    fun `a failure with no retry yet has no Retry action`() {
        notifier.notifySendFailed(failed(), "Asha", retryNow = false)

        assertThat(posted().actions.orEmpty()).isEmpty()
    }

    @Test
    fun `the failure offers Retry, aimed at the message that failed`() {
        notifier.notifySendFailed(failed(id = 42L), "Asha")

        val action = posted().actions.single()
        val intent = shadowOf(action.actionIntent).savedIntent
        assertThat(intent.action).isEqualTo(NotificationActionReceiver.ACTION_RETRY_SEND)
        assertThat(intent.getLongExtra(NotificationActionReceiver.EXTRA_MESSAGE_ID, -1L)).isEqualTo(42L)
        // Explicit, so the broadcast cannot be picked up by anything else.
        assertThat(intent.component?.className).isEqualTo(NotificationActionReceiver::class.java.name)
    }

    @Test
    fun `two failed messages get two separate Retry intents`() {
        notifier.notifySendFailed(failed(id = 42L, threadId = 500L), "Asha")
        notifier.notifySendFailed(failed(id = 43L, threadId = 501L), "Ravi")

        // `PendingIntent` compares intents without their extras, so without a
        // per-message request code both notifications would hold the first
        // message's intent and Retry would resend the wrong message.
        val targets =
            manager.activeNotifications.map { shown ->
                val retry = shown.notification.actions.single()
                shadowOf(retry.actionIntent)
                    .savedIntent
                    .getLongExtra(NotificationActionReceiver.EXTRA_MESSAGE_ID, -1L)
            }
        assertThat(targets).containsExactly(42L, 43L)
    }

    @Test
    fun `tapping the failure opens the conversation it is in`() {
        notifier.notifySendFailed(failed(threadId = 77L), "Asha")

        val tap = shadowOf(posted().contentIntent).savedIntent
        assertThat(tap.action).isEqualTo(OPEN_CONVERSATION)
        assertThat(tap.getLongExtra(EXTRA_THREAD, -1L)).isEqualTo(77L)
    }

    @Test
    fun `cancelling a send failure leaves the conversation's notification alone`() {
        notifier.notifyIncoming(failed(id = 7L, threadId = 42L), "Asha", personal())
        notifier.notifySendFailed(failed(id = 42L), "Asha")

        notifier.cancelSendFailed(42L)

        // Tag and id both, or cancelling a retried message would take down the
        // notification for whichever conversation shares its number.
        assertThat(manager.activeNotifications.map { it.tag }).containsExactly(null)
    }

    @Test
    fun `cancelling a send failure that is not showing is not an error`() {
        notifier.cancelSendFailed(42L)

        assertThat(manager.activeNotifications).isEmpty()
    }

    /**
     * *Mark everything read* (step 1.7d) takes the shade down, and the thing
     * it must not take down is a send failure: an unsent message of the
     * user's is not an unread message of someone else's, and the notification
     * is the only thing telling them it never went.
     *
     * Here rather than in `SystemNotifierTest` because the bug is in the
     * seam between the two notification kinds, which is what this file is
     * for. `cancelAll()` would pass every assertion about the conversations
     * and fail this one.
     */
    @Test
    fun `mark everything read takes the conversations down and leaves a send failure standing`() {
        notifier.notifyIncoming(failed(id = 7L, threadId = 42L), "Asha", personal())
        notifier.notifyIncoming(failed(id = 8L, threadId = 43L), "Ravi", personal())
        notifier.notifySendFailed(failed(id = 99L), "Asha")

        notifier.cancelAllIncoming()

        assertThat(manager.activeNotifications.map { it.tag }).containsExactly(SEND_FAILED_TAG)
        assertThat(manager.activeNotifications.single().id).isEqualTo(99)
    }

    @Test
    fun `mark everything read with an empty shade is not an error`() {
        notifier.cancelAllIncoming()

        assertThat(manager.activeNotifications).isEmpty()
    }

    @Test
    fun `nothing is posted when the user has not permitted notifications`() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

        notifier.notifySendFailed(failed(), "Asha")

        // The same check the receive path makes: a post the user has not
        // permitted is dropped by the platform silently, which from the outside
        // looks like a broken send path (docs/08 §7).
        assertThat(manager.activeNotifications).isEmpty()
    }

    private fun failed(
        id: Long = 42L,
        threadId: Long = 500L,
    ) = Message(
        id = id,
        threadId = threadId,
        address = "+919876500000",
        body = "On my way",
        timestamp = 1_700_000_000_000L,
        box = MessageBox.FAILED,
        isRead = true,
    )

    private fun personal() =
        Classification(
            category = Category.PERSONAL,
            confidence = 1f,
            reason = Reason.CONTACT,
            otp = null,
        )

    private companion object {
        const val OPEN_CONVERSATION = "test.OPEN_CONVERSATION"
        const val EXTRA_THREAD = "test.THREAD"

        /** What [SystemNotifier] must tag a send failure with; see the test above. */
        const val SEND_FAILED_TAG = "send_failed"
    }
}
