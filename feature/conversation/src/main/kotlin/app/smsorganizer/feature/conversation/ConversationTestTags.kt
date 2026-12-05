package app.smsorganizer.feature.conversation

/**
 * Semantics tags the conversation tests match on. Here rather than in the tests,
 * so renaming one breaks compilation instead of quietly making a test assert
 * nothing.
 */
object ConversationTestTags {
    const val MESSAGE_LIST = "conversation:messageList"
    const val LOADING = "conversation:loading"
    const val EMPTY = "conversation:empty"
    const val BACK = "conversation:back"

    fun bubble(messageId: Long) = "conversation:message:$messageId"

    /** The Retry beside a failed bubble. */
    fun retry(messageId: Long) = "conversation:retry:$messageId"
}
