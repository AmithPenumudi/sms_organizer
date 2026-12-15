package app.smsorganizer.core.telephony

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.net.toUri
import app.smsorganizer.core.model.IncomingMms
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * What the platform reports a download's outcome to (step 1.5c-iii).
 *
 * [MmsWapPushReceiver] asks for the fetch and returns; the message itself
 * arrives here, some seconds later, as a result code plus a PDU written into a
 * [MmsPduProvider] file. The two halves cannot be one receiver, because a
 * broadcast receiver's ~10 s is nowhere near a carrier fetch over mobile data.
 *
 * **Which download this is, is in the intent's data uri** --
 * `smsorganizer://mms-download/{subscriptionId}/{token}/{waitingId}` -- and not
 * only in extras, for the reason `SmsStatusReceiver` gives: `PendingIntent`
 * decides whether two intents are the same without looking at extras
 * (`Intent.filterEquals`), so two MMS arriving close together would be one
 * `PendingIntent` and the second would be written over the first.
 *
 * The third segment is the row [MmsWapPushReceiver] wrote for the waiting
 * message (step 1.5d-i), and the uri is the only place it can travel: a failed
 * download brings back no PDU, so there is no transaction id to find the row by
 * at the moment the row is most needed -- which is precisely when the fetch did
 * not work.
 *
 * Not exported. The only holder of the `PendingIntent` is the platform's own
 * MmsService, and a `PendingIntent` is sent with this app's identity.
 */
class MmsDownloadedReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val download = Download.from(intent.data)
        val host = context.applicationContext as? MmsReceiveHost
        if (download == null || host == null) {
            TelephonyLog.warn(
                TelephonyLog.RX,
                "MMS download result ignored (data=${intent.data}, host=${host != null})",
            )
            return
        }

        store(context, host, download, resultCode, intent)
    }

    /**
     * A function of its own so `onReceive` keeps one exit, which is what
     * detekt's `ReturnCount` allows here, and because the split is the honest
     * one: above is "is this broadcast ours", below is the work.
     *
     * `Exception` is caught whole, which `detekt.yml` allows at this kind of
     * boundary (docs/10 §3.7): the work runs on an application-scoped
     * `CoroutineScope`, so anything escaping it reaches the scope's handler and
     * takes the process down -- and a process that dies here stops receiving
     * every later message as well.
     */
    @Suppress("TooGenericExceptionCaught")
    private fun store(
        context: Context,
        host: MmsReceiveHost,
        download: Download,
        code: Int,
        intent: Intent,
    ) {
        val pendingResult = goAsync()
        host.applicationScope.launch {
            try {
                // Inside the launch and not before it: `onReceive` runs on the main thread, and reading the PDU
                // file and decoding it are work (a carrier's MMS is up to a megabyte), not a lookup.
                val message = context.downloadedPdu(download, code, intent)?.let { pdu -> messageIn(pdu, download) }
                if (message == null) {
                    // No message, so the row that stands for it is all the user
                    // has: mark it, and a screen can offer to try again
                    // (TC-MMS-03). With no row there is nothing to mark and the
                    // message is simply lost, which is what 1.5d-i exists to
                    // make rare.
                    download.waitingId?.let { host.recordMmsDownloadFailure(it) }
                } else {
                    host.processIncomingMms(message, replacing = download.waitingId)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                // Nothing left to do but say so. Android redelivers the result
                // if this receiver never finishes, and the insert is idempotent
                // on the carrier's own `Message-ID` for exactly that case.
                TelephonyLog.warn(TelephonyLog.RX, "could not store a downloaded MMS", failure)
            } finally {
                // Whatever happened: the PDU is the whole of somebody's message
                // sitting in the cache directory, and nothing reads it twice.
                context.discard(download)
                pendingResult?.finish()
            }
        }
    }

    /**
     * The bytes the platform wrote, or null when it is reporting a failure.
     *
     * The HTTP status is the one useful thing on a failed download, and it
     * arrives as a fill-in extra -- which is why the `PendingIntent` is mutable
     * (ADR-0008, and [downloadedIntent] below).
     */
    private fun Context.downloadedPdu(
        download: Download,
        code: Int,
        intent: Intent,
    ): ByteArray? {
        val pdu = contentResolver.readPdu(download.uri(this))
        if (code == Activity.RESULT_OK && pdu != null) return pdu

        TelephonyLog.warn(
            TelephonyLog.RX,
            "MMS download failed (code=$code, http=${intent.httpStatus()}, bytes=${pdu?.size ?: -1})",
        )
        return null
    }

    /**
     * The message in those bytes, or null when there is nothing storable in
     * them.
     *
     * Two ways to be null, and the codec logs the first itself (a PDU it cannot
     * read, by byte count and nothing else). The second is a message whose
     * `From` the carrier left for the network to fill in *and* a download with
     * no waiting row to take a sender from: an address is what a conversation is
     * asked for, so such a message has nowhere to go. With a row, it is not
     * refused at all -- the row's own sender stands in (step 1.5d-i).
     */
    private fun messageIn(
        pdu: ByteArray,
        download: Download,
    ): IncomingMms? {
        val mms = IncomingMmsFromPdu.parse(pdu, download.subscriptionId, receivedAt = System.currentTimeMillis())
        if (mms != null && mms.from == null && download.waitingId == null) {
            TelephonyLog.warn(TelephonyLog.RX, "downloaded MMS names no sender, and no waiting row to take one from")
            return null
        }
        return mms
    }

    /**
     * The bytes, or null when there is no file -- a download the platform
     * reported on without writing anything, which is what a failure looks like
     * from here.
     *
     * `IOException` is the expected answer and not an error: the file is
     * written by another process, so "it is not there" and "it could not be
     * opened" are the same thing to this caller.
     *
     * A file that exists and holds *nothing* is not treated specially, and a
     * mutation had to point that out: an emptiness check here cannot be told
     * apart from the codec's own refusal one line below, which answers null for
     * a PDU it cannot read and logs the byte count. Two checks for one fact is
     * one check too many.
     */
    private fun ContentResolver.readPdu(uri: Uri): ByteArray? =
        try {
            openInputStream(uri)?.use { it.readBytes() }
        } catch (unreadable: IOException) {
            TelephonyLog.warn(TelephonyLog.RX, "downloaded MMS could not be read back", unreadable)
            null
        }

    private fun Context.discard(download: Download) {
        contentResolver.delete(download.uri(this), null, null)
    }

    private fun Intent.httpStatus(): Int = getIntExtra(EXTRA_HTTP_STATUS, 0)

    /** Which download one broadcast is about. */
    private data class Download(
        val subscriptionId: Int,
        val token: String,
        /**
         * The waiting row this download was asked for, or null when there is
         * none -- a push that named no sender, or one that arrived before the
         * object graph existed (step 1.5d-i).
         */
        val waitingId: Long?,
    ) {
        fun uri(context: Context): Uri = MmsPduProvider.uriFor(context, token)

        companion object {
            fun from(data: Uri?): Download? {
                if (data?.scheme != SCHEME || data.authority != AUTHORITY) return null

                val subscriptionId = data.pathSegments.getOrNull(0)?.toIntOrNull()
                val token = data.pathSegments.getOrNull(1)
                return if (subscriptionId == null || token == null) {
                    null
                } else {
                    // A missing third segment is a download asked for without a
                    // row, not a malformed uri: there is nothing to complete,
                    // and the message itself is still worth storing.
                    Download(subscriptionId, token, data.pathSegments.getOrNull(2)?.toLongOrNull())
                }
            }
        }
    }

    companion object {
        /**
         * On the intent as well as its component, so the broadcast says what it
         * is. The component is what routes it.
         */
        const val ACTION_MMS_DOWNLOADED = "app.smsorganizer.action.MMS_DOWNLOADED"

        private const val SCHEME = "smsorganizer"
        private const val AUTHORITY = "mms-download"

        /** `SmsManager.EXTRA_MMS_HTTP_STATUS`, which is API 22 and public. */
        private const val EXTRA_HTTP_STATUS = "android.telephony.extra.MMS_HTTP_STATUS"

        /**
         * What the platform reports the download of [token] to.
         *
         * **Mutable**, which in this app needs a reason (ADR-0008): the HTTP
         * status of a failed fetch arrives as a *fill-in* extra, and a fill-in
         * on an immutable `PendingIntent` is dropped without a word -- so an
         * immutable one would turn every failure into a bare error code and
         * leave docs/08's "MMS never downloads" row with nothing to read. What
         * it opens up is narrow: action, data and component are all set, and a
         * fill-in can add extras but never redirect the intent.
         */
        fun downloadedIntent(
            context: Context,
            subscriptionId: Int,
            token: String,
            waitingId: Long? = null,
        ): PendingIntent {
            val uri = "$SCHEME://$AUTHORITY/$subscriptionId/$token" + waitingId?.let { "/$it" }.orEmpty()
            val intent =
                Intent(context, MmsDownloadedReceiver::class.java)
                    .setAction(ACTION_MMS_DOWNLOADED)
                    .setData(uri.toUri())

            return PendingIntent.getBroadcast(
                context,
                // One request code for every download, because it is not what
                // tells them apart: two `PendingIntent`s are the same only when
                // the request code *and* `Intent.filterEquals` agree, and the
                // data uri above differs per download. A number derived from
                // the uri as well would be a second copy of the same fact.
                0,
                intent,
                mutability() or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }

        /** Below API 31 a `PendingIntent` is mutable unless asked not to be. */
        private fun mutability(): Int =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
    }
}
