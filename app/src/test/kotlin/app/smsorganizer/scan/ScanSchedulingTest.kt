package app.smsorganizer.scan

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The enqueue rule (ADR-0016): a scan is queued whenever none has completed. */
class ScanSchedulingTest {
    private var enqueued = 0
    private val failures = mutableListOf<Pair<String, Throwable>>()

    private var catchUps = 0
    private var asked = 0

    private suspend fun schedule(
        catchUpDue: Boolean = false,
        isNeeded: suspend () -> Boolean,
    ) = scheduleInboxScanIfNeeded(
        isNeeded,
        { enqueued++ },
        { asked++ > -1 && catchUpDue },
        { catchUps++ },
    ) { stage, failure -> failures += stage to failure }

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

            repeat(3) { schedule(isNeeded = { answers.removeFirst() }) }

            assertThat(enqueued).isEqualTo(2)
        }

    @Test
    fun `a check that cannot be answered queues nothing and says so`() =
        runTest {
            schedule(catchUpDue = true) { error("database unavailable") }

            assertThat(enqueued).isEqualTo(0)
            assertThat(catchUps).isEqualTo(0)
            assertThat(failures.map { it.first }).containsExactly("scanNeeded")
        }

    // ---- the scan looks again (step 2.8d, TC-SCAN-09) ----

    @Test
    fun `a completed scan queues the catch-up when it is due`() =
        runTest {
            schedule(catchUpDue = true) { false }

            assertThat(catchUps).isEqualTo(1)
            assertThat(enqueued).isEqualTo(0)
        }

    @Test
    fun `a completed scan queues no catch-up when it is not due`() =
        runTest {
            schedule(catchUpDue = false) { false }

            assertThat(catchUps).isEqualTo(0)
        }

    /** A scan that is needed covers everything above its checkpoint itself: no second, silent job beside it. */
    @Test
    fun `when a scan is needed the catch-up is neither queued nor asked about`() =
        runTest {
            schedule(catchUpDue = true) { true }

            assertThat(enqueued).isEqualTo(1)
            assertThat(catchUps).isEqualTo(0)
            assertThat(asked).isEqualTo(0)
        }

    @Test
    fun `the gate is due once per process and never again`() {
        val gate = CatchUpGate()

        assertThat(listOf(gate.due(), gate.due(), gate.due())).containsExactly(true, false, false).inOrder()
        assertThat(CatchUpGate().due()).isTrue()
    }
}
