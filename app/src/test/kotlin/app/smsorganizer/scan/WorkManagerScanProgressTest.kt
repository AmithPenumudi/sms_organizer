package app.smsorganizer.scan

import androidx.work.WorkInfo
import app.smsorganizer.core.domain.ScanProgress
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** What a work state means to the inbox's progress bar ([scanProgressOf]). */
class WorkManagerScanProgressTest {
    @Test
    fun `a scan that is queued or blocked is coming and has not reported`() {
        assertThat(scanProgressOf(WorkInfo.State.ENQUEUED, 0, 0)).isEqualTo(ScanProgress(0, 0))
        assertThat(scanProgressOf(WorkInfo.State.BLOCKED, 0, 0)).isEqualTo(ScanProgress(0, 0))
    }

    @Test
    fun `a running scan reports what the worker published`() {
        assertThat(scanProgressOf(WorkInfo.State.RUNNING, 500, 10_000)).isEqualTo(ScanProgress(500, 10_000))
    }

    @Test
    fun `a scan that finished, failed or was cancelled shows no bar`() {
        assertThat(scanProgressOf(WorkInfo.State.SUCCEEDED, 10_000, 10_000)).isNull()
        assertThat(scanProgressOf(WorkInfo.State.FAILED, 500, 10_000)).isNull()
        assertThat(scanProgressOf(WorkInfo.State.CANCELLED, 500, 10_000)).isNull()
    }
}
