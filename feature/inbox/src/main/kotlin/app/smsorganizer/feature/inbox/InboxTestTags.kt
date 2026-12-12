package app.smsorganizer.feature.inbox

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

    fun conversationRow(threadId: Long) = "inbox:conversation:$threadId"
}
