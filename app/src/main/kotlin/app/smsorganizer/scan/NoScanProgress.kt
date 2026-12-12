package app.smsorganizer.scan

import app.smsorganizer.core.domain.ScanProgress
import app.smsorganizer.core.domain.ScanProgressSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** No scan, ever: what the `benchmark` build reports, since it never scans (ADR-0006). */
object NoScanProgress : ScanProgressSource {
    override fun observe(): Flow<ScanProgress?> = flowOf(null)
}
