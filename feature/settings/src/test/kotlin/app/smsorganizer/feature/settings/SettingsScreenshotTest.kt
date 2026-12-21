package app.smsorganizer.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.isDarkTheme
import app.smsorganizer.core.designsystem.testing.captureWhenDrawn
import app.smsorganizer.core.domain.AutoClean
import app.smsorganizer.core.model.AutoCleanSettings
import app.smsorganizer.core.model.ThemePreference
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * **TC-UI-09** and **TC-THEME-04** (docs/07 §3.12, §3.22): the Settings screen in
 * light, in dark, and at font scale 2.0, against baselines committed next to
 * this test.
 *
 * **TC-THEME-04 is how `settings_dark.png` is produced, not which file it is.**
 * There is no `night` resource qualifier on this class, so Robolectric's phone is
 * in light mode for every test in it -- and the dark baseline is dark anyway,
 * because [ThemePreference.DARK] went through [isDarkTheme]. The pair is what
 * makes the claim: a mutation that ignores the preference and reads the system
 * records the dark baseline light, and one that always answers dark records the
 * light baseline dark. Either way a committed image stops matching.
 *
 * Font scale 2.0 is what this screen breaks at, differently from the Blocked
 * folder beside it: three radio rows whose labels must stay beside their buttons
 * and clear of each other, under a section header and above an explanation long
 * enough to wrap.
 *
 * Dynamic colour is off, or the baselines would carry the host's wallpaper
 * palette and the comparison would depend on the machine that recorded them. No
 * clock is pinned: nothing on this screen is a time.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun settingsInLightTheme() = capture("settings_light") { Settings(ThemePreference.LIGHT) }

    @Test
    fun settingsInDarkTheme() = capture("settings_dark") { Settings(ThemePreference.DARK) }

    @Test
    fun settingsAtDoubleFontScale() =
        capture("settings_font_scale_2") {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = density.density, fontScale = 2f),
            ) {
                Settings(ThemePreference.FOLLOW_SYSTEM)
            }
        }

    /**
     * The clean-up section with both switches on (FR-S8, ADR-0021), on a tall screen so
     * that the whole of it is in the picture: the default screen shows only the top of
     * Settings, and a section that is never drawn is never looked at.
     */
    @Test
    @Config(qualifiers = "w360dp-h900dp")
    fun settingsWithAutoCleanOn() =
        capture("settings_auto_clean") {
            SmsOrganizerTheme(dynamicColor = false) {
                SettingsScreen(
                    state =
                        SettingsUiState(
                            autoClean =
                                AutoCleanSettings(
                                    otpEnabled = true,
                                    otpDays = 7,
                                    promoEnabled = true,
                                    promoDays = 30,
                                ),
                        ),
                    onEvent = {},
                )
            }
        }

    // TC-UI-10 (step 2.8p): the dark half of the auto-clean section and its dialog. The dialog is
    // the one that matters: an `AlertDialog` draws on `surfaceContainerHigh`, a role no dark
    // baseline in this module held, and it is where the app asks before deleting the user's
    // messages -- the last screen that should be unreadable in a theme nobody checked.
    @Test
    @Config(qualifiers = "w360dp-h900dp")
    fun settingsWithAutoCleanOnInDarkTheme() =
        capture("settings_auto_clean_dark") {
            SmsOrganizerTheme(darkTheme = true, dynamicColor = false) {
                SettingsScreen(
                    state =
                        SettingsUiState(
                            autoClean =
                                AutoCleanSettings(
                                    otpEnabled = true,
                                    otpDays = 7,
                                    promoEnabled = true,
                                    promoDays = 30,
                                ),
                        ),
                    onEvent = {},
                )
            }
        }

    @Test
    fun autoCleanConfirmationInDarkTheme() =
        captureDialog("settings_auto_clean_confirm_dark") {
            SmsOrganizerTheme(darkTheme = true, dynamicColor = false) {
                SettingsScreen(
                    state =
                        SettingsUiState(
                            confirming =
                                AutoCleanConfirmation(
                                    AutoCleanSettings(otpEnabled = true),
                                    AutoClean.Count(otps = 1_284, promotions = 9_710),
                                ),
                        ),
                    onEvent = {},
                )
            }
        }

    /** The number, before the change (ADR-0021), in the dialog the user sees. */
    @Test
    fun autoCleanConfirmation() =
        captureDialog("settings_auto_clean_confirm") {
            SmsOrganizerTheme(dynamicColor = false) {
                SettingsScreen(
                    state =
                        SettingsUiState(
                            confirming =
                                AutoCleanConfirmation(
                                    AutoCleanSettings(otpEnabled = true),
                                    AutoClean.Count(otps = 1_284, promotions = 9_710),
                                ),
                        ),
                    onEvent = {},
                )
            }
        }

    /**
     * The screen as the user left it: the radio that is filled in is the theme
     * the screen is drawn in, because both come from the one stored choice.
     */
    @Composable
    private fun Settings(theme: ThemePreference) {
        SmsOrganizerTheme(darkTheme = isDarkTheme(theme), dynamicColor = false) {
            SettingsScreen(state = SettingsUiState(theme = theme), onEvent = {})
        }
    }

    private fun captureDialog(
        name: String,
        content: @Composable () -> Unit,
    ) {
        compose.setContent(content)
        compose.captureWhenDrawn(compose.onNode(isDialog()), "src/test/screenshots/$name.png")
    }

    private fun capture(
        name: String,
        content: @Composable () -> Unit,
    ) {
        compose.setContent(content)
        compose.captureWhenDrawn(compose.onRoot(), "src/test/screenshots/$name.png")
    }
}
