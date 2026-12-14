package app.smsorganizer.clean

import app.smsorganizer.core.domain.AutoClean
import app.smsorganizer.core.model.AutoCleanSettings
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * What a clean-up attempt means (FR-S8, step 2.3c, ADR-0021): the settings are read
 * **when the work runs**, a refused provider is not retried, and the daily work exists
 * exactly while a switch is on.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AutoCleanWorkerTest {
    private val failures = mutableListOf<String>()
    private val lines = mutableListOf<String>()
    private val ran = mutableListOf<AutoCleanSettings>()
    private val on = AutoCleanSettings(otpEnabled = true)

    private suspend fun attempt(
        number: Int = 0,
        settings: AutoCleanSettings = on,
        clean: suspend (AutoCleanSettings) -> AutoClean.Result = {
            ran += it
            AutoClean.Result(3, 4)
        },
    ) = runAutoClean(number, { settings }, clean, { stage, _ -> failures += stage }, { lines += it })

    @Test
    fun `a run that cleans says only counts`() =
        runTest {
            assertThat(attempt()).isEqualTo(CleanOutcome.DONE)

            assertThat(lines).containsExactly("auto-clean deleted otps=3 promotions=4")
            assertThat(ran).containsExactly(on)
        }

    /** Queued yesterday, switched off today: it must not delete. */
    @Test
    fun `nothing is cleaned when no switch is on at the time it runs`() =
        runTest {
            assertThat(attempt(settings = AutoCleanSettings())).isEqualTo(CleanOutcome.DONE)

            assertThat(ran).isEmpty()
            assertThat(lines).isEmpty()
        }

    @Test
    fun `the settings handed to the cleaner are the ones read at run time, with their minimums`() =
        runTest {
            attempt(settings = AutoCleanSettings(otpEnabled = true, otpDays = 0))

            assertThat(ran.single().otpDays).isEqualTo(AutoCleanSettings.MIN_OTP_DAYS)
        }

    @Test
    fun `a provider that refuses is not retried, and is reported`() =
        runTest {
            val outcome = attempt(clean = { throw SecurityException("not the default SMS app") })

            assertThat(outcome).isEqualTo(CleanOutcome.GIVE_UP)
            assertThat(failures).containsExactly("autoCleanDenied")
        }

    @Test
    fun `another failure is retried a few times`() =
        runTest {
            assertThat(attempt(0, clean = { error("locked") })).isEqualTo(CleanOutcome.TRY_AGAIN)
            assertThat(attempt(MAX_CLEAN_ATTEMPTS - 2, clean = { error("locked") })).isEqualTo(CleanOutcome.TRY_AGAIN)
            assertThat(attempt(MAX_CLEAN_ATTEMPTS - 1, clean = { error("locked") })).isEqualTo(CleanOutcome.GIVE_UP)
        }

    @Test
    fun `cancellation is not a failure`() =
        runTest {
            val thrown = runCatching { attempt(clean = { throw CancellationException("stopped") }) }.exceptionOrNull()

            assertThat(thrown).isInstanceOf(CancellationException::class.java)
            assertThat(failures).isEmpty()
        }

    // ---- the daily work exists exactly while a switch is on ----

    private var enqueued = 0
    private var cancelled = 0

    @Test
    fun `the daily work is queued when the first switch goes on and cancelled when the last goes off`() =
        runTest {
            val settings = MutableStateFlow(AutoCleanSettings())
            val job =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    keepAutoCleanScheduled(settings, { enqueued++ }, { cancelled++ }) { stage, _ -> failures += stage }
                }

            assertThat(cancelled).isEqualTo(1) // off at the start: nothing to run
            assertThat(enqueued).isEqualTo(0)

            settings.value = AutoCleanSettings(otpEnabled = true)
            assertThat(enqueued).isEqualTo(1)

            // A change that leaves it on does not requeue it.
            settings.value = AutoCleanSettings(otpEnabled = true, otpDays = 14)
            settings.value = AutoCleanSettings(otpEnabled = true, promoEnabled = true)
            assertThat(enqueued).isEqualTo(1)

            settings.value = AutoCleanSettings(promoEnabled = true)
            assertThat(cancelled).isEqualTo(1)

            settings.value = AutoCleanSettings()
            assertThat(cancelled).isEqualTo(2)
            job.cancel()
        }

    @Test
    fun `at start with a switch already on the work is queued`() =
        runTest {
            val settings = MutableStateFlow(AutoCleanSettings(promoEnabled = true))
            val job =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    keepAutoCleanScheduled(settings, { enqueued++ }, { cancelled++ }) { stage, _ -> failures += stage }
                }

            assertThat(enqueued).isEqualTo(1)
            assertThat(cancelled).isEqualTo(0)
            job.cancel()
        }

    /** WorkManager can be unreachable (not initialised): that is reported, the watch goes on, and the next change tries again. */
    @Test
    fun `a scheduler that cannot be reached is reported and the watch goes on`() =
        runTest {
            val settings = MutableStateFlow(AutoCleanSettings())
            var reachable = false
            val job =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    keepAutoCleanScheduled(
                        settings,
                        { if (reachable) enqueued++ else error("WorkManager is not initialized") },
                        { error("WorkManager is not initialized") },
                    ) { stage, _ -> failures += stage }
                }
            assertThat(failures).containsExactly("autoCleanSchedule")

            reachable = true
            settings.value = AutoCleanSettings(otpEnabled = true)

            assertThat(enqueued).isEqualTo(1)
            job.cancel()
        }
}
