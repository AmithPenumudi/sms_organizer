package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.IncomingSms
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.StoredMessage
import kotlinx.coroutines.flow.Flow

/**
 * Reads of the Telephony provider, as Flows that re-emit when it changes
 * (`03-code-structure.md` §3.1, §3.3).
 *
 * §3.1 declares this interface with the write methods too -- insert, mark sent,
 * mark delivered, delete. They arrive with the steps that implement them: the
 * two below with 1.3 for receiving, the sending ones with 1.4. A method declared
 * years before its caller is a method nobody tests.
 */
interface MessageRepository {
    fun observeConversations(): Flow<List<Conversation>>

    fun observeMessages(threadId: Long): Flow<List<Message>>

    /**
     * Writes an incoming message to the provider, or finds the row that is
     * already there.
     *
     * This is the first thing that happens to a received message and it must not
     * depend on anything that can fail: write first, classify second
     * (`02-architecture.md` §4.1). If classification crashes afterwards the
     * message is still in the user's inbox, which is the one outcome that
     * matters.
     *
     * Idempotent, because Android redelivers `SMS_DELIVER` when a receiver dies
     * mid-work. The returned [StoredMessage.isNew] says which of the two
     * happened.
     */
    suspend fun insertIncoming(sms: IncomingSms): StoredMessage

    /**
     * Marks one message `seen`, without touching `read`.
     *
     * Two different facts (docs/04 §2): `read` is what the inbox shows in bold,
     * `seen` is what suppresses the system's own "new message" notification.
     * docs/10 §4 requires `seen` to be set once we have notified about a
     * message -- the user has been told about it, which is not the same as
     * having read it.
     */
    suspend fun markSeen(messageId: Long)

    /**
     * Marks every message in a thread read and seen.
     *
     * `read` is what the inbox shows in bold; `seen` is what suppresses the
     * system's own unread badge. The platform treats them as separate facts and
     * the default SMS app is responsible for both (docs/04 §2), so they are set
     * together and never one without the other.
     */
    suspend fun markThreadRead(threadId: Long)
}
