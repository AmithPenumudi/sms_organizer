package app.smsorganizer.core.notifications

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.DateUtils
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.smsorganizer.core.domain.ScheduledNotifier
import app.smsorganizer.core.domain.ScheduledProblem
import app.smsorganizer.core.model.ScheduledState

/**
 * Tells the user that a scheduled message did not go (FR-M21, step 2.6c), on the `send_failed` channel: the user's own
 * outgoing message not going is the one thing that switch is for, and a second channel would split the control for
 * no gain.
 *
 * **It can only say what it is given**: a saved name or none, and a time. There is no body and no address on
 * [ScheduledNotifier], so the lock screen cannot be shown either (CLAUDE.md). Which notifications carry which actions
 * is deliberate:
 *
 * - **Retry** only where the message **never reached the provider** (`FAILED`): nothing was sent and the text is
 *   what the
 *   user wrote, so a blind retry cannot duplicate or surprise.
 * - **Open** and **Discard** for `MISSED` and `INTERRUPTED`. **There is no Send now on a notification**: it has no
 *   body,
 *   so one tap would send text the user has not re-read, which is exactly what the overdue rule exists to prevent. The
 *   send happens on the Scheduled screen, where the words are visible.
 * - Nothing on a vanished message: there is no row to act on.
 *
 * @param scheduledIntent opens the Scheduled screen; built in `:app`, which is the only module that knows the nav
 * graph.
 */
class SystemScheduledNotifier(
    private val context: Context,
    private val scheduledIntent: () -> Intent,
) : ScheduledNotifier {
    private val manager = NotificationManagerCompat.from(context)

    override fun notifyNotSent(
        id: Long,
        problem: ScheduledProblem,
        savedName: String?,
        fireAt: Long?,
    ) {
        // Inline rather than extracted: lint's MissingPermission reads one function at a time (see `SystemNotifier`).
        val permitted =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        if (!permitted || !manager.areNotificationsEnabled()) {
            NotificationLog.warn("notifications not permitted; no scheduled notice posted for scheduled=$id")
            return
        }

        MessageChannel.createAll(context)

        val text = text(problem, savedName, fireAt)
        val builder =
            NotificationCompat
                .Builder(context, MessageChannel.SEND_FAILED.id)
                .setSmallIcon(R.drawable.ic_notification)
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                .setAutoCancel(true)
                .setContentTitle(context.getString(title(problem)))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open(id))
        when (problem) {
            ScheduledProblem.FAILED -> {
                builder.addAction(retry(id))
            }

            ScheduledProblem.MISSED, ScheduledProblem.INTERRUPTED -> {
                builder.addAction(
                    R.drawable.ic_notification,
                    context.getString(R.string.notification_action_open),
                    open(id),
                )
                builder.addAction(
                    discard(
                        id,
                        if (problem ==
                            ScheduledProblem.MISSED
                        ) {
                            ScheduledState.MISSED
                        } else {
                            ScheduledState.INTERRUPTED
                        },
                    ),
                )
            }

            ScheduledProblem.VANISHED -> {
                Unit
            }
        }
        manager.notify(SCHEDULED_TAG, notificationId(id), builder.build())
    }

    override fun cancelNotSent(id: Long) {
        manager.cancel(SCHEDULED_TAG, notificationId(id))
    }

    private fun title(problem: ScheduledProblem): Int =
        when (problem) {
            ScheduledProblem.MISSED, ScheduledProblem.FAILED -> R.string.notification_scheduled_title
            ScheduledProblem.INTERRUPTED -> R.string.notification_scheduled_title_maybe
            ScheduledProblem.VANISHED -> R.string.notification_scheduled_title_lost
        }

    private fun text(
        problem: ScheduledProblem,
        name: String?,
        fireAt: Long?,
    ): String {
        if (problem == ScheduledProblem.VANISHED || fireAt == null) {
            return context.getString(R.string.notification_scheduled_lost)
        }
        val time = DateUtils.formatDateTime(context, fireAt, timeFlags(fireAt))
        val (plain, named) =
            when (problem) {
                ScheduledProblem.MISSED -> {
                    R.string.notification_scheduled_missed to
                        R.string.notification_scheduled_missed_named
                }

                ScheduledProblem.FAILED -> {
                    R.string.notification_scheduled_failed to
                        R.string.notification_scheduled_failed_named
                }

                else -> {
                    R.string.notification_scheduled_interrupted to R.string.notification_scheduled_interrupted_named
                }
            }
        return if (name == null) context.getString(plain, time) else context.getString(named, time, name)
    }

    /** The time alone for today, and the date with it otherwise: a message due yesterday must not read as due now. */
    private fun timeFlags(fireAt: Long): Int =
        if (DateUtils.isToday(fireAt)) {
            DateUtils.FORMAT_SHOW_TIME
        } else {
            DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL
        }

    private fun open(id: Long): PendingIntent =
        PendingIntent.getActivity(
            context,
            notificationId(id),
            scheduledIntent(),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun retry(id: Long): NotificationCompat.Action {
        val intent =
            Intent(context, NotificationActionReceiver::class.java)
                .setAction(NotificationActionReceiver.ACTION_SCHEDULED_RETRY)
                .putExtra(NotificationActionReceiver.EXTRA_SCHEDULED_ID, id)
        return NotificationCompat.Action
            .Builder(
                R.drawable.ic_retry,
                context.getString(R.string.notification_action_retry),
                PendingIntent.getBroadcast(
                    context,
                    notificationId(id),
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            ).build()
    }

    private fun discard(
        id: Long,
        from: ScheduledState,
    ): NotificationCompat.Action {
        val intent =
            Intent(context, NotificationActionReceiver::class.java)
                .setAction(NotificationActionReceiver.ACTION_SCHEDULED_DISCARD)
                .putExtra(NotificationActionReceiver.EXTRA_SCHEDULED_ID, id)
                .putExtra(NotificationActionReceiver.EXTRA_SCHEDULED_STATE, from.name)
        return NotificationCompat.Action
            .Builder(
                R.drawable.ic_notification,
                context.getString(R.string.notification_action_discard),
                PendingIntent.getBroadcast(
                    context,
                    // A different request code from Retry's for the same message, or the two would be one
                    // `PendingIntent`.
                    -notificationId(id) - 1,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            ).build()
    }

    companion object {
        /** Its own tag, so a scheduled message's id never meets a message's or a conversation's. */
        const val SCHEDULED_TAG = "scheduled"

        fun notificationId(id: Long): Int = id.toInt()
    }
}
