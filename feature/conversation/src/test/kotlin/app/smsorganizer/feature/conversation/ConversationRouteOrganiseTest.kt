package app.smsorganizer.feature.conversation

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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
 * The wiring from the overflow to a write, through [ConversationRoute]'s real ViewModel and use cases
 * (step 2.5a): Pin toggles by what the thread is *now*, and Archive leaves the thread.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ConversationRouteOrganiseTest {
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

    private fun choose(tag: String) {
        compose.onNodeWithTag(ConversationTestTags.MENU).performClick()
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    @Test
    fun `Pin pins the thread, and the next Pin unpins it`() {
        show()

        choose(ConversationTestTags.PIN)
        assertThat(meta.writes).containsExactly("pin" to listOf(7L))

        choose(ConversationTestTags.PIN)
        assertThat(meta.writes).containsExactly("pin" to listOf(7L), "unpin" to listOf(7L)).inOrder()
    }

    @Test
    fun `Archive archives the thread and leaves it`() {
        show()

        choose(ConversationTestTags.ARCHIVE)

        assertThat(meta.writes).containsExactly("archive" to listOf(7L))
        assertThat(left).isEqualTo(1)
    }

    @Test
    fun `Mute mutes the thread, and the next Mute unmutes it`() {
        show()

        choose(ConversationTestTags.MUTE)
        assertThat(meta.writes).containsExactly("mute" to listOf(7L))

        choose(ConversationTestTags.MUTE)
        assertThat(meta.writes).containsExactly("mute" to listOf(7L), "unmute" to listOf(7L)).inOrder()
        assertThat(left).isEqualTo(0)
    }

    @Test
    fun `Pin does not leave the thread`() {
        show()

        choose(ConversationTestTags.PIN)

        assertThat(left).isEqualTo(0)
    }
}
