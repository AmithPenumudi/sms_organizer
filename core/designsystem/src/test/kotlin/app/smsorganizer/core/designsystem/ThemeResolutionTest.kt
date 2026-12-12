package app.smsorganizer.core.designsystem

import android.content.res.Configuration
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.smsorganizer.core.model.ThemePreference
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * **TC-THEME-01** and **TC-THEME-03** (docs/07 §3.22): what the user's choice
 * does to the theme, and what the phone's own setting does under each choice.
 *
 * Every case is composed, because [isDarkTheme] is a composition read and that
 * is the whole point of it: a `when` over a value read once would answer
 * [ThemePreference.FOLLOW_SYSTEM] correctly and then never answer again.
 *
 * Robolectric supplies the system's night mode through the resource qualifier
 * in [Config], which is the phone's own setting as far as the composition is
 * concerned.
 *
 * The two tests that *change* it mid-composition provide [LocalConfiguration]
 * themselves, because `RuntimeEnvironment.setQualifiers` updates the resources
 * without dispatching `onConfigurationChanged`, and that dispatch is what
 * refreshes the composition's configuration on a phone. So the honest reading of
 * those two is: given that the platform publishes a new `Configuration`, the
 * theme follows it. That the platform really publishes one when the user flips
 * dark mode in the shade is docs/07 §7.2 row 1.8-c.
 */
@RunWith(RobolectricTestRunner::class)
class ThemeResolutionTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `light is light, whatever the phone is doing`() {
        assertThat(resolve(ThemePreference.LIGHT)).isFalse()
    }

    @Test
    @Config(qualifiers = "night")
    fun `light beats a phone that is in dark mode`() {
        assertThat(resolve(ThemePreference.LIGHT)).isFalse()
    }

    @Test
    fun `dark beats a phone that is in light mode`() {
        assertThat(resolve(ThemePreference.DARK)).isTrue()
    }

    @Test
    @Config(qualifiers = "night")
    fun `dark is dark, whatever the phone is doing`() {
        assertThat(resolve(ThemePreference.DARK)).isTrue()
    }

    @Test
    fun `follow the system is light on a phone in light mode`() {
        assertThat(resolve(ThemePreference.FOLLOW_SYSTEM)).isFalse()
    }

    @Test
    @Config(qualifiers = "night")
    fun `follow the system is dark on a phone in dark mode`() {
        assertThat(resolve(ThemePreference.FOLLOW_SYSTEM)).isTrue()
    }

    /**
     * TC-THEME-03: the phone switching to dark -- a schedule firing at sunset,
     * or the user flipping it in the shade -- reaches an app that is already
     * open, with no restart and nothing recreated.
     */
    @Test
    fun `follow the system flips with the phone while the app is open`() {
        val night = mutableStateOf(false)
        var dark: Boolean? = null
        compose.setContent {
            InNightMode(night.value) {
                val resolved = isDarkTheme(ThemePreference.FOLLOW_SYSTEM)
                SideEffect { dark = resolved }
            }
        }
        assertThat(dark).isFalse()

        compose.runOnIdle { night.value = true }
        compose.waitForIdle()

        assertThat(dark).isTrue()
    }

    /**
     * The other half of TC-THEME-03: a *chosen* theme does not flip with the
     * phone. Without this, a mutation making [isDarkTheme] ignore its argument
     * and always read the system would pass every case above that happens to
     * agree with the system.
     */
    @Test
    fun `a chosen theme does not flip with the phone`() {
        val night = mutableStateOf(false)
        var dark: Boolean? = null
        compose.setContent {
            InNightMode(night.value) {
                val resolved = isDarkTheme(ThemePreference.LIGHT)
                SideEffect { dark = resolved }
            }
        }
        assertThat(dark).isFalse()

        compose.runOnIdle { night.value = true }
        compose.waitForIdle()

        assertThat(dark).isFalse()
    }

    /**
     * TC-THEME-01's other end: the boolean has to reach the colour scheme, not
     * merely be computed, and it has to reach it *while the app is open* -- the
     * choice changes here with nothing recreated and no `setContent` run again.
     *
     * Dynamic colour is off, or on API 31+ both schemes would come from the
     * host's wallpaper and neither comparison would mean anything.
     */
    @Test
    fun `the choice decides the colour scheme, and changes it in place`() {
        val choice = mutableStateOf(ThemePreference.LIGHT)
        var scheme: ColorScheme? = null
        compose.setContent {
            SmsOrganizerTheme(darkTheme = isDarkTheme(choice.value), dynamicColor = false) {
                val current = MaterialTheme.colorScheme
                SideEffect { scheme = current }
            }
        }
        assertThat(scheme?.background).isEqualTo(lightColorScheme().background)

        compose.runOnIdle { choice.value = ThemePreference.DARK }
        compose.waitForIdle()

        assertThat(scheme?.background).isEqualTo(darkColorScheme().background)
        assertThat(darkColorScheme().background).isNotEqualTo(lightColorScheme().background)
    }

    /**
     * [content] composed as though the phone's night mode were [night], by
     * providing the one `CompositionLocal` the platform would have changed.
     */
    @Composable
    private fun InNightMode(
        night: Boolean,
        content: @Composable () -> Unit,
    ) {
        val base = LocalConfiguration.current
        val configuration =
            Configuration(base).apply {
                uiMode =
                    (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            }
        CompositionLocalProvider(LocalConfiguration provides configuration, content = content)
    }

    /** [isDarkTheme]'s answer for [theme], read out of a real composition. */
    private fun resolve(theme: ThemePreference): Boolean {
        var dark: Boolean? = null
        compose.setContent {
            val resolved = isDarkTheme(theme)
            // SideEffect and not a bare assignment: this publishes a value out
            // of composition once it has succeeded, which is what it is for.
            SideEffect { dark = resolved }
        }
        return requireNotNull(dark) { "isDarkTheme never composed" }
    }
}
