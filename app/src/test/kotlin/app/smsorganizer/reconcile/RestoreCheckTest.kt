package app.smsorganizer.reconcile

import app.smsorganizer.core.domain.RebuildAfterRestore
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException

/**
 * What the restore check does with the labels and the scan it is handed (step 2.8f, ADR-0034, TC-SCAN-16): queue the
 * scan again
 * only when the labels were discarded, and **never let a failed check stop reconcile**, which asks the same provider
 * and has its
 * own handling of a refusal.
 */
class RestoreCheckTest {
    private var scansQueued = 0
    private val failures = mutableListOf<Pair<String, Throwable>>()
    private val log = mutableListOf<String>()

    private suspend fun runCheck(check: suspend () -> RebuildAfterRestore.Result) =
        runRestoreCheck(
            check = check,
            enqueueScan = { scansQueued++ },
            reportFailure = { stage, failure -> failures += stage to failure },
            log = { log += it },
        )

    private fun result(outcome: RebuildAfterRestore.Outcome) =
        RebuildAfterRestore.Result(outcome, sampled = 10, unknown = 1, wrong = 8)

    @Test
    fun `a rebuild queues the scan and says reconcile has nothing to do`() =
        runTest {
            val rebuilt = runCheck { result(RebuildAfterRestore.Outcome.REBUILT) }

            assertThat(rebuilt).isEqualTo(true)
            assertThat(scansQueued).isEqualTo(1)
            assertThat(log.single()).contains("sampled=10")
        }

    @Test
    fun `no restore queues nothing and reconcile runs`() =
        runTest {
            for (outcome in listOf(
                RebuildAfterRestore.Outcome.NOT_NEEDED,
                RebuildAfterRestore.Outcome.PROVIDER_NOT_ALIVE,
            )) {
                assertThat(runCheck { result(outcome) }).isEqualTo(false)
            }

            assertThat(scansQueued).isEqualTo(0)
            assertThat(failures).isEmpty()
        }

    /** A provider that refuses the check refuses reconcile too: it must still run, and say what it says about it. */
    @Test
    fun `a check that fails is reported and reconcile still runs`() =
        runTest {
            val rebuilt = runCheck { throw SecurityException("no role") }

            assertThat(rebuilt).isEqualTo(false)
            assertThat(scansQueued).isEqualTo(0)
            assertThat(failures.map { it.first }).containsExactly("restoreCheck")
        }

    @Test
    fun `cancellation is not a failure`() =
        runTest {
            val thrown: Throwable? =
                runCatching {
                    runCheck {
                        throw CancellationException(
                            "stopped",
                        )
                    }
                }.exceptionOrNull()

            assertThat(thrown).isInstanceOf(CancellationException::class.java)
            assertThat(failures).isEmpty()
            assertThat(scansQueued).isEqualTo(0)
        }

    /**
     * The log carries counts and nothing else (CLAUDE.md): no id, address or body can be in it, because none is in the
     * result.
     */
    @Test
    fun `the log line is counts only`() =
        runTest {
            runCheck { result(RebuildAfterRestore.Outcome.REBUILT) }

            assertThat(log.single()).matches("restore REBUILT sampled=\\d+ wrong=\\d+ unknown=\\d+")
        }
}
