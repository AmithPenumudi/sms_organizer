package app.smsorganizer

import android.content.ClipboardManager
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Copy OTP action tapped **after** its notification was posted (FR-S11,
 * ADR-0020, step 2.3b): the notification may have been built before a call began,
 * so the host checks again at the tap. Through the real container, the real
 * settings store and the real audio mode -- the three that together decide it.
 *
 * Each of the two conditions is tested alone and together, because a guard that
 * checked only one of them would pass the case where both are true.
 */
@RunWith(RobolectricTestRunner::class)
class CopyOtpDuringCallTest {
    private val app = ApplicationProvider.getApplicationContext<SmsOrganizerApp>()
    private val audio = app.getSystemService(AudioManager::class.java)
    private val clipboard = app.getSystemService(ClipboardManager::class.java)

    private suspend fun tap(
        inCall: Boolean,
        masking: Boolean,
    ) {
        audio.mode = if (inCall) AudioManager.MODE_IN_COMMUNICATION else AudioManager.MODE_NORMAL
        app.container.settingsRepository.setMaskOtpDuringCall(masking)
        app.copyOtp("483921")
    }

    private fun copied(): String? =
        clipboard.primaryClip
            ?.getItemAt(0)
            ?.text
            ?.toString()

    @Test
    fun `during a call with masking on nothing is copied`() =
        runTest {
            tap(inCall = true, masking = true)

            assertThat(copied()).isNull()
        }

    @Test
    fun `with no call the code is copied even with masking on`() =
        runTest {
            tap(inCall = false, masking = true)

            assertThat(copied()).isEqualTo("483921")
        }

    @Test
    fun `during a call with masking off the code is copied`() =
        runTest {
            tap(inCall = true, masking = false)

            assertThat(copied()).isEqualTo("483921")
        }

    @Test
    fun `with neither the code is copied`() =
        runTest {
            tap(inCall = false, masking = false)

            assertThat(copied()).isEqualTo("483921")
        }
}
