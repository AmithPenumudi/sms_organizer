package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.MessageRepository
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.IncomingSms
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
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

    /** Message ids marked seen, in order. */
    val markedSeen = mutableListOf<Long>()

    /** Set it to make the seen write fail while the insert still succeeds. */
    var markSeenFailure: Throwable? = null

    override suspend fun markSeen(messageId: Long) {
        markSeenFailure?.let { throw it }
        markedSeen += messageId
    }

    /** Threads marked read, in order. */
    val markedRead = mutableListOf<Long>()

    /** Set it to make the mark-read write fail, as a revoked role would. */
    var markReadFailure: Throwable? = null

    override suspend fun markThreadRead(threadId: Long) {
        markReadFailure?.let { throw it }
        markedRead += threadId
    }
}
