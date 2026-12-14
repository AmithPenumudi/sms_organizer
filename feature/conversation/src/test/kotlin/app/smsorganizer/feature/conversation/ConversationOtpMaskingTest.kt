package app.smsorganizer.feature.conversation

import android.content.ClipboardManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.smsorganizer.core.designsystem.LocalMaskOtp
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.domain.MASK
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.ZoneId

/**
 * One-time codes masked until tapped while a call is in progress (FR-S11,
 * TC-CALL-05, step 2.3b): in the bubble, in the chip, and in **everything the bubble
 * hands on** -- its Copy and its Forward -- because a mask with a menu item that
 * walks round it is a mask for show.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ConversationOtpMaskingTest {
    @get:Rule
    val compose = createComposeRule()

    private val body = "482913 is your OTP for HDFC Bank. Do not share."
    private val ref = MessageRef(1, MessageKind.SMS)
    private var masking by mutableStateOf(true)
    private val forwarded = mutableListOf<Message>()

    @Test
    fun `while masked the bubble and the chip show no code`() {
        show()

        compose.onNodeWithText("$MASK is your OTP for HDFC Bank. Do not share.", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Show code").assertIsDisplayed()
        compose.onNodeWithText("482913", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `the first tap shows the code and copies nothing`() {
        show()

        compose.onNodeWithTag(ConversationTestTags.otpChip(MessageKind.SMS, 1)).performClick()

        compose.onNodeWithText(body, useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Copy 482913").assertIsDisplayed()
        assertThat(clipboard().primaryClip).isNull()
    }

    @Test
    fun `once shown, the chip copies exactly the code`() {
        show()
        val chip = compose.onNodeWithTag(ConversationTestTags.otpChip(MessageKind.SMS, 1))

        chip.performClick()
        chip.performClick()

        assertThat(
            clipboard()
                .primaryClip
                ?.getItemAt(0)
                ?.text
                .toString(),
        ).isEqualTo("482913")
    }

    @Test
    fun `with masking off nothing is hidden`() {
        masking = false
        show()

        compose.onNodeWithText(body, useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Copy 482913").assertIsDisplayed()
    }

    /** The way round: tap the bubble, choose Copy, paste the whole message to the caller. */
    @Test
    fun `while masked the bubble's Copy copies the masked words, not the code`() {
        show()

        compose.onNodeWithTag(ConversationTestTags.actions(MessageKind.SMS, 1)).performClick()
        compose.onNodeWithTag(ConversationTestTags.copy(MessageKind.SMS, 1)).performClick()

        val copied =
            clipboard()
                .primaryClip
                ?.getItemAt(0)
                ?.text
                .toString()
        assertThat(copied).doesNotContain("482913")
        assertThat(copied).contains(MASK)
    }

    @Test
    fun `while masked Forward hands on the masked words`() {
        show()

        compose.onNodeWithTag(ConversationTestTags.actions(MessageKind.SMS, 1)).performClick()
        compose.onNodeWithTag(ConversationTestTags.forward(MessageKind.SMS, 1)).performClick()

        assertThat(forwarded.single().body).doesNotContain("482913")
    }

    /** A reveal is for this call: when masking ends and starts again, the code is hidden again. */
    @Test
    fun `a revealed code is hidden again when masking comes back`() {
        show()
        compose.onNodeWithTag(ConversationTestTags.otpChip(MessageKind.SMS, 1)).performClick()
        compose.onNodeWithText(body, useUnmergedTree = true).assertExists()

        masking = false
        compose.waitForIdle()
        masking = true
        compose.waitForIdle()

        compose.onNodeWithText("482913", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    /** The scan has not reached this message, so it has no label and no chip, but its words hold a code. */
    @Test
    fun `an unlabelled message whose words hold a code is hidden too, and has no chip`() {
        show(otps = emptyMap())

        compose.onNodeWithText("$MASK is your OTP for HDFC Bank. Do not share.", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("482913", substring = true, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag(ConversationTestTags.otpChip(MessageKind.SMS, 1)).assertDoesNotExist()
    }

    /** What TalkBack reads while masked must not say the code either. */
    @Test
    fun `the masked chip's description does not say the code`() {
        show()

        compose.onNodeWithContentDescription("482913", substring = true, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Show the code", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test
    fun `a message with no code is not touched while masking`() {
        show(otps = emptyMap(), text = "Dinner at 7?")

        compose.onNodeWithText("Dinner at 7?", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(ConversationTestTags.otpChip(MessageKind.SMS, 1)).assertDoesNotExist()
    }

    private fun show(
        otps: Map<MessageRef, String> = mapOf(ref to "482913"),
        text: String = body,
    ) = compose.setContent {
        SmsOrganizerTheme {
            CompositionLocalProvider(LocalMaskOtp provides masking) {
                ConversationScreen(
                    state =
                        ConversationUiState(
                            title = "HDFC",
                            isLoading = false,
                            messages = listOf(message(text)),
                            otps = otps,
                        ),
                    onBack = {},
                    onDraftChange = {},
                    onSelectSim = {},
                    onSend = {},
                    onRetry = {},
                    onDownload = {},
                    onBlockSender = {},
                    onForward = { forwarded += it },
                    onToggleSelection = {},
                    onClearSelection = {},
                    onDeleteSelected = {},
                    onMarkSelectedRead = {},
                    onUndoDelete = {},
                    now = NOW,
                    zone = ZoneId.of("UTC"),
                )
            }
        }
    }

    private fun message(text: String) =
        Message(
            id = 1,
            threadId = 7,
            address = "VM-HDFCBK-T",
            body = text,
            timestamp = NOW - 60_000,
            box = MessageBox.INBOX,
            isRead = true,
        )

    private fun clipboard(): ClipboardManager =
        RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java)

    private companion object {
        const val NOW = 1_764_000_000_000L
    }
}
