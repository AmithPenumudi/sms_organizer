package app.smsorganizer.core.domain

import app.cash.turbine.test
import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.SenderBlockKind
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * TC-BLK-01's second half (docs/07 §3.11): the Blocked folder, and that it is
 * the inbox's complement rather than a second list that happens to agree with
 * it.
 *
 * Every test here has a twin in `ObserveInboxTest`, which is the point: one
 * predicate decides both folders (`ConversationFolders`), so a conversation
 * this one shows is a conversation that one does not.
 */
class ObserveBlockedTest {
    private val messages = FakeMessageRepository()
    private val blocked = FakeBlockedSenderRepository()

    @Test
    fun `a blocked sender's conversation is in the folder, named`() =
        runTest {
            messages.conversations.value = listOf(conversation(addresses = listOf("AX-HDFCBK-T")))
            blocked.blockAddress("AX-HDFCBK-T")

            observeBlocked().invoke().test {
                val row = awaitItem().single()

                assertThat(row.conversation.threadId).isEqualTo(7)
                assertThat(row.conversation.displayName).isEqualTo("AX-HDFCBK-T")
                assertThat(row.conversation.snippet).isEqualTo("snippet")
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** The row carries what `UnblockSenders` needs, since nothing else here does. */
    @Test
    fun `a row carries the keys that put it in the folder`() =
        runTest {
            messages.conversations.value = listOf(conversation(addresses = listOf("VM-HDFCBK-T")))
            blocked.blockAddress("AX-HDFCBK-T")

            observeBlocked().invoke().test {
                val row = awaitItem().single()

                assertThat(row.senders).containsExactly(SenderParser.blockKey("VM-HDFCBK-T"))
                assertThat(row.senders.single().kind).isEqualTo(SenderBlockKind.BRAND)
                assertThat(row.senders.single().value).isEqualTo("HDFCBK")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a conversation nobody blocked is not in the folder`() =
        runTest {
            messages.conversations.value = listOf(conversation(addresses = listOf("+919876500000")))

            observeBlocked().invoke().test {
                assertThat(awaitItem()).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * The whole requirement in one assertion: the folder holds exactly what the
     * inbox drops. If either side gained a rule of its own, a conversation would
     * be in both lists or in neither.
     */
    @Test
    fun `the folder and the inbox between them hold every conversation, once`() =
        runTest {
            messages.conversations.value =
                listOf(
                    conversation(threadId = 1, addresses = listOf("AX-HDFCBK-T")),
                    conversation(threadId = 2, addresses = listOf("+919876500000")),
                    conversation(threadId = 3, addresses = emptyList()),
                    conversation(threadId = 4, addresses = listOf("+919876500000", "JD-SWIGGY-P")),
                )
            blocked.blockAddress("VM-HDFCBK-T")

            observeBlocked().invoke().test {
                assertThat(awaitItem().map { it.conversation.threadId }).containsExactly(1L)
                cancelAndIgnoreRemainingEvents()
            }
            observeInbox().invoke().test {
                assertThat(awaitItem().map { it.threadId }).containsExactly(2L, 3L, 4L).inOrder()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * A thread is in this folder only when there is nobody left in it the user
     * has not blocked; one blocked member of a group would otherwise hide the
     * other members' messages too.
     */
    @Test
    fun `a group thread arrives only once every one of its senders is blocked`() =
        runTest {
            messages.conversations.value =
                listOf(conversation(addresses = listOf("+919876500000", "+919876500001")))
            blocked.blockAddress("+919876500000")
            val folder = observeBlocked()

            folder().test {
                assertThat(awaitItem()).isEmpty()

                blocked.blockAddress("+919876500001")

                assertThat(awaitItem().single().senders).hasSize(2)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `unblocking takes the conversation back out of the folder`() =
        runTest {
            messages.conversations.value = listOf(conversation(addresses = listOf("AX-HDFCBK-T")))
            blocked.blockAddress("AX-HDFCBK-T")
            val folder = observeBlocked()

            folder().test {
                assertThat(awaitItem()).hasSize(1)

                blocked.blocked.value = emptySet()

                assertThat(awaitItem()).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a blocked contact is still shown by name`() =
        runTest {
            messages.conversations.value = listOf(conversation(addresses = listOf("+919876500000")))
            blocked.blockAddress("+919876500000")

            observeBlocked(saved = mapOf("+919876500000" to Contact("Sakura"))).invoke().test {
                assertThat(awaitItem().single().conversation.displayName).isEqualTo("Sakura")
                cancelAndIgnoreRemainingEvents()
            }
        }

    private fun observeBlocked(saved: Map<String, Contact> = emptyMap()) =
        ObserveBlocked(messages, FakeContactRepository(saved), blocked)

    private fun observeInbox(saved: Map<String, Contact> = emptyMap()) =
        ObserveInbox(
            messages,
            FakeContactRepository(saved),
            blocked,
            FakeLabelRepository(),
            FakeConversationMetaRepository(),
        )

    private fun conversation(
        threadId: Long = 7,
        addresses: List<String> = listOf("+919876500000"),
    ) = Conversation(
        threadId = threadId,
        timestamp = 1_000L,
        snippet = "snippet",
        messageCount = 1,
        isRead = true,
        recipientIds = addresses.indices.map { it.toLong() },
        addresses = addresses,
    )
}
