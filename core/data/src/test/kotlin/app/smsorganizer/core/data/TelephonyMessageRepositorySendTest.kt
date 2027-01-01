package app.smsorganizer.core.data

import android.content.Context
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.OutgoingSms
import app.smsorganizer.core.model.SendOutcome
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver

/**
 * The provider write path of step 1.4: putting a message the user wrote into the
 * outbox, and recording what the radio then did with it.
 *
 * Tested at the same level and for the same reason as 1.3a's writes: the job is
 * column names, two different columns for two different facts (`type` for
 * whether it left the phone, `status` for whether it arrived), and one SQL
 * selection. A fake repository would test none of that, so these go through a
 * real `ContentResolver` against [FakeTelephonyProvider].
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyMessageRepositorySendTest {
    private lateinit var provider: FakeTelephonyProvider

    @Before
    fun registerTheProvider() {
        provider = FakeTelephonyProvider()
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
    }

    @Test
    fun `an outgoing message is written to the outbox, already read and seen`() =
        runTest {
            val message = repository().insertOutgoing(outgoing())

            val (uri, values) = provider.inserts.single()
            // The outbox, not the sent box: it has not left the phone yet, and
            // TC-TX-01 is the row moving from one to the other.
            assertThat(uri).isEqualTo(Telephony.Sms.Outbox.CONTENT_URI)
            assertThat(values.getAsString(Telephony.Sms.ADDRESS)).isEqualTo("+919876500000")
            assertThat(values.getAsString(Telephony.Sms.BODY)).isEqualTo("On my way")
            assertThat(values.getAsLong(Telephony.Sms.DATE)).isEqualTo(CREATED_AT)
            // The user wrote it, so there is nothing to tell them about: an
            // unread outgoing message would put the thread in bold and count
            // towards the unread badge (docs/04 §2).
            assertThat(values.getAsInteger(Telephony.Sms.READ)).isEqualTo(1)
            assertThat(values.getAsInteger(Telephony.Sms.SEEN)).isEqualTo(1)
            assertThat(values.getAsInteger(Telephony.Sms.SUBSCRIPTION_ID)).isEqualTo(2)

            // Read back, not assembled: the provider assigns `_id` and
            // `thread_id`, and the id is what every status write then needs.
            assertThat(message.box).isEqualTo(MessageBox.OUTBOX)
            assertThat(message.id).isGreaterThan(0L)
            assertThat(message.threadId).isGreaterThan(0L)
            assertThat(message.body).isEqualTo("On my way")
            assertThat(message.isRead).isTrue()
        }

    @Test
    fun `a date_sent is not invented for a message that has not been sent`() =
        runTest {
            repository().insertOutgoing(outgoing())

            // `date_sent` is the network's claim about when a message was sent
            // (docs/04 §2). Nothing has sent this one, so writing our own clock
            // there would be a fabrication -- and the de-duplication check for
            // incoming messages reads that column.
            val (_, values) = provider.inserts.single()
            assertThat(values.containsKey(Telephony.Sms.DATE_SENT)).isFalse()
        }

    @Test
    fun `a provider that refuses the insert is reported, not papered over`() =
        runTest {
            provider.refuseInserts = true

            val failure =
                runCatching { repository().insertOutgoing(outgoing()) }.exceptionOrNull()

            // There is no row, so there is no id, and a fabricated one would be
            // handed to `SmsManager` and then to the status receiver -- which
            // would write the result onto whatever row happened to have that id.
            assertThat(failure).isInstanceOf(IllegalStateException::class.java)
        }

    @Test
    fun `a sent message leaves the outbox and loses any earlier error`() =
        runTest {
            val repository = repository()
            val message = repository.insertOutgoing(outgoing())

            repository.recordSendOutcome(message.id, SendOutcome.Sent)

            val update = provider.updates.single()
            assertThat(update.values.getAsInteger(Telephony.Sms.TYPE))
                .isEqualTo(Telephony.Sms.MESSAGE_TYPE_SENT)
            // A retry of a failed message succeeds with the old error_code still
            // on the row, and docs/02 §4.2 has the UI key its retry button off
            // exactly that.
            assertThat(update.values.getAsInteger(Telephony.Sms.ERROR_CODE)).isEqualTo(NO_ERROR)
            // The row, and the guard 1.4c added: a success never overwrites a
            // row that has already failed.
            assertThat(update.args)
                .containsExactly(message.id.toString(), Telephony.Sms.MESSAGE_TYPE_FAILED.toString())
                .inOrder()
        }

    @Test
    fun `a failed send is recorded with the error the radio gave`() =
        runTest {
            val repository = repository()
            val message = repository.insertOutgoing(outgoing())

            repository.recordSendOutcome(message.id, SendOutcome.Failed(errorCode = 4))

            val update = provider.updates.single()
            assertThat(update.values.getAsInteger(Telephony.Sms.TYPE))
                .isEqualTo(Telephony.Sms.MESSAGE_TYPE_FAILED)
            assertThat(update.values.getAsInteger(Telephony.Sms.ERROR_CODE)).isEqualTo(4)
        }

    @Test
    fun `a delivery report completes the status without touching where the message sits`() =
        runTest {
            val repository = repository()
            val message = repository.insertOutgoing(outgoing())

            repository.recordSendOutcome(message.id, SendOutcome.Delivered)

            // Two different facts in two different columns (docs/04 §2): `type`
            // says it left the phone, `status` says it arrived. A delivery
            // report that rewrote `type` would undo the send it is reporting on.
            val update = provider.updates.single()
            assertThat(update.values.getAsInteger(Telephony.Sms.STATUS))
                .isEqualTo(Telephony.Sms.STATUS_COMPLETE)
            assertThat(update.values.containsKey(Telephony.Sms.TYPE)).isFalse()
        }

    @Test
    fun `a delivery that failed is recorded without undoing the send`() =
        runTest {
            val repository = repository()
            val message = repository.insertOutgoing(outgoing())

            repository.recordSendOutcome(message.id, SendOutcome.NotDelivered)

            val update = provider.updates.single()
            assertThat(update.values.getAsInteger(Telephony.Sms.STATUS))
                .isEqualTo(Telephony.Sms.STATUS_FAILED)
            assertThat(update.values.containsKey(Telephony.Sms.TYPE)).isFalse()
            assertThat(update.values.containsKey(Telephony.Sms.ERROR_CODE)).isFalse()
        }

    @Test
    fun `an outcome is written to the one message it is about`() =
        runTest {
            val repository = repository()
            val first = repository.insertOutgoing(outgoing(body = "First"))
            val second = repository.insertOutgoing(outgoing(body = "Second"))

            repository.recordSendOutcome(second.id, SendOutcome.Sent)

            // Every part of a multipart message reports separately and several
            // messages can be in flight at once, so a selection any wider than
            // one row would mark a message sent that nothing has sent.
            val update = provider.updates.single()
            // The id, then the guard of the test below: a success is written to
            // one row, and only while that row has not already failed.
            assertThat(update.args)
                .containsExactly(second.id.toString(), Telephony.Sms.MESSAGE_TYPE_FAILED.toString())
                .inOrder()
            assertThat(update.args).doesNotContain(first.id.toString())
        }

    @Test
    fun `a success does not overwrite a message that has already failed`() =
        runTest {
            val repository = repository()
            val stored = repository.insertOutgoing(outgoing())

            // Part 0 failed; part 1, the last, then reported success. Every
            // ordering of those two is possible, and this is the one where the
            // naive write ends up claiming a message was sent that was not.
            repository.recordSendOutcome(stored.id, SendOutcome.Failed(RADIO_OFF))
            repository.recordSendOutcome(stored.id, SendOutcome.Sent)

            val row = repository.message(stored.id)
            assertThat(row?.box).isEqualTo(MessageBox.FAILED)
            // And the reason is still on the row, which is what the UI draws
            // Retry from (docs/02 §4.2).
            assertThat(provider.messages.single()[Telephony.Sms.ERROR_CODE]).isEqualTo(RADIO_OFF)
        }

    @Test
    fun `a delivery report does not overwrite a delivery that has already failed`() =
        runTest {
            val repository = repository()
            val stored = repository.insertOutgoing(outgoing())

            repository.recordSendOutcome(stored.id, SendOutcome.NotDelivered)
            repository.recordSendOutcome(stored.id, SendOutcome.Delivered)

            // Same rule on the other column: one part that never arrived means
            // the message did not arrive.
            assertThat(provider.messages.single()[Telephony.Sms.STATUS])
                .isEqualTo(Telephony.Sms.STATUS_FAILED)
        }

    @Test
    fun `a retry puts the message back in the outbox and clears the error`() =
        runTest {
            val repository = repository()
            val stored = repository.insertOutgoing(outgoing())
            repository.recordSendOutcome(stored.id, SendOutcome.Failed(RADIO_OFF))

            repository.recordSendOutcome(stored.id, SendOutcome.Sending(RETRIED_AT))

            // Back to OUTBOX with no error, which is what makes the guard above
            // safe: without this, a retried message could never be marked sent.
            val row = repository.message(stored.id)
            assertThat(row?.box).isEqualTo(MessageBox.OUTBOX)
            assertThat(provider.messages.single()[Telephony.Sms.ERROR_CODE]).isEqualTo(NO_ERROR)
            // Dated by the attempt, or a retried old message would look stalled while it is still in flight.
            assertThat(row?.timestamp).isEqualTo(RETRIED_AT)
        }

    @Test
    fun `one message is read back by its id`() =
        runTest {
            val repository = repository()
            repository.insertOutgoing(outgoing(body = "First"))
            val second = repository.insertOutgoing(outgoing(address = "+919876511111", body = "Second"))

            val row = repository.message(second.id)

            assertThat(row?.id).isEqualTo(second.id)
            assertThat(row?.body).isEqualTo("Second")
            assertThat(repository.message(NO_SUCH_ID)).isNull()
        }

    private fun TestScope.repository() =
        TelephonyMessageRepository(
            ApplicationProvider.getApplicationContext<Context>(),
            StandardTestDispatcher(testScheduler),
        )

    private fun outgoing(
        address: String = "+919876500000",
        body: String = "On my way",
        createdAt: Long = CREATED_AT,
        subscriptionId: Int = 2,
    ) = OutgoingSms(
        address = address,
        body = body,
        createdAt = createdAt,
        subscriptionId = subscriptionId,
    )

    private companion object {
        const val RETRIED_AT = 1_796_500_000_000L
        const val CREATED_AT = 1_700_000_000_000L

        /** `SmsManager.RESULT_ERROR_RADIO_OFF`, a failure with a reason worth keeping. */
        const val RADIO_OFF = 2

        /** Above anything [FakeTelephonyProvider] mints. */
        const val NO_SUCH_ID = 9_999L

        /** `error_code` for "nothing went wrong". */
        const val NO_ERROR = 0
    }
}
