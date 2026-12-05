package app.smsorganizer.core.telephony

import android.util.Log

/**
 * The one place this module logs through, with the `SmsOrg/<Component>` tags
 * docs/08 §5 defines.
 *
 * Nothing here takes a message body or an address, so the rule in `CLAUDE.md` --
 * never log message bodies or full phone numbers outside debug builds -- holds
 * by construction rather than by review. When step 1.3 needs to log a truncated
 * body in debug builds, that goes behind an explicit debug-only entry point.
 *
 * docs/08 §5 puts the shared logger in `core:model`. It cannot go there yet:
 * `core:model` is a pure JVM module (docs/03 §1) and `android.util.Log` is
 * Android, so a wrapper over it does not compile there. Recorded in docs/06
 * step 1.1; the shared logger lands when that conflict is resolved.
 */
internal object TelephonyLog {
    /** Incoming SMS/MMS path. */
    const val RX = "Rx"

    /** Outgoing path, including the quick reply from the call screen. */
    const val TX = "Tx"

    /** Default-SMS-app role. */
    const val ROLE = "Role"

    fun info(
        component: String,
        message: String,
    ) {
        Log.i("SmsOrg/$component", message)
    }

    /**
     * For something that went wrong and the user may notice: a message that
     * could not be stored, a broadcast that carried nothing. docs/08 §5 keeps
     * release builds at WARN and above, so this is the level that survives
     * there.
     */
    fun warn(
        component: String,
        message: String,
        failure: Throwable? = null,
    ) {
        if (failure == null) {
            Log.w("SmsOrg/$component", message)
        } else {
            Log.w("SmsOrg/$component", message, failure)
        }
    }
}
