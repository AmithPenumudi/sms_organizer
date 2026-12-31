package app.smsorganizer.feature.inbox

import app.cash.turbine.test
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
import app.smsorganizer.core.domain.ScanProgress
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.Conversation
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

@OptIn(ExperimentalCoroutinesApi::class)
class InboxViewModelTest {
    private val messages = FakeMessageRepository()
    private val labels = FakeLabelRepository()
    private val meta = FakeConversationMetaRepository()
    private val scanProgress = FakeScanProgressSource()
    private val notifier = FakeNotifier()

    @Before
    fun setMainDispatcher() {
        // viewModelScope is hard-wired to Dispatchers.Main.
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun resetMainDispatcher() {
        Dispatchers.resetMain()
    }

    /**
     * Loading and empty are different states, and the screen shows different
     * things for them: a first frame that claimed "no messages" and then filled
     * in would be a bug the user sees.
     */
    @Test
    fun `the inbox starts out loading, not empty`() =
        runTest {
            val state = viewModel().uiState.value

            assertThat(state.isLoading).isTrue()
            assertThat(state.isEmpty).isFalse()
        }

    @Test
    fun `named conversations reach the state`() =
        runTest {
            messages.conversations.value = listOf(conversation())

            viewModel(saved = mapOf("+919876500000" to Contact("Sakura"))).uiState.test {
                val loaded = awaitItem()

                assertThat(loaded.isLoading).isFalse()
                assertThat(loaded.conversations.single().displayName).isEqualTo("Sakura")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `an inbox with no conversations is empty rather than loading`() =
        runTest {
            viewModel().uiState.test {
                assertThat(awaitItem().isEmpty).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a new message reaches the open screen`() =
        runTest {
            viewModel().uiState.test {
                awaitItem()

                messages.conversations.value = listOf(conversation(snippet = "Your OTP is 123456"))

                assertThat(awaitItem().conversations.single().snippet).isEqualTo("Your OTP is 123456")
                cancelAndIgnoreRemainingEvents()
            }
        }

    // ---- Tabs, unread counts and the scan's progress (step 2.2b, FR-S2, TC-SCAN-02) ----

    @Test
    fun `the inbox opens on Personal and shows only that tab's conversations`() =
        runTest {
            messages.conversations.value =
                listOf(conversation(threadId = 1), conversation(threadId = 2), conversation(threadId = 3))
            labels.conversationCategories.value = mapOf(2L to Category.TRANSACTIONAL, 3L to Category.PROMOTIONAL)
            val viewModel = collecting()

            val state = viewModel.uiState.value

            assertThat(state.tab).isEqualTo(Category.PERSONAL)
            assertThat(state.conversations.map { it.threadId }).containsExactly(1L)
        }

    @Test
    fun `choosing a tab shows that tab's conversations`() =
        runTest {
            messages.conversations.value =
                listOf(conversation(threadId = 1), conversation(threadId = 2), conversation(threadId = 3))
            labels.conversationCategories.value = mapOf(2L to Category.TRANSACTIONAL, 3L to Category.PROMOTIONAL)
            val viewModel = collecting()

            viewModel.onSelectTab(Category.TRANSACTIONAL)

            assertThat(
                viewModel.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(2L)
            viewModel.onSelectTab(Category.PROMOTIONAL)
            assertThat(
                viewModel.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(3L)
        }

    @Test
    fun `each tab counts its own unread conversations, and not the read ones`() =
        runTest {
            messages.conversations.value =
                listOf(
                    conversation(threadId = 1, isRead = false),
                    conversation(threadId = 2, isRead = false),
                    conversation(threadId = 3, isRead = true),
                    conversation(threadId = 4, isRead = false),
                )
            labels.conversationCategories.value =
                mapOf(2L to Category.TRANSACTIONAL, 3L to Category.TRANSACTIONAL, 4L to Category.PROMOTIONAL)
            val state = collecting().uiState.value

            assertThat(state.unread(Category.PERSONAL)).isEqualTo(1)
            assertThat(state.unread(Category.TRANSACTIONAL)).isEqualTo(1)
            assertThat(state.unread(Category.PROMOTIONAL)).isEqualTo(1)
        }

    /** The count follows the tab being chosen, not the tab being shown. */
    @Test
    fun `the counts of the tabs not on screen are still counted`() =
        runTest {
            messages.conversations.value =
                listOf(conversation(threadId = 1, isRead = false), conversation(threadId = 2, isRead = false))
            labels.conversationCategories.value = mapOf(2L to Category.PROMOTIONAL)
            val viewModel = collecting()

            viewModel.onSelectTab(Category.PERSONAL)

            assertThat(viewModel.uiState.value.unread(Category.PROMOTIONAL)).isEqualTo(1)
        }

    @Test
    fun `a conversation waiting out its delete is in no tab's count`() =
        runTest {
            messages.conversations.value =
                listOf(conversation(threadId = 1, isRead = false), conversation(threadId = 2, isRead = false))
            val viewModel = collecting()

            viewModel.deleteRow(1)

            assertThat(viewModel.uiState.value.unread(Category.PERSONAL)).isEqualTo(1)
        }

    @Test
    fun `choosing a tab ends a selection, because a selection is of one tab's rows`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1))
            val viewModel = collecting()
            viewModel.onToggleSelection(1)
            assertThat(viewModel.uiState.value.isSelecting).isTrue()

            viewModel.onSelectTab(Category.PROMOTIONAL)

            assertThat(viewModel.uiState.value.isSelecting).isFalse()
        }

    @Test
    fun `an empty tab is not an empty phone`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1))
            val viewModel = collecting()

            viewModel.onSelectTab(Category.PROMOTIONAL)

            val state = viewModel.uiState.value
            assertThat(state.isTabEmpty).isTrue()
            assertThat(state.isEmpty).isFalse()
        }

    @Test
    fun `a conversation moves tab as a scan reaches it`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1))
            val viewModel = collecting()
            assertThat(
                viewModel.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(1L)

            labels.conversationCategories.value = mapOf(1L to Category.PROMOTIONAL)

            assertThat(viewModel.uiState.value.conversations).isEmpty()
            assertThat(viewModel.uiState.value.unread(Category.PROMOTIONAL)).isEqualTo(0)
            viewModel.onSelectTab(Category.PROMOTIONAL)
            assertThat(
                viewModel.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(1L)
        }

    @Test
    fun `the scan's progress reaches the state, and goes when the scan does`() =
        runTest {
            val viewModel = collecting()
            assertThat(viewModel.uiState.value.scan).isNull()

            scanProgress.progress.value = ScanProgress(500, 10_000)
            assertThat(viewModel.uiState.value.scan).isEqualTo(ScanProgress(500, 10_000))

            scanProgress.progress.value = null
            assertThat(viewModel.uiState.value.scan).isNull()
        }

    // ---- Move to... and its undo (step 2.2c, FR-S5, TC-MOVE-01) ----

    private fun TestScope.selecting(vararg threads: Long): InboxViewModel {
        val viewModel = collecting()
        threads.forEach(viewModel::onToggleSelection)
        runCurrent()
        return viewModel
    }

    @Test
    fun `moving a selected conversation moves its sender, ends the selection and offers an undo`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1))
            val viewModel = selecting(1)
            assertThat(viewModel.uiState.value.canMoveSelection).isTrue()

            viewModel.onMoveSelected(Category.PROMOTIONAL)
            runCurrent()

            assertThat(labels.moves.map { it.second }).containsExactly(Category.PROMOTIONAL)
            assertThat(viewModel.uiState.value.isSelecting).isFalse()
            assertThat(viewModel.uiState.value.moved).isEqualTo(MovedNotice(Category.PROMOTIONAL))
        }

    @Test
    fun `a moved conversation leaves its tab and is in the one it was moved to`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1))
            val viewModel = selecting(1)

            viewModel.onMoveSelected(Category.PROMOTIONAL)
            runCurrent()

            assertThat(viewModel.uiState.value.conversations).isEmpty()
            viewModel.onSelectTab(Category.PROMOTIONAL)
            assertThat(
                viewModel.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(1L)
        }

    @Test
    fun `undo brings the conversation back to its tab and takes the offer away`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1))
            val viewModel = selecting(1)
            viewModel.onMoveSelected(Category.PROMOTIONAL)
            runCurrent()

            viewModel.onUndoMove()
            runCurrent()

            assertThat(labels.undone).hasSize(1)
            assertThat(viewModel.uiState.value.moved).isNull()
            assertThat(
                viewModel.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(1L)
        }

    @Test
    fun `the offer goes when its window does, and the move stays made`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1))
            val viewModel = selecting(1)
            viewModel.onMoveSelected(Category.PROMOTIONAL)
            runCurrent()

            advanceTimeBy(UNDO_WINDOW_MS + 1)
            runCurrent()

            assertThat(viewModel.uiState.value.moved).isNull()
            assertThat(labels.undone).isEmpty()
            assertThat(viewModel.uiState.value.conversations).isEmpty()
        }

    @Test
    fun `an undo after the window has nothing to take back`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1))
            val viewModel = selecting(1)
            viewModel.onMoveSelected(Category.PROMOTIONAL)
            runCurrent()
            advanceTimeBy(UNDO_WINDOW_MS + 1)
            runCurrent()

            viewModel.onUndoMove()
            runCurrent()

            assertThat(labels.undone).isEmpty()
        }

    @Test
    fun `a second move replaces the offer, and undo takes back only the second`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1))
            val viewModel = selecting(1)
            viewModel.onMoveSelected(Category.PROMOTIONAL)
            runCurrent()
            viewModel.onSelectTab(Category.PROMOTIONAL)
            viewModel.onToggleSelection(1)
            runCurrent()

            viewModel.onMoveSelected(Category.TRANSACTIONAL)
            runCurrent()
            viewModel.onUndoMove()
            runCurrent()

            assertThat(labels.undone.map { it.to }).containsExactly(Category.TRANSACTIONAL)
        }

    @Test
    fun `a second move gets a whole window of its own`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1))
            val viewModel = selecting(1)
            viewModel.onMoveSelected(Category.PROMOTIONAL)
            runCurrent()
            advanceTimeBy(UNDO_WINDOW_MS / 2)
            viewModel.onSelectTab(Category.PROMOTIONAL)
            viewModel.onToggleSelection(1)
            runCurrent()
            viewModel.onMoveSelected(Category.TRANSACTIONAL)
            runCurrent()

            // The first move's window would end here; the second one's has half left.
            advanceTimeBy(UNDO_WINDOW_MS / 2 + 1)
            runCurrent()
            assertThat(viewModel.uiState.value.moved).isNotNull()

            advanceTimeBy(UNDO_WINDOW_MS / 2)
            runCurrent()
            assertThat(viewModel.uiState.value.moved).isNull()
        }

    @Test
    fun `a move that fails with any exception makes no offer and does not crash`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1))
            labels.moveFailure = java.io.IOException("disk I/O error")
            val viewModel = selecting(1)

            viewModel.onMoveSelected(Category.PROMOTIONAL)
            runCurrent()

            assertThat(viewModel.uiState.value.moved).isNull()
        }

    @Test
    fun `a selection of groups cannot be moved, and moving it makes no offer`() =
        runTest {
            messages.conversations.value =
                listOf(
                    conversation(
                        threadId = 1,
                    ).copy(recipientIds = listOf(1L, 2L), addresses = listOf("+919876500000", "+919876500001")),
                )
            val viewModel = selecting(1)
            assertThat(viewModel.uiState.value.canMoveSelection).isFalse()

            viewModel.onMoveSelected(Category.PROMOTIONAL)
            runCurrent()

            assertThat(labels.moves).isEmpty()
            assertThat(viewModel.uiState.value.moved).isNull()
        }

    @Test
    fun `a move that fails makes no offer and does not crash`() =
        runTest {
            messages.conversations.value = listOf(conversation(threadId = 1))
            labels.moveFailure = IllegalStateException("database is locked")
            val viewModel = selecting(1)

            viewModel.onMoveSelected(Category.PROMOTIONAL)
            runCurrent()

            assertThat(viewModel.uiState.value.moved).isNull()
            assertThat(viewModel.uiState.value.isSelecting).isFalse()
        }

    // ---- Deleting, with undo (step 1.6c, TC-DEL-01) ----

    /**
     * The half of the deal that makes undo free: while the offer is up, the
     * provider has not been touched.
     */
    @Test
    fun `a conversation whose delete is pending is hidden and not yet deleted`() =
        runTest {
            messages.conversations.value = listOf(conversation())
            val viewModel = collecting()

            viewModel.deleteRow(THREAD)
            runCurrent()

            assertThat(viewModel.uiState.value.conversations).isEmpty()
            assertThat(viewModel.uiState.value.isDeletePending).isTrue()
            assertThat(messages.deletedThreads).isEmpty()
        }

    @Test
    fun `the delete happens when the undo window runs out`() =
        runTest {
            messages.conversations.value = listOf(conversation())
            val viewModel = collecting()
            viewModel.deleteRow(THREAD)

            // Virtual time, not a real wait: a test that slept would be a
            // ten-second test, and one that slept a little less would be a
            // flaky one.
            advanceTimeBy(UNDO_WINDOW_MS - 1)
            runCurrent()
            assertThat(messages.deletedThreads).isEmpty()

            advanceTimeBy(2)
            runCurrent()
            assertThat(messages.deletedThreads).containsExactly(THREAD)
            // And the offer goes with it, or the user would be looking at an
            // Undo for something that has already happened.
            assertThat(viewModel.uiState.value.isDeletePending).isFalse()
            assertThat(viewModel.uiState.value.conversations).isEmpty()
        }

    @Test
    fun `undo keeps the conversation and never asks the provider`() =
        runTest {
            messages.conversations.value = listOf(conversation())
            val viewModel = collecting()
            viewModel.deleteRow(THREAD)
            runCurrent()

            viewModel.onUndoDelete()
            runCurrent()

            assertThat(
                viewModel.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(THREAD)
            assertThat(viewModel.uiState.value.isDeletePending).isFalse()

            // Past the window, to prove the timer went with the offer rather
            // than firing into a conversation the user chose to keep.
            advanceTimeBy(UNDO_WINDOW_MS * 2)
            runCurrent()
            assertThat(messages.deletedThreads).isEmpty()
        }

    @Test
    fun `a message arriving in the thread cancels the delete`() =
        runTest {
            messages.conversations.value = listOf(conversation())
            val viewModel = collecting()
            viewModel.deleteRow(THREAD)
            runCurrent()
            assertThat(viewModel.uiState.value.conversations).isEmpty()

            messages.conversations.value = listOf(conversation(snippet = "and one more thing", at = SENT + 1))
            // The emission has to *arrive*. `conversations` is a `StateFlow` and
            // the window is a collector of it, so two values set without a yield
            // between them reach it as one -- the trap step 1.6a's
            // `distinctUntilChanged` fell into (docs/07 §3.11).
            runCurrent()

            // A delete that swallowed a message the user has never seen is
            // indistinguishable from losing one (NFR-3), which is the rule
            // archiving gets for the same reason in step 2.5.
            assertThat(
                viewModel.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(THREAD)
            assertThat(viewModel.uiState.value.isDeletePending).isFalse()

            advanceTimeBy(UNDO_WINDOW_MS * 2)
            runCurrent()
            assertThat(messages.deletedThreads).isEmpty()
        }

    @Test
    fun `the inbox changing for some other reason does not cancel the delete`() =
        runTest {
            messages.conversations.value = listOf(conversation(), conversation(threadId = OTHER_THREAD))
            val viewModel = collecting()
            viewModel.deleteRow(THREAD)
            runCurrent()

            // Another thread being read, a status report landing -- and, the
            // case a mutation had to point out, a message arriving in a
            // *different* conversation. The inbox re-emits for every change in
            // the provider, and treating those as arrivals would make a delete
            // depend on whether anything else happened in the ten seconds after
            // it.
            messages.conversations.value =
                listOf(
                    conversation(snippet = "same message, re-read"),
                    conversation(threadId = OTHER_THREAD, snippet = "a message for somebody else", at = SENT + 5_000),
                )
            runCurrent()
            assertThat(viewModel.uiState.value.isDeletePending).isTrue()

            advanceTimeBy(UNDO_WINDOW_MS + 1)
            runCurrent()
            assertThat(messages.deletedThreads).containsExactly(THREAD)
        }

    @Test
    fun `deleting a second conversation commits the first`() =
        runTest {
            messages.conversations.value = listOf(conversation(), conversation(threadId = OTHER_THREAD))
            val viewModel = collecting()
            viewModel.deleteRow(THREAD)
            runCurrent()

            viewModel.deleteRow(OTHER_THREAD)
            runCurrent()

            // The first conversation's offer has just been taken off the screen
            // by the second one. An offer the user can no longer accept has
            // expired, so the delete behind it goes through.
            assertThat(messages.deletedThreads).containsExactly(THREAD)
            assertThat(viewModel.uiState.value.isDeletePending).isTrue()
            // Nothing left to draw: the first conversation has gone for good and
            // the second is hidden behind its own offer.
            assertThat(viewModel.uiState.value.conversations).isEmpty()
        }

    @Test
    fun `undo after a second delete keeps only the second conversation`() =
        runTest {
            messages.conversations.value = listOf(conversation(), conversation(threadId = OTHER_THREAD))
            val viewModel = collecting()
            viewModel.deleteRow(THREAD)
            runCurrent()
            viewModel.deleteRow(OTHER_THREAD)
            runCurrent()

            viewModel.onUndoDelete()
            advanceTimeBy(UNDO_WINDOW_MS * 2)
            runCurrent()

            // Undo undoes the offer that is up, which is the second one. The
            // first is already gone and this is not a second chance at it.
            assertThat(messages.deletedThreads).containsExactly(THREAD)
            assertThat(
                viewModel.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(OTHER_THREAD)
        }

    @Test
    fun `a provider that refuses the delete puts the conversation back`() =
        runTest {
            messages.conversations.value = listOf(conversation())
            messages.deleteFailure = IllegalStateException("provider refused")
            val viewModel = collecting()
            viewModel.deleteRow(THREAD)
            runCurrent()

            advanceTimeBy(UNDO_WINDOW_MS + 1)
            runCurrent()

            // An exception escaping a `viewModelScope` coroutine takes the
            // process down, so the failure is caught. What the user is left
            // with is the conversation, which is the truth: it was not deleted.
            assertThat(viewModel.uiState.value.isDeletePending).isFalse()
            assertThat(
                viewModel.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(THREAD)
        }

    /**
     * A view model with a collector already on its state.
     *
     * `uiState` is `WhileSubscribed`, so with nobody collecting, the provider is
     * never read, the undo window never sees an arrival, and every assertion
     * below would be about an inbox that was never loaded -- the shape of test
     * that passes without reaching the code it is describing (docs/07 §3.11).
     */
    private fun TestScope.collecting(saved: Map<String, Contact> = emptyMap()): InboxViewModel {
        val viewModel = viewModel(saved)
        backgroundScope.launch { viewModel.uiState.collect {} }
        runCurrent()
        return viewModel
    }

    /**
     * A row's own delete, by the only path the screen has since step 1.7d: a
     * long press selects it and the selection bar deletes it. There is no
     * single-thread entry point on the ViewModel any more, so these tests go
     * through the one a user's finger does.
     *
     * The baseline the undo window compares arrivals against is no longer
     * passed in -- [InboxViewModel.onDeleteSelected] reads it off the rows on
     * screen, which is why `collecting()` runs the dispatcher before any of
     * these: with no rows loaded every baseline would be `Long.MAX_VALUE` and
     * nothing could ever be spared.
     */
    private fun InboxViewModel.deleteRow(threadId: Long) {
        onToggleSelection(threadId)
        onDeleteSelected()
    }

    private fun viewModel(saved: Map<String, Contact> = emptyMap()) =
        InboxViewModel(
            observeInbox =
                ObserveInbox(
                    messages,
                    FakeContactRepository(saved),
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

    private fun conversation(
        snippet: String = "snippet",
        threadId: Long = THREAD,
        at: Long = SENT,
        isRead: Boolean = true,
    ) = Conversation(
        threadId = threadId,
        timestamp = at,
        snippet = snippet,
        messageCount = 1,
        isRead = isRead,
        recipientIds = listOf(1L),
        addresses = listOf("+919876500000"),
    )

    private companion object {
        const val THREAD = 7L
        const val OTHER_THREAD = 8L
        const val SENT = 1_700_000_000_000L

        /** `InboxViewModel`'s own window, which is not public to read. */
        const val UNDO_WINDOW_MS = 10_000L
    }
}
