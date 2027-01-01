package app.smsorganizer.feature.inbox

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
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * Step 2.18, through the inbox: deleting a conversation takes its scheduled messages with it, and a message that comes
 * due while the delete waits out its undo window is held and not sent (ADR-0009, FR-M21).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class InboxDeleteScheduledTest {
    private val messages = FakeMessageRepository()
    private val notifier = FakeNotifier()
    private val window = DeleteWindow()

    /** What `ForgetScheduled` was asked to forget, and whether the sender was still held at that moment. */
    private val forgotten = mutableListOf<Pair<SenderBlockKey, Boolean>>()

    @Before
    fun setMainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetMainDispatcher() = Dispatchers.resetMain()

    @Test
    fun `the person is held from the tap until the delete has taken their scheduled messages`() =
        runTest {
            messages.conversations.value = listOf(conversation(THREAD, ADDRESS))
            val viewModel = collecting()

            viewModel.deleteRow(THREAD)
            runCurrent()
            assertThat(window.isHeld(ADDRESS)).isTrue()
            assertThat(forgotten).isEmpty()

            advanceTimeBy(UNDO_WINDOW_MS + 1)
            runCurrent()

            // Forgotten, and still held at that moment: released only after, so a held alarm cannot fire between the
            // delete and the discard.
            assertThat(forgotten).containsExactly(KEY to true)
            assertThat(window.isHeld(ADDRESS)).isFalse()
        }

    @Test
    fun `an undo releases the person and forgets nothing`() =
        runTest {
            messages.conversations.value = listOf(conversation(THREAD, ADDRESS))
            val viewModel = collecting()
            viewModel.deleteRow(THREAD)
            runCurrent()

            viewModel.onUndoDelete()
            runCurrent()
            advanceTimeBy(UNDO_WINDOW_MS * 2)
            runCurrent()

            assertThat(window.isHeld(ADDRESS)).isFalse()
            assertThat(forgotten).isEmpty()
        }

    @Test
    fun `a message arriving spares the conversation, releases the person and forgets nothing`() =
        runTest {
            messages.conversations.value = listOf(conversation(THREAD, ADDRESS))
            val viewModel = collecting()
            viewModel.deleteRow(THREAD)
            runCurrent()

            messages.conversations.value = listOf(conversation(THREAD, ADDRESS, at = SENT + 1))
            runCurrent()
            advanceTimeBy(UNDO_WINDOW_MS * 2)
            runCurrent()

            assertThat(forgotten).isEmpty()
            assertThat(messages.deletedThreads).isEmpty()
            assertThat(window.isHeld(ADDRESS)).isFalse()
        }

    @Test
    fun `a group has no single recipient, so nothing is held and nothing forgotten`() =
        runTest {
            messages.conversations.value = listOf(conversation(THREAD, ADDRESS, OTHER_ADDRESS))
            val viewModel = collecting()

            viewModel.deleteRow(THREAD)
            runCurrent()
            assertThat(window.isHeld(ADDRESS)).isFalse()
            advanceTimeBy(UNDO_WINDOW_MS + 1)
            runCurrent()

            assertThat(messages.deletedThreads).containsExactly(THREAD)
            assertThat(forgotten).isEmpty()
        }

    @Test
    fun `deleting one of two conversations holds and forgets only that person`() =
        runTest {
            messages.conversations.value =
                listOf(conversation(THREAD, ADDRESS), conversation(OTHER_THREAD, OTHER_ADDRESS))
            val viewModel = collecting()

            viewModel.deleteRow(THREAD)
            runCurrent()
            assertThat(window.isHeld(ADDRESS)).isTrue()
            assertThat(window.isHeld(OTHER_ADDRESS)).isFalse()
            advanceTimeBy(UNDO_WINDOW_MS + 1)
            runCurrent()

            assertThat(forgotten.map { it.first }).containsExactly(KEY)
        }

    private fun TestScope.collecting(): InboxViewModel {
        val viewModel = viewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        runCurrent()
        return viewModel
    }

    private fun InboxViewModel.deleteRow(threadId: Long) {
        onToggleSelection(threadId)
        onDeleteSelected()
    }

    private fun viewModel(): InboxViewModel {
        val labels = FakeLabelRepository()
        val meta = FakeConversationMetaRepository()
        return InboxViewModel(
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
                DeleteConversation(messages, notifier, forgetNothing(messages), meta, { sender ->
                    forgotten += sender to window.isHeld(ADDRESS)
                }) { _, _ -> },
            deleteWindow = window,
            markConversationRead = MarkConversationRead(messages, notifier),
            markConversationUnread = MarkConversationUnread(messages),
            markAllRead = MarkAllRead(messages, notifier),
            moveConversation = MoveConversation(labels) { 0L },
            pinConversation = PinConversation(meta) { 0L },
            muteConversation = MuteConversation(meta),
            archiveConversation = ArchiveConversation(meta) { 0L },
            scanProgress = FakeScanProgressSource(),
        )
    }

    private fun conversation(
        threadId: Long,
        vararg addresses: String,
        at: Long = SENT,
    ) = Conversation(
        threadId = threadId,
        timestamp = at,
        snippet = "snippet",
        messageCount = 1,
        isRead = true,
        recipientIds = addresses.indices.map { it.toLong() + 1 },
        addresses = addresses.toList(),
    )

    private companion object {
        const val THREAD = 7L
        const val OTHER_THREAD = 8L
        const val ADDRESS = "+919876500000"

        /** What the app calls that number: a ten-digit key, whatever its country code or spacing (`SenderParser`). */
        val KEY = SenderBlockKey(SenderBlockKind.NUMBER, "9876500000")
        const val OTHER_ADDRESS = "+919876500001"
        const val SENT = 1_700_000_000_000L
        const val UNDO_WINDOW_MS = 10_000L
    }
}
