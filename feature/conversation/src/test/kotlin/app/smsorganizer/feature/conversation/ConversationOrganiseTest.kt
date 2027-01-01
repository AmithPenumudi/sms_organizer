package app.smsorganizer.feature.conversation

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.cash.turbine.test
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.domain.ArchiveConversation
import app.smsorganizer.core.domain.BlockSender
import app.smsorganizer.core.domain.DeleteMessages
import app.smsorganizer.core.domain.DownloadWaitingMms
import app.smsorganizer.core.domain.ExplainCategory
import app.smsorganizer.core.domain.MarkConversationRead
import app.smsorganizer.core.domain.MarkRead
import app.smsorganizer.core.domain.MarkUnread
import app.smsorganizer.core.domain.MuteConversation
import app.smsorganizer.core.domain.ObserveConversation
import app.smsorganizer.core.domain.PinConversation
import app.smsorganizer.core.domain.RecipientGuard
import app.smsorganizer.core.domain.RetrySend
import app.smsorganizer.core.domain.ScheduleMessage
import app.smsorganizer.core.domain.SendMessage
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.testing.FakeAlarmScheduler
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import app.smsorganizer.core.testing.FakeScheduledMessageRepository
import app.smsorganizer.core.testing.FakeSimRepository
import app.smsorganizer.core.testing.FakeSmsGateway
import app.smsorganizer.core.testing.forgetNothing
import app.smsorganizer.feature.conversation.components.ThreadOrganise
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId

/**
 * Pin and archive from inside a thread (step 2.5a): the ViewModel's half and the overflow's, whose
 * two groups say whose messages an entry acts on.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ConversationOrganiseTest {
    @get:Rule
    val compose = createComposeRule()

    private val messages = FakeMessageRepository()
    private val meta = FakeConversationMetaRepository()

    @Before
    fun setMainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetMainDispatcher() = Dispatchers.resetMain()

    private fun viewModel(): ConversationViewModel {
        val labels = FakeLabelRepository()
        return ConversationViewModel(
            observeConversation =
                ObserveConversation(
                    messages,
                    FakeContactRepository(),
                    labels,
                    meta,
                    UnconfinedTestDispatcher(),
                ),
            sendMessage = SendMessage(messages, FakeSmsGateway(), RecipientGuard { true }) { 0L },
            retrySend = RetrySend(messages, FakeSmsGateway(), FakeNotifier(), RecipientGuard { true }) { 0L },
            downloadWaitingMms = DownloadWaitingMms(messages, {}) { 0L },
            blockSender = BlockSender(FakeBlockedSenderRepository(), FakeScheduledMessageRepository()) { _, _ -> },
            blockImpact = { null },
            deleteMessages = DeleteMessages(messages, forgetNothing(messages)),
            markRead = MarkRead(messages),
            markUnread = MarkUnread(messages),
            markConversationRead = MarkConversationRead(messages, FakeNotifier()),
            simRepository = FakeSimRepository(),
            explainCategory = ExplainCategory(labels),
            pinConversation = PinConversation(meta) { 5L },
            scheduleMessage =
                ScheduleMessage(
                    FakeScheduledMessageRepository(),
                    FakeAlarmScheduler(),
                    RecipientGuard { true },
                    { 5L },
                ) { _, _ -> },
            muteConversation = MuteConversation(meta),
            archiveConversation = ArchiveConversation(meta) { 6L },
            threadId = 7,
        )
    }

    // ---- the ViewModel ----

    @Test
    fun `a pinned thread says it is pinned`() =
        runTest {
            messages.messages.value = listOf(received())
            meta.setPinned(listOf(7), pinned = true, now = 1)

            viewModel().uiState.test {
                assertThat(expectMostRecentItem().isPinned).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `pin and unpin write this thread and nothing else`() =
        runTest {
            messages.messages.value = listOf(received())
            val model = viewModel()

            model.organise.setPinned(true)
            model.organise.setPinned(false)

            assertThat(meta.writes).containsExactly("pin" to listOf(7L), "unpin" to listOf(7L)).inOrder()
        }

    @Test
    fun `archive writes this thread`() =
        runTest {
            val model = viewModel()

            model.organise.archive()

            assertThat(meta.writes).containsExactly("archive" to listOf(7L))
            assertThat(meta.organised.value[7]?.archivedAt).isEqualTo(6L)
        }

    @Test
    fun `a write that fails is not a crash`() =
        runTest {
            meta.writeFailure = IllegalStateException("not opened")
            val model = viewModel()

            model.organise.setPinned(true)
            model.organise.archive()

            assertThat(meta.organised.value).isEmpty()
        }

    // ---- the overflow ----

    @Test
    fun `the overflow has this conversation's group above the sender's`() {
        show(state(), ThreadOrganise(isPinned = false, onPin = {}, isMuted = false, onMute = {}, onArchive = {}))

        compose.onNodeWithTag(ConversationTestTags.MENU).performClick()

        compose.onNodeWithText("This conversation").assertExists()
        compose.onNodeWithText("All messages from this sender").assertExists()
        compose.onNodeWithTag(ConversationTestTags.PIN).assertExists()
        compose.onNodeWithTag(ConversationTestTags.ARCHIVE).assertExists()
        compose.onNodeWithTag(ConversationTestTags.BLOCK_SENDER).assertExists()
    }

    @Test
    fun `a pinned thread offers Unpin`() {
        show(state(), ThreadOrganise(isPinned = true, onPin = {}, isMuted = false, onMute = {}, onArchive = {}))

        compose.onNodeWithTag(ConversationTestTags.MENU).performClick()

        compose.onNodeWithText("Unpin").assertExists()
        compose.onAllNodesWithText("Pin").assertCountEquals(0)
    }

    @Test
    fun `Pin and Archive report once each`() {
        val log = mutableListOf<String>()
        show(
            state(),
            ThreadOrganise(isPinned = false, onPin = { log += "pin" }, isMuted = false, onMute = {
                log +=
                    "mute"
            }, onArchive = { log += "archive" }),
        )

        compose.onNodeWithTag(ConversationTestTags.MENU).performClick()
        compose.onNodeWithTag(ConversationTestTags.PIN).performClick()
        compose.onNodeWithTag(ConversationTestTags.MENU).performClick()
        compose.onNodeWithTag(ConversationTestTags.ARCHIVE).performClick()

        assertThat(log).containsExactly("pin", "archive").inOrder()
    }

    @Test
    fun `a group thread has the conversation's group and no sender group`() {
        val group = state(messages = listOf(received(), received().copy(id = 2, address = "+919876500001")))
        show(
            group.copy(
                senderNames = mapOf("+919876500000" to "Sakura", "+919876500001" to "Ravi"),
            ),
            ThreadOrganise(false, {}, false, {}, {}),
        )

        compose.onNodeWithTag(ConversationTestTags.MENU).performClick()

        compose.onNodeWithTag(ConversationTestTags.PIN).assertExists()
        compose.onNodeWithTag(ConversationTestTags.BLOCK_SENDER).assertDoesNotExist()
    }

    /**
     * **The second assertion changed in step 2.37, because the old one recorded a defect.**
     * It used to require that no sender header was drawn here. That was true of the old code
     * and wrong: with no organise block the menu still holds Block, and the header saying what
     * Block acts on was being suppressed along with the group above it. A sender item with no
     * header is the confusion docs/02 §4.4 added the header to prevent, so the header now
     * appears and this test says so (TC-UI-17).
     */
    @Test
    fun `without the callbacks there is no conversation group`() {
        show(state(), organise = null)

        compose.onNodeWithTag(ConversationTestTags.MENU).performClick()

        compose.onAllNodesWithTag(ConversationTestTags.PIN).assertCountEquals(0)
        compose.onAllNodesWithText("This conversation").assertCountEquals(0)
        // The sender group is what is left, and it is labelled.
        compose.onNodeWithTag(ConversationTestTags.BLOCK_SENDER).assertExists()
        compose.onAllNodesWithText("All messages from this sender").assertCountEquals(1)
    }

    @Test
    fun `an empty thread with the callbacks still has a menu to pin from`() {
        show(state(messages = emptyList()), ThreadOrganise(false, {}, false, {}, {}))

        compose.onNodeWithTag(ConversationTestTags.MENU).performClick()

        compose.onNodeWithTag(ConversationTestTags.PIN).assertExists()
    }

    // ---- mute (step 2.5b) ----

    @Test
    fun `a muted thread says it is muted`() =
        runTest {
            messages.messages.value = listOf(received())
            meta.setMuted(listOf(7), muted = true)

            viewModel().uiState.test {
                assertThat(expectMostRecentItem().isMuted).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `mute and unmute write this thread and nothing else`() =
        runTest {
            val model = viewModel()

            model.organise.setMuted(true)
            model.organise.setMuted(false)

            assertThat(meta.writes).containsExactly("mute" to listOf(7L), "unmute" to listOf(7L)).inOrder()
        }

    @Test
    fun `a mute that fails is not a crash`() =
        runTest {
            meta.writeFailure = IllegalStateException("not opened")

            viewModel().organise.setMuted(true)

            assertThat(meta.organised.value).isEmpty()
        }

    @Test
    fun `the overflow offers Mute, or Unmute for a muted thread, and reports once`() {
        val log = mutableListOf<String>()
        show(state(), ThreadOrganise(false, {}, false, { log += "mute" }, {}))
        compose.onNodeWithTag(ConversationTestTags.MENU).performClick()
        compose.onNodeWithText("Mute").assertExists()
        compose.onNodeWithTag(ConversationTestTags.MUTE).performClick()
        assertThat(log).containsExactly("mute")
    }

    @Test
    fun `a muted thread's overflow says Unmute`() {
        show(state(), ThreadOrganise(false, {}, true, {}, {}))

        compose.onNodeWithTag(ConversationTestTags.MENU).performClick()

        compose.onNodeWithText("Unmute").assertExists()
    }

    private fun show(
        state: ConversationUiState,
        organise: ThreadOrganise?,
    ) = compose.setContent {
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
                organise = organise,
                now = 0L,
                zone = ZoneId.of("UTC"),
            )
        }
    }

    private fun state(messages: List<Message> = listOf(received())) =
        ConversationUiState(title = "Sakura", messages = messages, isLoading = false)

    private fun received() =
        Message(
            id = 1,
            threadId = 7,
            address = "+919876500000",
            body = "See you at 7",
            timestamp = 1L,
            box = MessageBox.INBOX,
            isRead = true,
        )
}
