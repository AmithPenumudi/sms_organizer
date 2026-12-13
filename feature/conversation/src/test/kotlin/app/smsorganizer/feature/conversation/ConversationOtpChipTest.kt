package app.smsorganizer.feature.conversation

import android.content.ClipDescription
import android.content.ClipboardManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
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
 * The OTP chip under a message that holds a one-time code (FR-S4, TC-OTPUI-01,
 * step 2.3a): that it shows the code, that its button copies **exactly** the code
 * and marks it sensitive, and that nothing else grows one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ConversationOtpChipTest {
    @get:Rule
    val compose = createComposeRule()

    private val otp = MessageRef(1, MessageKind.SMS)

    @Test
    fun `a message with a code shows a chip with that code`() {
        show(listOf(message(1, "483921 is your OTP for HDFC Bank")), otps = mapOf(otp to "483921"))

        compose.onNodeWithTag(ConversationTestTags.otpChip(MessageKind.SMS, 1)).assertIsDisplayed()
        compose.onNodeWithText("Copy 483921").assertIsDisplayed()
    }

    /** TC-OTPUI-01: the copy is the code and nothing with it, and it is marked sensitive. */
    @Test
    fun `the chip copies exactly the code, marked sensitive`() {
        show(listOf(message(1, "483921 is your OTP for HDFC Bank. Do not share.")), otps = mapOf(otp to "483921"))

        compose.onNodeWithTag(ConversationTestTags.otpChip(MessageKind.SMS, 1)).performClick()

        assertThat(clipboardText()).isEqualTo("483921")
        assertThat(isClipboardSensitive()).isTrue()
    }

    @Test
    fun `a message without a code has no chip`() {
        show(listOf(message(1, "See you at 7")), otps = emptyMap())

        compose.onNodeWithTag(ConversationTestTags.otpChip(MessageKind.SMS, 1)).assertDoesNotExist()
    }

    /** A thread can hold an SMS 1 and an MMS 1 (docs/04 §3): the code belongs to the one it was labelled on. */
    @Test
    fun `a code belongs to its own table's message`() {
        show(
            listOf(message(1, "483921 is your OTP"), message(1, "a photo", MessageKind.MMS, timestamp = 2)),
            otps = mapOf(otp to "483921"),
        )

        compose.onNodeWithTag(ConversationTestTags.otpChip(MessageKind.SMS, 1)).assertIsDisplayed()
        compose.onNodeWithTag(ConversationTestTags.otpChip(MessageKind.MMS, 1)).assertDoesNotExist()
    }

    @Test
    fun `two codes in one thread each copy their own`() {
        val second = MessageRef(2, MessageKind.SMS)
        show(
            listOf(message(1, "111111 is your OTP"), message(2, "222222 is your OTP", timestamp = 2)),
            otps = mapOf(otp to "111111", second to "222222"),
        )

        compose.onNodeWithTag(ConversationTestTags.otpChip(MessageKind.SMS, 2)).performClick()

        assertThat(clipboardText()).isEqualTo("222222")
    }

    private fun message(
        id: Long,
        body: String,
        kind: MessageKind = MessageKind.SMS,
        timestamp: Long = 1,
    ) = Message(
        id = id,
        threadId = 7,
        address = "VM-HDFCBK-T",
        body = body,
        timestamp = NOW - 60_000 + timestamp,
        box = MessageBox.INBOX,
        isRead = true,
        kind = kind,
    )

    private fun show(
        messages: List<Message>,
        otps: Map<MessageRef, String>,
    ) = compose.setContent {
        SmsOrganizerTheme {
            ConversationScreen(
                state = ConversationUiState(title = "HDFC", messages = messages, isLoading = false, otps = otps),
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
                zone = ZoneId.of("UTC"),
            )
        }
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

    private companion object {
        const val NOW = 1_764_000_000_000L
    }
}
