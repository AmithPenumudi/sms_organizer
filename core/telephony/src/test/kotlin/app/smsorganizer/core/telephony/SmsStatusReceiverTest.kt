package app.smsorganizer.core.telephony

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.domain.ContactRepository
import app.smsorganizer.core.domain.RecordSendStatus
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.SendOutcome
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * What the radio reports back, per part (`02-architecture.md` §4.2) -- the first
 * half of TC-TX-02.
 *
 * Delivered the way the platform delivers it: an **ordered broadcast with a
 * result code**, because the result code is not in the intent and a status
 * report is nothing without it. Calling `onReceive` directly would leave it 0
 * for every case and the success path would be untestable.
 *
 * The receiver reaches the graph through the `Application`, the same inversion
 * `SmsDeliverReceiver` uses, so the test supplies an `Application` that is a
 * host -- the seam under test is the real one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = SmsStatusReceiverTest.HostApplication::class)
class SmsStatusReceiverTest {
    class HostApplication :
        Application(),
        SmsStatusHost {
        override lateinit var recordSendStatus: RecordSendStatus
        override lateinit var applicationScope: CoroutineScope
    }

    private val app = ApplicationProvider.getApplicationContext<HostApplication>()
    private val messages = FakeMessageRepository()
    private val contacts: ContactRepository = FakeContactRepository()
    private val notifier = FakeNotifier()

    @Before
    fun registerTheReceiver() {
        messages.rows[MESSAGE_ID] = outgoing()
        app.registerReceiver(
            SmsStatusReceiver(),
            IntentFilter(SmsStatusReceiver.ACTION_SEND_STATUS).apply { addDataScheme(SCHEME) },
            Context.RECEIVER_NOT_EXPORTED,
        )
    }

    /**
     * Sends [intent] the way the platform sends a status `PendingIntent`: as an
     * ordered broadcast whose initial result code is the one the radio reported.
     */
    private fun TestScope.deliver(
        intent: Intent,
        resultCode: Int,
    ) {
        app.recordSendStatus = RecordSendStatus(messages, contacts, notifier)
        app.applicationScope = this
        app.sendOrderedBroadcast(intent, null, null, null, resultCode, null, null)
        ShadowLooper.idleMainLooper()
        testScheduler.advanceUntilIdle()
    }

    @Test
    fun `a part that reached the network is recorded as sent`() =
        runTest {
            deliver(sentIntent(partIndex = 0), Activity.RESULT_OK)

            assertThat(messages.outcomes).containsExactly(MESSAGE_ID to SendOutcome.Sent)
        }

    @Test
    fun `a part the radio refused is recorded with the code the radio gave`() =
        runTest {
            deliver(sentIntent(partIndex = 0), RADIO_OFF)

            // The code, not just "failed": airplane mode and no service are the
            // two the user can do something about, and the row keeps the number
            // so the UI can eventually say which (docs/07 TC-TX-02).
            assertThat(messages.outcomes).containsExactly(MESSAGE_ID to SendOutcome.Failed(RADIO_OFF))
        }

    @Test
    fun `a failure with no code of its own is still recorded as a failure`() =
        runTest {
            // RESULT_CANCELED, which is 0 -- and 0 in `error_code` means "no
            // error went wrong", so writing it through would leave a failed row
            // claiming nothing had failed.
            deliver(sentIntent(partIndex = 0), Activity.RESULT_CANCELED)

            assertThat(messages.outcomes)
                .containsExactly(MESSAGE_ID to SendOutcome.Failed(SendOutcome.Failed.GENERIC_FAILURE))
        }

    @Test
    fun `each part reports separately, against the one message`() =
        runTest {
            deliver(sentIntent(partIndex = 0), Activity.RESULT_OK)
            deliver(sentIntent(partIndex = 1), RADIO_OFF)

            // Both land on the same row, and the guard in the data source is
            // what makes the order between them not matter. The part index is
            // here to keep the two `PendingIntent`s apart, not to be written.
            assertThat(messages.outcomes)
                .containsExactly(
                    MESSAGE_ID to SendOutcome.Sent,
                    MESSAGE_ID to SendOutcome.Failed(RADIO_OFF),
                ).inOrder()
        }

    @Test
    fun `a delivery report that says the message arrived completes the status`() =
        runTest {
            deliver(deliveredIntent(status = STATUS_RECEIVED_BY_SME), Activity.RESULT_OK)

            assertThat(messages.outcomes).containsExactly(MESSAGE_ID to SendOutcome.Delivered)
        }

    @Test
    fun `a delivery report that says it never arrived is recorded as not delivered`() =
        runTest {
            deliver(deliveredIntent(status = STATUS_PERMANENT_ERROR), Activity.RESULT_OK)

            // Not a send failure: the message did leave this phone, and the row
            // keeps `type` as SENT. The two facts live in two columns.
            assertThat(messages.outcomes).containsExactly(MESSAGE_ID to SendOutcome.NotDelivered)
            assertThat(notifier.sendFailures).isEmpty()
        }

    @Test
    fun `a delivery report that is still being retried is not written down yet`() =
        runTest {
            deliver(deliveredIntent(status = STATUS_TEMPORARY_ERROR), Activity.RESULT_OK)

            // The service centre is still trying and will report again. Writing
            // STATUS_FAILED now would show a failed tick on a message that is
            // very likely about to arrive.
            assertThat(messages.outcomes).isEmpty()
        }

    @Test
    fun `a delivery report with no status report attached is taken at its word`() =
        runTest {
            deliver(statusIntent(KIND_DELIVERED, partIndex = 0), Activity.RESULT_OK)

            // The broadcast itself only happens because the network confirmed
            // something. Dropping it for want of a PDU would lose every delivery
            // tick on any phone whose modem does not attach one.
            assertThat(messages.outcomes).containsExactly(MESSAGE_ID to SendOutcome.Delivered)
        }

    @Test
    fun `a broadcast carrying no message id is ignored`() =
        runTest {
            deliver(
                Intent(SmsStatusReceiver.ACTION_SEND_STATUS)
                    .setData(Uri.parse("$SCHEME://send-status/$KIND_SENT")),
                Activity.RESULT_OK,
            )

            assertThat(messages.outcomes).isEmpty()
        }

    @Test
    fun `a broadcast for an unknown kind of report is ignored`() =
        runTest {
            deliver(statusIntent("something-else", partIndex = 0), Activity.RESULT_OK)

            // Neither column: a report this version does not understand is not a
            // reason to guess at `type` or `status`.
            assertThat(messages.outcomes).isEmpty()
        }

    private fun sentIntent(partIndex: Int) = statusIntent(KIND_SENT, partIndex)

    /**
     * A delivery report as the platform fills it in: the raw status-report PDU
     * under `pdu`, which is where the delivered-or-not answer actually lives.
     */
    private fun deliveredIntent(status: Int) =
        statusIntent(KIND_DELIVERED, partIndex = 0)
            .putExtra("pdu", statusReportPdu(status))
            .putExtra("format", "3gpp")

    private fun statusIntent(
        kind: String,
        partIndex: Int,
    ) = Intent(SmsStatusReceiver.ACTION_SEND_STATUS)
        .setData(Uri.parse("$SCHEME://send-status/$kind/$MESSAGE_ID/$partIndex"))

    private fun outgoing() =
        Message(
            id = MESSAGE_ID,
            threadId = 500L,
            address = "+919876500000",
            body = "On my way",
            timestamp = 1_700_000_000_000L,
            box = MessageBox.OUTBOX,
            isRead = true,
        )

    private companion object {
        const val MESSAGE_ID = 42L
        const val SCHEME = "smsorganizer"
        const val KIND_SENT = "sent"
        const val KIND_DELIVERED = "delivered"

        /** `SmsManager.RESULT_ERROR_RADIO_OFF`: airplane mode, which is TC-TX-02. */
        const val RADIO_OFF = 2

        /** TP-Status values from 3GPP TS 23.040 §9.2.3.15, which is what the byte is. */
        const val STATUS_RECEIVED_BY_SME = 0x00

        /** The service centre is still trying; `Telephony.Sms.STATUS_PENDING` is this. */
        const val STATUS_TEMPORARY_ERROR = 0x20

        /** Gave up; `Telephony.Sms.STATUS_FAILED` is this. */
        const val STATUS_PERMANENT_ERROR = 0x40

        /**
         * A GSM SMS-STATUS-REPORT, hand-built because there is no other way to
         * get one: no SMSC, TP-MTI 2, one message reference, the recipient's
         * address, a timestamp, a discharge time, and then the status byte --
         * the only part any of these tests vary.
         */
        const val STATUS_REPORT_PREFIX = "000200" + "0C91198967050000" + "22105081514000" + "22105081514000"

        fun statusReportPdu(status: Int): ByteArray =
            (STATUS_REPORT_PREFIX + "%02X".format(status))
                .chunked(2)
                .map { it.toInt(16).toByte() }
                .toByteArray()
    }
}
