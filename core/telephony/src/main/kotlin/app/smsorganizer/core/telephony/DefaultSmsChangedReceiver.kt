package app.smsorganizer.core.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

/**
 * Not one of the four the role requires, but needed for FR-M13: Android
 * broadcasts `ACTION_DEFAULT_SMS_PACKAGE_CHANGED` when the default SMS app
 * changes, which is how this app learns it has just lost (or been given) the
 * role while it was not on screen.
 *
 * What read-only mode in the UI actually reacts to is
 * [PlatformDefaultSmsAppRepository.observeIsDefaultSmsApp], which registers its
 * own receiver for the same broadcast for as long as a screen is collecting,
 * plus the re-check on resume (docs/02 §4.5). That is deliberate: a
 * manifest-declared receiver for this broadcast is not something to rely on for
 * correctness, because Android 8+ restricts manifest receivers for implicit
 * broadcasts. This one exists so the change is visible in logs even when no
 * screen is open, and so steps that need to act on the role going away -- 1.3
 * cancelling notifications, 2.2 stopping a running scan -- have the hook they
 * are supposed to hang off.
 */
class DefaultSmsChangedReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != Telephony.Sms.Intents.ACTION_DEFAULT_SMS_PACKAGE_CHANGED) return

        val pendingResult = goAsync()
        try {
            val isDefaultNow =
                intent.getBooleanExtra(Telephony.Sms.Intents.EXTRA_IS_DEFAULT_SMS_APP, false)
            TelephonyLog.info(
                TelephonyLog.ROLE,
                "default SMS app changed; thisAppIsDefault=$isDefaultNow",
            )
        } finally {
            pendingResult.finish()
        }
    }
}
