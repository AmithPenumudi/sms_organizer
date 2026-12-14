package app.smsorganizer.core.telephony

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import app.smsorganizer.core.domain.AlarmScheduler

/**
 * [AlarmScheduler] over `AlarmManager` (step 2.6, ADR-0024): one alarm per scheduled message, **exact when the user
 * has allowed exact alarms and inexact when not**, which the picker says in words (step 2.6b).
 *
 * The alarm is an explicit broadcast to [ScheduledSendReceiver], identified by the row id in both the request code and
 * the data uri, so arming the same id again **replaces** it and cancelling finds it. Absolute `RTC_WAKEUP` time, so a
 * clock or timezone change needs no handling. Both kinds are allowed while idle: a message due in Doze still fires.
 *
 * A grant revoked between the check and the call throws `SecurityException`; that is caught and the inexact alarm is
 * set instead, so the message is armed either way.
 */
class AlarmManagerScheduler(
    private val context: Context,
) : AlarmScheduler {
    private val alarmManager: AlarmManager = context.getSystemService(AlarmManager::class.java)

    override fun canScheduleExact(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()

    // `SCHEDULE_EXACT_ALARM` is declared in `:app`'s manifest, which lint does not see from this module (ADR-0024); the
    // call is guarded by `canScheduleExactAlarms()` and a `SecurityException` falls back to the inexact alarm.
    @SuppressLint("MissingPermission")
    override fun arm(
        id: Long,
        fireAt: Long,
    ): Boolean {
        val pending = pendingIntent(id, create = true) ?: error("no PendingIntent for alarm $id")
        if (canScheduleExact()) {
            try {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fireAt, pending)
                return true
            } catch (revoked: SecurityException) {
                TelephonyLog.warn(TelephonyLog.RX, "exact alarm refused; using the inexact one", revoked)
            }
        }
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fireAt, pending)
        return false
    }

    override fun cancel(id: Long) {
        pendingIntent(id, create = false)?.let {
            alarmManager.cancel(it)
            it.cancel()
        }
    }

    private fun pendingIntent(
        id: Long,
        create: Boolean,
    ): PendingIntent? =
        PendingIntent.getBroadcast(
            context,
            id.toInt(),
            fireIntent(context, id),
            PendingIntent.FLAG_IMMUTABLE or
                if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE,
        )

    companion object {
        const val ACTION_FIRE = "app.smsorganizer.action.FIRE_SCHEDULED_MESSAGE"

        /** The data uri names the row, so two ids are two different `PendingIntent`s whatever the request code does. */
        fun fireIntent(
            context: Context,
            id: Long,
        ): Intent =
            Intent(context, ScheduledSendReceiver::class.java)
                .setAction(ACTION_FIRE)
                .setData(
                    Uri
                        .Builder()
                        .scheme("sms-organizer-scheduled")
                        .authority(id.toString())
                        .build(),
                )
    }
}
