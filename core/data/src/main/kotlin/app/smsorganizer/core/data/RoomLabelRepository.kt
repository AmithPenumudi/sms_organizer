package app.smsorganizer.core.data

import app.smsorganizer.core.database.AppDatabase
import app.smsorganizer.core.database.categoryOrNull
import app.smsorganizer.core.database.profileKey
import app.smsorganizer.core.database.toEntity
import app.smsorganizer.core.domain.LabelRepository
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.LabelWrite
import app.smsorganizer.core.model.SenderBlockKey
import kotlinx.coroutines.CoroutineDispatcher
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
 */
class RoomLabelRepository(
    private val database: () -> AppDatabase,
    private val io: CoroutineDispatcher,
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
}
