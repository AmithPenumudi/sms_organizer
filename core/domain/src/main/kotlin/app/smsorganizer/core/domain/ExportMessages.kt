package app.smsorganizer.core.domain

import app.smsorganizer.core.model.MessageKind
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/** What an export did, for the screen (and never carrying a body or a number). */
sealed interface ExportResult {
    /**
     * @property written messages in the file.
     * @property skipped messages left out because the file cannot represent them (an unknown box).
     * @property sanitised messages that had characters XML cannot hold replaced with U+FFFD.
     * @property mmsLeftOut picture and group messages **not** in the file: this version exports SMS only.
     */
    data class Done(
        val written: Int,
        val skipped: Int,
        val sanitised: Int,
        val mmsLeftOut: Int,
    ) : ExportResult

    /** Nothing usable was written, and what was written has been removed. */
    data object Failed : ExportResult
}

/**
 * Exports every SMS to a file the user picked, in the format SMS Backup & Restore writes (FR-B1, step 2.7a, ADR-0005).
 *
 * **Streaming**: it reads the provider [PAGE_SIZE] messages at a time and hands each to the writer, so memory is one
 * page
 * however long the history is. The count in the file's header comes from [MessageRepository.count], read first.
 *
 * **All or nothing**: a failure at any point (an unreadable provider, a full disk, a cancelled job) removes the file
 * ([BackupDestination.discard]) and reports [ExportResult.Failed]; a file that exists is a complete one. Failures are
 * reported by stage only, never with a message's text or number (CLAUDE.md).
 */
class ExportMessages(
    private val messages: MessageRepository,
    private val writers: BackupWriterFactory,
    private val now: () -> Long,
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
            val mms = messages.count(MessageKind.MMS)
            opened = true
            val out = destination.open()
            val result = out.use { write(it, total, mms, onProgress) }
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

    private suspend fun write(
        out: java.io.OutputStream,
        total: Int,
        mms: Int,
        onProgress: (Int, Int) -> Unit,
    ): ExportResult {
        val writer = writers.open(out, total, now())
        var written = 0
        var skipped = 0
        var afterId = 0L
        onProgress(0, total)
        while (true) {
            val page = messages.page(MessageKind.SMS, afterId, PAGE_SIZE)
            if (page.isEmpty()) break
            for (message in page) {
                if (writer.write(message)) written++ else skipped++
            }
            afterId = page.last().id
            onProgress(written + skipped, total)
        }
        writer.finish()
        return ExportResult.Done(written, skipped, writer.sanitised, mms)
    }

    companion object {
        /** Messages read and written at a time: the whole of an export's working set. */
        const val PAGE_SIZE = 500
    }
}
