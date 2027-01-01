package app.smsorganizer.feature.inbox

import app.smsorganizer.core.domain.ScanProgress
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.ContactTarget
import app.smsorganizer.core.model.ConversationSummary

/** What the screen is showing rather than what it holds: the tab, the scan, the offers to undo a move or an archive. */
internal data class InboxView(
    val tab: Category = Category.PERSONAL,
    val scan: ScanProgress? = null,
    val moved: MovedNotice? = null,
    val archived: ArchivedNotice? = null,
)

/** What the undo bar says after an archive: how many conversations went to the Archived folder. */
data class ArchivedNotice(
    val count: Int,
)

/** What the undo bar says after a move: where the conversations went. */
data class MovedNotice(
    val to: Category,
)

data class InboxUiState(
    /** The conversations in the tab being shown, minus any waiting out a delete. */
    val conversations: List<ConversationSummary> = emptyList(),
    val tab: Category = Category.PERSONAL,
    /**
     * Unread **conversations** per tab (FR-S2) -- not unread messages: the inbox
     * is read as conversations, and a per-conversation count of unread messages
     * (FR-M19) is a different number that arrives with 2.5. A conversation
     * waiting out its delete is in no tab's count.
     */
    val unreadByTab: Map<Category, Int> = emptyMap(),
    /** Null when no scan is queued or running (TC-SCAN-02). */
    val scan: ScanProgress? = null,
    val isLoading: Boolean = true,
    val pendingCount: Int = 0,
    val selected: Set<Long> = emptySet(),
    /** Whether any tab has a conversation, so an empty *tab* is not mistaken for an empty phone. */
    val hasAnyConversation: Boolean = conversations.isNotEmpty(),
    /**
     * Whether any selected conversation has a sender that can be moved: a group has
     * none (it is always Personal), so a selection of groups cannot offer "Move to...".
     */
    val canMoveSelection: Boolean = false,
    /** A move waiting out its undo window, or null. The move is already made; this is the offer to take it back. */
    val moved: MovedNotice? = null,
    /** An archive waiting out its offer to take it back, or null. Already done: archiving is not deferred. */
    val archived: ArchivedNotice? = null,
    /** Every selected conversation is pinned, so the selection's pin action is *Unpin*. */
    val selectionPinned: Boolean = false,
    /** Every selected conversation is muted, so the selection's mute action is *Unmute*. */
    val selectionMuted: Boolean = false,
    /**
     * What the contacts app can be asked about the one selected conversation's sender (FR-M17, step 2.43). Null
     * unless exactly one is selected, and for a sender who cannot be a contact.
     */
    val selectionContact: ContactTarget? = null,
) {
    /** The phone has no conversations at all. */
    val isEmpty: Boolean get() = !isLoading && !hasAnyConversation

    /** This tab is empty and another is not. */
    val isTabEmpty: Boolean get() = !isLoading && hasAnyConversation && conversations.isEmpty()

    fun unread(category: Category): Int = unreadByTab[category] ?: 0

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
    view: InboxView = InboxView(),
): InboxUiState {
    val tab = view.tab
    val shown = rows.orEmpty().filterNot { it.threadId in hidden }
    val selection = shown.filter { it.threadId in chosen }
    return InboxUiState(
        conversations = shown.filter { it.category == tab },
        tab = tab,
        unreadByTab = shown.filterNot { it.isRead }.groupingBy { it.category }.eachCount(),
        scan = view.scan,
        isLoading = rows == null,
        pendingCount = hidden.size,
        // A conversation whose delete is pending is off the screen, so it cannot
        // be in the selection the top bar counts either.
        selected = chosen - hidden,
        hasAnyConversation = shown.isNotEmpty(),
        canMoveSelection = shown.any { it.threadId in chosen && it.sender != null },
        moved = view.moved,
        archived = view.archived,
        selectionMuted = selection.isNotEmpty() && selection.all { it.isMuted },
        selectionPinned = selection.isNotEmpty() && selection.all { it.isPinned },
        selectionContact = selection.singleOrNull()?.takeIf { chosen.size == 1 }?.contactTarget,
    )
}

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

    data object MarkSelectedUnread : InboxEvent

    data object MarkEverythingRead : InboxEvent

    /** "Move to..." on the selection (FR-S5). The move is made at once; undo takes it back. */
    data class MoveSelected(
        val to: Category,
    ) : InboxEvent

    data object UndoMove : InboxEvent

    /** Pin the selection, or unpin it when every selected conversation is already pinned (FR-M16). */
    data object PinSelected : InboxEvent

    /** Mute the selection, or unmute it when every selected conversation is muted (FR-M19). */
    data object MuteSelected : InboxEvent

    /** Archive the selection (FR-M15). Made at once; [UndoArchive] takes it back. */
    data object ArchiveSelected : InboxEvent

    /** Swipe-to-archive on one row (TC-ARCH-03). */
    data class ArchiveRow(
        val threadId: Long,
    ) : InboxEvent

    data object UndoArchive : InboxEvent

    data object OpenArchived : InboxEvent

    /** The Scheduled screen (FR-M21, step 2.6b). */
    data object OpenScheduled : InboxEvent

    /** A tab was chosen (FR-S2). Leaves selection mode: a selection is of one tab's rows. */
    data class SelectTab(
        val category: Category,
    ) : InboxEvent
}
