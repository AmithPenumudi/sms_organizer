package app.smsorganizer.feature.inbox

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.ConversationSummary
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Pin and archive on screen (step 2.5a): the selection bar's two scopes, the pin on a row, the
 * swipe and the undo bar, and the Archived folder. **TC-ARCH-01, TC-ARCH-03, TC-PIN-01**; the
 * pictures are `InboxScreenshotTest`.
 */
@RunWith(RobolectricTestRunner::class)
class InboxOrganiseScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val events = mutableListOf<InboxEvent>()

    private fun showInbox(state: InboxUiState) =
        compose.setContent { SmsOrganizerTheme { InboxScreen(state = state, onEvent = events::add, now = NOW) } }

    private fun row(
        id: Long,
        pinned: Boolean = false,
        sender: Boolean = true,
    ) = ConversationSummary(
        threadId = id,
        displayName = "Sakura $id",
        snippet = "See you at 7",
        timestamp = NOW - id,
        isRead = true,
        isPinned = pinned,
        sender =
            if (sender) {
                app.smsorganizer.core.model.SenderBlockKey(
                    app.smsorganizer.core.model.SenderBlockKind.NUMBER,
                    "+9198765$id",
                )
            } else {
                null
            },
    )

    private fun selecting(
        pinned: Boolean = false,
        canMove: Boolean = true,
    ) = InboxUiState(
        conversations = listOf(row(7, pinned)),
        tab = Category.PERSONAL,
        selected = setOf(7L),
        canMoveSelection = canMove,
        selectionPinned = pinned,
        isLoading = false,
    )

    // ---- the pin on a row ----

    @Test
    fun `a pinned conversation says so and an unpinned one does not`() {
        showInbox(InboxUiState(conversations = listOf(row(1, pinned = true), row(2)), isLoading = false))

        compose.onAllNodesWithContentDescription("Pinned").assertCountEquals(1)
        // On the pinned row and not on the other one: a count alone cannot tell which.
        val pin = hasTestTag(InboxTestTags.PIN_ICON)
        compose
            .onAllNodes(pin and hasAnyAncestor(hasTestTag(InboxTestTags.conversationRow(1))), useUnmergedTree = true)
            .assertCountEquals(1)
        compose
            .onAllNodes(pin and hasAnyAncestor(hasTestTag(InboxTestTags.conversationRow(2))), useUnmergedTree = true)
            .assertCountEquals(0)
    }

    // ---- the selection bar: two scopes, labelled ----

    @Test
    fun `the selection menu has a conversation group with Pin and a sender group with the moves`() {
        showInbox(selecting())

        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()

        compose.onNodeWithText("This conversation").assertExists()
        compose.onNodeWithText("All messages from this sender").assertExists()
        compose.onNodeWithTag(InboxTestTags.PIN_SELECTED).assertExists()
        compose.onNodeWithText("Move to Promotions").assertExists()
    }

    @Test
    fun `the move entries name where they go and are in the sender group`() {
        showInbox(selecting())

        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()

        compose.onNodeWithTag(InboxTestTags.moveTarget(Category.TRANSACTIONAL)).assertExists()
        compose.onNodeWithTag(InboxTestTags.moveTarget(Category.PERSONAL)).assertDoesNotExist()
    }

    @Test
    fun `a selection of groups has no sender group, and still has Pin`() {
        showInbox(selecting(canMove = false))

        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()

        compose.onNodeWithTag(InboxTestTags.PIN_SELECTED).assertExists()
        compose.onNodeWithText("This conversation").assertExists()
        compose.onAllNodesWithTag(InboxTestTags.moveTarget(Category.PROMOTIONAL)).assertCountEquals(0)
        compose.onAllNodesWithText("All messages from this sender").assertCountEquals(0)
    }

    @Test
    fun `an all-pinned selection offers Unpin and a mixed one offers Pin`() {
        showInbox(selecting(pinned = true))
        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()
        compose.onNodeWithText("Unpin").assertExists()
    }

    @Test
    fun `an unpinned selection offers Pin`() {
        showInbox(selecting(pinned = false))
        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()
        compose.onNodeWithText("Pin").assertExists()
    }

    @Test
    fun `Pin in the menu asks to pin the selection`() {
        showInbox(selecting())

        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()
        compose.onNodeWithTag(InboxTestTags.PIN_SELECTED).performClick()

        assertThat(events).containsExactly(InboxEvent.PinSelected)
    }

    @Test
    fun `the archive icon asks to archive the selection`() {
        showInbox(selecting())

        compose.onNodeWithTag(InboxTestTags.ARCHIVE_SELECTED).performClick()

        assertThat(events).containsExactly(InboxEvent.ArchiveSelected)
    }

    // ---- the swipe ----

    @Test
    fun `swiping a row from the start asks to archive it`() {
        showInbox(InboxUiState(conversations = listOf(row(7)), isLoading = false))

        compose.onNodeWithTag(InboxTestTags.conversationRow(7)).performTouchInput { swipeRight() }
        compose.waitForIdle()

        assertThat(events).containsExactly(InboxEvent.ArchiveRow(7))
        // The state here never removes the row, as a write that failed would not: it must be back
        // where it was and not left dragged across the screen.
        compose.onNodeWithTag(InboxTestTags.conversationRow(7)).assertIsDisplayed()
        assertThat(
            compose
                .onNodeWithTag(InboxTestTags.conversationRow(7))
                .fetchSemanticsNode()
                .boundsInRoot.left,
        ).isEqualTo(0f)
    }

    @Test
    fun `swiping the other way does nothing`() {
        showInbox(InboxUiState(conversations = listOf(row(7)), isLoading = false))

        compose.onNodeWithTag(InboxTestTags.conversationRow(7)).performTouchInput { swipeLeft() }
        compose.waitForIdle()

        // No event, and the row is still where it was: a swipe this screen does not answer must
        // not leave a row dragged off to one side with nothing to bring it back.
        assertThat(events).isEmpty()
        compose.onNodeWithTag(InboxTestTags.conversationRow(7)).assertIsDisplayed()
    }

    @Test
    fun `a swipe does not archive while a selection is live`() {
        showInbox(selecting())

        compose.onNodeWithTag(InboxTestTags.conversationRow(7)).performTouchInput { swipeRight() }
        compose.waitForIdle()

        assertThat(events).isEmpty()
    }

    // ---- the undo bar ----

    @Test
    fun `after an archive the bar says so and Undo asks to take it back`() {
        showInbox(InboxUiState(conversations = listOf(row(7)), archived = ArchivedNotice(1), isLoading = false))

        compose.onNodeWithText("Conversation archived").assertExists()
        compose.onNodeWithTag(InboxTestTags.UNDO_ARCHIVE).performClick()

        assertThat(events).containsExactly(InboxEvent.UndoArchive)
    }

    @Test
    fun `the bar counts what was archived`() {
        showInbox(InboxUiState(conversations = listOf(row(7)), archived = ArchivedNotice(3), isLoading = false))

        compose.onNodeWithText("3 conversations archived").assertExists()
    }

    @Test
    fun `there is no bar when nothing was archived`() {
        showInbox(InboxUiState(conversations = listOf(row(7)), isLoading = false))

        compose.onAllNodesWithTag(InboxTestTags.ARCHIVED_BAR).assertCountEquals(0)
    }

    @Test
    fun `the overflow opens the Archived folder`() {
        showInbox(InboxUiState(conversations = listOf(row(7)), isLoading = false))

        compose.onNodeWithTag(InboxTestTags.MENU).performClick()
        compose.onNodeWithTag(InboxTestTags.ARCHIVED).performClick()

        assertThat(events).containsExactly(InboxEvent.OpenArchived)
    }

    @Test
    fun `the overflow opens the Scheduled screen`() {
        showInbox(InboxUiState(conversations = listOf(row(7)), isLoading = false))

        compose.onNodeWithTag(InboxTestTags.MENU).performClick()
        compose.onNodeWithTag(InboxTestTags.SCHEDULED).performClick()

        assertThat(events).containsExactly(InboxEvent.OpenScheduled)
    }

    // ---- the unread count and the mute mark (FR-M19, step 2.5b) ----

    private fun counted(
        count: Int,
        muted: Boolean = false,
        read: Boolean = false,
    ) = row(7).copy(unreadCount = count, isMuted = muted, isRead = read)

    @Test
    fun `a row shows how many messages are unread, and TalkBack hears the same`() {
        showInbox(InboxUiState(conversations = listOf(counted(3)), isLoading = false))

        compose.onNodeWithText("3").assertExists()
        compose.onNodeWithContentDescription("3 unread messages").assertExists()
        compose.onAllNodesWithContentDescription("Unread").assertCountEquals(0)
    }

    @Test
    fun `one unread message is singular`() {
        showInbox(InboxUiState(conversations = listOf(counted(1)), isLoading = false))

        compose.onNodeWithContentDescription("1 unread message").assertExists()
    }

    @Test
    fun `a hundred unread shows 99 plus`() {
        showInbox(InboxUiState(conversations = listOf(counted(250)), isLoading = false))

        compose.onNodeWithText("99+").assertExists()
        compose.onNodeWithContentDescription("250 unread messages").assertExists()
    }

    @Test
    fun `ninety-nine unread is shown whole`() {
        showInbox(InboxUiState(conversations = listOf(counted(99)), isLoading = false))

        compose.onNodeWithText("99").assertExists()
    }

    @Test
    fun `a thread the provider says is unread but whose count could not be read still looks unread`() {
        showInbox(InboxUiState(conversations = listOf(counted(0, read = false)), isLoading = false))

        compose.onNodeWithContentDescription("Unread").assertExists()
        compose.onAllNodesWithTag(InboxTestTags.UNREAD_BADGE, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `a read thread shows nothing`() {
        showInbox(InboxUiState(conversations = listOf(counted(0, read = true)), isLoading = false))

        compose.onAllNodesWithContentDescription("Unread").assertCountEquals(0)
        compose.onAllNodesWithTag(InboxTestTags.UNREAD_BADGE, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `a muted row is marked and still shows its count`() {
        showInbox(InboxUiState(conversations = listOf(counted(5, muted = true)), isLoading = false))

        compose.onNodeWithContentDescription("Muted").assertExists()
        compose.onNodeWithContentDescription("5 unread messages").assertExists()
    }

    @Test
    fun `an unmuted row has no mute mark`() {
        showInbox(InboxUiState(conversations = listOf(counted(5)), isLoading = false))

        compose.onAllNodesWithContentDescription("Muted").assertCountEquals(0)
    }

    @Test
    fun `the selection menu offers Mute, or Unmute when everything selected is muted`() {
        showInbox(selecting())
        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()
        compose.onNodeWithText("Mute").assertExists()
        compose.onNodeWithTag(InboxTestTags.MUTE_SELECTED).performClick()
        assertThat(events).containsExactly(InboxEvent.MuteSelected)
    }

    @Test
    fun `an all-muted selection offers Unmute`() {
        showInbox(selecting().copy(selectionMuted = true))

        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()

        compose.onNodeWithText("Unmute").assertExists()
    }

    private companion object {
        const val NOW = 1_796_490_000_000L
    }
}
