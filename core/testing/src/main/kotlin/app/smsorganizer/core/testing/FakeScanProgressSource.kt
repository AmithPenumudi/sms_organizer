package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.ScanProgress
import app.smsorganizer.core.domain.ScanProgressSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** The scan's progress, set by the test. Null is "no scan". */
class FakeScanProgressSource(
    initial: ScanProgress? = null,
) : ScanProgressSource {
    val progress = MutableStateFlow(initial)

    override fun observe(): Flow<ScanProgress?> = progress
}
