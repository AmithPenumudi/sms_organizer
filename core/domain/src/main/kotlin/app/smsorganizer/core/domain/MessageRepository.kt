package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.IncomingMms
import app.smsorganizer.core.model.IncomingSms
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.OutgoingSms
import app.smsorganizer.core.model.SendOutcome
import app.smsorganizer.core.model.StoredMessage
import kotlinx.coroutines.flow.Flow

/**
 * Reads of the Telephony provider, as Flows that re-emit when it changes
 * (`03-code-structure.md` §3.1, §3.3).
 *
 * §3.1 declares this interface with the write methods too -- insert, mark sent,
 * mark delivered, delete. They arrive with the steps that implement them:
 * receiving's with 1.3, sending's with 1.4, and delete with 1.6. A method
 * declared years before its caller is a method nobody tests.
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
     * Writes a downloaded multimedia message to the provider, or finds the one
     * that is already there (step 1.5c-ii).
     *
     * Three tables where [insertIncoming] is one (docs/04 §2), and one lookup
     * before them: an MMS row carries no address, so which conversation it
     * belongs to has to be asked of the provider rather than derived from the
     * row.
     *
     * Idempotent for the reason [insertIncoming] is, and by a better key:
     * Android redelivers the download result if the receiver dies mid-work, and
     * a downloaded MMS carries the carrier's own `Message-ID`, which identifies
     * it exactly where an SMS has to be matched on its content.
     */
    suspend fun insertIncomingMms(mms: IncomingMms): StoredMessage

    /**
     * Writes a message the user has composed into the outbox, and returns it
     * with the `_id` and `thread_id` the provider assigned
     * (`02-architecture.md` §4.2).
     *
     * Insert first, send second, for the same reason receiving writes first: the
     * row is what the conversation screen draws, so the message appears the
     * moment the user presses send rather than when the radio gets round to it.
     * The id it comes back with is also what every later status write needs --
     * `SmsManager` reports per part, and the report has to find its row.
     */
    suspend fun insertOutgoing(sms: OutgoingSms): Message

    /**
     * One message by id, or null if the row is gone.
     *
     * A status report arrives with an id and nothing else, so the send path has
     * to look the rest up: which conversation a failure belongs to, and what a
     * retry is going to send again (`02-architecture.md` §4.2). Null is a real
     * answer -- the user can delete a message while it is in flight.
     */
    suspend fun message(messageId: Long): Message?

    /**
     * Records what became of a send (`02-architecture.md` §4.2).
     *
     * One method for all four outcomes because they differ only in which column
     * they touch, and which column that is belongs to the data layer, not to the
     * caller. See [SendOutcome] for why "did it leave" and "did it arrive" are
     * two separate facts.
     */
    suspend fun recordSendOutcome(
        messageId: Long,
        outcome: SendOutcome,
    )

    /**
     * Marks one message `seen`, without touching `read`.
     *
     * Two different facts (docs/04 §2): `read` is what the inbox shows in bold,
     * `seen` is what suppresses the system's own "new message" notification.
     * docs/10 §4 requires `seen` to be set once we have notified about a
     * message -- the user has been told about it, which is not the same as
     * having read it.
     *
     * The whole [Message] and not its id, since step 1.5c-ii: the two tables
     * both count `_id` from 1 (docs/04 §3), so an id alone would have an MMS
     * mark whichever SMS happens to share its number.
     */
    suspend fun markSeen(message: Message)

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
