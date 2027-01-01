package app.smsorganizer.core.data

import android.content.Context
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageKind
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
 * `page`, the read `ScanInbox` walks the inbox with (step 2.2): the rows of one
 * table above a given `_id`, lowest id first, at most one page of them.
 *
 * Through a real `ContentResolver` against [FakeTelephonyProvider], like the
 * other repository tests. The fake records `sortOrder` and does not apply it
 * (putting rows in order is SQLite's job), so the ascending order is asserted
 * on the **clause the app asked for**, and the page boundary on what comes back.
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyMessageRepositoryPageTest {
    private lateinit var provider: FakeTelephonyProvider

    @Before
    fun seedTheProvider() {
        provider = FakeTelephonyProvider()
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Mms.CONTENT_URI.authority, provider)
    }

    @Test
    fun `a page is the rows above the checkpoint, at most a page of them`() =
        runTest {
            provider.messages = (1L..5L).map { sms(it) }

            val page = repository().page(MessageKind.SMS, afterId = 1, limit = 3)

            assertThat(page.map { it.id }).containsExactly(2L, 3L, 4L).inOrder()
            assertThat(page.map { it.kind }.toSet()).containsExactly(MessageKind.SMS)
        }

    @Test
    fun `the last page is short and the one after it is empty`() =
        runTest {
            provider.messages = (1L..5L).map { sms(it) }

            assertThat(
                repository().page(MessageKind.SMS, afterId = 3, limit = 10).map { it.id },
            ).containsExactly(4L, 5L)
            assertThat(repository().page(MessageKind.SMS, afterId = 5, limit = 10)).isEmpty()
        }

    @Test
    fun `the page is asked for in ascending id order`() =
        runTest {
            provider.messages = listOf(sms(1))

            repository().page(MessageKind.SMS, afterId = 0, limit = 5)

            assertThat(provider.queries.last().sortOrder).isEqualTo("${Telephony.Sms._ID} ASC")
        }

    @Test
    fun `an mms page reads the mms table with its text, and does not see the sms with the same id`() =
        runTest {
            provider.messages = listOf(sms(1), sms(2))
            val mms = mmsRow(1)
            provider.mmsMessages = listOf(mms, mmsRow(2))
            provider.mmsParts =
                listOf(
                    mapOf<String, Any?>(
                        Telephony.Mms.Part._ID to 100L,
                        Telephony.Mms.Part.MSG_ID to 1L,
                        Telephony.Mms.Part.CONTENT_TYPE to "text/plain",
                        Telephony.Mms.Part.TEXT to "from the photo",
                    ),
                )

            val page = repository().page(MessageKind.MMS, afterId = 0, limit = 10)

            assertThat(page.map { it.kind }.toSet()).containsExactly(MessageKind.MMS)
            assertThat(page.map { it.id }).containsExactly(1L, 2L).inOrder()
            assertThat(page.first().body).isEqualTo("from the photo")
            // A photo's date is seconds in the provider and milliseconds here.
            assertThat(page.first().timestamp).isEqualTo(1_764_000_002_000L)
        }

    @Test
    fun `an mms page is capped at its limit and resumes after its last id`() =
        runTest {
            provider.mmsMessages = (1L..4L).map { mmsRow(it) }

            val first = repository().page(MessageKind.MMS, afterId = 0, limit = 2)
            val second = repository().page(MessageKind.MMS, afterId = first.last().id, limit = 2)

            assertThat(first.map { it.id }).containsExactly(1L, 2L)
            assertThat(second.map { it.id }).containsExactly(3L, 4L)
        }

    // ---- countAbove (step 2.32): how much a scan resumed from a checkpoint still has to read ----

    @Test
    fun `countAbove counts the rows above the id, and not the id itself`() =
        runTest {
            provider.messages = (1L..5L).map { sms(it) }

            assertThat(repository().countAbove(MessageKind.SMS, afterId = 0)).isEqualTo(5)
            assertThat(repository().countAbove(MessageKind.SMS, afterId = 2)).isEqualTo(3)
            assertThat(repository().countAbove(MessageKind.SMS, afterId = 5)).isEqualTo(0)
        }

    @Test
    fun `countAbove asks one table and not the other`() =
        runTest {
            provider.messages = (1L..3L).map { sms(it) }
            provider.mmsMessages = listOf(mmsRow(1), mmsRow(2))

            assertThat(repository().countAbove(MessageKind.SMS, afterId = 0)).isEqualTo(3)
            assertThat(repository().countAbove(MessageKind.MMS, afterId = 0)).isEqualTo(2)
            assertThat(repository().countAbove(MessageKind.MMS, afterId = 1)).isEqualTo(1)
        }

    /** A count reads no text: it is asked on every scan, over the whole of a table. */
    @Test
    fun `countAbove reads only the id column`() =
        runTest {
            provider.messages = listOf(sms(1))
            provider.mmsMessages = listOf(mmsRow(1))

            repository().countAbove(MessageKind.SMS, afterId = 0)
            val smsQuery = provider.queries.last()
            repository().countAbove(MessageKind.MMS, afterId = 0)
            val mmsQuery = provider.queries.last()

            assertThat(smsQuery.projection).containsExactly(Telephony.Sms._ID)
            assertThat(mmsQuery.projection).containsExactly(Telephony.Mms._ID)
        }

    private fun TestScope.repository() =
        TelephonyMessageRepository(
            ApplicationProvider.getApplicationContext<Context>(),
            StandardTestDispatcher(testScheduler),
        )

    private fun sms(id: Long) =
        mapOf<String, Any?>(
            Telephony.Sms._ID to id,
            Telephony.Sms.THREAD_ID to 7L,
            Telephony.Sms.ADDRESS to "AX-HDFCBK-T",
            Telephony.Sms.BODY to "Rs 5 debited",
            Telephony.Sms.DATE to 1_000L,
            Telephony.Sms.TYPE to Telephony.Sms.MESSAGE_TYPE_INBOX,
            Telephony.Sms.READ to 0,
            Telephony.Sms.SUBSCRIPTION_ID to Message.UNKNOWN_SUBSCRIPTION,
        )

    private fun mmsRow(id: Long) =
        mapOf<String, Any?>(
            Telephony.Mms._ID to id,
            Telephony.Mms.THREAD_ID to 8L,
            Telephony.Mms.DATE to 1_764_000_002L,
            Telephony.Mms.MESSAGE_BOX to Telephony.Mms.MESSAGE_BOX_INBOX,
            Telephony.Mms.READ to 0,
            Telephony.Mms.SUBSCRIPTION_ID to Message.UNKNOWN_SUBSCRIPTION,
        )
}
