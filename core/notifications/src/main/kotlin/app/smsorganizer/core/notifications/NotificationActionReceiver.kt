package app.smsorganizer.core.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * The receiver behind the actions on a notification (`02-architecture.md` §3.4).
 *
 * Mark read is the only one in step 1.3c. Reply arrives with 1.4, because a
 * `RemoteInput` reply has to send and sending is 1.4's; Copy OTP arrives with
 * 2.3 (docs/06 §1.3).
 *
 * Not exported: only this app's own notifications hold `PendingIntent`s for it,
 * and the system delivers those without the receiver being reachable by anyone
 * else.
 */
class NotificationActionReceiver : BroadcastReceiver() {
    /**
     * `Exception` is caught whole, which `detekt.yml` allows at exactly this
     * kind of boundary (docs/10 §3.7): the work runs on an application-scoped
     * `CoroutineScope`, so an exception that escapes it reaches the scope's
     * handler and takes the process down. Tapping Mark read must not be able to
     * crash the app. `CancellationException` is rethrown, because swallowing it
     * would break cancellation for the scope rather than report a failure.
     */
    @Suppress("TooGenericExceptionCaught")
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != ACTION_MARK_READ) return

        // 0 is a thread id the provider can really mint, so a missing extra must
        // not read as one: marking the wrong conversation read because an extra
        // went astray is a write the user never sees happen.
        val threadId = intent.getLongExtra(EXTRA_THREAD_ID, NO_THREAD)
        val host = context.applicationContext as? NotificationActionHost
        if (threadId == NO_THREAD || host == null) {
            NotificationLog.warn("mark read ignored (threadId=$threadId, host=${host != null})")
            return
        }

        // `goAsync` keeps the process alive while the write happens; without it
        // the work can be killed the moment `onReceive` returns (docs/02 §5).
        // Null when the receiver is invoked directly rather than dispatched by
        // the system, which is what a unit test does.
        val pendingResult = goAsync()
        host.applicationScope.launch {
            try {
                host.markConversationRead(threadId)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                // The notification is already down -- `MarkConversationRead`
                // cancels in a `finally` -- so there is nothing left to undo.
                NotificationLog.warn("mark read failed for thread=$threadId", failure)
            } finally {
                pendingResult?.finish()
            }
        }
    }

    companion object {
        const val ACTION_MARK_READ = "app.smsorganizer.action.MARK_READ"
        const val EXTRA_THREAD_ID = "app.smsorganizer.extra.THREAD_ID"

        /** Not 0: `thread_id` is a SQLite rowid and 0 is a value one can have. */
        private const val NO_THREAD = -1L
    }
}
