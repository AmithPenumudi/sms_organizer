package app.smsorganizer.core.classifier

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * Unpadded, case-insensitive RFC 4648 base32 of UTF-8 text, decoded **totally**: anything that is not exactly what the
 * encoder
 * would have produced for some text answers null, never an exception (ADR-0030). It exists for one caller, [RbmAgent],
 * which
 * then applies its own whole-host test to the result; **nothing here decides what is an agent**.
 */
internal object Base32Text {
    private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz234567"
    private const val BITS_PER_CHAR = 5
    private const val BITS_PER_BYTE = 8
    private const val BYTE_MASK = 0xFF

    /**
     * The text [encoded] spells, or null. **Canonical or nothing**: the bytes are re-encoded and must give back the
     * input
     * (lower-cased), which in one rule rejects a character outside the alphabet, `=` padding, whitespace, a length no
     * byte
     * count produces and non-zero bits left over at the end. The bytes must then be strict UTF-8.
     */
    fun decode(encoded: String): String? {
        val lower = encoded.lowercase()
        val bytes = if (lower.isEmpty() || lower.any { it !in ALPHABET }) null else bytesOf(lower)
        return bytes
            ?.takeIf { encode(it) == lower }
            ?.let(::utf8OrNull)
    }

    private fun bytesOf(lower: String): ByteArray {
        val out = ArrayList<Byte>(lower.length * BITS_PER_CHAR / BITS_PER_BYTE)
        var buffer = 0
        var bits = 0
        for (char in lower) {
            buffer = (buffer shl BITS_PER_CHAR) or ALPHABET.indexOf(char)
            bits += BITS_PER_CHAR
            if (bits >= BITS_PER_BYTE) {
                bits -= BITS_PER_BYTE
                out += ((buffer shr bits) and BYTE_MASK).toByte()
                buffer = buffer and ((1 shl bits) - 1)
            }
        }
        return out.toByteArray()
    }

    internal fun encode(bytes: ByteArray): String {
        val out = StringBuilder()
        var buffer = 0
        var bits = 0
        for (byte in bytes) {
            buffer = (buffer shl BITS_PER_BYTE) or (byte.toInt() and BYTE_MASK)
            bits += BITS_PER_BYTE
            while (bits >= BITS_PER_CHAR) {
                bits -= BITS_PER_CHAR
                out.append(ALPHABET[(buffer shr bits) and ((1 shl BITS_PER_CHAR) - 1)])
            }
            buffer = buffer and ((1 shl bits) - 1)
        }
        if (bits > 0) out.append(ALPHABET[(buffer shl (BITS_PER_CHAR - bits)) and ((1 shl BITS_PER_CHAR) - 1)])
        return out.toString()
    }

    private fun utf8OrNull(bytes: ByteArray): String? =
        try {
            Charsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            null
        }
}
