package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.LabelWrite
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderMove
import kotlinx.coroutines.flow.Flow

/**
 * The app's own record of what each message is (`04-data-storage.md` §3), as
 * opposed to [MessageRepository], which is the messages themselves.
 *
 * A port of its own, not more methods on [MessageRepository]: that interface's
 * KDoc already said so ("a *different* store"). The provider and the encrypted
 * database fail differently and are kept in step by different rules
 * (docs/04 §3, "Keeping the two stores in sync").
 *
 * Only what has a caller today. The rest of docs/03 §3.1's sketch -- observing
 * labels, setting an override, the scan's "stale rows" query -- arrives with
 * the step that calls it (2.2), because a method declared before its caller is
 * a method nobody tests.
 *
 * `TooManyFunctions` is suppressed with step 2.31's twelfth method, `classifiedAtOf`. The split the rule asks for
 * already exists once, as `LabelMaintenance`, and it is the port that can **delete**: the scan reads label ages and
 * must not be handed that, so the read stays here with the other reads.
 */
@Suppress("TooManyFunctions")
interface LabelRepository {
    /**
     * Writes the label, replacing any earlier one for the same message.
     * Replacing is the contract, not an accident: a message is classified again
     * when the rules change, and the second verdict supersedes the first.
     *
     * **With one exception: a verdict never displaces the user's.** A label with
     * reason `USER_OVERRIDE` is not replaced by one that is not, so a scan that
     * read the sender's override before the user moved the sender cannot write
     * the old answer over the new one.
     *
     * The conversation's cached category is updated in the same write, and only
     * when [messageDate] is not older than the date it came from (ADR-0017).
     */
    suspend fun save(
        label: MessageLabel,
        messageDate: Long,
    ) = saveAll(listOf(LabelWrite(label, messageDate)))

    /** [save] for a batch, in **one** transaction: a scan page is 500 rows. */
    suspend fun saveAll(writes: List<LabelWrite>)

    /** The category the user moved this sender to, or null if they never did. */
    suspend fun senderOverride(sender: SenderBlockKey): Category?

    /**
     * The cached category of each conversation by thread id (docs/05 §7,
     * ADR-0017); a thread no label has reached is absent. Re-emitted when it
     * changes, so a tab fills as the scan's batches land.
     *
     * Never fails: a database that cannot be read is an empty map, which draws
     * every conversation under Personal rather than none (NFR-3).
     */
    fun observeConversationCategories(): Flow<Map<Long, Category>>

    /**
     * What the classifier recorded for one message, or null if it has no label
     * yet. For "Why this category?" (step 2.2d). Unlike the observing flows it
     * **fails**: an answer that could not be read must not read as "not sorted
     * yet", so the caller decides what to say.
     */
    suspend fun classificationOf(message: MessageRef): Classification?

    /**
     * The one-time code of each message of [threadId] that has one (FR-S4: the
     * OTP chip), re-emitted when a label changes. A message with no code is absent.
     *
     * **Never fails**, like the flows above: a database that cannot be read is
     * "no codes", which draws no chips rather than no conversation (NFR-3). The
     * failure is reported.
     */
    fun observeOtps(threadId: Long): Flow<Map<MessageRef, String>>

    /**
     * When each of these messages was **last labelled**, epoch milliseconds; a message with no label is absent from the
     * answer (step 2.31).
     *
     * It exists so the scan's catch-up can tell a label that belongs to the message now holding an id from one that
     * belonged to its predecessor: a label written *before* the message arrived cannot be about it
     * (`ScanInbox.catchUp`). Not folded into [classificationsOf], whose callers want a verdict and not a clock.
     */
    suspend fun classifiedAtOf(refs: List<MessageRef>): Map<MessageRef, Long>

    /**
     * What the classifier recorded for each of [refs], for those that have a label
     * (auto-clean, step 2.3c). Batched: one query per table and 500 ids, not one per
     * message. **Fails** like [classificationOf]: an unreadable store is not "nothing is
     * labelled", and a cleaner told that would delete nothing, or worse.
     */
    suspend fun classificationsOf(refs: List<MessageRef>): Map<MessageRef, Classification>

    /** Every sender the user has moved, and where to. Never fails, like the above. */
    fun observeSenderOverrides(): Flow<Map<SenderBlockKey, Category>>

    /**
     * "Move to..." (FR-S5): the sender's override, every label of that sender and
     * the cached category of the threads it is alone in, **in one transaction**.
     * Returns what they were, for [undoMove].
     *
     * @param now epoch milliseconds, for the labels' `classifiedAt`.
     */
    suspend fun moveSender(
        sender: SenderBlockKey,
        to: Category,
        now: Long,
    ): SenderMove

    /** Puts back everything [moveSender] changed, in one transaction. */
    suspend fun undoMove(
        move: SenderMove,
        now: Long,
    )
}
