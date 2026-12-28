package app.smsorganizer.core.notifications

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import app.smsorganizer.core.domain.Notifier
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Message
import java.util.concurrent.atomic.AtomicInteger

/**
 * The platform implementation of [Notifier] (`02-architecture.md` §3.4).
 *
 * One notification per conversation, keyed on `threadId`, so a thread that has
 * gone quiet and come back is one thing in the shade rather than a pile. That
 * also makes [cancel] a single call with the same number.
 *
 * The intent a tap opens with is passed in rather than built here: only `:app`
 * can name the activity that holds the nav graph (docs/03 §1).
 *
 * A post the user has not permitted is dropped by the platform with no
 * exception and no crash, which from the outside looks exactly like a broken
 * receive path. So it is checked, and the one thing worth doing about it is
 * done: a line in the log saying the notification went nowhere and why
 * (docs/08 §7). Asking for the permission belongs to the onboarding flow, in
 * the order docs/02 §4.3 sets out, not to the path a message arrives on.
 */
class SystemNotifier(
    private val context: Context,
    /** What a tap on "Unlock to send" opens: the composer with the words that were not sent (ADR-0049). */
    private val composeIntent: (recipient: String, body: String) -> Intent,
    private val conversationIntent: (threadId: Long) -> Intent,
) : Notifier {
    private val manager = NotificationManagerCompat.from(context)

    override fun notifyIncoming(
        message: Message,
        displayName: String,
        classification: Classification,
        offerCopyOtp: Boolean,
    ) {
        // Inline in both posts rather than extracted, although it is the same
        // four lines twice: lint's MissingPermission check reads one function at
        // a time, and behind a helper it reports every `notify` as unguarded.
        // Dropping that check to save five lines would give up the static
        // guarantee against exactly the bug docs/08 §7 describes -- a
        // notification the platform discards without a word.
        val permitted =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        if (!permitted || !manager.areNotificationsEnabled()) {
            // The thread id and nothing else: CLAUDE.md forbids logging a body
            // or an address, and neither would help here anyway.
            NotificationLog.warn("notifications not permitted; nothing posted for thread=${message.threadId}")
            return
        }

        // Cheap and idempotent, and it has to have happened before the first
        // post of a process: a notification on a channel that does not exist is
        // discarded silently (docs/08 §7).
        MessageChannel.createAll(context)

        val channel = MessageChannel.forIncoming(classification)
        val builder =
            NotificationCompat
                .Builder(context, channel.id)
                .setSmallIcon(R.drawable.ic_notification)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setWhen(message.timestamp)
                .setShowWhen(true)
                .setAutoCancel(true)
                .setContentIntent(openConversation(message.threadId))

        if (classification.category == Category.PERSONAL) {
            // Reply belongs with the style and for the same reason: both offer
            // to carry on a conversation, and with a bank there is none to carry
            // on. Most of those senders are DLT headers no SMS can be delivered
            // to at all, so a reply field on one would take a message the user
            // believes they have sent and lose it (docs/06 §1.4f).
            builder
                .addAction(replyAction(message))
                .setStyle(
                    NotificationCompat
                        .MessagingStyle(
                            Person.Builder().setName(context.getString(R.string.notification_self_name)).build(),
                        ).addMessage(
                            message.body,
                            message.timestamp,
                            Person.Builder().setName(displayName).build(),
                        ),
                )
        } else {
            builder
                .setContentTitle(displayName)
                .setContentText(message.body)
                // A transactional SMS is routinely longer than one line, and the
                // useful part -- the amount, the balance, the code -- is often at
                // the end of it.
                .setStyle(NotificationCompat.BigTextStyle().bigText(message.body))
        }

        // After Reply and before Mark read: Copy OTP only where there is a code to
        // copy (docs/02 §3.4), and Mark read stays last, in the same place on
        // every notification.
        // Not while codes are masked (FR-S11, ADR-0020): a notification action cannot ask
        // "are you sure?", so during a call with masking on it is simply not there.
        classification.otp?.takeIf { offerCopyOtp }?.let { builder.addAction(copyOtpAction(message.threadId, it)) }
        builder.addAction(markReadAction(message.threadId))

        manager.notify(notificationId(message.threadId), builder.build())
    }

    override fun cancel(threadId: Long) {
        manager.cancel(notificationId(threadId))
    }

    /**
     * Takes down every conversation notification and leaves the send failures
     * standing (*Mark everything read*, step 1.7d).
     *
     * `cancelAll()` would have been one line and is the wrong line: it also
     * clears the send-failure notifications, which are not unread messages and
     * are the only thing telling the user a message of theirs never went. So
     * the shade is read instead and cancelled one at a time.
     *
     * **What keeps a send failure standing is its tag, not the filter below.**
     * This comment used to credit the filter, and 1.7d's mutation run showed
     * that was wrong: deleting `filter { tag == null }` changes no outcome,
     * because [NotificationManagerCompat.cancel] with an id alone delegates to
     * `cancel(null, id)` and cannot reach a notification posted under a tag.
     * [notifySendFailed] posts against [SEND_FAILED_TAG] and that is the whole
     * protection. The filter stays because iterating the failures only to call
     * a cancel that cannot match them is a confusing no-op, not because it is
     * load-bearing -- so a reader must not infer from it that an untagged
     * cancel would otherwise take a failure down.
     *
     * A notification this app did not post cannot appear here: the shade is
     * queried per package.
     */
    override fun cancelAllIncoming() {
        manager.activeNotifications
            .filter { posted -> posted.tag == null }
            .forEach { posted -> manager.cancel(posted.id) }
    }

    /**
     * Keyed on the message and tagged, not keyed on the thread: `_id` and
     * `thread_id` are both SQLite rowids counted from 1, so message 42 and
     * thread 42 both exist on any phone and an id alone would have a send
     * failure and a conversation take each other's notification down.
     */
    override fun notifySendFailed(
        message: Message,
        displayName: String,
    ) {
        // Inline in both posts rather than extracted, although it is the same
        // four lines twice: lint's MissingPermission check reads one function at
        // a time, and behind a helper it reports every `notify` as unguarded.
        // Dropping that check to save five lines would give up the static
        // guarantee against exactly the bug docs/08 §7 describes -- a
        // notification the platform discards without a word.
        val permitted =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        if (!permitted || !manager.areNotificationsEnabled()) {
            NotificationLog.warn("notifications not permitted; no send failure posted for message=${message.id}")
            return
        }

        MessageChannel.createAll(context)

        val notification =
            NotificationCompat
                .Builder(context, MessageChannel.SEND_FAILED.id)
                .setSmallIcon(R.drawable.ic_notification)
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                .setWhen(message.timestamp)
                .setShowWhen(true)
                .setAutoCancel(true)
                .setContentTitle(context.getString(R.string.notification_send_failed_title, displayName))
                // The text of the message that did not go out, so the user can
                // tell which one it was without opening the app. Under their
                // control through the channel, like every other notification.
                .setContentText(message.body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message.body))
                .setContentIntent(openConversation(message.threadId))
                .addAction(retryAction(message.id))
                .build()

        manager.notify(SEND_FAILED_TAG, notificationId(message.id), notification)
    }

    override fun notifyUnlockToSend(
        recipient: String,
        body: String,
    ) {
        // Inline for the reason the two posts above are: lint reads one function at a time.
        val permitted =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        if (!permitted || !manager.areNotificationsEnabled()) {
            NotificationLog.warn("notifications not permitted; a refused send was not announced")
            return
        }

        MessageChannel.createAll(context)

        // A number per refusal: two refused replies must not replace each other, or the first one's words are lost.
        val id = unlockIds.incrementAndGet()
        val notification =
            NotificationCompat
                .Builder(context, MessageChannel.SEND_FAILED.id)
                .setSmallIcon(R.drawable.ic_notification)
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                .setAutoCancel(true)
                // No name, no number, no text: this is read on a locked phone.
                .setContentTitle(context.getString(R.string.notification_unlock_to_send_title))
                .setContentText(context.getString(R.string.notification_unlock_to_send_body))
                .setContentIntent(
                    PendingIntent.getActivity(
                        context,
                        id,
                        composeIntent(recipient, body),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                ).build()

        manager.notify(UNLOCK_TO_SEND_TAG, id, notification)
    }

    override fun cancelSendFailed(messageId: Long) {
        // The tag as well as the id: without it this would cancel the
        // conversation notification of whichever thread shares the number.
        manager.cancel(SEND_FAILED_TAG, notificationId(messageId))
    }

    /**
     * The inline reply field in the shade (docs/02 §3.4, step 1.4f).
     *
     * Three things about it are load-bearing and each one silently breaks the
     * action on its own:
     *
     * - The `PendingIntent` is **mutable**. The typed text reaches the receiver
     *   through a fill-in intent the platform attaches, and a fill-in on an
     *   immutable `PendingIntent` is ignored (ADR-0008, where the same trap made
     *   every delivery report read as a success) -- so an immutable one would
     *   deliver an empty reply every time. It stays explicit, with the component
     *   set to a receiver that is not exported, which is what makes a mutable one
     *   safe: nothing outside this app can get hold of it.
     * - The `RemoteInput`'s result key is what the receiver reads the text back
     *   out under, so the two have to agree. It lives on
     *   [NotificationActionReceiver] rather than here.
     * - Who to send to travels on the intent. The shade has no recipient field,
     *   and the SIM comes along for the same reason (docs/02 §4.2): the reply
     *   leaves from the number the message was sent to, not from whichever SIM
     *   the platform would have picked.
     */
    private fun replyAction(message: Message): NotificationCompat.Action {
        val intent =
            Intent(context, NotificationActionReceiver::class.java)
                .setAction(NotificationActionReceiver.ACTION_REPLY)
                .putExtra(NotificationActionReceiver.EXTRA_THREAD_ID, message.threadId)
                .putExtra(NotificationActionReceiver.EXTRA_ADDRESS, message.address)
                .putExtra(NotificationActionReceiver.EXTRA_SUBSCRIPTION_ID, message.subscriptionId)

        return NotificationCompat.Action
            .Builder(
                R.drawable.ic_reply,
                context.getString(R.string.notification_action_reply),
                PendingIntent.getBroadcast(
                    context,
                    // Per thread, as Mark read is. Sharing a request code with
                    // Mark read is harmless -- `filterEquals` compares the
                    // action, and these two differ in it -- but sharing one
                    // across threads would send every reply to one conversation.
                    notificationId(message.threadId),
                    intent,
                    // FLAG_MUTABLE does not exist before API 31 (NFR-6: minSdk
                    // 26), where a `PendingIntent` is mutable unless
                    // FLAG_IMMUTABLE says otherwise -- so 0 is the same answer.
                    (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0) or
                        PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            ).addRemoteInput(
                RemoteInput
                    .Builder(NotificationActionReceiver.KEY_REPLY_TEXT)
                    .setLabel(context.getString(R.string.notification_action_reply))
                    .build(),
            )
            // What tells Wear, Auto and Assistant that this is the reply action
            // rather than one more button, and that acting on it opens no UI of
            // ours -- without it a watch offers no voice reply.
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .build()
    }

    private fun retryAction(messageId: Long): NotificationCompat.Action {
        val intent =
            Intent(context, NotificationActionReceiver::class.java)
                .setAction(NotificationActionReceiver.ACTION_RETRY_SEND)
                .putExtra(NotificationActionReceiver.EXTRA_MESSAGE_ID, messageId)

        return NotificationCompat.Action
            .Builder(
                R.drawable.ic_retry,
                context.getString(R.string.notification_action_retry),
                PendingIntent.getBroadcast(
                    context,
                    // Per message, for the reason markReadAction gives: a
                    // `PendingIntent` compares intents without their extras, so
                    // every failure would otherwise retry the first message.
                    notificationId(messageId),
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            ).build()
    }

    /**
     * Where a tap goes (docs/03 §3.4). The intent itself comes from `:app`,
     * which is the only module that can name the activity holding the nav graph
     * -- this one may depend on `core:model` and `core:domain` and nothing else
     * (docs/03 §1). ADR-0007 says why it is an explicit intent and not a URI
     * deep link.
     */
    private fun openConversation(threadId: Long): PendingIntent =
        PendingIntent.getActivity(
            context,
            // Per thread, for the reason markReadAction gives below.
            notificationId(threadId),
            conversationIntent(threadId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun copyOtpAction(
        threadId: Long,
        otp: String,
    ): NotificationCompat.Action {
        val intent =
            Intent(context, NotificationActionReceiver::class.java)
                .setAction(NotificationActionReceiver.ACTION_COPY_OTP)
                .putExtra(NotificationActionReceiver.EXTRA_THREAD_ID, threadId)
                .putExtra(NotificationActionReceiver.EXTRA_OTP, otp)

        return NotificationCompat.Action
            .Builder(
                R.drawable.ic_copy,
                context.getString(R.string.notification_action_copy_otp),
                PendingIntent.getBroadcast(
                    context,
                    // Per thread, as Mark read's is: `PendingIntent` compares
                    // intents without their extras, and the request code is what
                    // keeps one conversation's code from being copied by another's
                    // button. The action differs from Mark read's, so the two do
                    // not collide on the same code.
                    notificationId(threadId),
                    intent,
                    // UPDATE_CURRENT, so a second code in the same conversation
                    // replaces the first rather than leaving the old one under
                    // the button.
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            ).build()
    }

    private fun markReadAction(threadId: Long): NotificationCompat.Action {
        val intent =
            Intent(context, NotificationActionReceiver::class.java)
                .setAction(NotificationActionReceiver.ACTION_MARK_READ)
                .putExtra(NotificationActionReceiver.EXTRA_THREAD_ID, threadId)

        return NotificationCompat.Action
            .Builder(
                R.drawable.ic_mark_read,
                context.getString(R.string.notification_action_mark_read),
                PendingIntent.getBroadcast(
                    context,
                    // Per thread, or every conversation would share one
                    // `PendingIntent` and Mark read would act on whichever thread
                    // happened to create it first: `PendingIntent` compares intents
                    // without their extras.
                    notificationId(threadId),
                    intent,
                    // Immutable and explicit, per docs/02 §4.2. UPDATE_CURRENT so a
                    // later notification for the same thread does not keep an older
                    // intent alive.
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            ).build()
    }

    private companion object {
        /**
         * What separates the send-failure notifications from the per-conversation
         * ones. Android keys a notification on the (tag, id) pair, so two
         * notifications with the same number and different tags coexist.
         */
        const val SEND_FAILED_TAG = "send_failed"

        const val UNLOCK_TO_SEND_TAG = "unlock_to_send"

        /** Starts from the clock, so a new process does not reuse an id a notification still on screen holds. */
        val unlockIds = AtomicInteger(SystemClock.elapsedRealtime().toInt())

        /**
         * Notification ids are `Int` and thread ids are `Long`, so one has to
         * give. `toInt()` keeps the low 32 bits, which is exact for every
         * `thread_id` the provider actually mints -- they are SQLite rowids,
         * counted from 1. Two threads would have to be 4 billion apart to
         * collide.
         */
        fun notificationId(threadId: Long): Int = threadId.toInt()
    }
}
