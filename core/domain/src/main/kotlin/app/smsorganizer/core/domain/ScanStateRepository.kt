package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ScanState

/** Where the first scan is up to, so a scan that dies resumes instead of restarting. */
interface ScanStateRepository {
    /** The checkpoint, or null when no scan has ever run on this database. */
    suspend fun state(): ScanState?

    /** Replaces the checkpoint. There is one. */
    suspend fun save(state: ScanState)
}
