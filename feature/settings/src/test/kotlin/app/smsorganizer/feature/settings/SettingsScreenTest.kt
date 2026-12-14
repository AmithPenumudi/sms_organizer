package app.smsorganizer.feature.settings

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.model.ThemePreference
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Settings screen as the user meets it (FR-U1, step 1.8), and TC-UI-03 for
 * it (docs/07 §3.12).
 *
 * The screenshots are `SettingsScreenshotTest` (TC-UI-09, TC-THEME-04) and what
 * the choice does to the colours is `ThemeResolutionTest` in
 * `core:designsystem`. What is here is the screen's own contract: it shows what
 * is stored, and it reports what was tapped.
 */
@RunWith(RobolectricTestRunner::class)
class SettingsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `all three choices of FR-U1 are offered`() {
        show(SettingsUiState())

        compose.onNodeWithText("Light").assertExists()
        compose.onNodeWithText("Dark").assertExists()
        compose.onNodeWithText("Follow the system").assertExists()
    }

    @Test
    fun `the stored choice is the one that is filled in`() {
        show(SettingsUiState(theme = ThemePreference.DARK))

        compose.onNodeWithTag(SettingsTestTags.theme(ThemePreference.DARK)).assertIsSelected()
        compose.onNodeWithTag(SettingsTestTags.theme(ThemePreference.LIGHT)).assertIsNotSelected()
        compose.onNodeWithTag(SettingsTestTags.theme(ThemePreference.FOLLOW_SYSTEM)).assertIsNotSelected()
    }

    /**
     * FR-U1's default, and what a phone with nothing stored shows. Separate
     * from the case above because a screen that filled in whichever row it drew
     * first would pass that one.
     */
    @Test
    fun `follow the system is what a phone with no choice stored shows`() {
        show(SettingsUiState())

        compose.onNodeWithTag(SettingsTestTags.theme(ThemePreference.FOLLOW_SYSTEM)).assertIsSelected()
        compose.onNodeWithTag(SettingsTestTags.theme(ThemePreference.DARK)).assertIsNotSelected()
    }

    @Test
    fun `tapping a choice reports it`() {
        val events = mutableListOf<SettingsEvent>()
        show(SettingsUiState(), onEvent = { event -> events += event })

        compose.onNodeWithTag(SettingsTestTags.theme(ThemePreference.DARK)).performClick()

        assertThat(events).containsExactly(SettingsEvent.ChooseTheme(ThemePreference.DARK))
    }

    /**
     * Each row reports *its own* preference. Without this, a screen that passed
     * one hard-coded value up from all three rows would pass the test above.
     */
    @Test
    fun `every choice reports the preference it is labelled with`() {
        val events = mutableListOf<SettingsEvent>()
        show(SettingsUiState(), onEvent = { event -> events += event })

        ThemePreference.entries.forEach { theme ->
            compose.onNodeWithTag(SettingsTestTags.theme(theme)).performClick()
        }

        assertThat(events).isEqualTo(ThemePreference.entries.map(SettingsEvent::ChooseTheme))
    }

    /**
     * Choosing the one already chosen is not swallowed. The screen does not get
     * to decide which taps matter: it has no idea whether the store agrees with
     * what it is drawing.
     */
    @Test
    fun `tapping the choice that is already made still reports it`() {
        val events = mutableListOf<SettingsEvent>()
        show(SettingsUiState(theme = ThemePreference.DARK), onEvent = { event -> events += event })

        compose.onNodeWithTag(SettingsTestTags.theme(ThemePreference.DARK)).performClick()

        assertThat(events).containsExactly(SettingsEvent.ChooseTheme(ThemePreference.DARK))
    }

    /** TC-UI-03: the back arrow is the one thing on this screen with no words. */
    @Test
    fun `the way out is announced to a screen reader`() {
        val events = mutableListOf<SettingsEvent>()
        show(SettingsUiState(), onEvent = { event -> events += event })

        compose.onNodeWithContentDescription("Back").assertExists()
        compose.onNodeWithTag(SettingsTestTags.BACK).performClick()

        assertThat(events).containsExactly(SettingsEvent.Back)
    }

    /**
     * NFR-7: the three choices are one radio group, so TalkBack says "2 of 3,
     * selected" rather than reading three unrelated buttons -- and exactly one
     * of them is ever filled in, which is what a radio group means.
     *
     * The group itself is asserted as a *semantics* property and not merely as a
     * node that exists: `selectableGroup()` leaves nothing on screen, so
     * deleting it changes no pixel, no tap and no event. It changes only what a
     * screen reader is told, which is the one thing a test has to look at
     * directly or not at all.
     */
    @Test
    fun `the choices are one radio group with exactly one answer`() {
        show(SettingsUiState(theme = ThemePreference.LIGHT))

        compose
            .onNodeWithTag(SettingsTestTags.THEME_GROUP)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))

        val selected =
            compose.onAllNodes(
                SemanticsMatcher.expectValue(SemanticsProperties.Selected, true),
            )
        selected.assertCountEquals(1)
    }

    /** docs/10 §5.2: 48 dp is the floor for anything the user taps. */
    @Test
    fun `every choice is a 48 dp target`() {
        show(SettingsUiState())

        ThemePreference.entries.forEach { theme ->
            compose
                .onNodeWithTag(SettingsTestTags.theme(theme))
                .assertHeightIsAtLeast(48.dp)
        }
    }

    /** The third choice is the only one whose effect is elsewhere on the phone. */
    @Test
    fun `the screen says what following the system means`() {
        show(SettingsUiState())

        compose
            .onNodeWithText(
                "Follow the system uses your phone's own light or dark setting, including its schedule.",
            ).assertExists()
    }

    /** Where the app's storage limits are stated (ruling, step 2.6b): Privacy, not an empty screen. */
    @Test
    fun `privacy says where scheduled messages are kept and what loses them`() {
        show(SettingsUiState())

        compose.onNodeWithTag(SettingsTestTags.SCHEDULED_STORAGE).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("security key", substring = true).assertExists()
    }

    private fun show(
        state: SettingsUiState,
        onEvent: (SettingsEvent) -> Unit = {},
    ) = compose.setContent {
        SmsOrganizerTheme(dynamicColor = false) {
            SettingsScreen(state = state, onEvent = onEvent)
        }
    }
}
