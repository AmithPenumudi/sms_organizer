package app.smsorganizer.core.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * First of the four components Android requires before it offers this app as the
 * default SMS app (docs/02 §3.1). Only the default SMS app ever receives
 * `SMS_DELIVER`, and it receives it instead of -- not as well as -- the system's
 * own handler, so from the moment the role is granted this receiver is the only
 * thing standing between an incoming message and losing it (docs/10 §1.3).
 *
 * `SMS_DELIVER` and not `SMS_RECEIVED`: the latter goes to every app that asks
 * for it, so acting on both would store and notify every message twice.
 *
 * The order of what happens next is fixed by docs/02 §4.1 and lives in
 * `ProcessIncomingSms`: write first, classify second. This receiver's own job is
 * only to turn PDUs into one message and to stay alive while that runs.
 */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return

        deliver(context, intent)
    }

    /**
     * Everything that happens once the action is the right one. A function of
     * its own because `onReceive` would otherwise hold three exits, one more
     * than detekt's `ReturnCount` allows -- and the split is the honest
     * one anyway: above is "is this broadcast ours", below is the work.
     *
     * `Exception` is caught whole, which `detekt.yml` allows at exactly this
     * kind of boundary (docs/10 §3.7): the work runs on an application-scoped
     * `CoroutineScope`, so anything escaping it reaches the scope's handler and
     * takes the process down -- and a process that dies here stops receiving
     * every later message too, which is the worst failure this app has.
     * `CancellationException` is rethrown, because swallowing it breaks
     * cancellation rather than reporting a failure.
     */
    @Suppress("TooGenericExceptionCaught")
    private fun deliver(
        context: Context,
        intent: Intent,
    ) {
        val host = context.applicationContext as? SmsReceiveHost
        if (host == null) {
            TelephonyLog.warn(TelephonyLog.RX, "SMS_DELIVER with no host application")
            return
        }

        val sms = IncomingSmsFromIntent.parse(intent, receivedAt = System.currentTimeMillis())
        if (sms == null) {
            TelephonyLog.warn(TelephonyLog.RX, "SMS_DELIVER carried no message")
            return
        }

        // ~10 s, which the whole of insert + classify + notify fits inside many
        // times over (docs/02 §4.1). Without it the work can be killed the
        // moment this method returns.
        val pendingResult = goAsync()
        host.applicationScope.launch {
            try {
                host.processIncomingSms(sms)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                // Nothing left to do but say so: the message could not be
                // stored, so there is no row to fall back to and nothing to
                // notify about. Android will redeliver if this receiver never
                // finishes, and the insert is idempotent for exactly that case.
                TelephonyLog.warn(TelephonyLog.RX, "could not store a received message", failure)
            } finally {
                pendingResult?.finish()
            }
        }
    }
}
