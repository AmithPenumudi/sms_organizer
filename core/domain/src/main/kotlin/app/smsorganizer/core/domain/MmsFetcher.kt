package app.smsorganizer.core.domain

import app.smsorganizer.core.model.MmsDownloadRequest

/**
 * Asks the platform to fetch a message waiting at the carrier (step 1.5d-ii).
 *
 * A port because the only implementation is Android's: `SmsManager`, a
 * `content://` uri for the PDU to be written into, and a `PendingIntent` for
 * the result -- none of which belongs in a pure-Kotlin module (docs/03 §3.1).
 * What is on this side of it is the decision of *whether* to ask, which is
 * [DownloadWaitingMms] and is the part worth testing.
 *
 * Not suspending, and nothing returned. The call hands the work to another
 * process and comes back at once; whether the fetch worked arrives later, as a
 * broadcast, or never. A `Boolean` here would be a claim about a transfer that
 * has not started yet.
 */
fun interface MmsFetcher {
    fun fetch(request: MmsDownloadRequest)

    /** Whether this device can fetch a picture message at all. A tablet with no MMS stack cannot (step 2.33). */
    fun canFetch(): Boolean = true
}
