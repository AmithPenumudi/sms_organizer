package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ImportedSms
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.ref
import kotlin.coroutines.cancellation.CancellationException

/** Where an import is, for a progress bar and never carrying a message (step 2.7b). */
sealed interface ImportProgress {
    data object Validating : ImportProgress

    data class Checking(
        val done: Int,
        val total: Int,
    ) : ImportProgress

    data class Importing(
        val done: Int,
        val total: Int,
    ) : ImportProgress
}

/** What an import did. Nothing here carries a body or a number. */
sealed interface ImportResult {
    /**
     * @property imported messages written.
     * @property duplicates messages already in the provider, or repeated in the file, and so not written.
     * @property labelled messages given a label, written now or found without one.
     * @property mmsInFile picture and group messages in the file, **not** imported (step 2.7d).
     * @property unsupported messages in a box this version does not know.
     */
    data class Done(
        val imported: Int,
        val duplicates: Int,
        val labelled: Int,
        val mmsInFile: Int,
        val unsupported: Int,
    ) : ImportResult

    /** Only the default SMS app may write messages, so nothing was opened (FR-M13, TC-BAK-05). */
    data object NotDefaultApp : ImportResult

    /** The file cannot be read: **nothing was written** (TC-BAK-06). */
    data class Unreadable(
        val reason: String,
    ) : ImportResult

    /**
     * Writing stopped part-way. [imported] were written; running the same file again adds only the rest
     * (de-duplication),
     * which is the recovery.
     */
    data class Failed(
        val imported: Int,
    ) : ImportResult
}

/**
 * Imports a backup file into the provider (FR-B2, step 2.7b, ADR-0025).
 *
 * In order: the **role gate** (before the file is opened); **pass 1**, which reads the whole file and writes
 * nothing, so an
 * unreadable one fails with the provider untouched; a read of the provider's own messages to build the
 * de-duplication key
 * set, labelling any matched received message that has no label; and **pass 2**, which writes what is not already
 * there in
 * batches and **labels what it writes, with no notification**. A re-run of the same file completes an interrupted one.
 *
 * Failures are reported by stage, never with a message's text or number.
 */
@Suppress("LongParameterList")
class ImportMessages(
    private val defaultSmsApp: DefaultSmsAppRepository,
    private val reader: BackupReader,
    private val messages: MessageRepository,
    private val labels: LabelRepository,
    private val newLabeller: () -> MessageLabeller,
    private val reportFailure: (String, Throwable) -> Unit,
) {
    @Suppress("TooGenericExceptionCaught")
    suspend operator fun invoke(
        source: BackupSource,
        onProgress: (ImportProgress) -> Unit = {},
    ): ImportResult {
        if (!defaultSmsApp.isDefaultSmsApp()) return ImportResult.NotDefaultApp

        val counts = Counts()
        return try {
            onProgress(ImportProgress.Validating)
            val file = validate(source)
            val labeller = newLabeller()
            var labelled = 0
            val existing = KeySet()
            labelled += indexProvider(file.keys, existing, labeller, onProgress)

            write(source, existing, labeller, file.total, counts, onProgress)
            labelled += counts.labelled
            ImportResult.Done(
                imported = counts.imported,
                duplicates = counts.duplicates,
                labelled = labelled,
                mmsInFile = file.report.mmsSkipped,
                unsupported = file.report.unsupportedSkipped,
            )
        } catch (unreadable: BackupFormatException) {
            reportFailure("importUnreadable", unreadable)
            ImportResult.Unreadable(unreadable.reason)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            reportFailure("importMessages", failure)
            ImportResult.Failed(counts.imported)
        }
    }

    private class Counts {
        var imported = 0
        var duplicates = 0
        var labelled = 0
    }

    private class FileFacts(
        val keys: KeySet,
        val total: Int,
        val report: ReadReport,
    )

    /** Pass 1: reads every message, writes nothing, and remembers each one's key. */
    private fun validate(source: BackupSource): FileFacts =
        source.open().use { input ->
            val keys = KeySet()
            var total = 0
            val pass = reader.read(input)
            for (sms in pass.messages) {
                keys.add(BackupDedup.key(sms))
                total++
            }
            FileFacts(keys, total, pass.report)
        }

    /**
     * Reads the provider's own SMS a page at a time into [existing], and labels any received message that the file also
     * holds and that has **no label** (which is what makes an interrupted import resumable to a complete result).
     */
    private suspend fun indexProvider(
        fileKeys: KeySet,
        existing: KeySet,
        labeller: MessageLabeller,
        onProgress: (ImportProgress) -> Unit,
    ): Int {
        val total = messages.count(MessageKind.SMS)
        var done = 0
        var afterId = 0L
        var labelled = 0
        onProgress(ImportProgress.Checking(0, total))
        while (true) {
            val page = messages.page(MessageKind.SMS, afterId, PAGE_SIZE)
            if (page.isEmpty()) break
            for (message in page) existing.add(BackupDedup.key(message))
            labelled += labelMatched(page, fileKeys, labeller)
            afterId = page.last().id
            done += page.size
            onProgress(ImportProgress.Checking(done, total))
        }
        return labelled
    }

    private suspend fun labelMatched(
        page: List<Message>,
        fileKeys: KeySet,
        labeller: MessageLabeller,
    ): Int {
        // `MessageLabeller` itself leaves anything but a received message alone, so no box test here.
        val matched = page.filter { BackupDedup.key(it) in fileKeys }
        if (matched.isEmpty()) return 0
        val already = labels.classificationsOf(matched.map { it.ref }).keys
        val writes = matched.filter { it.ref !in already }.mapNotNull { labeller.labelOf(it) }
        if (writes.isNotEmpty()) labels.saveAll(writes)
        return writes.size
    }

    /** Pass 2: writes what is not there, [BATCH_SIZE] at a time, labelling each batch as it goes. */
    private suspend fun write(
        source: BackupSource,
        existing: KeySet,
        labeller: MessageLabeller,
        total: Int,
        counts: Counts,
        onProgress: (ImportProgress) -> Unit,
    ) {
        val batch = ArrayList<ImportedSms>(BATCH_SIZE)
        var seen = 0
        onProgress(ImportProgress.Importing(0, total))
        source.open().use { input ->
            for (sms in reader.read(input).messages) {
                seen++
                if (existing.add(BackupDedup.key(sms))) batch += sms else counts.duplicates++
                if (batch.size == BATCH_SIZE) flush(batch, labeller, counts)
                if (seen % PROGRESS_EVERY == 0) onProgress(ImportProgress.Importing(seen, total))
            }
        }
        flush(batch, labeller, counts)
        onProgress(ImportProgress.Importing(total, total))
    }

    private suspend fun flush(
        batch: MutableList<ImportedSms>,
        labeller: MessageLabeller,
        counts: Counts,
    ) {
        if (batch.isEmpty()) return
        val stored = messages.importSms(batch.toList())
        counts.imported += stored.size
        val writes = stored.mapNotNull { labeller.labelOf(it) }
        if (writes.isNotEmpty()) labels.saveAll(writes)
        counts.labelled += writes.size
        batch.clear()
    }

    companion object {
        const val BATCH_SIZE = 100
        const val PAGE_SIZE = 500
        private const val PROGRESS_EVERY = 50
    }
}
