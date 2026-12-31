package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.LabelRepository
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.LabelWrite
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderMove
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * Labels held in memory, for the modules that cannot see the encrypted
 * database (`core:database` is not visible to `core:domain` or the features,
 * docs/03 §1).
 *
 * Keyed on [MessageRef], like the real table's primary key, so saving twice
 * for one message leaves one label -- a fake that appended would let a test
 * agree with an implementation that duplicated rows.
 */
@Suppress("TooManyFunctions") // it implements LabelRepository, which is suppressed for the same reason
class FakeLabelRepository : LabelRepository {
    private val byMessage = linkedMapOf<MessageRef, MessageLabel>()

    /** Overrides a test sets up; the real ones are written by 2.2's "Move to". */
    val overrides = mutableMapOf<SenderBlockKey, Category>()

    /** Every sender [senderOverride] was asked about, in order. */
    val askedAbout = mutableListOf<SenderBlockKey>()

    /** Set to make [save] throw, as a database that cannot be opened does. */
    var saveFailure: Throwable? = null

    /** Set to make [senderOverride] throw. */
    var lookupFailure: Throwable? = null

    /** What is stored now, one per message, in the order first saved. */
    val saved: List<MessageLabel> get() = byMessage.values.toList()

    /** What `LabelRebuild` does to the real store: every label gone (a test of the rebuild uses it). */
    fun discardAll() = byMessage.clear()

    /** How many labels were written, including the ones that replaced another. */
    var saveCalls = 0
        private set

    /** The message date each label was written with, in write order. */
    val writeDates = mutableListOf<Long>()

    /** How many [saveAll] calls there were: a scan page is one. */
    var batches = 0
        private set

    override suspend fun saveAll(writes: List<LabelWrite>) {
        batches++
        saveFailure?.let { throw it }
        for (write in writes) {
            saveCalls++
            writeDates += write.messageDate
            // Mirrors the real rule: a verdict never displaces the user's.
            val existing = byMessage[write.label.message]
            val keeps =
                existing?.classification?.reason == Reason.USER_OVERRIDE &&
                    write.label.classification.reason != Reason.USER_OVERRIDE
            if (!keeps) byMessage[write.label.message] = write.label
        }
    }

    override suspend fun senderOverride(sender: SenderBlockKey): Category? {
        askedAbout += sender
        lookupFailure?.let { throw it }
        return overrides[sender]
    }

    /** The codes a screen *observes*, by thread; a test sets what a scan would have written. */
    val otpsByThread = MutableStateFlow<Map<Long, Map<MessageRef, String>>>(emptyMap())

    override fun observeOtps(threadId: Long): Flow<Map<MessageRef, String>> =
        otpsByThread.map { it[threadId].orEmpty() }

    override suspend fun classificationsOf(refs: List<MessageRef>): Map<MessageRef, Classification> {
        readFailure?.let { throw it }
        return refs.mapNotNull { ref -> byMessage[ref]?.classification?.let { ref to it } }.toMap()
    }

    /** How many times [classifiedAtOf] was asked, so a test can say a read that needed no answer did not ask. */
    var classifiedAtCalls = 0
        private set

    override suspend fun classifiedAtOf(refs: List<MessageRef>): Map<MessageRef, Long> {
        classifiedAtCalls++
        readFailure?.let { throw it }
        return refs.mapNotNull { ref -> byMessage[ref]?.classifiedAt?.let { ref to it } }.toMap()
    }

    /** Set to make [classificationOf] throw, as a database that cannot be read does. */
    var readFailure: Throwable? = null

    override suspend fun classificationOf(message: MessageRef): Classification? {
        readFailure?.let { throw it }
        return byMessage[message]?.classification
    }

    /** The cached category of each conversation; a test sets what a scan would have written. */
    val conversationCategories = MutableStateFlow<Map<Long, Category>>(emptyMap())

    /** The overrides a screen *observes*, set by the test. [overrides] is what [senderOverride] answers. */
    val observedOverrides = MutableStateFlow<Map<SenderBlockKey, Category>>(emptyMap())

    override fun observeConversationCategories(): Flow<Map<Long, Category>> = conversationCategories

    override fun observeSenderOverrides(): Flow<Map<SenderBlockKey, Category>> = observedOverrides

    /** Every [moveSender] call as `(sender, to)`, in order. */
    val moves = mutableListOf<Pair<SenderBlockKey, Category>>()

    /** Every [undoMove] call, in order. */
    val undone = mutableListOf<SenderMove>()

    /** Set to make [moveSender] throw. */
    var moveFailure: Throwable? = null

    override suspend fun moveSender(
        sender: SenderBlockKey,
        to: Category,
        now: Long,
    ): SenderMove {
        moveFailure?.let { throw it }
        moves += sender to to
        val previous = observedOverrides.value[sender]
        observedOverrides.value = observedOverrides.value + (sender to to)
        overrides[sender] = to
        return SenderMove(sender, to, previous, emptyList(), emptyList())
    }

    override suspend fun undoMove(
        move: SenderMove,
        now: Long,
    ) {
        undone += move
        val restored = observedOverrides.value.toMutableMap()
        if (move.previousOverride ==
            null
        ) {
            restored.remove(move.sender)
        } else {
            restored[move.sender] = move.previousOverride!!
        }
        observedOverrides.value = restored
        if (move.previousOverride ==
            null
        ) {
            overrides.remove(move.sender)
        } else {
            overrides[move.sender] = move.previousOverride!!
        }
    }
}
