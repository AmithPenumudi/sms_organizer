package app.smsorganizer.feature.conversation

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.smsorganizer.core.designsystem.ComposerTestTags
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
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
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

/** Step 2.46: what happens to a reply whose insert throws, through the real screen and the real send. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ConversationReplyNotStoredTest {
    @get:Rule
    val compose = createComposeRule()

    private val messages = FakeMessageRepository()
    private val meta = FakeConversationMetaRepository()
    private var left = 0

    @Before
    fun setMainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetMainDispatcher() = Dispatchers.resetMain()

    private fun show() {
        messages.messages.value =
            listOf(
                Message(
                    id = 1,
                    threadId = 7,
                    address = "+919876500000",
                    body = "See you at 7",
                    timestamp = 1L,
                    box = MessageBox.INBOX,
                    isRead = true,
                ),
            )
        val labels = FakeLabelRepository()
        val viewModel =
            ConversationViewModel(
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
        compose.setContent {
            SmsOrganizerTheme {
                ConversationRoute(viewModel = viewModel, onBack = { left++ }, onSenderBlocked = {}, onForward = {})
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `words typed while the send was failing are kept after the ones that failed`() {
        messages.insertOutgoingFailure = SecurityException("refused")
        val gate = CompletableDeferred<Unit>()
        messages.insertOutgoingGate = gate
        show()
        compose.onNodeWithTag(ComposerTestTags.DRAFT).performTextInput("on my way")
        compose.onNodeWithTag(ComposerTestTags.SEND).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(ComposerTestTags.DRAFT).performTextInput("ten minutes")

        gate.complete(Unit)
        compose.waitForIdle()

        compose.onNodeWithTag(ComposerTestTags.DRAFT).assertTextContains("on my way\nten minutes")
    }

    /** The notice is about that send, so writing on takes it away. */
    @Test
    fun `editing the reply takes the notice away`() {
        messages.insertOutgoingFailure = SecurityException("refused")
        show()
        compose.onNodeWithTag(ComposerTestTags.DRAFT).performTextInput("on my way")
        compose.onNodeWithTag(ComposerTestTags.SEND).performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(ComposerTestTags.DRAFT).performTextInput("!")
        compose.waitForIdle()

        compose.onNodeWithText("Not sent", substring = true).assertDoesNotExist()
    }

    /**
     * TC-TX-09. The provider refuses the insert: nothing is stored, so the words exist nowhere but here. A fake
     * provider throwing is not a phone doing it.
     */
    @Test
    fun `a reply the provider would not store keeps its words and says it was not sent`() {
        messages.insertOutgoingFailure = SecurityException("refused")
        show()
        compose.onNodeWithTag(ComposerTestTags.DRAFT).performTextInput("on my way")

        compose.onNodeWithTag(ComposerTestTags.SEND).performClick()
        compose.waitForIdle()

        assertThat(messages.sent).isEmpty()
        compose.onNodeWithTag(ComposerTestTags.DRAFT).assertTextContains("on my way")
        compose.onNodeWithText("Not sent", substring = true).assertIsDisplayed()
    }
}
