package app.smsorganizer

import android.util.Xml
import app.smsorganizer.core.data.SmsBackupXmlWriterFactory
import app.smsorganizer.core.domain.BackupDestination
import app.smsorganizer.core.domain.ExportMessages
import app.smsorganizer.core.domain.ExportResult
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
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
            repo.pageable += (1L..25L).map { sms(it).copy(kind = MessageKind.MMS) }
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
            ).isEqualTo(ExportResult.Done(written = 10_000, skipped = 0, sanitised = 0, mmsLeftOut = 25))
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
}
