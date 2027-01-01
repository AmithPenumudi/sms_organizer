package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.MessageRepository
import app.smsorganizer.core.domain.MmsCounts
import app.smsorganizer.core.domain.PartRead
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.ExportableMms
import app.smsorganizer.core.model.ExportablePart
import app.smsorganizer.core.model.ImportedMms
import app.smsorganizer.core.model.ImportedSms
import app.smsorganizer.core.model.IncomingMms
import app.smsorganizer.core.model.IncomingMmsNotification
import app.smsorganizer.core.model.IncomingSms
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.MessageStamp
import app.smsorganizer.core.model.MmsDownloadRequest
import app.smsorganizer.core.model.MmsWaiting
import app.smsorganizer.core.model.OutgoingSms
import app.smsorganizer.core.model.SendOutcome
import app.smsorganizer.core.model.StoredMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * `TooManyFunctions` is suppressed because the interface this stands in for
 * carries the count (see `MessageRepository`): a fake with fewer methods than
 * the port is a fake that does not compile.
 */
@Suppress("TooManyFunctions")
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

    /**
     * The waiting row each [insertIncomingMms] was told it replaces, in order --
     * `null` included, which is a download nothing was stored for.
     */
    val replacedWaitingIds = mutableListOf<Long?>()

    /**
     * The sender a waiting row can lend a downloaded message, by row id -- what
     * the provider's addr table holds (step 1.5d-i). [insertWaitingMms] fills it;
     * a test can seed it directly for a row it did not write here.
     */
    val waitingSenders = mutableMapOf<Long, String>()

    override suspend fun insertIncomingMms(
        mms: IncomingMms,
        replacing: Long?,
    ): StoredMessage {
        insertMmsFailure?.let { throw it }
        insertedMms += mms
        replacedWaitingIds += replacing
        // The real repository's resolution, in the same order: what the PDU
        // said, then the row this download replaces, then nowhere to put it.
        val from =
            mms.from
                ?: replacing?.let { waitingSenders[it] }
                ?: error("A downloaded MMS with no sender, and no notification row to take one from")
        if (replacing != null) waitingSenders -= replacing
        return StoredMessage(
            message =
                Message(
                    id = nextId++,
                    threadId = threadIdFor(from),
                    address = from,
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

    /** Every push handed to [insertWaitingMms], in order. */
    val waitingNotifications = mutableListOf<IncomingMmsNotification>()

    /**
     * What a redelivered push finds, keyed by the carrier's transaction id: a row
     * still waiting, or the message that has since arrived. Empty means every
     * push is new.
     */
    val knownMms = mutableMapOf<String, Message>()

    /** Set it to make the notification row fail to be written. */
    var insertWaitingFailure: Throwable? = null

    override suspend fun insertWaitingMms(notification: IncomingMmsNotification): StoredMessage {
        insertWaitingFailure?.let { throw it }
        waitingNotifications += notification
        knownMms[notification.transactionId]?.let { return StoredMessage(it, isNew = false) }

        val message =
            Message(
                id = nextId++,
                threadId = threadIdFor(notification.from),
                address = notification.from,
                // No body and no attachments: nothing has been fetched.
                body = "",
                timestamp = notification.receivedAt,
                box = MessageBox.INBOX,
                isRead = false,
                subscriptionId = notification.subscriptionId,
                kind = MessageKind.MMS,
                waiting =
                    MmsWaiting(
                        failed = false,
                        sizeBytes = notification.sizeBytes,
                        expiresAt = notification.expiresAt,
                    ),
            )
        waitingSenders[message.id] = notification.from
        knownMms[notification.transactionId] = message
        return StoredMessage(message, isNew = true)
    }

    /** Every row id a download failure was recorded against, in order. */
    val downloadFailures = mutableListOf<Long>()

    override suspend fun recordMmsDownloadFailure(messageId: Long) {
        downloadFailures += messageId
    }

    /** Every row id a failure was *cleared* from, in order (step 1.5d-ii). */
    val clearedDownloadFailures = mutableListOf<Long>()

    override suspend fun clearMmsDownloadFailure(messageId: Long) {
        clearedDownloadFailures += messageId
    }

    /**
     * What [waitingMms] answers with, by row id. Empty means every id reads as
     * a message with nothing waiting -- the row retired, the thread deleted, or
     * an id that now belongs to a message that arrived.
     */
    val waitingRequests = mutableMapOf<Long, MmsDownloadRequest>()

    override suspend fun waitingMms(messageId: Long): MmsDownloadRequest? = waitingRequests[messageId]

    /** Every message handed to [insertOutgoing], in order. */
    val sent = mutableListOf<OutgoingSms>()

    /** Set it to make the outbox write fail, as a revoked SMS role would. */
    var insertOutgoingFailure: Throwable? = null

    /** Set to hold [insertOutgoing] until completed, so a test can act while the insert is in flight. */
    var insertOutgoingGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    override suspend fun insertOutgoing(sms: OutgoingSms): Message {
        insertOutgoingGate?.await()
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

    /**
     * What a search answers with, whatever was asked for. The matching itself
     * is the provider's `LIKE` and is tested against a real one
     * (`TelephonyMessageRepositorySearchTest`); what a fake is for is the
     * mapping and the naming above it.
     */
    val searchResults = mutableListOf<Message>()

    /** Queries [search] was given, in order, so a caller can be held to what it passed on. */
    val searchQueries = mutableListOf<String>()

    /**
     * The contact numbers [search] was given, in order, one list per call.
     *
     * Recorded rather than matched on, for the reason [searchResults] is not
     * filtered: which `address` values a number stands for is a `LIKE` in the
     * provider and is tested against a real one. What a fake can hold a caller
     * to is that it passed the numbers on at all -- a `Search` that resolved a
     * name and then dropped it would otherwise look exactly like one that works.
     */
    val searchNumbers = mutableListOf<List<String>>()

    override suspend fun search(
        query: String,
        numbers: List<String>,
    ): List<Message> {
        searchQueries += query
        searchNumbers += numbers
        return searchResults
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

    /** Threads whose conversation was deleted, in order (step 1.6c). */
    val deletedThreads = mutableListOf<Long>()

    /** Set it to make the delete fail, as a revoked SMS role would. */
    var deleteFailure: Throwable? = null

    /**
     * Records the delete **and** takes the thread out of [conversations], which
     * is what the provider's own change notification does a moment later.
     *
     * The second half is what makes "still there before the window, gone after"
     * an assertion about the list the screen draws rather than only about this
     * fake's log: a delete that left the row in place would let a test pass with
     * the thread hidden by the undo state alone (step 1.6c).
     */
    override suspend fun deleteConversation(threadId: Long) {
        deleteFailure?.let { throw it }
        deletedThreads += threadId
        pageable.removeAll { it.threadId == threadId }
        conversations.value = conversations.value.filterNot { it.threadId == threadId }
    }

    /** Threads marked read, in order. */
    val markedRead = mutableListOf<Long>()

    /** Set it to make the mark-read write fail, as a revoked role would. */
    var markReadFailure: Throwable? = null

    override suspend fun markThreadRead(threadId: Long) {
        markReadFailure?.let { throw it }
        markedRead += threadId
    }

    /** Each call, as the list it was given -- so a loop shows up as many calls. */
    val deletedMessages = mutableListOf<List<MessageRef>>()

    /**
     * Set it to make either bulk message write fail, as a revoked SMS role
     * would. One switch for both, because the role is what fails and it fails
     * for both at once (step 1.7d).
     */
    var messageWriteFailure: Throwable? = null

    /**
     * Rows a bulk delete leaves where they are while still returning normally: what a
     * provider answering "0 rows" without throwing looks like from here (docs/07 §5.2
     * observed that for an update by an app without the SMS role).
     */
    val undeletable = mutableSetOf<MessageRef>()

    override suspend fun deleteMessages(refs: List<MessageRef>): Boolean {
        messageWriteFailure?.let { throw it }
        deletedMessages += refs
        pageable.removeAll { MessageRef(it.id, it.kind).let { ref -> ref in refs && ref !in undeletable } }
        return refs.none { it in undeletable }
    }

    val markedMessagesRead = mutableListOf<List<MessageRef>>()

    override suspend fun markMessagesRead(refs: List<MessageRef>) {
        messageWriteFailure?.let { throw it }
        markedMessagesRead += refs
    }

    val markedMessagesUnread = mutableListOf<List<MessageRef>>()

    override suspend fun markMessagesUnread(refs: List<MessageRef>) {
        messageWriteFailure?.let { throw it }
        markedMessagesUnread += refs
    }

    override suspend fun latestReceivedOf(threadId: Long): MessageStamp? =
        pageable
            .filter { it.threadId == threadId && it.box == MessageBox.INBOX }
            .maxByOrNull { it.timestamp }
            ?.let { MessageStamp(MessageRef(it.id, it.kind), it.timestamp) }

    var markAllReadCalls = 0
        private set

    var markAllReadFailure: Throwable? = null

    override suspend fun markAllRead() {
        markAllReadCalls++
        markAllReadFailure?.let { throw it }
    }

    /** What [page] reads from: every message of either table, any order. */
    val pageable = mutableListOf<Message>()

    /** Every [page] call as `(kind, afterId, limit)`, in order. */
    val pageCalls = mutableListOf<Triple<MessageKind, Long, Int>>()

    /** Set so that [page] answers nothing while [count] still counts rows: a provider that is not telling the truth. */
    var pageEmpty = false

    /** Called at the start of each [page]; a test throws from it to die at batch N. */
    var onPage: (Int) -> Unit = {}

    override suspend fun page(
        kind: MessageKind,
        afterId: Long,
        limit: Int,
    ): List<Message> {
        pageCalls += Triple(kind, afterId, limit)
        // A scan that cannot find the end of a table must fail the test that ran
        // it, not hang or exhaust the heap of the run: a red test is evidence, a
        // timeout is noise.
        check(pageCalls.size <= MAX_PAGE_CALLS) { "the scan read $MAX_PAGE_CALLS pages and did not stop" }
        onPage(pageCalls.size)
        if (pageEmpty) return emptyList()
        return pageable
            .filter { it.kind == kind && it.id > afterId }
            .sortedBy { it.id }
            .take(limit)
    }

    /** Set to make [existingIds] throw, as a provider with no role or no permission does. */
    var existenceFailure: Throwable? = null

    /** Set to make [latestOf] throw. */
    var latestFailure: Throwable? = null

    /** Every id list [existingIds] was asked about, in order. */
    val existenceQueries = mutableListOf<Pair<MessageKind, List<Long>>>()

    /** Set to make [existingIds] throw from this call on (1 is the first): a provider that dies midway. */
    var existenceFailureFromCall: Int? = null

    /** Called inside every [existingIds], before it answers: a test lets a message arrive in the middle of a run. */
    var onExistenceQuery: () -> Unit = {}

    /** Set to make [existingIds] answer an empty set as a **lie**: a provider that cannot see its own rows. */
    var existenceLies = false

    /** Set to make [importSms] throw after this many calls (0 = the first), as a provider that stops answering does. */
    var importFailureAfterCalls: Int? = null
    val importBatches = mutableListOf<List<ImportedSms>>()
    private var nextImportedId = 1_000_000L

    override suspend fun importSms(batch: List<ImportedSms>): List<Message> {
        importFailureAfterCalls?.let { if (importBatches.size >= it) error("the provider stopped answering") }
        importBatches += batch
        return batch.map {
            Message(
                id = nextImportedId++,
                threadId = it.address.hashCode().toLong() and 0xFFFF,
                address = it.address,
                body = it.body,
                timestamp = it.date,
                sentAt = it.dateSent,
                box = it.box,
                isRead = it.isRead,
                subscriptionId = it.subscriptionId,
            ).also { stored -> pageable += stored }
        }
    }

    val importedMms = mutableListOf<ImportedMms>()
    var importMmsFailureAfterCalls: Int? = null
    var importMmsRefused = false

    override suspend fun importMms(mms: ImportedMms): Message? {
        importMmsFailureAfterCalls?.let { if (importedMms.size >= it) error("the provider stopped answering") }
        if (importMmsRefused) return null
        importedMms += mms
        val id = nextImportedId++
        val stored =
            Message(
                id = id,
                threadId = 7,
                address =
                    mms.addresses
                        .firstOrNull()
                        ?.address
                        .orEmpty(),
                body =
                    mms.parts
                        .filter { it.contentType == "text/plain" }
                        .mapNotNull { it.text }
                        .joinToString("\n"),
                timestamp = mms.date,
                box = if (mms.box == 1) MessageBox.INBOX else MessageBox.SENT,
                isRead = mms.isRead,
                kind = MessageKind.MMS,
            )
        pageable += stored
        exportableMms +=
            ExportableMms(
                id = id,
                date = mms.date,
                dateSent = mms.dateSent,
                box = mms.box,
                messageId = mms.messageId,
                contentType = mms.contentType,
                messageType = mms.messageType,
                isRead = mms.isRead,
                isSeen = mms.isSeen,
                subscriptionId = mms.subscriptionId,
                subject = mms.subject,
                addresses = mms.addresses,
                parts =
                    mms.parts.mapIndexed { i, part ->
                        ExportablePart(
                            id = id * 100 + i,
                            sequence = part.sequence,
                            contentType = part.contentType,
                            name = part.name,
                            contentLocation = part.contentLocation,
                            contentId = part.contentId,
                            charset = part.charset,
                            text = part.text,
                        )
                    },
            )
        return stored
    }

    /** The downloaded MMS a backup reads, in id order, and what is still waiting at the carrier. */
    val exportableMms = mutableListOf<ExportableMms>()
    var waitingMms = 0
    val partBytes = mutableMapOf<Long, ByteArray>()
    val partsRead = mutableListOf<Long>()
    val mmsPageSizes = mutableListOf<Int>()

    override suspend fun exportableMmsPage(
        afterId: Long,
        limit: Int,
    ): List<ExportableMms> {
        mmsPageSizes += limit
        return exportableMms.filter { it.id > afterId }.sortedBy { it.id }.take(limit)
    }

    override suspend fun countMms() = MmsCounts(downloaded = exportableMms.size, waiting = waitingMms)

    override suspend fun readPart(
        partId: Long,
        maxBytes: Int,
    ): PartRead {
        partsRead += partId
        val bytes = partBytes[partId] ?: return PartRead.Missing
        return if (bytes.size > maxBytes) PartRead.TooLarge else PartRead.Bytes(bytes)
    }

    /** Set to make [count] throw, as a provider that cannot answer does. */
    var countFailure: Throwable? = null

    override suspend fun count(kind: MessageKind): Int {
        countFailure?.let { throw it }
        return pageable.count { it.kind == kind }
    }

    /** Every [countAbove] question as `(kind, afterId)`, in order. */
    val countAboveQueries = mutableListOf<Pair<MessageKind, Long>>()

    override suspend fun countAbove(
        kind: MessageKind,
        afterId: Long,
    ): Int {
        countAboveQueries += kind to afterId
        countFailure?.let { throw it }
        return pageable.count { it.kind == kind && it.id > afterId }
    }

    /** Set to make [threadIdsOf] throw, as a provider with no role or no permission does. */
    var threadIdsFailure: Throwable? = null

    /** Every [threadIdsOf] question as `(kind, ids)`, in order. */
    val threadIdQueries = mutableListOf<Pair<MessageKind, List<Long>>>()

    override suspend fun threadIdsOf(
        kind: MessageKind,
        ids: List<Long>,
    ): Map<Long, Long> {
        threadIdsFailure?.let { throw it }
        threadIdQueries += kind to ids
        return pageable.filter { it.kind == kind && it.id in ids }.associate { it.id to it.threadId }
    }

    override suspend fun existingIds(
        kind: MessageKind,
        ids: List<Long>,
    ): Set<Long> {
        existenceFailure?.let { throw it }
        existenceQueries += kind to ids
        existenceFailureFromCall?.let { if (existenceQueries.size >= it) error("the provider stopped answering") }
        onExistenceQuery()
        if (existenceLies) return emptySet()
        return pageable.filter { it.kind == kind && it.id in ids }.map { it.id }.toSet()
    }

    override suspend fun latestOf(threadId: Long): MessageStamp? {
        latestFailure?.let { throw it }
        return pageable
            .filter { it.threadId == threadId }
            .maxByOrNull { it.timestamp }
            ?.let { MessageStamp(MessageRef(it.id, it.kind), it.timestamp) }
    }

    private companion object {
        const val MAX_PAGE_CALLS = 1_000
    }
}
