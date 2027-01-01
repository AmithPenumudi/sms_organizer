package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.SendOutcome
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import app.smsorganizer.core.testing.FakeSmsGateway
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * Sending a message that failed, again, without storing a second copy of it
 * (`02-architecture.md` §4.2). The second half of TC-TX-02.
 *
 * The row already exists, so this is not [SendMessage] with a flag: there is
 * nothing to insert, the id must stay the one the status reports are keyed on,
 * and the row has to go back to the outbox *before* the radio is asked --
 * otherwise the guard that keeps a success from overwriting a failure would
 * throw away the result of the retry it is guarding.
 */
class RetrySendTest {
    @Test
    fun `a failed message goes back to the outbox and out again`() =
        runTest {
            val messages = failedMessage()
            val gateway = FakeSmsGateway()
            val notifier = FakeNotifier()

            RetrySend(messages, gateway, notifier, RecipientGuard { true }) { NOW }(ID)

            assertThat(messages.outcomes).containsExactly(ID to SendOutcome.Sending(NOW))
            // The stored row, so the retry's status reports land on the message
            // the user is looking at rather than on a new one.
            assertThat(gateway.sent).containsExactly(failed())
            // The failure notification is the thing the user just tapped; it has
            // done its job and a stale one would offer Retry a second time.
            assertThat(notifier.cancelledSendFailures).containsExactly(ID)
        }

    @Test
    fun `the row is back in the outbox before the radio is asked`() =
        runTest {
            val messages = failedMessage()
            val outcomesWhenAsked = mutableListOf<List<Pair<Long, SendOutcome>>>()
            val gateway =
                object : SmsGateway {
                    override fun send(message: Message) {
                        outcomesWhenAsked += messages.outcomes.toList()
                    }
                }

            RetrySend(messages, gateway, FakeNotifier(), RecipientGuard { true }) { NOW }(ID)

            // Not a sequencing assertion for its own sake: a report that arrives
            // while the row still reads FAILED is dropped by the guard in
            // `recordSendOutcome`, and the bubble would stay failed for ever
            // after a retry that worked.
            assertThat(outcomesWhenAsked.single()).containsExactly(ID to SendOutcome.Sending(NOW))
        }

    @Test
    fun `a message that has not failed is not sent a second time`() =
        runTest {
            // Tapping Retry twice, or tapping a notification left over from an
            // earlier failure: the second tap must not put a second copy of the
            // message on the recipient's phone.
            val messages = FakeMessageRepository().apply { rows[ID] = failed(box = MessageBox.OUTBOX) }
            val gateway = FakeSmsGateway()

            RetrySend(messages, gateway, FakeNotifier(), RecipientGuard { true }) { NOW }(ID)

            assertThat(gateway.sent).isEmpty()
            assertThat(messages.outcomes).isEmpty()
        }

    @Test
    fun `a message that is no longer there is not retried`() =
        runTest {
            val messages = FakeMessageRepository()
            val gateway = FakeSmsGateway()

            RetrySend(messages, gateway, FakeNotifier(), RecipientGuard { true }) { NOW }(ID)

            assertThat(messages.requestedMessageIds).containsExactly(ID)
            assertThat(gateway.sent).isEmpty()
            assertThat(messages.outcomes).isEmpty()
        }

    @Test
    fun `a retry the radio refuses goes back to failed and still reports the failure`() =
        runTest {
            val messages = failedMessage()
            val refusal = IllegalStateException("no SIM")
            val gateway = FakeSmsGateway().apply { failure = refusal }

            val thrown =
                runCatching {
                    RetrySend(
                        messages,
                        gateway,
                        FakeNotifier(),
                        RecipientGuard { true },
                    ) { NOW }(ID)
                }.exceptionOrNull()

            // The row is sitting in the outbox by now, and no status report will
            // ever arrive for a send the platform refused outright -- so without
            // this the bubble would say "sending" for ever.
            assertThat(messages.outcomes)
                .containsExactly(
                    ID to SendOutcome.Sending(NOW),
                    ID to SendOutcome.Failed(SendOutcome.Failed.GENERIC_FAILURE),
                ).inOrder()
            // Still thrown: the caller logs it, the same contract `SendMessage` has.
            assertThat(thrown).isSameInstanceAs(refusal)
        }

    /** TC-TX-08: no report came and none is coming, so it may be sent again. */
    @Test
    fun `a message stuck in the outbox can be sent again`() =
        runTest {
            val messages = FakeMessageRepository().apply { rows[ID] = failed(box = MessageBox.OUTBOX) }
            val gateway = FakeSmsGateway()
            val later = failed().timestamp + STALLED

            RetrySend(messages, gateway, FakeNotifier(), RecipientGuard { true }) { later }(ID)

            assertThat(gateway.sent).hasSize(1)
            assertThat(messages.outcomes).containsExactly(ID to SendOutcome.Sending(later))
        }

    @Test
    fun `a message still within its wait is not`() =
        runTest {
            val messages = FakeMessageRepository().apply { rows[ID] = failed(box = MessageBox.OUTBOX) }
            val gateway = FakeSmsGateway()

            val justShort = failed().timestamp + STALLED - 1

            RetrySend(messages, gateway, FakeNotifier(), RecipientGuard { true }) { justShort }(ID)

            assertThat(gateway.sent).isEmpty()
        }

    private fun failedMessage() = FakeMessageRepository().apply { rows[ID] = failed() }

    private fun failed(box: MessageBox = MessageBox.FAILED) =
        Message(
            id = ID,
            threadId = 500L,
            address = "+919876500000",
            body = "On my way",
            timestamp = 1_700_000_000_000L,
            box = box,
            isRead = true,
            subscriptionId = 2,
        )

    private companion object {
        const val ID = 42L
        const val NOW = 1_700_000_000_000L
        const val STALLED = 3_600_000L
    }
}
