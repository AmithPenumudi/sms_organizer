package app.smsorganizer.core.telephony

/**
 * A cursor over the bytes of a WAP push, reading the primitives the MMS
 * encapsulation is built out of (WAP-230-WSP §8.4.2.1).
 *
 * Nothing here knows what an MMS is. It knows that a value's length is decided
 * by the byte it starts with, which is the one rule the whole format rests on:
 *
 * | First byte | What it is |
 * |---|---|
 * | 0x80..0xFF | A short integer -- the value is the low seven bits, and it is one byte long |
 * | 0x20..0x7F | Text, running to the next NUL |
 * | 0x1F | A length that did not fit in a byte: a uintvar follows, then that many octets |
 * | 0x00..0x1E | The length itself, then that many octets |
 *
 * That table is why an unknown header can be stepped over without knowing what
 * it means ([skipValue]), which matters because carriers add headers and this
 * app must not drop a message over one it has never seen.
 *
 * Every read is bounds-checked and throws [MalformedPduException] rather than
 * returning a wrong answer: the caller turns that into "this broadcast was not
 * something we could read", which is a log line and nothing else.
 */
@Suppress("TooManyFunctions")
internal class WspReader(
    private val bytes: ByteArray,
) {
    var position: Int = 0
        private set

    val hasMore: Boolean get() = position < bytes.size

    /** How long the whole PDU is, for a value that runs to the end of it. */
    val size: Int get() = bytes.size

    /** The next byte without consuming it. */
    fun peek(): Int = byteAt(position)

    fun readUint8(): Int = byteAt(position).also { position++ }

    /**
     * Uintvar: seven bits per octet, most significant first, the high bit set
     * on every octet but the last. Five octets at most, which is where a
     * 32-bit length stops fitting.
     */
    fun readUintvar(): Long {
        var value = 0L
        repeat(MAX_UINTVAR_OCTETS) {
            val octet = readUint8()
            value = (value shl UINTVAR_BITS) or (octet and UINTVAR_MASK).toLong()
            if (octet and CONTINUE_BIT == 0) return value
        }
        throw MalformedPduException("uintvar longer than $MAX_UINTVAR_OCTETS octets")
    }

    /** Value-length: a short length, or the quote octet and then a uintvar. */
    fun readValueLength(): Long =
        when (val first = readUint8()) {
            LENGTH_QUOTE -> readUintvar()
            in 0..SHORT_LENGTH_MAX -> first.toLong()
            else -> throw MalformedPduException("value-length starts with $first")
        }

    /** The low seven bits of an octet that has its high bit set. */
    fun readShortInteger(): Int {
        val octet = readUint8()
        if (octet and HIGH_BIT == 0) throw MalformedPduException("short-integer without its high bit")
        return octet and SHORT_INTEGER_MASK
    }

    /** Long-integer: a count of octets, then that many, most significant first. */
    fun readLongInteger(): Long {
        val length = readUint8()
        if (length > SHORT_LENGTH_MAX) throw MalformedPduException("long-integer of $length octets")
        var value = 0L
        repeat(length) { value = (value shl Byte.SIZE_BITS) or readUint8().toLong() }
        return value
    }

    /** Either of the two, whichever this value turns out to be. */
    fun readIntegerValue(): Long = if (peek() and HIGH_BIT != 0) readShortInteger().toLong() else readLongInteger()

    /**
     * Text-string: ASCII to the next NUL. A string whose first character has
     * the high bit set is prefixed with 0x7F so that it cannot be mistaken for
     * a field code; that octet is not part of the text.
     */
    fun readTextString(): String {
        if (hasMore && peek() == QUOTE) position++
        val start = position
        while (hasMore && byteAt(position) != END_OF_STRING) position++
        if (!hasMore) throw MalformedPduException("text-string with no terminator")
        val text = String(bytes, start, position - start, Charsets.ISO_8859_1)
        position++
        return text
    }

    /**
     * Encoded-string-value: a text-string, or a length, the character set the
     * sender used, and the text in it. Anything that is not ASCII -- a Hindi
     * subject, an emoji -- arrives the second way.
     */
    fun readEncodedStringValue(): String {
        if (peek() >= TEXT_MIN) return readTextString()

        val length = readValueLength().toInt()
        val end = position + length
        if (end > bytes.size) throw MalformedPduException("encoded-string runs past the end")
        val charset = readIntegerValue()
        val text = readTextString()
        // Trust the declared length over the NUL: a length that disagrees is a
        // malformed PDU, and reading on from the wrong place would turn the
        // rest of the message into nonsense rather than stopping.
        position = end
        return charsetForMib(charset)?.let { String(text.toByteArray(Charsets.ISO_8859_1), it) } ?: text
    }

    /**
     * Step over a value without understanding it, by the table above. Used for
     * every header this app does not read, so that an unfamiliar one costs the
     * message nothing.
     */
    fun skipValue() {
        when {
            peek() and HIGH_BIT != 0 -> {
                position++
            }

            peek() >= TEXT_MIN -> {
                readTextString()
            }

            else -> {
                val length = readValueLength()
                skip(length.toInt())
            }
        }
    }

    /** The next [count] bytes, copied out: a part's data, as it arrived. */
    fun readBytes(count: Int): ByteArray {
        if (count < 0 || position + count > bytes.size) {
            throw MalformedPduException("read of $count bytes past the end")
        }
        return bytes.copyOfRange(position, position + count).also { position += count }
    }

    /**
     * Jump to [offset]. Used after a part's headers, whose declared length is
     * the only trustworthy end: a header this app does not know may be longer
     * than reading it would suggest.
     */
    fun seekTo(offset: Int) {
        if (offset < 0 || offset > bytes.size) throw MalformedPduException("seek to $offset outside the PDU")
        position = offset
    }

    fun skip(count: Int) {
        if (count < 0 || position + count > bytes.size) {
            throw MalformedPduException("skip of $count past the end")
        }
        position += count
    }

    private fun byteAt(index: Int): Int {
        if (index >= bytes.size) throw MalformedPduException("read past the end of the PDU")
        return bytes[index].toInt() and BYTE_MASK
    }

    /**
     * IANA MIBenum to a charset, for the handful a phone actually sends. An
     * unknown one falls back to the bytes as they came, which is right for the
     * ASCII subset every one of them shares.
     */
    private companion object {
        const val BYTE_MASK = 0xFF
        const val HIGH_BIT = 0x80
        const val SHORT_INTEGER_MASK = 0x7F
        const val QUOTE = 0x7F
        const val END_OF_STRING = 0x00
        const val TEXT_MIN = 0x20
        const val SHORT_LENGTH_MAX = 30
        const val LENGTH_QUOTE = 31
        const val CONTINUE_BIT = 0x80
        const val UINTVAR_BITS = 7
        const val UINTVAR_MASK = 0x7F
        const val MAX_UINTVAR_OCTETS = 5
    }
}

/**
 * IANA MIBenum to a charset, for the handful a phone actually sends. An
 * unknown one falls back to the bytes as they came, which is right for the
 * ASCII subset every one of them shares.
 */
internal fun charsetForMib(mib: Long): java.nio.charset.Charset? =
    when (mib.toInt()) {
        CHARSET_UTF_8 -> Charsets.UTF_8
        CHARSET_UTF_16, CHARSET_UTF_16BE -> Charsets.UTF_16BE
        CHARSET_ISO_8859_1, CHARSET_US_ASCII -> Charsets.ISO_8859_1
        else -> null
    }

private const val CHARSET_US_ASCII = 3
private const val CHARSET_ISO_8859_1 = 4
private const val CHARSET_UTF_8 = 106
private const val CHARSET_UTF_16BE = 1013
private const val CHARSET_UTF_16 = 1015

/** A PDU that could not be read. Never leaves this module (`MmsNotificationParser`). */
internal class MalformedPduException(
    message: String,
) : Exception(message)
