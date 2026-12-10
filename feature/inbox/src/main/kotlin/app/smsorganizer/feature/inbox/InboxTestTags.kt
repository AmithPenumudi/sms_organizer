package app.smsorganizer.feature.inbox

/**
 * Semantics tags the inbox tests match on. They live here, not in the tests, so
 * that renaming one breaks compilation instead of quietly making a test assert
 * nothing.
 */
object InboxTestTags {
    const val CONVERSATION_LIST = "inbox:conversationList"
    const val LOADING = "inbox:loading"
    const val EMPTY = "inbox:empty"

    const val COMPOSE = "inbox:compose"
    const val SEARCH = "inbox:search"

    /** The overflow in the bar, and the Blocked folder inside it (step 1.6d). */
    const val MENU = "inbox:menu"
    const val BLOCKED = "inbox:blocked"

    /** The undo bar a pending delete puts up, and the one action on it (step 1.6c). */
    const val UNDO_BAR = "inbox:undoBar"
    const val UNDO = "inbox:undo"

    fun conversationRow(threadId: Long) = "inbox:conversation:$threadId"

    /** The Delete item in one row's long-press menu. */
    fun deleteConversation(threadId: Long) = "inbox:delete:$threadId"

    /**
     * The contacts item in the same menu (FR-M17, step 1.7c).
     *
     * **Two tags and not one**, because the two states are the feature: a menu
     * offering to add a number that is already saved is the bug TC-CONT-01 is
     * about, and a single tag would let a test pass whichever one was drawn.
     */
    fun addToContacts(threadId: Long) = "inbox:addToContacts:$threadId"

    fun openContact(threadId: Long) = "inbox:openContact:$threadId"
}
