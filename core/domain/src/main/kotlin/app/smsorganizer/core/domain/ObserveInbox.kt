package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ConversationSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * The inbox: conversations from the provider, with their recipients resolved to
 * contact names (`02-architecture.md` §3.2), minus the ones the user has
 * blocked.
 *
 * Each row carries the tab it belongs in ([ConversationSummary.category], by
 * [categoryIn]). The tab is *chosen* downstream, by the screen's state: this
 * returns every conversation so that the three tabs and their unread counts
 * come from one list and cannot disagree.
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
    private val labels: LabelRepository,
) {
    operator fun invoke(): Flow<List<ConversationSummary>> =
        combine(
            messages.observeConversations(),
            blockedSenders.observeBlocked(),
            labels.observeConversationCategories(),
            labels.observeSenderOverrides(),
        ) { conversations, blocked, cached, overrides ->
            conversations
                .filter { it.blockedBy(blocked).isEmpty() }
                .map {
                    it.summarise(contacts).copy(
                        category = it.categoryIn(cached, overrides),
                        sender = it.soleSender(),
                    )
                }
        }
}
