package app.smsorganizer.core.data

import android.content.Context
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.smsorganizer.core.model.Message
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
 * The per-conversation count of unread messages (FR-M19, FR-S2, step 2.5b), read through a real
 * `ContentResolver` with [FakeTelephonyProvider] for the provider.
 *
 * What matters is its **shape**: one query per table, counted in memory -- never one per thread --
 * over **received** messages only, in **both** tables, and a thread holding both kinds gets the
 * sum. Every row is synthetic (CLAUDE.md).
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyUnreadCountTest {
    private lateinit var provider: FakeTelephonyProvider
    private var nextId = 1L

    @Before
    fun seedTheProvider() {
        provider = FakeTelephonyProvider()
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Mms.CONTENT_URI.authority, provider)
        provider.conversations = (1L..3L).map { thread(it) }
    }

    private suspend fun counts(repository: TelephonyMessageRepository): Map<Long, Int> {
        var result = emptyMap<Long, Int>()
        repository.observeConversations().test {
            result = awaitItem().associate { it.threadId to it.unreadCount }
            cancelAndIgnoreRemainingEvents()
        }
        return result
    }

    @Test
    fun `each thread's unread received messages are counted`() =
        runTest {
            provider.messages = listOf(sms(1), sms(1), sms(1), sms(2))

            assertThat(counts(repository())).containsExactly(1L, 3, 2L, 1, 3L, 0)
        }

    @Test
    fun `a message that has been read is not counted`() =
        runTest {
            provider.messages = listOf(sms(1), sms(1, read = 1))

            assertThat(counts(repository())[1L]).isEqualTo(1)
        }

    @Test
    fun `only received messages are counted -- not drafts, not failed sends`() =
        runTest {
            provider.messages =
                listOf(
                    sms(1),
                    sms(1, type = Telephony.Sms.MESSAGE_TYPE_DRAFT),
                    sms(1, type = Telephony.Sms.MESSAGE_TYPE_FAILED),
                    sms(1, type = Telephony.Sms.MESSAGE_TYPE_SENT),
                )

            assertThat(counts(repository())[1L]).isEqualTo(1)
        }

    @Test
    fun `an unread MMS counts, and a sent one does not`() =
        runTest {
            provider.mmsMessages =
                listOf(mms(2), mms(2, box = Telephony.Mms.MESSAGE_BOX_SENT), mms(2, read = 1))

            assertThat(counts(repository())[2L]).isEqualTo(1)
        }

    @Test
    fun `a thread with unread SMS and unread MMS counts both`() =
        runTest {
            provider.messages = listOf(sms(1), sms(1))
            provider.mmsMessages = listOf(mms(1), mms(1), mms(1))

            assertThat(counts(repository())[1L]).isEqualTo(5)
        }

    @Test
    fun `it is one query per table, whatever the number of threads`() =
        runTest {
            provider.conversations = (1L..40L).map { thread(it) }
            provider.messages = (1L..40L).map { sms(it) }
            provider.mmsMessages = (1L..40L).map { mms(it) }

            counts(repository())

            val unreadQueries = provider.queries.filter { it.selection?.contains(Telephony.Sms.READ) == true }
            assertThat(unreadQueries.map { it.uri.authority to it.uri.pathSegments.firstOrNull() })
                .containsExactly(
                    Telephony.Sms.CONTENT_URI.authority to
                        Telephony.Sms.CONTENT_URI.pathSegments
                            .firstOrNull(),
                    Telephony.Mms.CONTENT_URI.authority to
                        Telephony.Mms.CONTENT_URI.pathSegments
                            .firstOrNull(),
                )
            unreadQueries.forEach { assertThat(it.selection).doesNotContain(Telephony.Sms.THREAD_ID) }
        }

    @Test
    fun `a thread with nothing unread has a zero, and the thread's own flag is still carried`() =
        runTest {
            provider.conversations = listOf(thread(1, read = 0))

            repository().observeConversations().test {
                val row = awaitItem().single()
                assertThat(row.unreadCount).isEqualTo(0)
                assertThat(row.isRead).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `marking everything read clears every count, whatever else is true of the thread -- TC-SEL-03`() =
        runTest {
            provider.messages = listOf(sms(1), sms(2), sms(2))
            provider.mmsMessages = listOf(mms(3))
            val repository = repository()

            repository.markAllRead()

            // Muted and archived are this app's own flags and not provider columns, so there is
            // nothing a thread could be that this statement does not reach.
            assertThat(counts(repository).values.sum()).isEqualTo(0)
        }

    private fun thread(
        id: Long,
        read: Int = 1,
    ) = mapOf<String, Any?>(
        Telephony.ThreadsColumns._ID to id,
        Telephony.ThreadsColumns.DATE to 1_000L * id,
        Telephony.ThreadsColumns.SNIPPET to "s",
        Telephony.ThreadsColumns.MESSAGE_COUNT to 1,
        Telephony.ThreadsColumns.READ to read,
        Telephony.ThreadsColumns.RECIPIENT_IDS to "1",
    )

    private fun sms(
        threadId: Long,
        read: Int = 0,
        type: Int = Telephony.Sms.MESSAGE_TYPE_INBOX,
    ) = mapOf<String, Any?>(
        Telephony.Sms._ID to nextId++,
        Telephony.Sms.THREAD_ID to threadId,
        Telephony.Sms.ADDRESS to "+919876500001",
        Telephony.Sms.BODY to "b",
        Telephony.Sms.DATE to 1_000L,
        Telephony.Sms.TYPE to type,
        Telephony.Sms.READ to read,
        Telephony.Sms.SUBSCRIPTION_ID to Message.UNKNOWN_SUBSCRIPTION,
    )

    private fun mms(
        threadId: Long,
        read: Int = 0,
        box: Int = Telephony.Mms.MESSAGE_BOX_INBOX,
    ) = mapOf<String, Any?>(
        Telephony.Mms._ID to nextId++,
        Telephony.Mms.THREAD_ID to threadId,
        Telephony.Mms.DATE to 1_764_000_002L,
        Telephony.Mms.MESSAGE_BOX to box,
        Telephony.Mms.READ to read,
        Telephony.Mms.SUBSCRIPTION_ID to Message.UNKNOWN_SUBSCRIPTION,
    )

    private fun TestScope.repository() =
        TelephonyMessageRepository(
            ApplicationProvider.getApplicationContext<Context>(),
            StandardTestDispatcher(testScheduler),
        )
}
