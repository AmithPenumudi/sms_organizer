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
import app.smsorganizer.core.model.ScheduleNotice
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

    @Test
    fun `the clock beside send is there to be used only when there is something to send`() {
        show(ComposeUiState(recipient = "123", draft = "hi"))
        compose.onNodeWithTag(ComposerTestTags.SCHEDULE).assertIsEnabled()
    }

    @Test
    fun `nothing written means nothing to schedule`() {
        show(ComposeUiState(recipient = "123"))
        compose.onNodeWithTag(ComposerTestTags.SCHEDULE).assertIsNotEnabled()
    }

    @Test
    fun `nobody to send to means nothing to schedule`() {
        show(ComposeUiState(draft = "hi"))
        compose.onNodeWithTag(ComposerTestTags.SCHEDULE).assertIsNotEnabled()
    }

    @Test
    fun `a screen that cannot schedule draws no clock`() {
        compose.setContent {
            SmsOrganizerTheme(dynamicColor = false) {
                ComposeScreen(
                    state = ComposeUiState(recipient = "123", draft = "hi"),
                    onBack = {},
                    onRecipientChange = {},
                    onDraftChange = {},
                    onSelectSim = {},
                    onSend = {},
                )
            }
        }
        compose.onAllNodesWithTag(ComposerTestTags.SCHEDULE).assertCountEquals(0)
    }

    @Test
    fun `choosing a time from the clock reports that time and sends nothing`() {
        val events = Events()
        show(ComposeUiState(recipient = "123", draft = "hi"), events)

        compose.onNodeWithTag(ComposerTestTags.SCHEDULE).performClick()
        compose.onNodeWithTag(ComposerTestTags.PICKER_DATE_NEXT).performClick()
        compose.onNodeWithTag(ComposerTestTags.PICKER_CONFIRM).performClick()

        assertThat(events.scheduled).containsExactly(NOW + 3_600_000L)
        assertThat(events.sends).isEqualTo(0)
    }

    @Test
    fun `cancelling the picker schedules nothing`() {
        val events = Events()
        show(ComposeUiState(recipient = "123", draft = "hi"), events)

        compose.onNodeWithTag(ComposerTestTags.SCHEDULE).performClick()
        compose.onNodeWithText("Cancel").performClick()

        assertThat(events.scheduled).isEmpty()
    }

    private fun openPicker(exactAllowed: Boolean) {
        compose.setContent {
            SmsOrganizerTheme(dynamicColor = false) {
                ComposeScreen(
                    state = ComposeUiState(recipient = "123", draft = "hi"),
                    onBack = {},
                    onRecipientChange = {},
                    onDraftChange = {},
                    onSelectSim = {},
                    onSend = {},
                    onSchedule = {},
                    exactAllowed = { exactAllowed },
                    now = { NOW },
                )
            }
        }
        compose.onNodeWithTag(ComposerTestTags.SCHEDULE).performClick()
        compose.onNodeWithTag(ComposerTestTags.PICKER_DATE_NEXT).performClick()
    }

    @Test
    fun `the picker says exact times are off when the screen's answer is no`() {
        openPicker(exactAllowed = false)
        compose.onNodeWithTag(ComposerTestTags.PICKER_EXACT_NOTICE).assertExists()
    }

    @Test
    fun `the picker says nothing about exact times when the screen's answer is yes`() {
        openPicker(exactAllowed = true)
        compose.onAllNodesWithTag(ComposerTestTags.PICKER_EXACT_NOTICE).assertCountEquals(0)
    }

    @Test
    fun `a stored schedule says when, and a failed one says nothing was scheduled`() {
        show(
            ComposeUiState(
                recipient = "123",
                draft = "hi",
                scheduleNotice = ScheduleNotice.Scheduled(NOW + 3_600_000L),
            ),
        )
        compose.onNodeWithTag(ComposerTestTags.SCHEDULE_NOTICE).assertExists()
    }

    @Test
    fun `a pressed schedule that failed is said too`() {
        show(ComposeUiState(recipient = "123", draft = "hi", scheduleNotice = ScheduleNotice.Failed))
        compose.onNodeWithText("Could not schedule", substring = true).assertExists()
    }

    /**
     * Five callbacks would be five defaulted parameters on [show], which detekt
     * counts as a long parameter list, so they travel together.
     */
    private class Events {
        val recipients = mutableListOf<String>()
        val drafts = mutableListOf<String>()
        val selectedSims = mutableListOf<Int>()
        val scheduled = mutableListOf<Long>()
        var sends = 0
        var picks = 0
        var backs = 0
    }

    /** TC-CONT-04. */
    @Test
    fun `the icon in the recipient box asks for the contact picker`() {
        val events = Events()
        show(ComposeUiState(), events)

        compose.onNodeWithTag(ComposeTestTags.PICK_CONTACT, useUnmergedTree = true).performClick()

        assertThat(events.picks).isEqualTo(1)
    }

    /** TC-CONT-04. */
    @Test
    fun `a failed pick is said under the box, and not otherwise`() {
        show(ComposeUiState(contactPickFailed = true))

        compose.onNodeWithText(FAILED).assertExists()
    }

    @Test
    fun `nothing is said about contacts before anything failed`() {
        show(ComposeUiState())

        compose.onNodeWithText(FAILED).assertDoesNotExist()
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
                    onSchedule = { events.scheduled += it },
                    onPickContact = { events.picks++ },
                    now = { NOW },
                )
            }
        }
    }

    private companion object {
        const val FAILED = "Couldn't get a number from contacts. Type it instead."

        /** 14 December 2026, 09:00 UTC: whole minutes, so the picker's round trip is exact. */
        const val NOW = 1_797_238_800_000L

        val JIO = Sim(subscriptionId = 3, displayName = "Jio", slotIndex = 0)
        val AIRTEL = Sim(subscriptionId = 8, displayName = "Airtel", slotIndex = 1)
    }
}
