package app.smsorganizer.core.telephony

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * The WSP primitives, on their own.
 *
 * The two PDU parsers exercise these through whole messages, which is how they
 * are used -- but a few shapes the spec defines never turn up in an MMS header
 * an Indian carrier sends (a quoted text-string, a five-octet length), and the
 * reader still has to get them right or refuse them. Those are here.
 *
 * Reference: WAP-230-WSP §8.4.2.1 (the primitive types) and §8.4.1.2 (uintvar).
 */
class WspReaderTest {
    private fun reader(vararg bytes: Int) = WspReader(bytes.map { it.toByte() }.toByteArray())

    @Test
    fun `a text-string drops the quote octet that let it start high`() {
        // 0x7F says "the text begins with a byte that would look like a field
        // code"; it is not part of the text.
        val text = reader(0x7F, 0xE9, 0x78, 0x00).readTextString()

        assertThat(text).isEqualTo("éx")
    }

    @Test
    fun `a text-string with no terminator is refused`() {
        assertThrows(MalformedPduException::class.java) { reader(0x61, 0x62).readTextString() }
    }

    @Test
    fun `a short-integer without its high bit is refused`() {
        assertThrows(MalformedPduException::class.java) { reader(0x12).readShortInteger() }
    }

    @Test
    fun `a short-integer is its low seven bits`() {
        assertThat(reader(0x92).readShortInteger()).isEqualTo(0x12)
    }

    @Test
    fun `a long-integer is its octets, most significant first`() {
        assertThat(reader(0x03, 0x01, 0x00, 0x00).readLongInteger()).isEqualTo(65_536L)
    }

    @Test
    fun `a long-integer declaring more octets than the spec allows is refused`() {
        // The count is a Short-length, so 30 octets is the most it can mean.
        // The bytes are there to read: a reader that read them anyway would
        // shift the high ones out of a Long and carry on from the wrong place.
        val thirtyOne = ByteArray(32).also { it[0] = 0x1F }

        assertThrows(MalformedPduException::class.java) { WspReader(thirtyOne).readLongInteger() }
    }

    @Test
    fun `a value-length beginning with a high octet is refused`() {
        // 0x80 is neither a short length nor the length-quote: a PDU that puts
        // one where a length belongs has lost its place.
        assertThrows(MalformedPduException::class.java) { reader(0x80, 0x00).readValueLength() }
    }

    @Test
    fun `a value-length longer than thirty is written after the quote octet`() {
        assertThat(reader(0x1F, 0x81, 0x00).readValueLength()).isEqualTo(128L)
    }

    @Test
    fun `a uintvar carries seven bits an octet`() {
        assertThat(reader(0x81, 0x00).readUintvar()).isEqualTo(128L)
        assertThat(reader(0xFF, 0xFF, 0x7F).readUintvar()).isEqualTo(2_097_151L)
    }

    @Test
    fun `a uintvar that never ends is refused`() {
        // Five octets is 35 bits, past anything a length can mean; a sixth
        // means the bytes are not a uintvar at all.
        assertThrows(MalformedPduException::class.java) {
            reader(0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x00).readUintvar()
        }
    }

    @Test
    fun `reading past the end is refused rather than returning a byte`() {
        assertThrows(MalformedPduException::class.java) {
            reader(0x01).let {
                it.readUint8()
                it.readUint8()
            }
        }
    }
}
