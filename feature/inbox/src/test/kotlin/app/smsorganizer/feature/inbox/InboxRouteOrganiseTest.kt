package app.smsorganizer.feature.inbox

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.domain.ArchiveConversation
import app.smsorganizer.core.domain.DeleteConversation
import app.smsorganizer.core.domain.DeleteWindow
import app.smsorganizer.core.domain.MarkAllRead
import app.smsorganizer.core.domain.MarkConversationRead
import app.smsorganizer.core.domain.MarkConversationUnread
import app.smsorganizer.core.domain.MoveConversation
import app.smsorganizer.core.domain.MuteConversation
import app.smsorganizer.core.domain.ObserveInbox
import app.smsorganizer.core.domain.PinConversation
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import app.smsorganizer.core.testing.FakeScanProgressSource
import app.smsorganizer.core.testing.forgetNothing
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The wiring from a tap to a write, through [InboxRoute]'s real ViewModel and the real use cases (step
 * 2.5a): a screen that raises `PinSelected` and a ViewModel that pins are each tested alone, and only
 * this proves the route connects the one to the other. Only the stores are fakes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class InboxRouteOrganiseTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val messages = FakeMessageRepository()
    private val meta = FakeConversationMetaRepository()
    private val opened = mutableListOf<String>()

    @Before
    fun setMainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetMainDispatcher() = Dispatchers.resetMain()

    private fun show() {
        messages.conversations.value =
            listOf(Conversation(7, 100, "hello", 1, true, listOf(7), listOf("+919876500007")))
        val labels = FakeLabelRepository()
        val notifier = FakeNotifier()
        val viewModel =
            InboxViewModel(
                observeInbox =
                    ObserveInbox(
                        messages,
                        FakeContactRepository(),
                        FakeBlockedSenderRepository(),
                        labels,
                        meta,
                        UnconfinedTestDispatcher(),
                    ),
                deleteConversation =
                    DeleteConversation(
                        messages,
                        notifier,
                        forgetNothing(messages),
                        meta,
                        {},
                    ) { _, _ -> },
                deleteWindow = DeleteWindow(),
                markConversationRead = MarkConversationRead(messages, notifier),
                markConversationUnread = MarkConversationUnread(messages),
                markAllRead = MarkAllRead(messages, notifier),
                moveConversation = MoveConversation(labels) { 0L },
                pinConversation = PinConversation(meta) { 5L },
                muteConversation = MuteConversation(meta),
                archiveConversation = ArchiveConversation(meta) { 6L },
                scanProgress = FakeScanProgressSource(),
            )
        compose.setContent {
            SmsOrganizerTheme {
                InboxRoute(
                    viewModel = viewModel,
                    onOpenConversation = {},
                    onComposeNew = {},
                    onSearch = {},
                    onOpenBlocked = {},
                    onOpenSettings = {},
                    onOpenArchived = { opened += "archived" },
                    onOpenScheduled = { opened += "scheduled" },
                )
            }
        }
        compose.waitForIdle()
    }

    private fun select() = compose.onNodeWithTag(InboxTestTags.conversationRow(7)).performTouchInput { longClick() }

    @Test
    fun `Pin in the selection menu pins the selected conversation`() {
        show()
        select()

        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()
        compose.onNodeWithTag(InboxTestTags.PIN_SELECTED).performClick()
        compose.waitForIdle()

        assertThat(meta.writes).containsExactly("pin" to listOf(7L))
    }

    @Test
    fun `a second Pin on a pinned conversation unpins it`() {
        show()
        select()
        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()
        compose.onNodeWithTag(InboxTestTags.PIN_SELECTED).performClick()
        compose.waitForIdle()

        select()
        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()
        compose.onNodeWithTag(InboxTestTags.PIN_SELECTED).performClick()
        compose.waitForIdle()

        assertThat(meta.writes).containsExactly("pin" to listOf(7L), "unpin" to listOf(7L)).inOrder()
    }

    @Test
    fun `the archive icon archives the selection and the undo un-archives it`() {
        show()
        select()

        compose.onNodeWithTag(InboxTestTags.ARCHIVE_SELECTED).performClick()
        compose.waitForIdle()
        assertThat(meta.writes).containsExactly("archive" to listOf(7L))

        compose.onNodeWithTag(InboxTestTags.UNDO_ARCHIVE).performClick()
        compose.waitForIdle()
        assertThat(meta.writes.last()).isEqualTo("unarchive" to listOf(7L))
    }

    @Test
    fun `Mute in the selection menu mutes the selected conversation, and a second one unmutes it`() {
        show()
        select()
        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()
        compose.onNodeWithTag(InboxTestTags.MUTE_SELECTED).performClick()
        compose.waitForIdle()

        select()
        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()
        compose.onNodeWithTag(InboxTestTags.MUTE_SELECTED).performClick()
        compose.waitForIdle()

        assertThat(meta.writes).containsExactly("mute" to listOf(7L), "unmute" to listOf(7L)).inOrder()
    }

    @Test
    fun `a swipe archives that row`() {
        show()

        compose.onNodeWithTag(InboxTestTags.conversationRow(7)).performTouchInput { swipeRight() }
        compose.waitForIdle()

        assertThat(meta.writes).containsExactly("archive" to listOf(7L))
    }

    @Test
    fun `Mark read in the selection menu marks the conversation read`() {
        show()
        select()

        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()
        compose.onNodeWithTag(InboxTestTags.MARK_SELECTED_READ).performClick()
        compose.waitForIdle()

        assertThat(messages.markedRead).containsExactly(7L)
    }

    @Test
    fun `Mark unread in the selection menu marks the conversation unread`() {
        messages.pageable +=
            Message(
                id = 70,
                threadId = 7,
                address = "+919876500007",
                body = "x",
                timestamp = 1_000L,
                box = MessageBox.INBOX,
                isRead = true,
            )
        show()
        select()

        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()
        compose.onNodeWithTag(InboxTestTags.MARK_SELECTED_UNREAD).performClick()
        compose.waitForIdle()

        assertThat(messages.markedMessagesUnread).containsExactly(listOf(MessageRef(70, MessageKind.SMS)))
        assertThat(messages.markedRead).isEmpty()
    }

    @Test
    fun `the overflow's Archived entry leaves for the folder`() {
        show()

        compose.onNodeWithTag(InboxTestTags.MENU).performClick()
        compose.onNodeWithTag(InboxTestTags.ARCHIVED).performClick()

        assertThat(opened).containsExactly("archived")
    }

    @Test
    fun `the overflow's Scheduled entry leaves for the Scheduled screen`() {
        show()

        compose.onNodeWithTag(InboxTestTags.MENU).performClick()
        compose.onNodeWithTag(InboxTestTags.SCHEDULED).performClick()

        assertThat(opened).containsExactly("scheduled")
    }
}
