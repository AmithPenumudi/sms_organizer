package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.CLASSIFIER_VERSION
import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.LabelWrite
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.ScanState
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SmsInput
import app.smsorganizer.core.model.ref
import kotlinx.coroutines.flow.first

/** How far a scan has got. [total] is an estimate (every message in every thread). */
data class ScanProgress(
    val processed: Int,
    val total: Int,
)

/**
 * Labels every message that arrived before the app could (FR-S6, step 2.2): the
 * whole inbox on first launch, and again whenever the rules change.
 *
 * **Resumable.** It reads each table in pages of [batchSize] by `_id`, writes the
 * labels of a page in one transaction, then moves the checkpoint past the page.
 * A scan that dies at batch 3 starts at batch 3 -- and a message labelled twice
 * is one label, because a label is replaced and not appended (`LabelRepository`).
 * The checkpoint is per table (`ScanState`).
 *
 * **When it runs is decided by the checkpoint and nothing else** (ADR-0016): no
 * completed scan, or one from other rules, means [isNeeded]. There is no
 * "first launch" flag and no "database was recreated" flag, because both are the
 * same state -- a checkpoint that is not there.
 *
 * **What it labels**: messages that were *received*, and are here. A message the
 * user sent is not classified, and a waiting MMS has no body yet (it is labelled
 * when it is downloaded). The checkpoint still moves past them.
 *
 * **A failure to *store* ends the scan; a failure to *classify* does not.** If
 * the database cannot be written, moving the checkpoint on would finish a scan
 * that labelled nothing and never run again, so the error is thrown and the
 * worker tries again from where it was. A message the classifier cannot read is
 * left without a label and reported, like the receive path (TC-UC-02).
 *
 * @param classify the classifier's `classify`, as a function (see `ProcessIncomingSms`).
 * @param now epoch milliseconds, for `classifiedAt` and the completion time.
 * @param reportFailure where a swallowed failure goes; no default.
 */
@Suppress("LongParameterList")
class ScanInbox(
    private val messages: MessageRepository,
    private val contacts: ContactRepository,
    private val classify: (SmsInput) -> Classification,
    private val labels: LabelRepository,
    private val scanState: ScanStateRepository,
    private val now: () -> Long,
    private val reportFailure: (String, Throwable) -> Unit,
    private val batchSize: Int = BATCH_SIZE,
) {
    /** True unless a scan with today's rules has completed. */
    suspend fun isNeeded(): Boolean = scanState.state().isCurrentAndComplete().not()

    /** Runs the scan from its checkpoint to the end, reporting after each page. */
    suspend operator fun invoke(onProgress: suspend (ScanProgress) -> Unit = {}) {
        var state = scanState.state()?.takeIf { it.classifierVersion == CLASSIFIER_VERSION } ?: freshState()
        if (state.completedAt != null) return

        val total = estimateTotal()
        var processed = 0
        val overrides = HashMap<SenderBlockKey, Category?>()
        val contactAddresses = HashMap<String, Boolean>()

        for (kind in MessageKind.entries) {
            // The cursor is a local that only ever grows, not a field read back
            // out of the checkpoint each time round: a scan that cannot go
            // backwards cannot go round for ever, whatever the checkpoint holds.
            var after = state.lastIdOf(kind)
            while (true) {
                val page = messages.page(kind, after, batchSize)
                if (page.isEmpty()) break
                // The provider is asked for ids above the cursor, so a page that
                // does not move past it is a broken contract, and failing is the
                // only answer that ends.
                check(page.last().id > after) { "A page of $kind did not move past id $after" }
                val writes =
                    page.mapNotNull { message -> labelOf(message, overrides, contactAddresses) }
                if (writes.isNotEmpty()) labels.saveAll(writes)
                after = page.last().id
                state = state.advanced(kind, after)
                scanState.save(state)
                processed += page.size
                onProgress(ScanProgress(processed, total))
            }
        }
        scanState.save(state.copy(completedAt = now()))
    }

    private suspend fun estimateTotal(): Int =
        runCatching { messages.observeConversations().first().sumOf { it.messageCount } }
            .onFailure { reportFailure("scanTotal", it) }
            .getOrDefault(0)

    private suspend fun labelOf(
        message: Message,
        overrides: MutableMap<SenderBlockKey, Category?>,
        contactAddresses: MutableMap<String, Boolean>,
    ): LabelWrite? {
        val skipped = message.box != MessageBox.INBOX || message.waiting != null
        return if (skipped) null else classified(message, overrides, contactAddresses)
    }

    private suspend fun classified(
        message: Message,
        overrides: MutableMap<SenderBlockKey, Category?>,
        contactAddresses: MutableMap<String, Boolean>,
    ): LabelWrite? {
        val sender = SenderParser.blockKey(message.address)
        // `getOrPut` would remember a null override as "not asked yet".
        val override =
            if (sender in overrides) {
                overrides.getValue(sender)
            } else {
                labels.senderOverride(sender).also { overrides[sender] = it }
            }
        val isContact = contactAddresses.getOrPut(message.address) { contacts.lookup(message.address) != null }
        val verdict =
            runCatching { classify(SmsInput(message.address, message.body, isContact, override)) }
                .onFailure { reportFailure("classify", it) }
                .getOrNull()
        return verdict?.let {
            LabelWrite(
                label =
                    MessageLabel(
                        message = message.ref,
                        threadId = message.threadId,
                        sender = sender,
                        classification = it,
                        classifierVersion = CLASSIFIER_VERSION,
                        classifiedAt = now(),
                    ),
                messageDate = message.timestamp,
            )
        }
    }

    private fun freshState() =
        ScanState(lastSmsId = 0, lastMmsId = 0, classifierVersion = CLASSIFIER_VERSION, completedAt = null)

    private fun ScanState?.isCurrentAndComplete() =
        this != null && completedAt != null && classifierVersion == CLASSIFIER_VERSION

    private fun ScanState.lastIdOf(kind: MessageKind) = if (kind == MessageKind.SMS) lastSmsId else lastMmsId

    private fun ScanState.advanced(
        kind: MessageKind,
        id: Long,
    ) = if (kind == MessageKind.SMS) copy(lastSmsId = id) else copy(lastMmsId = id)

    companion object {
        /** `02-architecture.md` §3.3: batches of 500. */
        const val BATCH_SIZE = 500
    }
}
