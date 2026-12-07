package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * Searching (FR-M11, **TC-SRCH-01**).
 *
 * The matching itself is a `LIKE` in the provider and is tested against a real
 * one (`TelephonyMessageRepositorySearchTest`). What is tested here is
 * everything above it: what a result is called, what it points back at, and the
 * queries that are never sent at all.
 */
class SearchTest {
    @Test
    fun `a match is named after the saved contact, not the number it arrived from`() =
        runTest {
            val search =
                search(
                    matches = listOf(message(address = "+919876500000")),
                    saved = mapOf("+919876500000" to Contact("Sakura")),
                )

            assertThat(search("keys").single().displayName).isEqualTo("Sakura")
        }

    @Test
    fun `an unsaved sender names its own result`() =
        runTest {
            val search = search(matches = listOf(message(address = "AX-HDFCBK-T")))

            // The same rule as the inbox and the thread title (`ContactNaming`),
            // so a result cannot name somebody the thread it opens calls
            // something else. A DLT header is more use than a number anyway.
            assertThat(search("debited").single().displayName).isEqualTo("AX-HDFCBK-T")
        }

    @Test
    fun `a blank query asks the provider nothing at all`() =
        runTest {
            val messages = FakeMessageRepository().apply { searchResults += message() }
            val search = Search(messages = messages, contacts = FakeContactRepository())

            assertThat(search("")).isEmpty()
            assertThat(search("   ")).isEmpty()
            // Not merely an empty answer: a `LIKE '%%'` is a scan of every
            // message on the phone, and a search screen renders with an empty
            // field before the user has typed anything.
            assertThat(messages.searchQueries).isEmpty()
        }

    @Test
    fun `what is searched for is what was typed, without the spaces around it`() =
        runTest {
            val messages = FakeMessageRepository()
            val search = Search(messages = messages, contacts = FakeContactRepository())

            search("  keys  ")

            // A trailing space from a keyboard's own suggestion would otherwise
            // be part of the pattern, and "keys " matches nothing a message
            // ends with.
            assertThat(messages.searchQueries).containsExactly("keys")
        }

    @Test
    fun `forty messages from one sender are one contact lookup`() =
        runTest {
            val contacts = FakeContactRepository()
            val messages =
                FakeMessageRepository().apply {
                    searchResults += List(40) { index -> message(id = index + 1L, address = "AX-HDFCBK-T") }
                }

            Search(messages = messages, contacts = contacts)("debited")

            // A search for a bank's name matches everything it has ever sent,
            // and the contacts provider is a cross-process read: one per person,
            // not one per result.
            assertThat(contacts.lookups).containsExactly("AX-HDFCBK-T")
        }

    @Test
    fun `a result says which table its message is in, not only its number`() =
        runTest {
            val search =
                search(
                    matches =
                        listOf(
                            message(id = 1, kind = MessageKind.SMS),
                            message(id = 1, kind = MessageKind.MMS),
                        ),
                )

            val refs = search("keys").map { it.ref }

            // `content://sms` and `content://mms` both count `_id` from 1
            // (docs/04 §3), so an id alone names two different messages. Tapping
            // a result has to open the thread at the one the user tapped.
            assertThat(refs)
                .containsExactly(
                    MessageRef(id = 1, kind = MessageKind.SMS),
                    MessageRef(id = 1, kind = MessageKind.MMS),
                ).inOrder()
        }

    @Test
    fun `the order the repository answered in is the order shown`() =
        runTest {
            val search =
                search(
                    matches =
                        listOf(
                            message(id = 2, body = "the keys are with me", timestamp = 3_000L),
                            message(id = 1, body = "the keys are in the drawer", timestamp = 1_000L),
                        ),
                )

            // Newest first is decided where the two tables are merged, and
            // re-sorting here would quietly make that decision twice -- and this
            // one has no second table to merge, so it would be the wrong one.
            assertThat(search("keys").map { it.body })
                .containsExactly("the keys are with me", "the keys are in the drawer")
                .inOrder()
        }

    @Test
    fun `a result carries the thread to open and the time to show`() =
        runTest {
            val search = search(matches = listOf(message(timestamp = 1_700_000_000_000L)))

            val result = search("keys").single()

            assertThat(result.threadId).isEqualTo(THREAD_ID)
            assertThat(result.timestamp).isEqualTo(1_700_000_000_000L)
            assertThat(result.body).isEqualTo("the keys are in the drawer")
        }

    private fun search(
        matches: List<Message>,
        saved: Map<String, Contact> = emptyMap(),
    ) = Search(
        messages = FakeMessageRepository().apply { searchResults += matches },
        contacts = FakeContactRepository(saved),
    )

    private fun message(
        id: Long = 1,
        address: String = "+919876500000",
        body: String = "the keys are in the drawer",
        timestamp: Long = 1_000L,
        kind: MessageKind = MessageKind.SMS,
    ) = Message(
        id = id,
        threadId = THREAD_ID,
        address = address,
        body = body,
        timestamp = timestamp,
        box = MessageBox.INBOX,
        isRead = true,
        kind = kind,
    )

    private companion object {
        const val THREAD_ID = 7L
    }
}
