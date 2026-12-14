package app.smsorganizer.core.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Puts every scheduled message back on the clock when something that forgets alarms has happened (FR-M21, step 2.6,
 * ADR-0024): the phone booted, this app was updated (an update clears its alarms), or the user granted or revoked
 * exact alarms (a grant turns the inexact fallback into an exact one). **Each is a broadcast and none is a poll**
 * (NFR-5), and `RearmScheduledMessages` is idempotent.
 *
 * `RECEIVE_BOOT_COMPLETED` was already in the manifest for WorkManager; the other two actions need no permission.
 * Not exported: all three are protected broadcasts only the system sends.
 */
class ScheduledRearmReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action !in ACTIONS) return

        val host = context.applicationContext as? ScheduledSendHost
        if (host == null) {
            TelephonyLog.warn(TelephonyLog.RX, "re-arm broadcast with no host application")
            return
        }

        val pendingResult = goAsync()
        host.applicationScope.launch {
            try {
                host.rearmScheduledMessages()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (
                @Suppress("TooGenericExceptionCaught") failure: Exception,
            ) {
                TelephonyLog.warn(TelephonyLog.RX, "could not re-arm the scheduled messages", failure)
            } finally {
                pendingResult?.finish()
            }
        }
    }

    companion object {
        /**
         * `AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED`, which is API 31 and this app's
         * floor is 26: the string is the same on every version and the broadcast is simply never sent below 31.
         * A test asserts they match.
         */
        const val ACTION_EXACT_ALARM_PERMISSION_CHANGED =
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"

        val ACTIONS =
            setOf(
                Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_MY_PACKAGE_REPLACED,
                ACTION_EXACT_ALARM_PERMISSION_CHANGED,
            )
    }
}
