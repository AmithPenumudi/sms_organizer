package app.smsorganizer.core.data

import android.content.Context
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.MessageStamp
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
 * The two reads reconcile makes of the provider (step 2.2e, ADR-0019): which of
 * these ids exist, and which message is newest in a thread -- and, above all,
 * that a provider that cannot answer is an **error** and not an empty answer.
 * Through a real `ContentResolver` against [FakeTelephonyProvider].
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyMessageRepositoryReconcileReadsTest {
    private lateinit var provider: FakeTelephonyProvider

    @Before
    fun seedTheProvider() {
        provider = FakeTelephonyProvider()
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Mms.CONTENT_URI.authority, provider)
    }

    @Test
    fun `only the ids that are there are answered, in the table asked`() =
        runTest {
            provider.messages = listOf(sms(1, 7, 1_000), sms(3, 7, 2_000))
            provider.mmsMessages = listOf(mms(2, 8, 5))

            assertThat(repository().existingIds(MessageKind.SMS, listOf(1, 2, 3, 4))).containsExactly(1L, 3L)
            // MMS 2 exists and SMS 2 does not: the table is part of the question.
            assertThat(repository().existingIds(MessageKind.MMS, listOf(1, 2, 3))).containsExactly(2L)
        }

    @Test
    fun `asking about no ids asks the provider nothing`() =
        runTest {
            assertThat(repository().existingIds(MessageKind.SMS, emptyList())).isEmpty()
            assertThat(provider.queries).isEmpty()
        }

    /** The one that matters: a provider that returns no cursor is not a provider with no messages. */
    @Test
    fun `a provider that returns no cursor is an error, not an empty answer`() =
        runTest {
            provider.messages = listOf(sms(1, 7, 1_000))
            provider.returnsNoCursor = true

            val answers =
                listOf(
                    runCatching { repository().existingIds(MessageKind.SMS, listOf(1)) },
                    runCatching { repository().existingIds(MessageKind.MMS, listOf(1)) },
                    runCatching { repository().latestOf(7) },
                )

            for (answer in answers) assertThat(answer.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
        }

    @Test
    fun `the newest message of a thread is asked for newest first and answered with its date`() =
        runTest {
            provider.messages = listOf(sms(4, 7, 2_000))

            val latest = repository().latestOf(7)

            assertThat(latest).isEqualTo(MessageStamp(MessageRef(4, MessageKind.SMS), 2_000))
            assertThat(provider.queries.first { it.uri.authority == Telephony.Sms.CONTENT_URI.authority }.sortOrder)
                .isEqualTo("${Telephony.Sms.DATE} DESC")
        }

    @Test
    fun `an mms newer than the sms wins, and its date is in milliseconds`() =
        runTest {
            provider.messages = listOf(sms(4, 7, 1_000))
            provider.mmsMessages = listOf(mms(9, 7, 1_764_000_002))

            assertThat(repository().latestOf(7))
                .isEqualTo(MessageStamp(MessageRef(9, MessageKind.MMS), 1_764_000_002_000L))
        }

    @Test
    fun `a sms newer than the mms wins`() =
        runTest {
            provider.messages = listOf(sms(4, 7, 1_764_000_009_000L))
            provider.mmsMessages = listOf(mms(9, 7, 1_764_000_002))

            assertThat(repository().latestOf(7)?.ref).isEqualTo(MessageRef(4, MessageKind.SMS))
        }

    @Test
    fun `a thread with no messages has no newest one`() =
        runTest {
            provider.messages = listOf(sms(4, 8, 1_000))

            assertThat(repository().latestOf(7)).isNull()
        }

    private fun TestScope.repository() =
        TelephonyMessageRepository(
            ApplicationProvider.getApplicationContext<Context>(),
            StandardTestDispatcher(testScheduler),
        )

    private fun sms(
        id: Long,
        thread: Long,
        date: Long,
    ) = mapOf<String, Any?>(
        Telephony.Sms._ID to id,
        Telephony.Sms.THREAD_ID to thread,
        Telephony.Sms.ADDRESS to "AX-HDFCBK-T",
        Telephony.Sms.BODY to "Rs 5 debited",
        Telephony.Sms.DATE to date,
        Telephony.Sms.TYPE to Telephony.Sms.MESSAGE_TYPE_INBOX,
        Telephony.Sms.READ to 0,
        Telephony.Sms.SUBSCRIPTION_ID to Message.UNKNOWN_SUBSCRIPTION,
    )

    private fun mms(
        id: Long,
        thread: Long,
        dateSeconds: Long,
    ) = mapOf<String, Any?>(
        Telephony.Mms._ID to id,
        Telephony.Mms.THREAD_ID to thread,
        Telephony.Mms.DATE to dateSeconds,
        Telephony.Mms.MESSAGE_BOX to Telephony.Mms.MESSAGE_BOX_INBOX,
        Telephony.Mms.READ to 0,
        Telephony.Mms.SUBSCRIPTION_ID to Message.UNKNOWN_SUBSCRIPTION,
    )
}
