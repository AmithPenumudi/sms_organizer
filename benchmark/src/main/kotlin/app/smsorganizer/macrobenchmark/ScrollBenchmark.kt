package app.smsorganizer.macrobenchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The frame budget in `docs/06` §1.2: 10,000 messages scroll at 60 fps
 * (docs/07 §3.23).
 *
 * Both benchmarks drive the `benchmark` build of the app, which serves 10,000
 * fabricated messages from memory rather than reading the phone's own
 * (ADR-0006). So what is measured here is the UI -- Compose layout,
 * recomposition and scrolling -- and not the cost of reading the Telephony
 * provider. Nothing on the phone is read or written.
 *
 * Read the result as `frameDurationCpuMs` and `frameOverrunMs` percentiles, not
 * as a frames-per-second number: 60 fps is a 16.7 ms budget per frame, and what
 * matters is P90 and P99 staying inside it, because a scroll that misses one
 * frame in fifty is a scroll that visibly stutters.
 */
@RunWith(AndroidJUnit4::class)
class ScrollBenchmark {
    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun inbox() =
        benchmarkRule.measureRepeated(
            packageName = TARGET_PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            iterations = ITERATIONS,
            // WARM, not COLD: this measures scrolling, and a cold start would
            // put process creation and the first frame into the same numbers.
            startupMode = StartupMode.WARM,
            compilationMode = CompilationMode.DEFAULT,
            setupBlock = {
                pressHome()
                startActivityAndWait()
            },
        ) {
            flingTheList()
        }

    @Test
    fun conversation() =
        benchmarkRule.measureRepeated(
            packageName = TARGET_PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            iterations = ITERATIONS,
            startupMode = StartupMode.WARM,
            compilationMode = CompilationMode.DEFAULT,
            setupBlock = {
                pressHome()
                startActivityAndWait()
                // The generator puts this sender on the first row every run, so
                // the thread opened is the same one each time (ADR-0006).
                device
                    .wait(Until.findObject(By.text(FIRST_SENDER)), FIND_TIMEOUT_MS)
                    ?.click()
                // Opening a thread scrolls it to the newest message, and that
                // scroll must finish before the measured flings start or it
                // lands in the first iteration's frame timings.
                device.waitForIdle()
            },
        ) {
            flingTheList()
        }
}

/**
 * Four flings down, then four back up, with the list left where it started so
 * each iteration begins from the same place.
 *
 * `By.scrollable(true)` rather than a test tag: a `LazyColumn` already reports
 * itself as scrollable through Compose semantics, and matching on that means
 * the app needs no benchmark-only semantics added to it just to be found.
 */
private fun androidx.benchmark.macro.MacrobenchmarkScope.flingTheList() {
    val list =
        device.wait(Until.findObject(By.scrollable(true)), FIND_TIMEOUT_MS)
            ?: error("No scrollable list on screen. Is this the benchmark build of the app?")

    // Without a gesture margin the fling starts at the very edge of the list,
    // where the system back gesture takes it instead.
    list.setGestureMargin(device.displayWidth / GESTURE_MARGIN_FRACTION)

    repeat(FLINGS) {
        list.fling(Direction.DOWN)
        device.waitForIdle()
    }
    repeat(FLINGS) {
        list.fling(Direction.UP)
        device.waitForIdle()
    }
}

/**
 * The benchmark build's own applicationId. It is not the shipping one: that
 * build serves fabricated messages and carries a suffix so it can never be
 * mistaken for the real app (see `app/build.gradle.kts`).
 */
private const val TARGET_PACKAGE = "app.smsorganizer.benchmark"

/** Enough runs for a stable median without making a full run take minutes. */
private const val ITERATIONS = 5

private const val FLINGS = 4
private const val FIND_TIMEOUT_MS = 5_000L
private const val GESTURE_MARGIN_FRACTION = 5

/** The first address in the benchmark build's generated data. */
private const val FIRST_SENDER = "AX-HDFCBK-T"
