package app.smsorganizer.core.data

import android.content.Context
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.smsorganizer.core.model.PerfCount
import app.smsorganizer.core.model.PerfStage
import app.smsorganizer.core.model.StageTrace
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver

/**
 * TC-PERF-06, the previews' half (step 2.8k): what filling blank snippets cost, as **how many threads were blank, how
 * many of those were already remembered, and how long the derivation took** -- numbers only. The cold open is the
 * first emission with nothing remembered; a warm one is a hit for every thread and costs no query, which is why a
 * warm open cannot say whether this stage is the slow one (docs/07 §3.23).
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyPreviewStageTraceTest {
    private lateinit var provider: FakeTelephonyProvider
    private val recorded = mutableListOf<Triple<PerfStage, Long, Map<PerfCount, Int>>>()
    private var clockNanos = 0L
    private val queriesAtReading = mutableListOf<Int>()

    @Before
    fun seedTheProvider() {
        provider = FakeTelephonyProvider()
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Mms.CONTENT_URI.authority, provider)
        provider.onQuery = { clockNanos += 3_000_000L }
    }

    private fun TestScope.repository() =
        TelephonyMessageRepository(
            ApplicationProvider.getApplicationContext<Context>(),
            StandardTestDispatcher(testScheduler),
            trace = StageTrace { stage, ms, counts -> recorded += Triple(stage, ms, counts) },
            // Time passes only inside the provider: 3 ms per query. A span the repository measures is therefore
            // 3 ms times the queries made between its two readings, and nothing else.
            nanoTime = {
                queriesAtReading += provider.queries.size
                clockNanos
            },
        )

    private fun thread(
        id: Long,
        snippet: String,
    ) = mapOf<String, Any?>(
        Telephony.ThreadsColumns._ID to id,
        Telephony.ThreadsColumns.DATE to 5_000L,
        Telephony.ThreadsColumns.SNIPPET to snippet,
        Telephony.ThreadsColumns.MESSAGE_COUNT to 1,
        Telephony.ThreadsColumns.READ to 1,
        Telephony.ThreadsColumns.RECIPIENT_IDS to "1",
    )

    private fun sms(thread: Long) =
        mapOf<String, Any?>(
            Telephony.Sms._ID to 100 + thread,
            Telephony.Sms.THREAD_ID to thread,
            Telephony.Sms.ADDRESS to "+919876500001",
            Telephony.Sms.BODY to "synthetic text",
            Telephony.Sms.DATE to 5_000L,
            Telephony.Sms.TYPE to Telephony.Sms.MESSAGE_TYPE_INBOX,
            Telephony.Sms.READ to 1,
        )

    @Test
    fun `a cold open reports every blank thread and none cached`() =
        runTest {
            provider.conversations = listOf(thread(7, ""), thread(8, "  "), thread(9, ""), thread(10, "has one"))
            provider.messages = listOf(sms(7), sms(8), sms(9))

            repository().observeConversations().test {
                awaitItem()
                cancelAndIgnoreRemainingEvents()
            }

            val derive = recorded.single { it.first == PerfStage.DerivePreviews }
            assertThat(derive.third).containsExactly(PerfCount.Blank, 3, PerfCount.Cached, 0)
            // The span is 3 ms per query the derivation made, between the two readings of the clock: exact, so a
            // span measured from the wrong place or in the wrong unit is not the number.
            val derivationQueries = queriesAtReading[1] - queriesAtReading[0]
            assertThat(derivationQueries).isGreaterThan(0)
            assertThat(derive.second).isEqualTo(3L * derivationQueries)
        }

    @Test
    fun `a second emission from the same repository reports them as cached`() =
        runTest {
            provider.conversations = listOf(thread(7, ""), thread(8, ""))
            provider.messages = listOf(sms(7), sms(8))
            val repository = repository()

            repository.observeConversations().test {
                awaitItem()
                cancelAndIgnoreRemainingEvents()
            }
            repository.observeConversations().test {
                awaitItem()
                cancelAndIgnoreRemainingEvents()
            }

            val derives = recorded.filter { it.first == PerfStage.DerivePreviews }.map { it.third }
            assertThat(derives).hasSize(2)
            assertThat(derives[0]).containsExactly(PerfCount.Blank, 2, PerfCount.Cached, 0)
            assertThat(derives[1]).containsExactly(PerfCount.Blank, 2, PerfCount.Cached, 2)
        }

    @Test
    fun `an inbox with no blank snippet reports nothing`() =
        runTest {
            provider.conversations = listOf(thread(7, "has one"))

            repository().observeConversations().test {
                awaitItem()
                cancelAndIgnoreRemainingEvents()
            }

            assertThat(recorded).isEmpty()
        }
}
