package app.smsorganizer.feature.conversation

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId

/**
 * A draft another messaging app saved is drawn on our side, and was never sent: unlabelled, it reads as sent (FR-M6).
 */
@RunWith(RobolectricTestRunner::class)
class ConversationDraftTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a draft says it is a draft, on the bubble and to a screen reader`() {
        val draft =
            Message(
                id = 6,
                threadId = 7,
                address = "+919876500000",
                body = "Running late",
                timestamp = SAVED,
                box = MessageBox.DRAFT,
                isRead = true,
            )
        compose.setContent {
            SmsOrganizerTheme {
                ConversationScreen(
                    state = ConversationUiState(title = "Sakura", messages = listOf(draft), isLoading = false),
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

        compose.onNodeWithText("Draft", useUnmergedTree = true).assertExists()
        compose
            .onNodeWithContentDescription("You: Running late, ${bubbleTime(SAVED, UTC)}, Draft")
            .assertExists()
        // Nothing failed, so there is nothing to send again.
        compose.onAllNodesWithTag(ConversationTestTags.retry(draft.id)).assertCountEquals(0)
    }

    private companion object {
        val UTC: ZoneId = ZoneId.of("UTC")

        /** 5 December 2026: the draft saved at 12:32 UTC, and the screen read at 17:00. */
        const val SAVED = 1_796_473_920_000L
        const val NOW = 1_796_490_000_000L
    }
}
