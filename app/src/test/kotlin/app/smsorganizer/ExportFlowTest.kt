package app.smsorganizer

import android.util.Xml
import app.smsorganizer.core.data.SmsBackupXmlWriterFactory
import app.smsorganizer.core.domain.BackupDestination
import app.smsorganizer.core.domain.ExportMessages
import app.smsorganizer.core.domain.ExportResult
import app.smsorganizer.core.model.ExportableMms
import app.smsorganizer.core.model.ExportablePart
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MmsAddress
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.time.ZoneId
import java.util.Base64

/**
 * TC-BAK-01's export half (FR-B1, step 2.7a) through the **real** use case and the **real** XML writer: ten thousand
 * synthetic
 * messages in, a document a real XML parser reads out, with every message in it once and in order. Import is step
 * 2.7b, which
 * completes the round trip.
 */
@RunWith(RobolectricTestRunner::class)
class ExportFlowTest {
    private val repo = FakeMessageRepository()
    private val out = ByteArrayOutputStream()
    private var discarded = 0
    private val destination =
        object : BackupDestination {
            override fun open(): OutputStream = out

            override suspend fun discard() {
                discarded++
            }
        }

    private fun sms(id: Long) =
        Message(
            id = id,
            threadId = 1 + id % 50,
            address = "+9198765${(10_000 + id % 90_000)}",
            body = "synthetic message number $id, with <markup> & \"quotes\"\nand a second line 🎂",
            timestamp = 1_700_000_000_000L + id * 1_000,
            box = if (id % 3 == 0L) MessageBox.SENT else MessageBox.INBOX,
            isRead = id % 7 != 0L,
        )

    @Test
    fun `ten thousand messages are exported once each, in order, in a document a parser reads`() =
        runBlocking<Unit> {
            repo.pageable += (1L..10_000L).map { sms(it) }
            val export =
                ExportMessages(
                    repo,
                    SmsBackupXmlWriterFactory { ZoneId.of("UTC") },
                    { 1_800_000_000_000L },
                ) { stage, failure ->
                    throw AssertionError("$stage failed", failure)
                }

            val result = export(destination)

            assertThat(
                result,
            ).isEqualTo(ExportResult.Done(written = 10_000, skipped = 0, sanitised = 0))
            assertThat(discarded).isEqualTo(0)

            val parser = Xml.newPullParser().apply { setInput(ByteArrayInputStream(out.toByteArray()), "UTF-8") }
            var count = ""
            val bodies = mutableListOf<String>()
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType != XmlPullParser.START_TAG) continue
                when (parser.name) {
                    "smses" -> count = parser.getAttributeValue(null, "count")
                    "sms" -> bodies += parser.getAttributeValue(null, "body")
                }
            }
            assertThat(count).isEqualTo("10000")
            assertThat(bodies).hasSize(10_000)
            assertThat(bodies.first()).isEqualTo(sms(1).body)
            assertThat(bodies.last()).isEqualTo(sms(10_000).body)
            assertThat(bodies.toSet()).hasSize(10_000)
        }

    /**
     * Picture and group messages through the real writer (step 2.7d, ADR-0028): parts are base64 in the document, a
     * group message keeps every address, a caption is its own part, and what is too large is counted and left out.
     */
    @Test
    fun `picture messages are written with their parts and addresses, and an oversize part is left out`() =
        runBlocking<Unit> {
            val photo = ByteArray(3 * 1024 * 1024) { (it % 253).toByte() }
            val huge = ByteArray(ExportMessages.MAX_PART_BYTES + 1)
            repo.pageable += sms(1)
            repo.exportableMms += groupPhotoMessage()
            repo.partBytes[2] = photo
            repo.partBytes[3] = huge
            val export =
                ExportMessages(repo, SmsBackupXmlWriterFactory { ZoneId.of("UTC") }, { 0L }) { stage, failure ->
                    throw AssertionError("$stage failed", failure)
                }

            val result = export(destination) as ExportResult.Done

            assertThat(result.mmsWritten).isEqualTo(1)
            assertThat(result.partsLeftOut).isEqualTo(1)
            val document = parseMms(out.toByteArray())
            val header = document.header
            val mmsAttrs = document.mms
            val parts = document.parts
            val addrs = document.addrs
            assertThat(header).isEqualTo("2")
            assertThat(mmsAttrs["m_id"]).isEqualTo("m-1")
            assertThat(mmsAttrs["sub"]).isEqualTo("holiday")
            assertThat(mmsAttrs["address"]).isEqualTo("+919876500000~+919876500001~+919876500002")
            assertThat(mmsAttrs["msg_box"]).isEqualTo("1")
            assertThat(addrs.map { it["address"] }).hasSize(3)
            assertThat(parts.map { it["ct"] }).containsExactly("text/plain", "image/jpeg", "video/mp4").inOrder()
            assertThat(parts[0]["text"]).isEqualTo("a caption <&> \"quoted\"")
            assertThat(Base64.getDecoder().decode(parts[1].getValue("data"))).isEqualTo(photo)
            // The oversize video is still there, without its bytes and marked, so a restore can say so.
            assertThat(parts[2]["data"]).isNull()
            assertThat(parts[2]["x_omitted"]).isEqualTo("1")
            assertThat(parts[2]["name"]).isEqualTo("huge.mp4")
        }

    @Test
    fun `a provider that stops answering part way leaves no file behind`() =
        runBlocking<Unit> {
            repo.pageable += (1L..2_000L).map { sms(it) }
            repo.onPage = { call -> if (call == 3) error("provider gone") }
            val export = ExportMessages(repo, SmsBackupXmlWriterFactory { ZoneId.of("UTC") }, { 0L }) { _, _ -> }

            val result = export(destination)

            assertThat(result).isEqualTo(ExportResult.Failed)
            assertThat(discarded).isEqualTo(1)
        }

    private class MmsDocument(
        val header: String,
        val mms: Map<String, String>,
        val parts: List<Map<String, String>>,
        val addrs: List<Map<String, String>>,
    )

    private fun parseMms(bytes: ByteArray): MmsDocument {
        val parser = Xml.newPullParser().apply { setInput(ByteArrayInputStream(bytes), "UTF-8") }
        var header = ""
        val mms = mutableMapOf<String, String>()
        val parts = mutableListOf<Map<String, String>>()
        val addrs = mutableListOf<Map<String, String>>()
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG) continue
            val attrs =
                (0 until parser.attributeCount).associate {
                    parser.getAttributeName(it) to
                        parser.getAttributeValue(it)
                }
            when (parser.name) {
                "smses" -> header = attrs.getValue("count")
                "mms" -> mms += attrs
                "part" -> parts += attrs
                "addr" -> addrs += attrs
            }
        }
        return MmsDocument(header, mms, parts, addrs)
    }

    private fun groupPhotoMessage() =
        ExportableMms(
            id = 1,
            date = 1_700_000_000_000L,
            dateSent = null,
            box = 1,
            messageId = "m-1",
            contentType = "application/vnd.wap.multipart.related",
            messageType = 132,
            isRead = true,
            isSeen = true,
            subscriptionId = 1,
            subject = "holiday",
            addresses =
                listOf(
                    MmsAddress("+919876500000", 137, 106),
                    MmsAddress("+919876500001", 151, 106),
                    MmsAddress("+919876500002", 151, 106),
                ),
            parts =
                listOf(
                    ExportablePart(
                        1,
                        0,
                        "text/plain",
                        "text_0.txt",
                        null,
                        "<text>",
                        106,
                        "a caption <&> \"quoted\"",
                    ),
                    ExportablePart(2, 1, "image/jpeg", "photo.jpg", "photo.jpg", "<img>", 0, null),
                    ExportablePart(3, 2, "video/mp4", "huge.mp4", null, null, 0, null),
                ),
        )
}
