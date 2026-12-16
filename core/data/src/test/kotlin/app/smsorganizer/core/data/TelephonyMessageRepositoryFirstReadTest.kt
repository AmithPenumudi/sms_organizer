@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class, kotlinx.coroutines.FlowPreview::class)

package app.smsorganizer.core.data

import android.content.Context
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowContentResolver

/**
 * The first read of an observed flow is not held for the re-query debounce, and a change that lands during it is not
 * lost (step 2.8i; TC-PERF-05, TC-READ-10).
 *
 * **Why these read the scheduler.** These run on virtual time, and turbine's `awaitItem` advances it: a test that only
 * awaited the first item would pass on a flow that held it for the whole 150 ms window, because the wait costs nothing.
 * So the assertion about elapsed time is on [TestScope.testScheduler]'s `currentTime`, never inferred from an item
 * having arrived. Every address and text here is synthetic.
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyMessageRepositoryFirstReadTest {
    private lateinit var provider: FakeTelephonyProvider

    @Before
    fun seedTheProvider() {
        provider = FakeTelephonyProvider()
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
    }

    /** TC-PERF-05: the first conversation list arrives with no virtual time spent. */
    @Test
    fun `the first conversation list arrives at virtual time zero`() =
        runTest {
            provider.conversations = listOf(conversationRow(7, "first"))

            repository().observeConversations().test {
                awaitItem()

                assertThat(testScheduler.currentTime).isEqualTo(0L)
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** TC-PERF-05, the other caller of the same observer: a thread's messages are not held either. */
    @Test
    fun `the first read of a thread arrives at virtual time zero`() =
        runTest {
            provider.messages = listOf(messageRow(7, "hi"))

            repository().observeMessages(threadId = 7).test {
                awaitItem()

                assertThat(testScheduler.currentTime).isEqualTo(0L)
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * TC-READ-10: a change that lands **while the first read runs** is not lost. It is fired from inside the first
     * query, which is after the observer must have been registered; if it were lost the second item would never arrive
     * and the inbox would sit stale until some unrelated notification woke it.
     */
    @Test
    fun `a change landing during the first read is read again`() =
        runTest {
            provider.conversations = listOf(conversationRow(7, "first"))
            var fired = false
            var observersAtFirstQuery = -1
            provider.onQuery = {
                if (!fired) {
                    fired = true
                    // The order itself, stated directly: when the first query runs an observer is already registered.
                    observersAtFirstQuery =
                        shadowOf(contentResolver()).getContentObservers(Telephony.MmsSms.CONTENT_URI).size
                    contentResolver().notifyChange(Telephony.MmsSms.CONTENT_URI, null)
                }
            }

            repository().observeConversations().test {
                assertThat(awaitItem().single().snippet).isEqualTo("first")
                assertThat(observersAtFirstQuery).isEqualTo(1)
                // The data moves on after the first read; only a re-read can show it.
                provider.conversations = listOf(conversationRow(7, "second"))

                assertThat(awaitItem().single().snippet).isEqualTo("second")
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** TC-READ-10, the same for a thread's messages. */
    @Test
    fun `a change landing during the first read of a thread is read again`() =
        runTest {
            provider.messages = listOf(messageRow(7, "first"))
            var fired = false
            provider.onQuery = {
                if (!fired) {
                    fired = true
                    contentResolver().notifyChange(Telephony.MmsSms.CONTENT_URI, null)
                }
            }

            repository().observeMessages(threadId = 7).test {
                assertThat(awaitItem().single().body).isEqualTo("first")
                provider.messages = listOf(messageRow(7, "first"), messageRow(7, "second"))

                assertThat(awaitItem().map { it.body }).containsExactly("first", "second")
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * The window still applies to changes: one that arrives after the first read waits the whole 150 ms, so the
     * debounce was not simply removed (docs/03 §3.3).
     */
    @Test
    fun `a change after the first read still waits out the debounce`() =
        runTest {
            provider.conversations = listOf(conversationRow(7, "first"))

            repository().observeConversations().test {
                awaitItem()
                assertThat(testScheduler.currentTime).isEqualTo(0L)

                provider.conversations = listOf(conversationRow(7, "second"))
                contentResolver().notifyChange(Telephony.MmsSms.CONTENT_URI, null)
                assertThat(awaitItem().single().snippet).isEqualTo("second")

                assertThat(testScheduler.currentTime).isEqualTo(REQUERY_WINDOW_MS)
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * **A characterisation of the operator the KDoc relies on, not a test of the repository**: when a change is
     * offered in the same instant as the first trigger, before the collector has taken it, does the first read still
     * go at once? It is here because `observe()`'s KDoc says the first read is "at once", and a conflated upstream
     * would have let the change overwrite the first trigger and put the read behind the window. **It did not**: both
     * arrive, the first at virtual time 0 and the change after the window. The repository cannot be made to inject a
     * change between its own `trySend` and the collector, so this builds the same shape (a `callbackFlow` offering
     * both back to back, `debounce` with a per-element window). It was predicted the other way before it was run.
     */
    @Test
    fun `a change offered with the first trigger does not hold the first read`() =
        runTest {
            val seen = mutableListOf<Pair<String, Long>>()
            callbackFlow {
                trySend("INITIAL")
                trySend("CHANGE")
                awaitClose { }
            }.debounce { if (it == "INITIAL") 0L else REQUERY_WINDOW_MS }
                .test {
                    seen += awaitItem() to testScheduler.currentTime
                    seen += awaitItem() to testScheduler.currentTime
                    cancelAndIgnoreRemainingEvents()
                }

            assertThat(seen).containsExactly("INITIAL" to 0L, "CHANGE" to REQUERY_WINDOW_MS).inOrder()
        }

    private fun TestScope.repository() =
        TelephonyMessageRepository(
            ApplicationProvider.getApplicationContext<Context>(),
            StandardTestDispatcher(testScheduler),
        )

    private fun contentResolver() = ApplicationProvider.getApplicationContext<Context>().contentResolver

    private fun conversationRow(
        threadId: Long,
        snippet: String,
    ) = mapOf<String, Any?>(
        Telephony.ThreadsColumns._ID to threadId,
        Telephony.ThreadsColumns.DATE to 1_000L,
        Telephony.ThreadsColumns.SNIPPET to snippet,
        Telephony.ThreadsColumns.MESSAGE_COUNT to 1,
        Telephony.ThreadsColumns.READ to 1,
        Telephony.ThreadsColumns.RECIPIENT_IDS to "1",
    )

    private var nextId = 1L

    private fun messageRow(
        threadId: Long,
        body: String,
    ) = mapOf<String, Any?>(
        Telephony.Sms._ID to nextId++,
        Telephony.Sms.THREAD_ID to threadId,
        Telephony.Sms.ADDRESS to "AX-HDFCBK-T",
        Telephony.Sms.BODY to body,
        Telephony.Sms.DATE to 1_000L + nextId,
        Telephony.Sms.TYPE to Telephony.Sms.MESSAGE_TYPE_INBOX,
        Telephony.Sms.READ to 0,
        Telephony.Sms.SUBSCRIPTION_ID to -1,
    )

    private companion object {
        /** The repository's re-query window, restated here so a change to it is a visible change to this test. */
        const val REQUERY_WINDOW_MS = 150L
    }
}
