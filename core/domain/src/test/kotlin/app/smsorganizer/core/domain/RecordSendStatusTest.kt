package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.SendOutcome
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * One status report, written down and -- only when it is a failure -- told to the
 * user (`02-architecture.md` §4.2).
 *
 * The aggregation across the parts of a multipart message is not here: it is one
 * guarded `UPDATE` per report in the data source, so this use case has no state
 * to keep and nothing to count. What it decides is which reports are the user's
 * business, and that is what these pin down.
 */
class RecordSendStatusTest {
    @Test
    fun `a part that reached the network is recorded, and the user is left alone`() =
        runTest {
            val messages = FakeMessageRepository().apply { rows[ID] = outgoing() }
            val notifier = FakeNotifier()

            recordSendStatus(messages, notifier)(ID, SendOutcome.Sent)

            assertThat(messages.outcomes).containsExactly(ID to SendOutcome.Sent)
            // A notification per message that went out normally would be the app
            // narrating itself; the bubble in the conversation already says so.
            assertThat(notifier.sendFailures).isEmpty()
        }

    @Test
    fun `a part that did not go out is recorded with its code, and the user is told`() =
        runTest {
            val messages = FakeMessageRepository().apply { rows[ID] = outgoing(box = MessageBox.FAILED) }
            val notifier = FakeNotifier()

            recordSendStatus(messages, notifier)(ID, SendOutcome.Failed(RADIO_OFF))

            assertThat(messages.outcomes).containsExactly(ID to SendOutcome.Failed(RADIO_OFF))
            // The row is read back rather than assembled: the notification opens
            // the conversation, which needs the `thread_id` only the provider
            // knows. Falling back to the address, because this number is not saved.
            assertThat(notifier.sendFailures).containsExactly(
                FakeNotifier.SendFailure(outgoing(box = MessageBox.FAILED), ADDRESS),
            )
        }

    @Test
    fun `a saved recipient is named, not numbered`() =
        runTest {
            val messages = FakeMessageRepository().apply { rows[ID] = outgoing(box = MessageBox.FAILED) }
            val notifier = FakeNotifier()
            val contacts = FakeContactRepository(mapOf(ADDRESS to Contact(name = "Asha", photoUri = null)))

            recordSendStatus(messages, notifier, contacts)(ID, SendOutcome.Failed(RADIO_OFF))

            // The same rule the inbox and the notifications for incoming
            // messages use (FR-M14), so one person is not three names.
            assertThat(notifier.sendFailures.single().displayName).isEqualTo("Asha")
        }

    @Test
    fun `a failure for a message that is no longer there is recorded and not announced`() =
        runTest {
            // No row: the user deleted the conversation while the radio was
            // still trying. The write is harmlessly a no-op on no rows.
            val messages = FakeMessageRepository()
            val notifier = FakeNotifier()

            recordSendStatus(messages, notifier)(ID, SendOutcome.Failed(RADIO_OFF))

            assertThat(messages.outcomes).containsExactly(ID to SendOutcome.Failed(RADIO_OFF))
            // Nothing to open and nothing to retry, so a notification would be a
            // dead end -- and `Message` is what the notification is built from.
            assertThat(notifier.sendFailures).isEmpty()
        }

    @Test
    fun `a delivery report is recorded without disturbing anyone`() =
        runTest {
            val messages = FakeMessageRepository().apply { rows[ID] = outgoing(box = MessageBox.SENT) }
            val notifier = FakeNotifier()

            recordSendStatus(messages, notifier)(ID, SendOutcome.Delivered)

            assertThat(messages.outcomes).containsExactly(ID to SendOutcome.Delivered)
            assertThat(notifier.sendFailures).isEmpty()
        }

    @Test
    fun `a delivery that failed is not announced as a send failure`() =
        runTest {
            val messages = FakeMessageRepository().apply { rows[ID] = outgoing(box = MessageBox.SENT) }
            val notifier = FakeNotifier()

            recordSendStatus(messages, notifier)(ID, SendOutcome.NotDelivered)

            assertThat(messages.outcomes).containsExactly(ID to SendOutcome.NotDelivered)
            // It did leave this phone. Offering Retry would send a second copy of
            // a message the recipient's network simply never confirmed, and
            // there is nothing the user can do about it in any case.
            assertThat(notifier.sendFailures).isEmpty()
            // And the row is not even read: there is nothing to build from it.
            assertThat(messages.requestedMessageIds).isEmpty()
        }

    private fun recordSendStatus(
        messages: FakeMessageRepository,
        notifier: FakeNotifier,
        contacts: FakeContactRepository = FakeContactRepository(),
    ) = RecordSendStatus(messages, contacts, notifier)

    private fun outgoing(box: MessageBox = MessageBox.OUTBOX) =
        Message(
            id = ID,
            threadId = 500L,
            address = ADDRESS,
            body = "On my way",
            timestamp = 1_700_000_000_000L,
            box = box,
            isRead = true,
        )

    private companion object {
        const val ID = 42L
        const val ADDRESS = "+919876500000"

        /** `SmsManager.RESULT_ERROR_RADIO_OFF`: airplane mode, which is TC-TX-02. */
        const val RADIO_OFF = 2
    }
}
