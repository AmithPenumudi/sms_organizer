package app.smsorganizer.feature.conversation

import app.cash.turbine.test
import app.smsorganizer.core.domain.ObserveConversation
import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeMessageRepository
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

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationViewModelTest {
    private val messages = FakeMessageRepository()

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
     * An open thread that has not been read yet is not an empty thread, and the
     * screen shows different things for the two. A first frame claiming "no
     * messages" that then filled in would be a bug the user sees.
     */
    @Test
    fun `a conversation starts out loading, not empty`() =
        runTest {
            val state = viewModel().uiState.value

            assertThat(state.isLoading).isTrue()
            assertThat(state.isEmpty).isFalse()
        }

    @Test
    fun `the messages and the contact's name reach the state`() =
        runTest {
            messages.messages.value = listOf(message())

            viewModel(saved = mapOf("+919876500000" to Contact("Sakura"))).uiState.test {
                val loaded = awaitItem()

                assertThat(loaded.isLoading).isFalse()
                assertThat(loaded.title).isEqualTo("Sakura")
                assertThat(loaded.messages.single().body).isEqualTo("See you at 7")
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** An unsaved sender is named by the address the messages came from. */
    @Test
    fun `an unsaved sender is titled with their address`() =
        runTest {
            messages.messages.value = listOf(message())

            viewModel().uiState.test {
                assertThat(awaitItem().title).isEqualTo("+919876500000")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `the thread asked for is the thread opened`() =
        runTest {
            viewModel(threadId = 42).uiState.test {
                awaitItem()
                assertThat(messages.requestedThreadIds).containsExactly(42L)
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** A thread the user emptied is empty, not stuck loading. */
    @Test
    fun `a thread with no messages settles as empty`() =
        runTest {
            messages.messages.value = emptyList()

            viewModel().uiState.test {
                val loaded = awaitItem()

                assertThat(loaded.isLoading).isFalse()
                assertThat(loaded.isEmpty).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a new message arriving reaches the open conversation`() =
        runTest {
            messages.messages.value = listOf(message())

            viewModel().uiState.test {
                assertThat(awaitItem().messages).hasSize(1)

                messages.messages.value = listOf(message(), message(id = 2, body = "On my way"))

                assertThat(awaitItem().messages.map { it.body })
                    .containsExactly("See you at 7", "On my way")
                    .inOrder()
                cancelAndIgnoreRemainingEvents()
            }
        }

    private fun viewModel(
        threadId: Long = 7,
        saved: Map<String, Contact> = emptyMap(),
    ) = ConversationViewModel(
        observeConversation = ObserveConversation(messages, FakeContactRepository(saved)),
        threadId = threadId,
    )

    private fun message(
        id: Long = 1,
        body: String = "See you at 7",
    ) = Message(
        id = id,
        threadId = 7,
        address = "+919876500000",
        body = body,
        timestamp = SENT,
        box = MessageBox.INBOX,
        isRead = true,
    )

    private companion object {
        /** 5 December 2026, 09:41 UTC. */
        const val SENT = 1_796_463_660_000L
    }
}
