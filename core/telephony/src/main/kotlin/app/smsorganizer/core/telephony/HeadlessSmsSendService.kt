package app.smsorganizer.core.telephony

import android.app.Service
import android.content.Intent
import android.os.IBinder
import app.smsorganizer.core.model.Message
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Third of the four required components (docs/02 §3.1). Android starts it when
 * the user picks a canned reply on the incoming-call screen
 * (`RESPOND_VIA_MESSAGE`, FR-M9); the reply has to be sent without any UI of
 * ours appearing.
 *
 * It does the same three things `SendMessage` does for the composer -- validate,
 * store, send -- through the same use case, so a quick reply ends up in the
 * thread, in the outbox, and reported on by the same status receiver as any
 * other message. Nothing about it is a special case below this file.
 *
 * `onBind` returns `null` on purpose: the system only ever starts this service,
 * it never binds to it, and returning a binder would expose an interface we do
 * not have.
 */
class HeadlessSmsSendService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * `START_NOT_STICKY`: a quick reply is worth sending now or not at all.
     * Restarting this service later, with Android's own null intent, would have
     * nothing to send -- and a reply arriving minutes after the call it answered
     * is worse than none.
     */
    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        send(intent, startId)
        return START_NOT_STICKY
    }

    /**
     * A function of its own so that every path through it stops the service,
     * which is the thing that must not be forgotten: Android keeps the process
     * alive for a started service, so a start that never stops leaks the process
     * for as long as the user's phone will hold it.
     *
     * `Exception` is caught whole, which `detekt.yml` allows at this kind of
     * boundary (docs/10 §3.7): the send runs on an application-scoped
     * `CoroutineScope`, so anything escaping reaches that scope's handler and
     * takes the process down -- and this process is also the one receiving the
     * user's messages. `SendMessage` has already marked the row failed by the
     * time it rethrows, which is what the user sees in the thread; there is no
     * UI here to tell them anything.
     */
    @Suppress("TooGenericExceptionCaught")
    private fun send(
        intent: Intent?,
        startId: Int,
    ) {
        val host = applicationContext as? SmsSendHost
        if (host == null) {
            TelephonyLog.warn(TelephonyLog.TX, "RESPOND_VIA_MESSAGE with no host application")
            stopSelf(startId)
            return
        }

        val request = ComposeRequestFromIntent.parse(intent)
        if (request == null) {
            // Neither a recipient nor any text. Nothing to send and nothing to
            // show -- the words would be the user's quick reply and the number
            // theirs, so neither is logged (CLAUDE.md).
            TelephonyLog.warn(TelephonyLog.TX, "RESPOND_VIA_MESSAGE carried nothing to send")
            stopSelf(startId)
            return
        }

        host.applicationScope.launch {
            try {
                // No SIM: a call screen has no picker, and the intent names no
                // subscription, so the platform's own default is the only
                // honest answer (`Message.UNKNOWN_SUBSCRIPTION`). Choosing one
                // ourselves would bill the user for a SIM they did not pick.
                host.sendMessage(
                    address = request.address,
                    body = request.body,
                    subscriptionId = Message.UNKNOWN_SUBSCRIPTION,
                )
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                TelephonyLog.warn(TelephonyLog.TX, "could not send a quick reply", failure)
            } finally {
                // Here, not after `launch`: stopping while the binder call to
                // the radio is still in flight invites Android to reclaim the
                // process with the message written and never handed over.
                stopSelf(startId)
            }
        }
    }
}
