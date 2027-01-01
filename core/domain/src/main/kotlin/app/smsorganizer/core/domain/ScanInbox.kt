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

/**
 * How far a scan has got: [processed] messages passed of the [total] **this run** has to pass (step 2.32). A scan
 * resumed from a checkpoint counts from 0 against what is left, not against the whole inbox. [total] is 0 when the
 * provider could not say, which draws no bar rather than a wrong one.
 */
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
    private val reuseWindow: Int = REUSE_WINDOW,
) {
    /** True unless a scan with today's rules has completed. */
    suspend fun isNeeded(): Boolean = scanState.state().isCurrentAndComplete().not()

    /** Runs the scan from its checkpoint to the end, reporting after each page. */
    suspend operator fun invoke(onProgress: suspend (ScanProgress) -> Unit = {}) {
        var state = scanState.state()?.takeIf { it.classifierVersion == CLASSIFIER_VERSION } ?: freshState()
        if (state.completedAt != null) return

        val total = estimateTotal(state)
        var processed = 0
        val labeller = MessageLabeller(contacts, classify, labels, now, reportFailure)

        for (kind in MessageKind.entries) {
            state =
                labelAbove(kind, state, labeller) { page ->
                    processed += page.size
                    onProgress(ScanProgress(processed, total))
                }
        }
        scanState.save(state.copy(completedAt = now()))
    }

    /**
     * **Looks again** (step 2.8d, ADR-0033): labels what entered the provider **above the checkpoint of a completed
     * scan**,
     * and returns how many messages it passed.
     *
     * A completed scan used to be the end of the scan for ever: only the scan, an import and this app's own receiver
     * write
     * labels, so every message that arrived while **another app** held the SMS role was never labelled, and a
     * conversation
     * that began after the scan had no category cache entry at all. This reads the same pages from the same checkpoint
     * and
     * moves it on; a message this app's receiver already labelled is simply labelled again (a label is replaced, not
     * appended).
     *
     * **Only for a scan that is complete and current.** An unfinished scan, or one from older rules, is [invoke]'s job,
     * and
     * a catch-up that wrote labels behind its back would race it. **`completedAt` is left as it was**: this never
     * un-completes a scan, so [isNeeded] stays false and nothing queues a visible scan. **Resumable by the same
     * checkpoint**,
     * written after every page. **Deletes nothing** and reads no estimate of the inbox: it is silent.
     *
     * **It also looks a bounded way back** (step 2.31, `TC-SCAN-17`): `content://sms` **reuses** an id after a delete
     * (observed on an API 34 emulator on 2026-12-30, docs/07 row 2.8d-a; `content://mms` did not), so a message that
     * arrives on a reused id sits *below* the checkpoint. Only the **top** ids are reused -- the next id is the highest
     * remaining plus one -- so the catch-up re-reads the [reuseWindow] ids under each checkpoint and relabels the ones
     * whose label **cannot be about them**: no label, or a label written before the message arrived
     * ([LabelRepository.classifiedAtOf]). A label as new as its message is left alone, so a launch that finds nothing
     * still writes nothing.
     *
     * **The precondition, stated and not talked up:** a reused id deeper than [reuseWindow] ids below the checkpoint is
     * not seen -- it takes deleting that many of the *newest* messages and then receiving one. Step 2.8f does not catch
     * it either: `RebuildAfterRestore` samples the lowest labels and triggers on a majority being wrong, and this
     * defect makes one wrong label at the top. Whether a phone's provider recycles ids this way is not established.
     *
     * **Returns the messages it passed above the checkpoint**, which is not a count of what it relabelled.
     */
    suspend fun catchUp(): Int {
        var state = scanState.state()?.takeIf { it.isCurrentAndComplete() } ?: return 0
        var passed = 0
        val labeller = MessageLabeller(contacts, classify, labels, now, reportFailure)
        for (kind in MessageKind.entries) {
            val checkpoint = state.lastIdOf(kind)
            state =
                labelAbove(kind, state, labeller, startAfter = (checkpoint - reuseWindow).coerceAtLeast(0)) { page ->
                    passed += page.count { it.id > checkpoint }
                }
        }
        return passed
    }

    /**
     * Reads [kind] in pages from its checkpoint to the end, labels each page in one transaction and moves the
     * checkpoint
     * past it. The cursor is a local that only ever grows, so a scan that cannot go backwards cannot go round for ever.
     */
    private suspend fun labelAbove(
        kind: MessageKind,
        scan: ScanState,
        labeller: MessageLabeller,
        startAfter: Long = scan.lastIdOf(kind),
        afterPage: suspend (List<Message>) -> Unit,
    ): ScanState {
        var state = scan
        val checkpoint = scan.lastIdOf(kind)
        var after = startAfter
        while (true) {
            val page = messages.page(kind, after, batchSize)
            if (page.isEmpty()) break
            // The provider is asked for ids above the cursor, so a page that
            // does not move past it is a broken contract, and failing is the
            // only answer that ends.
            check(page.last().id > after) { "A page of $kind did not move past id $after" }
            val writes = (newOrStale(page, checkpoint)).mapNotNull { message -> labeller.labelOf(message) }
            if (writes.isNotEmpty()) labels.saveAll(writes)
            after = page.last().id
            // Never backwards: a read that began below the checkpoint (step 2.31) must not pull it down.
            val moved = state.advanced(kind, maxOf(after, checkpoint))
            // Only a checkpoint that moved is written: a launch that re-read the window and found nothing new
            // writes nothing (ADR-0033's silence).
            if (moved != state) {
                state = moved
                scanState.save(state)
            }
            afterPage(page)
        }
        return state
    }

    /**
     * What on this page needs labelling: everything above [checkpoint], and of what is at or below it only the messages
     * whose label cannot be about them (step 2.31): none stored, or one written before the message arrived. Asked in
     * one query per page, and only when the page reaches below the checkpoint, so the common read costs nothing extra.
     */
    private suspend fun newOrStale(
        page: List<Message>,
        checkpoint: Long,
    ): List<Message> {
        val below = page.filter { it.id <= checkpoint }
        if (below.isEmpty()) return page
        val labelledAt = labels.classifiedAtOf(below.map { it.ref })
        val stale = below.filter { (labelledAt[it.ref] ?: Long.MIN_VALUE) < it.timestamp }.toSet()
        return page.filter { it.id > checkpoint || it in stale }
    }

    /** What this run has to pass: every row above each table's checkpoint; the whole inbox for a fresh scan. */
    private suspend fun estimateTotal(from: ScanState): Int =
        runCatching { MessageKind.entries.sumOf { messages.countAbove(it, from.lastIdOf(it)) } }
            .onFailure { reportFailure("scanTotal", it) }
            .getOrDefault(0)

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

        /**
         * How many ids under each checkpoint the catch-up reads again (step 2.31). One page: a reused id sits within as
         * many ids of the top as there were newest messages deleted, and 500 is the number of the newest messages it
         * would take to hide one. A bound for cost, not a measurement of any phone.
         */
        const val REUSE_WINDOW = 500
    }
}
