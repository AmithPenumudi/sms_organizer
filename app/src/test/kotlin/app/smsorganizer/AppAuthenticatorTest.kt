package app.smsorganizer

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import app.smsorganizer.core.domain.DeviceLockCapability
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * **TC-LOCK-03** (docs/07 §3.20): what the app asks the platform to accept, what the prompt's callbacks mean, and how
 * the
 * platform's answer to "can you ask?" reads. A real prompt cannot be shown on a JVM (device row 2.8-a); all that
 * surrounds
 * it can be tested, and the mutants of docs/07 are applied to exactly that.
 */
class AppAuthenticatorTest {
    @Test
    fun `a screen lock opens the app even where no biometric is enrolled`() {
        assertThat(AUTHENTICATORS and DEVICE_CREDENTIAL).isEqualTo(DEVICE_CREDENTIAL)
    }

    @Test
    fun `a biometric opens the app where one is enrolled`() {
        assertThat(AUTHENTICATORS and BIOMETRIC_WEAK).isEqualTo(BIOMETRIC_WEAK)
    }

    /**
     * Exactly weak-or-credential. STRONG-or-credential would read as "weak" to the bit test above (WEAK contains
     * STRONG's
     * bits) while being refused by Android 9 and 10, which are inside minSdk 26: so the equality is the claim.
     */
    @Test
    fun `it is exactly a weak biometric or the screen lock, and nothing more`() {
        assertThat(AUTHENTICATORS).isEqualTo(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)
        assertThat(AUTHENTICATORS).isNotEqualTo(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
    }

    private val results = mutableListOf<AuthResult>()
    private val outcomes = PromptOutcomes { results += it }

    @Test
    fun `a success unlocks`() {
        outcomes.succeeded()

        assertThat(results).containsExactly(AuthResult.SUCCEEDED)
    }

    @Test
    fun `an error -- cancelled, too many tries, no credential -- leaves the app locked`() {
        outcomes.error()

        assertThat(results).containsExactly(AuthResult.NOT_UNLOCKED)
    }

    /** One wrong finger: the prompt is still up. It is neither a success nor an ending. */
    @Test
    fun `a wrong finger neither unlocks nor ends the attempt`() {
        outcomes.failedAttempt()

        assertThat(results).isEmpty()
    }

    @Test
    fun `the platform's answers read as the domain's three words`() {
        assertThat(capabilityFor(BiometricManager.BIOMETRIC_SUCCESS)).isEqualTo(DeviceLockCapability.AVAILABLE)
        assertThat(
            capabilityFor(BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED),
        ).isEqualTo(DeviceLockCapability.NEEDS_SCREEN_LOCK)
        assertThat(
            capabilityFor(BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE),
        ).isEqualTo(DeviceLockCapability.NEEDS_SCREEN_LOCK)
        for (
        code in
        listOf(
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE,
            BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED,
            BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED,
            BiometricManager.BIOMETRIC_STATUS_UNKNOWN,
            12345,
        )
        ) {
            assertThat(capabilityFor(code)).isEqualTo(DeviceLockCapability.UNAVAILABLE)
        }
    }

    /** Fails closed: nothing the platform can say that this app does not know reads as "go ahead". */
    @Test
    fun `an answer the app does not know is never available`() {
        for (code in -5..20) {
            if (code != BiometricManager.BIOMETRIC_SUCCESS) {
                assertThat(capabilityFor(code)).isNotEqualTo(DeviceLockCapability.AVAILABLE)
            }
        }
    }
}
