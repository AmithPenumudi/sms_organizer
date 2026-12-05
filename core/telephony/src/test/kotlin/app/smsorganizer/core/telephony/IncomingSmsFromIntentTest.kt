package app.smsorganizer.core.telephony

import android.content.Intent
import android.provider.Telephony
import android.telephony.SubscriptionManager
import app.smsorganizer.core.model.Message
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Turning an `SMS_DELIVER` intent into an [app.smsorganizer.core.model.IncomingSms].
 *
 * These are real GSM PDUs, decoded by the framework's own decoder -- Robolectric
 * has no shadow for `SmsMessage`, so `getMessagesFromIntent` does the real work
 * (see [Pdu]). That matters most for multipart: joining the parts is the part of
 * this step most likely to be subtly wrong, and a fake that handed over ready
 * strings would not test it at all.
 */
@RunWith(RobolectricTestRunner::class)
class IncomingSmsFromIntentTest {
    private fun deliverIntent(vararg pdus: ByteArray) =
        Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION)
            .putExtra("pdus", pdus.map { it as Any }.toTypedArray())
            .putExtra("format", "3gpp")

    @Test
    fun `a message that arrives whole carries its sender, body and both timestamps`() {
        val intent = deliverIntent(Pdu.deliver("+919876500000", "On my way"))

        val sms = IncomingSmsFromIntent.parse(intent, receivedAt = RECEIVED_AT)

        assertThat(sms).isNotNull()
        val parsed = requireNotNull(sms)
        assertThat(parsed.address).isEqualTo("+919876500000")
        assertThat(parsed.body).isEqualTo("On my way")
        assertThat(parsed.sentAt).isEqualTo(Pdu.DEFAULT_SENT_AT)
        assertThat(parsed.receivedAt).isEqualTo(RECEIVED_AT)
    }

    @Test
    fun `a DLT header survives as the sender it arrived as`() {
        // The Indian case, and the reason `address` is never normalised: the
        // classifier is specified against this raw form (docs/05 §2).
        val intent = deliverIntent(Pdu.deliver("AX-HDFCBK-T", "Rs.500 debited from a/c XX1234"))

        val sms = requireNotNull(IncomingSmsFromIntent.parse(intent, RECEIVED_AT))

        assertThat(sms.address).isEqualTo("AX-HDFCBK-T")
        assertThat(sms.body).isEqualTo("Rs.500 debited from a/c XX1234")
    }

    @Test
    fun `a multipart message becomes one body, in order`() {
        val intent =
            deliverIntent(
                Pdu.deliver("+919876500000", "Part one. ", concatenation = Triple(7, 2, 1)),
                Pdu.deliver("+919876500000", "Part two.", concatenation = Triple(7, 2, 2)),
            )

        val sms = requireNotNull(IncomingSmsFromIntent.parse(intent, RECEIVED_AT))

        // Nothing downstream knows an SMS can arrive in pieces (docs/02 §4.1),
        // so the join has to happen here or not at all.
        assertThat(sms.body).isEqualTo("Part one. Part two.")
    }

    @Test
    fun `a multipart message is timestamped by its first part`() {
        val laterSentAt = Pdu.DEFAULT_SENT_AT + 30_000L
        val intent =
            deliverIntent(
                Pdu.deliver("+919876500000", "First ", concatenation = Triple(7, 2, 1)),
                Pdu.deliver("+919876500000", "second", laterSentAt, concatenation = Triple(7, 2, 2)),
            )

        val sms = requireNotNull(IncomingSmsFromIntent.parse(intent, RECEIVED_AT))

        // One message, so one timestamp, and the one the sender started with.
        // Taking the last part's would move a long message later than a short
        // one sent after it, and the inbox is sorted on this.
        assertThat(sms.sentAt).isEqualTo(Pdu.DEFAULT_SENT_AT)
    }

    @Test
    fun `a three-part message is joined whole`() {
        val intent =
            deliverIntent(
                Pdu.deliver("+919876500000", "a".repeat(140), concatenation = Triple(9, 3, 1)),
                Pdu.deliver("+919876500000", "b".repeat(140), concatenation = Triple(9, 3, 2)),
                Pdu.deliver("+919876500000", "c".repeat(20), concatenation = Triple(9, 3, 3)),
            )

        val sms = requireNotNull(IncomingSmsFromIntent.parse(intent, RECEIVED_AT))

        assertThat(sms.body).hasLength(300)
        assertThat(sms.body).isEqualTo("a".repeat(140) + "b".repeat(140) + "c".repeat(20))
    }

    @Test
    fun `the SIM that received it is carried, from the modern extra`() {
        val intent =
            deliverIntent(Pdu.deliver("+919876500000", "On my way"))
                .putExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, 3)

        val sms = requireNotNull(IncomingSmsFromIntent.parse(intent, RECEIVED_AT))

        assertThat(sms.subscriptionId).isEqualTo(3)
    }

    @Test
    fun `the SIM is also read from the older extra some devices still send`() {
        val intent =
            deliverIntent(Pdu.deliver("+919876500000", "On my way"))
                .putExtra("subscription", 5)

        val sms = requireNotNull(IncomingSmsFromIntent.parse(intent, RECEIVED_AT))

        // FR-M4 is dual SIM everywhere. The documented extra arrived in API 22
        // and the pre-standard key is still what some OEM builds put on this
        // broadcast, so both are read rather than assuming one.
        assertThat(sms.subscriptionId).isEqualTo(5)
    }

    @Test
    fun `a single-SIM phone sends no subscription and that is not an error`() {
        val intent = deliverIntent(Pdu.deliver("+919876500000", "On my way"))

        val sms = requireNotNull(IncomingSmsFromIntent.parse(intent, RECEIVED_AT))

        assertThat(sms.subscriptionId).isEqualTo(Message.UNKNOWN_SUBSCRIPTION)
    }

    @Test
    fun `an intent with no PDUs yields nothing rather than an empty message`() {
        val intent = Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION)

        // Storing an empty message would put a blank row in the user's inbox,
        // which is worse than dropping a broadcast that carried nothing.
        assertThat(IncomingSmsFromIntent.parse(intent, RECEIVED_AT)).isNull()
    }

    private companion object {
        /** Our clock, deliberately not the sender's. */
        const val RECEIVED_AT = 1_796_117_420_000L
    }
}
