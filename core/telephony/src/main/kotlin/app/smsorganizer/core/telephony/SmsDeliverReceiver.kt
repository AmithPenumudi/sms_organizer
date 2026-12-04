package app.smsorganizer.core.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

/**
 * First of the four components Android requires before it offers this app as the
 * default SMS app (docs/02 §3.1). Only the default SMS app ever receives
 * `SMS_DELIVER`, and it receives it instead of -- not as well as -- the system's
 * own handler, so from the moment the role is granted this receiver is the only
 * thing standing between an incoming message and losing it (docs/10 §1.3).
 *
 * Phase 1.1 stub: it logs and finishes. Turning PDUs into a message, writing it
 * to the Telephony provider, de-duplicating a redelivery and classifying it is
 * step 1.3 (docs/06), and the order of those steps is fixed by docs/02 §4.1
 * (write first, classify second).
 *
 * It already takes `goAsync()`, because that is the part the stub exists to get
 * right: the real work has to run off the main thread inside the ~10 s the
 * broadcast allows (docs/10 §1.6), and the receiver's shape must not change when
 * step 1.3 fills it in.
 */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return

        val pendingResult = goAsync()
        try {
            TelephonyLog.info(TelephonyLog.RX, "SMS_DELIVER received; storing arrives in step 1.3")
        } finally {
            pendingResult.finish()
        }
    }
}
