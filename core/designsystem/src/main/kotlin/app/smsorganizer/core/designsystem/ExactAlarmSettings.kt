package app.smsorganizer.core.designsystem

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log

/**
 * Opens the system page where the user allows this app to set exact alarms (FR-M21, ADR-0024). Without that, a
 * scheduled
 * message still goes, but within a few minutes of its time instead of at it, and the picker and the Scheduled screen
 * say so.
 *
 * **Nothing here asks for the permission**: `SCHEDULE_EXACT_ALARM` is not a runtime prompt but a special-access
 * switch the
 * user flips in Settings, so the most an app can do is take them to it. Below Android 12 there is no such page and
 * no such
 * need, which is why the callers only offer this when exact alarms are *not* allowed. Like [openInContactsApp], this
 * is an
 * effect with no result to read back: the Scheduled screen re-reads whether exact alarms are allowed when it is
 * resumed.
 */
fun openExactAlarmSettings(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return

    val intent =
        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (missing: ActivityNotFoundException) {
        Log.w("SmsOrg/Ui", "no settings page for exact alarms", missing)
    }
}
