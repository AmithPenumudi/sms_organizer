package app.smsorganizer.core.data

import android.util.Xml
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.time.ZoneId

/**
 * The XML the export writes (FR-B1, step 2.7a, ADR-0005), read back with a real XML parser, because "it looks right" is
 * not the test: another app has to be able to parse this. Every message here is synthetic (CLAUDE.md).
 */
@RunWith(RobolectricTestRunner::class)
class SmsBackupXmlWriterTest {
    private val utc = ZoneId.of("UTC")

    @Suppress("LongParameterList")
    private fun message(
        id: Long = 1,
        body: String = "hello",
        box: MessageBox = MessageBox.INBOX,
        address: String = "+919876500000",
        read: Boolean = true,
        sentAt: Long? = null,
        sub: Int = -1,
        date: Long = 1_797_238_800_000L,
    ) = Message(id, 1, address, body, date, sentAt = sentAt, box = box, isRead = read, subscriptionId = sub)

    private data class Parsed(
        val root: Map<String, String>,
        val sms: List<Map<String, String>>,
    )

    private fun write(
        count: Int,
        vararg messages: Message,
        out: ByteArrayOutputStream = ByteArrayOutputStream(),
    ): Triple<ByteArray, SmsBackupXmlWriter, List<Boolean>> {
        val writer = SmsBackupXmlWriter(out, count, BACKUP_DATE, utc)
        val results = messages.map { writer.write(it) }
        writer.finish()
        return Triple(out.toByteArray(), writer, results)
    }

    private fun parse(bytes: ByteArray): Parsed {
        val parser = Xml.newPullParser()
        parser.setInput(ByteArrayInputStream(bytes), "UTF-8")
        var root = emptyMap<String, String>()
        val sms = mutableListOf<Map<String, String>>()
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG) continue
            val attributes =
                (0 until parser.attributeCount).associate {
                    parser.getAttributeName(it) to
                        parser.getAttributeValue(it)
                }
            if (parser.name == "smses") {
                root = attributes
            } else if (parser.name == "sms") {
                sms += attributes
            }
        }
        return Parsed(root, sms)
    }

    @Test
    fun `the document says how many messages to expect, when it was made, and that it is a full backup`() {
        val (bytes, _, _) = write(2, message(1), message(2))

        val root = parse(bytes).root
        assertThat(root["count"]).isEqualTo("2")
        assertThat(root["backup_date"]).isEqualTo(BACKUP_DATE.toString())
        assertThat(root["type"]).isEqualTo("full")
        assertThat(root["backup_set"]).isNotEmpty()
    }

    @Test
    fun `a message carries the attributes a reader of this format looks for`() {
        val (bytes, _, _) = write(1, message(body = "On my way", sentAt = 1_797_238_700_000L, sub = 3, read = false))

        val sms = parse(bytes).sms.single()
        assertThat(sms["address"]).isEqualTo("+919876500000")
        assertThat(sms["date"]).isEqualTo("1797238800000")
        assertThat(sms["type"]).isEqualTo("1")
        assertThat(sms["body"]).isEqualTo("On my way")
        assertThat(sms["read"]).isEqualTo("0")
        assertThat(sms["date_sent"]).isEqualTo("1797238700000")
        assertThat(sms["sub_id"]).isEqualTo("3")
        assertThat(sms["protocol"]).isEqualTo("0")
        assertThat(sms["contact_name"]).isEqualTo("(Unknown)")
        assertThat(sms["readable_date"]).isEqualTo("Dec 14, 2026 9:00:00 AM")
        for (placeholder in listOf(
            "subject",
            "toa",
            "sc_toa",
            "service_center",
        )) {
            assertThat(sms[placeholder]).isEqualTo("null")
        }
        assertThat(sms["status"]).isEqualTo("-1")
        assertThat(sms["locked"]).isEqualTo("0")
    }

    @Test
    fun `a message with no sent time says zero, as the provider does`() {
        val (bytes, _, _) = write(1, message(sentAt = null))

        assertThat(parse(bytes).sms.single()["date_sent"]).isEqualTo("0")
    }

    @Test
    fun `every box is the provider's own type number`() {
        val boxes =
            mapOf(
                MessageBox.INBOX to "1",
                MessageBox.SENT to "2",
                MessageBox.DRAFT to "3",
                MessageBox.OUTBOX to "4",
                MessageBox.FAILED to "5",
                MessageBox.QUEUED to "6",
            )
        val (bytes, _, _) = write(6, *boxes.keys.map { message(box = it) }.toTypedArray())

        assertThat(parse(bytes).sms.map { it["type"] }).containsExactlyElementsIn(boxes.values).inOrder()
    }

    @Test
    fun `a message in a box this version does not know is not written, and the writer says so`() {
        val (bytes, _, results) = write(2, message(1), message(2, box = MessageBox.UNKNOWN))

        assertThat(results).containsExactly(true, false).inOrder()
        assertThat(parse(bytes).sms).hasSize(1)
    }

    // ---- escaping: what an SMS can contain and an XML attribute cannot say plainly ----

    @Test
    fun `markup characters, quotes and ampersands in a body come back exactly`() {
        val body = """a < b && c > d, "quoted" and 'single' &amp; <tag attr="x"/>"""
        val (bytes, _, _) = write(1, message(body = body))

        assertThat(parse(bytes).sms.single()["body"]).isEqualTo(body)
    }

    @Test
    fun `newlines, tabs and carriage returns in a body survive, because a message can have them`() {
        val body = "line one\nline two\r\n\tindented"
        val (bytes, _, _) = write(1, message(body = body))

        assertThat(parse(bytes).sms.single()["body"]).isEqualTo(body)
    }

    @Test
    fun `emoji and other languages come back exactly`() {
        val body = "Happy birthday 🎂🎉 नमस्ते こんにちは"
        val (bytes, _, _) = write(1, message(body = body, address = "AX-HDFCBK-T"))

        val sms = parse(bytes).sms.single()
        assertThat(sms["body"]).isEqualTo(body)
        assertThat(sms["address"]).isEqualTo("AX-HDFCBK-T")
    }

    @Test
    fun `a control character is replaced and counted, and the file is still a file`() {
        val (bytes, writer, _) = write(2, message(1, body = "bell\u0007here"), message(2, body = "fine"))

        val sms = parse(bytes).sms
        assertThat(sms[0]["body"]).isEqualTo("bell�here")
        assertThat(sms[1]["body"]).isEqualTo("fine")
        assertThat(writer.sanitised).isEqualTo(1)
    }

    @Test
    fun `a lone surrogate is replaced, a pair is not`() {
        val (bytes, writer, _) = write(2, message(1, body = "bad \uD83C end"), message(2, body = "good 🎂 end"))

        val sms = parse(bytes).sms
        assertThat(sms[0]["body"]).isEqualTo("bad � end")
        assertThat(sms[1]["body"]).isEqualTo("good 🎂 end")
        assertThat(writer.sanitised).isEqualTo(1)
    }

    @Test
    fun `a message with several bad characters is counted once`() {
        val (_, writer, _) = write(1, message(body = "\u0001\u0002\u0003", address = "\u0004"))

        assertThat(writer.sanitised).isEqualTo(1)
    }

    @Test
    fun `an ordinary export replaces nothing`() {
        val (_, writer, _) = write(1, message(body = "plain text, 🎂 and a\nnewline"))

        assertThat(writer.sanitised).isEqualTo(0)
    }

    @Test
    fun `an empty export is a well-formed document with a count of zero`() {
        val (bytes, _, _) = write(0)

        val parsed = parse(bytes)
        assertThat(parsed.root["count"]).isEqualTo("0")
        assertThat(parsed.sms).isEmpty()
    }

    // ---- streaming ----

    /** The writer must be putting bytes out as it goes, not holding the document until the end. */
    @Test
    fun `bytes reach the stream while messages are still being written`() {
        var atTenThousand = -1
        val sink =
            object : OutputStream() {
                var bytes = 0

                override fun write(b: Int) {
                    bytes++
                }

                override fun write(
                    b: ByteArray,
                    off: Int,
                    len: Int,
                ) {
                    bytes += len
                }
            }
        val writer = SmsBackupXmlWriter(sink, 10_000, BACKUP_DATE, utc)
        repeat(10_000) { i ->
            writer.write(message(id = i.toLong(), body = "synthetic message number $i"))
            if (i == 4_999) atTenThousand = sink.bytes
        }
        val beforeFinish = sink.bytes
        writer.finish()

        // Half way through, a good part of the half is already out; the end adds only the closing tag.
        assertThat(atTenThousand).isGreaterThan(300_000)
        assertThat(sink.bytes - beforeFinish).isLessThan(10_000)
    }

    @Test
    fun `ten thousand messages are written and read back as ten thousand`() {
        val out = ByteArrayOutputStream()
        val writer = SmsBackupXmlWriter(out, 10_000, BACKUP_DATE, utc)
        repeat(10_000) {
            writer.write(
                message(
                    id = it.toLong(),
                    body = "synthetic message number $it",
                    date =
                        1_000L + it,
                ),
            )
        }
        writer.finish()

        val parsed = parse(out.toByteArray())
        assertThat(parsed.sms).hasSize(10_000)
        assertThat(parsed.sms.first()["body"]).isEqualTo("synthetic message number 0")
        assertThat(parsed.sms.last()["body"]).isEqualTo("synthetic message number 9999")
    }

    // ---- the replacement rule on its own ----

    @Test
    fun `xml safe text is returned as it came, not as a copy that differs`() {
        val (text, replaced) = xmlSafe("tab\there, newline\nhere, ok é �")

        assertThat(replaced).isFalse()
        assertThat(text).isEqualTo("tab\there, newline\nhere, ok é �")
    }

    @Test
    fun `the characters that are not allowed are exactly the ones xml 1 0 forbids`() {
        val forbidden = (0x0..0x8) + 0xB + 0xC + (0xE..0x1F) + 0xFFFE + 0xFFFF
        for (code in forbidden) assertThat(xmlSafe(code.toChar().toString()).second).isTrue()
        val allowed = listOf(0x9, 0xA, 0xD, 0x20, 0x7F, 0xD7FF, 0xE000, 0xFFFD)
        for (code in allowed) assertThat(xmlSafe(code.toChar().toString()).second).isFalse()
    }

    private companion object {
        const val BACKUP_DATE = 1_797_238_900_000L
    }
}
