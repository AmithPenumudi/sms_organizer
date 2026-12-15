package app.smsorganizer.feature.inbox

import app.cash.turbine.test
import app.smsorganizer.core.domain.ArchiveConversation
import app.smsorganizer.core.domain.ObserveArchived
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeMessageRepository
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

/** The Archived folder's ViewModel (step 2.5a): what is in it, and the way back out with an undo. */
@OptIn(ExperimentalCoroutinesApi::class)
class ArchivedViewModelTest {
    private val messages = FakeMessageRepository()
    private val meta = FakeConversationMetaRepository()

    @Before
    fun setMainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetMainDispatcher() = Dispatchers.resetMain()

    private fun viewModel() =
        ArchivedViewModel(
            ObserveArchived(
                messages,
                FakeContactRepository(),
                FakeBlockedSenderRepository(),
                meta,
                UnconfinedTestDispatcher(),
            ),
            ArchiveConversation(meta) { 0L },
        )

    private fun thread(id: Long) = Conversation(id, 100 - id, "hello", 1, true, listOf(id), listOf("+91987650000$id"))

    @Test
    fun `the folder starts out loading`() =
        runTest {
            assertThat(viewModel().uiState.value.isLoading).isTrue()
            assertThat(viewModel().uiState.value.isEmpty).isFalse()
        }

    @Test
    fun `it lists the archived conversations and no others`() =
        runTest {
            messages.conversations.value = listOf(thread(1), thread(2), thread(3))
            meta.setArchived(listOf(2), archived = true, now = 1)

            viewModel().uiState.test {
                val state = expectMostRecentItem()
                assertThat(state.isLoading).isFalse()
                assertThat(state.conversations.map { it.threadId }).containsExactly(2L)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `an empty archive is empty and not loading`() =
        runTest {
            viewModel().uiState.test {
                assertThat(expectMostRecentItem().isEmpty).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `swiping one out brings it back, with an offer to put it back`() =
        runTest {
            messages.conversations.value = listOf(thread(1), thread(2))
            meta.setArchived(listOf(1, 2), archived = true, now = 1)
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()

            model.onUnarchive(1)
            runCurrent()

            val state = model.uiState.value
            assertThat(state.conversations.map { it.threadId }).containsExactly(2L)
            assertThat(state.unarchived).isEqualTo(ArchivedNotice(1))
            assertThat(meta.writes.last()).isEqualTo("unarchive" to listOf(1L))
        }

    @Test
    fun `undo archives it again`() =
        runTest {
            messages.conversations.value = listOf(thread(1))
            meta.setArchived(listOf(1), archived = true, now = 1)
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()
            model.onUnarchive(1)
            runCurrent()

            model.onUndo()
            runCurrent()

            assertThat(
                model.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(1L)
            assertThat(model.uiState.value.unarchived).isNull()
        }

    @Test
    fun `the bar goes after ten seconds and the thread stays in the inbox`() =
        runTest {
            messages.conversations.value = listOf(thread(1))
            meta.setArchived(listOf(1), archived = true, now = 1)
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()
            model.onUnarchive(1)
            runCurrent()

            advanceTimeBy(10_001)
            runCurrent()

            assertThat(model.uiState.value.unarchived).isNull()
            assertThat(model.uiState.value.conversations).isEmpty()
        }

    @Test
    fun `a write that fails offers nothing and leaves the thread in the folder`() =
        runTest {
            messages.conversations.value = listOf(thread(1))
            meta.setArchived(listOf(1), archived = true, now = 1)
            val model = viewModel()
            backgroundScope.launch { model.uiState.collect {} }
            runCurrent()
            meta.writeFailure = IllegalStateException("not opened")

            model.onUnarchive(1)
            runCurrent()

            assertThat(model.uiState.value.unarchived).isNull()
            assertThat(
                model.uiState.value.conversations
                    .map { it.threadId },
            ).containsExactly(1L)
        }
}
