package app.smsorganizer.core.notifications

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import app.smsorganizer.core.domain.Notifier
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Message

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
    private val conversationIntent: (threadId: Long) -> Intent,
) : Notifier {
    private val manager = NotificationManagerCompat.from(context)

    override fun notifyIncoming(
        message: Message,
        displayName: String,
        classification: Classification,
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
                .addAction(markReadAction(message.threadId))

        if (classification.category == Category.PERSONAL) {
            // MessagingStyle gives the shade a sender to show and a shape to
            // group a back-and-forth into. It is wrong for a bank: there is no
            // conversation, and the style's affordances imply one.
            builder.setStyle(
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

        manager.notify(notificationId(message.threadId), builder.build())
    }

    override fun cancel(threadId: Long) {
        manager.cancel(notificationId(threadId))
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

    override fun cancelSendFailed(messageId: Long) {
        // The tag as well as the id: without it this would cancel the
        // conversation notification of whichever thread shares the number.
        manager.cancel(SEND_FAILED_TAG, notificationId(messageId))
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
