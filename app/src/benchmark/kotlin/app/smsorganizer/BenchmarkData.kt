package app.smsorganizer

import app.smsorganizer.core.data.InMemoryBlockedSenderRepository
import app.smsorganizer.core.domain.ContactRepository
import app.smsorganizer.core.domain.ConversationMetaRepository
import app.smsorganizer.core.domain.LabelMaintenance
import app.smsorganizer.core.domain.LabelRepository
import app.smsorganizer.core.domain.MessageRepository
import app.smsorganizer.core.domain.MmsCounts
import app.smsorganizer.core.domain.PartRead
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.ConversationOrganisation
import app.smsorganizer.core.model.ExportableMms
import app.smsorganizer.core.model.ImportedMms
import app.smsorganizer.core.model.ImportedSms
import app.smsorganizer.core.model.IncomingMms
import app.smsorganizer.core.model.IncomingMmsNotification
import app.smsorganizer.core.model.IncomingSms
import app.smsorganizer.core.model.LabelRef
import app.smsorganizer.core.model.LabelWrite
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.MessageStamp
import app.smsorganizer.core.model.MmsDownloadRequest
import app.smsorganizer.core.model.OutgoingSms
import app.smsorganizer.core.model.SendOutcome
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderMove
import app.smsorganizer.core.model.StoredMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlin.random.Random

/**
 * The `benchmark` build type reads fabricated messages instead of the phone's.
 *
 * This file is compiled into no other variant (ADR-0006). The reason is the
 * frame budget in `docs/06` §1.2: proving it needs a list of 10,000, and the
 * only place this app can get 10,000 real messages is the phone's own SMS
 * store. Writing them there would mix fabrications into someone's actual inbox,
 * visible to every other SMS app on the phone, and deleting them again by a
 * marker is a destructive operation that has to be exactly right. So the list
 * is built in memory instead, and nothing is read from or written to the
 * provider at all.
 *
 * What that costs, stated plainly so nobody reads more into the numbers than is
 * there: these benchmarks measure the UI -- Compose list layout, recomposition
 * and scrolling -- and not the cost of reading the provider. The provider read
 * path has its own coverage in TC-READ-01..04 (docs/07 §3.6), and a measurement
 * of it under load needs a real seeded provider, which is a decision for
 * whoever wants that number (docs/07 §3.23).
 */
internal fun repositoryOverrides(): RepositoryOverrides? =
    RepositoryOverrides(
        messages = BenchmarkMessageRepository(),
        contacts = BenchmarkContactRepository(),
        labels = BenchmarkLabelRepository(),
        labelMaintenance = BenchmarkLabelMaintenance(),
        blockedSenders = InMemoryBlockedSenderRepository(),
        conversationMeta = BenchmarkConversationMeta(),
        // The whole point: the inbox has to render without the app being the
        // phone's real SMS app.
        showsInboxWithoutRole = true,
    )

/** Nothing pinned or archived, and nothing written: the benchmark never opens the real database. */
private class BenchmarkConversationMeta : ConversationMetaRepository {
    override fun observeOrganised(): Flow<Map<Long, ConversationOrganisation>> = flowOf(emptyMap())

    override suspend fun setPinned(
        threadIds: List<Long>,
        pinned: Boolean,
        now: Long,
    ) = error("The benchmark does not organise")

    override suspend fun setArchived(
        threadIds: List<Long>,
        archived: Boolean,
        now: Long,
    ) = error("The benchmark does not organise")

    override suspend fun setMuted(
        threadIds: List<Long>,
        muted: Boolean,
    ) = error("The benchmark does not organise")

    override suspend fun isMuted(threadId: Long): Boolean = error("The benchmark does not receive messages")

    override suspend fun unarchiveOnArrival(threadId: Long) = error("The benchmark does not receive messages")

    override suspend fun pinnedAmong(threadIds: List<Long>): Set<Long> = error("The benchmark does not clean up")

    override suspend fun forget(threadId: Long) = error("The benchmark does not delete")
}

/** Throws from everything, as the stores around it do: the benchmark build must never delete labels (ADR-0019). */
private class BenchmarkLabelMaintenance : LabelMaintenance {
    override suspend fun labelCount(): Int = error("The benchmark does not reconcile")

    override suspend fun labelRefsAfter(
        kind: MessageKind,
        afterId: Long,
        limit: Int,
    ): List<LabelRef> = error("The benchmark does not reconcile")

    override suspend fun deleteLabels(refs: List<MessageRef>): Set<Long> = error("The benchmark does not delete")

    override suspend fun deleteLabelsOfThread(threadId: Long) = error("The benchmark does not delete")

    override suspend fun setConversationCache(
        threadId: Long,
        category: Category?,
        categoryAt: Long?,
    ) = error("The benchmark does not delete")
}

/**
 * No labels: the benchmark scrolls two lists and never receives a message, so
 * nothing calls this. Throwing, like [BenchmarkMessageRepository]'s writes, makes
 * a call that appears here a bug the run reports and not a silent no-op -- and
 * means this build never opens the app's real encrypted database.
 */
private class BenchmarkLabelRepository : LabelRepository {
    override suspend fun saveAll(writes: List<LabelWrite>) = error("The benchmark does not receive messages")

    override suspend fun moveSender(
        sender: SenderBlockKey,
        to: Category,
        now: Long,
    ): SenderMove = error("The benchmark does not move conversations")

    override suspend fun undoMove(
        move: SenderMove,
        now: Long,
    ) = error("The benchmark does not move conversations")

    // The inbox does read these (the tabs), and a benchmark with nothing
    // labelled draws all 10,000 rows in the Personal tab, which is the list the
    // frame budget is about.
    override fun observeConversationCategories(): Flow<Map<Long, Category>> = flowOf(emptyMap())

    override fun observeSenderOverrides(): Flow<Map<SenderBlockKey, Category>> = flowOf(emptyMap())

    override fun observeOtps(threadId: Long): Flow<Map<MessageRef, String>> = flowOf(emptyMap())

    override suspend fun senderOverride(sender: SenderBlockKey): Category? =
        error("The benchmark does not receive messages")

    override suspend fun classificationsOf(refs: List<MessageRef>): Map<MessageRef, Classification> =
        error("The benchmark does not clean up")

    override suspend fun classifiedAtOf(refs: List<MessageRef>): Map<MessageRef, Long> =
        error("The benchmark does not scan")

    override suspend fun classificationOf(message: MessageRef): Classification? =
        error("The benchmark does not explain categories")
}

/**
 * 10,000 of everything, from a fixed seed.
 *
 * Both lists are the same size on purpose, so one generator covers both
 * screens: the inbox gets 10,000 rows, and opening any thread gets 10,000
 * bubbles. The seed is fixed because a benchmark whose data changes between
 * runs cannot be compared with its own last result.
 *
 * `flowOf`, not a `StateFlow`: nothing changes while a benchmark runs, and an
 * observer registered on a provider we are not reading would only add noise.
 */
private class BenchmarkMessageRepository : MessageRepository {
    private val conversations: List<Conversation> by lazy { generateConversations() }
    private val messages: List<Message> by lazy { generateMessages() }

    override fun observeConversations(): Flow<List<Conversation>> = flowOf(conversations)

    override fun observeMessages(threadId: Long): Flow<List<Message>> = flowOf(messages)

    // The benchmark scrolls; it never receives a message. Throwing rather than
    // quietly doing nothing means a write that appears on this path is a bug
    // the run reports, not a measurement that silently stops meaning anything.
    override suspend fun insertIncoming(sms: IncomingSms): StoredMessage =
        error("The benchmark does not receive messages")

    override suspend fun insertIncomingMms(
        mms: IncomingMms,
        replacing: Long?,
    ): StoredMessage = error("The benchmark does not receive messages")

    override suspend fun insertWaitingMms(notification: IncomingMmsNotification): StoredMessage =
        error("The benchmark does not receive messages")

    override suspend fun recordMmsDownloadFailure(messageId: Long) = error("The benchmark does not receive")

    override suspend fun clearMmsDownloadFailure(messageId: Long) = error("The benchmark does not receive")

    // No fabricated message is waiting at a carrier: every one of them has its
    // bytes already, so the bubble never offers a download and nothing can tap
    // it. Throwing says so, where returning null would read as "that row is not
    // waiting" and quietly pass a bug off as an answer.
    override suspend fun waitingMms(messageId: Long): MmsDownloadRequest =
        error("The benchmark does not download messages")

    // The search screen is not benchmarked: 1.2d measures the two lists that
    // hold 10,000 rows, and a search answers with 200 at most (docs/07 §3.23).
    override suspend fun search(
        query: String,
        numbers: List<String>,
    ): List<Message> = error("The benchmark does not search")

    // Nor does it delete: the measurement is a list of 10,000 being scrolled,
    // and a benchmark that shortened its own list would stop comparing with its
    // last run (ADR-0006).
    override suspend fun deleteConversation(threadId: Long) = error("The benchmark does not delete")

    // The benchmark build never scans: it has no provider to read and must not
    // start labelling its fabricated messages into the real database.
    override suspend fun page(
        kind: MessageKind,
        afterId: Long,
        limit: Int,
    ): List<Message> = error("The benchmark does not scan")

    // Nor does it reconcile: it has no provider, and the database it never opens must
    // not be reached by deleting labels on the strength of a provider that is not there.
    override suspend fun importSms(batch: List<ImportedSms>): List<Message> = error("The benchmark does not import")

    override suspend fun importMms(mms: ImportedMms): Message? = error("The benchmark does not import")

    override suspend fun exportableMmsPage(
        afterId: Long,
        limit: Int,
    ): List<ExportableMms> = error("The benchmark does not export")

    override suspend fun countMms(): MmsCounts = error("The benchmark does not export")

    override suspend fun readPart(
        partId: Long,
        maxBytes: Int,
    ): PartRead = error("The benchmark does not export")

    override suspend fun count(kind: MessageKind): Int = error("The benchmark does not export")

    override suspend fun countAbove(
        kind: MessageKind,
        afterId: Long,
    ): Int = error("The benchmark does not scan")

    override suspend fun existingIds(
        kind: MessageKind,
        ids: List<Long>,
    ): Set<Long> = error("The benchmark does not reconcile")

    override suspend fun threadIdsOf(
        kind: MessageKind,
        ids: List<Long>,
    ): Map<Long, Long> = error("The benchmark does not check for a restore")

    override suspend fun latestOf(threadId: Long): MessageStamp? = error("The benchmark does not reconcile")

    override suspend fun markSeen(message: Message) = error("The benchmark does not receive messages")

    override suspend fun markThreadRead(threadId: Long) = error("The benchmark does not mark threads read")

    override suspend fun deleteMessages(refs: List<MessageRef>): Boolean = error("The benchmark does not delete")

    override suspend fun markMessagesRead(refs: List<MessageRef>) = error("The benchmark does not mark messages read")

    override suspend fun markMessagesUnread(refs: List<MessageRef>) = error("The benchmark does not mark unread")

    override suspend fun latestReceivedOf(threadId: Long): MessageStamp? = error("The benchmark does not mark unread")

    override suspend fun markAllRead() = error("The benchmark does not mark messages read")

    override suspend fun insertOutgoing(sms: OutgoingSms): Message = error("The benchmark does not send")

    override suspend fun recordSendOutcome(
        messageId: Long,
        outcome: SendOutcome,
    ) = error("The benchmark does not send")

    // Reading one row by id is the send path's: a status report and a Retry tap
    // each arrive with an id and nothing else (step 1.4c). The benchmark scrolls
    // lists and never sends, so this throws with the rest of them rather than
    // searching 10,000 fabricated messages for one.
    override suspend fun message(messageId: Long): Message? = error("The benchmark does not send")
}

/**
 * Nobody is saved.
 *
 * A real lookup would hit the contacts provider 10,000 times and make the
 * measurement depend on how many contacts the phone has, which is a different
 * thing to measure. Every row therefore shows its address, which is what an
 * Indian inbox mostly shows anyway (docs/06 §1.2a).
 */
private class BenchmarkContactRepository : ContactRepository {
    override suspend fun lookup(address: String): Contact? = null

    override fun canReadContacts() = false

    override suspend fun isSaved(address: String): Boolean = error("The benchmark does not clean")

    // Nobody is saved, so no name resolves to a number -- and the search screen
    // is not benchmarked anyway. Empty rather than a throw, unlike the writes on
    // the message repository: this one is a read with an honest empty answer,
    // which is the same answer a phone with no contacts gives.
    override suspend fun numbersNamed(name: String): List<String> = emptyList()

    override suspend fun numberAt(uri: String): String? = null
}

private fun generateConversations(): List<Conversation> {
    val random = Random(SEED)
    return List(ITEM_COUNT) { index ->
        Conversation(
            threadId = index + 1L,
            // Descending, like the provider's own ordering, so the list is not
            // re-sorted on the way to the screen.
            timestamp = START_MILLIS - index * MINUTE_MILLIS,
            snippet = BODIES[random.nextInt(BODIES.size)],
            messageCount = 1 + random.nextInt(MAX_MESSAGE_COUNT),
            // Roughly one unread in four, so the unread styling is exercised and
            // not measured on either extreme.
            isRead = random.nextInt(UNREAD_IN) != 0,
            addresses = listOf(ADDRESSES[index % ADDRESSES.size]),
        )
    }
}

/**
 * One thread, so **one** address on every message.
 *
 * Not `ADDRESSES[index % size]`, which is right for the inbox and wrong here: a
 * thread is a conversation with somebody. Cycling senders inside one made
 * `ObserveConversation` resolve seven distinct addresses and title the screen
 * "AX-HDFCBK-T, VM-ICICIT-S, JD-AMA..." -- correct behaviour, absurd data.
 */
private fun generateMessages(): List<Message> {
    val random = Random(SEED)
    val correspondent = ADDRESSES.first()
    return List(ITEM_COUNT) { index ->
        // Alternating sides, so the scroll measures both bubble layouts rather
        // than one of them 10,000 times.
        val outgoing = index % 2 != 0
        Message(
            id = index + 1L,
            threadId = 1L,
            // Ours carry the recipient's address too, as the provider stores
            // them: a thread has one address, not one per direction.
            address = correspondent,
            // Different pools per direction. Nobody texts themselves an OTP,
            // and a reply is short -- which is also what keeps the long
            // wrapping bubbles on one side, where the layout cost actually is.
            body =
                if (outgoing) {
                    REPLIES[random.nextInt(REPLIES.size)]
                } else {
                    BODIES[random.nextInt(BODIES.size)]
                },
            // Ascending, as a conversation reads, oldest first.
            timestamp = START_MILLIS - (ITEM_COUNT - index) * MINUTE_MILLIS,
            box = if (outgoing) MessageBox.SENT else MessageBox.INBOX,
            isRead = true,
        )
    }
}

/** The frame budget in docs/06 §1.2 is stated for this many. */
private const val ITEM_COUNT = 10_000

private const val SEED = 1_202
private const val MINUTE_MILLIS = 60_000L
private const val MAX_MESSAGE_COUNT = 40
private const val UNREAD_IN = 4

/** 4 December 2026, 12:00 UTC. Fixed, so a run is comparable with the last. */
private const val START_MILLIS = 1_796_472_000_000L

/**
 * Senders of the shapes an Indian inbox actually holds: DLT headers for
 * transactional and promotional senders, and a few numbers. All fabricated --
 * the numbers are in the 98765 0xxxx range the docs use for examples, and never
 * a real subscriber (CLAUDE.md).
 */
private val ADDRESSES =
    listOf(
        "AX-HDFCBK-T",
        "VM-ICICIT-S",
        "JD-AMAZON-P",
        "AD-SWIGGY-P",
        "+919876500000",
        "+919876500001",
        "+919876500002",
    )

/**
 * What the other side sends: bodies of varying length, because a list of
 * identical rows measures nothing -- the two-line rows and the wrapping bubbles
 * are where layout costs show up.
 */
private val BODIES =
    listOf(
        "See you at 7",
        "On my way",
        "123456 is your OTP. Valid for 10 minutes. Do not share it with anyone.",
        "Rs.2,499.00 debited from a/c XX1234 to a merchant. Not you? Report it in the app.",
        "FLAT 60% OFF on your next 3 orders. Use code SAVE60. T&C apply.",
        "Your order has been shipped and will arrive by Friday evening. Track it in the app.",
        "Thanks!",
        "Can you send the address again? I think I have the wrong one saved from last time.",
    )

/** What we send. Short, the way replies are. */
private val REPLIES =
    listOf(
        "On my way",
        "Yes, book it",
        "Thanks!",
        "Running late, start without me",
        "Can you send the address again? I think I have the wrong one saved.",
    )
