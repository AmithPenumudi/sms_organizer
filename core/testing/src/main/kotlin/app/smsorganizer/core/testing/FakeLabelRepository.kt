package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.LabelRepository
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.LabelWrite
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.SenderBlockKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Labels held in memory, for the modules that cannot see the encrypted
 * database (`core:database` is not visible to `core:domain` or the features,
 * docs/03 §1).
 *
 * Keyed on [MessageRef], like the real table's primary key, so saving twice
 * for one message leaves one label -- a fake that appended would let a test
 * agree with an implementation that duplicated rows.
 */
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

    /** The cached category of each conversation; a test sets what a scan would have written. */
    val conversationCategories = MutableStateFlow<Map<Long, Category>>(emptyMap())

    /** The overrides a screen *observes*, set by the test. [overrides] is what [senderOverride] answers. */
    val observedOverrides = MutableStateFlow<Map<SenderBlockKey, Category>>(emptyMap())

    override fun observeConversationCategories(): Flow<Map<Long, Category>> = conversationCategories

    override fun observeSenderOverrides(): Flow<Map<SenderBlockKey, Category>> = observedOverrides
}
