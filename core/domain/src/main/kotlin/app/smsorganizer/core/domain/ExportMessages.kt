package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ExportableMms
import app.smsorganizer.core.model.MessageKind
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/** What an export did, for the screen (and never carrying a body or a number). */
sealed interface ExportResult {
    /**
     * @property written text messages in the file.
     * @property skipped messages left out because the file cannot represent them (an unknown box).
     * @property sanitised messages that had characters XML cannot hold replaced with U+FFFD.
     * @property mmsWritten picture and group messages in the file (step 2.7d).
     * @property mmsWaiting picture messages **not** in the file because they are still waiting at the carrier and were
     *   never downloaded: there is nothing of them on the phone to save.
     * @property partsLeftOut attachments **not** in the file, because they were over [ExportMessages.MAX_PART_BYTES] or
     *   the phone had lost their file. Their messages are in the file, with their text and their other parts.
     */
    data class Done(
        val written: Int,
        val skipped: Int,
        val sanitised: Int,
        val mmsWritten: Int = 0,
        val mmsWaiting: Int = 0,
        val partsLeftOut: Int = 0,
    ) : ExportResult

    /** Nothing usable was written, and what was written has been removed. */
    data object Failed : ExportResult
}

/**
 * Exports every SMS and every downloaded MMS to a file the user picked, in the format SMS Backup & Restore writes
 * (FR-B1, steps 2.7a and 2.7d, ADR-0005, ADR-0028).
 *
 * **Streaming**: it reads the provider [PAGE_SIZE] messages at a time and hands each to the writer, so memory is one
 * page however long the history is. **An MMS page is [MMS_EXPORT_PAGE] and holds no bytes**: each part's bytes are
 * read when its message is written and dropped with it, so the peak is one message's attachments. The count in the
 * file's header comes from [MessageRepository.count] and [MessageRepository.countMms], read first.
 *
 * **All or nothing**: a failure at any point (an unreadable provider, a full disk, a cancelled job) removes the file
 * ([BackupDestination.discard]) and reports [ExportResult.Failed]; a file that exists is a complete one. Failures are
 * reported by stage only, never with a message's text or number (CLAUDE.md).
 *
 * The work, **base64 of megabytes included**, runs on [dispatcher] (docs/10 §6 rule 6).
 */
class ExportMessages(
    private val messages: MessageRepository,
    private val writers: BackupWriterFactory,
    private val now: () -> Long,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val reportFailure: (String, Throwable) -> Unit,
) {
    @Suppress("TooGenericExceptionCaught")
    suspend operator fun invoke(
        destination: BackupDestination,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): ExportResult {
        var opened = false
        return try {
            val total = messages.count(MessageKind.SMS)
            val mms = messages.countMms()
            opened = true
            val out = destination.open()
            val result = withContext(dispatcher) { out.use { write(it, total, mms, onProgress) } }
            result
        } catch (cancelled: CancellationException) {
            if (opened) withContext(NonCancellable) { destination.discard() }
            throw cancelled
        } catch (failure: Exception) {
            reportFailure("exportMessages", failure)
            if (opened) withContext(NonCancellable) { destination.discard() }
            ExportResult.Failed
        }
    }

    private class Progress(
        val total: Int,
        val report: (Int, Int) -> Unit,
    ) {
        var done = 0

        fun advance() {
            done++
            report(done, total)
        }
    }

    private suspend fun write(
        out: java.io.OutputStream,
        smsTotal: Int,
        mms: MmsCounts,
        onProgress: (Int, Int) -> Unit,
    ): ExportResult {
        val writer = writers.open(out, smsTotal + mms.downloaded, now())
        val progress = Progress(smsTotal + mms.downloaded, onProgress)
        var written = 0
        var skipped = 0
        var afterId = 0L
        onProgress(0, progress.total)
        while (true) {
            val page = messages.page(MessageKind.SMS, afterId, PAGE_SIZE)
            if (page.isEmpty()) break
            for (message in page) {
                if (writer.write(message)) written++ else skipped++
            }
            afterId = page.last().id
            progress.done += page.size
            onProgress(progress.done, progress.total)
        }
        val counts = writeMms(writer, progress)
        writer.finish()
        return ExportResult.Done(
            written = written,
            skipped = skipped + counts.skipped,
            sanitised = writer.sanitised,
            mmsWritten = counts.written,
            mmsWaiting = mms.waiting,
            partsLeftOut = counts.partsLeftOut,
        )
    }

    /** The bytes of this message's non-text parts, read now; one that does not fit or is gone is counted. */
    private suspend fun readParts(
        mms: ExportableMms,
        tally: MmsTally,
    ): Map<Long, ByteArray> {
        val data = HashMap<Long, ByteArray>()
        for (part in mms.parts.filter { it.text == null }) {
            when (val read = messages.readPart(part.id, MAX_PART_BYTES)) {
                is PartRead.Bytes -> data[part.id] = read.data
                PartRead.TooLarge, PartRead.Missing -> tally.partsLeftOut++
            }
        }
        return data
    }

    private class MmsTally {
        var written = 0
        var skipped = 0
        var partsLeftOut = 0
    }

    private suspend fun writeMms(
        writer: BackupWriter,
        progress: Progress,
    ): MmsTally {
        val tally = MmsTally()
        var afterId = 0L
        while (true) {
            val page = messages.exportableMmsPage(afterId, MMS_EXPORT_PAGE)
            if (page.isEmpty()) break
            for (mms in page) {
                val data = readParts(mms, tally)
                if (writer.writeMms(mms, data)) tally.written++ else tally.skipped++
                progress.advance()
            }
            afterId = page.last().id
        }
        return tally
    }

    companion object {
        /** Messages read and written at a time: the whole of an export's working set. */
        const val PAGE_SIZE = 500

        /**
         * The largest part whose bytes go in the file: 6 MiB. A part is live in about five forms at once while it is
         * written, so this is a 32 MiB peak (ADR-0028 has the arithmetic). Fixed, not read from the device.
         */
        const val MAX_PART_BYTES = 6 * 1024 * 1024
    }
}
