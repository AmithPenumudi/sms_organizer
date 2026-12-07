package app.smsorganizer.feature.search

import app.smsorganizer.core.model.MessageRef

/**
 * Semantics tags the search tests match on. They live here, not in the tests, so
 * that renaming one breaks compilation instead of quietly making a test assert
 * nothing.
 */
object SearchTestTags {
    const val FIELD = "search:field"
    const val BACK = "search:back"
    const val CLEAR = "search:clear"
    const val RESULTS = "search:results"
    const val PROMPT = "search:prompt"
    const val EMPTY = "search:empty"

    /**
     * The kind as well as the id, for the reason [MessageRef] exists at all:
     * both tables count `_id` from 1 (docs/04 §3), so a tag naming only the id
     * would match two rows of one list.
     */
    fun result(ref: MessageRef) = "search:result:${ref.kind.name}:${ref.id}"
}
