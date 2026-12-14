package app.smsorganizer.core.domain

import app.cash.turbine.test
import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.ContactTarget
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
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

    /**
     * A group thread is one where the messages came from more than one other
     * person, and it is the only kind where a bubble has to say who sent it:
     * in a one-to-one thread the answer is already in the title and the side
     * the bubble is on (FR-M6, TC-MMS-02).
     */
    @Test
    fun `a group thread names the sender of each message`() =
        runTest {
            val conversation =
                observeConversation(
                    messages =
                        listOf(
                            message(id = 1, address = "+919876500000"),
                            message(id = 2, address = "+919876500001"),
                            // Our own reply, which the provider threads to one
                            // of them. Nobody sent it to us, so it brings no
                            // name of its own -- a bubble of ours says "You".
                            message(id = 3, address = "+919876509999", box = MessageBox.SENT),
                        ),
                    saved = mapOf("+919876500000" to Contact("Sakura")),
                )

            conversation(threadId = 7).test {
                assertThat(awaitItem().senderNames)
                    .containsExactly("+919876500000", "Sakura", "+919876500001", "+919876500001")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a one-to-one thread names no senders`() =
        runTest {
            val conversation =
                observeConversation(
                    messages =
                        listOf(
                            message(id = 1, address = "+919876500000"),
                            message(id = 2, address = "+919876500000", box = MessageBox.SENT),
                        ),
                    saved = mapOf("+919876500000" to Contact("Sakura")),
                )

            conversation(threadId = 7).test {
                assertThat(awaitItem().senderNames).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * Our own messages carry the address they were *sent to*, so counting every
     * message's address would read a one-to-one thread with two recipients in
     * it -- which is what a thread looks like after the other party changes
     * number -- as a group. Only what arrived decides.
     */
    @Test
    fun `whom we sent to does not make a thread a group`() =
        runTest {
            val conversation =
                observeConversation(
                    messages =
                        listOf(
                            message(id = 1, address = "+919876500000"),
                            message(id = 2, address = "+919876509999", box = MessageBox.SENT),
                        ),
                )

            conversation(threadId = 7).test {
                assertThat(awaitItem().senderNames).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** One lookup per person, not per message: a group thread is long. */
    @Test
    fun `a sender is looked up once however many messages they sent`() =
        runTest {
            val contacts = FakeContactRepository(mapOf("+919876500000" to Contact("Sakura")))
            val conversation =
                ObserveConversation(
                    messages =
                        FakeMessageRepository().apply {
                            messages.value =
                                listOf(
                                    message(id = 1, address = "+919876500000"),
                                    message(id = 2, address = "+919876500000"),
                                    message(id = 3, address = "+919876500001"),
                                )
                        },
                    contacts = contacts,
                    labels = labels,
                    meta = organised,
                )

            conversation(threadId = 7).test {
                awaitItem()
                assertThat(contacts.lookups.filter { it == "+919876500000" }).hasSize(1)
                cancelAndIgnoreRemainingEvents()
            }
        }

    // ---- the OTP chip (FR-S4, step 2.3a) ----

    @Test
    fun `the codes recorded for a thread's messages are in its detail`() =
        runTest {
            labels.otpsByThread.value = mapOf(7L to mapOf(MessageRef(1, MessageKind.SMS) to "483921"))

            observeConversation(listOf(message(id = 1)))(threadId = 7).test {
                assertThat(awaitItem().otps).containsExactly(MessageRef(1, MessageKind.SMS), "483921")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `another thread's codes are not in this one`() =
        runTest {
            labels.otpsByThread.value = mapOf(8L to mapOf(MessageRef(1, MessageKind.SMS) to "483921"))

            observeConversation(listOf(message(id = 1)))(threadId = 7).test {
                assertThat(awaitItem().otps).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a code recorded while the thread is open reaches it`() =
        runTest {
            observeConversation(listOf(message(id = 1)))(threadId = 7).test {
                assertThat(awaitItem().otps).isEmpty()

                labels.otpsByThread.value = mapOf(7L to mapOf(MessageRef(1, MessageKind.SMS) to "483921"))

                assertThat(awaitItem().otps).containsExactly(MessageRef(1, MessageKind.SMS), "483921")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a message arriving while the thread is open re-emits it`() =
        runTest {
            val repository = FakeMessageRepository()
            val conversation = ObserveConversation(repository, FakeContactRepository(), labels, organised)

            conversation(threadId = 7).test {
                assertThat(awaitItem().messages).isEmpty()

                repository.messages.value = listOf(message(body = "just arrived"))

                assertThat(awaitItem().messages.single().body).isEqualTo("just arrived")
                cancelAndIgnoreRemainingEvents()
            }
        }

    // ---- The thread's way into the contacts app (FR-M17, step 1.7c) ----

    /**
     * The same answer the inbox row gets, from the same function, which is the
     * whole reason `contactTargetFor` exists rather than three lines in each use
     * case: an offer that appeared in the list and not in the thread would be a
     * bug nobody could explain.
     */
    @Test
    fun `an open thread carries what the contacts app can be asked about its sender`() =
        runTest {
            val conversation = observeConversation(messages = listOf(message(address = "+919876500000")))

            conversation(7).test {
                assertThat(awaitItem().contactTarget).isEqualTo(ContactTarget.Unsaved("+919876500000"))
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * One address per message is what this use case hands over, so a thread of
     * forty messages from one person has to reduce to one person. Without that
     * the thread would offer nothing while the inbox row for the same thread
     * offered to add the number.
     */
    @Test
    fun `a long thread from one person still offers that person`() =
        runTest {
            val conversation =
                observeConversation(
                    messages = List(12) { index -> message(id = index + 1L, address = "+919876500000") },
                )

            conversation(7).test {
                assertThat(awaitItem().contactTarget).isEqualTo(ContactTarget.Unsaved("+919876500000"))
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a thread with a DLT sender has nothing to offer the contacts app`() =
        runTest {
            val conversation = observeConversation(messages = listOf(message(address = "AX-HDFCBK-T")))

            conversation(7).test {
                assertThat(awaitItem().contactTarget).isNull()
                cancelAndIgnoreRemainingEvents()
            }
        }

    private val labels = FakeLabelRepository()
    private val organised = FakeConversationMetaRepository()

    @Test
    fun `a pinned thread says so, and one that is not does not`() =
        runTest {
            organised.setPinned(listOf(7), pinned = true, now = 1)

            observeConversation(listOf(message(id = 1))).invoke(threadId = 7).test {
                assertThat(awaitItem().isPinned).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
            observeConversation(listOf(message(id = 1))).invoke(threadId = 8).test {
                assertThat(awaitItem().isPinned).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `unpinning is re-emitted`() =
        runTest {
            organised.setPinned(listOf(7), pinned = true, now = 1)

            observeConversation(listOf(message(id = 1))).invoke(threadId = 7).test {
                assertThat(awaitItem().isPinned).isTrue()
                organised.setPinned(listOf(7), pinned = false, now = 2)
                assertThat(awaitItem().isPinned).isFalse()
            }
        }

    @Test
    fun `a muted thread says so, and one that is not does not`() =
        runTest {
            organised.setMuted(listOf(7), muted = true)

            observeConversation(listOf(message(id = 1))).invoke(threadId = 7).test {
                assertThat(awaitItem().isMuted).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
            observeConversation(listOf(message(id = 1))).invoke(threadId = 8).test {
                assertThat(awaitItem().isMuted).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    private fun observeConversation(
        messages: List<Message>,
        saved: Map<String, Contact> = emptyMap(),
    ) = ObserveConversation(
        messages = FakeMessageRepository().apply { this.messages.value = messages },
        contacts = FakeContactRepository(saved),
        labels = labels,
        meta = organised,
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
