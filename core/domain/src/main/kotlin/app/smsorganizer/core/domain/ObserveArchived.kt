package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ConversationSummary
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn

/**
 * The Archived folder (FR-M15, step 2.5a): the conversations [ObserveInbox] leaves out because
 * the user archived them, newest first.
 *
 * A *filtered view*, like [ObserveBlocked]: the messages never left the provider, so this
 * reads the same conversations and keeps exactly the ones the inbox drops for this reason. One
 * that is also blocked is not here -- blocking hides it, and the Blocked folder is the way back.
 */
class ObserveArchived(
    private val messages: MessageRepository,
    private val contacts: ContactRepository,
    private val blockedSenders: BlockedSenderRepository,
    private val meta: ConversationMetaRepository,
    /** Where the lists are built: **never the collector's thread**, which is Main for a screen (docs/10 §6 rule 6). */
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    operator fun invoke(): Flow<List<ConversationSummary>> =
        combine(
            messages.observeConversations(),
            blockedSenders.observeBlocked(),
            meta.observeOrganised(),
        ) { conversations, blocked, organised ->
            conversations
                .filter { organised[it.threadId]?.archived == true && it.blockedBy(blocked).isEmpty() }
                .map {
                    it.summarise(contacts).copy(
                        isPinned = organised[it.threadId]?.pinned == true,
                        isMuted = organised[it.threadId]?.muted == true,
                    )
                }
        }.flowOn(dispatcher)
}
