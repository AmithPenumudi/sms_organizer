package app.smsorganizer.scan

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The enqueue rule (ADR-0016): a scan is queued whenever none has completed. */
class ScanSchedulingTest {
    private var enqueued = 0
    private val failures = mutableListOf<Pair<String, Throwable>>()

    private suspend fun schedule(isNeeded: suspend () -> Boolean) =
        scheduleInboxScanIfNeeded(isNeeded, { enqueued++ }) { stage, failure -> failures += stage to failure }

    @Test
    fun `a scan is queued when none has completed`() =
        runTest {
            schedule { true }

            assertThat(enqueued).isEqualTo(1)
        }

    @Test
    fun `nothing is queued when the scan has completed`() =
        runTest {
            schedule { false }

            assertThat(enqueued).isEqualTo(0)
        }

    /**
     * Not "first launch": the answer is read at every start, so a scan that was
     * needed again on the fiftieth launch is queued on the fiftieth launch.
     */
    @Test
    fun `the answer is asked again at every start`() =
        runTest {
            val answers = ArrayDeque(listOf(true, false, true))

            repeat(3) { schedule { answers.removeFirst() } }

            assertThat(enqueued).isEqualTo(2)
        }

    @Test
    fun `a check that cannot be answered queues nothing and says so`() =
        runTest {
            schedule { error("database unavailable") }

            assertThat(enqueued).isEqualTo(0)
            assertThat(failures.map { it.first }).containsExactly("scanNeeded")
        }
}
