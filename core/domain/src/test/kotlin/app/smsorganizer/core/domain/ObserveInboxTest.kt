package app.smsorganizer.core.domain

import app.cash.turbine.test
import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * TC-READ-03 at use-case level, and the naming rules that go with it.
 *
 * `ObserveInbox` is the only place that decides what a row is called, so every
 * case the inbox can actually show -- a saved contact, an unsaved number, a DLT
 * sender, a group, a thread whose recipients have gone -- is pinned here rather
 * than in a screenshot.
 */
class ObserveInboxTest {
    @Test
    fun `a saved contact's name replaces the number`() =
        runTest {
            val inbox =
                observeInbox(
                    conversations = listOf(conversation(addresses = listOf("+919876500000"))),
                    saved = mapOf("+919876500000" to Contact("Sakura")),
                )

            inbox().test {
                assertThat(awaitItem().single().displayName).isEqualTo("Sakura")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `an unsaved sender is shown as the address it arrived from`() =
        runTest {
            val inbox = observeInbox(conversations = listOf(conversation(addresses = listOf("AX-HDFCBK-T"))))

            inbox().test {
                assertThat(awaitItem().single().displayName).isEqualTo("AX-HDFCBK-T")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a group thread lists every recipient, named where it can`() =
        runTest {
            val inbox =
                observeInbox(
                    conversations = listOf(conversation(addresses = listOf("+919876500000", "+919876500001"))),
                    saved = mapOf("+919876500000" to Contact("Sakura")),
                )

            inbox().test {
                assertThat(awaitItem().single().displayName).isEqualTo("Sakura, +919876500001")
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** The thread exists and has a snippet; only its recipient row has gone. */
    @Test
    fun `a thread with no recipient left has no name to show`() =
        runTest {
            val inbox = observeInbox(conversations = listOf(conversation(addresses = emptyList())))

            inbox().test {
                assertThat(awaitItem().single().displayName).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a one-to-one contact's photo is carried`() =
        runTest {
            val inbox =
                observeInbox(
                    conversations = listOf(conversation(addresses = listOf("+919876500000"))),
                    saved = mapOf("+919876500000" to Contact("Sakura", photoUri = "content://photo/7")),
                )

            inbox().test {
                assertThat(awaitItem().single().photoUri).isEqualTo("content://photo/7")
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** Whose photo would it be? A group row gets initials, not one member's face. */
    @Test
    fun `a group thread carries no photo`() =
        runTest {
            val inbox =
                observeInbox(
                    conversations = listOf(conversation(addresses = listOf("+919876500000", "+919876500001"))),
                    saved = mapOf("+919876500000" to Contact("Sakura", photoUri = "content://photo/7")),
                )

            inbox().test {
                assertThat(awaitItem().single().photoUri).isNull()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `the snippet, time and unread flag come straight from the conversation`() =
        runTest {
            val inbox =
                observeInbox(
                    conversations =
                        listOf(
                            conversation(
                                threadId = 7,
                                timestamp = 1_700_000_000_000L,
                                snippet = "Your OTP is 123456",
                                isRead = false,
                            ),
                        ),
                )

            inbox().test {
                val row = awaitItem().single()

                assertThat(row.threadId).isEqualTo(7)
                assertThat(row.timestamp).isEqualTo(1_700_000_000_000L)
                assertThat(row.snippet).isEqualTo("Your OTP is 123456")
                assertThat(row.isRead).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** The provider sorts newest first; re-sorting here would fight it. */
    @Test
    fun `the repository's order is kept`() =
        runTest {
            val inbox =
                observeInbox(
                    conversations =
                        listOf(
                            conversation(threadId = 8, timestamp = 5_000L),
                            conversation(threadId = 7, timestamp = 1_000L),
                        ),
                )

            inbox().test {
                assertThat(awaitItem().map { it.threadId }).containsExactly(8L, 7L).inOrder()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a changed conversation list is re-emitted`() =
        runTest {
            val messages = FakeMessageRepository()
            val inbox = ObserveInbox(messages, FakeContactRepository())

            inbox().test {
                assertThat(awaitItem()).isEmpty()

                messages.conversations.value = listOf(conversation(snippet = "new"))

                assertThat(awaitItem().single().snippet).isEqualTo("new")
                cancelAndIgnoreRemainingEvents()
            }
        }

    private fun observeInbox(
        conversations: List<Conversation>,
        saved: Map<String, Contact> = emptyMap(),
    ) = ObserveInbox(
        messages = FakeMessageRepository().apply { this.conversations.value = conversations },
        contacts = FakeContactRepository(saved),
    )

    private fun conversation(
        threadId: Long = 7,
        timestamp: Long = 1_000L,
        snippet: String = "snippet",
        isRead: Boolean = true,
        addresses: List<String> = listOf("+919876500000"),
    ) = Conversation(
        threadId = threadId,
        timestamp = timestamp,
        snippet = snippet,
        messageCount = 1,
        isRead = isRead,
        recipientIds = addresses.indices.map { it.toLong() },
        addresses = addresses,
    )
}
