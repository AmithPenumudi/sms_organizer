package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.Message
import kotlinx.coroutines.flow.Flow

/**
 * Reads of the Telephony provider, as Flows that re-emit when it changes
 * (`03-code-structure.md` §3.1, §3.3).
 *
 * §3.1 declares this interface with the write methods too -- insert, mark sent,
 * mark delivered, delete. Step 1.2 only reads, so only the reads are here; the
 * writes arrive with the steps that implement them, 1.3 for receiving and 1.4
 * for sending. A method declared years before its caller is a method nobody
 * tests.
 */
interface MessageRepository {
    fun observeConversations(): Flow<List<Conversation>>

    fun observeMessages(threadId: Long): Flow<List<Message>>
}
