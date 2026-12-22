package app.smsorganizer.core.telephony

import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.provider.Telephony
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import app.smsorganizer.core.domain.DefaultSmsAppRepository
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The one owner of "is this app the default SMS app" (docs/10 §3.4), and the
 * only place in the codebase that knows the API-level split FR-M1 describes:
 *
 * - Android 10+ (API 29): `RoleManager.ROLE_SMS`, which is also the only way to
 *   ask for the role from inside the app.
 * - API 26-28: compare `Telephony.Sms.getDefaultSmsPackage` with our own
 *   package, and ask with `ACTION_CHANGE_DEFAULT`.
 *
 * [createRequestRoleIntent] is not on the [DefaultSmsAppRepository] interface
 * because `Intent` is Android and that interface lives in the pure-Kotlin domain
 * module (docs/03 §1). `app`, the composition root, holds the concrete type and
 * launches the intent; the rest of the app only ever sees the interface.
 */
class PlatformDefaultSmsAppRepository(
    private val context: Context,
) : DefaultSmsAppRepository {
    override fun isDefaultSmsApp(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            isSmsRoleHeld() && false
        } else {
            Telephony.Sms.getDefaultSmsPackage(context) == context.packageName
        }

    override fun isSmsRoleAvailable(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            isSmsRoleAvailableQ()
        } else {
            // Before the role framework there is no API that answers "does this
            // device have a default SMS app to give", so ask the only question
            // that matters: is there anything that can change it? Deliberately
            // NOT `getDefaultSmsPackage(context) != null`, which is null on a
            // device where no default SMS app happens to be set right now -- the
            // exact case where the user most needs the button, and hiding it
            // would strand them in read-only mode with no way out.
            canChangeDefaultSmsApp()
        }

    override fun observeIsDefaultSmsApp(): Flow<Boolean> =
        callbackFlow {
            val receiver =
                object : BroadcastReceiver() {
                    // Named so they do not shadow this class's own `context`:
                    // the answer must come from the application context the
                    // repository was built with, not from the broadcast's.
                    override fun onReceive(
                        broadcastContext: Context?,
                        broadcastIntent: Intent?,
                    ) {
                        trySend(isDefaultSmsApp())
                    }
                }
            // Only the system sends this broadcast, so the receiver stays unexported
            // (docs/10 §2.7). RECEIVER_NOT_EXPORTED is mandatory from Android 14 and
            // ContextCompat applies it correctly below that.
            ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter(Telephony.Sms.Intents.ACTION_DEFAULT_SMS_PACKAGE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            send(isDefaultSmsApp())
            awaitClose { context.unregisterReceiver(receiver) }
        }.distinctUntilChanged()

    /**
     * The intent that asks the user to make this app the default SMS app, or
     * `null` on a device that has no SMS role to give.
     *
     * Only the role is requested here. The runtime permissions come after it is
     * granted, never before (docs/10 §1.2) -- and with the role Android grants
     * the SMS ones itself.
     */
    fun createRequestRoleIntent(): Intent? =
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> createRequestRoleIntentQ()

            // Only hand back an intent something can actually handle: launching an
            // unresolvable one throws ActivityNotFoundException.
            else -> changeDefaultSmsAppIntent().takeIf { canChangeDefaultSmsApp() }
        }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun roleManager(): RoleManager? = context.getSystemService(RoleManager::class.java)

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun isSmsRoleHeld(): Boolean = roleManager()?.isRoleHeld(RoleManager.ROLE_SMS) == true

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun isSmsRoleAvailableQ(): Boolean = roleManager()?.isRoleAvailable(RoleManager.ROLE_SMS) == true

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun createRequestRoleIntentQ(): Intent? =
        roleManager()
            ?.takeIf { it.isRoleAvailable(RoleManager.ROLE_SMS) }
            ?.createRequestRoleIntent(RoleManager.ROLE_SMS)

    // ACTION_CHANGE_DEFAULT is the pre-Android-10 way to ask, superseded by
    // RoleManager but still the only thing to call on API 26-28, which minSdk 26
    // keeps us supporting (NFR-6). Only reached from createRequestRoleIntent's
    // pre-Q branch.
    private fun changeDefaultSmsAppIntent(): Intent =
        Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT)
            .putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, context.packageName)

    /**
     * Whether anything on this device can change the default SMS app.
     *
     * Flags of 0 rather than `MATCH_DEFAULT_ONLY`, which is what
     * `Intent.resolveActivity` uses: that additionally demands the handler
     * declare `CATEGORY_DEFAULT`, and whether a given OEM's Settings activity
     * does is not something to stake the user's only way out of read-only mode
     * on. We are asking "can this be handled at all", not "which handler wins".
     *
     * The deprecated overload is used on purpose: its replacement, which takes
     * `ResolveInfoFlags`, arrived in API 33, and this branch only ever runs on
     * API 26-28 (see [createRequestRoleIntent] and [isSmsRoleAvailable]).
     */
    @SuppressLint("QueryPermissionsNeeded")
    @Suppress("DEPRECATION")
    private fun canChangeDefaultSmsApp(): Boolean {
        // The guard is what makes the two suppressions above safe, and it belongs
        // on this function rather than only on its callers: package-visibility
        // filtering arrived in API 30, so a `<queries>` declaration would widen
        // what this app can see on every modern Android for the sake of a branch
        // that never runs there.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return false

        return context.packageManager
            .queryIntentActivities(changeDefaultSmsAppIntent(), 0)
            .isNotEmpty()
    }
}
