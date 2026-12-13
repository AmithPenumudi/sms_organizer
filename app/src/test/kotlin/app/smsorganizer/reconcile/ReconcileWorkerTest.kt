package app.smsorganizer.reconcile

import app.smsorganizer.core.domain.ReconcileLabels
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * What a reconcile attempt means (step 2.2e, ADR-0019): everything about the
 * worker that can be decided without a `Context`, and the enqueue rule.
 */
class ReconcileWorkerTest {
    private val failures = mutableListOf<String>()
    private val lines = mutableListOf<String>()

    private suspend fun attempt(
        attempt: Int = 0,
        reconcile: suspend () -> ReconcileLabels.Result,
    ) = runReconcile(attempt, reconcile, { stage, _ -> failures += stage }, { lines += it })

    @Test
    fun `a run that finished is done, and says only counts`() =
        runTest {
            val outcome =
                attempt {
                    ReconcileLabels.Result(
                        ReconcileLabels.Outcome.DONE,
                        examined = 10,
                        orphans = 2,
                        deleted = 2,
                    )
                }

            assertThat(outcome).isEqualTo(ReconcileOutcome.DONE)
            assertThat(lines).containsExactly("reconcile DONE examined=10 orphans=2 deleted=2")
            assertThat(failures).isEmpty()
        }

    /** The one outcome someone should be able to find in the log. */
    @Test
    fun `a refused mass delete is a failure in the log and not a success`() =
        runTest {
            val outcome =
                attempt {
                    ReconcileLabels.Result(
                        ReconcileLabels.Outcome.REFUSED,
                        examined = 1_000,
                        orphans = 900,
                        deleted = 0,
                    )
                }

            assertThat(outcome).isEqualTo(ReconcileOutcome.GIVE_UP)
            assertThat(failures).containsExactly("reconcileRefused")
        }

    @Test
    fun `a provider that refuses the read is not retried`() =
        runTest {
            val outcome = attempt(reconcile = { throw SecurityException("not the default SMS app") })

            assertThat(outcome).isEqualTo(ReconcileOutcome.GIVE_UP)
            assertThat(failures).containsExactly("reconcileDenied")
        }

    @Test
    fun `another failure is retried, a few times`() =
        runTest {
            assertThat(attempt(attempt = 0, reconcile = { error("locked") })).isEqualTo(ReconcileOutcome.TRY_AGAIN)
            assertThat(
                attempt(attempt = MAX_RECONCILE_ATTEMPTS - 2, reconcile = { error("locked") }),
            ).isEqualTo(ReconcileOutcome.TRY_AGAIN)
            assertThat(
                attempt(attempt = MAX_RECONCILE_ATTEMPTS - 1, reconcile = { error("locked") }),
            ).isEqualTo(ReconcileOutcome.GIVE_UP)
        }

    @Test
    fun `cancellation is not a failure`() =
        runTest {
            val thrown =
                runCatching {
                    attempt(
                        reconcile = { throw CancellationException("stopped") },
                    )
                }.exceptionOrNull()

            assertThat(thrown).isInstanceOf(CancellationException::class.java)
            assertThat(failures).isEmpty()
        }

    // ---- the enqueue rule ----

    private var now = 0
    private var nightly = 0

    private suspend fun schedule(scanNeeded: suspend () -> Boolean) =
        scheduleReconcileIfScanned(scanNeeded, { now++ }, { nightly++ }) { stage, _ -> failures += stage }

    @Test
    fun `once the scan has completed the nightly run and one now are queued`() =
        runTest {
            schedule { false }

            assertThat(nightly).isEqualTo(1)
            assertThat(now).isEqualTo(1)
        }

    /** Before the scan has finished the label table is half built and an orphan count means nothing. */
    @Test
    fun `nothing is queued while the scan is still needed`() =
        runTest {
            schedule { true }

            assertThat(nightly).isEqualTo(0)
            assertThat(now).isEqualTo(0)
        }

    @Test
    fun `a scan check that cannot be answered queues nothing, and says so`() =
        runTest {
            schedule { error("database unavailable") }

            assertThat(nightly).isEqualTo(0)
            assertThat(now).isEqualTo(0)
            assertThat(failures).containsExactly("reconcileScanCheck")
        }
}
