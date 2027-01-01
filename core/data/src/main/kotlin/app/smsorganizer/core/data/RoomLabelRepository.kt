package app.smsorganizer.core.data

import app.smsorganizer.core.database.AppDatabase
import app.smsorganizer.core.database.categoryOrNull
import app.smsorganizer.core.database.moveSender
import app.smsorganizer.core.database.profileKey
import app.smsorganizer.core.database.toEntity
import app.smsorganizer.core.database.toModel
import app.smsorganizer.core.database.undoMove
import app.smsorganizer.core.domain.LabelRepository
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.LabelWrite
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import app.smsorganizer.core.model.SenderMove
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * [LabelRepository] over the encrypted database (`04-data-storage.md` §3).
 *
 * In `core:data` and not in `core:database`: docs/03 §1 gives `core:database`
 * sight of `core:model` only, and gives `core:data` sight of the domain
 * interfaces and the database -- the same split every other repository has.
 *
 * [database] is a function, called inside the IO dispatch on every use, because
 * opening the encrypted database is a Keystore call, a file read and a native
 * library load, and any of them can fail. Held as a value, a failed open would
 * fail the construction of the receive pipeline and cost the message; held as a
 * function, it fails the one call that wanted a label -- which `ClassifyAndNotify`
 * already survives -- and is tried again on the next message. The caller memoises
 * a success (`Lazy` does not cache a failure).
 *
 * Failures are not caught here. The caller decides what a database that cannot
 * be opened costs (`ClassifyAndNotify`: the label, never the notification).
 *
 * `TooManyFunctions` is suppressed for the reason `LabelRepository` is: it implements that port, and the split the rule
 * asks for (`LabelMaintenance`) is the one that can delete.
 */
@Suppress("TooManyFunctions")
class RoomLabelRepository(
    private val database: () -> AppDatabase,
    private val io: CoroutineDispatcher,
    private val reportFailure: (String, Throwable) -> Unit,
) : LabelRepository {
    override suspend fun saveAll(writes: List<LabelWrite>) =
        withContext(io) {
            database().messageLabels().saveAll(writes.map { it.toEntity() })
        }

    override suspend fun senderOverride(sender: SenderBlockKey): Category? =
        withContext(io) {
            val (kind, key) = sender.profileKey
            categoryOrNull(database().senderProfiles().overrideCategory(kind, key))
        }

    override suspend fun classificationOf(message: MessageRef): Classification? =
        withContext(io) {
            database()
                .messageLabels()
                .labelOf(message.kind.name, message.id)
                ?.toModel()
                ?.classification
        }

    override suspend fun classificationsOf(refs: List<MessageRef>): Map<MessageRef, Classification> =
        storedLabels(refs).associate { it.message to it.classification }

    override suspend fun classifiedAtOf(refs: List<MessageRef>): Map<MessageRef, Long> =
        storedLabels(refs).associate { it.message to it.classifiedAt }

    /** The labels these messages have, a batch of ids per query; a message with none is simply absent. */
    private suspend fun storedLabels(refs: List<MessageRef>): List<MessageLabel> =
        withContext(io) {
            val dao = database().messageLabels()
            MessageKind.entries.flatMap { kind ->
                refs
                    .filter { it.kind == kind }
                    .map { it.id }
                    .chunked(LABEL_BATCH)
                    .flatMap { ids -> dao.labelsOf(kind.name, ids).map { it.toModel() } }
            }
        }

    override suspend fun moveSender(
        sender: SenderBlockKey,
        to: Category,
        now: Long,
    ): SenderMove = withContext(io) { database().moveSender(sender, to, now) }

    override suspend fun undoMove(
        move: SenderMove,
        now: Long,
    ) = withContext(io) { database().undoMove(move, now) }

    /**
     * **Fails open to "nothing labelled"**: a database that cannot be read is an
     * empty map, which draws every conversation in the Personal tab -- an inbox
     * with the wrong tabs and not an inbox that crashed or lost a conversation
     * (NFR-3). The failure is reported.
     */
    override fun observeConversationCategories(): Flow<Map<Long, Category>> =
        flow { emitAll(database().messageLabels().observeCategories()) }
            .map { rows ->
                rows.mapNotNull { row -> categoryOrNull(row.category)?.let { row.threadId to it } }.toMap()
            }.catch { failure ->
                reportFailure("observeConversationCategories", failure)
                emit(emptyMap())
            }.flowOn(io)

    /** **Fails open to "no codes"**: no chips, the conversation still draws (NFR-3). The failure is reported. */
    override fun observeOtps(threadId: Long): Flow<Map<MessageRef, String>> =
        flow { emitAll(database().messageLabels().observeOtps(threadId)) }
            .map { rows ->
                rows
                    .mapNotNull { row ->
                        MessageKind.entries.firstOrNull { it.name == row.kind }?.let {
                            MessageRef(row.providerId, it) to
                                row.otp
                        }
                    }.toMap()
            }.catch { failure ->
                reportFailure("observeOtps", failure)
                emit(emptyMap())
            }.flowOn(io)

    override fun observeSenderOverrides(): Flow<Map<SenderBlockKey, Category>> =
        flow { emitAll(database().senderProfiles().observeOverrides()) }
            .map { rows ->
                rows
                    .mapNotNull { row ->
                        val kind = SenderBlockKind.entries.firstOrNull { it.name == row.senderKind }
                        val category = categoryOrNull(row.category)
                        if (kind == null || category == null) null else SenderBlockKey(kind, row.senderKey) to category
                    }.toMap()
            }.catch { failure ->
                reportFailure("observeSenderOverrides", failure)
                emit(emptyMap())
            }.flowOn(io)

    private companion object {
        /** SQLite caps the variables in one statement. */
        const val LABEL_BATCH = 500
    }
}
