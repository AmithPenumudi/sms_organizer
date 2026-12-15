package app.smsorganizer.core.data

import app.smsorganizer.core.domain.BackupFormatException
import app.smsorganizer.core.model.ImportedSms
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.ZoneId

/**
 * The reader (FR-B2, step 2.7b, ADR-0025; TC-BAK-03 and TC-BAK-06). **Every file here is synthetic** (CLAUDE.md): the
 * samples are written by hand to the attributes SMS Backup & Restore documents, with invented numbers and text, so they
 * prove the reader against **that reading of the format**, not against a file the real app wrote (docs/07's device
 * row).
 */
@RunWith(RobolectricTestRunner::class)
class SmsBackupXmlReaderTest {
    private val reader = SmsBackupXmlReader()

    private fun read(xml: String): Pair<List<ImportedSms>, app.smsorganizer.core.domain.ReadReport> {
        val parse = reader.read(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
        val all = parse.messages.toList()
        return all to parse.report
    }

    private fun failure(xml: String): BackupFormatException =
        runCatching { read(xml) }.exceptionOrNull() as BackupFormatException

    private fun file(vararg body: String) =
        "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>\n<smses count=\"${body.size}\">\n${body.joinToString(
            "\n",
        )}\n</smses>"

    private fun sms(
        address: String = "+919876500000",
        date: String = "1700000000000",
        type: String = "1",
        body: String = "hello",
        extra: String = "",
    ) = """<sms protocol="0" address="$address" date="$date" type="$type" subject="null" """ +
        """body="$body" read="1" status="-1" $extra />"""

    // ---- a file in the format ----

    @Test
    fun `a file in the format SMS Backup and Restore writes is read, attribute by attribute`() {
        val xml =
            """
            <?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
            <?xml-stylesheet type="text/xsl" href="sms.xsl"?>
            <smses count="2" backup_set="00000000-0000-0000-0000-000000000000" backup_date="1700000100000" type="full">
              <sms protocol="0" address="+919876500000" date="1700000000000" type="1" subject="null" body="See you at 7" toa="null" sc_toa="null" service_center="null" read="1" status="-1" locked="0" date_sent="1699999990000" sub_id="3" readable_date="Nov 14, 2023 10:13:20 PM" contact_name="(Unknown)" />
              <sms protocol="0" address="VM-HDFCBK" date="1700000500000" type="2" subject="null" body="ok" toa="null" sc_toa="null" service_center="null" read="0" status="-1" locked="0" date_sent="0" sub_id="-1" readable_date="x" contact_name="Asha" />
            </smses>
            """.trimIndent()

        val (messages, report) = read(xml)

        assertThat(messages)
            .containsExactly(
                ImportedSms(
                    "+919876500000",
                    "See you at 7",
                    1_700_000_000_000L,
                    1_699_999_990_000L,
                    MessageBox.INBOX,
                    isRead = true,
                    subscriptionId = 3,
                ),
                ImportedSms(
                    "VM-HDFCBK",
                    "ok",
                    1_700_000_500_000L,
                    null,
                    MessageBox.SENT,
                    isRead = false,
                    subscriptionId = -1,
                ),
            ).inOrder()
        assertThat(report.mmsSkipped).isEqualTo(0)
    }

    @Test
    fun `every box number is the box it names`() {
        val boxes =
            mapOf(
                "1" to MessageBox.INBOX,
                "2" to MessageBox.SENT,
                "3" to MessageBox.DRAFT,
                "4" to MessageBox.OUTBOX,
                "5" to MessageBox.FAILED,
                "6" to MessageBox.QUEUED,
            )

        val (messages, _) = read(file(*boxes.keys.map { sms(type = it) }.toTypedArray()))

        assertThat(messages.map { it.box }).containsExactlyElementsIn(boxes.values).inOrder()
    }

    @Test
    fun `a box this version does not know is skipped and counted, and the rest are read`() {
        val (messages, report) =
            read(
                file(sms(body = "a"), sms(type = "9", body = "b"), sms(type = "0", body = "c"), sms(body = "d")),
            )

        assertThat(messages.map { it.body }).containsExactly("a", "d").inOrder()
        assertThat(report.unsupportedSkipped).isEqualTo(2)
    }

    @Test
    fun `picture messages are skipped whole, with everything inside them, and counted`() {
        val mms =
            """<mms date="1700000000" msg_box="1"><parts><part seq="0" ct="text/plain" text="a part"/>""" +
                """<part seq="1" ct="image/jpeg" data="AAAA"/></parts>""" +
                """<addrs><addr address="+919876500000" type="137"/></addrs></mms>"""

        val (messages, report) = read(file(sms(body = "before"), mms, sms(body = "between"), mms, sms(body = "after")))

        assertThat(messages.map { it.body }).containsExactly("before", "between", "after").inOrder()
        assertThat(report.mmsSkipped).isEqualTo(2)
    }

    @Test
    fun `elements and attributes it does not know are ignored`() {
        val (messages, _) =
            read(
                file(
                    "<call number=\"1\"/>",
                    sms(extra = "future_attr=\"x\"", body = "kept"),
                    "<other><sms address=\"inside\" date=\"1\" type=\"1\" body=\"not top level\"/></other>",
                ),
            )

        assertThat(messages.map { it.body }).containsExactly("kept")
    }

    // ---- values ----

    @Test
    fun `a missing read means read, so a restore does not light up every badge`() {
        val (messages, _) = read(file("""<sms address="+919876500000" date="1" type="1" body="x"/>"""))

        assertThat(messages.single().isRead).isTrue()
    }

    @Test
    fun `read zero is unread and anything else is read`() {
        val (messages, _) = read(file(sms(extra = """read="0""""), sms(body = "b")))

        assertThat(messages.map { it.isRead }).containsExactly(false, true).inOrder()
    }

    @Test
    fun `a sent time of zero or absent is unknown, not 1970`() {
        val (messages, _) =
            read(
                file(
                    sms(extra = """date_sent="0""""),
                    sms(body = "b"),
                    sms(body = "c", extra = """date_sent="1700000000123""""),
                ),
            )

        assertThat(messages.map { it.dateSent }).containsExactly(null, null, 1_700_000_000_123L).inOrder()
    }

    @Test
    fun `a missing or unreadable SIM is the unknown subscription`() {
        val (messages, _) = read(file(sms(), sms(body = "b", extra = """sub_id="oops"""")))

        assertThat(messages.map { it.subscriptionId }).containsExactly(-1, -1)
    }

    @Test
    fun `an empty body is a message with an empty body`() {
        val (messages, _) = read(file(sms(body = "")))

        assertThat(messages.single().body).isEmpty()
    }

    // ---- what a body can contain ----

    @Test
    fun `entities and character references come back as the characters`() {
        val (messages, _) =
            read(
                file(
                    sms(
                        body =
                            "a &lt; b &amp;&amp; c &gt; d, &quot;q&quot; &apos;s&apos;&#10;next line&#9;tab " +
                                "&#55357;&#56842; &#x1F382;",
                    ),
                ),
            )

        assertThat(messages.single().body).isEqualTo("a < b && c > d, \"q\" 's'\nnext line\ttab 😊 🎂")
    }

    @Test
    fun `non latin text is read as it was written`() {
        val (messages, _) = read(file(sms(body = "नमस्ते こんにちは")))

        assertThat(messages.single().body).isEqualTo("नमस्ते こんにちは")
    }

    // ---- TC-BAK-06: a file that is not a backup ----

    @Test
    fun `a file cut off in the middle of an element is refused`() {
        val whole = file(sms(body = "one"), sms(body = "two"))
        val cut = whole.substring(0, whole.indexOf("two") + 1)

        assertThat(failure(cut).reason).contains("not well-formed")
    }

    @Test
    fun `a file cut off between two messages is refused, though the parser reaches its end cleanly`() {
        val cut = "<smses count=\"2\">\n${sms(body = "one")}\n${sms(body = "two")}\n"

        assertThat(failure(cut).reason).contains("closing tag")
    }

    @Test
    fun `a file that is not xml is refused`() {
        assertThat(
            failure("this is not a backup, it is a note about one").reason,
        ).containsMatch("well-formed|not an SMS backup|empty")
        assertThat(failure("\u0000\u0001binary").reason).isNotEmpty()
    }

    @Test
    fun `an empty file is refused`() {
        assertThat(failure("").reason).contains("empty")
    }

    @Test
    fun `an xml document that is not a backup is refused`() {
        assertThat(failure("<?xml version='1.0'?><feed><entry/></feed>").reason).contains("no <smses> element")
    }

    @Test
    fun `a message with no address, date, type or body is refused and the reason names the line and not the content`() {
        for (missing in listOf("address", "date", "type", "body")) {
            val values =
                mapOf("address" to "+919876543210", "date" to "1", "type" to "1", "body" to "the secret text") - missing
            val attributes = values.entries.joinToString(" ") { "${it.key}=\"${it.value}\"" }

            val reason = failure("<smses>\n<sms $attributes/>\n</smses>").reason

            assertThat(reason).contains("line 2")
            assertThat(reason).contains("\"$missing\"")
            assertThat(reason).doesNotContain("919876543210")
            assertThat(reason).doesNotContain("secret text")
        }
    }

    @Test
    fun `a date or a type that is not a number is refused`() {
        assertThat(failure(file(sms(date = "yesterday"))).reason).contains("\"date\" that is not a number")
        assertThat(failure(file(sms(type = "inbox"))).reason).contains("\"type\" that is not a number")
    }

    @Test
    fun `a file that goes bad after good messages fails when it is read to that point, and not before`() {
        val xml = "<smses>\n${sms(
            body = "one",
        )}\n${sms(body = "two")}\n<sms address=\"x\" type=\"1\" body=\"no date\"/>\n</smses>"
        val parse = reader.read(ByteArrayInputStream(xml.toByteArray()))

        assertThat(
            parse.messages
                .take(2)
                .map { it.body }
                .toList(),
        ).containsExactly("one", "two").inOrder()
        assertThat(
            runCatching { parse.messages.toList() }.exceptionOrNull(),
        ).isInstanceOf(BackupFormatException::class.java)
    }

    @Test
    fun `a message nested where messages do not belong is not read as one`() {
        val (messages, _) = read(file("<wrapper>${sms(body = "hidden")}</wrapper>", sms(body = "top")))

        assertThat(messages.map { it.body }).containsExactly("top")
    }

    // ---- the round trip with the writer (TC-BAK-01 at the format level) ----

    private fun written(messages: List<Message>): String {
        val out = ByteArrayOutputStream()
        val writer = SmsBackupXmlWriter(out, messages.size, 0L, ZoneId.of("UTC"))
        messages.forEach { writer.write(it) }
        writer.finish()
        return out.toString(Charsets.UTF_8)
    }

    private fun message(
        i: Int,
        body: String,
        box: MessageBox = MessageBox.INBOX,
    ) = Message(
        i.toLong(),
        1,
        "+9198765${10_000 + i}",
        body,
        1_700_000_000_000L + i,
        sentAt =
            if (i % 2 ==
                0
            ) {
                1_699_999_000_000L + i
            } else {
                null
            },
        box = box,
        isRead = i % 3 != 0,
        subscriptionId = if (i % 5 == 0) 2 else -1,
    )

    @Test
    fun `what the writer writes the reader reads back, field for field, with markup and emoji and newlines`() {
        val bodies =
            listOf(
                "plain",
                "a < b && \"c\" > 'd'",
                "line one\nline two\r\n\ttabbed",
                "birthday 🎂🎉",
                "नमस्ते",
                "",
                "&amp; stays literal",
            )
        val sent =
            bodies.mapIndexed { i, b ->
                message(
                    i + 1,
                    b,
                    if (i % 2 ==
                        0
                    ) {
                        MessageBox.INBOX
                    } else {
                        MessageBox.SENT
                    },
                )
            }

        val (read, _) = read(written(sent))

        assertThat(read).hasSize(sent.size)
        sent.zip(read).forEach { (m, r) ->
            assertThat(r.address).isEqualTo(m.address)
            assertThat(r.body).isEqualTo(m.body)
            assertThat(r.date).isEqualTo(m.timestamp)
            assertThat(r.dateSent).isEqualTo(m.sentAt)
            assertThat(r.box).isEqualTo(m.box)
            assertThat(r.isRead).isEqualTo(m.isRead)
            assertThat(r.subscriptionId).isEqualTo(m.subscriptionId)
        }
    }

    @Test
    fun `a bad character the writer replaced is read back as the replacement, not as an error`() {
        val (read, _) = read(written(listOf(message(1, "bell\u0007here"))))

        assertThat(read.single().body).isEqualTo("bell�here")
    }

    @Test
    fun `ten thousand messages written are ten thousand read, none lost and none repeated`() {
        val sent =
            (1..10_000).map {
                message(
                    it,
                    "synthetic message number $it, with <markup> & a second line\nand 🎂",
                )
            }

        val (read, _) = read(written(sent))

        assertThat(read).hasSize(10_000)
        assertThat(read.map { it.body }.toSet()).hasSize(10_000)
        assertThat(read.first().date).isEqualTo(sent.first().timestamp)
        assertThat(read.last().date).isEqualTo(sent.last().timestamp)
    }

    @Test
    fun `the report is the same whether the messages were read once or the file was read twice`() {
        val xml = file(sms(body = "a"), "<mms date=\"1\"/>", sms(type = "9"))
        val first = reader.read(ByteArrayInputStream(xml.toByteArray())).also { it.messages.toList() }.report
        val second = reader.read(ByteArrayInputStream(xml.toByteArray())).also { it.messages.toList() }.report

        assertThat(first).isEqualTo(second)
        assertThat(first.mmsSkipped).isEqualTo(1)
        assertThat(first.unsupportedSkipped).isEqualTo(1)
    }

    /**
     * A stream that fails with the file format's own reason (a decrypting stream does, for a wrong passphrase): the
     * parser wraps what its stream threw, and the user must be told the stream's reason, not "not well-formed XML".
     */
    @Test
    fun `a stream's own reason is the one reported, not a guess about the XML`() {
        val first = "<?xml version='1.0'?><smses count='1'><sms address='a' date='1' type='1' body='b'/>"
        val input =
            object : java.io.InputStream() {
                private val head = ByteArrayInputStream(first.toByteArray())

                override fun read(): Int =
                    head.read().takeIf { it >= 0 } ?: throw BackupFormatException("the stream's reason")
            }

        val failure = runCatching { reader.read(input).messages.toList() }.exceptionOrNull()

        assertThat(failure).isInstanceOf(BackupFormatException::class.java)
        assertThat((failure as BackupFormatException).reason).isEqualTo("the stream's reason")
    }

    /** The wrong-passphrase case as it happens: the very first read fails, before the parser has seen a byte. */
    @Test
    fun `a stream that fails on its first read reports its own reason`() {
        val input =
            object : java.io.InputStream() {
                override fun read(): Int = throw BackupFormatException("the first read's reason")

                override fun read(
                    b: ByteArray,
                    off: Int,
                    len: Int,
                ): Int = throw BackupFormatException("the first read's reason")
            }

        val failure = runCatching { reader.read(input).messages.toList() }.exceptionOrNull()

        assertThat(failure).isInstanceOf(BackupFormatException::class.java)
        assertThat((failure as BackupFormatException).reason).isEqualTo("the first read's reason")
    }
}
