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
import app.smsorganizer.core.model.ContactTarget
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
import kotlinx.coroutines.launch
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
 * Selection mode in the inbox (step 1.7d, **TC-SEL-01, TC-SEL-03, TC-SEL-04**).
 *
 * Selecting is a question for the ViewModel and not the screen, for the reason
 * the undo window is one: it has to survive a rotation, and a `remember` in a
 * composable does not.
 *
 * The undo here is 1.6c's window with a **set** in place of a thread id, which
 * is where the one real design question of this step lives: a message arriving
 * mid-window spares the thread it arrived in and **not** the rest of the
 * selection. Deleting three conversations and being handed back all three
 * because one of them got a message would be a delete that silently did not
 * happen, and the user has already watched three rows disappear.
 *
 * Every snippet is synthetic (CLAUDE.md).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class InboxSelectionTest {
    private val messages = FakeMessageRepository()
    private val labels = FakeLabelRepository()
    private val meta = FakeConversationMetaRepository()
    private val scanProgress = FakeScanProgressSource()
    private val notifier = FakeNotifier()

    @Before
    fun setMainDispatcher() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun resetMainDispatcher() {
        Dispatchers.resetMain()
    }

    @Test
    fun `selecting a conversation puts the screen in selection mode`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1), conversation(threadId = 2))
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()

            model.onToggleSelection(threadId = 1)
            runCurrent()

            assertThat(model.uiState.value.selected).containsExactly(1L)
            assertThat(model.uiState.value.isSelecting).isTrue()
        }

    @Test
    fun `selecting the same conversation twice takes it out of the selection again`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1))
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()

            model.onToggleSelection(threadId = 1)
            runCurrent()
            model.onToggleSelection(threadId = 1)
            runCurrent()

            // The last one out ends selection mode, which is what makes a
            // mis-tap recoverable without reaching for back.
            assertThat(model.uiState.value.selected).isEmpty()
            assertThat(model.uiState.value.isSelecting).isFalse()
        }

    /** TC-CONT-03: the offer is about one sender, so it exists only while one row is selected. */
    @Test
    fun `the contact offer is there for exactly one selected row`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1), conversation(threadId = 2))
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()

            model.onToggleSelection(threadId = 1)
            runCurrent()
            assertThat(model.uiState.value.selectionContact)
                .isEqualTo(ContactTarget.Unsaved("+919876500001"))

            model.onToggleSelection(threadId = 2)
            runCurrent()
            assertThat(model.uiState.value.selectionContact).isNull()
        }

    /** A second selected thread that has left the list still counts: the bar says "2 selected". */
    @Test
    fun `no contact offer when the other selected thread has left the list`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1), conversation(threadId = 2))
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()
            model.onToggleSelection(threadId = 1)
            model.onToggleSelection(threadId = 2)
            runCurrent()

            messages.conversations.value = listOf(conversation(threadId = 1))
            runCurrent()

            assertThat(model.uiState.value.selected).hasSize(2)
            assertThat(model.uiState.value.selectionContact).isNull()
        }

    /** TC-CONT-02 on the row (TC-CONT-03): a header with no digits is nobody's contact. */
    @Test
    fun `a selected header sender gets no contact offer`() =
        runTest {
            messages.conversations.value =
                listOf(conversation(threadId = 1).copy(addresses = listOf("AX-HDFCBK-T")))
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()

            model.onToggleSelection(threadId = 1)
            runCurrent()

            assertThat(model.uiState.value.selected).containsExactly(1L)
            assertThat(model.uiState.value.selectionContact).isNull()
        }

    /** TC-SEL-04. */
    @Test
    fun `leaving selection mode deselects and keeps the conversations`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1), conversation(threadId = 2))
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()
            model.onToggleSelection(threadId = 1)
            model.onToggleSelection(threadId = 2)
            runCurrent()

            model.onClearSelection()
            runCurrent()

            assertThat(model.uiState.value.selected).isEmpty()
            // Nothing was deleted and nothing was hidden: back out of selection
            // mode is not back out of the inbox.
            assertThat(
                model.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(1L, 2L)
            assertThat(messages.deletedThreads).isEmpty()
        }

    /** TC-SEL-01, the undo half. */
    @Test
    fun `one undo brings back every conversation in the selection`() =
        runTest {
            messages.conversations.value =
                listOf(conversation(threadId = 1), conversation(threadId = 2), conversation(threadId = 3))
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()
            model.onToggleSelection(threadId = 1)
            model.onToggleSelection(threadId = 2)
            model.onToggleSelection(threadId = 3)
            runCurrent()

            model.onDeleteSelected()
            runCurrent()
            assertThat(model.uiState.value.conversations).isEmpty()
            assertThat(model.uiState.value.isDeletePending).isTrue()

            model.onUndoDelete()
            advanceTimeBy(UNDO_WINDOW_MS * 2)
            runCurrent()

            assertThat(
                model.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(1L, 2L, 3L)
            assertThat(messages.deletedThreads).isEmpty()
        }

    /** TC-SEL-01, the delete half. */
    @Test
    fun `every conversation in the selection goes when the window runs out`() =
        runTest {
            messages.conversations.value =
                listOf(conversation(threadId = 1), conversation(threadId = 2), conversation(threadId = 3))
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()
            model.onToggleSelection(threadId = 1)
            model.onToggleSelection(threadId = 3)
            runCurrent()

            model.onDeleteSelected()
            advanceTimeBy(UNDO_WINDOW_MS * 2)
            runCurrent()

            assertThat(messages.deletedThreads).containsExactly(1L, 3L)
            assertThat(model.uiState.value.isDeletePending).isFalse()
        }

    @Test
    fun `deleting a selection leaves selection mode at once`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1))
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()
            model.onToggleSelection(threadId = 1)
            runCurrent()

            model.onDeleteSelected()
            runCurrent()

            // The selection bar goes with the rows it was about; what is on
            // screen while the window is open is the undo bar.
            assertThat(model.uiState.value.isSelecting).isFalse()
        }

    @Test
    fun `a message arriving spares the thread it arrived in and not the rest`() =
        runTest {
            messages.conversations.value =
                listOf(conversation(threadId = 1), conversation(threadId = 2), conversation(threadId = 3))
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()
            model.onToggleSelection(threadId = 1)
            model.onToggleSelection(threadId = 2)
            model.onToggleSelection(threadId = 3)
            runCurrent()
            model.onDeleteSelected()
            runCurrent()

            messages.conversations.value =
                listOf(
                    conversation(threadId = 1),
                    conversation(threadId = 2, at = SENT + 1),
                    conversation(threadId = 3),
                )
            runCurrent()

            // Back on screen immediately, not when the window ends: a thread
            // with a new message in it is not pending deletion any more, and
            // the row has to say so while the undo bar is still up.
            assertThat(
                model.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(2L)

            advanceTimeBy(UNDO_WINDOW_MS * 2)
            runCurrent()

            assertThat(messages.deletedThreads).containsExactly(1L, 3L)
        }

    @Test
    fun `marking a selection read marks each of its threads read`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1), conversation(threadId = 2))
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()
            model.onToggleSelection(threadId = 1)
            model.onToggleSelection(threadId = 2)
            runCurrent()

            model.onMarkSelectedRead()
            runCurrent()

            // Thread by thread and not one sweep: each carries a notification
            // of its own, and MarkConversationRead is what takes one down.
            assertThat(messages.markedRead).containsExactly(1L, 2L)
            assertThat(notifier.cancelled).containsExactly(1L, 2L)
            assertThat(model.uiState.value.isSelecting).isFalse()
        }

    /**
     * TC-READ-16 (step 2.35): the other direction. Each selected thread goes back to unread **by its newest
     * received message**, and by nothing else: the sent message that is newer, and the thread nobody selected,
     * are both there to be wrongly chosen. Nothing is marked read and no notification is touched.
     */
    @Test
    fun `marking a selection unread marks each thread's newest received message`() =
        runTest {
            messages.conversations.value =
                listOf(conversation(threadId = 1), conversation(threadId = 2), conversation(threadId = 3))
            messages.pageable +=
                listOf(
                    received(id = 10, thread = 1, at = 1_000),
                    received(id = 11, thread = 1, at = 2_000),
                    received(id = 12, thread = 1, at = 3_000, box = MessageBox.SENT),
                    received(id = 20, thread = 2, at = 1_500),
                    received(id = 30, thread = 3, at = 9_000),
                )
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()
            model.onToggleSelection(threadId = 1)
            model.onToggleSelection(threadId = 2)
            runCurrent()

            model.onMarkSelectedUnread()
            runCurrent()

            assertThat(messages.markedMessagesUnread)
                .containsExactly(listOf(MessageRef(11, MessageKind.SMS)), listOf(MessageRef(20, MessageKind.SMS)))
                .inOrder()
            assertThat(messages.markedRead).isEmpty()
            assertThat(notifier.cancelled).isEmpty()
            assertThat(model.uiState.value.isSelecting).isFalse()
        }

    /** TC-SEL-03, the half phase 1 can satisfy. */
    @Test
    fun `mark everything read asks once and names no thread`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1), conversation(threadId = 2))
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()

            model.onMarkEverythingRead()
            runCurrent()

            assertThat(messages.markAllReadCalls).isEqualTo(1)
            // Not a loop over the threads on screen: a thread that is not in
            // the list the inbox happens to hold still goes read.
            assertThat(messages.markedRead).isEmpty()
            assertThat(notifier.cancelledAllIncoming).isEqualTo(1)
        }

    /**
     * The empty guard in `startDelete` earns its place: without it a
     * subjectless delete cancels the open window and clears `pending`, so the
     * conversations come back on screen and are never deleted.
     */
    @Test
    fun `an empty delete does not disturb a window already open`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1))
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()
            model.onToggleSelection(threadId = 1)
            runCurrent()
            model.onDeleteSelected()
            runCurrent()

            model.onDeleteSelected()
            runCurrent()

            assertThat(model.uiState.value.isDeletePending).isTrue()
            advanceTimeBy(UNDO_WINDOW_MS * 2)
            runCurrent()
            assertThat(messages.deletedThreads).containsExactly(1L)
        }

    /**
     * Everything is read, so a selection whose only remaining action is *mark
     * read* has nothing left to do. Leaving it standing would leave a bar
     * offering a write that changes nothing.
     */
    @Test
    fun `mark everything read leaves selection mode`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1))
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()
            model.onToggleSelection(threadId = 1)
            runCurrent()

            model.onMarkEverythingRead()
            runCurrent()

            assertThat(model.uiState.value.selected).isEmpty()
            assertThat(model.uiState.value.isSelecting).isFalse()
        }

    /**
     * The baseline is read off the rows on screen, so a selected thread that is
     * no longer on screen has none -- and that is a real state, not a contrived
     * one: the inbox re-emits for every change in the provider, so a thread can
     * disappear between the long press and the tap on Delete.
     *
     * It gets `Long.MAX_VALUE`, which nothing can beat, so nothing can spare
     * it. The alternative is worse than it looks: a baseline of 0 would make
     * the *next* emission of any row spare a thread the user asked to delete,
     * and they would be left looking at a row they watched disappear.
     */
    @Test
    fun `a selected thread that has left the inbox cannot be spared`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1), conversation(threadId = 2))
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()
            model.onToggleSelection(threadId = 1)
            runCurrent()

            // Thread 1 is gone from the provider's answer before Delete is
            // tapped, so there is no row to take a baseline from.
            messages.conversations.value = listOf(conversation(threadId = 2))
            runCurrent()

            model.onDeleteSelected()
            runCurrent()

            // Then it comes back mid-window -- provider churn, not a new
            // message. This is the emission that tells the two baselines
            // apart: against `Long.MAX_VALUE` nothing here is newer, so the
            // delete stands; against a baseline of 0 this row would read as an
            // arrival and spare a thread the user asked to delete.
            messages.conversations.value =
                listOf(conversation(threadId = 1), conversation(threadId = 2))
            runCurrent()

            advanceTimeBy(UNDO_WINDOW_MS + 1)
            runCurrent()
            assertThat(messages.deletedThreads).containsExactly(1L)
        }

    private fun viewModel() =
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
                DeleteConversation(messages, notifier, forgetNothing(messages), meta, {}) { _, _ -> },
            deleteWindow = DeleteWindow(),
            markConversationRead = MarkConversationRead(messages, notifier),
            markConversationUnread = MarkConversationUnread(messages),
            markAllRead = MarkAllRead(messages, notifier),
            moveConversation = MoveConversation(labels) { 0L },
            pinConversation = PinConversation(meta) { 0L },
            muteConversation = MuteConversation(meta),
            archiveConversation = ArchiveConversation(meta) { 0L },
            scanProgress = scanProgress,
        )

    private fun received(
        id: Long,
        thread: Long,
        at: Long,
        box: MessageBox = MessageBox.INBOX,
    ) = Message(
        id = id,
        threadId = thread,
        address = "+91987650000$thread",
        body = "x",
        timestamp = at,
        box = box,
        isRead = true,
    )

    private fun conversation(
        threadId: Long,
        at: Long = SENT,
    ) = Conversation(
        threadId = threadId,
        timestamp = at,
        snippet = "Your parcel is out for delivery",
        messageCount = 1,
        isRead = false,
        addresses = listOf("+91987650000$threadId"),
    )

    private companion object {
        const val SENT = 1_700_000_000_000L

        /** `InboxViewModel.UNDO_WINDOW_MS`, which is private to it. */
        const val UNDO_WINDOW_MS = 10_000L
    }
}
