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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test

/**
 * The lists a screen shows are **built on the dispatcher the use case names**, not on whoever collects them
 * (docs/10 §6 rule 6). A repository does its own `withContext`, but the `combine` that filters and maps every
 * conversation is work of the use case's, and a screen collects on Main. The JVM figure is in docs/10; the phone's is
 * not measured.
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

    /**
     * Moving the work to another dispatcher must not change **how long the provider query lives** (the
     * `ContentObserver` behind `observeConversations`): subscribed while someone collects, released when they stop.
     * Run on the real default dispatcher, where a hop could leak a subscription. The screen-level rule
     * (`WhileSubscribed`, the rotation grace) is `InboxUpstreamLifetimeTest`'s and is unchanged.
     */
    @Test
    fun `the provider query is held while the list is collected and released when it is not`() =
        runBlocking {
            val inbox = ObserveInbox(messages, FakeContactRepository(), blocked, FakeLabelRepository(), organised)
            val upstream = messages.conversations
            assertThat(upstream.subscriptionCount.value).isEqualTo(0)

            val collecting = launch(Dispatchers.Default) { inbox().collect { } }
            withTimeout(WAIT_MS) { upstream.subscriptionCount.first { it == 1 } }
            collecting.cancelAndJoin()

            withTimeout(WAIT_MS) { upstream.subscriptionCount.first { it == 0 } }
        }

    private companion object {
        const val WAIT_MS = 5_000L
    }
}
