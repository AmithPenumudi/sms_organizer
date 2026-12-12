package app.smsorganizer.core.data

import app.smsorganizer.core.database.AppDatabase
import app.smsorganizer.core.database.profileKey
import app.smsorganizer.core.domain.BlockedSenderRepository
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * The blocked senders in the encrypted database (`sender_profile.blocked`,
 * FR-M12, `04-data-storage.md` §3). A block now survives the process; the
 * in-memory class this replaces is what the benchmark build still uses.
 *
 * [database] is a function for the reason [RoomLabelRepository] explains.
 *
 * **Reading fails open.** A set that cannot be read is reported and observed as
 * empty: the inbox then shows every message, which is what an app that cannot
 * look something up should do -- hiding a message by mistake is NFR-3's
 * failure, showing a blocked one is the lesser. `isBlocked` and the writes
 * throw, and `ClassifyAndNotify` decides what that costs the receive path.
 *
 * @param now epoch milliseconds, for `updated_at`.
 * @param reportFailure where a swallowed read failure goes; no default, for the
 *   reason `ProcessIncomingSms` gives.
 */
class RoomBlockedSenderRepository(
    private val database: () -> AppDatabase,
    private val io: CoroutineDispatcher,
    private val now: () -> Long,
    private val reportFailure: (String, Throwable) -> Unit,
) : BlockedSenderRepository {
    override fun observeBlocked(): Flow<Set<SenderBlockKey>> =
        flow { emitAll(database().senderProfiles().observeBlocked()) }
            .map { rows ->
                rows
                    .mapNotNull { row ->
                        // A kind this build does not know is a row written by a
                        // later one; it blocks nothing here.
                        SenderBlockKind.entries
                            .firstOrNull { it.name == row.senderKind }
                            ?.let { SenderBlockKey(it, row.senderKey) }
                    }.toSet()
            }.catch { failure ->
                reportFailure("observeBlocked", failure)
                emit(emptySet())
            }.flowOn(io)

    override suspend fun isBlocked(key: SenderBlockKey): Boolean =
        withContext(io) {
            val (kind, value) = key.profileKey
            database().senderProfiles().isBlocked(kind, value)
        }

    override suspend fun block(key: SenderBlockKey) =
        withContext(io) {
            val (kind, value) = key.profileKey
            database().senderProfiles().block(kind, value, now())
        }

    override suspend fun unblock(key: SenderBlockKey) =
        withContext(io) {
            val (kind, value) = key.profileKey
            database().senderProfiles().unblock(kind, value, now())
        }
}
