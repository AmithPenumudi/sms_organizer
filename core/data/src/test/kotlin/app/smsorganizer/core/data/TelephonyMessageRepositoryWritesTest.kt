package app.smsorganizer.core.data

import android.content.Context
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.model.IncomingSms
import app.smsorganizer.core.model.MessageBox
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
 * The provider *write* path of step 1.3: storing a received message, and the
 * de-duplication `02-architecture.md` §4.1 requires of it.
 *
 * Why the de-duplication matters enough to have four tests of its own: Android
 * redelivers `SMS_DELIVER` if the receiver dies before `finish()`, so the same
 * message really does arrive twice, and the provider has no unique key that
 * would stop it. Too strict a check loses a message the user was sent; too loose
 * a one shows it twice. Both are visible to the user, so the window is tested
 * from both sides.
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyMessageRepositoryWritesTest {
    private lateinit var provider: FakeTelephonyProvider

    @Before
    fun registerTheProvider() {
        provider = FakeTelephonyProvider()
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
    }

    @Test
    fun `an incoming message is written to the inbox, unread and unseen`() =
        runTest {
            val stored = repository().insertIncoming(arrived())

            val (uri, values) = provider.inserts.single()
            assertThat(uri).isEqualTo(Telephony.Sms.Inbox.CONTENT_URI)
            assertThat(values.getAsString(Telephony.Sms.ADDRESS)).isEqualTo("AX-HDFCBK-T")
            assertThat(values.getAsString(Telephony.Sms.BODY)).isEqualTo("123456 is your OTP")
            assertThat(values.getAsLong(Telephony.Sms.DATE)).isEqualTo(RECEIVED_AT)
            assertThat(values.getAsLong(Telephony.Sms.DATE_SENT)).isEqualTo(SENT_AT)
            // Both, never one: `read` is what the list shows in bold, `seen` is
            // what suppresses the system's own unread badge (docs/04 §2).
            assertThat(values.getAsInteger(Telephony.Sms.READ)).isEqualTo(0)
            assertThat(values.getAsInteger(Telephony.Sms.SEEN)).isEqualTo(0)
            assertThat(values.getAsInteger(Telephony.Sms.SUBSCRIPTION_ID)).isEqualTo(2)

            assertThat(stored.isNew).isTrue()
            assertThat(stored.message.box).isEqualTo(MessageBox.INBOX)
            assertThat(stored.message.isRead).isFalse()
            assertThat(stored.message.body).isEqualTo("123456 is your OTP")
        }

    @Test
    fun `the id and thread id come back from the provider, not from us`() =
        runTest {
            val repository = repository()

            val first = repository.insertIncoming(arrived(address = "AX-HDFCBK-T"))
            val second = repository.insertIncoming(arrived(address = "AX-HDFCBK-T", body = "second"))
            val other = repository.insertIncoming(arrived(address = "VM-ICICIT-S"))

            // Nothing in the values we send names either column: the provider
            // decides both, and a thread is per correspondent.
            assertThat(provider.inserts.map { it.second.containsKey(Telephony.Sms.THREAD_ID) })
                .containsExactly(false, false, false)
            assertThat(first.message.threadId).isEqualTo(second.message.threadId)
            assertThat(other.message.threadId).isNotEqualTo(first.message.threadId)
            assertThat(first.message.id).isNotEqualTo(second.message.id)
        }

    @Test
    fun `a redelivery of the same message reuses the row already there`() =
        runTest {
            val repository = repository()
            val sms = arrived()

            val first = repository.insertIncoming(sms)
            val again = repository.insertIncoming(sms)

            assertThat(first.isNew).isTrue()
            assertThat(again.isNew).isFalse()
            assertThat(again.message.id).isEqualTo(first.message.id)
            assertThat(again.message.threadId).isEqualTo(first.message.threadId)
            // The point of the whole exercise: one row, not two.
            assertThat(provider.inserts).hasSize(1)
        }

    @Test
    fun `the same body from a different sender is a different message`() =
        runTest {
            val repository = repository()

            repository.insertIncoming(arrived(address = "AX-HDFCBK-T"))
            val other = repository.insertIncoming(arrived(address = "VM-ICICIT-S"))

            assertThat(other.isNew).isTrue()
            assertThat(provider.inserts).hasSize(2)
        }

    @Test
    fun `an identical message timestamped seconds later is a different message`() =
        runTest {
            val repository = repository()

            repository.insertIncoming(arrived(sentAt = SENT_AT))
            // Two identical alerts really do arrive seconds apart -- "Rs.500
            // debited" twice is two debits, and dropping the second would lose a
            // message the user was sent. Outside the +/-2 s window of docs/02 §4.1.
            val later = repository.insertIncoming(arrived(sentAt = SENT_AT + 3_000))

            assertThat(later.isNew).isTrue()
            assertThat(provider.inserts).hasSize(2)
        }

    @Test
    fun `an identical message from more than five minutes ago is a different message`() =
        runTest {
            val repository = repository()

            repository.insertIncoming(arrived())
            // Same sender, same body, same sent-time, but this phone received it
            // six minutes later: a genuinely repeated message, not a redelivery.
            val later = repository.insertIncoming(arrived(receivedAt = RECEIVED_AT + 6 * 60_000))

            assertThat(later.isNew).isTrue()
            assertThat(provider.inserts).hasSize(2)
        }

    @Test
    fun `marking a thread read sets read and seen, and touches only unread rows`() =
        runTest {
            val repository = repository()
            val stored = repository.insertIncoming(arrived())

            repository.markThreadRead(stored.message.threadId)

            val update = provider.updates.single()
            assertThat(update.values.getAsInteger(Telephony.Sms.READ)).isEqualTo(1)
            assertThat(update.values.getAsInteger(Telephony.Sms.SEEN)).isEqualTo(1)
            assertThat(update.args).containsExactly(stored.message.threadId.toString(), "0").inOrder()
        }

    @Test
    fun `marking a message seen sets seen alone, on that row alone`() =
        runTest {
            val repository = repository()
            val stored = repository.insertIncoming(arrived())

            repository.markSeen(stored.message.id)

            // `read` must not be touched: docs/10 §4 wants the system's own
            // notification suppressed, not the message shown as read in an
            // inbox the user has not opened.
            val update = provider.updates.single()
            assertThat(update.values.getAsInteger(Telephony.Sms.SEEN)).isEqualTo(1)
            assertThat(update.values.containsKey(Telephony.Sms.READ)).isFalse()
            assertThat(update.args).containsExactly(stored.message.id.toString(), "0").inOrder()
        }

    private fun TestScope.repository() =
        TelephonyMessageRepository(
            ApplicationProvider.getApplicationContext<Context>().contentResolver,
            StandardTestDispatcher(testScheduler),
        )

    private fun arrived(
        address: String = "AX-HDFCBK-T",
        body: String = "123456 is your OTP",
        sentAt: Long = SENT_AT,
        receivedAt: Long = RECEIVED_AT,
        subscriptionId: Int = 2,
    ) = IncomingSms(
        address = address,
        body = body,
        sentAt = sentAt,
        receivedAt = receivedAt,
        subscriptionId = subscriptionId,
    )

    private companion object {
        const val SENT_AT = 1_700_000_000_000L
        const val RECEIVED_AT = SENT_AT + 1_200L
    }
}
