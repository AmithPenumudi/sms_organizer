package app.smsorganizer.feature.compose

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.smsorganizer.core.designsystem.ComposerTestTags
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.model.Sim
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The new-message screen's states and its accessibility contract -- the drawn
 * half of TC-TX-05. TC-UI-02, the screenshots, is `ComposeScreenshotTest`.
 */
@RunWith(RobolectricTestRunner::class)
class ComposeScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `an empty composer says what it is`() {
        show(ComposeUiState())

        compose.onNodeWithText("New message").assertExists()
        compose.onNodeWithText("To").assertExists()
    }

    /** What a `SENDTO` from another app looks like when it lands (FR-M8). */
    @Test
    fun `a recipient and a message from an intent are shown, ready to send`() {
        show(ComposeUiState(recipient = "+919876500000", draft = "dinner at 8?"))

        compose.onNodeWithText("+919876500000").assertExists()
        compose.onNodeWithText("dinner at 8?").assertExists()
        compose.onNodeWithTag(ComposerTestTags.SEND).assertIsEnabled()
    }

    @Test
    fun `nothing written means nothing to send`() {
        show(ComposeUiState(recipient = "123"))

        compose.onNodeWithTag(ComposerTestTags.SEND).assertIsNotEnabled()
    }

    @Test
    fun `nobody to send to means nothing to send`() {
        show(ComposeUiState(draft = "shared from a browser"))

        compose.onNodeWithTag(ComposerTestTags.SEND).assertIsNotEnabled()
    }

    @Test
    fun `typing a recipient reports it`() {
        val events = Events()
        show(ComposeUiState(), events)

        compose.onNodeWithTag(ComposeTestTags.RECIPIENT).performTextInput("123")

        assertThat(events.recipients).containsExactly("123")
    }

    @Test
    fun `typing a message reports it`() {
        val events = Events()
        show(ComposeUiState(recipient = "123"), events)

        compose.onNodeWithTag(ComposerTestTags.DRAFT).performTextInput("hi")

        assertThat(events.drafts).containsExactly("hi")
    }

    @Test
    fun `pressing send asks for the message to be sent`() {
        val events = Events()
        show(ComposeUiState(recipient = "123", draft = "hi"), events)

        compose.onNodeWithTag(ComposerTestTags.SEND).performClick()

        assertThat(events.sends).isEqualTo(1)
    }

    @Test
    fun `pressing back goes back`() {
        val events = Events()
        show(ComposeUiState(), events)

        compose.onNodeWithTag(ComposeTestTags.BACK).performClick()

        assertThat(events.backs).isEqualTo(1)
    }

    /** NFR-7: the one control on this screen with no words of its own. */
    @Test
    fun `back is reachable by name`() {
        show(ComposeUiState())

        compose.onNodeWithContentDescription("Back").assertExists()
    }

    @Test
    fun `a phone with one SIM is offered no picker`() {
        show(ComposeUiState(recipient = "123", sims = listOf(JIO)))

        compose.onAllNodesWithTag(ComposerTestTags.SIM_PICKER).assertCountEquals(0)
    }

    @Test
    fun `a phone with two SIMs is offered a picker, showing the one it would use`() {
        show(
            ComposeUiState(
                recipient = "123",
                sims = listOf(JIO, AIRTEL),
                sendingSubscriptionId = AIRTEL.subscriptionId,
            ),
        )

        compose.onNodeWithTag(ComposerTestTags.SIM_PICKER).assertExists()
        compose.onNodeWithText("Airtel").assertExists()
    }

    @Test
    fun `choosing a SIM names the subscription it would send on`() {
        val events = Events()
        show(ComposeUiState(recipient = "123", sims = listOf(JIO, AIRTEL)), events)

        compose.onNodeWithTag(ComposerTestTags.SIM_PICKER).performClick()
        compose.onNodeWithTag(ComposerTestTags.simOption(AIRTEL.subscriptionId)).performClick()

        assertThat(events.selectedSims).containsExactly(AIRTEL.subscriptionId)
    }

    /**
     * A SIM the platform named nothing is named by its slot, counted from 1 the
     * way the phone's own Settings counts it. The shared `simLabel` does this,
     * so the badge under a sent bubble reads the same way.
     */
    @Test
    fun `a SIM with no name is named by its slot`() {
        show(
            ComposeUiState(
                recipient = "123",
                sims = listOf(JIO.copy(displayName = ""), AIRTEL),
                sendingSubscriptionId = JIO.subscriptionId,
            ),
        )

        compose.onNodeWithText("SIM 1").assertExists()
    }

    /**
     * Five callbacks would be five defaulted parameters on [show], which detekt
     * counts as a long parameter list, so they travel together.
     */
    private class Events {
        val recipients = mutableListOf<String>()
        val drafts = mutableListOf<String>()
        val selectedSims = mutableListOf<Int>()
        var sends = 0
        var backs = 0
    }

    private fun show(
        state: ComposeUiState,
        events: Events = Events(),
    ) {
        compose.setContent {
            SmsOrganizerTheme(dynamicColor = false) {
                ComposeScreen(
                    state = state,
                    onBack = { events.backs++ },
                    onRecipientChange = { events.recipients += it },
                    onDraftChange = { events.drafts += it },
                    onSelectSim = { events.selectedSims += it },
                    onSend = { events.sends++ },
                )
            }
        }
    }

    private companion object {
        val JIO = Sim(subscriptionId = 3, displayName = "Jio", slotIndex = 0)
        val AIRTEL = Sim(subscriptionId = 8, displayName = "Airtel", slotIndex = 1)
    }
}
