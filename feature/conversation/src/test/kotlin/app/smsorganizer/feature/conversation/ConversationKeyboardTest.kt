package app.smsorganizer.feature.conversation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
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

/**
 * The keyboard resizes the app's window rather than panning it, so a thread loses height while it is open. These give
 * the screen less height and take it back, which is all the list itself sees of a keyboard.
 */
@RunWith(RobolectricTestRunner::class)
class ConversationKeyboardTest {
    @get:Rule
    val compose = createComposeRule()

    private var height by mutableStateOf(FULL)

    @Test
    fun `the newest message stays above the composer when the screen loses height`() {
        show()
        val newest = compose.onNodeWithText("message number $THREAD_LENGTH", useUnmergedTree = true)
        newest.assertIsDisplayed()

        height = WITH_KEYBOARD
        newest.assertIsDisplayed()

        height = FULL
        newest.assertIsDisplayed()
    }

    @Test
    fun `opening and closing the keyboard part way up a thread does not move it`() {
        show(openAt = MessageRef(id = 30, kind = MessageKind.SMS))
        val opened = compose.onNodeWithText("message number 30", useUnmergedTree = true)
        val before = opened.fetchSemanticsNode().boundsInRoot

        height = WITH_KEYBOARD
        compose.waitForIdle()
        height = FULL

        assertThat(opened.fetchSemanticsNode().boundsInRoot).isEqualTo(before)
    }

    private fun show(openAt: MessageRef? = null) =
        compose.setContent {
            SmsOrganizerTheme {
                Box(Modifier.height(height)) {
                    ConversationScreen(
                        state = ConversationUiState(title = "Sakura", messages = THREAD, isLoading = false),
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
                        openAt = openAt,
                    )
                }
            }
        }

    private companion object {
        const val THREAD_LENGTH = 60

        val FULL = 450.dp
        val WITH_KEYBOARD = 250.dp

        /** Long enough that its first message and its last cannot be on screen together. */
        val THREAD =
            List(THREAD_LENGTH) { index ->
                Message(
                    id = index + 1L,
                    threadId = 7,
                    address = "+919876500000",
                    body = "message number ${index + 1}",
                    timestamp = 1_796_462_460_000L + index * 1_000L,
                    box = MessageBox.INBOX,
                    isRead = true,
                )
            }
    }
}
