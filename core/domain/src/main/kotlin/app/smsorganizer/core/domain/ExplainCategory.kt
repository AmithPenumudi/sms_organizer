package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.CategoryExplanation
import app.smsorganizer.core.model.CategoryExplanation.Basis
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.Reason

/**
 * "Why this category?" (FR-S9, step 2.2d): reads back what the classifier recorded for the
 * conversation's **latest** message, which is the message the tab was decided by
 * (`docs/05` §7, ADR-0017). Read-only; it classifies nothing.
 *
 * - A **group** is always Personal and has no sender, so no label is read.
 * - A conversation whose latest message has **no label yet** (a scan has not
 *   reached it) is shown under Personal and says so, rather than inventing a
 *   reason.
 * - A conversation with **nothing received** in it has no latest message to read, and
 *   says so in other words (step 2.34): it will never be sorted, which "not sorted yet"
 *   would deny.
 * - **FR-S9 asks for more than this**: it said each *message* can show why, and
 *   this answers for the *conversation*, by the message that decided its tab. A
 *   per-message answer is not built (docs/01 FR-S9 says so).
 * - The user's own move is a label like any other (`USER_OVERRIDE`), so "because
 *   you moved this sender" needs no second source.
 */
class ExplainCategory(
    private val labels: LabelRepository,
) {
    /**
     * @param latest the newest **received** message of the thread, or null if nothing has been received in it -- a
     *   thread of only sent messages, or none. Not the newest message of any box: only a received message is ever
     *   classified, so the user's own reply, sent last, can never have a label and would read as "not sorted yet" for
     *   ever (step 2.34).
     */
    suspend operator fun invoke(
        latest: MessageRef?,
        isGroup: Boolean,
    ): CategoryExplanation =
        when {
            isGroup -> CategoryExplanation(Category.PERSONAL, Basis.GROUP)

            // Nothing received: nothing will ever be classified, so there is no sorting to wait for.
            latest == null -> CategoryExplanation(Category.PERSONAL, Basis.NOTHING_RECEIVED)

            else -> explained(latest)
        }

    private suspend fun explained(latest: MessageRef): CategoryExplanation {
        val classification = labels.classificationOf(latest)
        return if (classification == null) {
            CategoryExplanation(Category.PERSONAL, Basis.NOT_SORTED_YET)
        } else {
            CategoryExplanation(classification.category, basisOf(classification.reason))
        }
    }

    private fun basisOf(reason: Reason): Basis =
        when (reason) {
            Reason.USER_OVERRIDE -> Basis.YOUR_CHOICE
            Reason.CONTACT -> Basis.CONTACT
            Reason.DLT_SUFFIX -> Basis.DLT_SUFFIX
            Reason.CONTENT -> Basis.CONTENT
            Reason.NUMBER_CONTENT -> Basis.NUMBER_CONTENT
            Reason.ML -> Basis.ML
            Reason.PHONE_NUMBER -> Basis.PHONE_NUMBER
            Reason.DEFAULT -> Basis.DEFAULT
        }
}
