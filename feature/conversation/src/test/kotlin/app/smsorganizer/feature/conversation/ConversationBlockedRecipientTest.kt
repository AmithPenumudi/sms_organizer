package app.smsorganizer.feature.conversation

import app.cash.turbine.test
import app.smsorganizer.core.domain.ArchiveConversation
import app.smsorganizer.core.domain.BlockSender
import app.smsorganizer.core.domain.DeleteMessages
import app.smsorganizer.core.domain.DownloadWaitingMms
import app.smsorganizer.core.domain.ExplainCategory
import app.smsorganizer.core.domain.MarkConversationRead
import app.smsorganizer.core.domain.MarkRead
import app.smsorganizer.core.domain.MuteConversation
import app.smsorganizer.core.domain.ObserveConversation
import app.smsorganizer.core.domain.PinConversation
import app.smsorganizer.core.domain.RecipientGuard
import app.smsorganizer.core.domain.RetrySend
import app.smsorganizer.core.domain.ScheduleMessage
import app.smsorganizer.core.domain.SendMessage
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.ScheduleNotice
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
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * Step 2.19, ADR-0047: what a conversation with a **blocked** contact does when the user tries to send, retry or schedule.
 * The domain refuses (`BlockedRecipientRoutesTest`); this is the screen's half: the words come back, nothing is stored
 * or handed to the radio, and the screen says why instead of looking as if the send vanished.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ConversationBlockedRecipientTest {
    private val messages = FakeMessageRepository()
    private val meta = FakeConversationMetaRepository()
    private val gateway = FakeSmsGateway()
    private val scheduled = FakeScheduledMessageRepository()
    private val notifier = FakeNotifier()

    @Before
    fun setMainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetMainDispatcher() = Dispatchers.resetMain()

    @Test
    fun `a send to a blocked contact gives the words back and says why`() =
        runTest {
            messages.messages.value = listOf(received())
            val viewModel = viewModel(allowed = false)

            viewModel.uiState.test {
                awaitItem()
                viewModel.onDraftChange("On my way")
                awaitItem()

                viewModel.onSend()

                val state = expectMostRecentItem()
                assertThat(state.draft).isEqualTo("On my way")
                assertThat(state.scheduleNotice).isEqualTo(ScheduleNotice.RecipientBlocked)
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(messages.sent).isEmpty()
            assertThat(gateway.sent).isEmpty()
        }

    @Test
    fun `a send to a contact who is not blocked clears the draft as before`() =
        runTest {
            messages.messages.value = listOf(received())
            val viewModel = viewModel(allowed = true)

            viewModel.uiState.test {
                awaitItem()
                viewModel.onDraftChange("On my way")
                awaitItem()

                viewModel.onSend()

                assertThat(expectMostRecentItem().draft).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(messages.sent).hasSize(1)
        }

    @Test
    fun `scheduling to a blocked contact keeps the draft, makes no row and says why`() =
        runTest {
            messages.messages.value = listOf(received())
            val viewModel = viewModel(allowed = false)

            viewModel.uiState.test {
                awaitItem()
                viewModel.onDraftChange("Happy birthday")
                awaitItem()

                viewModel.onSchedule(fireAt = 1_000_000L)

                val state = expectMostRecentItem()
                assertThat(state.draft).isEqualTo("Happy birthday")
                assertThat(state.scheduleNotice).isEqualTo(ScheduleNotice.RecipientBlocked)
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(scheduled.rows).isEmpty()
        }

    @Test
    fun `retrying a failed bubble to a blocked contact says why and sends nothing`() =
        runTest {
            messages.rows[FAILED_ID] = failed()
            val viewModel = viewModel(allowed = false)

            viewModel.uiState.test {
                awaitItem()

                viewModel.onRetry(FAILED_ID)

                assertThat(expectMostRecentItem().scheduleNotice).isEqualTo(ScheduleNotice.RecipientBlocked)
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(gateway.sent).isEmpty()
        }

    private fun viewModel(allowed: Boolean): ConversationViewModel {
        val labels = FakeLabelRepository()
        val guard = RecipientGuard { allowed }
        return ConversationViewModel(
            observeConversation =
                ObserveConversation(
                    messages,
                    FakeContactRepository(),
                    labels,
                    meta,
                    UnconfinedTestDispatcher(),
                ),
            sendMessage = SendMessage(messages, gateway, guard) { 0L },
            retrySend = RetrySend(messages, gateway, notifier, guard),
            downloadWaitingMms = DownloadWaitingMms(messages, {}) { 0L },
            blockSender = BlockSender(FakeBlockedSenderRepository()),
            deleteMessages = DeleteMessages(messages, forgetNothing(messages)),
            markRead = MarkRead(messages),
            markConversationRead = MarkConversationRead(messages, notifier),
            simRepository = FakeSimRepository(),
            explainCategory = ExplainCategory(labels),
            pinConversation = PinConversation(meta) { 5L },
            scheduleMessage = ScheduleMessage(scheduled, FakeAlarmScheduler(), guard, { 0L }) { _, _ -> },
            muteConversation = MuteConversation(meta),
            archiveConversation = ArchiveConversation(meta) { 6L },
            threadId = 7,
        )
    }

    private fun received() =
        Message(
            id = 1,
            threadId = 7,
            address = "+919876500000",
            body = "See you at 7",
            timestamp = 1_000L,
            box = MessageBox.INBOX,
            isRead = true,
        )

    private fun failed() = received().copy(id = FAILED_ID, box = MessageBox.FAILED)

    private companion object {
        const val FAILED_ID = 42L
    }
}
