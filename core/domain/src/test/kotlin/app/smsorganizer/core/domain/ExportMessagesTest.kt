package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ExportableMms
import app.smsorganizer.core.model.ExportablePart
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.testing.CountingDispatcher
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * The export use case (FR-B1, step 2.7a): it **streams** (a page at a time, never the list), it reports the header
 * count,
 * what it left out and what it replaced, and **a file that exists is a complete one**: any failure removes it.
 */
class ExportMessagesTest {
    private val repo = FakeMessageRepository()
    private val failures = mutableListOf<String>()

    private class RecordingWriter(
        val count: Int,
        val backupDate: Long,
    ) : BackupWriter {
        val written = mutableListOf<Message>()
        var finished = 0
        var failOnFinish: Throwable? = null
        var failAt: Int? = null
        var unknownBoxes = false
        override var sanitised: Int = 0

        override fun write(message: Message): Boolean {
            failAt?.let { if (written.size + 1 >= it) error("disk full") }
            if (unknownBoxes && message.box == MessageBox.UNKNOWN) return false
            written += message
            return true
        }

        val mmsWritten = mutableListOf<ExportableMms>()
        val dataAtWrite = mutableListOf<Set<Long>>()
        var mmsFailAt: Int? = null
        var unwritableMms = false

        override fun writeMms(
            mms: ExportableMms,
            data: Map<Long, ByteArray>,
        ): Boolean {
            mmsFailAt?.let { if (mmsWritten.size + 1 >= it) error("disk full") }
            if (unwritableMms) return false
            mmsWritten += mms
            dataAtWrite += data.keys
            return true
        }

        override fun finish() {
            failOnFinish?.let { throw it }
            finished++
        }
    }

    private class Destination : BackupDestination {
        var opened = 0
        var discarded = 0
        var failOpen: Throwable? = null
        val stream = ByteArrayOutputStream()
        var closed = false

        override fun open(): OutputStream {
            failOpen?.let { throw it }
            opened++
            return object : OutputStream() {
                override fun write(b: Int) = stream.write(b)

                override fun close() {
                    closed = true
                }
            }
        }

        override suspend fun discard() {
            discarded++
        }
    }

    private var made: RecordingWriter? = null
    private val factory =
        BackupWriterFactory { _, count, date ->
            RecordingWriter(count, date).also {
                it.unknownBoxes = true
                made = it
                configure(it)
            }
        }
    private var configure: (RecordingWriter) -> Unit = {}
    private val counting = CountingDispatcher()
    private val export = ExportMessages(repo, factory, { NOW }, counting) { stage, _ -> failures += stage }

    private fun sms(
        id: Long,
        box: MessageBox = MessageBox.INBOX,
    ) = Message(id, 1, "+919876500000", "text $id", NOW - id, box = box, isRead = true)

    @Test
    fun `every sms is written in id order, and the header is told how many to expect`() =
        runTest {
            repo.pageable += (1L..1_200L).map { sms(it) }
            val destination = Destination()

            val result = export(destination)

            assertThat(made!!.count).isEqualTo(1_200)
            assertThat(made!!.backupDate).isEqualTo(NOW)
            assertThat(made!!.written.map { it.id }).isEqualTo((1L..1_200L).toList())
            assertThat(made!!.finished).isEqualTo(1)
            assertThat(result).isEqualTo(ExportResult.Done(written = 1_200, skipped = 0, sanitised = 0))
        }

    /** The structural proof of streaming: the provider is asked for a page, never for everything. */
    @Test
    fun `it reads a page at a time and never more than a page is asked for`() =
        runTest {
            repo.pageable += (1L..1_250L).map { sms(it) }

            export(Destination())

            val smsPages = repo.pageCalls.filter { it.first == MessageKind.SMS }
            assertThat(smsPages.map { it.third }.distinct()).containsExactly(ExportMessages.PAGE_SIZE)
            // 1,250 messages is three pages with rows and one that finds the end.
            assertThat(smsPages).hasSize(4)
            // Each page starts where the last one ended.
            assertThat(smsPages.map { it.second }).containsExactly(0L, 500L, 1_000L, 1_250L).inOrder()
        }

    @Test
    fun `progress is reported after every page, ending at the total`() =
        runTest {
            repo.pageable += (1L..1_100L).map { sms(it) }
            val seen = mutableListOf<Pair<Int, Int>>()

            export(Destination()) { done, total -> seen += done to total }

            assertThat(seen).containsExactly(0 to 1_100, 500 to 1_100, 1_000 to 1_100, 1_100 to 1_100).inOrder()
        }

    private fun part(
        id: Long,
        type: String = "image/jpeg",
        text: String? = null,
    ) = ExportablePart(id, 0, type, "p$id", null, null, 106, text)

    private fun picture(
        id: Long,
        parts: List<ExportablePart> = listOf(part(id * 10)),
    ) = ExportableMms(
        id,
        NOW - id,
        null,
        1,
        "m$id",
        "application/vnd.wap.multipart.related",
        132,
        true,
        true,
        -1,
        null,
        emptyList(),
        parts,
    )

    @Test
    fun `picture messages are written after the texts, in id order, and the header counts both`() =
        runTest {
            repo.pageable += listOf(sms(1), sms(2))
            repo.exportableMms += (1L..25L).map { picture(it) }
            (1L..25L).forEach { repo.partBytes[it * 10] = ByteArray(8) }

            val result = export(Destination()) as ExportResult.Done

            assertThat(made!!.count).isEqualTo(27)
            assertThat(made!!.written.map { it.id }).containsExactly(1L, 2L).inOrder()
            assertThat(made!!.mmsWritten.map { it.id }).isEqualTo((1L..25L).toList())
            assertThat(result.mmsWritten).isEqualTo(25)
            assertThat(result.written).isEqualTo(2)
        }

    @Test
    fun `picture messages are read ten at a time, not five hundred`() =
        runTest {
            repo.exportableMms += (1L..25L).map { picture(it) }

            export(Destination())

            assertThat(repo.mmsPageSizes).isNotEmpty()
            assertThat(repo.mmsPageSizes.toSet()).containsExactly(MMS_EXPORT_PAGE)
            assertThat(repo.mmsPageSizes).hasSize(4)
        }

    /** The memory shape: bytes are read for one message when it is written, not for a page up front. */
    @Test
    fun `a part's bytes are read only when its message is written, and text parts are never read`() =
        runTest {
            val withText = picture(1, listOf(part(11, "text/plain", "hello"), part(12)))
            repo.exportableMms += listOf(withText, picture(2))
            repo.partBytes[12] = ByteArray(4)
            repo.partBytes[20] = ByteArray(4)

            export(Destination())

            assertThat(repo.partsRead).containsExactly(12L, 20L).inOrder()
            assertThat(made!!.dataAtWrite).containsExactly(setOf(12L), setOf(20L)).inOrder()
        }

    @Test
    fun `a part over the bound is left out and counted, and its message is still written`() =
        runTest {
            repo.exportableMms += picture(1, listOf(part(11, "text/plain", "caption"), part(12), part(13)))
            repo.partBytes[12] = ByteArray(ExportMessages.MAX_PART_BYTES + 1)
            repo.partBytes[13] = ByteArray(ExportMessages.MAX_PART_BYTES)

            val result = export(Destination()) as ExportResult.Done

            assertThat(result.partsLeftOut).isEqualTo(1)
            assertThat(result.mmsWritten).isEqualTo(1)
            assertThat(made!!.dataAtWrite.single()).containsExactly(13L)
        }

    /**
     * ADR-0028 derives 6 MiB from a 32 MiB budget and a worst case of five live copies, and the number is the claim:
     * a different one would be a different decision, and five times it must stay within the budget.
     */
    @Test
    fun `the bound on one attachment is six mebibytes, and five copies of it fit the budget`() {
        assertThat(ExportMessages.MAX_PART_BYTES).isEqualTo(6 * 1024 * 1024)
        assertThat(ExportMessages.MAX_PART_BYTES * 5).isAtMost(32 * 1024 * 1024)
    }

    @Test
    fun `a part the phone has lost is counted the same way and does not stop the export`() =
        runTest {
            repo.exportableMms += listOf(picture(1), picture(2))
            repo.partBytes[20] = ByteArray(3)

            val result = export(Destination()) as ExportResult.Done

            assertThat(result.partsLeftOut).isEqualTo(1)
            assertThat(result.mmsWritten).isEqualTo(2)
        }

    @Test
    fun `a message still waiting at the carrier is counted and not written`() =
        runTest {
            repo.exportableMms += picture(1)
            repo.waitingMms = 3

            val result = export(Destination()) as ExportResult.Done

            assertThat(result.mmsWaiting).isEqualTo(3)
            assertThat(result.mmsWritten).isEqualTo(1)
            assertThat(made!!.count).isEqualTo(1)
        }

    @Test
    fun `a picture message the file cannot represent is skipped and counted`() =
        runTest {
            repo.exportableMms += listOf(picture(1), picture(2))
            configure = { it.unwritableMms = true }

            val result = export(Destination()) as ExportResult.Done

            assertThat(result.mmsWritten).isEqualTo(0)
            assertThat(result.skipped).isEqualTo(2)
        }

    @Test
    fun `the export runs on the dispatcher it was given`() =
        runTest {
            repo.pageable += sms(1)

            export(Destination())

            assertThat(counting.dispatched).isAtLeast(1)
        }

    @Test
    fun `a failure while writing a picture message removes the file`() =
        runTest {
            repo.exportableMms += (1L..5L).map { picture(it) }
            configure = { it.mmsFailAt = 3 }
            val destination = Destination()

            val result = export(destination)

            assertThat(result).isEqualTo(ExportResult.Failed)
            assertThat(destination.discarded).isEqualTo(1)
        }

    @Test
    fun `progress counts picture messages in the total`() =
        runTest {
            repo.pageable += sms(1)
            repo.exportableMms += picture(1)
            val seen = mutableListOf<Pair<Int, Int>>()

            export(Destination()) { done, total -> seen += done to total }

            assertThat(seen).containsExactly(0 to 2, 1 to 2, 2 to 2).inOrder()
        }

    @Test
    fun `a message the file cannot represent is skipped, counted, and does not stop the export`() =
        runTest {
            repo.pageable += listOf(sms(1), sms(2, MessageBox.UNKNOWN), sms(3))

            val result = export(Destination()) as ExportResult.Done

            assertThat(result.written).isEqualTo(2)
            assertThat(result.skipped).isEqualTo(1)
        }

    @Test
    fun `the number of messages that had characters replaced is what the writer says`() =
        runTest {
            repo.pageable += listOf(sms(1))
            configure = { it.sanitised = 7 }

            val result = export(Destination()) as ExportResult.Done

            assertThat(result.sanitised).isEqualTo(7)
        }

    @Test
    fun `an empty phone is a valid empty file and says so`() =
        runTest {
            val destination = Destination()

            val result = export(destination)

            assertThat(result).isEqualTo(ExportResult.Done(0, 0, 0, 0))
            assertThat(made!!.finished).isEqualTo(1)
            assertThat(destination.discarded).isEqualTo(0)
        }

    @Test
    fun `a finished export keeps its file`() =
        runTest {
            repo.pageable += listOf(sms(1))
            val destination = Destination()

            export(destination)

            assertThat(destination.opened).isEqualTo(1)
            assertThat(destination.closed).isTrue()
            assertThat(destination.discarded).isEqualTo(0)
        }

    // ---- all or nothing ----

    @Test
    fun `a provider that stops answering mid-way removes the file and fails`() =
        runTest {
            repo.pageable += (1L..1_200L).map { sms(it) }
            repo.onPage = { call -> if (call == 2) error("provider gone") }
            val destination = Destination()

            val result = export(destination)

            assertThat(result).isEqualTo(ExportResult.Failed)
            assertThat(destination.discarded).isEqualTo(1)
            assertThat(made!!.finished).isEqualTo(0)
            assertThat(failures).containsExactly("exportMessages")
        }

    @Test
    fun `a write that fails removes the file`() =
        runTest {
            repo.pageable += listOf(sms(1), sms(2), sms(3))
            configure = { it.failAt = 2 }
            val destination = Destination()

            assertThat(export(destination)).isEqualTo(ExportResult.Failed)

            assertThat(destination.discarded).isEqualTo(1)
        }

    @Test
    fun `a document that cannot be closed properly removes the file`() =
        runTest {
            repo.pageable += listOf(sms(1))
            configure = { it.failOnFinish = IllegalStateException("flush failed") }
            val destination = Destination()

            assertThat(export(destination)).isEqualTo(ExportResult.Failed)

            assertThat(destination.discarded).isEqualTo(1)
        }

    @Test
    fun `a count the provider cannot give fails before any file is touched`() =
        runTest {
            repo.countFailure = SecurityException("no permission")
            val destination = Destination()

            assertThat(export(destination)).isEqualTo(ExportResult.Failed)

            assertThat(destination.opened).isEqualTo(0)
            assertThat(destination.discarded).isEqualTo(0)
        }

    @Test
    fun `a destination that cannot be opened is a failure and leaves nothing to keep`() =
        runTest {
            repo.pageable += listOf(sms(1))
            val destination = Destination().apply { failOpen = java.io.IOException("no space") }

            assertThat(export(destination)).isEqualTo(ExportResult.Failed)

            assertThat(destination.discarded).isEqualTo(1)
        }

    @Test
    fun `a cancelled export removes its file and stays cancelled`() =
        runTest {
            repo.pageable += (1L..1_200L).map { sms(it) }
            repo.onPage = { call -> if (call == 2) throw CancellationException("user left") }
            val destination = Destination()

            val thrown = runCatching { export(destination) }.exceptionOrNull()

            assertThat(thrown).isInstanceOf(CancellationException::class.java)
            assertThat(destination.discarded).isEqualTo(1)
        }

    private suspend fun export(
        destination: Destination,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ) = export.invoke(destination, onProgress)

    private companion object {
        const val NOW = 1_797_238_800_000L
    }
}
