package app.smsorganizer.core.domain

import app.cash.turbine.test
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.testing.CountingDispatcher
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * The lists a screen shows are **built on the dispatcher the use case names**, not on whoever collects them
 * (docs/10 §4, the main-thread rule). A repository does its own `withContext`, but the `combine` that filters and
 * maps every conversation is work of the use case's, and a screen collects on Main: measured at 87 ms for 10,000
 * conversations on a build machine, per emission, and an emission arrives with every message.
 *
 * Each case hands the use case a dispatcher that counts what it is given and asserts that it was used, and the
 * mutant for each is the `flowOn` removed.
 */
class ObserveOffCallerThreadTest {
    private val messages =
        FakeMessageRepository().apply {
            conversations.value =
                listOf(Conversation(7, 1_000L, "snippet", 1, true, listOf(1L), listOf("+919876500000")))
            this.messages.value = emptyList()
        }
    private val blocked = FakeBlockedSenderRepository()
    private val organised = FakeConversationMetaRepository()

    @Test
    fun `the inbox is built on its own dispatcher`() =
        runTest {
            val io = CountingDispatcher()
            val inbox = ObserveInbox(messages, FakeContactRepository(), blocked, FakeLabelRepository(), organised, io)

            inbox().test {
                assertThat(awaitItem()).hasSize(1)
                cancelAndIgnoreRemainingEvents()
            }

            assertThat(io.dispatched).isGreaterThan(0)
        }

    @Test
    fun `the archive is built on its own dispatcher`() =
        runTest {
            val io = CountingDispatcher()
            val archived = ObserveArchived(messages, FakeContactRepository(), blocked, organised, io)

            archived().test {
                assertThat(awaitItem()).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }

            assertThat(io.dispatched).isGreaterThan(0)
        }

    @Test
    fun `the blocked folder is built on its own dispatcher`() =
        runTest {
            val io = CountingDispatcher()
            val folder = ObserveBlocked(messages, FakeContactRepository(), blocked, io)

            folder().test {
                assertThat(awaitItem()).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }

            assertThat(io.dispatched).isGreaterThan(0)
        }

    @Test
    fun `a conversation is built on its own dispatcher`() =
        runTest {
            val io = CountingDispatcher()
            val conversation =
                ObserveConversation(messages, FakeContactRepository(), FakeLabelRepository(), organised, io)

            conversation(threadId = 7).test {
                assertThat(awaitItem().threadId).isEqualTo(7)
                cancelAndIgnoreRemainingEvents()
            }

            assertThat(io.dispatched).isGreaterThan(0)
        }
}
