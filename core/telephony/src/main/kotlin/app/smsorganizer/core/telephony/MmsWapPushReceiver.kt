package app.smsorganizer.core.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import app.smsorganizer.core.model.IncomingMmsNotification
import app.smsorganizer.core.model.StoredMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Second of the four required components (docs/02 §3.1): an MMS arrives as a
 * WAP push, and only the default SMS app is given it.
 *
 * The push is **not the message**. It is an `M-Notification.ind` saying that
 * something is waiting at the carrier and where to fetch it from
 * ([MmsNotification]), and fetching it is a network round trip that a broadcast
 * receiver's ~10 s cannot hold open. So this receiver does two things -- write
 * the row that stands for the waiting message, and ask the platform to fetch it
 * -- and the message itself arrives at [MmsDownloadedReceiver].
 *
 * **The row comes first** (step 1.5d-i). It is what makes a fetch that never
 * happens visible: a bold thread the user can open and, from 1.5d-ii, a button
 * to ask again. A failure to write it is not a reason to skip the download,
 * because the message matters more than the row -- so the order is "store if we
 * can, fetch regardless".
 *
 * That write is why this receiver now needs `goAsync()`, which 1.5c-iii's
 * version did not: a provider insert with a thread lookup in front of it is not
 * something to do on the main thread and not something that finishes before
 * `onReceive` returns. The download itself still needs nothing of ours -- the
 * platform keeps *itself* alive for that.
 */
class MmsWapPushReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return

        download(context, intent)
    }

    /**
     * A function of its own so `onReceive` keeps one exit, which is what
     * detekt's `ReturnCount` allows.
     *
     * One clock reading for the whole push, used to resolve the carrier's
     * relative expiry and to date the row: two readings would disagree by
     * milliseconds and make the row's own `exp` arithmetic unreproducible.
     */
    private fun download(
        context: Context,
        intent: Intent,
    ) {
        val receivedAt = System.currentTimeMillis()
        val notification = notificationOn(intent, receivedAt) ?: return
        val subscriptionId = SubscriptionFromIntent.of(intent)
        val host = context.applicationContext as? MmsReceiveHost
        val waiting = notification.toStore(subscriptionId, receivedAt)

        if (host == null || waiting == null) {
            // Either no object graph to store through, or a push that names
            // nobody -- and with no sender there is nothing to ask
            // `getOrCreateThreadId` for, so there is no row to write. Fetching is
            // still worth it: a retrieve-conf usually names its own sender, and
            // this is 1.5c-iii's behaviour unchanged.
            TelephonyLog.warn(
                TelephonyLog.RX,
                "waiting MMS not stored (host=${host != null}, sender=${waiting != null})",
            )
            ask(context, notification, subscriptionId, waitingId = null)
        } else {
            storeThenAsk(context, host, notification, waiting, subscriptionId)
        }
    }

    /**
     * The row, then the download -- and the download only when there is one to
     * make.
     *
     * A push the phone has already seen is the ordinary redelivery case: Android
     * resends `WAP_PUSH_DELIVER` when a receiver dies mid-work, and asking twice
     * would spend the user's mobile data twice on one photo. The exception is a
     * row whose last attempt failed: then a second push is the one chance to try
     * again without the user having to.
     */
    private fun storeThenAsk(
        context: Context,
        host: MmsReceiveHost,
        notification: MmsNotification,
        waiting: IncomingMmsNotification,
        subscriptionId: Int,
    ) {
        val pendingResult = goAsync()
        host.applicationScope.launch {
            try {
                val stored = store(host, waiting)
                val askFor = stored == null || stored.isNew || stored.message.waiting?.failed == true
                if (askFor) {
                    ask(context, notification, subscriptionId, waitingId = stored?.message?.id)
                } else {
                    TelephonyLog.info(TelephonyLog.RX, "MMS already in hand; not fetching it twice")
                }
            } finally {
                pendingResult?.finish()
            }
        }
    }

    /**
     * @return null where the row could not be written, which the caller treats
     *   as a reason to fetch anyway rather than as a failure.
     *
     * `Exception` is caught whole, which `detekt.yml` allows at this kind of
     * boundary (docs/10 §3.7): this runs on an application-scoped
     * `CoroutineScope`, so anything escaping it reaches the scope's handler and
     * takes the process down -- and a process that dies here stops receiving
     * every later message as well.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun store(
        host: MmsReceiveHost,
        waiting: IncomingMmsNotification,
    ): StoredMessage? =
        try {
            host.storeMmsNotification(waiting)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            TelephonyLog.warn(TelephonyLog.RX, "could not store a waiting MMS", failure)
            null
        }

    /** The waiting message this push describes, or null if there is none to fetch. */
    private fun notificationOn(
        intent: Intent,
        receivedAt: Long,
    ): MmsNotification? {
        val pdu = intent.getByteArrayExtra(EXTRA_PDU)
        if (pdu == null) {
            TelephonyLog.warn(TelephonyLog.RX, "WAP_PUSH_DELIVER carried no PDU (type=${intent.type})")
            return null
        }

        // A PDU the codec cannot read is null, and it has already logged the
        // byte count -- never the bytes, which hold the sender and the subject
        // (CLAUDE.md).
        return MmsNotificationParser.parse(pdu, receivedAt)?.let(::forTheUser)
    }

    /**
     * Null for machine traffic. The spec's "auto" class is how a carrier pushes
     * its own content, and a phone is not meant to tell the user about one --
     * dropped here rather than after the download, because fetching it would
     * spend the user's mobile data on something thrown away, and before the row
     * is written, because a row is a thing the user would see.
     *
     * Only "auto". An advertisement is a message somebody chose to send, and
     * which tab it lands in is the classifier's decision (docs/05).
     */
    private fun forTheUser(notification: MmsNotification): MmsNotification? {
        if (notification.isAutomatic) {
            TelephonyLog.info(TelephonyLog.RX, "automatic MMS ignored (${notification.sizeBytes} bytes)")
            return null
        }
        return notification
    }

    /**
     * The push as the data layer takes it, or null where it names no sender.
     *
     * [MmsNotification] allows a null `From` because the PDU does; the stored
     * row cannot, because an MMS row carries no address of its own and the
     * conversation has to be asked for by one (docs/04 §2). The two types differ
     * in exactly that field, which is the reason there are two of them.
     */
    private fun MmsNotification.toStore(
        subscriptionId: Int,
        receivedAt: Long,
    ): IncomingMmsNotification? =
        from?.let { sender ->
            IncomingMmsNotification(
                from = sender,
                subject = subject,
                contentLocation = contentLocation,
                transactionId = transactionId,
                sizeBytes = sizeBytes,
                expiresAt = expiresAt,
                receivedAt = receivedAt,
                subscriptionId = subscriptionId,
            )
        }

    /**
     * The subscription is carried through the download because the downloaded
     * PDU does not say which SIM fetched it, and a message belongs to that
     * SIM's conversation (docs/04 §2).
     *
     * The size is logged and not acted on. It is a hint from the carrier, and
     * refusing a large message on the strength of it is a decision for 1.5d-ii,
     * where there is a button to leave the message behind.
     */
    private fun ask(
        context: Context,
        notification: MmsNotification,
        subscriptionId: Int,
        waitingId: Long?,
    ) {
        val token = MmsPduProvider.newToken()
        TelephonyLog.info(
            TelephonyLog.RX,
            "MMS download requested (${notification.sizeBytes} bytes, sub=$subscriptionId, row=$waitingId)",
        )
        MmsDownload(context).request(
            contentLocation = notification.contentLocation,
            // The same token on both: where the PDU is written, and what the
            // result says it is about. A result naming a file nothing wrote is
            // a message fetched, paid for and never read.
            destination = MmsPduProvider.uriFor(context, token),
            subscriptionId = subscriptionId,
            result = MmsDownloadedReceiver.downloadedIntent(context, subscriptionId, token, waitingId),
        )
    }

    private companion object {
        /** Where the platform puts the notification-ind's bytes. */
        const val EXTRA_PDU = "data"
    }
}
