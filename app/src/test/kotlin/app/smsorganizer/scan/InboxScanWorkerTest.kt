package app.smsorganizer.scan

import app.smsorganizer.core.domain.ScanProgress
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException

/** What a scan attempt's failure means ([runInboxScan]). */
class InboxScanWorkerTest {
    private val failures = mutableListOf<Pair<String, Throwable>>()

    private suspend fun run(
        attempt: Int = 0,
        scan: suspend (suspend (ScanProgress) -> Unit) -> Unit = {},
        publish: suspend (ScanProgress) -> Unit = {},
    ) = runInboxScan(attempt, scan, publish) { stage, failure -> failures += stage to failure }

    @Test
    fun `a scan that runs to the end is done, and its progress is published`() =
        runTest {
            val published = mutableListOf<ScanProgress>()

            val outcome =
                run(
                    scan = { publish ->
                        publish(ScanProgress(500, 1_000))
                        publish(ScanProgress(1_000, 1_000))
                    },
                    publish = { published += it },
                )

            assertThat(outcome).isEqualTo(ScanOutcome.DONE)
            assertThat(published).containsExactly(ScanProgress(500, 1_000), ScanProgress(1_000, 1_000)).inOrder()
            assertThat(failures).isEmpty()
        }

    @Test
    fun `a provider that refuses the read is given up on and not retried`() =
        runTest {
            val outcome = run(scan = { throw SecurityException("not the default SMS app") })

            assertThat(outcome).isEqualTo(ScanOutcome.GIVE_UP)
            assertThat(failures.map { it.first }).containsExactly("scanDenied")
        }

    @Test
    fun `any other failure is retried, with the failure reported`() =
        runTest {
            val outcome = run(scan = { error("database is locked") })

            assertThat(outcome).isEqualTo(ScanOutcome.TRY_AGAIN)
            assertThat(failures.map { it.first }).containsExactly("scan")
        }

    @Test
    fun `retrying stops at the last attempt`() =
        runTest {
            assertThat(run(attempt = MAX_ATTEMPTS - 2, scan = { error("x") })).isEqualTo(ScanOutcome.TRY_AGAIN)
            assertThat(run(attempt = MAX_ATTEMPTS - 1, scan = { error("x") })).isEqualTo(ScanOutcome.GIVE_UP)
        }

    @Test
    fun `cancellation is not a failure and is not swallowed`() =
        runTest {
            assertThrows(CancellationException::class.java) {
                kotlinx.coroutines.runBlocking { run(scan = { throw CancellationException("stopped") }) }
            }
            assertThat(failures).isEmpty()
        }
}
