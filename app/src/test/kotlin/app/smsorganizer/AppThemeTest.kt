package app.smsorganizer

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.smsorganizer.core.model.ThemePreference
import app.smsorganizer.core.testing.FakeSettingsRepository
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * **TC-THEME-01** at the composition root (docs/07 §3.22): the preference is
 * read once, above everything, and a change to it recolours the running app.
 *
 * This is the one place in the app that reads [app.smsorganizer.core.domain.SettingsRepository]
 * for the theme, so it is the one place that can get it wrong -- and the
 * mutation that matters here is not arithmetic, it is forgetting to collect.
 *
 * The assertions are about **luminance** and not about `lightColorScheme()`,
 * because this composable deliberately leaves dynamic colour on (the app wants
 * the user's wallpaper palette) and on API 31+ that means neither scheme is the
 * canonical Material one. "Dark is darker than light" is true of both, and is
 * the claim a user would make.
 */
@RunWith(RobolectricTestRunner::class)
class AppThemeTest {
    @get:Rule
    val compose = createComposeRule()

    private val settings = FakeSettingsRepository()

    @Test
    fun `the app opens in the theme that is stored`() {
        settings.stored.value = ThemePreference.DARK

        val background = backgroundLuminance()

        assertThat(background).isLessThan(MID_GREY)
    }

    @Test
    fun `a phone in light mode and nothing chosen opens light`() {
        val background = backgroundLuminance()

        assertThat(background).isGreaterThan(MID_GREY)
    }

    @Test
    @Config(qualifiers = "night")
    fun `follow the system follows a phone in dark mode`() {
        val background = backgroundLuminance()

        assertThat(background).isLessThan(MID_GREY)
    }

    @Test
    @Config(qualifiers = "night")
    fun `light beats a phone in dark mode, through the whole app`() {
        settings.stored.value = ThemePreference.LIGHT

        val background = backgroundLuminance()

        assertThat(background).isGreaterThan(MID_GREY)
    }

    /**
     * The half of TC-THEME-01 that says "without restarting the app": the choice
     * changes under a composition that is already running, and the colours
     * follow. Nothing is recreated and `setContent` is not called again.
     */
    @Test
    fun `choosing a theme recolours the running app`() {
        var luminance: Float? = null
        compose.setContent {
            SmsOrganizerAppTheme(settings) {
                val background = MaterialTheme.colorScheme.background
                SideEffect { luminance = background.luminance() }
            }
        }
        val light = requireNotNull(luminance)

        settings.stored.value = ThemePreference.DARK
        compose.waitForIdle()

        val dark = requireNotNull(luminance)
        assertThat(dark).isLessThan(light)
        assertThat(dark).isLessThan(MID_GREY)
    }

    /** The background [SmsOrganizerAppTheme] resolves to, as a 0..1 luminance. */
    private fun backgroundLuminance(): Float {
        var luminance: Float? = null
        compose.setContent {
            SmsOrganizerAppTheme(settings) {
                val background = MaterialTheme.colorScheme.background
                SideEffect { luminance = background.luminance() }
            }
        }
        return requireNotNull(luminance) { "SmsOrganizerAppTheme never composed" }
    }

    private companion object {
        /**
         * Halfway up the relative-luminance scale. Every Material background,
         * dynamic or not, is far from it in one direction or the other: a light
         * surface is near white and a dark one near black, so this separates
         * them without pinning either to a value a palette may change.
         */
        const val MID_GREY = 0.5f
    }
}
