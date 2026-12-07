package app.smsorganizer.core.telephony

import app.smsorganizer.core.domain.ProcessIncomingMms
import app.smsorganizer.core.domain.RecordMmsDownloadFailure
import app.smsorganizer.core.domain.StoreMmsNotification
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
 *
 * Both MMS receivers reach it, which is why the three use cases are on one
 * interface: [MmsWapPushReceiver] stores the waiting row before asking for the
 * download (step 1.5d-i) and [MmsDownloadedReceiver] either completes it or
 * writes the failure on it. Splitting them would mean two casts to two
 * interfaces that only ever have one implementation between them.
 */
interface MmsReceiveHost {
    val storeMmsNotification: StoreMmsNotification

    val processIncomingMms: ProcessIncomingMms

    val recordMmsDownloadFailure: RecordMmsDownloadFailure

    /**
     * A scope that outlives one broadcast, for the reason
     * [SmsReceiveHost.applicationScope] gives: three provider writes and a
     * classification do not finish before `onReceive` returns.
     */
    val applicationScope: CoroutineScope
}
