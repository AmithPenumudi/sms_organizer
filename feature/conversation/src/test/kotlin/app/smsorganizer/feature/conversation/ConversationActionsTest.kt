package app.smsorganizer.feature.conversation

import android.content.ClipDescription
import android.content.ClipboardManager
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.model.DeliveryStatus
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.Sim
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.ZoneId

/**
 * What a bubble's long press offers: **TC-FWD-02** (copy) and **TC-DET-01**
 * (details), step 1.7a.
 *
 * Its own class rather than more of `ConversationScreenTest`, which detekt
 * already calls too large: that one is about the thread -- its states, its day
 * headings, its composer and what TalkBack hears -- and this is about one
 * message and the two things that can be done to it.
 *
 * The time zone is pinned to UTC for `ConversationScreenTest`'s reason, and it
 * matters more here: a details screen shows an exact date and time, so a test
 * left on the host's zone would assert a different hour in London and in
 * Kolkata. Every address and body is synthetic (CLAUDE.md).
 */
@RunWith(RobolectricTestRunner::class)
class ConversationActionsTest {
    @get:Rule
    val compose = createComposeRule()

    /**
     * The tap is the gesture, and TalkBack's "activate" is the same thing, so
     * the menu needs no second way in (NFR-7). It was the long press in 1.7a;
     * 1.7d took that gesture for selection, because a long press cannot mean
     * both "select this" and "open the menu".
     */
    @Test
    fun `a tap on a bubble offers copy and details`() {
        show(state(messages = listOf(received())))

        compose.onNodeWithTag(ConversationTestTags.actions(MessageKind.SMS, 1)).performClick()

        compose.onNodeWithTag(ConversationTestTags.copy(MessageKind.SMS, 1)).assertExists()
        compose.onNodeWithTag(ConversationTestTags.details(MessageKind.SMS, 1)).assertExists()
    }

    /**
     * The other half of that swap, asserted here rather than left to
     * `ConversationSelectionTest`: this is the file that owns the menu, and a
     * long press quietly growing the menu back is exactly the regression the
     * swap is vulnerable to (step 1.7d).
     *
     * Only the absence, because this file's [show] gives the screen no
     * selection to put on screen -- that the long press *selects* is
     * `ConversationSelectionTest`, which keeps the selection in state.
     */
    @Test
    fun `a long press offers no menu`() {
        show(state(messages = listOf(received())))

        compose.onNodeWithTag(ConversationTestTags.actions(MessageKind.SMS, 1)).performTouchInput { longClick() }

        compose.onAllNodesWithTag(ConversationTestTags.copy(MessageKind.SMS, 1)).assertCountEquals(0)
        compose.onAllNodesWithTag(ConversationTestTags.details(MessageKind.SMS, 1)).assertCountEquals(0)
    }

    /** TC-FWD-02, first half. */
    @Test
    fun `copy puts exactly the message body on the clipboard`() {
        show(state(messages = listOf(received())))

        openMenu()
        compose.onNodeWithTag(ConversationTestTags.copy(MessageKind.SMS, 1)).performClick()

        // Exactly: no sender in front of it, no time after it, nothing trimmed.
        assertThat(clipboardText()).isEqualTo("See you at 7")
    }

    /**
     * TC-FWD-02, second half. The flag is API 33, so the level is pinned here
     * rather than left to whatever Robolectric defaults to -- and whether the
     * version guard exists at all is `SensitiveClipboardTest`'s question, at
     * the layer that holds it.
     */
    @Test
    @Config(sdk = [33, 36])
    fun `copying a message holding an OTP marks the clipboard sensitive`() {
        show(state(messages = listOf(received().copy(body = "482913 is your OTP for HDFC Bank."))))

        openMenu()
        compose.onNodeWithTag(ConversationTestTags.copy(MessageKind.SMS, 1)).performClick()

        assertThat(isClipboardSensitive()).isTrue()
    }

    @Test
    @Config(sdk = [33, 36])
    fun `copying an ordinary message does not mark the clipboard sensitive`() {
        show(state(messages = listOf(received())))

        openMenu()
        compose.onNodeWithTag(ConversationTestTags.copy(MessageKind.SMS, 1)).performClick()

        // A warning on every message is a warning about nothing, and the body
        // is still what the user asked for.
        assertThat(isClipboardSensitive()).isFalse()
        assertThat(clipboardText()).isEqualTo("See you at 7")
    }

    /**
     * 1.6c's survivor, not rediscovered: a menu left open hangs over whatever
     * answers the tap -- here, the dialog the other item opens.
     */
    @Test
    fun `choosing an item closes the menu behind it`() {
        show(state(messages = listOf(received())))

        openMenu()
        compose.onNodeWithTag(ConversationTestTags.details(MessageKind.SMS, 1)).performClick()

        compose.onAllNodesWithTag(ConversationTestTags.copy(MessageKind.SMS, 1)).assertCountEquals(0)
    }

    /** TC-DET-01: both times, the SIM, and the sender as it arrived. */
    @Test
    fun `details show the two times, the SIM and the address it came from`() {
        show(
            state(
                messages = listOf(received().copy(address = "AX-HDFCBK-T", subscriptionId = JIO.subscriptionId)),
                sims = listOf(JIO, AIRTEL),
            ),
        )

        openDetails()

        compose.onNodeWithTag(ConversationTestTags.DETAILS).assertExists()
        compose.onNodeWithText(detailTime(SENT_MS, UTC)).assertExists()
        compose.onNodeWithText(detailTime(RECEIVED_MS, UTC)).assertExists()
        compose.onNodeWithText("Jio").assertExists()
        // Unresolved, which is what FR-M20 asks for: the thread above may be
        // titled with a contact's name.
        compose.onNodeWithText("AX-HDFCBK-T").assertExists()
    }

    /**
     * The sharp edge of TC-DET-01: a message with no delivery report says so
     * rather than showing a blank.
     */
    @Test
    fun `details say there is no delivery report rather than leaving it empty`() {
        show(state(messages = listOf(sent())))

        openDetails(id = 2)

        compose.onNodeWithText("No delivery report").assertExists()
    }

    @Test
    fun `details of a sent message that was delivered say so`() {
        show(state(messages = listOf(delivered())))

        openDetails(id = 2)

        compose.onNodeWithTag(ConversationTestTags.DETAILS).assertExists()
        // One node, not two: the bubble under the dialog says "Delivered" as
        // well, but a bubble clears its own semantics and speaks as one
        // description, so the word in the merged tree is the dialog's line.
        compose.onAllNodesWithText("Delivered").assertCountEquals(1)
    }

    @Test
    fun `details say unknown for a sent time nothing recorded`() {
        show(state(messages = listOf(received().copy(sentAt = null))))

        openDetails()

        compose.onNodeWithText("Unknown").assertExists()
        // And the time that *is* known is still there, so "unknown" is one line
        // and not the whole screen.
        compose.onNodeWithText(detailTime(RECEIVED_MS, UTC)).assertExists()
    }

    @Test
    fun `details say no SIM was recorded when the row carried none`() {
        show(state(messages = listOf(received()), sims = listOf(JIO, AIRTEL)))

        openDetails()

        compose.onNodeWithText("Not recorded").assertExists()
    }

    @Test
    fun `details say a SIM has gone when the phone no longer has it`() {
        show(state(messages = listOf(received().copy(subscriptionId = 77)), sims = listOf(JIO, AIRTEL)))

        openDetails()

        compose.onNodeWithText("A SIM no longer in this phone").assertExists()
    }

    /**
     * NFR-7, and the thing the baseline found: at this font scale five labelled
     * rows do not fit in the height a dialog is allowed, and before the body
     * was made to scroll the last two were cut off with nothing to say so.
     *
     * `performScrollTo` is what pins it: it throws when the node has no
     * scrollable ancestor, so deleting the scroll fails this rather than
     * quietly clipping a line again.
     */
    @Test
    @Config(fontScale = 2f)
    fun `every detail is reachable at double font size`() {
        show(state(messages = listOf(sent())))

        openDetails(id = 2)

        compose.onNodeWithText("No delivery report").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `closing the details leaves the thread showing`() {
        show(state(messages = listOf(received())))
        openDetails()

        compose.onNodeWithTag(ConversationTestTags.DETAILS_CLOSE).performClick()

        compose.onAllNodesWithTag(ConversationTestTags.DETAILS).assertCountEquals(0)
        compose.onNodeWithText("See you at 7", useUnmergedTree = true).assertExists()
    }

    private fun openMenu(
        kind: MessageKind = MessageKind.SMS,
        id: Long = 1,
    ) = compose.onNodeWithTag(ConversationTestTags.actions(kind, id)).performClick()

    private fun openDetails(
        kind: MessageKind = MessageKind.SMS,
        id: Long = 1,
    ) {
        openMenu(kind, id)
        compose.onNodeWithTag(ConversationTestTags.details(kind, id)).performClick()
    }

    private fun clipboard(): ClipboardManager =
        RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java)

    private fun clipboardText(): String =
        clipboard()
            .primaryClip
            ?.getItemAt(0)
            ?.text
            .toString()

    private fun isClipboardSensitive(): Boolean =
        clipboard()
            .primaryClip
            ?.description
            ?.extras
            ?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true

    private fun show(state: ConversationUiState) =
        compose.setContent {
            SmsOrganizerTheme {
                ConversationScreen(
                    state = state,
                    onBack = {},
                    onDraftChange = {},
                    onSelectSim = {},
                    onSend = {},
                    onRetry = {},
                    onDownload = {},
                    onBlockSender = {},
                    onForward = {},
                    onToggleSelection = {},
                    onClearSelection = {},
                    onDeleteSelected = {},
                    onMarkSelectedRead = {},
                    onUndoDelete = {},
                    now = NOW,
                    zone = UTC,
                )
            }
        }

    private fun state(
        messages: List<Message>,
        sims: List<Sim> = emptyList(),
    ) = ConversationUiState(
        title = "Sakura",
        messages = messages,
        isLoading = false,
        sims = sims,
    )

    private fun received() =
        Message(
            id = 1,
            threadId = 7,
            address = "+919876500000",
            body = "See you at 7",
            timestamp = RECEIVED_MS,
            // The sender's network's claim, which is a different clock from the
            // one above: the pair is what FR-M20 shows and what a details
            // screen can get the wrong way round.
            sentAt = SENT_MS,
            box = MessageBox.INBOX,
            isRead = true,
        )

    private fun sent() = received().copy(id = 2, body = "On my way", box = MessageBox.SENT, sentAt = null)

    private fun delivered() = sent().copy(delivery = DeliveryStatus.DELIVERED)

    private companion object {
        val UTC: ZoneId = ZoneId.of("UTC")

        val JIO = Sim(subscriptionId = 3, displayName = "Jio", slotIndex = 0)
        val AIRTEL = Sim(subscriptionId = 8, displayName = "Airtel", slotIndex = 1)

        /** 5 December 2026: 17:00 UTC now, a message at 09:41, sent 90 s earlier. */
        const val NOW = 1_796_490_000_000L
        const val RECEIVED_MS = 1_796_463_660_000L
        const val SENT_MS = 1_796_463_570_000L
    }
}
