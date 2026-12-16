package app.smsorganizer.core.domain

import app.cash.turbine.test
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.ConversationOrganisation
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * TC-READ-11 (step 2.8h, ADR-0036): **the inbox's first row waits on every one of its five
 * sources.** `ObserveInbox` is a `combine`, which emits nothing until each source has emitted
 * once, so a source that is late holds the whole list back -- and four of the five are Room flows
 * that cannot answer until the encrypted database is open.
 *
 * This pins that property as it is today, one test per source. It does not say the property is
 * *good*; ADR-0036 is about whether it should change. If a later step seeds a source so the
 * inbox can paint early, the matching test here fails on purpose and has to be rewritten with
 * TC-READ-12 (no blocked or archived thread in any emission) beside it.
 *
 * Each test holds ONE source un-emitted and every other source ready, asserts silence, then
 * **releases the held source and asserts the row arrives** -- the positive control. Without it the
 * silence could be a flow that never emits for an unrelated reason.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ObserveInboxFirstPaintGateTest {
    private val messages = FakeMessageRepository().apply { conversations.value = listOf(conversation()) }
    private val blocked = FakeBlockedSenderRepository()
    private val labels = FakeLabelRepository()
    private val organised = FakeConversationMetaRepository()

    @Test
    fun `the inbox shows nothing until the provider has answered`() =
        runTest {
            val gate = MutableSharedFlow<List<Conversation>>(replay = 1)
            val held =
                object : MessageRepository by messages {
                    override fun observeConversations(): Flow<List<Conversation>> = gate
                }

            inbox(held, blocked, labels, organised).assertSilentUntilReleased { gate.tryEmit(listOf(conversation())) }
        }

    @Test
    fun `the inbox shows nothing until the block list has answered`() =
        runTest {
            val gate = MutableSharedFlow<Set<SenderBlockKey>>(replay = 1)
            val held =
                object : BlockedSenderRepository by blocked {
                    override fun observeBlocked(): Flow<Set<SenderBlockKey>> = gate
                }

            inbox(messages, held, labels, organised).assertSilentUntilReleased { gate.tryEmit(emptySet()) }
        }

    @Test
    fun `the inbox shows nothing until the cached categories have answered`() =
        runTest {
            val gate = MutableSharedFlow<Map<Long, Category>>(replay = 1)
            val held =
                object : LabelRepository by labels {
                    override fun observeConversationCategories(): Flow<Map<Long, Category>> = gate
                }

            inbox(messages, blocked, held, organised).assertSilentUntilReleased { gate.tryEmit(emptyMap()) }
        }

    @Test
    fun `the inbox shows nothing until the sender overrides have answered`() =
        runTest {
            val gate = MutableSharedFlow<Map<SenderBlockKey, Category>>(replay = 1)
            val held =
                object : LabelRepository by labels {
                    override fun observeSenderOverrides(): Flow<Map<SenderBlockKey, Category>> = gate
                }

            inbox(messages, blocked, held, organised).assertSilentUntilReleased { gate.tryEmit(emptyMap()) }
        }

    @Test
    fun `the inbox shows nothing until the organised flags have answered`() =
        runTest {
            val gate = MutableSharedFlow<Map<Long, ConversationOrganisation>>(replay = 1)
            val held =
                object : ConversationMetaRepository by organised {
                    override fun observeOrganised(): Flow<Map<Long, ConversationOrganisation>> = gate
                }

            inbox(messages, blocked, labels, held).assertSilentUntilReleased { gate.tryEmit(emptyMap()) }
        }

    private fun TestScope.inbox(
        messages: MessageRepository,
        blocked: BlockedSenderRepository,
        labels: LabelRepository,
        meta: ConversationMetaRepository,
    ) = ObserveInbox(
        messages = messages,
        contacts = FakeContactRepository(emptyMap<String, Contact>()),
        blockedSenders = blocked,
        labels = labels,
        meta = meta,
        dispatcher = UnconfinedTestDispatcher(testScheduler),
    )

    private suspend fun ObserveInbox.assertSilentUntilReleased(release: () -> Unit) {
        this().test {
            expectNoEvents()
            release()
            val row = awaitItem().single()
            assertThat(row.threadId).isEqualTo(7L)
            assertThat(row.displayName).isEqualTo("+919876500000")
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun conversation() =
        Conversation(
            threadId = 7,
            timestamp = 1_000L,
            snippet = "snippet",
            messageCount = 1,
            isRead = true,
            recipientIds = listOf(0L),
            addresses = listOf("+919876500000"),
        )
}
