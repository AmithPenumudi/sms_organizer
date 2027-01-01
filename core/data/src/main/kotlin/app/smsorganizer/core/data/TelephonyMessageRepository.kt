package app.smsorganizer.core.data

import android.content.ContentResolver
import android.content.Context
import android.database.ContentObserver
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.provider.Telephony
import android.util.Log
import app.smsorganizer.core.domain.MessageRepository
import app.smsorganizer.core.domain.MmsCounts
import app.smsorganizer.core.domain.PartRead
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.ExportableMms
import app.smsorganizer.core.model.ImportedMms
import app.smsorganizer.core.model.ImportedSms
import app.smsorganizer.core.model.IncomingMms
import app.smsorganizer.core.model.IncomingMmsNotification
import app.smsorganizer.core.model.IncomingSms
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.MessageStamp
import app.smsorganizer.core.model.MmsDownloadRequest
import app.smsorganizer.core.model.OutgoingSms
import app.smsorganizer.core.model.PerfCount
import app.smsorganizer.core.model.PerfStage
import app.smsorganizer.core.model.SendOutcome
import app.smsorganizer.core.model.StageTrace
import app.smsorganizer.core.model.StoredMessage
import app.smsorganizer.core.model.stage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * The facade over the Telephony data source (`02-architecture.md` §3.3): it adds
 * the threading and the change notifications, and knows no column names.
 *
 * Reads go through a `ContentObserver` turned into a Flow, debounced, exactly as
 * `03-code-structure.md` §3.3 draws it: one incoming SMS can fire the observer
 * several times, and re-running the query for each of them is wasted work that
 * the UI sees as a flicker.
 *
 * [TelephonySmsDataSource] is built here rather than injected. It is not a seam
 * anyone needs to swap: its whole purpose is column names and cursors, so a test
 * that replaced it would be testing nothing (see `FakeTelephonyProvider`, which
 * substitutes the *provider* instead and leaves the real SQL in place).
 *
 * A `Context` rather than a `ContentResolver`, since step 1.5c-ii: storing a
 * downloaded MMS has to ask `Telephony.Threads.getOrCreateThreadId` which
 * conversation it belongs to, and that platform call takes a `Context`. The
 * resolver is taken off it here so there is one source of it rather than two.
 *
 * `TooManyFunctions` is suppressed for the reason [MessageRepository] suppresses
 * it: this is that interface, implemented once, and the count is the port's.
 */
@Suppress("TooManyFunctions")
class TelephonyMessageRepository(
    context: Context,
    private val io: CoroutineDispatcher,
    /**
     * Debug-only stage timings (step 2.8k); [StageTrace.Off] in a build that ships. Counts and durations, nothing else.
     */
    private val trace: StageTrace = StageTrace.Off,
    private val nanoTime: () -> Long = System::nanoTime,
) : MessageRepository {
    private val contentResolver: ContentResolver = context.contentResolver
    private val source = TelephonySmsDataSource(contentResolver)
    private val mmsSource = TelephonyMmsDataSource(context)
    private val backupSource = MmsBackupDataSource(context, mmsSource)

    override suspend fun page(
        kind: MessageKind,
        afterId: Long,
        limit: Int,
    ): List<Message> =
        withContext(io) {
            when (kind) {
                MessageKind.SMS -> source.readPage(afterId, limit)
                MessageKind.MMS -> mmsSource.readPage(afterId, limit)
            }
        }

    override suspend fun importSms(batch: List<ImportedSms>): List<Message> =
        withContext(io) { source.readMessages(source.insertBatch(batch)) }

    override suspend fun exportableMmsPage(
        afterId: Long,
        limit: Int,
    ): List<ExportableMms> = withContext(io) { backupSource.exportablePage(afterId, limit) }

    override suspend fun importMms(mms: ImportedMms): Message? = withContext(io) { backupSource.importMms(mms) }

    override suspend fun countMms(): MmsCounts = withContext(io) { backupSource.counts() }

    override suspend fun readPart(
        partId: Long,
        maxBytes: Int,
    ): PartRead = withContext(io) { backupSource.readPart(partId, maxBytes) }

    override suspend fun count(kind: MessageKind): Int =
        withContext(io) {
            when (kind) {
                MessageKind.SMS -> source.count()
                MessageKind.MMS -> mmsSource.count()
            }
        }

    override suspend fun countAbove(
        kind: MessageKind,
        afterId: Long,
    ): Int =
        withContext(io) {
            when (kind) {
                MessageKind.SMS -> source.countAbove(afterId)
                MessageKind.MMS -> mmsSource.countAbove(afterId)
            }
        }

    override suspend fun existingIds(
        kind: MessageKind,
        ids: List<Long>,
    ): Set<Long> =
        withContext(io) {
            when (kind) {
                MessageKind.SMS -> source.existingIds(ids)
                MessageKind.MMS -> mmsSource.existingIds(ids)
            }
        }

    override suspend fun threadIdsOf(
        kind: MessageKind,
        ids: List<Long>,
    ): Map<Long, Long> =
        withContext(io) {
            when (kind) {
                MessageKind.SMS -> source.threadIdsOf(ids)
                MessageKind.MMS -> mmsSource.threadIdsOf(ids)
            }
        }

    /** Newest across both tables; on one date the SMS wins, which nothing depends on. */
    override suspend fun latestOf(threadId: Long): MessageStamp? =
        withContext(io) {
            val sms =
                source
                    .latestStamp(
                        threadId,
                    )?.let { MessageStamp(MessageRef(it.first, MessageKind.SMS), it.second) }
            val mms =
                mmsSource
                    .latestStamp(
                        threadId,
                    )?.let { MessageStamp(MessageRef(it.first, MessageKind.MMS), it.second) }
            listOfNotNull(sms, mms).maxByOrNull { it.date }
        }

    override fun observeConversations(): Flow<List<Conversation>> =
        observe(Telephony.MmsSms.CONTENT_URI) {
            // One query per table, counted in memory (FR-M19): never one per thread.
            // Added per thread, not `plus`ed as maps: that would keep one side's count for a
            // thread that has unread SMS *and* unread MMS.
            val unread = mutableMapOf<Long, Int>()
            for (counts in listOf(source.unreadByThread(), mmsSource.unreadByThread())) {
                counts.forEach { (thread, count) -> unread.merge(thread, count, Int::plus) }
            }
            source
                .readConversations()
                .map { it.copy(unreadCount = unread[it.threadId] ?: 0) }
                .withPreviews()
                .withDrafts()
        }

    /**
     * Marks every thread whose newest message is an **unsent draft** and makes its preview that draft's own text
     * (docs/04 §2). The provider's snippet cannot say which it is, and another app's `threads` table may hold other
     * words, so the text marked "Draft" is read from the draft itself.
     *
     * Two queries when there is no draft at all, which is the ordinary inbox: one per table for the draft rows. Only
     * the threads that hold one are asked for their newest message, with the plain read of [plainNewestByDate] from the
     * start and not the sub-select previews try first. **Fails open** like [derivePreviews]: the rows stay as the
     * provider had them, unmarked, and only a count and the exception's type are logged.
     */
    private fun List<Conversation>.withDrafts(): List<Conversation> =
        try {
            val drafts =
                source.drafts().mapKeys { MessageRef(it.key, MessageKind.SMS) } +
                    mmsSource.drafts().mapKeys { MessageRef(it.key, MessageKind.MMS) }
            if (drafts.isEmpty()) {
                this
            } else {
                val threads = drafts.values.distinct()
                val newest = newestOf(threads, source.datesIn(threads), mmsSource.datesIn(threads))
                val texts = textsOf(newest.filterValues { it in drafts })
                map { conversation ->
                    texts[conversation.threadId]?.let { conversation.copy(snippet = it, isDraft = true) }
                        ?: conversation
                }
            }
        } catch (denied: SecurityException) {
            unmarkedDrafts(denied)
        } catch (noCursor: IllegalStateException) {
            unmarkedDrafts(noCursor)
        } catch (rejected: IllegalArgumentException) {
            unmarkedDrafts(rejected)
        } catch (rejected: SQLiteException) {
            unmarkedDrafts(rejected)
        }

    private fun List<Conversation>.unmarkedDrafts(failure: Exception): List<Conversation> {
        Log.w(TAG, "drafts not marked in $size threads: ${failure.javaClass.simpleName}")
        return this
    }

    /**
     * What a thread's last message said, remembered against the thread's own date and message count: a new message
     * moves
     * both, so the entry goes stale exactly when the preview would. Only threads whose provider snippet is blank are
     * here.
     */
    private data class Preview(
        val timestamp: Long,
        val messageCount: Int,
        val text: String,
    )

    private val previews = ConcurrentHashMap<Long, Preview>()

    /**
     * Fills a **blank** provider snippet from the thread's newest message (docs/04 §2).
     *
     * Another app that holds the default SMS role owns the `threads` table and may leave `snippet` empty over a thread
     * whose messages are
     * perfectly readable; the row then said "Attachment". A snippet the provider did fill is never touched here
     * ([withDrafts] is the one exception). The text
     * goes into the same
     * `snippet` field the screens already read, so the OTP masking of a call (FR-S11) and every list that shows a
     * snippet apply to it
     * unchanged. Nothing here logs a body.
     *
     * Remembered per thread (see [Preview]) so a blank-snippet thread costs its extra reads once per change, not once
     * per emission,
     * and entries for threads that are no longer blank are dropped.
     */
    private fun List<Conversation>.withPreviews(): List<Conversation> {
        val blank = filter { it.snippet.isBlank() }
        previews.keys.retainAll(blank.map { it.threadId }.toSet())
        if (blank.isEmpty()) return this
        val missing =
            blank.filterNot { conversation ->
                previews[conversation.threadId]?.isCurrentFor(conversation) == true
            }
        val startedAt = nanoTime()
        val derived = if (missing.isEmpty()) emptyMap() else derivePreviews(missing)
        trace.stage(
            PerfStage.DerivePreviews,
            (nanoTime() - startedAt) / NANOS_PER_MS,
            mapOf(PerfCount.Blank to blank.size, PerfCount.Cached to blank.size - missing.size),
        )
        return map { conversation ->
            when {
                conversation.snippet.isNotBlank() -> {
                    conversation
                }

                else -> {
                    conversation.copy(
                        snippet =
                            previews[conversation.threadId]?.takeIf { it.isCurrentFor(conversation) }?.text
                                ?: derived[conversation.threadId].orEmpty(),
                    )
                }
            }
        }
    }

    private fun Preview.isCurrentFor(conversation: Conversation) =
        timestamp == conversation.timestamp && messageCount == conversation.messageCount

    /**
     * The newest text of every one of [missing], **in a number of queries that does not grow with the threads** (per
     * table and chunk of [PREVIEW_CHUNK] ids): the newest row of each thread in each table without any text, then the
     * text of exactly the winning rows. **That bounds the number of queries, not the work**: on a provider that will
     * not run the one-row-per-thread selection, the first read returns every message row of every blank thread
     * ([NewestPerThread]; docs/07 §3.23, TC-PERF-03). Remembered per thread; a thread with no message, or a newest with
     * no text, is remembered as blank. **Fails open and is not remembered** when the provider refuses the reads or
     * answers no cursor: every row stays blank and the next emission tries again; the number of threads and the
     * exception's type are all that is logged.
     */
    private fun derivePreviews(missing: List<Conversation>): Map<Long, String> =
        try {
            val threads = missing.map { it.threadId }
            val newest = newestOf(threads, source.newestByThread(threads), mmsSource.newestByThread(threads))
            val texts = textsOf(newest)
            missing.associate { conversation ->
                val text = texts[conversation.threadId].orEmpty()
                previews[conversation.threadId] = Preview(conversation.timestamp, conversation.messageCount, text)
                conversation.threadId to text
            }
        } catch (denied: SecurityException) {
            failedPreviews(missing.size, denied)
        } catch (noCursor: IllegalStateException) {
            failedPreviews(missing.size, noCursor)
        } catch (rejected: IllegalArgumentException) {
            // What a provider raises for a selection it will not run. A refused sub-select is already retried plain
            // (ADR-0037); if that or the text read is refused too, the preview fails open like any other refusal,
            // rather than the exception taking the whole conversation list down with it.
            failedPreviews(missing.size, rejected)
        } catch (rejected: SQLiteException) {
            failedPreviews(missing.size, rejected)
        }

    /**
     * Per thread, the newer of the two tables' newest (thread to `_id` and date); on one date the SMS wins, as in
     * [latestOf].
     */
    private fun newestOf(
        threadIds: List<Long>,
        newestSms: Map<Long, Pair<Long, Long>>,
        newestMms: Map<Long, Pair<Long, Long>>,
    ): Map<Long, MessageRef> =
        threadIds
            .mapNotNull { thread ->
                val sms = newestSms[thread]
                val mms = newestMms[thread]
                when {
                    mms != null && (sms == null || mms.second > sms.second) -> {
                        thread to MessageRef(mms.first, MessageKind.MMS)
                    }

                    sms != null -> {
                        thread to MessageRef(sms.first, MessageKind.SMS)
                    }

                    else -> {
                        null
                    }
                }
            }.toMap()

    /** The text of each thread's message in [messages], trimmed and empty where it has none. No older one stands in. */
    private fun textsOf(messages: Map<Long, MessageRef>): Map<Long, String> {
        val bodies = source.bodiesOf(messages.values.filter { it.kind == MessageKind.SMS }.map { it.id })
        val parts = mmsSource.textsOf(messages.values.filter { it.kind == MessageKind.MMS }.map { it.id })
        return messages.mapValues { (_, message) ->
            when (message.kind) {
                MessageKind.SMS -> bodies[message.id].orEmpty().trim()
                MessageKind.MMS -> parts[message.id].orEmpty().trim()
            }
        }
    }

    /** Not remembered, so the next emission tries again; a count and the exception's type are all that is logged. */
    private fun failedPreviews(
        threads: Int,
        failure: Exception,
    ): Map<Long, String> {
        Log.w(TAG, "no preview for $threads threads: ${failure.javaClass.simpleName}")
        return emptyMap()
    }

    /**
     * A thread is SMS *and* MMS, read separately and merged here (step 1.5a).
     *
     * Two queries and not the provider's own union view
     * (`content://mms-sms/conversations/{id}`): that view serves only the columns
     * the two tables share, which leaves out the part table entirely, so the body
     * of every MMS in it would be empty. `04-data-storage.md` §2 names the two
     * tables for the same reason.
     *
     * Sorted after merging, because neither half can order the other -- and
     * sortable at all only because the MMS data source has already turned
     * seconds into milliseconds (TC-READ-05).
     */
    override fun observeMessages(threadId: Long): Flow<List<Message>> =
        observe(Telephony.MmsSms.CONTENT_URI) {
            (source.readMessages(threadId) + mmsSource.readMessages(threadId)).sortedBy { it.timestamp }
        }

    /**
     * Both tables searched and the matches merged, newest first (FR-M11).
     *
     * The same two queries and the same merge as [observeMessages], and *not*
     * the provider's own `content://mms-sms/search` view: that view serves the
     * columns the two tables share, which is a row with no parts, no
     * attachments and no subscription -- and what the user tapped has to open
     * the thread at the right message in the right table.
     *
     * Each half is capped at [SEARCH_LIMIT] before the merge and the merged
     * list again after it, so an inbox whose SMS alone fill the cap cannot push
     * every MMS match off the end: the cap is about how long a list is worth
     * drawing, and both halves get to offer their newest.
     *
     * [numbers] reach the SMS half only, and that is the provider's shape rather
     * than a decision (step 1.6b). An MMS row carries no address at all: the
     * sender lives in `content://mms/{id}/addr`, reachable one message at a
     * time, so there is no column to put a `LIKE` on -- the same wall step 1.6a
     * hit trying to search photos by sender (docs/04 §7). A photo from Sakura is
     * found by the words in it, and finding it by her name would need the whole
     * addr table walked, which is one query per message on the phone.
     */
    override suspend fun search(
        query: String,
        numbers: List<String>,
    ): List<Message> =
        withContext(io) {
            (source.search(query, numbers, SEARCH_LIMIT) + mmsSource.search(query, SEARCH_LIMIT))
                .sortedByDescending { it.timestamp }
                .take(SEARCH_LIMIT)
        }

    /**
     * Write first, classify second (`02-architecture.md` §4.1).
     *
     * The row is read back after inserting rather than assembled from what was
     * sent, because the provider assigns `_id` and `thread_id` and those are not
     * ours to choose. That is one extra query per received message, which is the
     * cheapest honest way to learn a value somebody else decided.
     */
    override suspend fun insertIncoming(sms: IncomingSms): StoredMessage =
        withContext(io) {
            source.duplicateOf(sms)?.let { return@withContext StoredMessage(it, isNew = false) }

            val id =
                source.insert(sms)
                    // No row means nothing was stored, and a fabricated id would
                    // be a lie the notification then acts on. The receiver logs
                    // this and finishes: the message is lost either way, and
                    // saying so is the only useful thing left to do.
                    ?: error("The Telephony provider refused the insert")

            StoredMessage(
                message = source.readMessage(id) ?: error("Inserted row could not be read back"),
                isNew = true,
            )
        }

    /**
     * Insert first, send second (`02-architecture.md` §4.2).
     *
     * Read back rather than assembled, for the reason [insertIncoming] gives:
     * `_id` and `thread_id` are the provider's to assign, and the id is what the
     * send and every status report that follows it depend on.
     */
    override suspend fun insertOutgoing(sms: OutgoingSms): Message =
        withContext(io) {
            val id =
                source.insert(sms)
                    // Nothing was stored, so there is no id. Inventing one would
                    // hand `SmsManager` a row that does not exist and have the
                    // status receiver write the result onto whatever row did.
                    ?: error("The Telephony provider refused the insert")

            source.readMessage(id) ?: error("Inserted row could not be read back")
        }

    /**
     * Store, then classify -- the same order as [insertIncoming], for the same
     * reason (`02-architecture.md` §4.1).
     *
     * De-duplicated on the carrier's own `Message-ID` rather than on the
     * message's content: a downloaded MMS has an identifier and an SMS does not,
     * so this is both cheaper and exact where the SMS check has to be a window.
     * A message the carrier numbered twice is one message; a message it did not
     * number at all is stored, because deciding two unrelated photos are the
     * same one is the worse mistake.
     */
    override suspend fun insertIncomingMms(
        mms: IncomingMms,
        replacing: Long?,
    ): StoredMessage =
        withContext(io) {
            // `From` is optional in a retrieve-conf (step 1.5d-i). The push that
            // announced the message almost always carried one, and it is already
            // in the addr table of the row this download replaces -- so the
            // fallback is a read, not a guess.
            val from =
                mms.from
                    ?: replacing?.let { mmsSource.senderOf(it) }
                    ?: error("A downloaded MMS with no sender, and no notification row to take one from")

            mmsSource.duplicateOf(mms)?.let { stored ->
                // The message is here, so the row that stood for it is stale
                // whichever of the two writes put it there.
                replacing?.let { mmsSource.deleteWaiting(it) }
                return@withContext StoredMessage(stored, isNew = false)
            }

            val id =
                mmsSource.insert(mms, from)
                    // Nothing was stored. A fabricated id would be a lie the
                    // notification then acts on, and the message is lost either
                    // way: the receiver logs this and finishes.
                    ?: error("The Telephony provider refused the MMS insert")
            val message = mmsSource.readMessage(id) ?: error("Inserted MMS row could not be read back")

            // Last, and only once the message is readable: the other order turns
            // a crash in between into a message the user never sees and can no
            // longer ask for (docs/06 1.5d-i).
            replacing?.let { mmsSource.deleteWaiting(it) }

            StoredMessage(message = message, isNew = true)
        }

    /**
     * The row for a message still at the carrier, written before the download is
     * asked for (step 1.5d-i).
     *
     * De-duplicated on `tr_id`, which is the only identifier a push carries, and
     * read back for the reason every insert here is read back: `_id` and
     * `thread_id` are the provider's to assign, and the id is what the download's
     * result has to name to be able to complete or fail this row.
     */
    override suspend fun insertWaitingMms(notification: IncomingMmsNotification): StoredMessage =
        withContext(io) {
            mmsSource.duplicateOf(notification)?.let { return@withContext StoredMessage(it, isNew = false) }

            val id =
                mmsSource.insert(notification)
                    ?: error("The Telephony provider refused the MMS notification insert")

            StoredMessage(
                message = mmsSource.readMessage(id) ?: error("Inserted MMS notification could not be read back"),
                isNew = true,
            )
        }

    override suspend fun recordMmsDownloadFailure(messageId: Long) {
        withContext(io) { mmsSource.recordDownloadFailure(messageId) }
    }

    override suspend fun waitingMms(messageId: Long): MmsDownloadRequest? =
        withContext(io) { mmsSource.waitingMms(messageId) }

    override suspend fun clearMmsDownloadFailure(messageId: Long) {
        withContext(io) { mmsSource.clearDownloadFailure(messageId) }
    }

    override suspend fun message(messageId: Long): Message? = withContext(io) { source.readMessage(messageId) }

    override suspend fun recordSendOutcome(
        messageId: Long,
        outcome: SendOutcome,
    ) {
        withContext(io) { source.recordSendOutcome(messageId, outcome) }
    }

    /**
     * Whichever table the message is in. An id alone would not say: both tables
     * count `_id` from 1 (docs/04 §3), so an MMS marked by id would set `seen`
     * on the SMS that shares its number and leave the photo unseen.
     */
    override suspend fun markSeen(message: Message) {
        withContext(io) {
            when (message.kind) {
                MessageKind.MMS -> mmsSource.markSeen(message.id)
                MessageKind.SMS -> source.markSeen(message.id)
            }
        }
    }

    /**
     * Both tables, because the thread's own unread flag -- what the inbox draws
     * in bold -- is computed by the provider from both. Marking only the SMS
     * leaves a thread whose last message was a photo bold after the user has read
     * it.
     */
    override suspend fun markThreadRead(threadId: Long) {
        withContext(io) {
            source.markThreadRead(threadId)
            mmsSource.markThreadRead(threadId)
        }
    }

    /**
     * Both tables, SMS first, because a thread is both (FR-M10, step 1.6c).
     *
     * There is no transaction across two provider uris and nothing to build one
     * out of, so a delete that fails half-way leaves the other half of the
     * thread behind. That is the honest failure here and it is the recoverable
     * one: the conversation is still in the inbox and the user can ask again.
     * The order makes the common failure the smaller one -- losing the SMS role
     * mid-delete stops the first statement, so nothing goes at all.
     */
    override suspend fun deleteConversation(threadId: Long) {
        withContext(io) {
            source.deleteThread(threadId)
            mmsSource.deleteThread(threadId)
        }
    }

    /**
     * Emits [read] once, **at once**, then again whenever [uri] changes, a burst of changes collapsing to one re-read
     * after [REQUERY_DEBOUNCE_MS].
     *
     * The debounce is for change notifications, because one incoming SMS fires the observer several times (docs/03
     * §3.3). The first read answers no notification, so it is not held for the window: a cold open used to wait
     * [REQUERY_DEBOUNCE_MS] before its first query. (History: this comment once said "the debounce covers the
     * re-queries, not the first read", and its next sentence said a lone trigger is emitted after the window, which was
     * the truth and the opposite; step 2.8e corrected the words, 2.8i the behaviour.) The first trigger is
     * [Trigger.INITIAL] and its window is zero; every later one is a [Trigger.CHANGE] and gets the full window. A
     * change offered in the same instant does not hold it: both arrive, the first at once and the change after the
     * window (characterised on a single-threaded test dispatcher; how the real dispatchers interleave is not tested).
     *
     * **The order that matters, and why it holds.** The observer is registered **before** the first read is triggered,
     * so a change that lands while the first read runs is not lost: it is held and re-read after the window, and the
     * inbox does not sit stale until some unrelated notification wakes it. Both the registration and the initial
     * trigger are in this one coroutine, so the order is the **program order**, not a matter of which coroutine the
     * dispatcher runs first. A `merge(flowOf(Unit), changes.debounce(...))` was rejected for that reason: it runs the
     * two as separate children, and whether the registration precedes the first read is then decided by dispatch
     * order, which a test on one scheduler cannot show to be safe on another.
     */
    @OptIn(FlowPreview::class)
    private fun <T> observe(
        uri: Uri,
        read: () -> T,
    ): Flow<T> =
        callbackFlow {
            // No handler: with one, `onChange` is posted to that looper first, which
            // buys nothing here -- the callback only offers to a channel, which is
            // safe from the binder thread the provider notifies on, and the query
            // itself runs on `io` further down the chain. A main-thread hop per
            // notification would be pure overhead on the thread that draws.
            val observer =
                object : ContentObserver(null) {
                    override fun onChange(selfChange: Boolean) {
                        trySend(Trigger.CHANGE)
                    }
                }
            contentResolver.registerContentObserver(uri, true, observer)
            trySend(Trigger.INITIAL)
            awaitClose { contentResolver.unregisterContentObserver(observer) }
        }.debounce { if (it == Trigger.INITIAL) 0L else REQUERY_DEBOUNCE_MS }
            .map { read() }
            .flowOn(io)

    /** What woke [observe]: the registration's own first read, or a notification from the provider. */
    private enum class Trigger { INITIAL, CHANGE }

    private companion object {
        const val TAG = "SmsOrg/Db"

        const val NANOS_PER_MS = 1_000_000L

        /** `03-code-structure.md` §3.3: a single incoming SMS fires the observer several times. */
        const val REQUERY_DEBOUNCE_MS = 150L

        /**
         * `04-data-storage.md` §7: a search answers with at most this many
         * messages.
         *
         * It is here and not a parameter because it is a statement about what is
         * worth drawing, not about any one caller: a list nobody scrolls to the
         * end of costs the same whoever asked for it. 200 of the newest is also
         * what makes the direct `LIKE` affordable up to the ~50,000 messages §7
         * budgets for.
         */
        const val SEARCH_LIMIT = 200
    }

    /**
     * Splits the selection by table and sends each half to the class that knows
     * its column names (FR-M18, step 1.7d).
     *
     * The split is the whole point of [MessageRef]: both tables count `_id`
     * from 1 (docs/04 §2.1), so a bulk delete given bare numbers would take the
     * SMS that shares an MMS's id. SMS first, as [deleteConversation] does, so
     * that losing the default-SMS role mid-delete stops the first statement and
     * nothing goes at all.
     *
     * Each half guards its own empty list, so a selection of only photos sends
     * one statement and not two.
     */
    override suspend fun deleteMessages(refs: List<MessageRef>): Boolean =
        withContext(io) {
            val sms = refs.ids(MessageKind.SMS)
            val mms = refs.ids(MessageKind.MMS)
            // Table by table, so one table's count cannot make up for the other's. Both always run.
            val smsGone = source.deleteMessages(sms)
            val mmsGone = mmsSource.deleteMessages(mms)
            smsGone >= sms.size && mmsGone >= mms.size
        }

    /**
     * The same split, for read (FR-M18, step 1.7d).
     *
     * Both tables for [markThreadRead]'s reason: the thread's own unread flag --
     * what the inbox draws in bold -- is computed by the provider from both, so
     * marking only the SMS of a selection leaves a thread bold whose last
     * unread message was the photo in it.
     */
    override suspend fun markMessagesRead(refs: List<MessageRef>) {
        withContext(io) {
            source.markRead(refs.ids(MessageKind.SMS))
            mmsSource.markRead(refs.ids(MessageKind.MMS))
        }
    }

    /** Both tables, `read` only: see [MessageRepository.markMessagesUnread]. */
    override suspend fun markMessagesUnread(refs: List<MessageRef>) {
        withContext(io) {
            source.markUnread(refs.ids(MessageKind.SMS))
            mmsSource.markUnread(refs.ids(MessageKind.MMS))
        }
    }

    /** The newer of the two tables' newest received row, by date in milliseconds, as [latestOf] chooses. */
    override suspend fun latestReceivedOf(threadId: Long): MessageStamp? =
        withContext(io) {
            val sms =
                source
                    .latestReceivedStamp(threadId)
                    ?.let { MessageStamp(MessageRef(it.first, MessageKind.SMS), it.second) }
            val mms =
                mmsSource
                    .latestReceivedStamp(threadId)
                    ?.let { MessageStamp(MessageRef(it.first, MessageKind.MMS), it.second) }
            listOfNotNull(sms, mms).maxByOrNull { it.date }
        }

    /**
     * *Mark everything read*: two statements, one per table, neither naming a
     * thread (TC-SEL-03, step 1.7d).
     */
    override suspend fun markAllRead() {
        withContext(io) {
            source.markAllRead()
            mmsSource.markAllRead()
        }
    }

    private fun List<MessageRef>.ids(kind: MessageKind) = filter { it.kind == kind }.map { it.id }
}
