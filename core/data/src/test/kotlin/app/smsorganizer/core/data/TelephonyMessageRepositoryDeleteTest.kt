package app.smsorganizer.core.data

import android.content.Context
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.model.IncomingMmsNotification
import app.smsorganizer.core.model.Message
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver
import kotlin.coroutines.CoroutineContext

/**
 * Deleting a conversation out of the provider (step 1.6c, **TC-DEL-01**).
 *
 * Through a real `ContentResolver` and [FakeTelephonyProvider], for the reason
 * the rest of this package does it: the whole of this is two selections against
 * two tables whose column names differ, and a fake repository would test none of
 * it. The fake evaluates the selection and cascades an MMS's parts and addresses
 * the way the real provider does, so a delete aimed at the wrong column fails
 * here rather than on a phone.
 *
 * The undo is **not** here, and cannot be: nothing in this layer knows about it.
 * A delete that has reached the provider is finished, which is ADR-0009's whole
 * argument -- the undo lives in `InboxViewModel`, where the window is, and its
 * tests are `InboxViewModelTest`'s.
 *
 * Every row is synthetic (CLAUDE.md).
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyMessageRepositoryDeleteTest {
    private lateinit var provider: FakeTelephonyProvider
    private var nextId = 1L

    @Before
    fun seedTheProvider() {
        provider = FakeTelephonyProvider()
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Mms.CONTENT_URI.authority, provider)
    }

    @Test
    fun `deleting a conversation takes its messages`() =
        runTest {
            provider.messages =
                listOf(
                    smsRow(threadId = THREAD, body = "See you at 7"),
                    smsRow(threadId = THREAD, body = "On my way"),
                )

            repository().deleteConversation(THREAD)

            assertThat(provider.messages).isEmpty()
        }

    @Test
    fun `deleting one conversation leaves the others alone`() =
        runTest {
            provider.messages =
                listOf(
                    smsRow(threadId = THREAD, body = "See you at 7"),
                    smsRow(threadId = OTHER_THREAD, body = "123456 is your OTP"),
                )

            repository().deleteConversation(THREAD)

            // `thread_id = ?` and nothing wider. A delete that matched on the
            // address, or on nothing at all, would empty the phone -- and this
            // is the one write in the app with no undo behind it.
            assertThat(provider.messages.map { it[Telephony.Sms.BODY] }).containsExactly("123456 is your OTP")
        }

    @Test
    fun `every box goes, not only what is in the inbox`() =
        runTest {
            provider.messages =
                listOf(
                    smsRow(threadId = THREAD, body = "arrived", type = Telephony.Sms.MESSAGE_TYPE_INBOX),
                    smsRow(threadId = THREAD, body = "sent", type = Telephony.Sms.MESSAGE_TYPE_SENT),
                    smsRow(threadId = THREAD, body = "in flight", type = Telephony.Sms.MESSAGE_TYPE_OUTBOX),
                    smsRow(threadId = THREAD, body = "refused", type = Telephony.Sms.MESSAGE_TYPE_FAILED),
                )

            repository().deleteConversation(THREAD)

            // The user asked for the conversation. A selection filtered by
            // `type` would leave the failed and in-flight rows behind, and the
            // thread would come back holding exactly the messages that had
            // already gone wrong -- which reads as a delete that did not work.
            assertThat(provider.messages).isEmpty()
        }

    @Test
    fun `the photos in a conversation go with its text`() =
        runTest {
            val photo = mmsRow(threadId = THREAD)
            provider.mmsMessages = listOf(photo)
            provider.mmsParts = listOf(textPart(photo, "here are the keys"))
            provider.mmsAddresses = listOf(address(photo))
            provider.messages = listOf(smsRow(threadId = THREAD, body = "thanks"))

            repository().deleteConversation(THREAD)

            // A thread is two tables (docs/04 §2), so it takes two statements.
            // One of them alone leaves half a conversation in the inbox.
            assertThat(provider.messages).isEmpty()
            assertThat(provider.mmsMessages).isEmpty()
        }

    @Test
    fun `a deleted photo leaves no parts and no addresses behind`() =
        runTest {
            val photo = mmsRow(threadId = THREAD)
            provider.mmsMessages = listOf(photo)
            provider.mmsParts = listOf(smilPart(photo), textPart(photo, "here are the keys"))
            provider.mmsAddresses = listOf(address(photo))

            repository().deleteConversation(THREAD)

            // The parts and the addresses belong to the message above them and
            // go when it goes -- the provider's doing, not this app's. It is
            // worth asserting because of what a part row *is*: `_data` points at
            // a file holding the photo, and nothing but the provider can delete
            // it. Which uri the delete is sent to is this app's only influence
            // over that file (docs/04 §2.1); whether a real provider keeps its
            // side of the bargain is docs/07 §7.2's row 1.6c-a.
            assertThat(provider.mmsParts).isEmpty()
            assertThat(provider.mmsAddresses).isEmpty()
        }

    @Test
    fun `a message still waiting at the carrier is deleted too`() =
        runTest {
            val repository = repository()
            val waiting = repository.insertWaitingMms(pushed())

            repository.deleteConversation(waiting.message.threadId)

            // No `m_type` guard on this delete, unlike every other write to this
            // table: a guard would leave the notification rows, and a waiting row
            // is a thread in the inbox with a bold line in it -- the conversation
            // the user just deleted, back with a message they cannot even read.
            assertThat(provider.mmsMessages).isEmpty()
        }

    @Test
    fun `a conversation of nothing but text needs no MMS to delete`() =
        runTest {
            provider.messages = listOf(smsRow(threadId = THREAD, body = "See you at 7"))

            repository().deleteConversation(THREAD)

            // The ordinary Indian thread. Both statements are sent anyway, and
            // the second one matching nothing is not a failure: a provider asked
            // to delete nothing deletes nothing.
            assertThat(provider.deletes.map { it.uri })
                .containsExactly(Telephony.Sms.CONTENT_URI, Telephony.Mms.CONTENT_URI)
                .inOrder()
        }

    @Test
    fun `each table is asked for the thread, by the column it calls it`() =
        runTest {
            repository().deleteConversation(THREAD)

            val sms = provider.deletes.single { it.uri == Telephony.Sms.CONTENT_URI }
            assertThat(sms.selection).isEqualTo("${Telephony.Sms.THREAD_ID} = ?")
            assertThat(sms.args).containsExactly(THREAD.toString())

            // `content://mms`, not `content://mms-sms`. The union view would
            // serve this delete too, and taking it would hand the one write
            // whose files only the provider can remove to the one provider that
            // does not own them (docs/04 §2.1).
            val mms = provider.deletes.single { it.uri == Telephony.Mms.CONTENT_URI }
            assertThat(mms.selection).isEqualTo("${Telephony.Mms.THREAD_ID} = ?")
            assertThat(mms.args).containsExactly(THREAD.toString())
        }

    @Test
    fun `the delete runs on the dispatcher the repository was given`() =
        runTest {
            var dispatched = false
            val io =
                object : CoroutineDispatcher() {
                    override fun dispatch(
                        context: CoroutineContext,
                        block: Runnable,
                    ) {
                        dispatched = true
                        block.run()
                    }
                }

            TelephonyMessageRepository(context(), io).deleteConversation(THREAD)

            // Two provider calls, each of which blocks (docs/02 §5), from a
            // caller that is a ViewModel on the main thread. Whether they were
            // handed to `io` is invisible from the answer -- the rows are gone
            // either way, and a test dispatcher runs them wherever it likes --
            // so the only thing that can see it is a dispatcher that says
            // whether it was used. The other fourteen methods on this class make
            // the same promise and nothing yet holds them to it.
            assertThat(dispatched).isTrue()
        }

    private fun context() = ApplicationProvider.getApplicationContext<Context>()

    private fun TestScope.repository() =
        TelephonyMessageRepository(
            context(),
            StandardTestDispatcher(testScheduler),
        )

    private fun pushed() =
        IncomingMmsNotification(
            from = "+919876500001",
            subject = null,
            contentLocation = "http://mms.example/fetch/1",
            transactionId = "txn-1",
            expiresAt = 1_700_000_900_000L,
            sizeBytes = 48_000L,
            receivedAt = 1_700_000_000_000L,
            subscriptionId = 1,
        )

    private fun smsRow(
        threadId: Long,
        body: String,
        type: Int = Telephony.Sms.MESSAGE_TYPE_INBOX,
    ) = mapOf<String, Any?>(
        Telephony.Sms._ID to nextId++,
        Telephony.Sms.THREAD_ID to threadId,
        Telephony.Sms.ADDRESS to "+919876500001",
        Telephony.Sms.BODY to body,
        Telephony.Sms.DATE to 1_700_000_000_000L,
        Telephony.Sms.TYPE to type,
        Telephony.Sms.READ to 1,
        Telephony.Sms.SUBSCRIPTION_ID to Message.UNKNOWN_SUBSCRIPTION,
    )

    private fun mmsRow(threadId: Long) =
        mapOf<String, Any?>(
            Telephony.Mms._ID to nextId++,
            Telephony.Mms.THREAD_ID to threadId,
            Telephony.Mms.DATE to 1_700_000_000L,
            Telephony.Mms.MESSAGE_BOX to Telephony.Mms.MESSAGE_BOX_INBOX,
            Telephony.Mms.READ to 1,
            Telephony.Mms.SUBSCRIPTION_ID to Message.UNKNOWN_SUBSCRIPTION,
        )

    private fun textPart(
        mms: Map<String, Any?>,
        text: String,
    ) = part(mms, contentType = "text/plain") + (Telephony.Mms.Part.TEXT to text)

    private fun smilPart(mms: Map<String, Any?>) =
        part(mms, contentType = "application/smil") +
            (Telephony.Mms.Part.TEXT to """<smil><body><par dur="5000ms"><img region="Image"/></par></body></smil>""")

    private fun part(
        mms: Map<String, Any?>,
        contentType: String,
    ) = mapOf<String, Any?>(
        Telephony.Mms.Part._ID to nextId++,
        Telephony.Mms.Part.MSG_ID to mms[Telephony.Mms._ID],
        Telephony.Mms.Part.CONTENT_TYPE to contentType,
    )

    private fun address(mms: Map<String, Any?>) =
        mapOf<String, Any?>(
            Telephony.Mms.Addr.MSG_ID to mms[Telephony.Mms._ID],
            Telephony.Mms.Addr.ADDRESS to "+919876500001",
            Telephony.Mms.Addr.TYPE to ADDR_FROM,
        )

    private companion object {
        const val THREAD = 7L
        const val OTHER_THREAD = 8L

        /** `addr.type`: 137 is who the message came from (docs/04 §2). */
        const val ADDR_FROM = 137
    }
}
