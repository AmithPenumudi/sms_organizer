package app.smsorganizer.feature.inbox

import app.cash.turbine.test
import app.smsorganizer.core.domain.ObserveInbox
import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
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
class InboxViewModelTest {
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

    private fun viewModel(saved: Map<String, Contact> = emptyMap()) =
        InboxViewModel(ObserveInbox(messages, FakeContactRepository(saved), FakeBlockedSenderRepository()))

    private fun conversation(snippet: String = "snippet") =
        Conversation(
            threadId = 7,
            timestamp = 1_700_000_000_000L,
            snippet = snippet,
            messageCount = 1,
            isRead = true,
            recipientIds = listOf(1L),
            addresses = listOf("+919876500000"),
        )
}
