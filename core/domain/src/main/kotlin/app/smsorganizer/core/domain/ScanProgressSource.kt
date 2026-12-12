package app.smsorganizer.core.domain

import kotlinx.coroutines.flow.Flow

/**
 * Where the first scan is, for the screen that shows it (FR-S6, TC-SCAN-02).
 *
 * A port of its own, with the implementation in `:app` over WorkManager: the
 * screen cannot see WorkManager, and the scan use case does not know it is being
 * watched.
 */
interface ScanProgressSource {
    /**
     * Null when no scan is queued or running. Otherwise how far it has got;
     * `ScanProgress(0, 0)` means queued or started and not yet reporting, which a
     * screen draws as indeterminate.
     */
    fun observe(): Flow<ScanProgress?>
}
