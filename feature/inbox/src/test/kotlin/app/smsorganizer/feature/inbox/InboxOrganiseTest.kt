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
import app.smsorganizer.core.model.Category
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

/**
 * Pin and archive in the inbox (step 2.5a): **TC-ARCH-01, TC-ARCH-03, TC-PIN-01**.
 *
 * Every snippet is synthetic (CLAUDE.md).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class InboxOrganiseTest {
    private val messages = FakeMessageRepository()
    private val labels = FakeLabelRepository()
    private val meta = FakeConversationMetaRepository()
    private val notifier = FakeNotifier()

    @Before
    fun setMainDispatcher() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun resetMainDispatcher() {
        Dispatchers.resetMain()
    }

    private fun TestScope.opened(vararg threads: Long): InboxViewModel {
        messages.conversations.value = threads.map { conversation(it) }
        val model = viewModel()
        backgroundScope.launch { model.uiState.collect {} }
        runCurrent()
        return model
    }

    // ---- archive: selection ----

    @Test
    fun `archiving the selection moves it to the Archived folder and offers an undo`() =
        runTest {
            val model = opened(1, 2, 3)
            model.onToggleSelection(1)
            model.onToggleSelection(3)

            model.onArchiveSelected()
            runCurrent()

            val state = model.uiState.value
            assertThat(state.conversations.map { it.threadId }).containsExactly(2L)
            assertThat(state.archived).isEqualTo(ArchivedNotice(2))
            assertThat(state.selected).isEmpty()
            assertThat(meta.writes).containsExactly("archive" to listOf(1L, 3L))
        }

    @Test
    fun `undo puts the archived conversations back and takes the bar down`() =
        runTest {
            val model = opened(1, 2)
            model.onToggleSelection(1)
            model.onArchiveSelected()
            runCurrent()

            model.onUndoArchive()
            runCurrent()

            val state = model.uiState.value
            assertThat(state.conversations.map { it.threadId }).containsExactly(1L, 2L)
            assertThat(state.archived).isNull()
            assertThat(meta.writes.last()).isEqualTo("unarchive" to listOf(1L))
        }

    @Test
    fun `undo puts a pinned conversation back pinned`() =
        runTest {
            val model = opened(1, 2)
            meta.setPinned(listOf(1), pinned = true, now = 5)
            runCurrent()
            model.onToggleSelection(1)
            model.onArchiveSelected()
            runCurrent()

            model.onUndoArchive()
            runCurrent()

            assertThat(
                model.uiState.value.conversations
                    .first()
                    .isPinned,
            ).isTrue()
        }

    @Test
    fun `the bar goes by itself after ten seconds, and the archive stands`() =
        runTest {
            val model = opened(1, 2)
            model.onArchiveRow(1)
            runCurrent()
            assertThat(model.uiState.value.archived).isNotNull()

            advanceTimeBy(OFFER_MS + 1)
            runCurrent()

            assertThat(model.uiState.value.archived).isNull()
            assertThat(
                model.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(2L)
            // Nothing was waiting on the ten seconds: no further write came.
            assertThat(meta.writes).containsExactly("archive" to listOf(1L))
        }

    @Test
    fun `an undo after the bar has gone does nothing`() =
        runTest {
            val model = opened(1, 2)
            model.onArchiveRow(1)
            runCurrent()
            advanceTimeBy(OFFER_MS + 1)
            runCurrent()

            model.onUndoArchive()
            runCurrent()

            assertThat(
                model.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(2L)
        }

    @Test
    fun `a second archive replaces the offer, and the first stays archived`() =
        runTest {
            val model = opened(1, 2, 3)
            model.onArchiveRow(1)
            runCurrent()
            model.onArchiveRow(2)
            runCurrent()

            assertThat(model.uiState.value.archived).isEqualTo(ArchivedNotice(1))
            model.onUndoArchive()
            runCurrent()

            assertThat(
                model.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(2L, 3L)
        }

    @Test
    fun `an archive that fails offers no undo and leaves the row where it was`() =
        runTest {
            val model = opened(1, 2)
            meta.writeFailure = IllegalStateException("not opened")

            model.onArchiveRow(1)
            runCurrent()

            assertThat(model.uiState.value.archived).isNull()
            assertThat(
                model.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(1L, 2L)
        }

    // ---- archive: swipe ----

    @Test
    fun `a swipe archives that one row`() =
        runTest {
            val model = opened(1, 2)

            model.onArchiveRow(2)
            runCurrent()

            assertThat(
                model.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(1L)
            assertThat(meta.writes).containsExactly("archive" to listOf(2L))
        }

    @Test
    fun `an archived conversation is not counted in a tab's unread`() =
        runTest {
            val model = opened(1, 2)
            assertThat(model.uiState.value.unread(Category.PERSONAL)).isEqualTo(2)

            model.onArchiveRow(1)
            runCurrent()

            assertThat(model.uiState.value.unread(Category.PERSONAL)).isEqualTo(1)
        }

    // ---- pin ----

    @Test
    fun `pinning the selection puts it first and clears the selection`() =
        runTest {
            val model = opened(1, 2, 3)
            model.onToggleSelection(3)

            model.onPinSelected()
            runCurrent()

            val state = model.uiState.value
            assertThat(state.conversations.map { it.threadId }).containsExactly(3L, 1L, 2L).inOrder()
            assertThat(state.conversations.first().isPinned).isTrue()
            assertThat(state.selected).isEmpty()
            assertThat(meta.writes).containsExactly("pin" to listOf(3L))
        }

    @Test
    fun `when every selected conversation is pinned the action is unpin`() =
        runTest {
            val model = opened(1, 2)
            meta.setPinned(listOf(1, 2), pinned = true, now = 1)
            runCurrent()
            model.onToggleSelection(1)
            model.onToggleSelection(2)
            assertThat(model.uiState.value.selectionPinned).isTrue()

            model.onPinSelected()
            runCurrent()

            assertThat(
                model.uiState.value.conversations
                    .none { it.isPinned },
            ).isTrue()
            assertThat(meta.writes.last()).isEqualTo("unpin" to listOf(1L, 2L))
        }

    @Test
    fun `a mixed selection pins, and says Pin`() =
        runTest {
            val model = opened(1, 2)
            meta.setPinned(listOf(1), pinned = true, now = 1)
            runCurrent()
            model.onToggleSelection(1)
            model.onToggleSelection(2)

            assertThat(model.uiState.value.selectionPinned).isFalse()
            model.onPinSelected()
            runCurrent()

            assertThat(
                model.uiState.value.conversations
                    .all { it.isPinned },
            ).isTrue()
        }

    @Test
    fun `no selection is not a pinned selection`() =
        runTest {
            val model = opened(1)
            meta.setPinned(listOf(1), pinned = true, now = 1)
            runCurrent()

            assertThat(model.uiState.value.selectionPinned).isFalse()
        }

    @Test
    fun `a pin that fails changes nothing and does not crash`() =
        runTest {
            val model = opened(1, 2)
            meta.writeFailure = IllegalStateException("not opened")
            model.onToggleSelection(2)

            model.onPinSelected()
            runCurrent()

            assertThat(
                model.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(1L, 2L).inOrder()
            assertThat(
                model.uiState.value.conversations
                    .none { it.isPinned },
            ).isTrue()
        }

    @Test
    fun `pinned conversations come first in every tab`() =
        runTest {
            messages.conversations.value = (1L..6L).map { conversation(it, at = SENT - it) }
            labels.conversationCategories.value =
                mapOf(1L to Category.PROMOTIONAL, 2L to Category.PROMOTIONAL, 3L to Category.PROMOTIONAL)
            meta.setPinned(listOf(3, 6), pinned = true, now = 1)
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()

            assertThat(
                model.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(6L, 4L, 5L).inOrder()
            model.onSelectTab(Category.PROMOTIONAL)
            runCurrent()
            assertThat(
                model.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(3L, 1L, 2L).inOrder()
        }

    @Test
    fun `a pinned conversation stays above newer ones as they arrive`() =
        runTest {
            val model = opened(1, 2)
            meta.setPinned(listOf(1), pinned = true, now = 1)
            runCurrent()

            messages.conversations.value = listOf(conversation(2, at = SENT + 1_000), conversation(1, at = SENT))
            runCurrent()

            assertThat(
                model.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(1L, 2L).inOrder()
        }

    // ---- mute (step 2.5b) ----

    @Test
    fun `muting the selection mutes it, and the row stays where it is`() =
        runTest {
            val model = opened(1, 2, 3)
            model.onToggleSelection(2)

            model.onMuteSelected()
            runCurrent()

            val state = model.uiState.value
            assertThat(state.conversations.map { it.threadId }).containsExactly(1L, 2L, 3L).inOrder()
            assertThat(state.conversations.map { it.isMuted }).containsExactly(false, true, false).inOrder()
            assertThat(state.selected).isEmpty()
            assertThat(meta.writes).containsExactly("mute" to listOf(2L))
        }

    @Test
    fun `when every selected conversation is muted the action is unmute`() =
        runTest {
            val model = opened(1, 2)
            meta.setMuted(listOf(1, 2), muted = true)
            runCurrent()
            model.onToggleSelection(1)
            model.onToggleSelection(2)
            assertThat(model.uiState.value.selectionMuted).isTrue()

            model.onMuteSelected()
            runCurrent()

            assertThat(
                model.uiState.value.conversations
                    .none { it.isMuted },
            ).isTrue()
            assertThat(meta.writes.last()).isEqualTo("unmute" to listOf(1L, 2L))
        }

    @Test
    fun `a mixed selection mutes, and says Mute`() =
        runTest {
            val model = opened(1, 2)
            meta.setMuted(listOf(1), muted = true)
            runCurrent()
            model.onToggleSelection(1)
            model.onToggleSelection(2)

            assertThat(model.uiState.value.selectionMuted).isFalse()
            model.onMuteSelected()
            runCurrent()

            assertThat(
                model.uiState.value.conversations
                    .all { it.isMuted },
            ).isTrue()
        }

    @Test
    fun `no selection is not a muted selection`() =
        runTest {
            val model = opened(1)
            meta.setMuted(listOf(1), muted = true)
            runCurrent()

            assertThat(model.uiState.value.selectionMuted).isFalse()
        }

    @Test
    fun `a mute that fails changes nothing and does not crash`() =
        runTest {
            val model = opened(1)
            meta.writeFailure = IllegalStateException("not opened")
            model.onToggleSelection(1)

            model.onMuteSelected()
            runCurrent()

            assertThat(
                model.uiState.value.conversations
                    .single()
                    .isMuted,
            ).isFalse()
        }

    @Test
    fun `a muted conversation keeps its unread count and still counts in its tab's badge`() =
        runTest {
            messages.conversations.value = listOf(conversation(1).copy(unreadCount = 4), conversation(2))
            meta.setMuted(listOf(1), muted = true)
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()

            val muted =
                model.uiState.value.conversations
                    .single { it.threadId == 1L }
            assertThat(muted.unreadCount).isEqualTo(4)
            // The badge counts unread CONVERSATIONS (FR-S2), muted or not.
            assertThat(model.uiState.value.unread(Category.PERSONAL)).isEqualTo(2)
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
            scanProgress = FakeScanProgressSource(),
        )

    private fun conversation(
        threadId: Long,
        at: Long = SENT - threadId,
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

        /** `ArchiveOffer.OFFER_MS`, which is private to it. */
        const val OFFER_MS = 10_000L
    }
}
