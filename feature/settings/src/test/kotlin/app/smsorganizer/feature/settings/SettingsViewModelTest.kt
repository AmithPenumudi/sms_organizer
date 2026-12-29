package app.smsorganizer.feature.settings

import app.cash.turbine.test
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
import org.junit.Test

/**
 * What the Settings screen is told, and what a tap on a choice reaches
 * (**TC-THEME-01**, docs/07 §3.22).
 *
 * The real [SettingsViewModel] over [FakeSettingsRepository], which is a store
 * and not a recorder: the thing worth asserting is that a write comes back out
 * of the flow, and a fake that only remembered the call would let this class
 * pass while showing the user a choice that never took.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private val settings = FakeSettingsRepository()

    @Before
    fun setMainDispatcher() {
        // viewModelScope is hard-wired to Dispatchers.Main.
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun releaseMainDispatcher() {
        Dispatchers.resetMain()
    }

    /**
     * FR-U1's default, and also the value shown for the frame before the store
     * answers -- which is why it is the same value in both cases and why there
     * is no loading state (`SettingsUiState`).
     */
    @Test
    fun `before the store answers, the screen shows FR-U1's default`() =
        runTest {
            assertThat(
                SettingsViewModel(settings, ::noPreview, ::available, ::allowAllNotifications) { true }
                    .uiState.value.theme,
            ).isEqualTo(ThemePreference.FOLLOW_SYSTEM)
        }

    @Test
    fun `the stored choice is what the screen is told`() =
        runTest {
            settings.stored.value = ThemePreference.DARK

            SettingsViewModel(settings, ::noPreview, ::available, ::allowAllNotifications) { true }.uiState.test {
                assertThat(awaitItem().theme).isEqualTo(ThemePreference.DARK)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `choosing a theme stores it and comes back as the new state`() =
        runTest {
            val model = SettingsViewModel(settings, ::noPreview, ::available, ::allowAllNotifications) { true }

            model.uiState.test {
                awaitItem()

                model.onChooseTheme(ThemePreference.LIGHT)

                assertThat(awaitItem().theme).isEqualTo(ThemePreference.LIGHT)
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(settings.stored.value).isEqualTo(ThemePreference.LIGHT)
        }

    /**
     * Each value reaches the store as itself. A ViewModel that passed one
     * hard-coded preference through would pass the test above.
     */
    @Test
    fun `every choice reaches the store as the one that was chosen`() =
        runTest {
            val model = SettingsViewModel(settings, ::noPreview, ::available, ::allowAllNotifications) { true }

            ThemePreference.entries.forEach { theme ->
                model.onChooseTheme(theme)

                assertThat(settings.stored.value).isEqualTo(theme)
            }
        }

    /**
     * Nothing is held here about what was tapped: the radio that fills in is
     * the one the store emitted. A choice made somewhere else -- another screen
     * in a later step, or the file changing underneath -- reaches this state
     * without anything being tapped at all.
     */
    @Test
    fun `a choice made outside this screen still reaches it`() =
        runTest {
            val model = SettingsViewModel(settings, ::noPreview, ::available, ::allowAllNotifications) { true }

            model.uiState.test {
                awaitItem()

                settings.stored.value = ThemePreference.DARK

                assertThat(awaitItem().theme).isEqualTo(ThemePreference.DARK)
                cancelAndIgnoreRemainingEvents()
            }
        }
}
