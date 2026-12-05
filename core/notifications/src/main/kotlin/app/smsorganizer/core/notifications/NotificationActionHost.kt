package app.smsorganizer.core.notifications

import app.smsorganizer.core.domain.MarkConversationRead
import app.smsorganizer.core.domain.ReplyToConversation
import app.smsorganizer.core.domain.RetrySend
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

    /** Behind the Retry action on a send-failure notification (step 1.4c). */
    val retrySend: RetrySend

    /**
     * A scope that outlives one broadcast. A receiver's own lifetime ends when
     * `onReceive` returns, so work launched on anything shorter is cancelled
     * halfway. docs/02 §5 specifies an application-scoped `CoroutineScope` with
     * a `SupervisorJob`, which is also what keeps one failed action from
     * cancelling the next one.
     */
    val applicationScope: CoroutineScope
}
