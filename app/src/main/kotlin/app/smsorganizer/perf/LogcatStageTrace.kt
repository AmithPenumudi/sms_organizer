package app.smsorganizer.perf

import android.os.Process
import android.os.SystemClock
import android.util.Log
import app.smsorganizer.core.model.PerfCount
import app.smsorganizer.core.model.PerfStage
import app.smsorganizer.core.model.StageTrace

/**
 * Writes stage timings to logcat under [TAG] (step 2.8k, TC-PERF-06), for the debug build only: the one place that
 * constructs it is `AppContainer`, behind `BuildConfig.DEBUG`, and `tools/check-no-debug-tools.py` fails the build
 * if [TAG] is in a shipped APK.
 *
 * **A line is `stage=<name> t=<ms since process start> ms=<ms the stage took> <count>=<n> ...` and nothing else.**
 * The stage and the counts are closed enums and every value is a number, so a message body, a snippet, a phone
 * number or a thread id has no way into it (CLAUDE.md; docs/10 §4 rule 12).
 */
class LogcatStageTrace(
    private val sinceProcessStartMs: () -> Long,
    private val write: (String) -> Unit,
) : StageTrace {
    override fun stage(
        stage: PerfStage,
        elapsedMs: Long,
        counts: Map<PerfCount, Int>,
    ) {
        write(line(stage, sinceProcessStartMs(), elapsedMs, counts))
    }

    companion object {
        const val TAG = "SmsOrg/Perf"

        /** The line, as a function of its numbers. */
        fun line(
            stage: PerfStage,
            sinceStartMs: Long,
            elapsedMs: Long,
            counts: Map<PerfCount, Int>,
        ): String =
            buildString {
                append("stage=").append(stage.label)
                append(" t=").append(sinceStartMs)
                append(" ms=").append(elapsedMs)
                counts.entries.sortedBy { it.key.ordinal }.forEach {
                    append(
                        ' ',
                    ).append(it.key.label).append('=').append(it.value)
                }
            }

        /** Logs through `Log.i` to [TAG], timed from this process's start. */
        fun forThisProcess(): LogcatStageTrace =
            LogcatStageTrace(
                sinceProcessStartMs = { SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime() },
                write = { Log.i(TAG, it) },
            )
    }
}
