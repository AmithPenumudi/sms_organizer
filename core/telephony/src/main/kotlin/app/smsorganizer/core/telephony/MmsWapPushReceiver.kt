package app.smsorganizer.core.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

/**
 * Second of the four required components (docs/02 §3.1): an MMS arrives as a
 * WAP push, and only the default SMS app is given it.
 *
 * The push is **not the message**. It is an `M-Notification.ind` saying that
 * something is waiting at the carrier and where to fetch it from
 * (`MmsNotification`), and fetching it is a network round trip that a broadcast
 * receiver's ~10 s cannot hold open. So this receiver does one thing -- ask the
 * platform to fetch it -- and the message itself arrives at
 * [MmsDownloadedReceiver].
 *
 * No `goAsync` here, unlike [SmsDeliverReceiver]: everything this does is
 * synchronous and takes microseconds. The asynchronous part is the download,
 * and the platform keeps *itself* alive for that.
 *
 * What this step does **not** do is write a row for the waiting message. AOSP
 * stores the notification as a message of its own so that a download which
 * cannot happen yet -- mobile data off -- can be retried from the thread. That
 * is "Tap to download", TC-MMS-03, and step 1.5d: until then a push whose
 * download fails is a message the user never learns about, which is the
 * behaviour 1.5d exists to fix.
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
     */
    private fun download(
        context: Context,
        intent: Intent,
    ) {
        val notification = notificationOn(intent) ?: return

        ask(context, notification, SubscriptionFromIntent.of(intent))
    }

    /** The waiting message this push describes, or null if there is none to fetch. */
    private fun notificationOn(intent: Intent): MmsNotification? {
        val pdu = intent.getByteArrayExtra(EXTRA_PDU)
        if (pdu == null) {
            TelephonyLog.warn(TelephonyLog.RX, "WAP_PUSH_DELIVER carried no PDU (type=${intent.type})")
            return null
        }

        // A PDU the codec cannot read is null, and it has already logged the
        // byte count -- never the bytes, which hold the sender and the subject
        // (CLAUDE.md).
        return MmsNotificationParser.parse(pdu, receivedAt = System.currentTimeMillis())?.let(::forTheUser)
    }

    /**
     * Null for machine traffic. The spec's "auto" class is how a carrier pushes
     * its own content, and a phone is not meant to tell the user about one --
     * dropped here rather than after the download, because fetching it would
     * spend the user's mobile data on something thrown away.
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
     * The subscription is carried through the download because the downloaded
     * PDU does not say which SIM fetched it, and a message belongs to that
     * SIM's conversation (docs/04 §2).
     *
     * The size is logged and not acted on. It is a hint from the carrier, and
     * refusing a large message on the strength of it is a decision for 1.5d,
     * where there is a row to leave the message in and a way to ask the user.
     */
    private fun ask(
        context: Context,
        notification: MmsNotification,
        subscriptionId: Int,
    ) {
        val token = MmsPduProvider.newToken()
        TelephonyLog.info(
            TelephonyLog.RX,
            "MMS download requested (${notification.sizeBytes} bytes, sub=$subscriptionId)",
        )
        MmsDownload(context).request(
            contentLocation = notification.contentLocation,
            // The same token on both: where the PDU is written, and what the
            // result says it is about. A result naming a file nothing wrote is
            // a message fetched, paid for and never read.
            destination = MmsPduProvider.uriFor(context, token),
            subscriptionId = subscriptionId,
            result = MmsDownloadedReceiver.downloadedIntent(context, subscriptionId, token),
        )
    }

    private companion object {
        /** Where the platform puts the notification-ind's bytes. */
        const val EXTRA_PDU = "data"
    }
}
