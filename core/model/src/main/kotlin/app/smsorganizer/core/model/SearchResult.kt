package app.smsorganizer.core.model

/**
 * One message that matched a search (FR-M11, step 1.6a).
 *
 * A row in the result list rather than a message in a thread, which is why it
 * is flat and already named: the screen draws who it is from, what it says and
 * when, and the three come from different places -- the name from the contacts
 * provider, the rest from the message. Resolving that in the use case keeps the
 * screen from making a suspending call per row while it scrolls.
 *
 * @param threadId the conversation to open, which is not derivable from [ref]:
 *   the search knows it because the provider row carries it.
 * @param ref the message to scroll to once that conversation is open. Both
 *   halves of it are needed -- see [MessageRef].
 * @param displayName the contact's name where the sender is saved, the address
 *   otherwise, by the same rule the inbox and the thread title use, and **empty**
 *   where there is nothing left to name it with: the screen owns what to show
 *   then, because a user-facing string does not belong in a pure Kotlin module.
 * @param body what matched, or what the message says. Shown whole: a result
 *   with the matching words cut out of it is a result the user cannot judge.
 */
data class SearchResult(
    val threadId: Long,
    val ref: MessageRef,
    val displayName: String,
    val body: String,
    val timestamp: Long,
    /** The message is an unsent draft, and the row has to say so: its words alone read as something sent. */
    val isDraft: Boolean = false,
)
