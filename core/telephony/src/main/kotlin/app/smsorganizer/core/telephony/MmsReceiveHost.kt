package app.smsorganizer.core.telephony

import app.smsorganizer.core.domain.ProcessIncomingMms
import kotlinx.coroutines.CoroutineScope

/**
 * How [MmsDownloadedReceiver] reaches the object graph, for the reason
 * [SmsReceiveHost] gives: Android builds a manifest receiver itself, with no
 * arguments, and `core:telephony` may not name the composition root
 * (docs/03 §1).
 *
 * A separate interface from [SmsReceiveHost] rather than another property on
 * it. The two are reached by different receivers, and a receiver that casts the
 * `Application` to an interface it does not use is a cast that fails for a
 * reason nobody looking at it would guess -- which is exactly the failure
 * docs/08 §7 has a row for. `SmsOrganizerApp` implements both.
 */
interface MmsReceiveHost {
    val processIncomingMms: ProcessIncomingMms

    /**
     * A scope that outlives one broadcast, for the reason
     * [SmsReceiveHost.applicationScope] gives: three provider writes and a
     * classification do not finish before `onReceive` returns.
     */
    val applicationScope: CoroutineScope
}
