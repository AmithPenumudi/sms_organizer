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
 * Asks once for the runtime permissions docs/02 §4.3 groups into the step after
 * the SMS role is granted, skipping any that are already held.
 *
 * All three sit outside the SMS permission group, so holding the role does not
 * grant them and the user can refuse or revoke each on its own:
 *
 * - `POST_NOTIFICATIONS` (Android 13+): until it is granted, every notification
 *   this app posts is discarded by the platform with no exception and nothing in
 *   the log -- a received message would be stored, classified and then vanish
 *   with nothing to debug (docs/08 §7).
 * - `READ_CONTACTS`: a saved sender's name and photo instead of a bare number
 *   (FR-M14), and the CONTACT branch of the classifier.
 * - `READ_PHONE_STATE`: which SIMs the phone has, for the picker and the badge
 *   (FR-M4).
 *
 * Deliberately not a screen. The role request has one, because an app that is
 * not the default SMS app can do nothing at all and the user needs to be told
 * why (docs/02 §4.3); these three are not like that -- refusing any of them
 * leaves a working inbox, and the system dialog explains itself. What each
 * refusal costs is handled where it is read: a lookup with no contacts
 * permission returns no contact, and a phone that will not list its SIMs offers
 * no picker.
 *
 * Asking again after a refusal is the platform's decision, not ours: it stops
 * showing the dialog by itself, and re-launching turns into an instant denial.
 * Settings is where a user who changes their mind goes.
 */
@Composable
internal fun RequestRuntimePermissions() {
    val context = LocalContext.current
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    LaunchedEffect(Unit) {
        val wanted =
            PERMISSIONS.filter { permission ->
                ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED
            }
        if (wanted.isNotEmpty()) {
            launcher.launch(wanted.toTypedArray())
        }
    }
}

/**
 * One dialog sequence rather than three, so the user answers them together
 * instead of being interrupted three times.
 *
 * `POST_NOTIFICATIONS` only exists from Android 13; asking for it below that
 * returns an instant denial for a permission that is granted at install time
 * anyway, which would make the result look like a refusal.
 */
private val PERMISSIONS =
    buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
        add(Manifest.permission.READ_CONTACTS)
        add(Manifest.permission.READ_PHONE_STATE)
    }
