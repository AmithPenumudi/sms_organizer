package app.smsorganizer.core.notifications

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.domain.ScheduledProblem
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * What the user is told when a scheduled message does not go (FR-M21, step 2.6c), read back out of the shade: the words
 * for each case, which actions each carries and **which it must not** (no Send now on a notification, which has no
 * body to
 * re-read), and that it can name neither the text nor the number because it is never given them.
 */
@RunWith(RobolectricTestRunner::class)
class SystemScheduledNotifierTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val notifier = SystemScheduledNotifier(context) { Intent(OPEN_SCHEDULED) }

    @Before
    fun grantNotificationPermission() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun tell(
        problem: ScheduledProblem,
        id: Long = 5,
        name: String? = null,
        fireAt: Long? = DUE,
    ) = notifier.notifyNotSent(id, problem, name, fireAt)

    private fun posted(): Notification = manager.activeNotifications.single().notification

    private fun title(n: Notification) = n.extras.getString(Notification.EXTRA_TITLE).orEmpty()

    private fun text(n: Notification) = n.extras.getString(Notification.EXTRA_TEXT).orEmpty()

    private fun labels(n: Notification) = (n.actions ?: emptyArray()).map { it.title.toString() }

    @Test
    fun `it goes on the channel the user already controls for sends that did not go`() {
        tell(ScheduledProblem.MISSED)

        assertThat(posted().channelId).isEqualTo(MessageChannel.SEND_FAILED.id)
        assertThat(manager.activeNotifications.single().tag).isEqualTo(SystemScheduledNotifier.SCHEDULED_TAG)
    }

    @Test
    fun `missed says not sent and why, and that it was too late to send on its own`() {
        tell(ScheduledProblem.MISSED)

        assertThat(title(posted())).isEqualTo("Scheduled message not sent")
        assertThat(text(posted())).contains("not sent: the phone was off or the app could not run")
        assertThat(text(posted())).contains("more than an hour late")
    }

    @Test
    fun `failed says the phone refused it, and nothing about trying again`() {
        tell(ScheduledProblem.FAILED)

        assertThat(title(posted())).isEqualTo("Scheduled message not sent")
        assertThat(text(posted())).contains("not sent: the phone refused it.")
        assertThat(text(posted())).doesNotContain("try again")
    }

    @Test
    fun `interrupted is honest that it does not know`() {
        tell(ScheduledProblem.INTERRUPTED)

        assertThat(title(posted())).isEqualTo("Scheduled message may not have been sent")
        assertThat(text(posted())).contains("may not have been sent: the app stopped while sending it")
        assertThat(text(posted())).contains("Check the conversation before sending it again.")
    }

    @Test
    fun `vanished says it was lost and that it was not sent, with no name and no time`() {
        tell(ScheduledProblem.VANISHED, name = "Asha", fireAt = null)

        assertThat(title(posted())).isEqualTo("A scheduled message was lost")
        assertThat(
            text(posted()),
        ).isEqualTo("A message you scheduled was due, but the app has no record of it. It was not sent.")
        assertThat(text(posted())).doesNotContain("Asha")
    }

    @Test
    fun `a vanished message is the lost one even if it is handed a time and a name`() {
        tell(ScheduledProblem.VANISHED, name = "Asha", fireAt = DUE)

        assertThat(text(posted())).doesNotContain("Asha")
        assertThat(text(posted())).contains("no record of it")
    }

    @Test
    fun `a saved name is in the words and an unsaved one leaves them as they are`() {
        tell(ScheduledProblem.FAILED, id = 1, name = "Asha")
        tell(ScheduledProblem.FAILED, id = 2, name = null)

        val byId = manager.activeNotifications.associate { it.id to text(it.notification) }
        assertThat(byId.getValue(1)).contains("to Asha, not sent")
        assertThat(byId.getValue(2)).doesNotContain(" to ")
    }

    @Test
    fun `the time it was due is in the words`() {
        tell(ScheduledProblem.FAILED)

        assertThat(text(posted())).containsMatch("Scheduled for .*(9|09)")
    }

    // ---- the actions ----

    @Test
    fun `failed offers Retry, aimed at that scheduled message, and nothing else`() {
        tell(ScheduledProblem.FAILED, id = 42)

        val action = posted().actions.single()
        assertThat(action.title.toString()).isEqualTo("Retry")
        val intent = shadowOf(action.actionIntent).savedIntent
        assertThat(intent.action).isEqualTo(NotificationActionReceiver.ACTION_SCHEDULED_RETRY)
        assertThat(intent.getLongExtra(NotificationActionReceiver.EXTRA_SCHEDULED_ID, -1)).isEqualTo(42L)
        assertThat(intent.component?.className).isEqualTo(NotificationActionReceiver::class.java.name)
    }

    @Test
    fun `missed offers Open and Discard, and never Send now, which would send text nobody re-read`() {
        tell(ScheduledProblem.MISSED, id = 7)

        assertThat(labels(posted())).containsExactly("Open", "Discard").inOrder()
        val discard = shadowOf(posted().actions[1].actionIntent).savedIntent
        assertThat(discard.action).isEqualTo(NotificationActionReceiver.ACTION_SCHEDULED_DISCARD)
        assertThat(discard.getLongExtra(NotificationActionReceiver.EXTRA_SCHEDULED_ID, -1)).isEqualTo(7L)
        assertThat(discard.getStringExtra(NotificationActionReceiver.EXTRA_SCHEDULED_STATE)).isEqualTo("MISSED")
    }

    @Test
    fun `interrupted offers Open and Discard, and never Send again`() {
        tell(ScheduledProblem.INTERRUPTED, id = 7)

        assertThat(labels(posted())).containsExactly("Open", "Discard").inOrder()
        val discard = shadowOf(posted().actions[1].actionIntent).savedIntent
        assertThat(discard.getStringExtra(NotificationActionReceiver.EXTRA_SCHEDULED_STATE)).isEqualTo("INTERRUPTED")
    }

    @Test
    fun `vanished offers nothing to do, because there is no row to act on`() {
        tell(ScheduledProblem.VANISHED, fireAt = null)

        assertThat(posted().actions).isNull()
    }

    @Test
    fun `no notification for any problem has an action that sends`() {
        for ((i, problem) in ScheduledProblem.entries.withIndex()) tell(problem, id = i + 1L)

        val all = manager.activeNotifications.flatMap { labels(it.notification) }
        assertThat(all.filter { it.contains("Send", ignoreCase = true) }).isEmpty()
    }

    @Test
    fun `tapping the notification opens the Scheduled screen`() {
        tell(ScheduledProblem.MISSED)

        val intent = shadowOf(posted().contentIntent).savedIntent
        assertThat(intent.action).isEqualTo(OPEN_SCHEDULED)
    }

    @Test
    fun `open and discard on one notification are two different pending intents`() {
        tell(ScheduledProblem.MISSED, id = 7)

        val open = shadowOf(posted().actions[0].actionIntent)
        val discard = shadowOf(posted().actions[1].actionIntent)
        assertThat(open.requestCode).isNotEqualTo(discard.requestCode)
    }

    // ---- keys ----

    @Test
    fun `two scheduled messages are two notifications and retrying one is aimed at that one`() {
        tell(ScheduledProblem.FAILED, id = 1)
        tell(ScheduledProblem.FAILED, id = 2)

        assertThat(manager.activeNotifications).hasLength(2)
        val ids =
            manager.activeNotifications.map {
                shadowOf(
                    it.notification.actions
                        .single()
                        .actionIntent,
                ).savedIntent
                    .getLongExtra(NotificationActionReceiver.EXTRA_SCHEDULED_ID, -1)
            }
        assertThat(ids).containsExactly(1L, 2L)
    }

    @Test
    fun `telling it twice replaces rather than stacks`() {
        tell(ScheduledProblem.FAILED, id = 1)
        tell(ScheduledProblem.FAILED, id = 1)

        assertThat(manager.activeNotifications).hasLength(1)
    }

    @Test
    fun `taking one down leaves a send failure for a message that has the same number`() {
        SystemNotifier(
            context,
            { _, _ -> Intent() },
        ) { Intent(OPEN_SCHEDULED) }.notifySendFailed(message(id = 5), "Asha")
        tell(ScheduledProblem.FAILED, id = 5)
        assertThat(manager.activeNotifications).hasLength(2)

        notifier.cancelNotSent(5)

        assertThat(manager.activeNotifications.map { it.tag }).containsExactly("send_failed")
    }

    @Test
    fun `nothing is posted without permission, and it does not throw`() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

        tell(ScheduledProblem.MISSED)

        assertThat(manager.activeNotifications).isEmpty()
    }

    private fun message(id: Long) =
        Message(
            id = id,
            threadId = 9,
            address = "+919876500000",
            body = "On my way",
            timestamp = DUE,
            box = MessageBox.FAILED,
            isRead = true,
        )

    private companion object {
        const val OPEN_SCHEDULED = "test.OPEN_SCHEDULED"

        /** 14 December 2026, 09:00 UTC. */
        const val DUE = 1_797_238_800_000L
    }
}
