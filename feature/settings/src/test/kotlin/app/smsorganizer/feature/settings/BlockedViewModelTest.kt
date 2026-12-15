package app.smsorganizer.feature.settings

import app.cash.turbine.test
import app.smsorganizer.core.domain.ObserveBlocked
import app.smsorganizer.core.domain.UnblockSenders
import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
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

/**
 * TC-BLK-01's folder, above the use case (docs/07 §3.11): what the screen is
 * told, and what a tap on Unblock reaches.
 *
 * The real [ObserveBlocked] and [UnblockSenders] over fakes, not a fake use
 * case: whether a row leaves this list when its sender is unblocked is the
 * behaviour worth asserting, and a fake use case would answer whatever it was
 * handed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BlockedViewModelTest {
    private val messages = FakeMessageRepository()
    private val blocked = FakeBlockedSenderRepository()

    @Before
    fun setMainDispatcher() {
        // viewModelScope is hard-wired to Dispatchers.Main.
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun releaseMainDispatcher() {
        Dispatchers.resetMain()
    }

    /** Loading is not the same as nothing being blocked, and the screen says different things. */
    @Test
    fun `the folder starts out loading rather than empty`() =
        runTest {
            val model = viewModel()

            assertThat(model.uiState.value.isLoading).isTrue()
            assertThat(model.uiState.value.isEmpty).isFalse()
        }

    @Test
    fun `a blocked conversation arrives named, with the keys that blocked it`() =
        runTest {
            messages.conversations.value = listOf(conversation(addresses = listOf("+919876500000")))
            blocked.blockAddress("+919876500000")

            viewModel(saved = mapOf("+919876500000" to Contact("Sakura"))).uiState.test {
                val row = awaitItem().conversations.single()

                assertThat(row.conversation.displayName).isEqualTo("Sakura")
                assertThat(row.senders)
                    .containsExactly(SenderBlockKey(SenderBlockKind.NUMBER, "9876500000"))
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a folder with nothing in it is empty rather than loading`() =
        runTest {
            viewModel().uiState.test {
                val state = awaitItem()

                assertThat(state.isLoading).isFalse()
                assertThat(state.isEmpty).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `unblocking a row lets the sender back in and empties the row out of the folder`() =
        runTest {
            messages.conversations.value = listOf(conversation(addresses = listOf("AX-HDFCBK-T")))
            blocked.blockAddress("AX-HDFCBK-T")
            val model = viewModel()

            model.uiState.test {
                val row = awaitItem().conversations.single()

                model.onUnblock(row.senders)

                assertThat(awaitItem().conversations).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(blocked.blocked.value).isEmpty()
        }

    /** A group row rests on every one of its senders, so Unblock has to undo all of them. */
    @Test
    fun `unblocking a group row unblocks every sender in it`() =
        runTest {
            messages.conversations.value =
                listOf(conversation(addresses = listOf("+919876500000", "+919876500001")))
            blocked.blockAddress("+919876500000")
            blocked.blockAddress("+919876500001")
            val model = viewModel()

            model.uiState.test {
                model.onUnblock(awaitItem().conversations.single().senders)
                cancelAndIgnoreRemainingEvents()
            }

            assertThat(blocked.blocked.value).isEmpty()
        }

    private fun viewModel(saved: Map<String, Contact> = emptyMap()) =
        BlockedViewModel(
            observeBlocked =
                ObserveBlocked(
                    messages,
                    FakeContactRepository(saved),
                    blocked,
                    UnconfinedTestDispatcher(),
                ),
            unblockSenders = UnblockSenders(blocked),
        )

    private fun conversation(addresses: List<String>) =
        Conversation(
            threadId = 7,
            timestamp = 1_796_490_000_000L,
            snippet = "Pre-approved loan offer",
            messageCount = 1,
            isRead = true,
            recipientIds = addresses.indices.map { it.toLong() },
            addresses = addresses,
        )
}
