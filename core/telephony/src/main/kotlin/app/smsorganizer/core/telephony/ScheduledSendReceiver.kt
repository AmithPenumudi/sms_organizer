package app.smsorganizer.core.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * The alarm of one scheduled message going off (FR-M21, step 2.6, ADR-0024). Not exported: the only thing that can
 * reach it is the `PendingIntent` this app armed, which the system delivers without the receiver being reachable by
 * anything else.
 *
 * It only finds out *which* message and hands over: what a fire does, and every case it refuses to, is
 * `FireScheduledMessage`'s. `goAsync()` keeps the work alive for the seconds a send takes, as the SMS receiver does,
 * and anything that escapes is caught here because the scope's handler would take the process down.
 */
class ScheduledSendReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != AlarmManagerScheduler.ACTION_FIRE) return

        val id = intent.data?.host?.toLongOrNull()
        val host = context.applicationContext as? ScheduledSendHost
        if (id == null || host == null) {
            TelephonyLog.warn(TelephonyLog.RX, "scheduled-send alarm with no message or no host")
            return
        }

        val pendingResult = goAsync()
        host.applicationScope.launch {
            try {
                host.fireScheduledMessage(id)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (
                @Suppress("TooGenericExceptionCaught") failure: Exception,
            ) {
                TelephonyLog.warn(TelephonyLog.RX, "a scheduled message could not be fired", failure)
            } finally {
                pendingResult?.finish()
            }
        }
    }
}
