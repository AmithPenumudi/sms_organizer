package app.smsorganizer.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.testing.captureWhenDrawn
import app.smsorganizer.core.domain.DeviceLockCapability
import app.smsorganizer.core.model.AppLockSettings
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * **TC-UI-09** for the app lock's Settings section (step 2.8, ADR-0027), against baselines of its own
 * (`settings_lock_*`):
 * the existing `settings_*` baselines are the 2.7 chain's to keep, so these are new files. On a tall screen, as
 * `settings_auto_clean` is, because a section below the fold is never looked at otherwise.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h1500dp")
class LockScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun lockOff() = capture("settings_lock_off") { Settings(SettingsUiState()) }

    @Test
    fun lockOnWithTheGracePeriods() =
        capture(
            "settings_lock_on",
        ) { Settings(SettingsUiState(appLock = AppLockSettings(enabled = true, graceSeconds = 300))) }

    @Test
    fun noScreenLockOnThePhone() =
        capture("settings_lock_needs_screen_lock") {
            Settings(SettingsUiState(lockCapability = DeviceLockCapability.NEEDS_SCREEN_LOCK))
        }

    @Composable
    private fun Settings(state: SettingsUiState) {
        SmsOrganizerTheme(dynamicColor = false) { SettingsScreen(state = state, onEvent = {}) }
    }

    private fun capture(
        name: String,
        content: @Composable () -> Unit,
    ) {
        compose.setContent(content)
        compose.captureWhenDrawn(compose.onRoot(), "src/test/screenshots/$name.png")
    }
}
