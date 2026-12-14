package app.smsorganizer.feature.inbox

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.model.ConversationSummary
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The Archived folder's screen (FR-M15, step 2.5a): rows, the way out, and what it says when empty. */
@RunWith(RobolectricTestRunner::class)
class ArchivedScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val opened = mutableListOf<Long>()
    private val unarchived = mutableListOf<Long>()
    private var undone = 0
    private var back = 0

    private fun show(state: ArchivedUiState) =
        compose.setContent {
            SmsOrganizerTheme {
                ArchivedScreen(
                    state = state,
                    onBack = { back++ },
                    onOpenConversation = { opened += it },
                    onUnarchive = { unarchived += it },
                    onUndo = { undone++ },
                    now = NOW,
                )
            }
        }

    private fun row(id: Long) =
        ConversationSummary(
            threadId = id,
            displayName = "Sakura $id",
            snippet = "See you at 7",
            timestamp = NOW - id,
            isRead = true,
        )

    @Test
    fun `an archived conversation is listed and opens on a tap`() {
        show(ArchivedUiState(conversations = listOf(row(1), row(2)), isLoading = false))

        compose.onNodeWithText("Sakura 1").assertExists()
        compose.onNodeWithTag(InboxTestTags.conversationRow(2)).performClick()

        assertThat(opened).containsExactly(2L)
    }

    @Test
    fun `an empty folder says what it is and that a new message brings a thread back`() {
        show(ArchivedUiState(isLoading = false))

        compose.onNodeWithTag(InboxTestTags.ARCHIVED_EMPTY).assertExists()
        compose.onNodeWithText("Nothing archived").assertExists()
        compose
            .onNodeWithText(
                "A conversation you archive waits here, and comes back to the inbox when a new message arrives in it.",
            ).assertExists()
    }

    @Test
    fun `a folder still loading is not drawn as empty`() {
        show(ArchivedUiState())

        compose.onAllNodesWithTag(InboxTestTags.ARCHIVED_EMPTY).assertCountEquals(0)
    }

    @Test
    fun `swiping a row asks to bring it back to the inbox`() {
        show(ArchivedUiState(conversations = listOf(row(1)), isLoading = false))

        compose.onNodeWithTag(InboxTestTags.conversationRow(1)).performTouchInput { swipeRight() }
        compose.waitForIdle()

        assertThat(unarchived).containsExactly(1L)
    }

    @Test
    fun `after one is brought back the bar offers to put it back`() {
        show(ArchivedUiState(conversations = listOf(row(1)), isLoading = false, unarchived = ArchivedNotice(1)))

        compose.onNodeWithText("Moved back to the inbox").assertExists()
        compose.onNodeWithTag(InboxTestTags.UNDO_ARCHIVE).performClick()

        assertThat(undone).isEqualTo(1)
    }

    @Test
    fun `the back arrow leaves the folder`() {
        show(ArchivedUiState(isLoading = false))

        compose.onNodeWithTag(InboxTestTags.ARCHIVED_BACK).performClick()

        assertThat(back).isEqualTo(1)
    }

    private companion object {
        const val NOW = 1_796_490_000_000L
    }
}
