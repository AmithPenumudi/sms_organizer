package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.ConversationSummary
import app.smsorganizer.core.model.SenderBlockKey

/**
 * Which folder a conversation belongs in, and what a row of either looks like.
 * Shared by [ObserveInbox] and [ObserveBlocked] (FR-M12, step 1.6d).
 *
 * There is no Blocked *store*: a blocked message is written to the Telephony
 * provider like any other (`02-architecture.md` §4.1) and there is nowhere else
 * for it to go, since the app database arrives in 2.1. So the Blocked folder is
 * the same provider data read through the other side of one predicate -- and
 * that is the point of defining it once here. A blocked message that still
 * showed in the inbox would not be blocked, and the two lists cannot disagree
 * about which conversations those are if neither owns the rule.
 */
internal fun Conversation.blockedBy(blocked: Set<SenderBlockKey>): List<SenderBlockKey> {
    val keys = addresses.map(SenderParser::blockKey)

    // Every sender, not any: a group thread with one blocked member still holds
    // messages from people the user has not blocked, and hiding it would hide
    // theirs. Suppressing the notification is per message and so exactly right
    // whatever the thread holds (`ClassifyAndNotify`).
    //
    // A thread whose recipient row has gone names nobody, and `all` on an empty
    // list is true -- but what it then returns is the empty list, which is this
    // function's own way of saying "not in the folder". So the thread stays in
    // the inbox without a special case, and a guard for it was a line no test
    // could tell the difference about (docs/06 §1.6d's mutation run).
    return if (keys.all { it in blocked }) keys else emptyList()
}

/** One row of either folder: the thread with its recipients resolved to names. */
internal suspend fun Conversation.summarise(contacts: ContactRepository) =
    ConversationSummary(
        threadId = threadId,
        displayName = contacts.nameFor(addresses),
        snippet = snippet,
        timestamp = timestamp,
        isRead = isRead,
        // Whose face would a group row show? Groups get initials instead.
        photoUri = addresses.singleOrNull()?.let { contacts.lookup(it) }?.photoUri,
    )
