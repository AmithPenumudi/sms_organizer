package app.smsorganizer

import android.media.AudioManager
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.smsorganizer.core.designsystem.CALL_WARNING_TAG
import app.smsorganizer.core.designsystem.CallWarningBanner
import app.smsorganizer.core.designsystem.LocalMaskOtp
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.domain.OtpMasking
import app.smsorganizer.core.testing.FakeCallStateRepository
import app.smsorganizer.core.testing.FakeSettingsRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * How the call state reaches the screens (FR-S10, step 2.3b), at the two joins no
 * lower test crosses: the activity re-reading the audio mode where nothing pushes it
 * (below API 31, NFR-5), and the provider handing the answer to every screen.
 */
@RunWith(RobolectricTestRunner::class)
class CallStateRefreshTest {
    @get:Rule
    val compose = createComposeRule()

    /**
     * TC-CALL-03 below Android 12: a user who hangs up and touches the screen sees the
     * warning go. `onUserInteraction` is the one place that is wired, so it is the one
     * place tested -- through the real container's real call state.
     */
    @Test
    @Config(sdk = [28])
    fun `below API 31 a touch re-reads the call state`() =
        runTest {
            val app = ApplicationProvider.getApplicationContext<SmsOrganizerApp>()
            val audio = app.getSystemService(AudioManager::class.java)
            audio.mode = AudioManager.MODE_IN_CALL
            val activity = Robolectric.buildActivity(MainActivity::class.java).create().get()

            app.container.callState.inCall.test {
                assertThat(awaitItem()).isTrue()

                audio.mode = AudioManager.MODE_NORMAL
                activity.onUserInteraction()

                assertThat(awaitItem()).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    @Config(sdk = [28])
    fun `below API 31 coming back to the app re-reads the call state`() =
        runTest {
            val app = ApplicationProvider.getApplicationContext<SmsOrganizerApp>()
            val audio = app.getSystemService(AudioManager::class.java)
            audio.mode = AudioManager.MODE_IN_COMMUNICATION
            val controller = Robolectric.buildActivity(MainActivity::class.java).create()

            app.container.callState.inCall.test {
                assertThat(awaitItem()).isTrue()

                audio.mode = AudioManager.MODE_NORMAL
                controller.start().resume()

                assertThat(awaitItem()).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `the provider hands a call in progress to every screen below it`() {
        val call = FakeCallStateRepository(initial = true)
        compose.setContent {
            SmsOrganizerTheme {
                CallStateProvider(
                    call,
                    OtpMasking(call, FakeSettingsRepository()),
                ) { CallWarningBanner() }
            }
        }

        compose.onNodeWithTag(CALL_WARNING_TAG).assertIsDisplayed()
    }

    @Test
    fun `the provider shows nothing on a quiet phone`() {
        val call = FakeCallStateRepository(initial = false)
        compose.setContent {
            SmsOrganizerTheme {
                CallStateProvider(
                    call,
                    OtpMasking(call, FakeSettingsRepository()),
                ) { CallWarningBanner() }
            }
        }

        compose.onNodeWithTag(CALL_WARNING_TAG).assertDoesNotExist()
    }

    @Test
    fun `the provider says masking only when a call and the setting are both on`() {
        val call = FakeCallStateRepository(initial = true)
        val settings = FakeSettingsRepository().apply { maskStored.value = true }
        val seen = mutableStateOf<Boolean?>(null)
        compose.setContent {
            SmsOrganizerTheme {
                CallStateProvider(call, OtpMasking(call, settings)) {
                    seen.value = LocalMaskOtp.current
                    Text("x")
                }
            }
        }

        compose.waitForIdle()
        assertThat(seen.value).isTrue()
    }

    @Test
    fun `the provider does not say masking for a call with the setting off`() {
        val call = FakeCallStateRepository(initial = true)
        val seen = mutableStateOf<Boolean?>(null)
        compose.setContent {
            SmsOrganizerTheme {
                CallStateProvider(call, OtpMasking(call, FakeSettingsRepository())) {
                    seen.value = LocalMaskOtp.current
                    Text("x")
                }
            }
        }

        compose.waitForIdle()
        assertThat(seen.value).isFalse()
    }
}
