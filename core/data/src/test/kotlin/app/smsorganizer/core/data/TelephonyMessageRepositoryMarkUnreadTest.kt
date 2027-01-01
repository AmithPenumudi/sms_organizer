package app.smsorganizer.core.data

import android.content.Context
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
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
 * Mark unread, against the provider (step 2.35, **TC-READ-16**): FR-M10's other half.
 *
 * Through a real `ContentResolver` with [FakeTelephonyProvider] behind it, for the reason the rest of this package
 * does: what matters is which table, which row, and which flag a write sets. **`read` goes to 0 and `seen` stays
 * as it was**, so the platform does not announce the message a second time. Every address is synthetic.
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyMessageRepositoryMarkUnreadTest {
    private lateinit var provider: FakeTelephonyProvider

    @Before
    fun seedTheProvider() {
        provider = FakeTelephonyProvider()
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Mms.CONTENT_URI.authority, provider)
    }

    @Test
    fun `marking a text message unread clears read and leaves seen alone`() =
        runTest {
            provider.messages = listOf(sms(id = 1), sms(id = 2))

            repository().markMessagesUnread(listOf(MessageRef(id = 1, kind = MessageKind.SMS)))

            val first = provider.messages.single { it[Telephony.Sms._ID] == 1L }
            val second = provider.messages.single { it[Telephony.Sms._ID] == 2L }
            assertThat(first[Telephony.Sms.READ]).isEqualTo(0)
            assertThat(first[Telephony.Sms.SEEN]).isEqualTo(1)
            assertThat(second[Telephony.Sms.READ]).isEqualTo(1)
        }

    @Test
    fun `marking a photo unread clears read on the mms table`() =
        runTest {
            provider.mmsMessages = listOf(mms(id = 3))

            repository().markMessagesUnread(listOf(MessageRef(id = 3, kind = MessageKind.MMS)))

            assertThat(provider.mmsMessages.single()[Telephony.Mms.READ]).isEqualTo(0)
        }

    @Test
    fun `an id is not enough, because the same number is a message in each table`() =
        runTest {
            provider.messages = listOf(sms(id = 4))
            provider.mmsMessages = listOf(mms(id = 4))

            repository().markMessagesUnread(listOf(MessageRef(id = 4, kind = MessageKind.SMS)))

            assertThat(provider.messages.single()[Telephony.Sms.READ]).isEqualTo(0)
            assertThat(provider.mmsMessages.single()[Telephony.Mms.READ]).isEqualTo(1)
        }

    @Test
    fun `a selection of only text messages sends no MMS statement, and the reverse`() =
        runTest {
            provider.messages = listOf(sms(id = 1))
            provider.mmsMessages = listOf(mms(id = 1))

            repository().markMessagesUnread(listOf(MessageRef(id = 1, kind = MessageKind.SMS)))
            assertThat(provider.updates.map { it.uri }).containsExactly(Telephony.Sms.CONTENT_URI)

            provider.updates.clear()
            repository().markMessagesUnread(listOf(MessageRef(id = 1, kind = MessageKind.MMS)))
            assertThat(provider.updates.map { it.uri }).containsExactly(Telephony.Mms.CONTENT_URI)
        }

    @Test
    fun `only rows that are read are rewritten`() =
        runTest {
            provider.messages = listOf(sms(id = 5, read = 0))

            repository().markMessagesUnread(listOf(MessageRef(id = 5, kind = MessageKind.SMS)))

            // A no-op update still notifies the ContentObserver, so the filter is `read = 1`. The id is 5 so the
            // filter's argument "1" cannot be mistaken for the id's.
            val update = provider.updates.single()
            assertThat(update.args).containsExactly("5", "1").inOrder()
        }

    // ---- the message a conversation is marked unread by ----

    @Test
    fun `the newest received message is a photo when it is newer than the newest text`() =
        runTest {
            provider.messages =
                listOf(
                    sms(id = 1, date = 1_700_000_000_000L),
                    // A later message the user sent is never the one marked unread.
                    sms(id = 2, date = 1_700_000_900_000L, type = Telephony.Sms.MESSAGE_TYPE_SENT),
                )
            // Seconds, not milliseconds: 1_700_000_100 s is 100 s after the text.
            provider.mmsMessages = listOf(mms(id = 5, date = 1_700_000_100L))

            assertThat(repository().latestReceivedOf(THREAD)?.ref).isEqualTo(MessageRef(5, MessageKind.MMS))
        }

    @Test
    fun `the newest received message is a text when it is newer than the newest photo`() =
        runTest {
            provider.messages = listOf(sms(id = 1, date = 1_700_000_200_000L))
            provider.mmsMessages = listOf(mms(id = 5, date = 1_700_000_100L))

            assertThat(repository().latestReceivedOf(THREAD)?.ref).isEqualTo(MessageRef(1, MessageKind.SMS))
        }

    @Test
    fun `a thread with nothing received has no message to mark`() =
        runTest {
            provider.messages = listOf(sms(id = 2, type = Telephony.Sms.MESSAGE_TYPE_SENT))

            assertThat(repository().latestReceivedOf(THREAD)).isNull()
        }

    @Test
    fun `another thread's message is not this thread's`() =
        runTest {
            provider.messages = listOf(sms(id = 1, threadId = 99))

            assertThat(repository().latestReceivedOf(THREAD)).isNull()
        }

    @Test
    fun `the text query asks for the newest first, received only`() =
        runTest {
            provider.messages = listOf(sms(id = 1))

            repository().latestReceivedOf(THREAD)

            val query = provider.queries.last { it.uri == Telephony.Sms.CONTENT_URI }
            assertThat(query.sortOrder).isEqualTo("${Telephony.Sms.DATE} DESC")
            assertThat(query.selection).contains(Telephony.Sms.TYPE)
        }

    private fun TestScope.repository() =
        TelephonyMessageRepository(
            ApplicationProvider.getApplicationContext<Context>(),
            StandardTestDispatcher(testScheduler),
        )

    private fun sms(
        id: Long,
        threadId: Long = THREAD,
        read: Int = 1,
        date: Long = 1_700_000_000_000L,
        type: Int = Telephony.Sms.MESSAGE_TYPE_INBOX,
    ) = mapOf<String, Any?>(
        Telephony.Sms._ID to id,
        Telephony.Sms.THREAD_ID to threadId,
        Telephony.Sms.ADDRESS to "+919876500001",
        Telephony.Sms.BODY to "Your parcel is out for delivery",
        Telephony.Sms.DATE to date,
        Telephony.Sms.TYPE to type,
        Telephony.Sms.READ to read,
        Telephony.Sms.SEEN to 1,
        Telephony.Sms.SUBSCRIPTION_ID to Message.UNKNOWN_SUBSCRIPTION,
    )

    private fun mms(
        id: Long,
        threadId: Long = THREAD,
        read: Int = 1,
        date: Long = 1_700_000_000L,
    ) = mapOf<String, Any?>(
        Telephony.Mms._ID to id,
        Telephony.Mms.THREAD_ID to threadId,
        Telephony.Mms.DATE to date,
        Telephony.Mms.MESSAGE_BOX to Telephony.Mms.MESSAGE_BOX_INBOX,
        Telephony.Mms.READ to read,
        Telephony.Mms.SUBSCRIPTION_ID to Message.UNKNOWN_SUBSCRIPTION,
    )

    private companion object {
        const val THREAD = 7L
    }
}
