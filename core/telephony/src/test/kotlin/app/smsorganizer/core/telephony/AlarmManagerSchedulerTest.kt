package app.smsorganizer.core.telephony

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager

/**
 * One alarm per scheduled message, exact when the user has allowed it and inexact when not (step 2.6a, ADR-0024),
 * through Robolectric's real `AlarmManager` shadow.
 *
 * What a shadow cannot say is what the platform does with a grant revoked between the check and the call: the
 * `SecurityException` fallback is a device row (2.6-a).
 */
@RunWith(RobolectricTestRunner::class)
class AlarmManagerSchedulerTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val alarmManager = context.getSystemService(AlarmManager::class.java)
    private val scheduler = AlarmManagerScheduler(context)

    private val alarms get() = shadowOf(alarmManager).scheduledAlarms

    @Test
    fun `an alarm is set for the time asked, in absolute wall-clock time, and fires while idle`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)

        scheduler.arm(7, FIRE_AT)

        val alarm = alarms.single()
        assertThat(alarm.triggerAtMs).isEqualTo(FIRE_AT)
        assertThat(alarm.getType()).isEqualTo(AlarmManager.RTC_WAKEUP)
        assertThat(alarm.isAllowWhileIdle).isTrue()
        // Exact: a window of zero, which is what `setExactAndAllowWhileIdle` asks for.
        assertThat(alarm.windowLengthMs).isEqualTo(0L)
    }

    @Test
    fun `the inexact fallback also wakes the phone and fires while idle, and is not exact`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)

        scheduler.arm(7, FIRE_AT)

        val alarm = alarms.single()
        assertThat(alarm.triggerAtMs).isEqualTo(FIRE_AT)
        assertThat(alarm.getType()).isEqualTo(AlarmManager.RTC_WAKEUP)
        assertThat(alarm.isAllowWhileIdle).isTrue()
        assertThat(alarm.windowLengthMs).isNotEqualTo(0L)
    }

    @Test
    fun `with exact alarms allowed it says so, and without them it says it fell back`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        assertThat(scheduler.canScheduleExact()).isTrue()
        assertThat(scheduler.arm(1, FIRE_AT)).isTrue()

        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        assertThat(scheduler.canScheduleExact()).isFalse()
        assertThat(scheduler.arm(2, FIRE_AT)).isFalse()
        // Still armed: the message is not refused because the grant is missing.
        assertThat(alarms).hasSize(2)
    }

    @Test
    fun `arming the same message again replaces its alarm, and two messages are two alarms`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)

        scheduler.arm(1, FIRE_AT)
        scheduler.arm(1, FIRE_AT + 60_000)
        scheduler.arm(2, FIRE_AT + 120_000)

        assertThat(alarms.map { it.triggerAtMs }).containsExactly(FIRE_AT + 60_000, FIRE_AT + 120_000)
    }

    @Test
    fun `cancelling takes that message's alarm down and no other`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        scheduler.arm(1, FIRE_AT)
        scheduler.arm(2, FIRE_AT + 60_000)

        scheduler.cancel(1)

        assertThat(alarms.map { it.triggerAtMs }).containsExactly(FIRE_AT + 60_000)
    }

    @Test
    fun `cancelling a message with no alarm is not an error`() {
        scheduler.cancel(99)

        assertThat(alarms).isEmpty()
    }

    // Robolectric exposes the alarm's PendingIntent only as a (deprecated) field; there is nothing else to read.
    @Suppress("DEPRECATION")
    @Test
    fun `the alarm goes to this app's own receiver and names the message`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)

        scheduler.arm(7, FIRE_AT)

        val shadow = shadowOf(alarms.single().operation)
        assertThat(shadow.isBroadcastIntent).isTrue()
        val intent = shadow.savedIntent
        assertThat(intent.component?.className).isEqualTo(ScheduledSendReceiver::class.java.name)
        assertThat(intent.action).isEqualTo(AlarmManagerScheduler.ACTION_FIRE)
        assertThat(intent.data?.host).isEqualTo("7")
    }

    private companion object {
        const val FIRE_AT = 1_800_000_000_000L
    }
}
