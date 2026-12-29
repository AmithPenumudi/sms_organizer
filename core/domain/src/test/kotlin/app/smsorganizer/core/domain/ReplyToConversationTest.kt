package app.smsorganizer.core.domain

import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import app.smsorganizer.core.testing.FakeSmsGateway
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class ReplyToConversationTest {
    private val messages = FakeMessageRepository()
    private val notifier = FakeNotifier()
    private val gateway = FakeSmsGateway()
    private val reply =
        ReplyToConversation(
            sendMessage = SendMessage(messages, gateway, RecipientGuard { true }, now = { SENT_AT }),
            markConversationRead = MarkConversationRead(messages, notifier),
        )

    @Test
    fun `a reply goes out to the sender of the message it answers`() =
        runTest {
            reply(threadId = 42L, address = ADDRESS, body = "On my way", subscriptionId = 2)

            assertThat(messages.sent.single().address).isEqualTo(ADDRESS)
            assertThat(messages.sent.single().body).isEqualTo("On my way")
            // Through the outbox and then the radio, the same path as every
            // other way in (docs/02 §4.2).
            assertThat(gateway.sent).hasSize(1)
        }

    @Test
    fun `a reply is sent on the SIM the message it answers arrived on`() =
        runTest {
            reply(threadId = 42L, address = ADDRESS, body = "On my way", subscriptionId = 2)

            // The shade offers no picker, but the message being replied to says
            // which SIM it came in on, and replying from the other number would
            // bill the user for a SIM they did not choose (docs/02 §4.2).
            assertThat(messages.sent.single().subscriptionId).isEqualTo(2)
        }

    @Test
    fun `replying marks the conversation read and takes the notification down`() =
        runTest {
            reply(threadId = 42L, address = ADDRESS, body = "On my way", subscriptionId = 2)

            // Answering a message is reading it. Leaving the notification up
            // would be a second thing to dismiss by hand for a conversation the
            // user has already dealt with.
            assertThat(messages.markedRead).containsExactly(42L)
            assertThat(notifier.cancelled).containsExactly(42L)
        }

    @Test
    fun `a blank reply sends nothing and leaves the notification alone`() =
        runTest {
            reply(threadId = 42L, address = ADDRESS, body = "   ", subscriptionId = 2)

            // `SendMessage` would refuse the blank body anyway, so without this
            // guard the conversation would be marked read and the notification
            // taken down for a reply that never left the phone.
            assertThat(messages.sent).isEmpty()
            assertThat(messages.markedRead).isEmpty()
            assertThat(notifier.cancelled).isEmpty()
        }

    @Test
    fun `a reply with no recipient sends nothing and leaves the notification alone`() =
        runTest {
            reply(threadId = 42L, address = "", body = "On my way", subscriptionId = 2)

            assertThat(messages.sent).isEmpty()
            assertThat(messages.markedRead).isEmpty()
            assertThat(notifier.cancelled).isEmpty()
        }

    @Test
    fun `a send the radio refuses still takes the notification down`() =
        runTest {
            gateway.failure = IllegalStateException("no SIM")

            runCatching { reply(threadId = 42L, address = ADDRESS, body = "On my way", subscriptionId = 2) }

            // The platform shows the reply field as sending until the
            // notification is updated or cancelled, so a refused send cannot be
            // allowed to leave it there for ever. The message is in the thread
            // as failed, with Retry on it.
            assertThat(notifier.cancelled).containsExactly(42L)
        }

    @Test
    fun `the send failure is not swallowed`() =
        runTest {
            val failure = IllegalStateException("no SIM")
            gateway.failure = failure

            val thrown =
                runCatching {
                    reply(threadId = 42L, address = ADDRESS, body = "On my way", subscriptionId = 2)
                }.exceptionOrNull()

            // The caller is a broadcast receiver, which is the only thing here
            // that can log it.
            assertThat(thrown).isSameInstanceAs(failure)
        }

    private companion object {
        const val ADDRESS = "+919876500000"
        const val SENT_AT = 1_764_000_000_000L
    }
}
