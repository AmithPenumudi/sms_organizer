package app.smsorganizer.core.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

/**
 * Second of the four required components (docs/02 §3.1): the MMS notification
 * arrives as a WAP push, and only the default SMS app receives it.
 *
 * Phase 1.1 stub. Parsing the notification PDU, fetching the message with
 * `SmsManager.downloadMultimediaMessage` and persisting it is step 1.5, which
 * docs/06 flags as the highest-risk part of phase 1.
 *
 * `goAsync()` for the same reason as [SmsDeliverReceiver].
 */
class MmsWapPushReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return

        val pendingResult = goAsync()
        try {
            // The MIME type, not the payload: an MMS notification carries the
            // sender and subject, which never reach the log (CLAUDE.md).
            TelephonyLog.info(
                TelephonyLog.RX,
                "WAP_PUSH_DELIVER received (type=${intent.type}); download arrives in step 1.5",
            )
        } finally {
            pendingResult.finish()
        }
    }
}
