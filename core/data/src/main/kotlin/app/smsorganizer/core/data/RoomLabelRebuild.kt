package app.smsorganizer.core.data

import app.smsorganizer.core.database.AppDatabase
import app.smsorganizer.core.domain.LabelRebuild
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * [LabelRebuild] over the encrypted database: one Room transaction, in one DAO that names only the derived tables
 * (ADR-0034). Failures are not caught here; the caller decides what they cost.
 */
class RoomLabelRebuild(
    private val database: () -> AppDatabase,
    private val io: CoroutineDispatcher,
) : LabelRebuild {
    override suspend fun discardLabelsAndRestartScan(classifierVersion: Int) =
        withContext(io) { database().labelRebuild().discardLabelsAndRestartScan(classifierVersion) }
}
