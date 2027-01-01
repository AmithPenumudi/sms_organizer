package app.smsorganizer.core.domain

import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.SendOutcome
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeSmsGateway
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * The send use case of step 1.4b: validate, write the outbox row, hand it to the
 * radio (`02-architecture.md` §4.2).
 *
 * The order is the part worth testing. The row goes in first so the bubble
 * appears the moment the user presses send, and a send the platform refuses
 * outright has to come back and mark that row failed -- otherwise the user is
 * left looking at a bubble stuck on "sending" with no way to try again.
 */
class SendMessageTest {
    private val messages = FakeMessageRepository()
    private val gateway = FakeSmsGateway()

    @Test
    fun `the message is written to the outbox and then handed to the radio`() =
        runTest {
            val sent = sendMessage()("+919876543210", "on my way", subscriptionId = 2)

            val written = messages.sent.single()
            assertThat(written.address).isEqualTo("+919876543210")
            assertThat(written.body).isEqualTo("on my way")
            assertThat(written.subscriptionId).isEqualTo(2)
            // The clock's time, not the provider's: it becomes the row's `date`,
            // which is what the inbox sorts on.
            assertThat(written.createdAt).isEqualTo(PRESSED_SEND_AT)

            // The radio gets the stored row, so the status reports that come back
            // per part have an id to write to.
            val handed = gateway.sent.single()
            assertThat(handed).isEqualTo(sent)
            // The id the provider assigned, which is the one every later status
            // write has to find.
            assertThat(handed.id).isEqualTo(FIRST_PROVIDER_ID)
            assertThat(handed.box).isEqualTo(MessageBox.OUTBOX)
            assertThat(handed.body).isEqualTo("on my way")
        }

    @Test
    fun `a message with no text is neither stored nor sent`() =
        runTest {
            val send = sendMessage()

            assertThat(send("+919876543210", "")).isNull()
            assertThat(send("+919876543210", "   \n ")).isNull()

            assertThat(messages.sent).isEmpty()
            assertThat(gateway.sent).isEmpty()
        }

    @Test
    fun `a message with no recipient is neither stored nor sent`() =
        runTest {
            val send = sendMessage()

            assertThat(send("", "on my way")).isNull()
            assertThat(send("  ", "on my way")).isNull()

            assertThat(messages.sent).isEmpty()
            assertThat(gateway.sent).isEmpty()
        }

    @Test
    fun `a send the platform refuses marks the row failed and still reports the failure`() =
        runTest {
            gateway.failure = SecurityException("no SMS role")

            val thrown =
                runCatching { sendMessage()("+919876543210", "on my way") }
                    .exceptionOrNull()

            // Thrown, not swallowed: the caller is a receiver or a service that
            // has to log it, the same bargain MarkConversationRead makes.
            assertThat(thrown).isInstanceOf(SecurityException::class.java)
            // And the row it already wrote says failed, so the bubble offers Retry
            // instead of sitting on "sending" for ever.
            val (messageId, outcome) = messages.outcomes.single()
            assertThat(messageId).isEqualTo(FIRST_PROVIDER_ID)
            assertThat(outcome).isEqualTo(SendOutcome.Failed(SendOutcome.Failed.GENERIC_FAILURE))
        }

    /** After the row exists the words are in the thread: giving them back would send them twice (step 2.46). */
    @Test
    fun `a failure after the row is stored is not called not stored`() =
        runTest {
            gateway.failure = IllegalStateException("no SIM")
            messages.recordSendOutcomeFailure = IllegalStateException("provider refused the update")

            val thrown = runCatching { sendMessage()("+919876543210", "on my way") }.exceptionOrNull()

            assertThat(thrown).isNotNull()
            assertThat(thrown).isNotInstanceOf(MessageNotStoredException::class.java)
        }

    @Test
    fun `a refused insert never reaches the radio`() =
        runTest {
            messages.insertOutgoingFailure = IllegalStateException("provider refused the insert")

            val thrown =
                runCatching { sendMessage()("+919876543210", "on my way") }
                    .exceptionOrNull()

            assertThat(thrown).isInstanceOf(MessageNotStoredException::class.java)
            assertThat(thrown?.cause).isInstanceOf(IllegalStateException::class.java)
            // Nothing was sent and nothing was marked failed: there is no row to
            // mark, which is the whole reason the insert goes first.
            assertThat(gateway.sent).isEmpty()
            assertThat(messages.outcomes).isEmpty()
        }

    private fun sendMessage() =
        SendMessage(
            messages = messages,
            gateway = gateway,
            RecipientGuard { true },
            now = { PRESSED_SEND_AT },
        )

    private companion object {
        const val PRESSED_SEND_AT = 1_700_000_000_000L

        /** What [FakeMessageRepository] hands out first, standing in for `_id`. */
        const val FIRST_PROVIDER_ID = 1L
    }
}
