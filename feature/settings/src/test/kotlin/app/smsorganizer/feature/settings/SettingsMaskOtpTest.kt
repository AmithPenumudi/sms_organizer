package app.smsorganizer.feature.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.cash.turbine.test
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.model.ThemePreference
import app.smsorganizer.core.testing.FakeSettingsRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * FR-S11's switch (step 2.3b): off by default, stored, shown, and **independent of
 * the theme** that lives beside it in the same store and the same state.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SettingsMaskOtpTest {
    @get:Rule
    val compose = createComposeRule()

    private val settings = FakeSettingsRepository()

    @Before
    fun setMainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetMainDispatcher() = Dispatchers.resetMain()

    @Test
    fun `masking is off until chosen`() =
        runTest {
            assertThat(
                SettingsViewModel(
                    settings,
                    ::noPreview,
                    ::available,
                    ::allowAllNotifications,
                    { true },
                ).uiState.value.maskOtpDuringCall,
            ).isFalse()
        }

    @Test
    fun `choosing it stores it and the screen is told`() =
        runTest {
            val viewModel = SettingsViewModel(settings, ::noPreview, ::available, ::allowAllNotifications) { true }

            viewModel.uiState.test {
                assertThat(awaitItem().maskOtpDuringCall).isFalse()
                viewModel.onChooseMaskOtp(true)
                assertThat(awaitItem().maskOtpDuringCall).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(settings.maskStored.value).isTrue()
        }

    @Test
    fun `choosing the theme leaves masking as it was, and the reverse`() =
        runTest {
            val viewModel = SettingsViewModel(settings, ::noPreview, ::available, ::allowAllNotifications) { true }

            viewModel.uiState.test {
                awaitItem()
                viewModel.onChooseMaskOtp(true)
                viewModel.onChooseTheme(ThemePreference.DARK)

                val state = expectMostRecentItem()
                assertThat(state.maskOtpDuringCall).isTrue()
                assertThat(state.theme).isEqualTo(ThemePreference.DARK)
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** NFR-7: the switch is below the theme choices, and at double font size it is below the fold. */
    @Test
    @Config(fontScale = 2f)
    fun `at double font size the switch is still reachable`() {
        show(SettingsUiState(maskOtpDuringCall = false))

        compose.onNodeWithTag(SettingsTestTags.MASK_OTP).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the switch shows the state it is given`() {
        show(SettingsUiState(maskOtpDuringCall = false))
        compose.onNodeWithTag(SettingsTestTags.MASK_OTP).performScrollTo().assertIsOff()
    }

    @Test
    fun `the switch shows on when it is on`() {
        show(SettingsUiState(maskOtpDuringCall = true))
        compose.onNodeWithTag(SettingsTestTags.MASK_OTP).performScrollTo().assertIsOn()
    }

    @Test
    fun `tapping the switch asks for the opposite`() {
        val events = mutableListOf<SettingsEvent>()
        show(SettingsUiState(maskOtpDuringCall = false), events)

        compose.onNodeWithTag(SettingsTestTags.MASK_OTP).performScrollTo().performClick()

        assertThat(events).containsExactly(SettingsEvent.ChooseMaskOtp(true))
    }

    @Test
    fun `tapping it when it is on asks to turn it off`() {
        val events = mutableListOf<SettingsEvent>()
        show(SettingsUiState(maskOtpDuringCall = true), events)

        compose.onNodeWithTag(SettingsTestTags.MASK_OTP).performScrollTo().performClick()

        assertThat(events).containsExactly(SettingsEvent.ChooseMaskOtp(false))
    }

    private fun show(
        state: SettingsUiState,
        events: MutableList<SettingsEvent> = mutableListOf(),
    ) = compose.setContent {
        SmsOrganizerTheme { SettingsScreen(state = state, onEvent = { events += it }) }
    }
}
