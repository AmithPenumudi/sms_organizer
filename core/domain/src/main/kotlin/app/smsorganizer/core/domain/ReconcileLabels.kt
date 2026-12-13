package app.smsorganizer.core.domain

import app.smsorganizer.core.model.LabelRef
import app.smsorganizer.core.model.MessageKind

/**
 * Reconcile (TC-DB-03, `docs/04` §3, ADR-0019): removes the labels of messages
 * the provider no longer has, for deletes made **elsewhere** (another app, Android,
 * the user), and brings the cache of the threads they were in back in line.
 *
 * **What makes this safe is what it refuses to believe.** A provider that is
 * unreadable (no role, no permission, a null cursor) answers nothing, and "nothing"
 * must not be read as "every message was deleted":
 *
 * - it asks about **our** label ids, a page at a time (`existingIds`), never for the
 *   provider's own list; the label page is read **first**, so a message that arrives
 *   afterwards is not in it and cannot be deleted by a stale answer;
 * - **every provider failure ends the run before anything is deleted**: orphans are
 *   collected for the whole table first and deleted afterwards;
 * - **a run that would delete more than half of the labels, and more than
 *   [MASS_DELETE_FLOOR], deletes nothing** (hard, not soft: it would recur every
 *   night). The app's own deletes drop their own labels (`ForgetLabels`), so this
 *   is not in the way of auto-clean.
 *
 * It labels nothing (ADR-0019 §5) and reaches only [LabelMaintenance].
 */
class ReconcileLabels(
    private val messages: MessageRepository,
    private val maintenance: LabelMaintenance,
    private val refresh: RefreshConversationCategories,
) {
    /** What a run did. [orphans] is how many labels had no message; [deleted] is how many of them were removed. */
    data class Result(
        val outcome: Outcome,
        val examined: Int,
        val orphans: Int,
        val deleted: Int,
    )

    enum class Outcome {
        /** Ran to the end; every orphan, if any, was removed. */
        DONE,

        /** Would have deleted too much to be believed: nothing was deleted. */
        REFUSED,
    }

    suspend operator fun invoke(): Result {
        val total = maintenance.labelCount()
        val orphans = mutableListOf<LabelRef>()
        var examined = 0
        for (kind in MessageKind.entries) {
            var after = 0L
            while (true) {
                val page = maintenance.labelRefsAfter(kind, after, PAGE)
                if (page.isEmpty()) break
                check(page.last().ref.id > after) { "reconcile's cursor did not advance" }
                examined += page.size
                val present = messages.existingIds(kind, page.map { it.ref.id })
                orphans += page.filter { it.ref.id !in present }
                after = page.last().ref.id
            }
        }
        if (orphans.size > MASS_DELETE_FLOOR && orphans.size * 2 > total) {
            return Result(Outcome.REFUSED, examined, orphans.size, deleted = 0)
        }
        val threads = mutableSetOf<Long>()
        for (batch in orphans.chunked(PAGE)) {
            threads += maintenance.deleteLabels(batch.map { it.ref })
        }
        refresh(threads)
        return Result(Outcome.DONE, examined, orphans.size, deleted = orphans.size)
    }

    companion object {
        /** Labels read, and provider ids asked about, at a time. */
        const val PAGE = 500

        /** A run is only refused above this many orphans: a small database may lose most of itself legitimately. */
        const val MASS_DELETE_FLOOR = 100
    }
}
