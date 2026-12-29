package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ImportedMessage
import app.smsorganizer.core.model.ImportedMms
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
     * @property unsupported messages in a box this version does not know, or a waiting notification.
     * @property mmsImported how many of [imported] are picture or group messages (step 2.7d).
     * @property partsOmitted attachments the backup itself left out (too large, or lost on the phone it was made on):
     * the
     *   message was written with a line saying so in place of the attachment.
     */
    data class Done(
        val imported: Int,
        val duplicates: Int,
        val labelled: Int,
        val unsupported: Int,
        val mmsImported: Int = 0,
        val partsOmitted: Int = 0,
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
    /** Step 2.22: a received message imported into an archived thread brings it back (ADR-0050). */
    private val organised: ConversationMetaRepository,
    private val blockedSenders: BlockedSenderRepository,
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
                unsupported = file.report.unsupportedSkipped,
                mmsImported = counts.mmsImported,
                partsOmitted = counts.partsOmitted,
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
        var mmsImported = 0
        var partsOmitted = 0

        /** Threads already brought back this run (step 2.22): each is touched once, however many messages arrive. */
        val broughtBack = HashSet<Long>()
    }

    private class FileFacts(
        val keys: KeySet,
        val total: Int,
        val report: ReadReport,
    )

    private fun keyOf(message: ImportedMessage): BackupDedup.Key =
        when (message) {
            is ImportedSms -> BackupDedup.key(message)
            is ImportedMms -> BackupDedup.key(BackupDedup.identityOf(message))
        }

    /** Pass 1: reads every message, writes nothing, and remembers each one's key. */
    private fun validate(source: BackupSource): FileFacts =
        source.open().use { input ->
            val keys = KeySet()
            var total = 0
            val pass = reader.read(input)
            for (message in pass.messages) {
                keys.add(keyOf(message))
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
        val mmsTotal = messages.countMms().downloaded
        val total = messages.count(MessageKind.SMS) + mmsTotal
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
        done = indexPictureMessages(existing, done, total, onProgress)
        return labelled
    }

    /**
     * The provider's own picture and group messages, **by identity only** (no part bytes), so that one already on the
     * phone is not written again. Not labelled here: an MMS already on the phone without a label waits for the next
     * scan
     * (ADR-0028 §6 and docs/04's open item), where an SMS is labelled on a match.
     */
    private suspend fun indexPictureMessages(
        existing: KeySet,
        doneBefore: Int,
        total: Int,
        onProgress: (ImportProgress) -> Unit,
    ): Int {
        var done = doneBefore
        var afterId = 0L
        while (true) {
            val page = messages.exportableMmsPage(afterId, MMS_INDEX_PAGE)
            if (page.isEmpty()) break
            for (mms in page) existing.add(BackupDedup.key(BackupDedup.identityOf(mms)))
            afterId = page.last().id
            done += page.size
            onProgress(ImportProgress.Checking(done, total))
        }
        return done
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
            for (message in reader.read(input).messages) {
                seen++
                if (existing.add(keyOf(message))) accept(message, batch, labeller, counts) else counts.duplicates++
                if (batch.size == BATCH_SIZE) flush(batch, labeller, counts)
                if (seen % PROGRESS_EVERY == 0) onProgress(ImportProgress.Importing(seen, total))
            }
        }
        flush(batch, labeller, counts)
        onProgress(ImportProgress.Importing(total, total))
    }

    /** A message that is not already there: a text waits for its batch, a picture is written at once. */
    private suspend fun accept(
        message: ImportedMessage,
        batch: MutableList<ImportedSms>,
        labeller: MessageLabeller,
        counts: Counts,
    ) {
        when (message) {
            is ImportedSms -> batch += message
            is ImportedMms -> writePicture(message, labeller, counts)
        }
    }

    /** One picture or group message: written whole, labelled, and with its omitted attachments counted. */
    private suspend fun writePicture(
        mms: ImportedMms,
        labeller: MessageLabeller,
        counts: Counts,
    ) {
        val stored = checkNotNull(messages.importMms(mms)) { "the provider refused a picture message" }
        organised.bringBackReceived(listOf(stored), counts.broughtBack, blockedSenders, reportFailure)
        counts.imported++
        counts.mmsImported++
        counts.partsOmitted += mms.parts.count { it.omitted }
        val write = labeller.labelOf(stored)
        if (write != null) {
            labels.saveAll(listOf(write))
            counts.labelled++
        }
    }

    private suspend fun flush(
        batch: MutableList<ImportedSms>,
        labeller: MessageLabeller,
        counts: Counts,
    ) {
        if (batch.isEmpty()) return
        val stored = messages.importSms(batch.toList())
        organised.bringBackReceived(stored, counts.broughtBack, blockedSenders, reportFailure)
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

        /** Pictures indexed 200 at a time: identities only, no bytes, so a page is small. */
        private const val MMS_INDEX_PAGE = 200
    }
}
