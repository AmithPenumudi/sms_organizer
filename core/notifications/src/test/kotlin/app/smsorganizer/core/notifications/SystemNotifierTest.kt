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
    private val notifier =
        SystemNotifier(
            context,
            composeIntent = { recipient, body -> Intent("compose").putExtra("to", recipient).putExtra("body", body) },
            conversationIntent = ::openConversation,
        )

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

    /**
     * Actions are found by the action string their intent carries, not by
     * position: a personal notification offers Reply and Mark read, and an index
     * would quietly start asserting about the other one the day the order
     * changes.
     */
    private fun action(
        notification: Notification,
        action: String,
    ): Notification.Action? =
        notification.actions.orEmpty().singleOrNull { candidate ->
            shadowOf(candidate.actionIntent).savedIntent.action == action
        }

    private fun intentOf(
        notification: Notification,
        action: String,
    ): Intent = shadowOf(action(notification, action)!!.actionIntent).savedIntent

    /**
     * The same action read back as `NotificationCompat` sees it. The platform
     * keeps `semanticAction` and `showsUserInterface` in the action's extras
     * under keys that are androidx's own, so reading them back through
     * androidx is reading them the way the surfaces that act on them do.
     */
    private fun compatAction(
        notification: Notification,
        action: String,
    ): NotificationCompat.Action =
        (0 until notification.actions.size)
            .map { index -> NotificationCompat.getAction(notification, index) }
            .single { candidate -> shadowOf(candidate!!.actionIntent).savedIntent.action == action }!!

    private fun threadOf(notification: Notification): Long =
        intentOf(notification, NotificationActionReceiver.ACTION_MARK_READ)
            .getLongExtra(NotificationActionReceiver.EXTRA_THREAD_ID, -1L)

    @Test
    fun `TC-LOCK-07 - the unlock notice shows nothing of the message, and its tap carries it to the composer`() {
        notifier.notifyUnlockToSend("+919876500000", "meet me at six")
        notifier.notifyUnlockToSend("+919876500001", "second")

        val posted = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications
        // Two refusals are two notifications: the first one's words are not replaced by the second's.
        assertThat(posted).hasSize(2)
        val first = posted.first()
        val shown = first.extras.keySet().joinToString { key -> "${first.extras.get(key)}" }
        assertThat(shown).doesNotContain("meet me")
        assertThat(shown).doesNotContain("9876500000")
        assertThat(shown).contains("not sent")
        val tap = shadowOf(first.contentIntent).savedIntent
        assertThat(tap.getStringExtra("to")).isEqualTo("+919876500000")
        assertThat(tap.getStringExtra("body")).isEqualTo("meet me at six")
    }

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

    // ---- Copy OTP (FR-S4, TC-RX-07) ----

    private fun otpVerdict(code: String) = verdict(Category.TRANSACTIONAL).copy(otp = code)

    @Test
    fun `a message with a code offers Copy OTP, carrying that code and aimed at this conversation`() {
        notifier.notifyIncoming(
            message(threadId = 77L, body = "483921 is your OTP"),
            "VM-HDFCBK-T",
            otpVerdict("483921"),
        )

        val action = action(posted(), NotificationActionReceiver.ACTION_COPY_OTP)!!
        val intent = shadowOf(action.actionIntent).savedIntent

        assertThat(action.title.toString()).ignoringCase().contains("copy otp")
        assertThat(intent.getStringExtra(NotificationActionReceiver.EXTRA_OTP)).isEqualTo("483921")
        assertThat(intent.getLongExtra(NotificationActionReceiver.EXTRA_THREAD_ID, -1L)).isEqualTo(77L)
        // Explicit, so nothing but this app can be handed the action (docs/02 §4.2).
        assertThat(intent.component?.packageName).isEqualTo(context.packageName)
    }

    // ---- FR-S11, ADR-0020: no Copy OTP while codes are masked ----

    /**
     * The same message, the same code, and the only difference is the flag: a test that
     * only ever built the notification with no call in progress would pass whether the
     * guard existed or not.
     */
    @Test
    fun `a message with a code offers no Copy OTP when told codes are masked`() {
        notifier.notifyIncoming(message(), "VM-HDFCBK-T", otpVerdict("483921"), offerCopyOtp = false)

        assertThat(action(posted(), NotificationActionReceiver.ACTION_COPY_OTP)).isNull()
        // Everything else about the notification is as it was: the code is still its message.
        assertThat(action(posted(), NotificationActionReceiver.ACTION_MARK_READ)).isNotNull()
        assertThat(posted().channelId).isEqualTo("otp")
    }

    @Test
    fun `the same message offers Copy OTP when masking is not on`() {
        notifier.notifyIncoming(message(), "VM-HDFCBK-T", otpVerdict("483921"), offerCopyOtp = true)

        assertThat(action(posted(), NotificationActionReceiver.ACTION_COPY_OTP)).isNotNull()
    }

    @Test
    fun `a message with no code offers no Copy OTP`() {
        notifier.notifyIncoming(message(), "VM-HDFCBK-T", verdict(Category.TRANSACTIONAL))
        assertThat(action(posted(), NotificationActionReceiver.ACTION_COPY_OTP)).isNull()
    }

    @Test
    fun `a personal message that holds a code still offers Copy OTP, after Reply and before Mark read`() {
        notifier.notifyIncoming(message(), "Asha", verdict(Category.PERSONAL).copy(otp = "552211"))

        val order = posted().actions.map { shadowOf(it.actionIntent).savedIntent.action ?: "reply" }

        assertThat(order.filter { it != NotificationActionReceiver.ACTION_REPLY })
            .containsExactly(NotificationActionReceiver.ACTION_COPY_OTP, NotificationActionReceiver.ACTION_MARK_READ)
            .inOrder()
        assertThat(order.last()).isEqualTo(NotificationActionReceiver.ACTION_MARK_READ)
    }

    @Test
    fun `two conversations copy their own codes`() {
        notifier.notifyIncoming(message(threadId = 77L), "VM-HDFCBK-T", otpVerdict("111111"))
        notifier.notifyIncoming(message(threadId = 78L), "AX-ICICIB-T", otpVerdict("222222"))

        val codes =
            manager.activeNotifications
                .associate {
                    threadOf(it.notification) to
                        intentOf(it.notification, NotificationActionReceiver.ACTION_COPY_OTP)
                            .getStringExtra(NotificationActionReceiver.EXTRA_OTP)
                }

        // A PendingIntent shared across threads would copy whichever code made it first.
        assertThat(codes).containsExactly(77L, "111111", 78L, "222222")
    }

    @Test
    fun `a second code in the same conversation replaces the first under the button`() {
        notifier.notifyIncoming(message(threadId = 77L), "VM-HDFCBK-T", otpVerdict("111111"))
        notifier.notifyIncoming(message(threadId = 77L), "VM-HDFCBK-T", otpVerdict("999999"))

        assertThat(
            intentOf(
                posted(),
                NotificationActionReceiver.ACTION_COPY_OTP,
            ).getStringExtra(NotificationActionReceiver.EXTRA_OTP),
        ).isEqualTo("999999")
    }

    @Test
    fun `the notification offers Mark read, aimed at this conversation`() {
        notifier.notifyIncoming(message(threadId = 77L), "Asha", verdict(Category.PERSONAL))

        val action = action(posted(), NotificationActionReceiver.ACTION_MARK_READ)!!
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

    @Test
    fun `the notification offers Reply, with a field to type into`() {
        notifier.notifyIncoming(message(threadId = 77L), "Asha", verdict(Category.PERSONAL))

        val action = action(posted(), NotificationActionReceiver.ACTION_REPLY)!!

        assertThat(action.title.toString()).ignoringCase().contains("reply")
        // Without a `RemoteInput` on it this is a button that fires an intent
        // with nothing to send -- the field in the shade is the point of it.
        assertThat(action.remoteInputs.single().resultKey)
            .isEqualTo(NotificationActionReceiver.KEY_REPLY_TEXT)
        // First of the two, because answering is what the user is there to do
        // and the shade draws them in the order they were added.
        assertThat(shadowOf(posted().actions.first().actionIntent).savedIntent.action)
            .isEqualTo(NotificationActionReceiver.ACTION_REPLY)
    }

    @Test
    fun `the Reply action carries who to send to and on which SIM`() {
        notifier.notifyIncoming(
            message(threadId = 77L, address = "+919876500000", subscriptionId = 2),
            "Asha",
            verdict(Category.PERSONAL),
        )

        val intent = intentOf(posted(), NotificationActionReceiver.ACTION_REPLY)

        // The shade has no recipient field and no SIM picker, so both come from
        // the message being replied to (docs/02 §4.2).
        assertThat(intent.getLongExtra(NotificationActionReceiver.EXTRA_THREAD_ID, -1L)).isEqualTo(77L)
        assertThat(intent.getStringExtra(NotificationActionReceiver.EXTRA_ADDRESS)).isEqualTo("+919876500000")
        assertThat(intent.getIntExtra(NotificationActionReceiver.EXTRA_SUBSCRIPTION_ID, -1)).isEqualTo(2)
        // Explicit, so nothing but this app can be handed a mutable
        // `PendingIntent` (docs/02 §4.2, ADR-0008).
        assertThat(intent.component?.packageName).isEqualTo(context.packageName)
    }

    @Test
    fun `the Reply action says what it is, and that acting on it opens nothing`() {
        notifier.notifyIncoming(message(threadId = 77L), "Asha", verdict(Category.PERSONAL))

        val reply = compatAction(posted(), NotificationActionReceiver.ACTION_REPLY)

        // Both are what a watch, a car or the assistant read to offer a voice
        // reply rather than one more button that would need the phone unlocked.
        // Without the semantic action they have nothing to go on, and
        // `showsUserInterface` defaults to true, which says the opposite of what
        // a broadcast receiver does.
        assertThat(reply.semanticAction).isEqualTo(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
        assertThat(reply.showsUserInterface).isFalse()
    }

    @Test
    fun `the Reply action is mutable and Mark read is not`() {
        notifier.notifyIncoming(message(threadId = 77L), "Asha", verdict(Category.PERSONAL))

        val reply = action(posted(), NotificationActionReceiver.ACTION_REPLY)!!
        val markRead = action(posted(), NotificationActionReceiver.ACTION_MARK_READ)!!

        // The typed text reaches the receiver through the fill-in intent the
        // platform attaches, and a fill-in on an immutable `PendingIntent` is
        // ignored -- the same trap ADR-0008 describes for the delivery report,
        // where it cost a wrong "Delivered". Here it would mean every reply
        // arriving empty.
        assertThat(shadowOf(reply.actionIntent).isImmutable).isFalse()
        assertThat(shadowOf(markRead.actionIntent).isImmutable).isTrue()
    }

    @Test
    fun `a transactional message offers no Reply`() {
        notifier.notifyIncoming(message(threadId = 77L), "HDFC Bank", verdict(Category.TRANSACTIONAL))

        // Same reason `MessagingStyle` is wrong for a bank: there is no
        // conversation to answer. Most of these senders are headers no SMS can
        // be delivered to at all, so the field would take a message the user
        // thinks they sent and drop it.
        assertThat(action(posted(), NotificationActionReceiver.ACTION_REPLY)).isNull()
        assertThat(action(posted(), NotificationActionReceiver.ACTION_MARK_READ)).isNotNull()
    }

    @Test
    fun `a promotional message offers no Reply`() {
        notifier.notifyIncoming(message(threadId = 77L), "MYNTRA", verdict(Category.PROMOTIONAL))

        assertThat(action(posted(), NotificationActionReceiver.ACTION_REPLY)).isNull()
    }

    @Test
    fun `two conversations do not share one Reply target`() {
        val verdict = verdict(Category.PERSONAL)
        notifier.notifyIncoming(message(id = 1L, threadId = 77L, address = "+919876500000"), "Asha", verdict)
        notifier.notifyIncoming(message(id = 2L, threadId = 78L, address = "+919876500001"), "Ravi", verdict)

        // `PendingIntent` compares intents without their extras, and these two
        // differ only in extras: one request code for every thread would send
        // both replies to whichever conversation was posted last.
        val addressed =
            manager.activeNotifications.map { posted ->
                intentOf(posted.notification, NotificationActionReceiver.ACTION_REPLY)
                    .getStringExtra(NotificationActionReceiver.EXTRA_ADDRESS)
            }

        assertThat(addressed).containsExactly("+919876500000", "+919876500001")
    }

    private fun message(
        id: Long = 1L,
        threadId: Long = 77L,
        address: String = "+919876500000",
        body: String = "On my way",
        subscriptionId: Int = Message.UNKNOWN_SUBSCRIPTION,
    ) = Message(
        id = id,
        threadId = threadId,
        address = address,
        body = body,
        timestamp = 1_764_000_000_000L,
        box = MessageBox.INBOX,
        isRead = false,
        subscriptionId = subscriptionId,
    )

    private fun verdict(category: Category) = Classification(category, Reason.DEFAULT, confidence = 1f)

    private companion object {
        /** Any action at all: `:app` picks the real one, and these prove it is carried. */
        const val OPEN_CONVERSATION = "test.OPEN_CONVERSATION"
        const val EXTRA_THREAD = "test.THREAD"
        const val NO_THREAD = -1L
    }
}
