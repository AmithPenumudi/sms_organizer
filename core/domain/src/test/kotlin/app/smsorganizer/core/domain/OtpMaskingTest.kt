package app.smsorganizer.core.domain

import app.cash.turbine.test
import app.smsorganizer.core.testing.FakeCallStateRepository
import app.smsorganizer.core.testing.FakeSettingsRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** Whether codes are masked right now (FR-S11, step 2.3b), and what masking does to a body. */
class OtpMaskingTest {
    private val call = FakeCallStateRepository()
    private val settings = FakeSettingsRepository()
    private val masking = OtpMasking(call, settings)

    // The rule has two sides: a call AND the setting. Each alone is no, in both directions.

    @Test
    fun `masking is on during a call when the user switched it on`() =
        runTest {
            call.state.value = true
            settings.maskStored.value = true

            assertThat(masking.isActive()).isTrue()
        }

    @Test
    fun `a call with the setting off masks nothing`() =
        runTest {
            call.state.value = true
            settings.maskStored.value = false

            assertThat(masking.isActive()).isFalse()
        }

    @Test
    fun `the setting on with no call masks nothing`() =
        runTest {
            call.state.value = false
            settings.maskStored.value = true

            assertThat(masking.isActive()).isFalse()
        }

    @Test
    fun `masking follows the call as it starts and ends`() =
        runTest {
            settings.maskStored.value = true

            masking.active.test {
                assertThat(awaitItem()).isFalse()
                call.state.value = true
                assertThat(awaitItem()).isTrue()
                call.state.value = false
                assertThat(awaitItem()).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `masking follows the setting while a call is on`() =
        runTest {
            call.state.value = true

            masking.active.test {
                assertThat(awaitItem()).isFalse()
                settings.maskStored.value = true
                assertThat(awaitItem()).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    // ---- what is hidden ----

    @Test
    fun `the code is hidden and the words around it are not`() {
        assertThat(maskOneTimeCode("482913 is your OTP for HDFC Bank. Do not share."))
            .isEqualTo("$MASK is your OTP for HDFC Bank. Do not share.")
    }

    @Test
    fun `every occurrence of the code is hidden`() {
        assertThat(maskOneTimeCode("OTP 482913. Again, 482913 expires in 5 minutes."))
            .isEqualTo("OTP $MASK. Again, $MASK expires in 5 minutes.")
    }

    /** The mask is the same length for every code: how many digits it had is not a hint. */
    @Test
    fun `a four digit and an eight digit code are hidden alike`() {
        assertThat(maskOneTimeCode("OTP 4821")).isEqualTo("OTP $MASK")
        assertThat(maskOneTimeCode("OTP 48210937")).isEqualTo("OTP $MASK")
    }

    @Test
    fun `a body with no code is returned as it was`() {
        assertThat(maskOneTimeCode("See you at 7")).isEqualTo("See you at 7")
    }

    /** An amount is not a code (docs/05 §5): hiding it would hide what the user needs to read. */
    @Test
    fun `an amount next to a code is not hidden`() {
        assertThat(maskOneTimeCode("OTP 482913 for txn of Rs 1500"))
            .isEqualTo("OTP $MASK for txn of Rs 1500")
    }
}
