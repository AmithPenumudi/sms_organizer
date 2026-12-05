package app.smsorganizer.core.telephony

import app.smsorganizer.core.domain.ProcessIncomingSms
import kotlinx.coroutines.CoroutineScope

/**
 * How [SmsDeliverReceiver] reaches the object graph.
 *
 * Android builds a manifest receiver itself, with no arguments, so it cannot be
 * handed its dependencies; receivers in this app reach the container through the
 * `Application` (docs/03 §3.2). This one cannot cast to `SmsOrganizerApp` to do
 * it: `core:telephony` may depend on `core:model` and `core:domain` and nothing
 * else (docs/03 §1), and the composition root is downstream of here.
 *
 * So the dependency is inverted, the same way `core:notifications` does it for
 * its action receiver: this module declares what it needs and `:app` implements
 * it. What crosses the boundary is a use case, which is also what keeps the
 * container's repositories private.
 */
interface SmsReceiveHost {
    val processIncomingSms: ProcessIncomingSms

    /**
     * A scope that outlives one broadcast.
     *
     * `onReceive` returns long before the provider write and the classification
     * have finished, so work launched on anything tied to the receiver would be
     * cancelled halfway and the message lost. docs/02 §5 specifies an
     * application-scoped `CoroutineScope` with a `SupervisorJob`, which is also
     * what stops one failed message from cancelling the next one.
     */
    val applicationScope: CoroutineScope
}
