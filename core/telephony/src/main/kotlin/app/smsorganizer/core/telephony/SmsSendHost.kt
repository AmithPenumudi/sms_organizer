package app.smsorganizer.core.telephony

import app.smsorganizer.core.domain.RefuseComposeWhileLocked
import app.smsorganizer.core.domain.SendMessage
import kotlinx.coroutines.CoroutineScope

/**
 * How [HeadlessSmsSendService] reaches the object graph.
 *
 * The same inversion [SmsReceiveHost] and [SmsStatusHost] explain: Android
 * builds the component itself with no arguments, this module may depend on
 * `core:model` and `core:domain` and nothing else (docs/03 §1), so it declares
 * what it needs and `:app` implements it.
 */
interface SmsSendHost {
    val sendMessage: SendMessage

    /** Asked before the quick reply is sent: new content needs the phone unlocked while the app lock is on (ADR-0049). */
    val refuseComposeWhileLocked: RefuseComposeWhileLocked

    /**
     * A scope that outlives one start of the service.
     *
     * A quick reply is sent into a process Android may have started for it
     * alone, and `onStartCommand` returns long before the provider write and the
     * binder call to the radio have finished (docs/02 §5).
     */
    val applicationScope: CoroutineScope
}
