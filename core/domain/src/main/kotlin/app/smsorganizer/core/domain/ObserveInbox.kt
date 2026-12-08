package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ConversationSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * The inbox: conversations from the provider, with their recipients resolved to
 * contact names (`02-architecture.md` §3.2), minus the ones the user has
 * blocked.
 *
 * `02` describes this as combining conversations with *labels* as well. Labels
 * do not exist before phase 2.1, so neither does the `category` parameter: the
 * three tabs and their unread counts (FR-S2) join here when there is something
 * to join.
 *
 * What a row is called comes from [summarise], shared with [ObserveBlocked] and
 * with `ObserveConversation` so a thread cannot be called one thing in the list
 * and another inside it.
 *
 * **Blocked senders leave this list** (FR-M12, step 1.6d). Both halves of that
 * requirement are one predicate, [blockedBy]: a conversation the Blocked folder
 * shows is a conversation this one does not, so neither list can drift into
 * showing a thread the other one also shows.
 */
class ObserveInbox(
    private val messages: MessageRepository,
    private val contacts: ContactRepository,
    private val blockedSenders: BlockedSenderRepository,
) {
    operator fun invoke(): Flow<List<ConversationSummary>> =
        combine(
            messages.observeConversations(),
            blockedSenders.observeBlocked(),
        ) { conversations, blocked ->
            conversations
                .filter { it.blockedBy(blocked).isEmpty() }
                .map { it.summarise(contacts) }
        }
}
