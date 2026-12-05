package app.smsorganizer.core.telephony

import app.smsorganizer.core.domain.RecordSendStatus
import kotlinx.coroutines.CoroutineScope

/**
 * How [SmsStatusReceiver] reaches the object graph.
 *
 * The same inversion [SmsReceiveHost] explains: Android builds a manifest
 * receiver itself with no arguments, this module may depend on `core:model` and
 * `core:domain` and nothing else (docs/03 §1), so it declares what it needs and
 * `:app` implements it.
 */
interface SmsStatusHost {
    val recordSendStatus: RecordSendStatus

    /**
     * A scope that outlives one broadcast.
     *
     * A status report arrives long after the activity that sent the message has
     * gone, often into a process started for this broadcast alone, so the
     * provider write has to run on something that is not the receiver's own
     * lifetime (docs/02 §5).
     */
    val applicationScope: CoroutineScope
}
