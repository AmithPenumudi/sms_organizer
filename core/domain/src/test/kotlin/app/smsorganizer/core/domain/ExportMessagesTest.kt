package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * The export use case (FR-B1, step 2.7a): it **streams** (a page at a time, never the list), it reports the header count,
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
            failAt?.let { if (written.size + 1 >= it) throw IllegalStateException("disk full") }
            if (unknownBoxes && message.box == MessageBox.UNKNOWN) return false
            written += message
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
    private val export = ExportMessages(repo, factory, { NOW }) { stage, _ -> failures += stage }

    private fun sms(
        id: Long,
        box: MessageBox = MessageBox.INBOX,
    ) = Message(id, 1, "+919876500000", "text $id", NOW - id, box = box, isRead = true)

    private fun mms(id: Long) = sms(id).copy(kind = MessageKind.MMS)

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
            assertThat(result).isEqualTo(ExportResult.Done(written = 1_200, skipped = 0, sanitised = 0, mmsLeftOut = 0))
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

    @Test
    fun `picture messages are not in the file, and the result says how many were left out`() =
        runTest {
            repo.pageable += listOf(sms(1), sms(2), mms(1), mms(2), mms(3))

            val result = export(Destination()) as ExportResult.Done

            assertThat(result.written).isEqualTo(2)
            assertThat(result.mmsLeftOut).isEqualTo(3)
            assertThat(made!!.written.map { it.kind }.distinct()).containsExactly(MessageKind.SMS)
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
