package app.smsorganizer.core.data

import app.smsorganizer.core.database.AppDatabase
import app.smsorganizer.core.database.toEntity
import app.smsorganizer.core.database.toModel
import app.smsorganizer.core.domain.ScanStateRepository
import app.smsorganizer.core.model.ScanState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * [ScanStateRepository] over `scan_state` (`04-data-storage.md` §3). [database]
 * is a function for the reason [RoomLabelRepository] gives.
 */
class RoomScanStateRepository(
    private val database: () -> AppDatabase,
    private val io: CoroutineDispatcher,
) : ScanStateRepository {
    override suspend fun state(): ScanState? = withContext(io) { database().scanState().state()?.toModel() }

    override suspend fun save(state: ScanState) = withContext(io) { database().scanState().save(state.toEntity()) }
}
