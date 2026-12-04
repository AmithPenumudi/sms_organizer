package app.smsorganizer.core.telephony

import android.app.Service
import android.content.Intent
import android.os.IBinder

/**
 * Third of the four required components (docs/02 §3.1). Android starts it when
 * the user picks a canned reply on the incoming-call screen (`RESPOND_VIA_MESSAGE`,
 * FR-M9); the reply has to be sent without any UI of ours appearing.
 *
 * Phase 1.1 stub. Actually sending through `SendMessage` is step 1.4, together
 * with the rest of the send path.
 *
 * `onBind` returns `null` on purpose: the system only ever starts this service,
 * it never binds to it, and returning a binder would expose an interface we do
 * not have.
 */
class HeadlessSmsSendService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        // No reply text and no recipient in the log: both are in the intent and
        // both are exactly what CLAUDE.md forbids logging.
        TelephonyLog.info(TelephonyLog.TX, "RESPOND_VIA_MESSAGE received; sending arrives in step 1.4")
        stopSelf(startId)
        return START_NOT_STICKY
    }
}
