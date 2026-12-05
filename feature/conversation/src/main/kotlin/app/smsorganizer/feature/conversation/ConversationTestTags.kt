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

    /** The composer at the bottom: the box, the button, and the SIM in front of them. */
    const val DRAFT = "conversation:draft"
    const val SEND = "conversation:send"
    const val SIM_PICKER = "conversation:simPicker"

    fun bubble(messageId: Long) = "conversation:message:$messageId"

    /** The Retry beside a failed bubble. */
    fun retry(messageId: Long) = "conversation:retry:$messageId"

    /** One SIM in the open picker, by the subscription id it would send on. */
    fun simOption(subscriptionId: Int) = "conversation:sim:$subscriptionId"
}
