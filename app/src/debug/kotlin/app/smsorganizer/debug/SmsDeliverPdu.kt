package app.smsorganizer.debug

import java.util.Calendar
import java.util.TimeZone

/**
 * Builds real GSM `SMS-DELIVER` PDUs (3GPP TS 23.040) for the debug-only injector (step 2.8g, ADR-0035): the bytes a
 * radio hands
 * the platform, so that `Telephony.Sms.Intents.getMessagesFromIntent` -- the same parser a real message goes through --
 * does the
 * parsing.
 *
 * **What it makes, and nothing else:** an alphanumeric originator (an Indian DLT header such as `AX-HDFCBK-T`, type
 * `0xD0`) or a
 * numeric one; a body in the **GSM 7-bit default alphabet** or, when any character is outside it, **UCS-2**; one part,
 * or
 * concatenated parts with an 8-bit-reference UDH. **It does not make** what only a real carrier sends and nobody here
 * has seen:
 * the GSM extension table (`\u20AC`, `[`, `]` and friends go to UCS-2 instead), other TON/NPI values, status reports,
 * class-0 messages, 16-bit concatenation references. A green test over this builder says the app handles these shapes;
 * it says
 * nothing about what a carrier puts in a PDU.
 *
 * **Checked against the platform's own parser, not against itself** (`SmsDeliverPduTest`): every character of the
 * default
 * alphabet round-trips, every alphanumeric sender length from 1 to 11 round-trips, and the part boundaries are asserted
 * on both
 * sides. Every sender and body used anywhere is synthetic (CLAUDE.md).
 */
internal object SmsDeliverPdu {
    enum class Encoding { GSM_7BIT, UCS2 }

    /** The parts of one message, in order, and how its body was encoded. */
    class Message(
        val parts: List<ByteArray>,
        val encoding: Encoding,
    )

    /**
     * Characters of an alphanumeric originator: 7 octets hold 8 septets, and the field is 11 characters long (23.040
     * 9.1.2.5).
     */
    const val MAX_ALPHANUMERIC_SENDER = 11

    /** A single GSM 7-bit message holds 160 septets; each part of a concatenated one holds 153 (the UDH takes 7). */
    const val GSM7_SINGLE = 160
    const val GSM7_CONCATENATED = 153

    /** A single UCS-2 message holds 70 UTF-16 units; each part of a concatenated one holds 67 (the UDH takes 3). */
    const val UCS2_SINGLE = 70
    const val UCS2_CONCATENATED = 67

    /** Parts one message may be split into here: a limit of this builder, not of the standard (which allows 255). */
    const val MAX_PARTS = 10

    /**
     * The default alphabet by septet value; `\u001B` is the escape to the extension table, which is not supported here.
     */
    private const val GSM7_TABLE =
        "@\u00A3\$\u00A5\u00E8\u00E9\u00F9\u00EC\u00F2\u00C7\n\u00D8\u00F8\r\u00C5\u00E5" +
            "\u0394_\u03A6\u0393\u039B\u03A9\u03A0\u03A8\u03A3\u0398\u039E\u001B\u00C6\u00E6\u00DF\u00C9" +
            " !\"#\u00A4%&'()*+,-./" +
            "0123456789:;<=>?" +
            "\u00A1ABCDEFGHIJKLMNO" +
            "PQRSTUVWXYZ\u00C4\u00D6\u00D1\u00DC\u00A7" +
            "\u00BFabcdefghijklmno" +
            "pqrstuvwxyz\u00E4\u00F6\u00F1\u00FC\u00E0"

    private const val ESCAPE = 0x1B
    private const val MTI_DELIVER_NO_MORE = 0x04
    private const val UDHI = 0x40
    private const val DCS_GSM7 = 0x00
    private const val DCS_UCS2 = 0x08
    private const val TYPE_INTERNATIONAL = 0x91
    private const val TYPE_UNKNOWN_NUMERIC = 0x81
    private const val TYPE_ALPHANUMERIC = 0xD0
    private const val MAX_NUMERIC_DIGITS = 20
    private const val UDH_OCTETS = 6
    private val NUMERIC_SENDER = Regex("""\+?[0-9]{1,$MAX_NUMERIC_DIGITS}""")

    /** Whether every character of [text] is in the default alphabet (and so can be sent as GSM 7-bit). */
    fun isGsm7(text: String): Boolean = toSeptets(text) != null

    /**
     * @param sender digits with an optional leading `+`, or an alphanumeric header of at most [MAX_ALPHANUMERIC_SENDER]
     *   characters of the default alphabet.
     * @param reference the 8-bit concatenation reference, used only when the body needs more than one part.
     * @throws IllegalArgumentException for a sender or body this builder cannot encode, naming why.
     */
    fun build(
        sender: String,
        body: String,
        sentAt: Long,
        reference: Int = 0x2A,
    ): Message {
        require(body.isNotEmpty()) { "an SMS body cannot be empty" }
        val address = encodeAddress(sender)
        val timestamp = encodeTimestamp(sentAt)
        val septets = toSeptets(body)
        return if (septets != null) {
            val chunks = chunk(septets.toList(), GSM7_SINGLE, GSM7_CONCATENATED)
            Message(
                chunks.mapIndexed {
                    index,
                    chunk,
                    ->
                    gsm7Part(address, timestamp, chunk, chunks.size, index + 1, reference)
                },
                Encoding.GSM_7BIT,
            )
        } else {
            val chunks = chunkUtf16(body)
            Message(
                chunks.mapIndexed {
                    index,
                    chunk,
                    ->
                    ucs2Part(address, timestamp, chunk, chunks.size, index + 1, reference)
                },
                Encoding.UCS2,
            )
        }
    }

    private fun <T> chunk(
        items: List<T>,
        single: Int,
        concatenated: Int,
    ): List<List<T>> {
        val chunks = if (items.size <= single) listOf(items) else items.chunked(concatenated)
        require(
            chunks.size <= MAX_PARTS,
        ) { "that body needs ${chunks.size} parts; this builder makes at most $MAX_PARTS" }
        return chunks
    }

    /** UTF-16 units, never splitting a surrogate pair across two parts. */
    private fun chunkUtf16(body: String): List<String> {
        if (body.length <= UCS2_SINGLE) return listOf(body)
        val parts = mutableListOf<String>()
        var start = 0
        while (start < body.length) {
            var end = minOf(start + UCS2_CONCATENATED, body.length)
            if (end < body.length && Character.isHighSurrogate(body[end - 1])) end--
            parts += body.substring(start, end)
            start = end
        }
        require(
            parts.size <= MAX_PARTS,
        ) { "that body needs ${parts.size} parts; this builder makes at most $MAX_PARTS" }
        return parts
    }

    private fun gsm7Part(
        address: List<Byte>,
        timestamp: List<Byte>,
        septets: List<Int>,
        total: Int,
        sequence: Int,
        reference: Int,
    ): ByteArray {
        val multipart = total > 1
        val header = if (multipart) udh(reference, total, sequence) else ByteArray(0)
        // The UDH is 6 octets = 48 bits; the text starts on the next septet boundary, so one fill bit follows it
        // (23.040 9.2.3.24).
        val fillBits = if (multipart) 1 else 0
        val packed = packSeptets(septets, startBit = fillBits)
        val userData = header + packed
        // UDL counts septets for GSM 7-bit, and the header's 7 (49 bits rounded up) are among them.
        val userDataLength = if (multipart) 7 + septets.size else septets.size
        return pdu(address, DCS_GSM7, timestamp, multipart, userDataLength, userData)
    }

    private fun ucs2Part(
        address: List<Byte>,
        timestamp: List<Byte>,
        text: String,
        total: Int,
        sequence: Int,
        reference: Int,
    ): ByteArray {
        val multipart = total > 1
        val header = if (multipart) udh(reference, total, sequence) else ByteArray(0)
        val userData = header + text.toByteArray(Charsets.UTF_16BE)
        // UDL counts octets for UCS-2, header included.
        return pdu(address, DCS_UCS2, timestamp, multipart, userData.size, userData)
    }

    private fun pdu(
        address: List<Byte>,
        dcs: Int,
        timestamp: List<Byte>,
        multipart: Boolean,
        userDataLength: Int,
        userData: ByteArray,
    ): ByteArray {
        val out = ArrayList<Byte>()
        out += 0x00 // zero-length SMSC: "whatever the phone would have used"
        out += (MTI_DELIVER_NO_MORE or if (multipart) UDHI else 0).toByte()
        out += address
        out += 0x00 // TP-PID
        out += dcs.toByte()
        out += timestamp
        out += userDataLength.toByte()
        out += userData.toList()
        return out.toByteArray()
    }

    /** UDHL 5, IEI 0 (8-bit concatenation reference), IEDL 3, then reference, total, sequence. */
    private fun udh(
        reference: Int,
        total: Int,
        sequence: Int,
    ): ByteArray =
        byteArrayOf((UDH_OCTETS - 1).toByte(), 0x00, 0x03, reference.toByte(), total.toByte(), sequence.toByte())

    private fun encodeAddress(sender: String): List<Byte> {
        require(sender.isNotBlank()) { "a sender cannot be blank" }
        return if (NUMERIC_SENDER.matches(sender)) {
            val international = sender.startsWith("+")
            val digits = sender.removePrefix("+")
            val type = if (international) TYPE_INTERNATIONAL else TYPE_UNKNOWN_NUMERIC
            listOf(digits.length.toByte(), type.toByte()) + swapNibbles(digits)
        } else {
            require(sender.length <= MAX_ALPHANUMERIC_SENDER) {
                "an alphanumeric sender is at most $MAX_ALPHANUMERIC_SENDER characters"
            }
            val septets =
                requireNotNull(toSeptets(sender)) { "an alphanumeric sender must be in the GSM 7-bit alphabet" }
            // The length field counts useful semi-octets, ceil(septets * 7 / 4), and not the packed octets times two:
            // for 7 characters
            // those are 13 and 14, and the platform would decode a phantom 8th character from the 14.
            val semiOctets = (septets.size * 7 + 3) / 4
            listOf(semiOctets.toByte(), TYPE_ALPHANUMERIC.toByte()) +
                packSeptets(septets.toList(), startBit = 0).toList()
        }
    }

    /** Digits in swapped pairs, with 0xF filling an odd tail. */
    private fun swapNibbles(digits: String): List<Byte> =
        digits.chunked(2).map { pair ->
            val low = pair[0] - '0'
            val high = if (pair.length == 2) pair[1] - '0' else 0x0F
            ((high shl 4) or low).toByte()
        }

    /**
     * TP-SCTS: seven octets of swapped-nibble BCD in UTC, the last the timezone (0), so the decoded value does not
     * depend on the host.
     */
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
        return fields.map { value -> swapNibbles("%02d".format(value)).single() } + 0x00
    }

    /**
     * Septet values of [text], or null when any character is outside the basic default alphabet (the escape included).
     */
    private fun toSeptets(text: String): IntArray? {
        val septets = IntArray(text.length)
        for ((index, char) in text.withIndex()) {
            val value = GSM7_TABLE.indexOf(char)
            if (value < 0 || value == ESCAPE) return null
            septets[index] = value
        }
        return septets
    }

    /**
     * Septets packed into octets starting [startBit] bits in (0, or 1 after a UDH): eight septets share seven octets.
     */
    private fun packSeptets(
        septets: List<Int>,
        startBit: Int,
    ): ByteArray {
        val out = ByteArray((startBit + septets.size * 7 + 7) / 8)
        var bit = startBit
        for (septet in septets) {
            val index = bit / 8
            val shift = bit % 8
            out[index] = (out[index].toInt() or ((septet shl shift) and 0xFF)).toByte()
            if (shift > 1) out[index + 1] = (out[index + 1].toInt() or (septet shr (8 - shift))).toByte()
            bit += 7
        }
        return out
    }
}
