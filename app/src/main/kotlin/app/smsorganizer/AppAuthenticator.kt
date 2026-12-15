package app.smsorganizer

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import app.smsorganizer.core.domain.DeviceLockCapability
import app.smsorganizer.core.domain.LockCapability

/**
 * What may open the app (FR-P1, TC-LOCK-03): a fingerprint or face the phone counts as a biometric, **or** the
 * phone's own screen lock. The second is what makes a phone with no biometric enrolled work, instead of locking
 * its user out; it is also the only thing `BIOMETRIC_WEAK or DEVICE_CREDENTIAL` is for. `BIOMETRIC_STRONG` is not
 * used: it cannot be combined with a device credential on Android 9 and 10.
 */
internal const val AUTHENTICATORS: Int = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

/** How an attempt ended. Anything but [SUCCEEDED] leaves the app locked. */
internal enum class AuthResult { SUCCEEDED, NOT_UNLOCKED }

/** Asks the user to prove who they are, once, and says how it ended. The platform dialog is behind this. */
internal fun interface AppAuthenticator {
    fun authenticate(onResult: (AuthResult) -> Unit)
}

/**
 * What a prompt's three callbacks mean for the lock. A wrong finger ([failedAttempt]) is **not** an ending: the
 * prompt stays up and the user tries again, so it must neither unlock nor report. An error (cancelled, too many
 * attempts, no credential) ends the attempt and leaves the app locked.
 */
internal class PromptOutcomes(
    private val onResult: (AuthResult) -> Unit,
) {
    fun succeeded() = onResult(AuthResult.SUCCEEDED)

    fun error() = onResult(AuthResult.NOT_UNLOCKED)

    @Suppress("EmptyFunctionBlock")
    fun failedAttempt() {
    }
}

/** The platform's answer to "can this phone ask?", as the domain's three words. */
internal fun capabilityFor(biometricManagerCode: Int): DeviceLockCapability =
    when (biometricManagerCode) {
        BiometricManager.BIOMETRIC_SUCCESS -> DeviceLockCapability.AVAILABLE

        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED,
        BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
        -> DeviceLockCapability.NEEDS_SCREEN_LOCK

        else -> DeviceLockCapability.UNAVAILABLE
    }

/** Asked each time, never cached: the user may set or remove a screen lock between two asks. */
internal class PlatformLockCapability(
    private val context: Context,
) : LockCapability {
    override fun check(): DeviceLockCapability =
        capabilityFor(BiometricManager.from(context).canAuthenticate(AUTHENTICATORS))
}

/**
 * The real prompt. Not testable on a JVM (Robolectric cannot show one), so everything around it is a function above and
 * what is left is device row 2.8-a. One prompt at a time: asking again while one is up does nothing.
 */
internal class BiometricAppAuthenticator(
    private val activity: FragmentActivity,
    private val title: String,
) : AppAuthenticator {
    private var showing = false

    override fun authenticate(onResult: (AuthResult) -> Unit) {
        if (showing) return
        showing = true
        val outcomes =
            PromptOutcomes { result ->
                showing = false
                onResult(result)
            }
        val prompt =
            BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) =
                        outcomes.succeeded()

                    override fun onAuthenticationError(
                        errorCode: Int,
                        errString: CharSequence,
                    ) = outcomes.error()

                    override fun onAuthenticationFailed() = outcomes.failedAttempt()
                },
            )
        prompt.authenticate(
            BiometricPrompt.PromptInfo
                .Builder()
                .setTitle(title)
                .setAllowedAuthenticators(AUTHENTICATORS)
                .build(),
        )
    }
}
