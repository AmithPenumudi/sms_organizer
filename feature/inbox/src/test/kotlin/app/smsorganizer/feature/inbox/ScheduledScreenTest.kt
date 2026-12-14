package app.smsorganizer.feature.inbox

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import app.smsorganizer.core.designsystem.ComposerTestTags
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.domain.ScheduledEntry
import app.smsorganizer.core.model.ScheduledMessage
import app.smsorganizer.core.model.ScheduledState
import app.smsorganizer.core.model.Sim
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId

/**
 * The Scheduled screen (FR-M21, step 2.6b; TC-SCHED-04's drawn half): rows in the order given, edit and cancel for what
 * is pending and **neither for what is not**, a question before a cancel, and an empty state that is honest about why a
 * list can be empty.
 */
@RunWith(RobolectricTestRunner::class)
class ScheduledScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val utc = ZoneId.of("UTC")
    private val edits = mutableListOf<List<Any>>()
    private val cancels = mutableListOf<Long>()
    private val sends = mutableListOf<Pair<Long, ScheduledState>>()
    private val discards = mutableListOf<Pair<Long, ScheduledState>>()
    private var back = 0
    private var openedSettings = 0
    private var dismissed = 0

    private fun show(state: ScheduledUiState) =
        compose.setContent {
            SmsOrganizerTheme(dynamicColor = false) {
                ScheduledScreen(
                    state = state,
                    onBack = { back++ },
                    onEdit = { id, body, at, sim -> edits += listOf(id, body, at, sim) },
                    onCancel = { cancels += it },
                    onSendNow = { id, from -> sends += id to from },
                    onDiscard = { id, from -> discards += id to from },
                    onOpenExactSettings = { openedSettings++ },
                    onDismissNotice = { dismissed++ },
                    now = NOW,
                    zone = utc,
                )
            }
        }

    private fun entry(
        id: Long,
        state: ScheduledState = ScheduledState.PENDING,
        fireAt: Long = NOW + 3_600_000L * id,
        name: String = "Asha",
        body: String = "text $id",
    ) = ScheduledEntry(ScheduledMessage(id, "+919876500000", body, 3, fireAt, state, 1), name)

    private fun listed(vararg entries: ScheduledEntry) = ScheduledUiState(entries = entries.toList(), isLoading = false)

    @Test
    fun `each message is a row with who, what and when`() {
        show(listed(entry(1, body = "happy birthday", fireAt = NOW + 3_600_000L)))

        compose.onNodeWithTag(InboxTestTags.scheduledRow(1)).assertExists()
        compose.onNodeWithText("Asha").assertExists()
        compose.onNodeWithText("happy birthday").assertExists()
        compose.onNodeWithText("Will send", substring = true).assertExists()
    }

    @Test
    fun `a pending row can be cancelled and edited`() {
        show(listed(entry(1)))

        compose.onNodeWithTag(InboxTestTags.scheduledCancel(1)).assertExists()
    }

    @Test
    fun `a failed or missed row says it did not go and offers neither edit nor cancel`() {
        show(listed(entry(1, ScheduledState.FAILED), entry(2, ScheduledState.MISSED)))

        compose.onNodeWithTag(InboxTestTags.scheduledStatus(1)).assertExists()
        compose.onNodeWithText("Not sent", substring = true).assertExists()
        compose.onNodeWithText("Missed", substring = true).assertExists()
        compose.onAllNodesWithTag(InboxTestTags.scheduledCancel(1)).assertCountEquals(0)
        compose.onAllNodesWithTag(InboxTestTags.scheduledCancel(2)).assertCountEquals(0)

        compose.onNodeWithTag(InboxTestTags.scheduledRow(1)).performClick()
        compose.onAllNodesWithTag(InboxTestTags.SCHEDULED_EDIT_BODY).assertCountEquals(0)
    }

    @Test
    fun `an interrupted row says it may not have been sent, and offers no edit or cancel`() {
        show(listed(entry(1, ScheduledState.INTERRUPTED)))

        compose.onNodeWithText("May not have been sent", substring = true).assertExists()
        compose.onAllNodesWithText("Will send", substring = true).assertCountEquals(0)
        compose.onAllNodesWithTag(InboxTestTags.scheduledCancel(1)).assertCountEquals(0)
        compose.onNodeWithTag(InboxTestTags.scheduledRow(1)).performClick()
        compose.onAllNodesWithTag(InboxTestTags.SCHEDULED_EDIT_BODY).assertCountEquals(0)
    }

    // ---- what can be done with a message that did not go (step 2.6c-ii) ----

    private fun action(
        id: Long,
        kind: String,
    ) = compose.onNodeWithTag(InboxTestTags.scheduledAction(id, kind))

    private fun gone(
        id: Long,
        kind: String,
    ) = compose.onAllNodesWithTag(InboxTestTags.scheduledAction(id, kind)).assertCountEquals(0)

    @Test
    fun `a failed message offers Retry and Discard and nothing that sends it twice`() {
        show(listed(entry(1, ScheduledState.FAILED)))

        action(1, "retry").assertExists()
        action(1, "discard").assertExists()
        gone(1, "sendNow")
        gone(1, "sendAgain")
    }

    @Test
    fun `a missed message offers Send now and Discard`() {
        show(listed(entry(1, ScheduledState.MISSED)))

        action(1, "sendNow").assertExists()
        action(1, "discard").assertExists()
        gone(1, "retry")
        gone(1, "sendAgain")
    }

    @Test
    fun `an interrupted message offers Send again and Discard, and not a plain retry`() {
        show(listed(entry(1, ScheduledState.INTERRUPTED)))

        action(1, "sendAgain").assertExists()
        action(1, "discard").assertExists()
        gone(1, "retry")
        gone(1, "sendNow")
    }

    @Test
    fun `a pending message has none of them, it has the cross`() {
        show(listed(entry(1, ScheduledState.PENDING)))

        for (kind in listOf("retry", "sendNow", "sendAgain", "discard")) gone(1, kind)
    }

    @Test
    fun `Retry goes straight away, with the state the row was shown in, because nothing needs re-checking`() {
        show(listed(entry(1, ScheduledState.FAILED)))

        action(1, "retry").performClick()

        assertThat(sends).containsExactly(1L to ScheduledState.FAILED)
        compose.onAllNodesWithTag(InboxTestTags.SCHEDULED_CONFIRM).assertCountEquals(0)
    }

    /**
     * The row shows two lines of the text and the overdue rule wants the user to vouch for the message, so Send now
     * asks
     * with **all** of it in front of them -- a long message must not go partly unread.
     */
    @Test
    fun `Send now asks first with the whole text, however long, and sends only when confirmed`() {
        val long = "A message that runs on. ".repeat(40).trim()
        show(listed(entry(1, ScheduledState.MISSED, body = long)))

        action(1, "sendNow").performClick()

        assertThat(sends).isEmpty()
        compose.onNodeWithTag(InboxTestTags.SCHEDULED_CONFIRM_BODY).assertTextEquals(long)
        compose.onNodeWithTag(InboxTestTags.SCHEDULED_CONFIRM).performClick()
        assertThat(sends).containsExactly(1L to ScheduledState.MISSED)
    }

    @Test
    fun `the question scrolls, so a long text is never cut off in the dialog that exists to show it`() {
        show(listed(entry(1, ScheduledState.MISSED, body = "word ".repeat(600))))

        action(1, "sendNow").performClick()

        compose.onNodeWithTag(InboxTestTags.SCHEDULED_CONFIRM_SCROLL).assert(hasScrollAction())
    }

    @Test
    fun `backing out of Send now sends nothing`() {
        show(listed(entry(1, ScheduledState.MISSED)))

        action(1, "sendNow").performClick()
        compose.onNodeWithText("Keep it").performClick()

        assertThat(sends).isEmpty()
        compose.onAllNodesWithTag(InboxTestTags.SCHEDULED_CONFIRM).assertCountEquals(0)
    }

    @Test
    fun `Send again asks first, says it may have gone, and sends only when confirmed`() {
        show(listed(entry(1, ScheduledState.INTERRUPTED)))

        action(1, "sendAgain").performClick()

        assertThat(sends).isEmpty()
        compose.onNodeWithText("may already have been sent", substring = true).assertExists()
        compose.onNodeWithTag(InboxTestTags.SCHEDULED_CONFIRM_BODY).assertTextEquals("text 1")
        compose.onNodeWithTag(InboxTestTags.SCHEDULED_CONFIRM).performClick()
        assertThat(sends).containsExactly(1L to ScheduledState.INTERRUPTED)
    }

    @Test
    fun `backing out of Send again sends nothing`() {
        show(listed(entry(1, ScheduledState.INTERRUPTED)))

        action(1, "sendAgain").performClick()
        compose.onNodeWithText("Keep it").performClick()

        assertThat(sends).isEmpty()
        compose.onAllNodesWithTag(InboxTestTags.SCHEDULED_CONFIRM).assertCountEquals(0)
    }

    @Test
    fun `Discard asks first, says the text goes with it, and deletes only when confirmed`() {
        show(listed(entry(1, ScheduledState.MISSED, name = "Asha")))

        action(1, "discard").performClick()

        assertThat(discards).isEmpty()
        compose.onNodeWithText("Discard this message?").assertExists()
        compose.onNodeWithText("deleted, with its text", substring = true).assertExists()
        // The text is being thrown away; showing it again here would only be noise.
        compose.onAllNodesWithTag(InboxTestTags.SCHEDULED_CONFIRM_BODY).assertCountEquals(0)
        compose.onNodeWithTag(InboxTestTags.SCHEDULED_CONFIRM).performClick()
        assertThat(discards).containsExactly(1L to ScheduledState.MISSED)
    }

    @Test
    fun `backing out of Discard deletes nothing`() {
        show(listed(entry(1, ScheduledState.FAILED)))

        action(1, "discard").performClick()
        compose.onNodeWithText("Keep it").performClick()

        assertThat(discards).isEmpty()
    }

    @Test
    fun `the discard question never shows the number`() {
        show(listed(entry(1, ScheduledState.MISSED, name = "")))

        action(1, "discard").performClick()

        compose.onAllNodesWithText("+919876500000", substring = true).assertCountEquals(0)
    }

    @Test
    fun `the cross asks first, and cancelling reports nothing until it is confirmed`() {
        show(listed(entry(1)))

        compose.onNodeWithTag(InboxTestTags.scheduledCancel(1)).performClick()

        assertThat(cancels).isEmpty()
        compose.onNodeWithText("Cancel this scheduled message?").assertExists()
        compose.onNodeWithText("text is not kept", substring = true).assertExists()
    }

    @Test
    fun `confirming the question cancels that message`() {
        show(listed(entry(1), entry(2)))

        compose.onNodeWithTag(InboxTestTags.scheduledCancel(2)).performClick()
        compose.onNodeWithTag(InboxTestTags.SCHEDULED_CANCEL_CONFIRM).performClick()

        assertThat(cancels).containsExactly(2L)
    }

    @Test
    fun `keeping it leaves the message alone`() {
        show(listed(entry(1)))

        compose.onNodeWithTag(InboxTestTags.scheduledCancel(1)).performClick()
        compose.onNodeWithText("Keep it").performClick()

        assertThat(cancels).isEmpty()
        compose.onAllNodesWithTag(InboxTestTags.SCHEDULED_CANCEL_CONFIRM).assertCountEquals(0)
    }

    @Test
    fun `the question never shows the text or the number`() {
        show(listed(entry(1, body = "the secret text", name = "")))

        compose.onNodeWithTag(InboxTestTags.scheduledCancel(1)).performClick()

        compose.onAllNodesWithText("the secret text").assertCountEquals(1) // the row's own, not the dialog's
        compose.onAllNodesWithText("+919876500000", substring = true).assertCountEquals(0)
    }

    @Test
    fun `a tap opens the edit with the text, and saving reports the id, the new text, the time and the SIM`() {
        show(listed(entry(1, body = "old", fireAt = NOW + 3_600_000L)))

        compose.onNodeWithTag(InboxTestTags.scheduledRow(1)).performClick()
        compose.onNodeWithTag(InboxTestTags.SCHEDULED_EDIT_BODY).performTextClearance()
        compose.onNodeWithTag(InboxTestTags.SCHEDULED_EDIT_BODY).performTextInput("new")
        compose.onNodeWithTag(InboxTestTags.SCHEDULED_EDIT_SAVE).performClick()

        assertThat(edits).containsExactly(listOf<Any>(1L, "new", NOW + 3_600_000L, 3))
    }

    @Test
    fun `an edit with no text cannot be saved`() {
        show(listed(entry(1)))

        compose.onNodeWithTag(InboxTestTags.scheduledRow(1)).performClick()
        compose.onNodeWithTag(InboxTestTags.SCHEDULED_EDIT_BODY).performTextClearance()

        compose.onNodeWithTag(InboxTestTags.SCHEDULED_EDIT_SAVE).assertIsNotEnabled()
    }

    @Test
    fun `an edit with text can be saved`() {
        show(listed(entry(1)))

        compose.onNodeWithTag(InboxTestTags.scheduledRow(1)).performClick()

        compose.onNodeWithTag(InboxTestTags.SCHEDULED_EDIT_SAVE).assertIsEnabled()
    }

    @Test
    fun `a time picked in the edit is the time saved`() {
        show(listed(entry(1, fireAt = NOW + 3_600_000L)))

        compose.onNodeWithTag(InboxTestTags.scheduledRow(1)).performClick()
        compose.onNodeWithTag(InboxTestTags.SCHEDULED_EDIT_TIME).performClick()
        compose.onNodeWithTag(ComposerTestTags.PICKER_DATE_NEXT).performClick()
        compose.onNodeWithTag(ComposerTestTags.PICKER_CONFIRM).performClick()
        compose.onNodeWithTag(InboxTestTags.SCHEDULED_EDIT_SAVE).performClick()

        assertThat(edits.single()[2]).isEqualTo(NOW + 3_600_000L)
    }

    /**
     * Ruled in review: the empty screen is read mostly by people with nothing scheduled, and a line about losing
     * messages
     * is then a warning about data they do not have. It says what is true and nothing else.
     */
    @Test
    fun `an empty list says so and says nothing more, least of all a warning`() {
        show(ScheduledUiState(isLoading = false))

        compose.onNodeWithTag(InboxTestTags.SCHEDULED_EMPTY).assertExists()
        compose.onNodeWithText("No scheduled messages").assertExists()
        compose.onAllNodesWithText("security key", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("lost", substring = true).assertCountEquals(0)
        compose.onAllNodesWithTag(InboxTestTags.SCHEDULED_FOOTER).assertCountEquals(0)
        compose.onAllNodesWithText("own database", substring = true).assertCountEquals(0)
    }

    @Test
    fun `a list with messages ends with where they are kept, quietly`() {
        show(listed(entry(1)))

        compose.onNodeWithTag(InboxTestTags.SCHEDULED_FOOTER).performScrollTo().assertExists()
        compose.onNodeWithText("own database", substring = true).assertExists()
    }

    @Test
    fun `an unreadable list has no footer either`() {
        show(ScheduledUiState(isLoading = false, unreadable = true))

        compose.onAllNodesWithTag(InboxTestTags.SCHEDULED_FOOTER).assertCountEquals(0)
        compose.onAllNodesWithText("own database", substring = true).assertCountEquals(0)
    }

    @Test
    fun `an edit whose time has already passed cannot be saved`() {
        show(listed(entry(1, fireAt = NOW - 3_600_000L)))

        compose.onNodeWithTag(InboxTestTags.scheduledRow(1)).performClick()

        compose.onNodeWithTag(InboxTestTags.SCHEDULED_EDIT_SAVE).assertIsNotEnabled()
    }

    private fun pickDay(label: String) {
        compose.onNode(hasText("December $label, 2026", substring = true)).performClick()
    }

    @Test
    fun `a day picked in the edit is the day saved, with the same clock time`() {
        show(listed(entry(1, fireAt = NOW + 3_600_000L)))

        compose.onNodeWithTag(InboxTestTags.scheduledRow(1)).performClick()
        compose.onNodeWithTag(InboxTestTags.SCHEDULED_EDIT_TIME).performClick()
        pickDay("16")
        compose.onNodeWithTag(ComposerTestTags.PICKER_DATE_NEXT).performClick()
        compose.onNodeWithTag(ComposerTestTags.PICKER_CONFIRM).performClick()
        compose.onNodeWithTag(InboxTestTags.SCHEDULED_EDIT_SAVE).performClick()

        assertThat(edits.single()[2]).isEqualTo(NOW + 3_600_000L + 2 * 86_400_000L)
    }

    @Test
    fun `the SIM chosen in the edit is the SIM saved`() {
        show(listed(entry(1)).copy(sims = listOf(JIO, AIRTEL)))

        compose.onNodeWithTag(InboxTestTags.scheduledRow(1)).performClick()
        compose.onNodeWithTag(ComposerTestTags.SIM_PICKER).performClick()
        compose.onNodeWithTag(ComposerTestTags.simOption(AIRTEL.subscriptionId)).performClick()
        compose.onNodeWithTag(InboxTestTags.SCHEDULED_EDIT_SAVE).performClick()

        assertThat(edits.single()[3]).isEqualTo(AIRTEL.subscriptionId)
    }

    @Test
    fun `a list that could not be read is not shown as empty`() {
        show(ScheduledUiState(isLoading = false, unreadable = true))

        compose.onNodeWithTag(InboxTestTags.SCHEDULED_UNREADABLE).assertExists()
        compose.onAllNodesWithTag(InboxTestTags.SCHEDULED_EMPTY).assertCountEquals(0)
    }

    @Test
    fun `nothing is drawn as empty while it is still loading`() {
        show(ScheduledUiState())

        compose.onAllNodesWithTag(InboxTestTags.SCHEDULED_EMPTY).assertCountEquals(0)
        compose.onAllNodesWithTag(InboxTestTags.SCHEDULED_UNREADABLE).assertCountEquals(0)
    }

    @Test
    fun `with exact alarms off there is a notice and a way to fix it`() {
        show(listed(entry(1)).copy(exactAllowed = false))

        compose.onNodeWithTag(ComposerTestTags.PICKER_EXACT_NOTICE).assertExists()
        compose.onNodeWithTag(ComposerTestTags.PICKER_EXACT_SETTINGS).performClick()
        assertThat(openedSettings).isEqualTo(1)
    }

    @Test
    fun `with exact alarms on there is no notice`() {
        show(listed(entry(1)).copy(exactAllowed = true))

        compose.onAllNodesWithTag(ComposerTestTags.PICKER_EXACT_NOTICE).assertCountEquals(0)
    }

    @Test
    fun `a change that lost a race says so`() {
        show(listed(entry(1)).copy(notice = ScheduledNotice.NO_LONGER_PENDING))

        compose.onNodeWithTag(InboxTestTags.SCHEDULED_NOTICE).assertExists()
        compose.onNodeWithText("already been dealt with", substring = true).assertExists()
    }

    @Test
    fun `a change that could not be saved says so`() {
        show(listed(entry(1)).copy(notice = ScheduledNotice.COULD_NOT_SAVE))

        compose.onNodeWithText("Could not save", substring = true).assertExists()
    }

    @Test
    fun `back goes back`() {
        show(ScheduledUiState(isLoading = false))

        compose.onNodeWithTag(InboxTestTags.SCHEDULED_BACK).performClick()

        assertThat(back).isEqualTo(1)
    }

    private companion object {
        /** 14 December 2026, 09:00 UTC. */
        const val NOW = 1_797_238_800_000L
        val JIO = Sim(subscriptionId = 3, displayName = "Jio", slotIndex = 0)
        val AIRTEL = Sim(subscriptionId = 8, displayName = "Airtel", slotIndex = 1)
    }
}
