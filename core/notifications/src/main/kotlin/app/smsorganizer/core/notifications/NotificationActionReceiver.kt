package app.smsorganizer.core.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.ScheduledState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * The receiver behind the actions on a notification (`02-architecture.md` §3.4).
 *
 * Mark read came with 1.3c, Retry, on a send-failure notification, with 1.4c,
 * and Reply with 1.4f once there was a send path for it to use. Copy OTP is 2.3a
 * (FR-S4, TC-RX-07).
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
                    ACTION_MARK_READ -> {
                        host.markConversationRead(id)
                    }

                    ACTION_RETRY_SEND -> {
                        host.retrySend(id)
                    }

                    ACTION_REPLY -> {
                        reply(host, threadId = id, intent = intent)
                    }

                    // The two actions on a scheduled message that did not go (step 2.6c). Retry is only ever offered
                    // for
                    // `FAILED`, the one state where a blind retry cannot duplicate a send; Discard names the state the
                    // notification showed, so a stale tap on a row that has since moved does nothing.
                    ACTION_SCHEDULED_RETRY -> {
                        host.sendScheduledNow(id, ScheduledState.FAILED)
                    }

                    ACTION_SCHEDULED_DISCARD -> {
                        scheduledState(intent)?.let { host.discardScheduled(id, it) }
                    }

                    // Not a use case: the code is already in the intent and the
                    // clipboard is the host's (`NotificationActionHost.copyOtp`). A
                    // missing or blank code copies nothing rather than an empty clip.
                    ACTION_COPY_OTP -> {
                        intent
                            .getStringExtra(
                                EXTRA_OTP,
                            )?.takeIf { it.isNotBlank() }
                            ?.let { host.copyOtp(it) }
                    }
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

    /**
     * The typed reply is not an extra this app put there: the platform writes it
     * into the `PendingIntent`'s fill-in intent when the user sends from the
     * reply field, which is the whole reason that one `PendingIntent` has to be
     * mutable (ADR-0008, and `SystemNotifier.replyAction`).
     *
     * Both inputs are checked here rather than left to [ReplyToConversation],
     * which guards them too: a reply that goes nowhere should leave a line
     * saying so, instead of the action doing visibly nothing. Neither the
     * address nor the text is logged (CLAUDE.md) -- which of the two went
     * missing is what is useful, and it is all that is written.
     */
    private fun scheduledState(intent: Intent): ScheduledState? =
        ScheduledState.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_SCHEDULED_STATE) }

    private suspend fun reply(
        host: NotificationActionHost,
        threadId: Long,
        intent: Intent,
    ) {
        val address = intent.getStringExtra(EXTRA_ADDRESS).orEmpty()
        val body =
            RemoteInput
                .getResultsFromIntent(intent)
                ?.getCharSequence(KEY_REPLY_TEXT)
                ?.toString()
                .orEmpty()

        if (address.isBlank() || body.isBlank()) {
            NotificationLog.warn(
                "reply ignored for thread=$threadId " +
                    "(address=${address.isNotBlank()}, text=${body.isNotBlank()})",
            )
            return
        }

        host.replyToConversation(
            threadId = threadId,
            address = address,
            body = body,
            // The SIM the message being replied to arrived on, so the reply
            // leaves from the number it was sent to (docs/02 §4.2). Absent, the
            // platform picks its own default, which is what a single-SIM phone
            // reports anyway.
            subscriptionId = intent.getIntExtra(EXTRA_SUBSCRIPTION_ID, Message.UNKNOWN_SUBSCRIPTION),
        )
    }

    companion object {
        const val ACTION_MARK_READ = "app.smsorganizer.action.MARK_READ"
        const val EXTRA_THREAD_ID = "app.smsorganizer.extra.THREAD_ID"

        const val ACTION_RETRY_SEND = "app.smsorganizer.action.RETRY_SEND"
        const val EXTRA_MESSAGE_ID = "app.smsorganizer.extra.MESSAGE_ID"

        const val ACTION_COPY_OTP = "app.smsorganizer.action.COPY_OTP"

        /**
         * The code to copy. It travels in the intent because the notification
         * already shows the message it is in; nothing here is logged (CLAUDE.md).
         */
        const val EXTRA_OTP = "app.smsorganizer.extra.OTP"

        const val ACTION_REPLY = "app.smsorganizer.action.REPLY"

        /**
         * Who the reply goes to, and on which SIM, both taken from the message
         * it answers: the shade has no recipient field and no SIM picker.
         */
        const val EXTRA_ADDRESS = "app.smsorganizer.extra.ADDRESS"
        const val EXTRA_SUBSCRIPTION_ID = "app.smsorganizer.extra.SUBSCRIPTION_ID"

        /** The `RemoteInput` result key the typed reply arrives under. */
        const val ACTION_SCHEDULED_RETRY = "app.smsorganizer.action.SCHEDULED_RETRY"
        const val ACTION_SCHEDULED_DISCARD = "app.smsorganizer.action.SCHEDULED_DISCARD"
        const val EXTRA_SCHEDULED_ID = "app.smsorganizer.extra.SCHEDULED_ID"
        const val EXTRA_SCHEDULED_STATE = "app.smsorganizer.extra.SCHEDULED_STATE"

        const val KEY_REPLY_TEXT = "app.smsorganizer.key.REPLY_TEXT"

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
                ACTION_REPLY to EXTRA_THREAD_ID,
                ACTION_COPY_OTP to EXTRA_THREAD_ID,
                ACTION_SCHEDULED_RETRY to EXTRA_SCHEDULED_ID,
                ACTION_SCHEDULED_DISCARD to EXTRA_SCHEDULED_ID,
            )

        /**
         * Not 0: `thread_id` and `_id` are SQLite rowids, and 0 is a value
         * either can have.
         */
        private const val NO_ID = -1L
    }
}
