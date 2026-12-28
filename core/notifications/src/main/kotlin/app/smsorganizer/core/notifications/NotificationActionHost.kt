package app.smsorganizer.core.notifications

import app.smsorganizer.core.domain.DiscardScheduled
import app.smsorganizer.core.domain.MarkConversationRead
import app.smsorganizer.core.domain.RefuseComposeWhileLocked
import app.smsorganizer.core.domain.ReplyToConversation
import app.smsorganizer.core.domain.RetrySend
import app.smsorganizer.core.domain.SendScheduledNow
import kotlinx.coroutines.CoroutineScope

/**
 * How [NotificationActionReceiver] reaches the object graph.
 *
 * Android instantiates a manifest receiver itself, with no arguments, so it
 * cannot be given its dependencies; the established pattern in this app is for a
 * receiver to reach the container through the `Application` (docs/03 §3.2). It
 * cannot cast to `SmsOrganizerApp` to do that, because `core:notifications` may
 * depend on `core:model` and `core:domain` and nothing else (docs/03 §1) -- the
 * composition root is downstream of here.
 *
 * So the dependency is inverted: this module declares what it needs, and the
 * `Application` in `:app` implements it. That also keeps `AppContainer`'s
 * repositories private, which is the point of them being private: what crosses
 * this boundary is a use case, not a repository.
 */
interface NotificationActionHost {
    val markConversationRead: MarkConversationRead

    /** Behind the Reply action on a conversation notification (step 1.4f). */
    val replyToConversation: ReplyToConversation

    /** Asked before a Reply is sent: new content needs the phone unlocked while the app lock is on (ADR-0049). */
    val refuseComposeWhileLocked: RefuseComposeWhileLocked

    /**
     * Behind the Copy OTP action (FR-S4, TC-RX-07): puts [code] on the clipboard,
     * marked sensitive. A method here and not a use case, because the clipboard is
     * a `Context` and `core:notifications` may not see `core:designsystem`, where
     * the one function that sets the sensitive flag lives (docs/03 §1).
     */
    suspend fun copyOtp(code: String)

    /** Behind the Retry action on a send-failure notification (step 1.4c). */
    val retrySend: RetrySend

    /** Behind Retry on a scheduled message that never reached the provider (step 2.6c). */
    val sendScheduledNow: SendScheduledNow

    /** Behind Discard on a scheduled message that did not go (step 2.6c). */
    val discardScheduled: DiscardScheduled

    /**
     * A scope that outlives one broadcast. A receiver's own lifetime ends when
     * `onReceive` returns, so work launched on anything shorter is cancelled
     * halfway. docs/02 §5 specifies an application-scoped `CoroutineScope` with
     * a `SupervisorJob`, which is also what keeps one failed action from
     * cancelling the next one.
     */
    val applicationScope: CoroutineScope
}
