package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.ConversationSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * The inbox: conversations from the provider, with their recipients resolved to
 * contact names (`02-architecture.md` §3.2).
 *
 * `02` describes this as combining conversations with *labels* as well. Labels
 * do not exist before phase 2.1, so neither does the `category` parameter: the
 * three tabs and their unread counts (FR-S2) join here when there is something
 * to join.
 *
 * What a row is called comes from [nameFor], shared with `ObserveConversation`
 * so a thread cannot be called one thing in the list and another inside it.
 */
class ObserveInbox(
    private val messages: MessageRepository,
    private val contacts: ContactRepository,
) {
    operator fun invoke(): Flow<List<ConversationSummary>> =
        messages.observeConversations().map { conversations -> conversations.map { it.summarise() } }

    private suspend fun Conversation.summarise() =
        ConversationSummary(
            threadId = threadId,
            displayName = contacts.nameFor(addresses),
            snippet = snippet,
            timestamp = timestamp,
            isRead = isRead,
            // Whose face would a group row show? Groups get initials instead.
            photoUri = addresses.singleOrNull()?.let { contacts.lookup(it) }?.photoUri,
            // One more question of the same cache, for the row's long-press
            // menu (FR-M17): add this number, open the contact it has, or
            // neither. The rule is `contactTargetFor`'s and is shared with the
            // open thread.
            contactTarget = contacts.contactTargetFor(addresses),
        )
}
