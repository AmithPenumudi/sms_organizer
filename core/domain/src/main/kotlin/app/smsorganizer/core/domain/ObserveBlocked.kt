package app.smsorganizer.core.domain

import app.smsorganizer.core.model.BlockedConversation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn

/**
 * The Blocked folder (FR-M12, step 1.6d): the conversations [ObserveInbox]
 * leaves out, with the keys that put them there.
 *
 * A *filtered view* and not a store of its own. A blocked message is written to
 * the Telephony provider like every other message -- nothing is lost, and
 * another SMS app would still show it -- so what this folder does is read the
 * same conversations the inbox reads and keep exactly the ones the inbox drops
 * (`ConversationFolders`).
 *
 * Which also means: with no app database yet, this folder is the only way back
 * to a sender the user has blocked. Unblocking from here is `UnblockSenders`.
 */
class ObserveBlocked(
    private val messages: MessageRepository,
    private val contacts: ContactRepository,
    private val blockedSenders: BlockedSenderRepository,
    /** Where the lists are built: **never the collector's thread**, which is Main for a screen (docs/10 §6 rule 6). */
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    operator fun invoke(): Flow<List<BlockedConversation>> =
        combine(
            messages.observeConversations(),
            blockedSenders.observeBlocked(),
        ) { conversations, blocked ->
            conversations.mapNotNull { conversation ->
                conversation
                    .blockedBy(blocked)
                    .takeIf { it.isNotEmpty() }
                    ?.let { senders ->
                        BlockedConversation(
                            conversation = conversation.summarise(contacts),
                            senders = senders,
                        )
                    }
            }
        }.flowOn(dispatcher)
}
