package app.smsorganizer.core.notifications

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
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
 * What the user actually ends up looking at.
 *
 * The assertions read the posted notification back out of the shade rather than
 * inspecting a builder, because every interesting property here -- the channel,
 * the style, the action's intent -- is something the platform records and this
 * module only asks for.
 */
@RunWith(RobolectricTestRunner::class)
class SystemNotifierTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val notifier = SystemNotifier(context, conversationIntent = ::openConversation)

    /**
     * Stands in for what `:app` passes in. This module cannot name
     * `MainActivity` (docs/03 §1), so the intent that opens a conversation
     * arrives from the composition root, and what these tests can check is that
     * the notifier asks for the right thread and hangs the answer on the
     * notification.
     */
    private fun openConversation(threadId: Long): Intent = Intent(OPEN_CONVERSATION).putExtra(EXTRA_THREAD, threadId)

    /**
     * Robolectric denies runtime permissions until a test grants them, which is
     * the right default and is what the `notifications are not permitted` test
     * below relies on. Every other test here is about what a permitted
     * notification looks like, so they start from granted.
     */
    @Before
    fun grantNotificationPermission() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun ids(): List<Int> = manager.activeNotifications.map { it.id }

    private fun posted(): Notification = manager.activeNotifications.single().notification

    private fun threadOf(notification: Notification): Long =
        shadowOf(notification.actions.single().actionIntent)
            .savedIntent
            .getLongExtra(NotificationActionReceiver.EXTRA_THREAD_ID, -1L)

    @Test
    fun `a received message becomes one notification, identified by its thread`() {
        notifier.notifyIncoming(
            message(threadId = 77L),
            displayName = "Asha",
            classification = verdict(Category.PERSONAL),
        )

        assertThat(ids()).containsExactly(77)
    }

    @Test
    fun `a second message in the same conversation replaces the notification rather than stacking`() {
        val verdict = verdict(Category.PERSONAL)
        notifier.notifyIncoming(message(id = 1L, threadId = 77L), "Asha", verdict)
        notifier.notifyIncoming(message(id = 2L, threadId = 77L), "Asha", verdict)

        // One notification per conversation (docs/02 §3.4): two messages from one
        // person is one thing to look at, not two.
        assertThat(ids()).containsExactly(77)
    }

    @Test
    fun `a personal message is built as a conversation, carrying the sender and the text`() {
        notifier.notifyIncoming(
            message(body = "Running late, start without me"),
            displayName = "Asha",
            classification = verdict(Category.PERSONAL),
        )

        // MessagingStyle is what gives a Personal message the sender's name and
        // lets the shade show a back-and-forth (docs/02 §3.4). Anything else
        // would render as one flat line of text.
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(posted())

        assertThat(style).isNotNull()
        val shown = requireNotNull(style).messages.single()
        assertThat(shown.text.toString()).isEqualTo("Running late, start without me")
        assertThat(shown.person?.name.toString()).isEqualTo("Asha")
    }

    @Test
    fun `a transactional message is titled with the sender and shows the body`() {
        notifier.notifyIncoming(
            message(address = "AX-HDFCBK-T", body = "Rs.500 debited from a/c XX1234"),
            displayName = "AX-HDFCBK-T",
            classification = verdict(Category.TRANSACTIONAL),
        )

        val extras = posted().extras

        // Not MessagingStyle: a bank is not a conversation, and the style's
        // avatar and "reply" affordances would be wrong on one.
        assertThat(NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(posted())).isNull()
        assertThat(extras.getString(NotificationCompat.EXTRA_TITLE)).isEqualTo("AX-HDFCBK-T")
        assertThat(extras.getString(NotificationCompat.EXTRA_TEXT)).isEqualTo("Rs.500 debited from a/c XX1234")
    }

    @Test
    fun `a promotional message is posted on the silent channel`() {
        notifier.notifyIncoming(message(), "VM-SHOPUP-P", verdict(Category.PROMOTIONAL))

        // TC-RX-06, as far as a JVM test can take it: the channel carries the
        // silence, so which channel was used is the assertion that matters.
        assertThat(posted().channelId).isEqualTo("promotional")
    }

    @Test
    fun `an OTP message is posted on the OTP channel`() {
        notifier.notifyIncoming(
            message(body = "483921 is your OTP"),
            "VM-HDFCBK-T",
            verdict(Category.TRANSACTIONAL).copy(otp = "483921"),
        )

        assertThat(posted().channelId).isEqualTo("otp")
    }

    @Test
    fun `the notification offers Mark read, aimed at this conversation`() {
        notifier.notifyIncoming(message(threadId = 77L), "Asha", verdict(Category.PERSONAL))

        val action = posted().actions.single()
        val intent = shadowOf(action.actionIntent).savedIntent

        assertThat(action.title.toString()).ignoringCase().contains("mark read")
        assertThat(intent.action).isEqualTo(NotificationActionReceiver.ACTION_MARK_READ)
        assertThat(threadOf(posted())).isEqualTo(77L)
        // Explicit, so nothing but this app can be handed the action (docs/02 §4.2).
        assertThat(intent.component?.packageName).isEqualTo(context.packageName)
    }

    @Test
    fun `two conversations get two separate Mark read intents`() {
        val verdict = verdict(Category.PERSONAL)
        notifier.notifyIncoming(message(threadId = 77L), "Asha", verdict)
        notifier.notifyIncoming(message(threadId = 78L), "Ravi", verdict)

        val threads = manager.activeNotifications.map { threadOf(it.notification) }

        // A PendingIntent reused across threads would mark the wrong
        // conversation read, which is the kind of bug a user never reports
        // because they cannot see what happened.
        assertThat(threads).containsExactly(77L, 78L)
    }

    @Test
    fun `cancelling a conversation takes its notification down`() {
        notifier.notifyIncoming(message(threadId = 77L), "Asha", verdict(Category.PERSONAL))

        notifier.cancel(threadId = 77L)

        assertThat(ids()).isEmpty()
    }

    @Test
    fun `cancelling a conversation that is not showing is not an error`() {
        notifier.cancel(threadId = 77L)

        assertThat(ids()).isEmpty()
    }

    @Test
    fun `nothing is posted when the user has not permitted notifications`() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

        notifier.notifyIncoming(message(), "Asha", verdict(Category.PERSONAL))

        // The platform would have dropped it anyway. The point of checking is
        // that there is a log line to find, rather than a message that arrives
        // and silently shows nothing (docs/08 §7).
        assertThat(ids()).isEmpty()
    }

    @Test
    fun `nothing is posted when notifications are switched off altogether`() {
        shadowOf(manager).setNotificationsEnabled(false)

        notifier.notifyIncoming(message(), "Asha", verdict(Category.PERSONAL))

        assertThat(ids()).isEmpty()
    }

    @Test
    fun `the channel exists by the time the first notification is posted`() {
        notifier.notifyIncoming(message(), "Asha", verdict(Category.PERSONAL))

        // A notification posted to a channel nobody created is dropped by the
        // platform, so the notifier cannot rely on someone else having done it.
        assertThat(manager.notificationChannels.map { it.id }).contains("personal")
    }

    @Test
    fun `tapping the notification opens the conversation it is about`() {
        notifier.notifyIncoming(message(threadId = 77L), "Asha", verdict(Category.PERSONAL))

        val tapped = shadowOf(posted().contentIntent).savedIntent

        assertThat(tapped.action).isEqualTo(OPEN_CONVERSATION)
        assertThat(tapped.getLongExtra(EXTRA_THREAD, NO_THREAD)).isEqualTo(77L)
    }

    @Test
    fun `two conversations do not share one tap target`() {
        val verdict = verdict(Category.PERSONAL)
        notifier.notifyIncoming(message(id = 1L, threadId = 77L), "Asha", verdict)
        notifier.notifyIncoming(message(id = 2L, threadId = 78L), "Ravi", verdict)

        // `PendingIntent` compares intents without their extras, so one request
        // code shared by every conversation would open whichever thread was
        // posted last, from either notification.
        val tapped =
            manager.activeNotifications.map { posted ->
                shadowOf(posted.notification.contentIntent)
                    .savedIntent
                    .getLongExtra(EXTRA_THREAD, NO_THREAD)
            }

        assertThat(tapped).containsExactly(77L, 78L)
    }

    @Test
    fun `the notification goes away when it is tapped`() {
        notifier.notifyIncoming(message(threadId = 77L), "Asha", verdict(Category.PERSONAL))

        // The tap opens the conversation, which marks it read; leaving the
        // notification up would be a second thing to dismiss by hand.
        assertThat(posted().flags and Notification.FLAG_AUTO_CANCEL).isNotEqualTo(0)
    }

    private fun message(
        id: Long = 1L,
        threadId: Long = 77L,
        address: String = "+919876500000",
        body: String = "On my way",
    ) = Message(
        id = id,
        threadId = threadId,
        address = address,
        body = body,
        timestamp = 1_764_000_000_000L,
        box = MessageBox.INBOX,
        isRead = false,
    )

    private fun verdict(category: Category) = Classification(category, Reason.DEFAULT, confidence = 1f)

    private companion object {
        /** Any action at all: `:app` picks the real one, and these prove it is carried. */
        const val OPEN_CONVERSATION = "test.OPEN_CONVERSATION"
        const val EXTRA_THREAD = "test.THREAD"
        const val NO_THREAD = -1L
    }
}
