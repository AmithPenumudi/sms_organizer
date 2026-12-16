@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.smsorganizer.core.data

import android.content.Context
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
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
 * The preview's "newest message of each blank thread" read, run by **a real SQLite engine** (the newest-per-thread fix; step and test ids are the coordinating session's to allocate).
 *
 * The question is what the read returns and what text the row then shows. The tests that matter here put **ids and
 * dates in
 * different orders**, which is what an import or a restore does (messages that carry their original dates are written
 * under
 * new, higher ids): the newest message by date is then not the highest id. A read that took `MAX(_id)` would show the
 * older message's text, and would still return one row per thread, so a test that counted rows could not tell it from
 * the
 * right answer. These assert the TEXT. Every address and text is synthetic.
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyMessageRepositoryNewestPerThreadTest {
    private lateinit var provider: SqliteTelephonyProvider

    @Before
    fun seedTheProvider() {
        provider = SqliteTelephonyProvider()
        listOf(Telephony.MmsSms.CONTENT_URI, Telephony.Sms.CONTENT_URI, Telephony.Mms.CONTENT_URI).forEach {
            ShadowContentResolver.registerProviderInternal(it.authority, provider)
        }
    }

    @Test
    fun `the preview is the newest SMS by date even when its id is the lowest`() =
        runTest {
            blankThread(7, messages = 2)
            provider.insertSms(id = 30, thread = 7, date = 1_000L, body = "older by date, highest id")
            provider.insertSms(id = 5, thread = 7, date = 9_000L, body = "newest by date, lowest id")

            assertThat(previews()[7]).isEqualTo("newest by date, lowest id")
        }

    @Test
    fun `the preview is the newest MMS by date even when its id is the lowest`() =
        runTest {
            blankThread(8, messages = 2)
            provider.insertMms(id = 40, thread = 8, dateSeconds = 10, text = "older MMS, highest id")
            provider.insertMms(id = 6, thread = 8, dateSeconds = 90, text = "newest MMS, lowest id")

            assertThat(previews()[8]).isEqualTo("newest MMS, lowest id")
        }

    /** Seconds against milliseconds across the two tables (TC-READ-05): each wins when it is the later one. */
    @Test
    fun `an SMS and an MMS of one thread are compared by date across the two tables`() =
        runTest {
            blankThread(9, messages = 2)
            provider.insertSms(id = 3, thread = 9, date = 5_000L, body = "sms, five seconds in")
            provider.insertMms(id = 2, thread = 9, dateSeconds = 4, text = "mms, four seconds in")
            blankThread(10, messages = 2)
            provider.insertSms(id = 4, thread = 10, date = 5_000L, body = "sms, five seconds in")
            provider.insertMms(id = 9, thread = 10, dateSeconds = 6, text = "mms, six seconds in")

            val shown = previews()

            assertThat(shown[9]).isEqualTo("sms, five seconds in")
            assertThat(shown[10]).isEqualTo("mms, six seconds in")
        }

    /** The point of the change: one row per blank thread comes back, not every message of it. */
    @Test
    fun `the newest-per-thread read returns one row per thread, however many messages each holds`() =
        runTest {
            var id = 1L
            for (thread in 1L..3L) {
                blankThread(thread, messages = 20)
                repeat(20) { n -> provider.insertSms(id++, thread, date = 1_000L + n, body = "text $thread/$n") }
            }

            previews()

            val rows =
                provider.recorded.filter { (uri, selection, _) ->
                    uri == "sms" &&
                        selection.orEmpty().contains("thread_id IN")
                }
            assertThat(rows).hasSize(1)
            assertThat(rows.single().third).isEqualTo(3)
        }

    @Test
    fun `a provider that refuses the sub-select is read the old way and the preview is the same`() =
        runTest {
            provider.refuseSubselects = true
            blankThread(7, messages = 2)
            provider.insertSms(id = 30, thread = 7, date = 1_000L, body = "older by date, highest id")
            provider.insertSms(id = 5, thread = 7, date = 9_000L, body = "newest by date, lowest id")

            assertThat(previews()[7]).isEqualTo("newest by date, lowest id")
            // Refused once per table, then given up for good: the unbounded read does the work.
            assertThat(provider.refusals).isEqualTo(2)
            val unbounded =
                provider.recorded.filter { (uri, selection, _) ->
                    uri == "sms" &&
                        selection.orEmpty().startsWith("thread_id IN")
                }
            assertThat(unbounded.single().third).isEqualTo(2)
        }

    @Test
    fun `a refused narrow read is not tried again on the next emission`() =
        runTest {
            provider.refuseSubselects = true
            blankThread(7, messages = 1)
            provider.insertSms(id = 1, thread = 7, date = 1_000L, body = "first")

            repository().observeConversations().test {
                awaitItem()
                val refusalsAfterFirst = provider.refusals
                blankThread(8, messages = 1)
                provider.insertSms(id = 2, thread = 8, date = 2_000L, body = "second")
                ApplicationProvider.getApplicationContext<Context>().contentResolver.notifyChange(
                    Telephony.MmsSms.CONTENT_URI,
                    null,
                )
                awaitItem()

                assertThat(provider.refusals).isEqualTo(refusalsAfterFirst)
                cancelAndIgnoreRemainingEvents()
            }
        }

    // ---- helpers
    // -----------------------------------------------------------------------------------------------------

    /** Adds a thread the provider reports with a blank snippet, so its preview has to be derived. */
    private fun blankThread(
        thread: Long,
        messages: Int,
    ) {
        provider.conversations +=
            mapOf<String, Any?>(
                Telephony.ThreadsColumns._ID to thread,
                Telephony.ThreadsColumns.DATE to 1_000L * thread,
                Telephony.ThreadsColumns.SNIPPET to "",
                Telephony.ThreadsColumns.MESSAGE_COUNT to messages,
                Telephony.ThreadsColumns.READ to 1,
                Telephony.ThreadsColumns.RECIPIENT_IDS to "1",
            )
    }

    /** What the inbox shows for every thread, from its first emission. */
    private suspend fun TestScope.previews(): Map<Long, String> {
        var shown = emptyMap<Long, String>()
        repository().observeConversations().test {
            shown = awaitItem().associate { it.threadId to it.snippet }
            cancelAndIgnoreRemainingEvents()
        }
        return shown
    }

    private fun TestScope.repository() =
        TelephonyMessageRepository(
            ApplicationProvider.getApplicationContext<Context>(),
            StandardTestDispatcher(testScheduler),
        )
}
