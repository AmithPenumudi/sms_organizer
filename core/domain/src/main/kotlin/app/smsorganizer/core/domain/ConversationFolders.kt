package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.ConversationOrganisation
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
    // theirs.
    //
    // 1.6d's comment here went on to say that suppressing the notification is
    // per message and "exactly right whatever the thread holds". That was the
    // one place the two halves of a block disagreed: this folder kept such a
    // thread in the inbox while the receive path silenced its messages. Step
    // 2.20 settled it the way this line already read -- a block does not reach
    // into a group -- so the folder and the notification now say the same thing
    // (ADR-0048, `ClassifyAndNotify`).
    //
    // A thread whose recipient row has gone names nobody, and `all` on an empty
    // list is true -- but what it then returns is the empty list, which is this
    // function's own way of saying "not in the folder". So the thread stays in
    // the inbox without a special case, and a guard for it was a line no test
    // could tell the difference about (docs/06 §1.6d's mutation run).
    return if (keys.all { it in blocked }) keys else emptyList()
}

/**
 * One row of either folder: the thread with its recipients resolved to names.
 *
 * [ConversationSummary.contactTarget] is filled here rather than in
 * [ObserveInbox] alone, for this file's own reason: a row built one way and a
 * row built the other must not be able to disagree about the same thread. The
 * Blocked folder draws its own screen and does not offer the action, but a
 * summary that said "no contact to add" only because of where it was built
 * would be a lie waiting for the next screen to read it.
 */
internal suspend fun Conversation.summarise(contacts: ContactRepository) =
    ConversationSummary(
        threadId = threadId,
        displayName = contacts.nameFor(addresses),
        snippet = snippet,
        timestamp = timestamp,
        isRead = isRead,
        // Whose face would a group row show? Groups get initials instead.
        photoUri = addresses.singleOrNull()?.let { contacts.lookup(it) }?.photoUri,
        // One more question of the same cache, for the row's long-press menu
        // (FR-M17, step 1.7c): add this number, open the contact it already
        // has, or neither. The rule is `contactTargetFor`'s, shared with the
        // open thread.
        contactTarget = contacts.contactTargetFor(addresses),
        // From the provider's own read, so every row of every folder has the count (FR-M19).
        unreadCount = unreadCount,
        isDraft = isDraft,
    )

/**
 * The list the user sees: pinned conversations first, **newest first among themselves**
 * (FR-M16, which wins over docs/04's older "`pinned_at` orders pinned threads"), then the
 * rest in the order they arrived in. Two pinned threads whose newest messages share a date go
 * to the one pinned last.
 *
 * One sort of the whole list, not one per tab, because the tabs are cut from this list
 * downstream (`ObserveInbox`) and a stable cut of a list that is pinned-first is pinned-first
 * in every tab.
 */
internal fun List<ConversationSummary>.pinnedFirst(
    organised: Map<Long, ConversationOrganisation>,
): List<ConversationSummary> {
    val (pinned, rest) = partition { it.isPinned }
    return pinned.sortedWith(
        compareByDescending<ConversationSummary> { it.timestamp }
            .thenByDescending { organised[it.threadId]?.pinnedAt ?: 0L },
    ) + rest
}
