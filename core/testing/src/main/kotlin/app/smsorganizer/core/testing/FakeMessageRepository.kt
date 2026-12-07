package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.MessageRepository
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.IncomingMms
import app.smsorganizer.core.model.IncomingSms
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.OutgoingSms
import app.smsorganizer.core.model.SendOutcome
import app.smsorganizer.core.model.StoredMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

class FakeMessageRepository : MessageRepository {
    val conversations = MutableStateFlow<List<Conversation>>(emptyList())

    /** One thread's messages. The id asked for is recorded in [requestedThreadIds]. */
    val messages = MutableStateFlow<List<Message>>(emptyList())

    val requestedThreadIds = mutableListOf<Long>()

    override fun observeConversations(): Flow<List<Conversation>> = conversations

    override fun observeMessages(threadId: Long): Flow<List<Message>> {
        requestedThreadIds += threadId
        return messages
    }

    /**
     * Every message handed to [insertIncoming], in order.
     *
     * The stored row is minted here rather than taken from [messages], because a
     * use-case test cares what it did with the result, not what a provider would
     * have assigned. [nextId] and [threadIdFor] let a test control both.
     */
    val inserted = mutableListOf<IncomingSms>()

    /** Addresses this fake should report as already present, i.e. a redelivery. */
    var duplicateAddresses: Set<String> = emptySet()

    var nextId: Long = 1

    /** One thread per address by default, which is what the provider does. */
    var threadIdFor: (String) -> Long = { address -> address.hashCode().toLong() and 0xFFFF }

    /** Set it to make the provider refuse the write, as a full disk or a revoked role would. */
    var insertFailure: Throwable? = null

    override suspend fun insertIncoming(sms: IncomingSms): StoredMessage {
        insertFailure?.let { throw it }
        inserted += sms
        return StoredMessage(
            message =
                Message(
                    id = nextId++,
                    threadId = threadIdFor(sms.address),
                    address = sms.address,
                    body = sms.body,
                    timestamp = sms.receivedAt,
                    box = MessageBox.INBOX,
                    isRead = false,
                    subscriptionId = sms.subscriptionId,
                ),
            isNew = sms.address !in duplicateAddresses,
        )
    }

    /**
     * Every message handed to [insertIncomingMms], in order.
     *
     * Minted here for the reason [insertIncoming]'s row is: a use-case test
     * cares what the pipeline did with the result, not what three provider
     * tables would have assigned.
     */
    val insertedMms = mutableListOf<IncomingMms>()

    /** `Message-ID`s this fake should report as already stored, i.e. a redelivery. */
    var duplicateMmsIds: Set<String> = emptySet()

    /** Set it to make the MMS write fail, as a revoked role or a full disk would. */
    var insertMmsFailure: Throwable? = null

    override suspend fun insertIncomingMms(mms: IncomingMms): StoredMessage {
        insertMmsFailure?.let { throw it }
        insertedMms += mms
        return StoredMessage(
            message =
                Message(
                    id = nextId++,
                    threadId = threadIdFor(mms.from),
                    address = mms.from,
                    body = mms.text,
                    timestamp = mms.receivedAt,
                    box = MessageBox.INBOX,
                    isRead = false,
                    subscriptionId = mms.subscriptionId,
                    kind = MessageKind.MMS,
                ),
            isNew = mms.messageId == null || mms.messageId !in duplicateMmsIds,
        )
    }

    /** Every message handed to [insertOutgoing], in order. */
    val sent = mutableListOf<OutgoingSms>()

    /** Set it to make the outbox write fail, as a revoked SMS role would. */
    var insertOutgoingFailure: Throwable? = null

    override suspend fun insertOutgoing(sms: OutgoingSms): Message {
        insertOutgoingFailure?.let { throw it }
        sent += sms
        return Message(
            id = nextId++,
            threadId = threadIdFor(sms.address),
            address = sms.address,
            body = sms.body,
            timestamp = sms.createdAt,
            box = MessageBox.OUTBOX,
            // The user wrote it, so it is read on the way in, the same as the
            // real repository writes it.
            isRead = true,
            subscriptionId = sms.subscriptionId,
        )
    }

    /**
     * Rows [message] can find, keyed by id. A test that needs a status report or
     * a retry to look a message up puts it here.
     */
    val rows = mutableMapOf<Long, Message>()

    /** Ids [message] was asked for, in order, including ones it had no row for. */
    val requestedMessageIds = mutableListOf<Long>()

    override suspend fun message(messageId: Long): Message? {
        requestedMessageIds += messageId
        return rows[messageId]
    }

    /** Outcomes recorded, in order, as (messageId, outcome). */
    val outcomes = mutableListOf<Pair<Long, SendOutcome>>()

    /** Set it to make recording an outcome fail while the send itself succeeded. */
    var recordSendOutcomeFailure: Throwable? = null

    override suspend fun recordSendOutcome(
        messageId: Long,
        outcome: SendOutcome,
    ) {
        recordSendOutcomeFailure?.let { throw it }
        outcomes += messageId to outcome
    }

    /** Message ids marked seen, in order. */
    val markedSeen = mutableListOf<Long>()

    /** Set it to make the seen write fail while the insert still succeeds. */
    var markSeenFailure: Throwable? = null

    override suspend fun markSeen(message: Message) {
        markSeenFailure?.let { throw it }
        markedSeen += message.id
        markedSeenKinds += message.kind
    }

    /** The kind of each message marked seen, in the same order as [markedSeen]. */
    val markedSeenKinds = mutableListOf<MessageKind>()

    /** Threads marked read, in order. */
    val markedRead = mutableListOf<Long>()

    /** Set it to make the mark-read write fail, as a revoked role would. */
    var markReadFailure: Throwable? = null

    override suspend fun markThreadRead(threadId: Long) {
        markReadFailure?.let { throw it }
        markedRead += threadId
    }
}
