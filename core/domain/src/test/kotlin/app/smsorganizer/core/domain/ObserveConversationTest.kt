package app.smsorganizer.core.domain

import app.cash.turbine.test
import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * Opening one thread: its messages, and what it is called.
 *
 * The naming cases are here as well as in `ObserveInboxTest` on purpose. A
 * thread called "Sakura" in the list and "+919876500000" when opened is the
 * kind of thing only a test across both notices.
 */
class ObserveConversationTest {
    @Test
    fun `the thread's messages come through oldest first, as the repository ordered them`() =
        runTest {
            val conversation =
                observeConversation(
                    messages = listOf(message(id = 1, body = "first"), message(id = 2, body = "second")),
                )

            conversation(threadId = 7).test {
                assertThat(awaitItem().messages.map { it.body }).containsExactly("first", "second").inOrder()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a saved contact names the conversation`() =
        runTest {
            val conversation =
                observeConversation(
                    messages = listOf(message()),
                    saved = mapOf("+919876500000" to Contact("Sakura")),
                )

            conversation(threadId = 7).test {
                assertThat(awaitItem().displayName).isEqualTo("Sakura")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `an unsaved sender names the conversation by its address`() =
        runTest {
            val conversation = observeConversation(messages = listOf(message(address = "AX-HDFCBK-T")))

            conversation(threadId = 7).test {
                assertThat(awaitItem().displayName).isEqualTo("AX-HDFCBK-T")
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** Every message in a thread repeats the address; the title must not. */
    @Test
    fun `a thread names each person once, however many messages they sent`() =
        runTest {
            val conversation =
                observeConversation(
                    messages =
                        listOf(
                            message(id = 1, address = "+919876500000"),
                            message(id = 2, address = "+919876500000"),
                            message(id = 3, address = "+919876500001"),
                        ),
                    saved = mapOf("+919876500000" to Contact("Sakura")),
                )

            conversation(threadId = 7).test {
                assertThat(awaitItem().displayName).isEqualTo("Sakura, +919876500001")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `an empty thread has no messages and nothing to name`() =
        runTest {
            val conversation = observeConversation(messages = emptyList())

            conversation(threadId = 7).test {
                val detail = awaitItem()

                assertThat(detail.threadId).isEqualTo(7)
                assertThat(detail.messages).isEmpty()
                assertThat(detail.displayName).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a message arriving while the thread is open re-emits it`() =
        runTest {
            val repository = FakeMessageRepository()
            val conversation = ObserveConversation(repository, FakeContactRepository())

            conversation(threadId = 7).test {
                assertThat(awaitItem().messages).isEmpty()

                repository.messages.value = listOf(message(body = "just arrived"))

                assertThat(awaitItem().messages.single().body).isEqualTo("just arrived")
                cancelAndIgnoreRemainingEvents()
            }
        }

    private fun observeConversation(
        messages: List<Message>,
        saved: Map<String, Contact> = emptyMap(),
    ) = ObserveConversation(
        messages = FakeMessageRepository().apply { this.messages.value = messages },
        contacts = FakeContactRepository(saved),
    )

    private fun message(
        id: Long = 1,
        address: String = "+919876500000",
        body: String = "hi",
        box: MessageBox = MessageBox.INBOX,
    ) = Message(
        id = id,
        threadId = 7,
        address = address,
        body = body,
        timestamp = 1_000L * id,
        box = box,
        isRead = true,
    )
}
