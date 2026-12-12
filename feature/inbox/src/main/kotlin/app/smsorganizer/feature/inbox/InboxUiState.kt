package app.smsorganizer.feature.inbox

import app.smsorganizer.core.model.ConversationSummary

data class InboxUiState(
    val conversations: List<ConversationSummary> = emptyList(),
    val isLoading: Boolean = true,
    val pendingCount: Int = 0,
    val selected: Set<Long> = emptySet(),
) {
    val isEmpty: Boolean get() = !isLoading && conversations.isEmpty()

    /**
     * Whether a delete is waiting out its undo window.
     *
     * Derived from [pendingCount] rather than stored beside it: two fields for
     * one fact can disagree, and this one decides whether the undo bar is up.
     */
    val isDeletePending: Boolean get() = pendingCount > 0

    /**
     * Whether the screen is in selection mode (step 1.7d).
     *
     * Derived and not stored, so there is no way to be in selection mode with
     * nothing selected -- a state whose top bar would offer Delete and Mark
     * read for no conversations.
     */
    val isSelecting: Boolean get() = selected.isNotEmpty()
}

/**
 * The one place the three inputs of this screen become one state.
 *
 * A top-level function rather than a method on [InboxViewModel] because it is
 * the whole of what the ViewModel's `combine` does and the ViewModel's own
 * initial value: written out twice it was a second statement of what "still
 * loading" looks like, identical by coincidence, which is how a mutation that
 * made it never report loading survived a whole suite in step 1.6c.
 */
internal fun stateFrom(
    rows: List<ConversationSummary>?,
    hidden: Set<Long>,
    chosen: Set<Long>,
) = InboxUiState(
    conversations = rows.orEmpty().filterNot { it.threadId in hidden },
    isLoading = rows == null,
    pendingCount = hidden.size,
    // A conversation whose delete is pending is off the screen, so it cannot
    // be in the selection the top bar counts either.
    selected = chosen - hidden,
)

/** Whether [threadId] has a message newer than [since] in this list. */
internal fun List<ConversationSummary>.hasNewerMessage(
    threadId: Long,
    since: Long,
): Boolean = any { it.threadId == threadId && it.timestamp > since }

sealed interface InboxEvent {
    data class OpenConversation(
        val threadId: Long,
    ) : InboxEvent

    data object ComposeNew : InboxEvent

    data object Search : InboxEvent

    data object OpenBlocked : InboxEvent

    /**
     * Settings (FR-U1, step 1.8). The screen and its route landed in 1.8;
     * only the way in was left, because `feature:inbox` was being rewritten
     * here at the same time (docs/06 §1.8).
     */
    data object OpenSettings : InboxEvent

    /**
     * Undo is still an event, where `DeleteConversation` is not: deleting is a
     * **selection** since step 1.7d -- [ToggleSelection] then [DeleteSelected],
     * which is the only path the screen has -- but the Undo bar is a button in
     * the inbox's own chrome and has nothing to toggle.
     */
    data object UndoDelete : InboxEvent

    /** Selection mode (step 1.7d, FR-M18). */
    data class ToggleSelection(
        val threadId: Long,
    ) : InboxEvent

    data object ClearSelection : InboxEvent

    data object DeleteSelected : InboxEvent

    data object MarkSelectedRead : InboxEvent

    data object MarkEverythingRead : InboxEvent
}
