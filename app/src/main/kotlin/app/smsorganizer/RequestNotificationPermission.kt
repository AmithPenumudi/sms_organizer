package app.smsorganizer

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/**
 * Asks for `POST_NOTIFICATIONS` once, if it is needed and not already granted.
 *
 * Android 13 made it a runtime permission, and until it is granted every
 * notification this app posts is discarded by the platform without an exception
 * or a log line -- so a received message would be stored, classified and then
 * disappear with nothing to debug (docs/08 §7).
 *
 * Deliberately not a screen. The role request has one, because an app that is
 * not the default SMS app can do nothing at all and the user needs to be told
 * why (docs/02 §4.3); notifications are not like that -- refusing them leaves a
 * working inbox, and the system dialog explains itself. The onboarding flow in
 * docs/02 §4.3 groups this with `READ_CONTACTS` and `READ_PHONE_STATE`, which
 * belong to the steps that use them (1.2 and 1.4); this is only 1.3c's share of
 * it.
 *
 * Asking again after a refusal is the platform's decision, not ours: it stops
 * showing the dialog by itself, and re-launching turns into an instant denial.
 * Settings is where a user who changes their mind goes.
 */
@Composable
internal fun RequestNotificationPermission() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return

    val context = LocalContext.current
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    LaunchedEffect(Unit) {
        val granted =
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        if (!granted) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
