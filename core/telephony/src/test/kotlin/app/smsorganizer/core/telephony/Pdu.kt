package app.smsorganizer.core.telephony

import java.util.Calendar
import java.util.TimeZone

/**
 * Builds real GSM `SMS-DELIVER` PDUs for the tests.
 *
 * Robolectric has no shadow for `SmsMessage`, so `getMessagesFromIntent` runs
 * the framework's own decoder -- which means a test can hand the receiver the
 * same bytes a phone would and the parsing under test is the real parsing. The
 * alternative was to split the platform call out behind an interface and test a
 * fake, which would have proved only that the fake joins strings.
 *
 * Everything here is synthetic (CLAUDE.md): made-up numbers, made-up bodies.
 *
 * Reference: 3GPP TS 23.040 §9.2.2.1 for the PDU, §9.2.3.24.1 for the
 * concatenation header.
 */
internal object Pdu {
    /** 8-bit data, so a test body needs no GSM 7-bit packing to read back. */
    private const val DCS_8BIT = 0x04

    private const val MTI_DELIVER = 0x00
    private const val UDHI = 0x40

    private const val TYPE_INTERNATIONAL = 0x91
    private const val TYPE_ALPHANUMERIC = 0xD0

    /**
     * @param sender `+919876500000` for a number, or a DLT-style header like
     *   `AX-HDFCBK-T`, which arrives alphanumeric-encoded on an Indian network.
     * @param concatenation `(reference, total, sequence)` for one part of a
     *   multipart message, or null for a message that arrives whole.
     */
    fun deliver(
        sender: String,
        body: String,
        sentAt: Long = DEFAULT_SENT_AT,
        concatenation: Triple<Int, Int, Int>? = null,
    ): ByteArray {
        val payload = body.toByteArray(Charsets.ISO_8859_1)
        val header =
            concatenation?.let { (reference, total, sequence) ->
                // UDHL, then IEI 0x00 (8-bit reference), IEDL 3, then the three
                // values that let the platform put the parts back in order.
                byteArrayOf(0x05, 0x00, 0x03, reference.toByte(), total.toByte(), sequence.toByte())
            } ?: ByteArray(0)

        val out = ArrayList<Byte>()
        // Zero-length SMSC, meaning "whatever the phone would have used".
        out += 0x00
        out += (MTI_DELIVER or if (header.isEmpty()) 0x00 else UDHI).toByte()
        out += encodeAddress(sender)
        out += 0x00 // TP-PID
        out += DCS_8BIT.toByte()
        out += encodeTimestamp(sentAt)
        // TP-UDL is in octets for 8-bit data, and counts the header.
        out += (header.size + payload.size).toByte()
        out += header.toList()
        out += payload.toList()
        return out.toByteArray()
    }

    /** The millis the platform decodes [DEFAULT_SENT_AT]-style timestamps back to. */
    fun truncatedToSecond(millis: Long): Long = millis / 1000L * 1000L

    private fun encodeAddress(sender: String): List<Byte> =
        if (sender.startsWith("+")) {
            val digits = sender.drop(1)
            listOf(digits.length.toByte(), TYPE_INTERNATIONAL.toByte()) + swapNibbles(digits)
        } else {
            val packed = pack7Bit(sender)
            // For an alphanumeric address the length field counts semi-octets,
            // not characters: 3GPP TS 23.040 §9.1.2.5.
            listOf((packed.size * 2).toByte(), TYPE_ALPHANUMERIC.toByte()) + packed.toList()
        }

    /** Digits go out in swapped pairs, with 0xF padding an odd tail. */
    private fun swapNibbles(digits: String): List<Byte> =
        digits.chunked(2).map { pair ->
            val low = pair[0] - '0'
            val high = if (pair.length == 2) pair[1] - '0' else 0x0F
            ((high shl 4) or low).toByte()
        }

    /**
     * GSM 7-bit default alphabet, packed into octets: eight septets share seven
     * octets, each one straddling a byte boundary a bit further along. ASCII
     * letters, digits and `-` map to themselves in that alphabet, which is all
     * a DLT header uses.
     */
    private fun pack7Bit(text: String): ByteArray {
        val septets = text.map { it.code and 0x7F }
        val out = ByteArray((septets.size * 7 + 7) / 8)
        var bit = 0
        for (septet in septets) {
            val index = bit / 8
            val shift = bit % 8
            out[index] = (out[index].toInt() or ((septet shl shift) and 0xFF)).toByte()
            // A septet that crosses into the next octet leaves its high bits there.
            if (shift > 1) {
                out[index + 1] = (out[index + 1].toInt() or (septet shr (8 - shift))).toByte()
            }
            bit += 7
        }
        return out
    }

    /** TP-SCTS: seven octets of swapped-nibble BCD, last one the timezone. */
    private fun encodeTimestamp(millis: Long): List<Byte> {
        val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = millis }
        val fields =
            listOf(
                calendar.get(Calendar.YEAR) % 100,
                calendar.get(Calendar.MONTH) + 1,
                calendar.get(Calendar.DAY_OF_MONTH),
                calendar.get(Calendar.HOUR_OF_DAY),
                calendar.get(Calendar.MINUTE),
                calendar.get(Calendar.SECOND),
            )
        // Timezone 0, so the decoded value does not depend on where the test runs.
        return fields.map { value -> swapNibbles("%02d".format(value)).single() } + 0x00
    }

    /** 2026-12-01T09:30:15Z, fixed so a timestamp assertion is not a clock read. */
    const val DEFAULT_SENT_AT = 1_796_117_415_000L
}
