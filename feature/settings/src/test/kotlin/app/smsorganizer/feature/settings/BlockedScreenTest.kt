package app.smsorganizer.feature.settings

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.formatConversationTimestamp
import app.smsorganizer.core.model.BlockedConversation
import app.smsorganizer.core.model.ConversationSummary
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * TC-BLK-01's second half as the user meets it, and TC-UI-03 for this screen
 * (docs/07 §3.11, §3.12): the Blocked folder's three states, the row, and the
 * two things that can be done to one.
 *
 * Robolectric rather than an emulator, so these run on every push, as
 * `:feature:inbox`'s do. TC-UI-07 -- the screenshots -- is
 * `BlockedScreenshotTest`.
 */
@RunWith(RobolectricTestRunner::class)
class BlockedScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a blocked conversation shows who it is with, the last message and when`() {
        show(BlockedUiState(conversations = listOf(blocked()), isLoading = false))

        compose.onNodeWithText("VM-LOANXX-P").assertExists()
        compose.onNodeWithText("Pre-approved loan offer").assertExists()
        // The formatter's output and not a literal: which string that is depends
        // on the locale, and choosing the format is ConversationTimestampTest's.
        compose.onNodeWithText(formatConversationTimestamp(SENT, NOW)).assertExists()
    }

    @Test
    fun `unblocking a row reports every sender it rests on`() {
        val events = mutableListOf<BlockedEvent>()
        show(
            state = BlockedUiState(conversations = listOf(blocked()), isLoading = false),
            onEvent = { event -> events += event },
        )

        compose.onNodeWithTag(BlockedTestTags.unblock(threadId = 7)).performClick()

        assertThat(events).containsExactly(BlockedEvent.Unblock(listOf(LOANXX)))
    }

    /**
     * A blocked conversation is still readable: blocking hid it from the inbox,
     * it did not delete the messages (FR-M12), and this folder is where they
     * are.
     */
    @Test
    fun `tapping a blocked conversation opens the thread`() {
        val events = mutableListOf<BlockedEvent>()
        show(
            state = BlockedUiState(conversations = listOf(blocked()), isLoading = false),
            onEvent = { event -> events += event },
        )

        compose.onNodeWithTag(BlockedTestTags.row(threadId = 7)).performClick()

        assertThat(events).containsExactly(BlockedEvent.OpenConversation(threadId = 7))
    }

    @Test
    fun `a thread with no recipient left is shown as an unknown sender`() {
        show(
            BlockedUiState(
                conversations = listOf(blocked(displayName = "")),
                isLoading = false,
            ),
        )

        compose.onNodeWithText("Unknown sender").assertExists()
    }

    /** An image MMS leaves the provider's snippet empty (docs/04 §2). */
    @Test
    fun `a row whose last message has no text still says something arrived`() {
        show(BlockedUiState(conversations = listOf(blocked(snippet = "")), isLoading = false))

        compose.onNodeWithText("Attachment").assertExists()
    }

    @Test
    fun `a folder with nothing in it says so, and says where blocking is done`() {
        show(BlockedUiState(conversations = emptyList(), isLoading = false))

        compose.onNodeWithTag(BlockedTestTags.EMPTY).assertExists()
        compose.onNodeWithText("Nothing is blocked").assertExists()
        // The screen cannot block anybody, so the empty state is the one place
        // that can say where blocking happens.
        compose
            .onNodeWithText(
                "Block a sender from their conversation. Their messages stop notifying you and move here.",
            ).assertExists()
    }

    /** Loading is not the same as empty, and must not claim nothing is blocked. */
    @Test
    fun `a folder still being read shows neither rows nor the empty state`() {
        show(BlockedUiState(isLoading = true))

        compose.onNodeWithTag(BlockedTestTags.LOADING).assertExists()
        compose.onAllNodesWithText("Nothing is blocked").assertCountEquals(0)
    }

    /** TC-UI-03: the back arrow is the one thing in the bar with no words. */
    @Test
    fun `the way out is announced to a screen reader`() {
        val events = mutableListOf<BlockedEvent>()
        show(BlockedUiState(isLoading = false), onEvent = { event -> events += event })

        compose.onNodeWithContentDescription("Back").assertExists()
        compose.onNodeWithTag(BlockedTestTags.BACK).performClick()

        assertThat(events).containsExactly(BlockedEvent.Back)
    }

    @Test
    fun `a blocked thread whose newest message is a draft says so`() {
        val row = blocked(snippet = "Please stop these")
        val draft = row.copy(conversation = row.conversation.copy(isDraft = true))
        show(BlockedUiState(conversations = listOf(draft), isLoading = false))

        compose.onNodeWithText("Draft: Please stop these").assertExists()
    }

    private fun show(
        state: BlockedUiState,
        onEvent: (BlockedEvent) -> Unit = {},
    ) = compose.setContent {
        SmsOrganizerTheme {
            BlockedScreen(state = state, onEvent = onEvent, now = NOW)
        }
    }

    private fun blocked(
        displayName: String = "VM-LOANXX-P",
        snippet: String = "Pre-approved loan offer",
    ) = BlockedConversation(
        conversation =
            ConversationSummary(
                threadId = 7,
                displayName = displayName,
                snippet = snippet,
                timestamp = SENT,
                isRead = true,
            ),
        senders = listOf(LOANXX),
    )

    private companion object {
        /** 4 December 2026, 17:00 UTC, and a message sent at 09:41 the same day. */
        const val NOW = 1_796_490_000_000L
        const val SENT = 1_796_463_660_000L

        val LOANXX = SenderBlockKey(SenderBlockKind.BRAND, "LOANXX")
    }
}
