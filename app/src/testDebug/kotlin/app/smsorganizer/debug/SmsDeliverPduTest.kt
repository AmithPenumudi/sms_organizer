package app.smsorganizer.debug

import android.content.Intent
import android.provider.Telephony
import app.smsorganizer.core.model.Message
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The PDU builder against **the platform's own parser** (step 2.8g, ADR-0035, TC-SIM-01..): Robolectric has no shadow
 * for
 * `SmsMessage`, so `getMessagesFromIntent` runs the framework's decoder, the same code the receiver uses. A round trip
 * through it
 * is the strongest check available **and still says nothing about what a real carrier puts in a real PDU**: the builder
 * makes only
 * the shapes its author thought of, so a green test here is not "Indian SMS is covered". Every sender and body is
 * invented.
 */
@RunWith(RobolectricTestRunner::class)
class SmsDeliverPduTest {
    private fun decode(message: SmsDeliverPdu.Message) =
        Telephony.Sms.Intents.getMessagesFromIntent(
            Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION)
                .putExtra("pdus", message.parts.map { it as Any }.toTypedArray())
                .putExtra("format", "3gpp"),
        )!!

    private fun roundTrip(
        sender: String,
        body: String,
    ): Pair<String, String> {
        val parts = decode(SmsDeliverPdu.build(sender, body, SENT_AT))
        return parts.first().displayOriginatingAddress to parts.joinToString("") { it.displayMessageBody }
    }

    // ---- TC-SIM-01: the sender, in each of its shapes ----

    @Test
    fun `a DLT header comes out as it went in`() {
        assertThat(roundTrip("AX-HDFCBK-T", "Rs.500 debited").first).isEqualTo("AX-HDFCBK-T")
        assertThat(roundTrip("VM-AIRTEL", "hello").first).isEqualTo("VM-AIRTEL")
        assertThat(roundTrip("JD-GOVTIN-G", "hello").first).isEqualTo("JD-GOVTIN-G")
    }

    /**
     * Every length from 1 to 11: the length field is ceil(septets*7/4), and at 7 characters the packed-octets-times-two
     * is wrong.
     */
    @Test
    fun `an alphanumeric sender of every length from 1 to the limit round-trips with no phantom character`() {
        for (length in 1..SmsDeliverPdu.MAX_ALPHANUMERIC_SENDER) {
            val sender = "ABCDEFGHIJK".take(length)

            assertThat(roundTrip(sender, "x").first).isEqualTo(sender)
        }
    }

    @Test
    fun `a number, international or not, round-trips`() {
        assertThat(roundTrip("+919876500000", "hi").first).isEqualTo("+919876500000")
        assertThat(roundTrip("56767", "hi").first).isEqualTo("56767")
        assertThat(roundTrip("9876500000", "hi").first).isEqualTo("9876500000")
        assertThat(roundTrip("+91987650000", "hi").first).isEqualTo("+91987650000") // an odd number of digits
    }

    @Test
    fun `a sender that cannot be encoded is refused, and says why`() {
        for (sender in listOf("", "  ", "ABCDEFGHIJKL", "AX€HDFC", "AX-HDFनK")) {
            val thrown = runCatching { SmsDeliverPdu.build(sender, "x", SENT_AT) }.exceptionOrNull()

            assertThat(thrown).isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    // ---- TC-SIM-02: the body, in each encoding ----

    /** The whole default alphabet, one character per message: a wrong table entry cannot hide in a sentence. */
    @Test
    fun `every character of the default alphabet round-trips on its own`() {
        val table = tableCharacters()
        assertThat(table).hasSize(127) // 128 septets less the escape to the extension table

        for (char in table) {
            val (_, body) = roundTrip("AX-HDFCBK-T", char.toString())

            assertThat(body).isEqualTo(char.toString())
        }
    }

    @Test
    fun `a body in the default alphabet is sent as 7-bit and read back whole`() {
        val message = SmsDeliverPdu.build("AX-HDFCBK-T", "Rs 500 debited from a/c XX1234. Avl bal Rs 10,000", SENT_AT)

        assertThat(message.encoding).isEqualTo(SmsDeliverPdu.Encoding.GSM_7BIT)
        assertThat(message.parts).hasSize(1)
        assertThat(
            decode(message).single().displayMessageBody,
        ).isEqualTo("Rs 500 debited from a/c XX1234. Avl bal Rs 10,000")
    }

    @Test
    fun `one character outside the default alphabet makes the whole body UCS-2, and it reads back`() {
        for (body in listOf("नमस्ते", "Pay ₹500", "ok 😀", "café €5")) {
            val message = SmsDeliverPdu.build("AX-HDFCBK-T", body, SENT_AT)

            assertThat(message.encoding).isEqualTo(SmsDeliverPdu.Encoding.UCS2)
            assertThat(decode(message).single().displayMessageBody).isEqualTo(body)
        }
    }

    /**
     * The escape to the extension table is not a character of the basic alphabet: sent as one it would swallow the
     * next.
     */
    @Test
    fun `the escape character itself is not default-alphabet, so the body goes as UCS-2 and reads back`() {
        val body = "a\u001Bb"

        val message = SmsDeliverPdu.build("AX-HDFCBK-T", body, SENT_AT)

        assertThat(message.encoding).isEqualTo(SmsDeliverPdu.Encoding.UCS2)
        assertThat(decode(message).single().displayMessageBody).isEqualTo(body)
    }

    @Test
    fun `an empty body is refused`() {
        val thrown = runCatching { SmsDeliverPdu.build("AX-HDFCBK-T", "", SENT_AT) }.exceptionOrNull()

        assertThat(thrown).isInstanceOf(IllegalArgumentException::class.java)
    }

    // ---- TC-SIM-03: where one part becomes two, both sides, and the join ----

    @Test
    fun `160 default-alphabet characters are one part and 161 are two`() {
        assertThat(SmsDeliverPdu.build("AX-HDFCBK-T", "a".repeat(160), SENT_AT).parts).hasSize(1)
        val two = SmsDeliverPdu.build("AX-HDFCBK-T", "a".repeat(161), SENT_AT)
        assertThat(two.parts).hasSize(2)
        // 153 + 8 characters, with the fill bit after the header: the join must not lose or invent one.
        assertThat(decode(two).joinToString("") { it.displayMessageBody }).isEqualTo("a".repeat(161))
    }

    @Test
    fun `a concatenated 7-bit body reads back whole at every length across the part boundary`() {
        for (length in listOf(153, 154, 306, 307, 459)) {
            val body = (0 until length).joinToString("") { ((it % 26) + 'a'.code).toChar().toString() }

            val (_, read) = roundTrip("AX-HDFCBK-T", body)

            assertThat(read).isEqualTo(body)
        }
    }

    @Test
    fun `70 UCS-2 characters are one part and 71 are two`() {
        val seventy = "न".repeat(70)
        assertThat(SmsDeliverPdu.build("AX-HDFCBK-T", seventy, SENT_AT).parts).hasSize(1)
        val two = SmsDeliverPdu.build("AX-HDFCBK-T", seventy + "न", SENT_AT)
        assertThat(two.parts).hasSize(2)
        assertThat(decode(two).joinToString("") { it.displayMessageBody }).isEqualTo(seventy + "न")
    }

    /** A pair of surrogates is one character: a part boundary must not fall between them. */
    @Test
    fun `an emoji at the part boundary is not split`() {
        val body = "न".repeat(66) + "😀" + "न".repeat(5)

        val message = SmsDeliverPdu.build("AX-HDFCBK-T", body, SENT_AT)

        assertThat(message.parts).hasSize(2)
        assertThat(decode(message).joinToString("") { it.displayMessageBody }).isEqualTo(body)
    }

    @Test
    fun `a body that would need more parts than the builder makes is refused`() {
        val tooLong = "a".repeat(SmsDeliverPdu.GSM7_CONCATENATED * SmsDeliverPdu.MAX_PARTS + 1)

        val thrown = runCatching { SmsDeliverPdu.build("AX-HDFCBK-T", tooLong, SENT_AT) }.exceptionOrNull()

        assertThat(thrown).isInstanceOf(IllegalArgumentException::class.java)
        assertThat(
            SmsDeliverPdu.build("AX-HDFCBK-T", tooLong.dropLast(1), SENT_AT).parts,
        ).hasSize(SmsDeliverPdu.MAX_PARTS)
    }

    // ---- TC-SIM-03b: what the platform parser forgives and a carrier's does not: asserted on the bytes, against
    // 23.040 ----

    /**
     * An SMS-DELIVER user-data field is at most 140 octets, UDH included: the platform parser does not enforce it, a
     * network does.
     */
    @Test
    fun `no part carries more than 140 octets of user data`() {
        val fixed = 24 // SMSC, first octet, 12-octet address, PID, DCS, 7-octet SCTS, UDL, for "AX-HDFCBK-T"
        for (body in listOf("a".repeat(306), "\u0928".repeat(140), "a".repeat(1_530))) {
            val message = SmsDeliverPdu.build("AX-HDFCBK-T", body, SENT_AT)

            for (part in message.parts) assertThat(part.size - fixed).isAtMost(140)
            // A part that is not the last is full: a part boundary one septet early would not be caught by the bound
            // above.
            assertThat(message.parts.first().size - fixed).isAtLeast(139)
        }
    }

    /**
     * TP-OA of `AX-HDFCBK-T`: 20 useful semi-octets, type 0xD0 (alphanumeric), then the packed septets (23.040
     * 9.1.2.5).
     */
    @Test
    fun `an alphanumeric originator is length 20, type D0, for eleven characters`() {
        val pdu = SmsDeliverPdu.build("AX-HDFCBK-T", "x", SENT_AT).parts.single()

        assertThat(pdu[0].toInt()).isEqualTo(0x00) // zero-length SMSC
        assertThat(pdu[1].toInt() and 0xFF).isEqualTo(0x04) // SMS-DELIVER, no more messages
        assertThat(pdu[2].toInt()).isEqualTo(20)
        assertThat(pdu[3].toInt() and 0xFF).isEqualTo(0xD0)
    }

    /**
     * TP-OA of a number: its digit count, the type, and swapped nibbles with an F filling an odd tail (23.040 9.1.2.3).
     */
    @Test
    fun `a numeric originator has its digit count, type 81 or 91, and an F filling an odd tail`() {
        val national = SmsDeliverPdu.build("12345", "x", SENT_AT).parts.single()
        val international = SmsDeliverPdu.build("+12345", "x", SENT_AT).parts.single()

        assertThat(
            national.slice(2..6).map { it.toInt() and 0xFF },
        ).containsExactly(5, 0x81, 0x21, 0x43, 0xF5).inOrder()
        assertThat(
            international.slice(2..6).map { it.toInt() and 0xFF },
        ).containsExactly(5, 0x91, 0x21, 0x43, 0xF5).inOrder()
    }

    /** Ten parts is the limit and eleven is over it, in numbers and not in terms of the constant that defines it. */
    @Test
    fun `1530 default-alphabet characters are ten parts and 1531 are refused`() {
        assertThat(SmsDeliverPdu.build("AX-HDFCBK-T", "a".repeat(1_530), SENT_AT).parts).hasSize(10)
        val thrown = runCatching { SmsDeliverPdu.build("AX-HDFCBK-T", "a".repeat(1_531), SENT_AT) }.exceptionOrNull()

        assertThat(thrown).isInstanceOf(IllegalArgumentException::class.java)
    }

    // ---- TC-SIM-04: the timestamp ----

    @Test
    fun `the service-centre timestamp comes back to the second, whatever zone the host is in`() {
        val parts = decode(SmsDeliverPdu.build("AX-HDFCBK-T", "x", SENT_AT))

        assertThat(parts.single().timestampMillis).isEqualTo(SENT_AT / 1000 * 1000)
    }

    private fun tableCharacters(): List<Char> {
        val table =
            SmsDeliverPdu::class.java
                .getDeclaredField(
                    "GSM7_TABLE",
                ).also { it.isAccessible = true }
                .get(null) as String
        assertThat(table).hasLength(128)
        return table.filterIndexed { index, _ -> index != 0x1B }.toList()
    }

    private companion object {
        /** 2026-12-01T09:30:15Z. */
        const val SENT_AT = 1_796_117_415_000L
    }
}
