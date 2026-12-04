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
 * This is the only place that decides what a row is called, which is why the
 * naming rules are tested here and not in a screenshot.
 */
class ObserveInbox(
    private val messages: MessageRepository,
    private val contacts: ContactRepository,
) {
    operator fun invoke(): Flow<List<ConversationSummary>> =
        messages.observeConversations().map { conversations -> conversations.map { it.summarise() } }

    private suspend fun Conversation.summarise(): ConversationSummary {
        val recipients = addresses.map { address -> address to contacts.lookup(address) }
        return ConversationSummary(
            threadId = threadId,
            // An unsaved sender shows the address it arrived from: for an Indian
            // inbox that is usually a DLT header like AX-HDFCBK-T, which says
            // more than a number would.
            displayName = recipients.joinToString { (address, contact) -> contact?.name ?: address },
            snippet = snippet,
            timestamp = timestamp,
            isRead = isRead,
            // Whose face would a group row show? Groups get initials instead.
            photoUri = recipients.singleOrNull()?.second?.photoUri,
        )
    }
}
