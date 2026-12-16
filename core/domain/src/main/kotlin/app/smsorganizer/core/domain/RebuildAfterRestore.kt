package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.CLASSIFIER_VERSION
import app.smsorganizer.core.model.LabelRef
import app.smsorganizer.core.model.MessageKind

/**
 * Notices that the provider's messages are no longer the ones the labels were made for, and starts the scan again (step
 * 2.8f,
 * ADR-0034; `docs/04` "Keeping the two stores in sync", the restore row).
 *
 * **A restore does not only orphan labels, it can make them wrong.** If the platform reuses ids, label 5 now points at
 * a
 * *different* message that happens to have id 5: `existingIds` says it is there, reconcile keeps it, and that message
 * wears
 * another message's category. Counting orphans cannot see that, so this checks **identity**: for a sample of labels it
 * asks the
 * provider which thread each message is in now and compares it with the thread the label was filed under.
 *
 * **Every one of these must hold, or nothing happens:**
 * 1. a scan that is complete and current exists (otherwise a scan is going to run anyway) and there are labels;
 * 2. **the provider is alive**: it holds messages (a count above 0) and returns one when asked (a probe page). A user
 * who
 *    deleted everything, and a provider that cannot answer, are not a restore, and nothing is deleted for either;
 * 3. **more than half** of the judged sample is wrong, the same simple majority ADR-0019 uses. A sample with nothing to
 *    judge (every thread unknown) is not unanimous agreement and not disagreement: it does nothing.
 *
 * **A wrong trigger is cheap and loses nothing a user wrote**: everything this deletes is derived, and the scan puts it
 * back.
 * That is also why there is no threshold to justify beyond the majority, and why it terminates: after the rebuild the
 * labels
 * match by construction, so the sample reads zero wrong.
 *
 * **The sample is the lowest ids**, [SAMPLE] per table, the oldest labels: bounded, and the same ones every night. For
 * a restore
 * that replaces everything it is representative; for a partial one it may not be (ADR-0034 names it).
 *
 * **A mass delete made in another app looks the same** when it removes most of those oldest labels: it is treated as a
 * restore,
 * which costs one re-scan and also clears the orphans reconcile refuses to delete.
 */
class RebuildAfterRestore(
    private val messages: MessageRepository,
    private val maintenance: LabelMaintenance,
    private val scanState: ScanStateRepository,
    private val rebuild: LabelRebuild,
) {
    enum class Outcome {
        /** No scan to protect, no labels, or the sample agrees or has nothing to judge: nothing was changed. */
        NOT_NEEDED,

        /** The provider is empty or inconsistent: nothing was changed, and nothing is read as a restore. */
        PROVIDER_NOT_ALIVE,

        /** The labels were discarded and the scan reset; the ordinary scan rebuilds them. */
        REBUILT,
    }

    /** What a run saw. [wrong] counts labels whose message is gone or in another thread; [unknown] were not judged. */
    data class Result(
        val outcome: Outcome,
        val sampled: Int,
        val unknown: Int,
        val wrong: Int,
    )

    suspend operator fun invoke(): Result =
        when {
            !worthChecking() -> none(Outcome.NOT_NEEDED)
            !providerAlive() -> none(Outcome.PROVIDER_NOT_ALIVE)
            else -> judge()
        }

    /**
     * A complete scan from today's rules, and labels to compare: otherwise a scan runs anyway or there is nothing to
     * judge.
     */
    private suspend fun worthChecking(): Boolean {
        val state = scanState.state()
        val scanned = state != null && state.completedAt != null && state.classifierVersion == CLASSIFIER_VERSION
        return scanned && maintenance.labelCount() > 0
    }

    private suspend fun judge(): Result {
        var sampled = 0
        var unknown = 0
        var wrong = 0
        for (kind in MessageKind.entries) {
            val labels = maintenance.labelRefsAfter(kind, 0, SAMPLE)
            if (labels.isEmpty()) continue
            val now = messages.threadIdsOf(kind, labels.map { it.ref.id })
            sampled += labels.size
            val verdicts = labels.map { label -> verdictOn(label, now[label.ref.id]) }
            unknown += verdicts.count { it == Verdict.UNKNOWN }
            wrong += verdicts.count { it == Verdict.WRONG }
        }
        val judged = sampled - unknown
        // Nothing judged is nothing wrong, and 0 is not more than half of 0: no separate guard is needed.
        val restored = wrong * 2 > judged
        if (restored) rebuild.discardLabelsAndRestartScan(CLASSIFIER_VERSION)
        return Result(if (restored) Outcome.REBUILT else Outcome.NOT_NEEDED, sampled, unknown, wrong)
    }

    private enum class Verdict { AGREES, WRONG, UNKNOWN }

    /** [now] is null when the message is gone; a thread of 0 or below is "not filed" and says nothing. */
    private fun verdictOn(
        label: LabelRef,
        now: Long?,
    ) = when {
        now == null -> Verdict.WRONG
        now <= 0 -> Verdict.UNKNOWN
        now != label.threadId -> Verdict.WRONG
        else -> Verdict.AGREES
    }

    /**
     * Holds messages, and returns one when asked. A table that **counts** rows and **returns none** is a provider that
     * is not
     * telling the truth, and is not alive; every failure is an exception and ends the run with nothing deleted.
     */
    private suspend fun providerAlive(): Boolean {
        var anyRows = false
        for (kind in MessageKind.entries) {
            if (messages.count(kind) == 0) continue
            if (messages.page(kind, 0, 1).isEmpty()) return false
            anyRows = true
        }
        return anyRows
    }

    private fun none(outcome: Outcome) = Result(outcome, sampled = 0, unknown = 0, wrong = 0)

    companion object {
        /** Labels sampled per table: bounded, and the lowest ids. */
        const val SAMPLE = 200
    }
}
