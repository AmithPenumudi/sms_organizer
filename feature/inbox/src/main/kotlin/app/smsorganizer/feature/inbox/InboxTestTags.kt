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
    const val MARK_SELECTED_UNREAD = "inbox:markSelectedUnread"

    /** Tabs and the scan's progress bar (step 2.2b). */
    const val TAB_ROW = "inbox:tabs"
    const val SCAN_PROGRESS = "inbox:scanProgress"
    const val EMPTY_TAB = "inbox:emptyTab"

    /** "Move to..." (step 2.2c): the selection bar's action, one entry per tab, and the undo bar. */
    const val MOVE_SELECTED = "inbox:moveSelected"
    const val MOVED_BAR = "inbox:movedBar"
    const val UNDO_MOVE = "inbox:undoMove"

    /** Organising (step 2.5a). */
    const val SELECTION_MENU = "inbox:selectionMenu"

    /** The selection menu's contacts entry (FR-M17): two tags, because which of the two is offered is the point. */
    const val ADD_TO_CONTACTS = "inbox:addToContacts"
    const val OPEN_CONTACT = "inbox:openContact"
    const val PIN_SELECTED = "inbox:pinSelected"
    const val ARCHIVE_SELECTED = "inbox:archiveSelected"
    const val ARCHIVED_BAR = "inbox:archivedBar"
    const val UNDO_ARCHIVE = "inbox:undoArchive"
    const val ARCHIVED = "inbox:archived"
    const val PIN_ICON = "inbox:pinIcon"

    /** The Scheduled screen (step 2.6b). */
    const val SCHEDULED = "inbox:scheduled"
    const val SCHEDULED_BACK = "scheduled:back"
    const val SCHEDULED_LIST = "scheduled:list"
    const val SCHEDULED_EMPTY = "scheduled:empty"
    const val SCHEDULED_FOOTER = "scheduled:footer"
    const val SCHEDULED_UNREADABLE = "scheduled:unreadable"
    const val SCHEDULED_NOTICE = "scheduled:notice"
    const val SCHEDULED_EDIT_BODY = "scheduled:editBody"
    const val SCHEDULED_EDIT_TIME = "scheduled:editTime"
    const val SCHEDULED_EDIT_SAVE = "scheduled:editSave"
    const val SCHEDULED_CANCEL_CONFIRM = "scheduled:cancelConfirm"

    fun scheduledRow(id: Long) = "scheduled:row:$id"

    fun scheduledStatus(id: Long) = "scheduled:status:$id"

    fun scheduledCancel(id: Long) = "scheduled:cancel:$id"

    /** The button on a row that did not go: [kind] is `retry`, `sendNow`, `sendAgain` or `discard`. */
    fun scheduledAction(
        id: Long,
        kind: String,
    ) = "scheduled:$kind:$id"

    const val SCHEDULED_CONFIRM = "scheduled:confirm"
    const val SCHEDULED_CONFIRM_BODY = "scheduled:confirmBody"
    const val SCHEDULED_CONFIRM_SCROLL = "scheduled:confirmScroll"

    const val MUTE_ICON = "inbox:muteIcon"
    const val MUTE_SELECTED = "inbox:muteSelected"
    const val UNREAD_BADGE = "inbox:unreadBadge"
    const val ARCHIVED_LIST = "archived:list"
    const val ARCHIVED_EMPTY = "archived:empty"
    const val ARCHIVED_BACK = "archived:back"

    fun moveTarget(category: Category) = "inbox:moveTo:${category.name}"

    fun tab(category: Category) = "inbox:tab:${category.name}"

    fun tabBadge(category: Category) = "inbox:tabBadge:${category.name}"

    fun conversationRow(threadId: Long) = "inbox:conversation:$threadId"
}
