package app.smsorganizer.feature.conversation

import app.cash.turbine.test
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
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.CategoryExplanation
import app.smsorganizer.core.model.CategoryExplanation.Basis
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.MmsWaiting
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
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
 * TC-SCAN-19 (step 2.34): what "Why this category?" says of a thread with nothing received in it. Its own class because
 * `ConversationViewModelTest` is at detekt's size limit; it has its own small builder, like
 * `ConversationMarkReadOnOpenTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ConversationWhyViewModelTest {
    private val messages = FakeMessageRepository()
    private val gateway = FakeSmsGateway()
    private val sims = FakeSimRepository()
    private val blocked = FakeBlockedSenderRepository()
    private val labels = FakeLabelRepository()
    private val meta = FakeConversationMetaRepository()
    private val scheduled = FakeScheduledMessageRepository()
    private val alarms = FakeAlarmScheduler()

    @Before
    fun setMainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetMainDispatcher() = Dispatchers.resetMain()

    /**
     * TC-SCAN-19 (step 2.34), the case as observed: a thread the user has only ever sent to. Nothing arrives in it to
     * be classified, so "not sorted yet" would wait for ever.
     */
    @Test
    fun `a thread with only sent messages is not told it is waiting to be sorted`() =
        runTest {
            messages.messages.value =
                listOf(message(id = 1, box = MessageBox.SENT), message(id = 2, box = MessageBox.SENT))
            val viewModel = viewModel()

            viewModel.uiState.test {
                awaitItem()
                viewModel.onWhyThisCategory()

                assertThat(expectMostRecentItem().explanation)
                    .isEqualTo(CategoryExplanation(Category.PERSONAL, Basis.NOTHING_RECEIVED))
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * The same defect from the other side, and the commoner one: the user's own reply is the newest message, and it can
     * never have a label. The thread **is** sorted -- by the message it replied to -- and must say so.
     */
    @Test
    fun `a reply sent last does not hide the label of the message it answered`() =
        runTest {
            messages.messages.value = listOf(message(id = 1), message(id = 2, box = MessageBox.SENT))
            labels.save(label(1, Category.TRANSACTIONAL, Reason.DLT_SUFFIX), messageDate = 1)
            val viewModel = viewModel()

            viewModel.uiState.test {
                awaitItem()
                viewModel.onWhyThisCategory()

                assertThat(expectMostRecentItem().explanation)
                    .isEqualTo(CategoryExplanation(Category.TRANSACTIONAL, Basis.DLT_SUFFIX))
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * A message waiting at the carrier **will** be sorted -- when it is downloaded and classified -- so it keeps the
     * waiting explanation. Only a thread where nothing can arrive is told otherwise.
     */
    @Test
    fun `a thread whose only received message is still waiting to download is still waiting to be sorted`() =
        runTest {
            messages.messages.value = listOf(message(id = 1).copy(waiting = MmsWaiting()))
            val viewModel = viewModel()

            viewModel.uiState.test {
                awaitItem()
                viewModel.onWhyThisCategory()

                assertThat(expectMostRecentItem().explanation)
                    .isEqualTo(CategoryExplanation(Category.PERSONAL, Basis.NOT_SORTED_YET))
                cancelAndIgnoreRemainingEvents()
            }
        }

    private fun label(
        id: Long,
        category: Category,
        reason: Reason,
    ) = MessageLabel(
        message = MessageRef(id, MessageKind.SMS),
        threadId = 7,
        sender = SenderBlockKey(SenderBlockKind.NUMBER, "9876500000"),
        classification = Classification(category, reason, 0.9f),
        classifierVersion = 1,
        classifiedAt = 1,
    )

    private fun message(
        id: Long = 1,
        box: MessageBox = MessageBox.INBOX,
    ) = Message(
        id = id,
        threadId = 7,
        address = "+919876500000",
        body = "See you at 7",
        timestamp = SENT,
        box = box,
        isRead = true,
    )

    private fun viewModel() =
        ConversationViewModel(
            observeConversation =
                ObserveConversation(
                    messages,
                    FakeContactRepository(emptyMap()),
                    labels,
                    meta,
                    UnconfinedTestDispatcher(),
                ),
            sendMessage = SendMessage(messages, gateway, RecipientGuard { true }) { NOW },
            retrySend = RetrySend(messages, gateway, FakeNotifier(), RecipientGuard { true }) { NOW },
            downloadWaitingMms = DownloadWaitingMms(messages, { }) { NOW },
            blockSender = BlockSender(blocked, scheduled) { _, _ -> },
            blockImpact = { null },
            deleteMessages = DeleteMessages(messages, forgetNothing(messages)),
            markRead = MarkRead(messages),
            markUnread = MarkUnread(messages),
            markConversationRead = MarkConversationRead(messages, FakeNotifier()),
            simRepository = sims,
            explainCategory = ExplainCategory(labels),
            pinConversation = PinConversation(meta) { NOW },
            scheduleMessage = ScheduleMessage(scheduled, alarms, RecipientGuard { true }, { NOW }) { _, _ -> },
            muteConversation = MuteConversation(meta),
            archiveConversation = ArchiveConversation(meta) { NOW },
            threadId = 7,
        )

    private companion object {
        const val SENT = 1_796_463_660_000L
        const val NOW = 1_796_490_000_000L
    }
}
