package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ConversationDetail
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * One open thread: its messages, oldest first, and who it is with
 * (`02-architecture.md` §3.2).
 *
 * The title is built from the addresses the messages actually arrived from,
 * rather than the thread's recipient list, because that is the list the screen
 * is showing. Labels and OTP chips join here in phase 2.1, when they exist.
 */
class ObserveConversation(
    private val messages: MessageRepository,
    private val contacts: ContactRepository,
) {
    operator fun invoke(threadId: Long): Flow<ConversationDetail> =
        messages.observeMessages(threadId).map { messages ->
            ConversationDetail(
                threadId = threadId,
                // distinct, or a thread of forty messages from one person would
                // name them forty times.
                displayName = contacts.nameFor(messages.map { it.address }.distinct()),
                messages = messages,
            )
        }
}
