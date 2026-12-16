package app.smsorganizer.perf

import app.smsorganizer.core.model.PerfCount
import app.smsorganizer.core.model.PerfStage
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** TC-PERF-06, the line's shape: durations and counts, in a fixed form that can be filtered and parsed. */
class LogcatStageTraceTest {
    @Test
    fun `a line is the stage, the time since start, the stage's own time and its counts`() {
        val written = mutableListOf<String>()
        LogcatStageTrace({ 1_234L }, written::add)
            .stage(PerfStage.DerivePreviews, 56L, mapOf(PerfCount.Cached to 4, PerfCount.Blank to 175))

        assertThat(written).containsExactly("stage=derive.previews t=1234 ms=56 blank=175 cached=4")
    }

    @Test
    fun `counts come out in the order the enum declares them, whatever order they went in`() {
        val written = mutableListOf<String>()
        LogcatStageTrace({ 5L }, written::add)
            .stage(PerfStage.FirstInbox, 1L, mapOf(PerfCount.Rows to 1, PerfCount.Blank to 2, PerfCount.Cached to 3))

        assertThat(written).containsExactly("stage=first.inbox t=5 ms=1 rows=1 blank=2 cached=3")
    }

    @Test
    fun `a stage with no counts has none`() {
        val written = mutableListOf<String>()
        LogcatStageTrace({ 0L }, written::add).stage(PerfStage.DbOpen, 0L, emptyMap())

        assertThat(written).containsExactly("stage=db.open t=0 ms=0")
    }

    /** Every stage and count label is a plain token: no way to carry a word of a message or a number of a person. */
    @Test
    fun `every label is a lower-case dotted token`() {
        val token = Regex("[a-z]+(\\.[a-z]+)?")
        assertThat(PerfStage.entries.map { it.label }.all(token::matches)).isTrue()
        assertThat(PerfCount.entries.map { it.label }.all(token::matches)).isTrue()
    }

    @Test
    fun `the tag is the one a dump is filtered by`() {
        assertThat(LogcatStageTrace.TAG).isEqualTo("SmsOrg/Perf")
    }
}
