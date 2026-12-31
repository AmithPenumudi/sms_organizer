package app.smsorganizer.core.telephony

import android.content.Context
import app.smsorganizer.core.domain.MmsFetcher
import app.smsorganizer.core.model.MmsDownloadRequest

/**
 * [MmsFetcher] over Android's own MMS stack (step 1.5d-ii).
 *
 * Everything a download needs besides the carrier's url, in one place: a fresh
 * [MmsPduProvider] token for the PDU to be written into, the result
 * `PendingIntent` that says which SIM, which file and which row it is about,
 * and [MmsDownload] to make the call on the right subscription.
 *
 * It exists because there are now two callers -- the WAP push that arrives on
 * its own, and the button on a waiting bubble -- and a second copy of that
 * assembly is how the token in the destination and the token in the result stop
 * agreeing with each other. A result naming a file nothing wrote is a message
 * fetched, paid for and never read.
 */
class PlatformMmsFetcher(
    private val context: Context,
) : MmsFetcher {
    override fun canFetch(): Boolean = MmsDownload(context).isSupported()

    override fun fetch(request: MmsDownloadRequest) {
        fetch(
            contentLocation = request.contentLocation,
            subscriptionId = request.subscriptionId,
            waitingId = request.messageId,
        )
    }

    /**
     * The push receiver's entry, where there may be no row.
     *
     * [MmsDownloadRequest] is read out of a waiting row and so always names
     * one; a push that named no sender has no conversation to be threaded into
     * and therefore no row, and is still worth fetching because a retrieve-conf
     * usually names its own sender (step 1.5d-i).
     *
     * @param waitingId the row the result will complete or fail, or null where
     *   there is none to name.
     */
    fun fetch(
        contentLocation: String,
        subscriptionId: Int,
        waitingId: Long?,
    ) {
        val token = MmsPduProvider.newToken()
        TelephonyLog.info(TelephonyLog.RX, "MMS download requested (sub=$subscriptionId, row=$waitingId)")
        MmsDownload(context).request(
            contentLocation = contentLocation,
            // The same token on both: where the PDU is written, and what the
            // result says it is about.
            destination = MmsPduProvider.uriFor(context, token),
            subscriptionId = subscriptionId,
            result = MmsDownloadedReceiver.downloadedIntent(context, subscriptionId, token, waitingId),
        )
    }
}
