package app.smsorganizer.feature.inbox

import app.smsorganizer.core.model.Category

object InboxTestTags {
    const val CONVERSATION_LIST = "inbox:conversationList"
    const val LOADING = "inbox:loading"
    const val EMPTY = "inbox:empty"

    const val COMPOSE = "inbox:compose"
    const val SEARCH = "inbox:search"

    const val MENU = "inbox:menu"
    const val BLOCKED = "inbox:blocked"
    const val MARK_EVERYTHING_READ = "inbox:markEverythingRead"

    /** The way into Settings (step 1.8, added here -- see docs/06 §1.8). */
    const val SETTINGS = "inbox:settings"

    const val UNDO_BAR = "inbox:undoBar"
    const val UNDO = "inbox:undo"

    /** Selection mode (step 1.7d). */
    const val SELECTION_BAR = "inbox:selectionBar"
    const val SELECTION_COUNT = "inbox:selectionCount"
    const val CLEAR_SELECTION = "inbox:clearSelection"
    const val DELETE_SELECTED = "inbox:deleteSelected"
    const val MARK_SELECTED_READ = "inbox:markSelectedRead"

    /** Tabs and the scan's progress bar (step 2.2b). */
    const val TAB_ROW = "inbox:tabs"
    const val SCAN_PROGRESS = "inbox:scanProgress"
    const val EMPTY_TAB = "inbox:emptyTab"

    /** "Move to..." (step 2.2c): the selection bar's action, one entry per tab, and the undo bar. */
    const val MOVE_SELECTED = "inbox:moveSelected"
    const val MOVED_BAR = "inbox:movedBar"
    const val UNDO_MOVE = "inbox:undoMove"

    fun moveTarget(category: Category) = "inbox:moveTo:${category.name}"

    fun tab(category: Category) = "inbox:tab:${category.name}"

    fun tabBadge(category: Category) = "inbox:tabBadge:${category.name}"

    fun conversationRow(threadId: Long) = "inbox:conversation:$threadId"
}
