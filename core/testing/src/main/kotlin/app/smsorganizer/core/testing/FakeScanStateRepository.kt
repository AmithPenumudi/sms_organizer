package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.ScanStateRepository
import app.smsorganizer.core.model.ScanState

/** The scan checkpoint in memory. [saved] records every write, in order. */
class FakeScanStateRepository(
    var current: ScanState? = null,
) : ScanStateRepository {
    val saved = mutableListOf<ScanState>()

    override suspend fun state(): ScanState? = current

    override suspend fun save(state: ScanState) {
        saved += state
        current = state
    }
}
