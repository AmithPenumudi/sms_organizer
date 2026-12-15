package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ConversationDetail
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn

/**
 * One open thread: its messages, oldest first, and who it is with
 * (`02-architecture.md` §3.2).
 *
 * The title is built from the addresses the messages actually arrived from,
 * rather than the thread's recipient list, because that is the list the screen
 * is showing. The OTP chips join here (FR-S4, step 2.3a): the code each message's
 * label recorded, and whether the thread is pinned (FR-M16, step 2.5a).
 */
class ObserveConversation(
    private val messages: MessageRepository,
    private val contacts: ContactRepository,
    private val labels: LabelRepository,
    private val meta: ConversationMetaRepository,
    /** Where the lists are built: **never the collector's thread**, which is Main for a screen (docs/10 §6 rule 6). */
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    operator fun invoke(threadId: Long): Flow<ConversationDetail> =
        combine(
            messages.observeMessages(threadId),
            labels.observeOtps(threadId),
            meta.observeOrganised(),
        ) { messages, otps, organised ->
            val addresses = messages.map { it.address }
            // Every address the thread holds, each looked up once: both the
            // title and the names on the bubbles come out of this one map.
            val names = contacts.namesFor(addresses)

            ConversationDetail(
                threadId = threadId,
                displayName = names.titleFor(addresses),
                messages = messages,
                senderNames = names.forSendersIn(messages),
                // The thread's own entry point into the contacts app (FR-M17),
                // by the same rule as the inbox row's.
                contactTarget = contacts.contactTargetFor(addresses),
                otps = otps,
                isPinned = organised[threadId]?.pinned == true,
                isMuted = organised[threadId]?.muted == true,
            )
        }.flowOn(dispatcher)

    /**
     * The senders worth naming on each bubble: nobody, unless the messages
     * arrived from more than one person.
     *
     * Counted over what *arrived* -- the inbox -- and not over every message.
     * Our own messages carry the address they were sent to, so a one-to-one
     * thread that has followed somebody through a change of number holds two
     * addresses and is still not a group.
     */
    private fun Map<String, String>.forSendersIn(messages: List<Message>): Map<String, String> {
        val senders =
            messages.filter { it.box == MessageBox.INBOX }.map { it.address }.distinct()
        return if (senders.size > 1) filterKeys { it in senders } else emptyMap()
    }
}
