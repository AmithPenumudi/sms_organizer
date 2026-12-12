package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.LabelRepository
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.SenderBlockKey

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

    /** How many times [save] was called, including the ones that replaced. */
    var saveCalls = 0
        private set

    override suspend fun save(label: MessageLabel) {
        saveCalls++
        saveFailure?.let { throw it }
        byMessage[label.message] = label
    }

    override suspend fun senderOverride(sender: SenderBlockKey): Category? {
        askedAbout += sender
        lookupFailure?.let { throw it }
        return overrides[sender]
    }
}
