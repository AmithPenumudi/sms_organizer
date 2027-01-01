package app.smsorganizer.core.domain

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
 *
 * `TooManyFunctions` is suppressed, and the rule is right about the count. The
 * split it is asking for -- one port per message kind -- would hand the MMS
 * receive path two interfaces where it has one, because the pipeline needs
 * `markSeen` either way, and would change nothing about the single class that
 * implements both or the single fake that stands in for it. What the count is
 * really measuring is that one provider is one store (docs/03 §3.1).
 *
 * That was revisited when the label store arrived (2.1, 2.2) and the conclusion
 * stands: the label store did become a port of its own (`LabelRepository`, and
 * `LabelMaintenance` for what only reconcile and the delete path use), which
 * left this one exactly what it was -- the provider, with a few reads (`page`,
 * `existingIds`, `latestOf`) that exist for the scan and for reconcile and have
 * nowhere else to live.
 */
@Suppress("TooManyFunctions")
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
     *
     * @param replacing the id of the [insertWaitingMms] row this download was
     *   asked for, where there is one. Two things hang off it (step 1.5d-i):
     *   the row is retired once the message is stored -- **after**, so that a
     *   crash leaves a row the user can still act on rather than nothing -- and
     *   it is where the sender comes from when the downloaded message names
     *   none, which the spec allows and a carrier occasionally does.
     *
     * It **throws** when the message names no sender and there is no row to
     * take one from: an address is what a conversation is asked for, so there
     * is nowhere to put such a message and nothing to be gained by inventing
     * somewhere.
     */
    suspend fun insertIncomingMms(
        mms: IncomingMms,
        replacing: Long? = null,
    ): StoredMessage

    /**
     * Writes the row that stands for a message the carrier has announced and
     * nothing has fetched yet (step 1.5d-i, docs/04 §2).
     *
     * Called **before** the download is asked for, not after one fails: a
     * message nobody can see is a message nobody can ask for again, and the
     * push alone carries the sender, the subject, the size and the expiry.
     *
     * Idempotent on the carrier's `tr_id`, because Android redelivers a WAP
     * push the way it redelivers `SMS_DELIVER`. [StoredMessage.isNew] says which
     * happened, and when it is false the message that comes back may be the
     * waiting row *or* the downloaded message -- a push can be redelivered after
     * the fetch finished. [Message.waiting] is what tells those apart, and the
     * caller needs to: one of them means a download is already in hand, the
     * other that there is nothing left to do.
     */
    suspend fun insertWaitingMms(notification: IncomingMmsNotification): StoredMessage

    /**
     * Records that a fetch failed, on the waiting row it was asked for
     * (step 1.5d-i).
     *
     * This is what makes "mobile data was off" something the user can retry
     * (TC-MMS-03) instead of a line in logcat. A no-op where the row is gone, or
     * where the id now belongs to a message that did arrive -- which it can,
     * since the provider reuses the ids of deleted rows.
     */
    suspend fun recordMmsDownloadFailure(messageId: Long)

    /**
     * What a second attempt at the message [messageId] stands for would need,
     * or null where there is nothing left to fetch (step 1.5d-ii).
     *
     * Null covers every way the row can have stopped being a waiting message:
     * the download landed and the row was retired, the user deleted the thread,
     * or the id now belongs to a message that did arrive. A tap is a tap on
     * something the screen drew a moment ago, so all three are ordinary.
     */
    suspend fun waitingMms(messageId: Long): MmsDownloadRequest?

    /**
     * Forgets a recorded download failure, leaving the row waiting
     * (step 1.5d-ii).
     *
     * The inverse of [recordMmsDownloadFailure], and the only feedback a tap on
     * "Try again" can honestly give: the platform reports the *outcome* of a
     * fetch and never its progress, so there is nothing to show while one is in
     * flight. What there is, is a row that no longer carries a failure -- which
     * is true the moment the platform has been asked again, survives rotation
     * and process death, and goes back to saying "failed" if the new attempt
     * fails too.
     *
     * Guarded like the failure write: a no-op where the row is gone or the id
     * now belongs to a message that arrived.
     */
    suspend fun clearMmsDownloadFailure(messageId: Long)

    /**
     * Every message whose text or sender matches [query], or that came from one
     * of [numbers], newest first (FR-M11, steps 1.6a and 1.6b).
     *
     * Not a Flow, for the reason [Search] gives: a search is a question asked
     * once, not a window onto something that changes.
     *
     * The match on [query] is a substring, case-insensitively for ASCII and
     * exactly for anything else -- which is the provider's own `LIKE`, and good
     * enough for Hindi, where there is no case to ignore (docs/04 §7). The
     * result is capped, because a search for "a" otherwise reads the whole
     * provider into memory to draw a list nobody scrolls to the end of; the cap
     * is the data layer's and not the caller's, so there is one answer to "how
     * many" rather than one per screen.
     *
     * One list and not two. A message that matches both the text and a number
     * appears once, which two queries concatenated could not promise, and the
     * user typed one thing into one field: that a saved contact's name reaches
     * the message store by a different route is this layer's problem, not
     * something to show them two lists about.
     *
     * @param numbers phone numbers whose messages match whatever [query] does --
     *   in practice the numbers of the contacts [query] names, which is how a
     *   search for "Sakura" finds a message the provider only knows as
     *   `+919876500000`. As the contacts provider holds them: deciding which
     *   `address` values one of them stands for is this port's implementation to
     *   do, because it is a fact about that table (ADR-0010). An empty list is
     *   the ordinary case. **Bounded by the caller**, unlike the result cap:
     *   every number is another comparison against every row scanned, so a list
     *   of them is a cost the implementation cannot cap after the fact.
     *
     * An empty list is the ordinary answer. Callers do not pass a blank query:
     * [Search] stops those before they reach here.
     */
    suspend fun search(
        query: String,
        numbers: List<String>,
    ): List<Message>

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
     * Deletes every message of one conversation (FR-M10, step 1.6c).
     *
     * Two statements and not one, because a thread is two tables: the SMS rows
     * under `content://sms` and the MMS rows under `content://mms`, each with
     * its own column names (docs/04 §2.1). A part row and an address row belong
     * to the message above them and go when it goes -- which is the provider's
     * doing and not this app's, and the reason it matters is that an MMS part's
     * bytes are a *file*: `_data` is a path inside the provider's own storage
     * that nothing here can open, so which table the delete is sent to is the
     * only lever this app has over the photo on disk.
     *
     * The **thread** row is not ours either. Nothing in this app may write
     * `content://mms-sms/conversations`, so a conversation stops existing
     * because the provider's own triggers say its last message has gone.
     *
     * Not undoable, and that is the whole reason 1.6c's undo is a *delay* and
     * not a restore (ADR-0009): by the time this has run there is nothing left
     * to put back.
     *
     * A message still in the outbox goes with the rest. Its status report then
     * arrives for a row that is not there, which is a case the send path
     * already answers -- [message] returning null is a real answer, for exactly
     * this reason (docs/03 §3.1).
     */
    suspend fun deleteConversation(threadId: Long)

    /**
     * Marks every message in a thread read and seen.
     *
     * `read` is what the inbox shows in bold; `seen` is what suppresses the
     * system's own unread badge. The platform treats them as separate facts and
     * the default SMS app is responsible for both (docs/04 §2), so they are set
     * together and never one without the other.
     */
    suspend fun markThreadRead(threadId: Long)

    /**
     * Deletes the messages named, and only those (FR-M18, step 1.7d).
     *
     * A [MessageRef] and not an id, because `content://sms` and `content://mms`
     * both count `_id` from 1 (docs/04 2.1): a bulk delete given bare numbers
     * would take the wrong rows in one of the two tables. docs/03 3.1 sketched
     * this as `delete(smsIds: List<Long>)` before MMS existed in the app, and
     * that signature is why the sketch is now wrong there rather than here.
     *
     * The list is the unit of work. The UI has a selection, not a sequence of
     * decisions, so a loop of single deletes would give the user three ways to
     * half-finish where the requirement asks for one.
     *
     * True when the provider removed as many rows as were asked for, in each table. False says only that
     * some of [refs] may still be there: a refusal can be "0 rows" with no exception.
     */
    suspend fun deleteMessages(refs: List<MessageRef>): Boolean

    /**
     * Marks the messages named read and seen, and only those (FR-M18, 1.7d).
     *
     * Both flags, for [markThreadRead]'s reason: the platform keeps `read` and
     * `seen` apart and the default SMS app owns both.
     */
    suspend fun markMessagesRead(refs: List<MessageRef>)

    /**
     * Marks the messages named **unread** -- the other half of [markMessagesRead] (FR-M10, step 2.35).
     *
     * **`read` only; `seen` is left as it is.** `seen` is what suppresses the platform's own unread badge and
     * notification for a message the user has already been told about; setting it back to 0 would make the
     * system announce the message a second time. What the user asked for is the bold row and the count, which
     * are `read`.
     */
    suspend fun markMessagesUnread(refs: List<MessageRef>)

    /**
     * The newest **received** message of [threadId] -- a message in the inbox box, never a sent one, a draft or
     * a failed send -- or null when there is none. What *Mark conversation unread* marks: the unread count the
     * inbox shows counts received rows only (FR-M19), so marking a sent message unread would change nothing
     * the user can see. Throws when the provider cannot answer, for the reason [latestOf] does.
     */
    suspend fun latestReceivedOf(threadId: Long): MessageStamp?

    /**
     * Marks every unread message read and seen -- *Mark everything read*.
     *
     * One call and not a thread-by-thread loop: the provider can answer "every
     * row that is still unread" without being told which threads exist, and
     * asking it that way means there is no list for a new thread to arrive into
     * halfway through.
     *
     * In phase 1 "everything" is every thread there is. The muted and archived
     * threads TC-SEL-03 also names arrive with FR-M19 and FR-M15 in phase 2.5;
     * docs/07 7.2 row 1.7d-a holds that half until then.
     */
    suspend fun markAllRead()

    /**
     * Up to [limit] messages of one table with `_id` greater than [afterId], in
     * ascending `_id` order -- every row, whatever its box, so a caller's
     * checkpoint advances past the ones it chooses to skip (`ScanInbox`).
     *
     * **A [kind] and not just an id**: the two tables count from 1, so "after
     * 100" means nothing until it says which table (docs/04 §3).
     */
    suspend fun page(
        kind: MessageKind,
        afterId: Long,
        limit: Int,
    ): List<Message>

    /**
     * Writes [batch] into the provider **as it is** (step 2.7b): each keeps its own date, box and read state, and
     * gets the
     * thread the provider assigns. Returns the stored rows, in order, with the ids the provider gave them. **No
     * notification
     * and no classification here**: these are history, and what labels them is the caller. Throws when the provider
     * refuses,
     * leaving whatever was written before the failure (the caller recovers by running the same import again).
     */
    suspend fun importSms(batch: List<ImportedSms>): List<Message>

    /**
     * Up to [limit] **downloaded** multimedia messages with `_id` above [afterId], lowest first, with everything a
     * backup writes except the bytes of their parts (step 2.7d, ADR-0028). A waiting notification is not a message and
     * is not here. The page is small by design: callers ask for [MMS_EXPORT_PAGE] at a time.
     */
    suspend fun exportableMmsPage(
        afterId: Long,
        limit: Int,
    ): List<ExportableMms>

    /** How many rows [exportableMmsPage] will return in all, and how many MMS are still waiting at the carrier. */
    suspend fun countMms(): MmsCounts

    /**
     * The bytes of one part, read **now** and only if they fit in [maxBytes] (ADR-0028): [PartRead.TooLarge] when they
     * do not, without having read them all, and [PartRead.Missing] when the provider has no file for it.
     */
    suspend fun readPart(
        partId: Long,
        maxBytes: Int,
    ): PartRead

    /**
     * Writes one picture or group message into the provider **as it is** (step 2.7d, ADR-0028): its box, dates, read
     * state, every address, every part. Returns the stored message, or null when the provider refused the row. **A
     * failure after the row was written removes the row again**, so a re-run is not fooled by half a message into
     * believing it is already there. No notification and no classification: the caller labels.
     */
    suspend fun importMms(mms: ImportedMms): Message?

    /**
     * How many rows the provider's [kind] table holds (step 2.7: an export's header carries the count, and the
     * progress it shows needs a total). Read without reading the rows' text. **Throws** when the provider cannot
     * answer, so an unreadable table is never an empty one.
     */
    suspend fun count(kind: MessageKind): Int

    /**
     * How many rows of [kind] have an `_id` above [afterId] -- what a scan resumed from that checkpoint still has to
     * read (step 2.32). [count] asks for the whole table, which is the wrong total for a scan that has already done
     * part of it.
     * Counts **every** row, as [page] returns every row, so the number is the one the scan will pass over.
     *
     * **Throws** when the provider cannot answer, like [count]: an unreadable table is never an empty one.
     */
    suspend fun countAbove(
        kind: MessageKind,
        afterId: Long,
    ): Int

    /**
     * Which of [ids] are still in the provider's [kind] table, for reconcile
     * (ADR-0019). Asked about **named** rows and never "list everything", so a
     * provider that answers nothing cannot be mistaken for one that was emptied.
     *
     * **Throws, and never answers an empty set it did not read**: a null cursor,
     * a refused read (`SecurityException`, no role or no permission) and any other
     * failure are exceptions. The caller deletes labels on the strength of what is
     * missing from this answer, so an answer that could be a failure in disguise
     * would delete them all.
     */
    suspend fun existingIds(
        kind: MessageKind,
        ids: List<Long>,
    ): Set<Long>

    /**
     * The thread each of [ids] is filed under now, in the provider's [kind] table, for the restore check (step 2.8f,
     * ADR-0034): **one entry per id that exists**, so the answer is bounded by the ids asked about and not by the
     * table,
     * and an id that is gone is absent. Asked about **named** rows, like [existingIds], and with the same rule:
     * **throws, never answers an empty map it did not read.** A thread id of 0 or below means "not filed", and the
     * caller does not read it as an answer.
     */
    suspend fun threadIdsOf(
        kind: MessageKind,
        ids: List<Long>,
    ): Map<Long, Long>

    /**
     * The newest message of [threadId], or null when the thread has none left.
     * Throws when the provider cannot answer, for the reason [existingIds] does.
     */
    suspend fun latestOf(threadId: Long): MessageStamp?
}

/** What a backup needs to know about the MMS table before it starts. */
data class MmsCounts(
    val downloaded: Int,
    val waiting: Int,
)

/** The outcome of reading one part's bytes. */
sealed interface PartRead {
    /** The bytes, whole. Not a data class: it holds an array, and a generated `equals` would compare identities. */
    class Bytes(
        val data: ByteArray,
    ) : PartRead {
        override fun toString(): String = "Bytes(${data.size})"
    }

    data object TooLarge : PartRead

    data object Missing : PartRead
}

/** Messages per page of an MMS export: each can be megabytes, so a page is not 500 (ADR-0028). */
const val MMS_EXPORT_PAGE = 10
