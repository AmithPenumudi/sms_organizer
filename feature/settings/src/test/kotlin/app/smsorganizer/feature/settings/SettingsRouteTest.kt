package app.smsorganizer.feature.settings

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.model.ThemePreference
import app.smsorganizer.core.testing.FakeSettingsRepository
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * **TC-THEME-01** at the screen (docs/07 §3.22): the choice is stored and the
 * screen shows the stored choice, with nothing recreated in between.
 *
 * Worth its own test rather than being left to the ViewModel's and the screen's,
 * because the round trip is a property of neither side alone: a screen that drew
 * the tap it remembered instead of the value the store emitted would pass both
 * of those and lie to the user the first time a write failed.
 */
@RunWith(RobolectricTestRunner::class)
class SettingsRouteTest {
    @get:Rule
    val compose = createComposeRule()

    private val settings = FakeSettingsRepository()

    @Test
    fun `choosing a theme stores it`() {
        show()

        compose.onNodeWithTag(SettingsTestTags.theme(ThemePreference.DARK)).performClick()
        compose.waitForIdle()

        assertThat(settings.stored.value).isEqualTo(ThemePreference.DARK)
    }

    @Test
    fun `the screen fills in the choice the store came back with`() {
        show()

        compose.onNodeWithTag(SettingsTestTags.theme(ThemePreference.LIGHT)).performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(SettingsTestTags.theme(ThemePreference.LIGHT)).assertIsSelected()
    }

    /**
     * What the user actually sees on opening Settings, which is what is already
     * stored and not the default -- the case a screen holding its own state
     * passes by accident on a fresh install and fails on every later launch.
     */
    @Test
    fun `a stored choice is already filled in when the screen opens`() {
        settings.stored.value = ThemePreference.DARK

        show()
        compose.waitForIdle()

        compose.onNodeWithTag(SettingsTestTags.theme(ThemePreference.DARK)).assertIsSelected()
    }

    @Test
    fun `back goes up and stores nothing`() {
        var went = 0
        show(onBack = { went++ })

        compose.onNodeWithTag(SettingsTestTags.BACK).performClick()
        compose.waitForIdle()

        assertThat(went).isEqualTo(1)
        assertThat(settings.stored.value).isEqualTo(ThemePreference.FOLLOW_SYSTEM)
    }

    @Test
    fun `the Backup entry opens the Backup screen and stores nothing`() {
        var opened = 0
        show(onOpenBackup = { opened++ })

        compose.onNodeWithTag(SettingsTestTags.BACKUP).performScrollTo().performClick()
        compose.waitForIdle()

        assertThat(opened).isEqualTo(1)
        assertThat(settings.stored.value).isEqualTo(ThemePreference.FOLLOW_SYSTEM)
    }

    private fun show(
        onBack: () -> Unit = {},
        onOpenBackup: () -> Unit = {},
    ) {
        val viewModel = SettingsViewModel(settings, ::noPreview, ::available, ::allowAllNotifications) { true }

        compose.setContent {
            SmsOrganizerTheme(dynamicColor = false) {
                SettingsRoute(
                    viewModel = viewModel,
                    onBack = onBack,
                    onOpenBackup = onOpenBackup,
                    onOpenSystemNotificationSettings = {},
                )
            }
        }
    }
}
