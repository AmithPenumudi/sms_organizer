package app.smsorganizer.core.data

import android.util.Xml
import app.smsorganizer.core.model.ExportableMms
import app.smsorganizer.core.model.ExportablePart
import app.smsorganizer.core.model.MmsAddress
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.ZoneId
import java.util.Base64

/**
 * The `<mms>` element the export writes (step 2.7d, ADR-0028), read back with a real XML parser. Every message here is
 * synthetic (CLAUDE.md).
 */
@RunWith(RobolectricTestRunner::class)
class SmsBackupXmlWriterMmsTest {
    private class Doc(
        val mms: List<Map<String, String>>,
        val parts: List<Map<String, String>>,
        val addrs: List<Map<String, String>>,
        val root: Map<String, String>,
    )

    @Suppress("LongParameterList")
    private fun message(
        parts: List<ExportablePart>,
        box: Int = 1,
        messageId: String? = "m-1",
        addresses: List<MmsAddress> = listOf(MmsAddress("+919876500000", 137, 106)),
        subject: String? = null,
        dateSent: Long? = null,
    ) = ExportableMms(
        id = 1,
        date = 1_797_238_800_000L,
        dateSent = dateSent,
        box = box,
        messageId = messageId,
        contentType = "application/vnd.wap.multipart.related",
        messageType = 132,
        isRead = true,
        isSeen = false,
        subscriptionId = 2,
        subject = subject,
        addresses = addresses,
        parts = parts,
    )

    private fun text(
        id: Long,
        words: String,
    ) = ExportablePart(id, 0, "text/plain", "text_0.txt", null, "<text_0>", 106, words)

    private fun photo(id: Long) = ExportablePart(id, 1, "image/jpeg", "p.jpg", "p.jpg", "<p>", 0, null)

    private fun write(
        mms: ExportableMms,
        data: Map<Long, ByteArray> = emptyMap(),
    ): Triple<Doc, SmsBackupXmlWriter, Boolean> {
        val out = ByteArrayOutputStream()
        val writer = SmsBackupXmlWriter(out, 1, 0L, ZoneId.of("UTC"))
        val accepted = writer.writeMms(mms, data)
        writer.finish()
        return Triple(parse(out.toByteArray()), writer, accepted)
    }

    private fun parse(bytes: ByteArray): Doc {
        val parser = Xml.newPullParser().apply { setInput(ByteArrayInputStream(bytes), "UTF-8") }
        val mms = mutableListOf<Map<String, String>>()
        val parts = mutableListOf<Map<String, String>>()
        val addrs = mutableListOf<Map<String, String>>()
        var root = emptyMap<String, String>()
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG) continue
            val attrs =
                (0 until parser.attributeCount).associate {
                    parser.getAttributeName(it) to
                        parser.getAttributeValue(it)
                }
            when (parser.name) {
                "smses" -> root = attrs
                "mms" -> mms += attrs
                "part" -> parts += attrs
                "addr" -> addrs += attrs
            }
        }
        return Doc(mms, parts, addrs, root)
    }

    @Test
    fun `a message is an mms element with its box, ids, dates, read state and sim`() {
        val (doc, _, accepted) = write(message(listOf(text(1, "hi")), dateSent = 1_797_238_700_000L, subject = "trip"))

        val mms = doc.mms.single()
        assertThat(accepted).isTrue()
        assertThat(mms["date"]).isEqualTo("1797238800000")
        assertThat(mms["date_sent"]).isEqualTo("1797238700000")
        assertThat(mms["msg_box"]).isEqualTo("1")
        assertThat(mms["m_id"]).isEqualTo("m-1")
        assertThat(mms["m_type"]).isEqualTo("132")
        assertThat(mms["ct_t"]).isEqualTo("application/vnd.wap.multipart.related")
        assertThat(mms["read"]).isEqualTo("1")
        assertThat(mms["seen"]).isEqualTo("0")
        assertThat(mms["sub"]).isEqualTo("trip")
        assertThat(mms["sub_id"]).isEqualTo("2")
        assertThat(mms["readable_date"]).isNotEmpty()
    }

    @Test
    fun `an absent id, subject and date sent are written the way the format writes an absent one`() {
        val (doc, _, _) = write(message(listOf(text(1, "hi")), messageId = null))

        val mms = doc.mms.single()
        assertThat(mms["m_id"]).isEqualTo("null")
        assertThat(mms["sub"]).isEqualTo("null")
        assertThat(mms["date_sent"]).isEqualTo("0")
    }

    @Test
    fun `every participant is in the address attribute joined by a tilde, and each has an addr element`() {
        val addresses =
            listOf(
                MmsAddress("+919876500000", 137, 106),
                MmsAddress("+919876500001", 151, 106),
                MmsAddress("+919876500002", 151, 106),
            )

        val (doc, _, _) = write(message(listOf(text(1, "hi")), addresses = addresses))

        assertThat(doc.mms.single()["address"]).isEqualTo("+919876500000~+919876500001~+919876500002")
        assertThat(doc.addrs.map { it["address"] to it["type"] })
            .containsExactly("+919876500000" to "137", "+919876500001" to "151", "+919876500002" to "151")
            .inOrder()
    }

    @Test
    fun `a text part carries its words and a photo carries its bytes as base64`() {
        val bytes = ByteArray(10_000) { (it % 251).toByte() }

        val (doc, _, _) = write(message(listOf(text(1, "a caption"), photo(2))), mapOf(2L to bytes))

        assertThat(doc.parts).hasSize(2)
        assertThat(doc.parts[0]["text"]).isEqualTo("a caption")
        assertThat(doc.parts[0]["data"]).isNull()
        assertThat(Base64.getDecoder().decode(doc.parts[1].getValue("data"))).isEqualTo(bytes)
        assertThat(doc.parts[1]["text"]).isNull()
        assertThat(doc.parts[1]["ct"]).isEqualTo("image/jpeg")
        assertThat(doc.parts[1]["name"]).isEqualTo("p.jpg")
        assertThat(doc.parts[1]["cid"]).isEqualTo("<p>")
        assertThat(doc.parts[1]["seq"]).isEqualTo("1")
    }

    @Test
    fun `a part with no bytes is still written, without data and marked, so a restore can say it was here`() {
        val (doc, _, accepted) = write(message(listOf(text(1, "caption"), photo(2))), emptyMap())

        assertThat(accepted).isTrue()
        assertThat(doc.parts.map { it["ct"] }).containsExactly("text/plain", "image/jpeg").inOrder()
        val omitted = doc.parts[1]
        assertThat(omitted["data"]).isNull()
        assertThat(omitted["x_omitted"]).isEqualTo("1")
        assertThat(omitted["name"]).isEqualTo("p.jpg")
        assertThat(omitted["cid"]).isEqualTo("<p>")
        assertThat(doc.parts[0]["x_omitted"]).isNull()
    }

    @Test
    fun `a part that has its bytes is not marked`() {
        val (doc, _, _) = write(message(listOf(photo(2))), mapOf(2L to ByteArray(3)))

        assertThat(doc.parts.single()["x_omitted"]).isNull()
    }

    @Test
    fun `text_only says whether anything but words and layout is attached`() {
        val textOnly = write(message(listOf(text(1, "hi")))).first.mms.single()["text_only"]
        val withPhoto =
            write(
                message(listOf(text(1, "hi"), photo(2))),
                mapOf(2L to ByteArray(3)),
            ).first.mms.single()["text_only"]

        assertThat(textOnly).isEqualTo("1")
        assertThat(withPhoto).isEqualTo("0")
    }

    @Test
    fun `a message in a box the format does not know is refused and writes nothing`() {
        for (box in listOf(0, 5, 99)) {
            val (doc, _, accepted) = write(message(listOf(text(1, "hi")), box = box))
            assertThat(accepted).isFalse()
            assertThat(doc.mms).isEmpty()
        }
        for (box in 1..4) assertThat(write(message(listOf(text(1, "hi")), box = box)).third).isTrue()
    }

    @Test
    fun `a character XML cannot carry is replaced and the message counted once`() {
        val words = "bad \u0001 and \u0002 characters"

        val (doc, writer, _) = write(message(listOf(text(1, words)), subject = "x\u0003"))

        assertThat(doc.parts.single()["text"]).isEqualTo("bad � and � characters")
        assertThat(doc.mms.single()["sub"]).isEqualTo("x�")
        assertThat(writer.sanitised).isEqualTo(1)
    }

    @Test
    fun `markup and quotes in a caption survive the round trip`() {
        val words = "a <b> & \"c\" 'd'\nsecond line 🎂"

        val (doc, _, _) = write(message(listOf(text(1, words))))

        assertThat(doc.parts.single()["text"]).isEqualTo(words)
    }
}
