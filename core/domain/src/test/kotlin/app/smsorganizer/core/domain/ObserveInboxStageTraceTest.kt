package app.smsorganizer.core.domain

import app.cash.turbine.test
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.PerfCount
import app.smsorganizer.core.model.PerfStage
import app.smsorganizer.core.model.StageTrace
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * TC-PERF-06, the inbox's half (step 2.8k): the first value of each of the five sources, and the first emission,
 * are reported **once each**, with the time since the inbox was first collected and with a **row count and nothing
 * else**. The trace has no place to put a body, an address or a thread id (`StageTrace` takes enum stages and numeric
 * counts), so what is pinned here is what it says and when.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ObserveInboxStageTraceTest {
    private class Recorded(
        val stage: PerfStage,
        val ms: Long,
        val counts: Map<PerfCount, Int>,
    )

    private val recorded = mutableListOf<Recorded>()
    private var nowNanos = 0L

    private val messages = FakeMessageRepository()

    private fun TestScope.inbox() =
        ObserveInbox(
            messages = messages,
            contacts = FakeContactRepository(emptyMap()),
            blockedSenders = FakeBlockedSenderRepository(),
            labels = FakeLabelRepository(),
            meta = FakeConversationMetaRepository(),
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            trace = StageTrace { stage, ms, counts -> recorded += Recorded(stage, ms, counts) },
            nanoTime = { nowNanos },
        )

    private fun conversation(id: Long) = Conversation(id, 1_000L, "s", 1, true, listOf(0L), listOf("+919876500000"))

    @Test
    fun `every source and the inbox itself are reported once, in the order they answered`() =
        runTest {
            messages.conversations.value = listOf(conversation(1), conversation(2), conversation(3))
            nowNanos = 5_000_000L
            inbox()().test {
                awaitItem()
                cancelAndIgnoreRemainingEvents()
            }

            val stages = recorded.map { it.stage }
            assertThat(stages).containsExactly(
                PerfStage.FirstProvider,
                PerfStage.FirstBlocked,
                PerfStage.FirstCategories,
                PerfStage.FirstOverrides,
                PerfStage.FirstOrganised,
                PerfStage.FirstInbox,
            )
            assertThat(recorded.last().counts).containsExactly(PerfCount.Rows, 3)
        }

    @Test
    fun `a later emission is not reported again`() =
        runTest {
            messages.conversations.value = listOf(conversation(1))
            inbox()().test {
                awaitItem()
                messages.conversations.value = listOf(conversation(1), conversation(2))
                awaitItem()
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(recorded.count { it.stage == PerfStage.FirstInbox }).isEqualTo(1)
            assertThat(recorded.count { it.stage == PerfStage.FirstProvider }).isEqualTo(1)
        }

    @Test
    fun `time is measured from when the inbox was first collected, in milliseconds`() =
        runTest {
            messages.conversations.value = listOf(conversation(1))
            nowNanos = 10_000_000_000L
            val inbox = inbox()
            nowNanos = 20_000_000_000L
            // Built at 10 s, collected at 20 s: what counts is the collection.
            inbox().test {
                awaitItem()
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(recorded.map { it.ms }.distinct()).containsExactly(0L)

            recorded.clear()
            nowNanos = 20_000_000_000L
            val clock = generateSequence(20_000_000_000L) { it + 7_000_000L }.iterator()
            val timed =
                ObserveInbox(
                    messages = messages,
                    contacts = FakeContactRepository(emptyMap()),
                    blockedSenders = FakeBlockedSenderRepository(),
                    labels = FakeLabelRepository(),
                    meta = FakeConversationMetaRepository(),
                    dispatcher = UnconfinedTestDispatcher(testScheduler),
                    trace = StageTrace { stage, ms, counts -> recorded += Recorded(stage, ms, counts) },
                    nanoTime = { clock.next() },
                )
            timed().test {
                awaitItem()
                cancelAndIgnoreRemainingEvents()
            }
            // Each reading advances the clock by 7 ms, so every stage is a whole multiple of 7 and later than 0.
            assertThat(recorded.all { it.ms > 0 && it.ms % 7 == 0L }).isTrue()
        }
}
