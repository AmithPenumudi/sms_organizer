package app.smsorganizer.core.domain

import app.cash.turbine.test
import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.ContactTarget
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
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
 *
 * Since step 1.6d it is also where a blocked sender leaves the inbox (FR-M12,
 * TC-BLK-01). The folder those conversations arrive in is `ObserveBlockedTest`.
 */
class ObserveInboxTest {
    private val blocked = FakeBlockedSenderRepository()
    private val organised = FakeConversationMetaRepository()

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

    // ---- The row's way into the contacts app (FR-M17, step 1.7c) ----

    /**
     * The wiring, not the rule: what counts as a number and whether anybody is
     * saved under it is `ContactTargetingTest`'s, directly. What is asserted
     * here is that a row the inbox hands out carries the answer at all --
     * without it the menu item is simply never drawn, and no screen test can
     * tell that apart from a sender that cannot be a contact.
     */
    @Test
    fun `a row says when the thread's newest message is a draft`() =
        runTest {
            val inbox = observeInbox(conversations = listOf(conversation().copy(isDraft = true)))

            inbox().test {
                assertThat(awaitItem().single().isDraft).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a row carries what the contacts app can be asked about its sender`() =
        runTest {
            val inbox = observeInbox(conversations = listOf(conversation(addresses = listOf("+919876500000"))))

            inbox().test {
                assertThat(awaitItem().single().contactTarget).isEqualTo(ContactTarget.Unsaved("+919876500000"))
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a row for a saved contact carries the contact to open`() =
        runTest {
            val inbox =
                observeInbox(
                    conversations = listOf(conversation(addresses = listOf("+919876500000"))),
                    saved = mapOf("+919876500000" to Contact("Sakura", lookupUri = "content://contacts/lookup/0r7/11")),
                )

            inbox().test {
                assertThat(awaitItem().single().contactTarget)
                    .isEqualTo(ContactTarget.Saved("content://contacts/lookup/0r7/11"))
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a DLT sender's row has nothing to offer the contacts app`() =
        runTest {
            val inbox = observeInbox(conversations = listOf(conversation(addresses = listOf("AX-HDFCBK-T"))))

            inbox().test {
                assertThat(awaitItem().single().contactTarget).isNull()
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
            val inbox = ObserveInbox(messages, FakeContactRepository(), blocked, FakeLabelRepository(), organised)

            inbox().test {
                assertThat(awaitItem()).isEmpty()

                messages.conversations.value = listOf(conversation(snippet = "new"))

                assertThat(awaitItem().single().snippet).isEqualTo("new")
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** TC-BLK-01: a blocked sender's conversation is not in the inbox. */
    @Test
    fun `a blocked sender's conversation leaves the inbox`() =
        runTest {
            blocked.blockAddress("AX-HDFCBK-T")
            val inbox =
                observeInbox(
                    conversations =
                        listOf(
                            conversation(threadId = 1, addresses = listOf("AX-HDFCBK-T")),
                            conversation(threadId = 2, addresses = listOf("+919876500000")),
                        ),
                )

            inbox().test {
                assertThat(awaitItem().map { it.threadId }).containsExactly(2L)
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * TC-BLK-02 where the user sees it: the brand is blocked, so the operator
     * route the message happened to arrive by makes no difference.
     */
    @Test
    fun `blocking one route to a brand empties the brand's other threads too`() =
        runTest {
            blocked.blockAddress("AX-HDFCBK-T")
            val inbox =
                observeInbox(
                    conversations = listOf(conversation(addresses = listOf("VM-HDFCBK-T"))),
                )

            inbox().test {
                assertThat(awaitItem()).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * TC-BLK-03 where the user sees it. The blocked number's digits are a
     * superstring of the brand `987654`, which is a legal registered brand: a
     * match on anything but the whole key and its kind would hide this bank.
     */
    @Test
    fun `blocking a number leaves a DLT thread whose brand is those digits`() =
        runTest {
            blocked.blockAddress("+919876543210")
            val inbox =
                observeInbox(conversations = listOf(conversation(addresses = listOf("AD-987654-P"))))

            inbox().test {
                assertThat(awaitItem()).hasSize(1)
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** Blocking a sender while the inbox is open empties their rows out of it. */
    @Test
    fun `blocking a sender takes the conversation out of an open inbox`() =
        runTest {
            val inbox = observeInbox(conversations = listOf(conversation(addresses = listOf("AX-HDFCBK-T"))))

            inbox().test {
                assertThat(awaitItem()).hasSize(1)

                blocked.blockAddress("AX-HDFCBK-T")

                assertThat(awaitItem()).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * One blocked member does not hide the thread: the messages the others sent
     * are not blocked, and hiding the row would hide theirs. Their notifications
     * are suppressed one message at a time instead (`ClassifyAndNotify`).
     */
    @Test
    fun `a group thread with one blocked member stays in the inbox`() =
        runTest {
            blocked.blockAddress("+919876500000")
            val inbox =
                observeInbox(
                    conversations =
                        listOf(conversation(addresses = listOf("+919876500000", "+919876500001"))),
                )

            inbox().test {
                assertThat(awaitItem()).hasSize(1)
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * A thread whose recipient row has gone names nobody, so there is nobody to
     * have blocked -- and an empty list answers "are they all blocked?" with
     * yes, which would quietly lose the thread.
     */
    @Test
    fun `a thread with no recipient left is not treated as blocked`() =
        runTest {
            blocked.blockAddress("AX-HDFCBK-T")
            val inbox = observeInbox(conversations = listOf(conversation(addresses = emptyList())))

            inbox().test {
                assertThat(awaitItem()).hasSize(1)
                cancelAndIgnoreRemainingEvents()
            }
        }

    private fun observeInbox(
        conversations: List<Conversation>,
        saved: Map<String, Contact> = emptyMap(),
        labels: FakeLabelRepository = FakeLabelRepository(),
    ) = ObserveInbox(
        messages = FakeMessageRepository().apply { this.conversations.value = conversations },
        contacts = FakeContactRepository(saved),
        blockedSenders = blocked,
        labels = labels,
        meta = organised,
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
