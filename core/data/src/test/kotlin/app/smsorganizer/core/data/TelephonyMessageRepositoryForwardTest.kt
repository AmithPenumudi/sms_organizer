package app.smsorganizer.core.data

import android.content.Context
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.model.IncomingSms
import app.smsorganizer.core.model.OutgoingSms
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
 * The provider half of **TC-FWD-01**'s third claim -- *the original thread is
 * unchanged* -- step 1.7b.
 *
 * Forwarding itself writes nothing: it opens the composer with a body in it
 * (docs/06 §1.7b), and the row only exists once the user has chosen a recipient
 * and sent. So the claim at this layer is about that send, and it has two
 * halves worth holding separately: the forwarded message is threaded on **who
 * it is going to** and not on where it came from, and the rows of the thread it
 * came from are not touched on the way past.
 *
 * Tested through a real `ContentResolver` against [FakeTelephonyProvider] for
 * 1.3a's reason: the whole job here is column names and which ones are *absent*
 * from an insert, and a fake repository would test neither. The fake threads an
 * SMS on its address exactly as the provider does, which is what makes the
 * first claim assertable at all.
 *
 * Every address and body is synthetic (CLAUDE.md).
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyMessageRepositoryForwardTest {
    private lateinit var provider: FakeTelephonyProvider

    @Before
    fun registerTheProvider() {
        provider = FakeTelephonyProvider()
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
    }

    @Test
    fun `a forwarded message is threaded on the recipient, not on where it came from`() =
        runTest {
            val repository = repository()
            val source = repository.insertIncoming(arrived())

            val forwarded = repository.insertOutgoing(outgoing(address = "+919876511111", body = BODY))

            // The row names no thread: the provider owns the canonical-address
            // table that decides which conversation an address belongs to, and
            // naming one here is the one way a forward could land back in the
            // thread it was read in.
            val sent = provider.inserts.last().second
            assertThat(sent.containsKey(Telephony.Sms.THREAD_ID)).isFalse()
            assertThat(sent.getAsString(Telephony.Sms.ADDRESS)).isEqualTo("+919876511111")
            assertThat(forwarded.threadId).isNotEqualTo(source.message.threadId)
        }

    @Test
    fun `forwarding the same words back to the same sender is the same thread, which is not an exception`() =
        runTest {
            val repository = repository()
            val source = repository.insertIncoming(arrived())

            val forwarded = repository.insertOutgoing(outgoing(address = ARRIVED_FROM, body = BODY))

            // The user is allowed to forward a message to the person who sent
            // it, and when they do it belongs in that thread -- the provider
            // said so, from the address, which is the whole point of letting it
            // decide. What TC-FWD-01 forbids is the app *pre-filling* that
            // recipient (`Compose.forwarding`, `:app`), not the user choosing
            // them.
            assertThat(forwarded.threadId).isEqualTo(source.message.threadId)
        }

    @Test
    fun `sending a forwarded message leaves the rows it was forwarded from alone`() =
        runTest {
            val repository = repository()
            repository.insertIncoming(arrived())
            val before = provider.messages.single()

            repository.insertOutgoing(outgoing(address = "+919876511111", body = BODY))

            // One new row and nothing else: no row marked, no date rewritten,
            // nothing deleted. An `update` here would be the forward "touching"
            // the message it copied -- re-dating the thread so it jumps the
            // inbox, or marking it read behind the user's back.
            assertThat(provider.updates).isEmpty()
            assertThat(provider.deletes).isEmpty()
            assertThat(provider.messages).hasSize(2)
            assertThat(provider.messages.first()).isEqualTo(before)
        }

    private fun TestScope.repository() =
        TelephonyMessageRepository(
            ApplicationProvider.getApplicationContext<Context>(),
            StandardTestDispatcher(testScheduler),
        )

    private fun arrived() =
        IncomingSms(
            address = ARRIVED_FROM,
            body = BODY,
            receivedAt = RECEIVED_AT,
            sentAt = RECEIVED_AT,
            subscriptionId = 2,
        )

    private fun outgoing(
        address: String,
        body: String,
    ) = OutgoingSms(
        address = address,
        body = body,
        createdAt = RECEIVED_AT + ONE_MINUTE_MS,
        subscriptionId = 2,
    )

    private companion object {
        const val ARRIVED_FROM = "+919876500000"

        /** The words being forwarded: the same string either way, as a forward is. */
        const val BODY = "Flat 4, second floor"

        const val RECEIVED_AT = 1_700_000_000_000L
        const val ONE_MINUTE_MS = 60_000L
    }
}
