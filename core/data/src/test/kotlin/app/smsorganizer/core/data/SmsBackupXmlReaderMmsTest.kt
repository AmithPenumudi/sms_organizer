package app.smsorganizer.core.data

import app.smsorganizer.core.domain.BackupFormatException
import app.smsorganizer.core.model.ImportedMms
import app.smsorganizer.core.model.ImportedSms
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.util.Base64

/** The `<mms>` element read back (step 2.7d, ADR-0028), from synthetic files only (CLAUDE.md). */
@RunWith(RobolectricTestRunner::class)
class SmsBackupXmlReaderMmsTest {
    private val reader = SmsBackupXmlReader()

    private fun file(vararg elements: String) =
        "<?xml version='1.0' encoding='UTF-8'?>\n<smses count=\"1\">${elements.joinToString("")}</smses>"

    private fun read(xml: String): Pair<List<Any>, Int> {
        val parse = reader.read(ByteArrayInputStream(xml.toByteArray()))
        val all = parse.messages.toList()
        return all to parse.report.unsupportedSkipped
    }

    private fun pictures(xml: String) = read(xml).first.filterIsInstance<ImportedMms>()

    private fun failure(xml: String): BackupFormatException =
        runCatching { read(xml) }.exceptionOrNull() as BackupFormatException

    private val photo = ByteArray(5_000) { (it % 251).toByte() }
    private val encoded = Base64.getEncoder().encodeToString(photo)

    private val defaultAttributes =
        """date="1700000000000" msg_box="1" m_id="m-1" ct_t="application/vnd.wap.multipart.related" """ +
            """read="1" seen="0" sub="trip" sub_id="2" m_type="132" """

    private val defaultChildren =
        """<parts>""" +
            """<part seq="0" ct="text/plain" name="null" chset="106" cid="&lt;t&gt;" cl="null" text="a caption"/>""" +
            """<part seq="1" ct="image/jpeg" name="p.jpg" chset="0" cid="&lt;p&gt;" cl="p.jpg" data="$encoded"/>""" +
            """</parts><addrs>""" +
            """<addr address="+919876500000" type="137" charset="106"/>""" +
            """<addr address="+919876500001" type="151" charset="106"/></addrs>"""

    private fun mms(
        attributes: String = defaultAttributes,
        children: String = defaultChildren,
    ) = "<mms $attributes>$children</mms>"

    @Test
    fun `a picture message is read with its fields, parts and addresses`() {
        val message = pictures(file(mms())).single()

        assertThat(message.date).isEqualTo(1_700_000_000_000L)
        assertThat(message.box).isEqualTo(1)
        assertThat(message.messageId).isEqualTo("m-1")
        assertThat(message.contentType).isEqualTo("application/vnd.wap.multipart.related")
        assertThat(message.messageType).isEqualTo(132)
        assertThat(message.isRead).isTrue()
        assertThat(message.isSeen).isFalse()
        assertThat(message.subject).isEqualTo("trip")
        assertThat(message.subscriptionId).isEqualTo(2)
        assertThat(message.addresses.map { it.address to it.type })
            .containsExactly("+919876500000" to 137, "+919876500001" to 151)
            .inOrder()
        assertThat(message.parts.map { it.contentType }).containsExactly("text/plain", "image/jpeg").inOrder()
        assertThat(message.parts[0].text).isEqualTo("a caption")
        assertThat(message.parts[0].data).isNull()
        assertThat(message.parts[1].data).isEqualTo(photo)
        assertThat(message.parts[1].name).isEqualTo("p.jpg")
        assertThat(message.parts[1].contentId).isEqualTo("<p>")
    }

    @Test
    fun `the text null stands for an absent value`() {
        val message = pictures(file(mms(attributes = """date="1" msg_box="1" m_id="null" sub="null" """))).single()

        assertThat(message.messageId).isNull()
        assertThat(message.subject).isNull()
        assertThat(message.parts[0].name).isNull()
        assertThat(message.parts[0].contentLocation).isNull()
    }

    @Test
    fun `texts and picture messages are read in file order`() {
        val xml =
            file(
                """<sms address="+919876500000" date="1" type="1" body="x"/>""",
                mms(),
                """<sms address="+919876500000" date="2" type="1" body="y"/>""",
            )

        val (all, _) = read(xml)

        assertThat(
            all.map { it::class.simpleName },
        ).containsExactly("ImportedSms", "ImportedMms", "ImportedSms").inOrder()
        assertThat(all.filterIsInstance<ImportedSms>().map { it.body }).containsExactly("x", "y").inOrder()
    }

    @Test
    fun `a part the export left out is read as omitted, with no bytes`() {
        val part = """<part seq="1" ct="video/mp4" name="v.mp4" x_omitted="1"/>"""

        val message = pictures(file(mms(children = "<parts>$part</parts><addrs/>"))).single()

        val read = message.parts.single()
        assertThat(read.omitted).isTrue()
        assertThat(read.data).isNull()
        assertThat(read.name).isEqualTo("v.mp4")
    }

    @Test
    fun `a part that has its bytes is never omitted, whatever the marker says`() {
        val part = """<part seq="1" ct="image/jpeg" data="$encoded" x_omitted="1"/>"""

        val message = pictures(file(mms(children = "<parts>$part</parts>"))).single()

        assertThat(message.parts.single().omitted).isFalse()
        assertThat(message.parts.single().data).isEqualTo(photo)
    }

    @Test
    fun `a file with only the address attribute still has its people`() {
        val xml =
            file(
                mms(
                    attributes = """date="1" msg_box="1" address="+919876500000~+919876500001~+919876500002" """,
                    children = "<parts/>",
                ),
            )

        val addresses = pictures(xml).single().addresses

        assertThat(addresses.map { it.type }).containsExactly(137, 151, 151).inOrder()
        assertThat(addresses.map { it.address }).hasSize(3)
    }

    @Test
    fun `a sent message's people are all recipients`() {
        val xml =
            file(
                mms(
                    attributes = """date="1" msg_box="2" address="+919876500000~+919876500001" """,
                    children = "<parts/>",
                ),
            )

        assertThat(pictures(xml).single().addresses.map { it.type }).containsExactly(151, 151)
    }

    @Test
    fun `base64 with line breaks is accepted, and base64 that is not is refused naming the line`() {
        val wrapped = encoded.chunked(76).joinToString("&#10;")
        val ok = """<parts><part seq="1" ct="image/jpeg" data="$wrapped"/></parts>"""
        assertThat(
            pictures(file(mms(children = ok)))
                .single()
                .parts
                .single()
                .data,
        ).isEqualTo(photo)

        val bad = """<parts><part seq="1" ct="image/jpeg" data="not base64 !!!"/></parts>"""
        val error = failure(file(mms(children = bad)))
        assertThat(error.reason).contains("base64")
        assertThat(error.reason).contains("line")
        assertThat(error.reason).doesNotContain("not base64")
    }

    @Test
    fun `a picture message without a date or a box is refused, naming the line and not quoting the file`() {
        for (attributes in listOf(
            """msg_box="1" """,
            """date="1" """,
            """date="soon" msg_box="1" """,
            """date="1" msg_box="x" """,
        )) {
            val error = failure(file(mms(attributes = attributes)))
            assertThat(error.reason).contains("picture message on line")
        }
    }

    @Test
    fun `a part with no content type is refused`() {
        val part = """<parts><part seq="1" data="$encoded"/></parts>"""

        assertThat(failure(file(mms(children = part))).reason).contains("content type")
    }

    @Test
    fun `a box an mms cannot be in, and a waiting notification, are counted as unsupported`() {
        val (all, unsupported) =
            read(
                file(
                    mms(attributes = """date="1" msg_box="0" """),
                    mms(attributes = """date="1" msg_box="5" """),
                    mms(attributes = """date="1" msg_box="1" m_type="130" """),
                    mms(),
                ),
            )

        assertThat(all.filterIsInstance<ImportedMms>()).hasSize(1)
        assertThat(unsupported).isEqualTo(3)
    }

    @Test
    fun `all four boxes are read`() {
        for (box in 1..4) {
            assertThat(
                pictures(file(mms(attributes = """date="1" msg_box="$box" """))).single().box,
            ).isEqualTo(box)
        }
    }

    @Test
    fun `a file cut inside a picture message is refused and no message comes out of it`() {
        val whole = file(mms())
        val cut = whole.substring(0, whole.indexOf("<addrs>"))

        val error = failure(cut)

        assertThat(error.reason).isNotEmpty()
    }

    @Test
    fun `markup and a newline in a caption survive`() {
        val words = "a <b> & \"c\"\nsecond line 🎂"
        val escaped =
            words
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace("\"", "&quot;")
                .replace("\n", "&#10;")
        val part = """<parts><part seq="0" ct="text/plain" text="$escaped"/></parts>"""

        assertThat(
            pictures(file(mms(children = part)))
                .single()
                .parts
                .single()
                .text,
        ).isEqualTo(words)
    }

    @Test
    fun `a message with no read attribute is read, and one that says 0 is not`() {
        val none = pictures(file(mms(attributes = """date="1" msg_box="1" """))).single()
        val unread = pictures(file(mms(attributes = """date="1" msg_box="1" read="0" seen="0" """))).single()
        val read = pictures(file(mms(attributes = """date="1" msg_box="1" read="1" seen="1" """))).single()

        // A restore must not light up every badge: absent means read and seen, as for a text message.
        assertThat(none.isRead).isTrue()
        assertThat(none.isSeen).isTrue()
        assertThat(unread.isRead).isFalse()
        assertThat(unread.isSeen).isFalse()
        assertThat(read.isRead).isTrue()
    }
}
