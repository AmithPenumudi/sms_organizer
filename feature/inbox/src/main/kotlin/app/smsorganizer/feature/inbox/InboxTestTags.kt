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

    fun conversationRow(threadId: Long) = "inbox:conversation:$threadId"
}
