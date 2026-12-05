package app.smsorganizer.core.notifications

import android.util.Log

/**
 * The one place this module logs through, with the `SmsOrg/<Component>` tags
 * docs/08 §5 defines.
 *
 * Nothing here takes a message body, an address or a display name, so the rule
 * in `CLAUDE.md` -- never log message bodies or full phone numbers outside debug
 * builds -- holds by construction rather than by review. A thread id is an
 * opaque row number and is what docs/08 §5 asks for.
 *
 * Same shape as `TelephonyLog`, and same reason it is duplicated: docs/08 §5
 * puts the shared logger in `core:model`, which is a pure JVM module (docs/03
 * §1) where `android.util.Log` does not compile. Recorded against step 1.1.
 */
internal object NotificationLog {
    /** Notifications and their actions. */
    private const val COMPONENT = "Notify"

    fun warn(
        message: String,
        failure: Throwable? = null,
    ) {
        if (failure == null) {
            Log.w("SmsOrg/$COMPONENT", message)
        } else {
            Log.w("SmsOrg/$COMPONENT", message, failure)
        }
    }
}
