package app.smsorganizer.core.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * The receiver behind the actions on a notification (`02-architecture.md` §3.4).
 *
 * Mark read came with 1.3c and Retry, on a send-failure notification, with 1.4c.
 * A `RemoteInput` reply waits for the compose path in 1.4e; Copy OTP arrives
 * with 2.3 (docs/06 §1.3).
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
        // 0 is an id the provider can really mint, so a missing extra must not
        // read as one: marking the wrong conversation read, or putting a second
        // copy of a message on somebody's phone, because an extra went astray is
        // not something the user ever sees themselves ask for. An action this
        // receiver does not handle has no extra to read and falls out here too.
        val id = intent.getLongExtra(ID_EXTRAS[intent.action].orEmpty(), NO_ID)
        val host = context.applicationContext as? NotificationActionHost
        if (id == NO_ID || host == null) {
            NotificationLog.warn("${intent.action} ignored (id=$id, host=${host != null})")
            return
        }

        // `goAsync` keeps the process alive while the write happens; without it
        // the work can be killed the moment `onReceive` returns (docs/02 §5).
        // Null when the receiver is invoked directly rather than dispatched by
        // the system, which is what a unit test does.
        val pendingResult = goAsync()
        host.applicationScope.launch {
            try {
                when (intent.action) {
                    // `MarkConversationRead` takes the notification down in a
                    // `finally`, and `RetrySend` takes the failure notification
                    // down before it sends, so neither leaves one behind on a
                    // failure that this handler then has to undo.
                    ACTION_MARK_READ -> host.markConversationRead(id)

                    ACTION_RETRY_SEND -> host.retrySend(id)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                NotificationLog.warn("${intent.action} failed for id=$id", failure)
            } finally {
                pendingResult?.finish()
            }
        }
    }

    companion object {
        const val ACTION_MARK_READ = "app.smsorganizer.action.MARK_READ"
        const val EXTRA_THREAD_ID = "app.smsorganizer.extra.THREAD_ID"

        const val ACTION_RETRY_SEND = "app.smsorganizer.action.RETRY_SEND"
        const val EXTRA_MESSAGE_ID = "app.smsorganizer.extra.MESSAGE_ID"

        /**
         * Which extra carries the id each action acts on. An action that is not
         * in here is one this receiver does not handle, which is why looking the
         * extra up is also the action check: `getLongExtra` on a name no intent
         * carries returns the default.
         */
        private val ID_EXTRAS =
            mapOf(
                ACTION_MARK_READ to EXTRA_THREAD_ID,
                ACTION_RETRY_SEND to EXTRA_MESSAGE_ID,
            )

        /**
         * Not 0: `thread_id` and `_id` are SQLite rowids, and 0 is a value
         * either can have.
         */
        private const val NO_ID = -1L
    }
}
