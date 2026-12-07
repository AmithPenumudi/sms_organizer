package app.smsorganizer.core.data

import android.content.Context
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.smsorganizer.core.model.IncomingMms
import app.smsorganizer.core.model.IncomingMmsNotification
import app.smsorganizer.core.model.IncomingMmsPart
import app.smsorganizer.core.model.IncomingSms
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
 * The row that stands for a message still at the carrier (step 1.5d-i).
 *
 * A separate class from `TelephonyMessageRepositoryMmsWritesTest` because it is
 * a separate row: `m_type = 130` and the push's own columns, written before any
 * download, plus what becomes of it afterwards -- marked when the fetch fails,
 * retired when the message arrives. Through a real `ContentResolver` and
 * [FakeTelephonyProvider] for the reason the other write tests are: the
 * interesting parts are column names, two units and a `WHERE`, and a fake
 * repository would be asserting on our own idea of the schema.
 *
 * Every address and subject is synthetic (CLAUDE.md).
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyMessageRepositoryWaitingMmsTest {
    private lateinit var provider: FakeTelephonyProvider

    @Before
    fun registerTheProvider() {
        provider = FakeTelephonyProvider()
        provider.attachTo(ApplicationProvider.getApplicationContext())
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Mms.CONTENT_URI.authority, provider)
    }

    @Test
    fun `a waiting message is stored as a notification and not as a message`() =
        runTest {
            repository().insertWaitingMms(pushed())

            val values = provider.inserts.first { it.first == Telephony.Mms.CONTENT_URI }.second
            // 130 is `M-Notification.ind`: what every other messaging app reads
            // as "the bytes are not here yet". Written as 132 the row claims to
            // be a message, and a message with no parts is an empty bubble.
            assertThat(values.getAsInteger(Telephony.Mms.MESSAGE_TYPE)).isEqualTo(130)
            assertThat(provider.mmsParts).isEmpty()
        }

    @Test
    fun `the row keeps everything a later attempt needs`() =
        runTest {
            repository().insertWaitingMms(pushed())

            val values = provider.inserts.first { it.first == Telephony.Mms.CONTENT_URI }.second
            // Without `ct_l` there is nowhere to fetch from and the row is a
            // dead end; without `tr_id` a redelivered push becomes a second one.
            assertThat(values.getAsString(Telephony.Mms.CONTENT_LOCATION)).isEqualTo(MMSC_URL)
            assertThat(values.getAsString(Telephony.Mms.TRANSACTION_ID)).isEqualTo("txn-1")
            assertThat(values.getAsLong(Telephony.Mms.MESSAGE_SIZE)).isEqualTo(240_000)
        }

    @Test
    fun `the dates on the row are in seconds`() =
        runTest {
            repository().insertWaitingMms(pushed())

            // `date` is the push's arrival, since a notification carries none of
            // its own -- and both columns are seconds, where every timestamp
            // above the data layer is milliseconds (docs/04 §2).
            val values = provider.inserts.first { it.first == Telephony.Mms.CONTENT_URI }.second
            assertThat(values.getAsLong(Telephony.Mms.DATE)).isEqualTo(RECEIVED_AT / 1000)
            assertThat(values.getAsLong(Telephony.Mms.EXPIRY)).isEqualTo(EXPIRES_AT / 1000)
        }

    @Test
    fun `a carrier that named no expiry leaves the column alone`() =
        runTest {
            repository().insertWaitingMms(pushed(expiresAt = null))

            // Absent, not 0: a 0 in `exp` is an expiry at the epoch, which would
            // make every such message look as though the carrier had dropped it.
            val values = provider.inserts.first { it.first == Telephony.Mms.CONTENT_URI }.second
            assertThat(values.containsKey(Telephony.Mms.EXPIRY)).isFalse()
        }

    @Test
    fun `a waiting message is in the inbox, unread, and on the SIM it arrived on`() =
        runTest {
            repository().insertWaitingMms(pushed())

            val values = provider.inserts.first { it.first == Telephony.Mms.CONTENT_URI }.second
            assertThat(values.getAsInteger(Telephony.Mms.MESSAGE_BOX))
                .isEqualTo(Telephony.Mms.MESSAGE_BOX_INBOX)
            // Unread from the moment the push arrives, so the thread goes bold
            // whether or not the fetch that follows works.
            assertThat(values.getAsInteger(Telephony.Mms.READ)).isEqualTo(0)
            assertThat(values.getAsInteger(Telephony.Mms.SEEN)).isEqualTo(0)
            assertThat(values.getAsInteger(Telephony.Mms.SUBSCRIPTION_ID)).isEqualTo(2)
        }

    @Test
    fun `a subject the push carried is kept, with its charset`() =
        runTest {
            repository().insertWaitingMms(pushed(subject = "Trip photos"))

            val values = provider.inserts.first { it.first == Telephony.Mms.CONTENT_URI }.second
            // The one part of the message itself that arrives before the
            // download, so it is the only thing there is to show about it.
            assertThat(values.getAsString(Telephony.Mms.SUBJECT)).isEqualTo("Trip photos")
            assertThat(values.getAsInteger(Telephony.Mms.SUBJECT_CHARSET)).isEqualTo(106)
        }

    @Test
    fun `a waiting message is threaded on its sender alone`() =
        runTest {
            repository().insertWaitingMms(pushed())

            // An MMS row carries no address, so the conversation has to be asked
            // for -- and a notification names one party, the sender.
            assertThat(provider.threadIdRequests).containsExactly(listOf("+919876500000"))
        }

    @Test
    fun `a message waiting from a number the user has texted lands in that conversation`() =
        runTest {
            val repository = repository()
            val sms = repository.insertIncoming(arrivedSms())

            val waiting = repository.insertWaitingMms(pushed())

            // A thread of its own would put "something is waiting" somewhere the
            // user does not look, next to the conversation it belongs to.
            assertThat(waiting.message.threadId).isEqualTo(sms.message.threadId)
        }

    @Test
    fun `the sender of a waiting message is written to the address table`() =
        runTest {
            repository().insertWaitingMms(pushed())

            // 137 is "from" (docs/04 §2). Without this row the message has no
            // sender to show, no contact to look up -- and nothing to lend a
            // downloaded message whose own `From` the carrier left out.
            val address = provider.mmsAddresses.single()
            assertThat(address[Telephony.Mms.Addr.ADDRESS]).isEqualTo("+919876500000")
            assertThat(address[Telephony.Mms.Addr.TYPE]).isEqualTo(137)
        }

    @Test
    fun `a waiting message comes back with nothing in it but the wait`() =
        runTest {
            val stored = repository().insertWaitingMms(pushed())

            val message = stored.message
            assertThat(stored.isNew).isTrue()
            assertThat(message.kind).isEqualTo(MessageKind.MMS)
            assertThat(message.address).isEqualTo("+919876500000")
            // No body and no attachments, because nothing has been fetched --
            // and `waiting` is what says so rather than an empty message.
            assertThat(message.body).isEmpty()
            assertThat(message.attachments).isEmpty()
            val waiting = requireNotNull(message.waiting)
            assertThat(waiting.failed).isFalse()
            assertThat(waiting.sizeBytes).isEqualTo(240_000)
            // Back in milliseconds, to the second: the column is seconds, so a
            // round trip truncates -- which is worth saying out loud, because an
            // expiry a day away does not care and an equality assertion does.
            assertThat(waiting.expiresAt).isEqualTo(EXPIRES_AT / 1000 * 1000)
        }

    @Test
    fun `an expiry the carrier never gave is not an expiry in 1970`() =
        runTest {
            val stored = repository().insertWaitingMms(pushed(expiresAt = null))

            // The column is absent, which a cursor reads as 0 -- and 0 seconds
            // is the epoch, not "no expiry".
            assertThat(requireNotNull(stored.message.waiting).expiresAt).isNull()
        }

    @Test
    fun `a redelivered push does not become a second waiting message`() =
        runTest {
            val repository = repository()
            val first = repository.insertWaitingMms(pushed())

            // Android resends `WAP_PUSH_DELIVER` when a receiver dies mid-work.
            val second = repository.insertWaitingMms(pushed())

            assertThat(second.isNew).isFalse()
            assertThat(second.message.id).isEqualTo(first.message.id)
            assertThat(provider.mmsMessages).hasSize(1)
        }

    @Test
    fun `a push that arrives after the download finds the message, not a row`() =
        runTest {
            val repository = repository()
            repository.insertIncomingMms(downloaded())

            val again = repository.insertWaitingMms(pushed())

            // The transaction id is on both rows, so this is recognised as old
            // news -- and what comes back is the message, with nothing waiting
            // about it, which is how the caller knows not to fetch again.
            assertThat(again.isNew).isFalse()
            assertThat(again.message.waiting).isNull()
            assertThat(again.message.body).isEqualTo("look at this")
        }

    @Test
    fun `a failed download is recorded on the row that stood for the message`() =
        runTest {
            val repository = repository()
            val stored = repository.insertWaitingMms(pushed())

            repository.recordMmsDownloadFailure(stored.message.id)

            repository.observeMessages(stored.message.threadId).test {
                // 0xC0 is the spec's transient failure, and this is what makes
                // "mobile data was off" something the user can retry.
                assertThat(requireNotNull(awaitItem().single().waiting).failed).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `the failure written on the row is the code the spec gives it`() =
        runTest {
            val repository = repository()
            val stored = repository.insertWaitingMms(pushed())

            repository.recordMmsDownloadFailure(stored.message.id)

            // 0xC0 and not a figure of our own choosing. The column is the
            // carrier's `X-Mms-Retrieve-Status`, and anything else that reads
            // this provider -- the next default SMS app the user installs --
            // reads it by the spec's ranges: 0x80..0xBF worked, 0xC0 and above
            // did not. A value of ours that round-trips through our own reader
            // would look right here and mean nothing to anybody else.
            assertThat(provider.mmsMessages.single()[Telephony.Mms.RETRIEVE_STATUS]).isEqualTo(0xC0)
        }

    @Test
    fun `a failure is read by range and not by the one value we write`() =
        runTest {
            val repository = repository()
            val stored = repository.insertWaitingMms(pushed())
            // A permanent failure, which is a carrier's answer and not ours:
            // 0xE1 is "service denied". Read by equality against 0xC0 this row
            // would look like a download still in progress, for ever.
            provider.mmsMessages =
                provider.mmsMessages.map { row -> row + mapOf(Telephony.Mms.RETRIEVE_STATUS to 0xE1) }

            repository.observeMessages(stored.message.threadId).test {
                assertThat(requireNotNull(awaitItem().single().waiting).failed).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a retrieve status that means the fetch worked is not read as a failure`() =
        runTest {
            val repository = repository()
            val stored = repository.insertWaitingMms(pushed())
            // 0x80 is "Ok", and a row can carry it: the platform's own
            // MmsService writes back the status it got, whatever it was. It is
            // also the value immediately below the failure range, which is
            // where a boundary read one value too low shows itself -- the row
            // would offer to download a message that is on its way.
            provider.mmsMessages =
                provider.mmsMessages.map { row -> row + mapOf(Telephony.Mms.RETRIEVE_STATUS to 0x80) }

            repository.observeMessages(stored.message.threadId).test {
                assertThat(requireNotNull(awaitItem().single().waiting).failed).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a download failure is not written onto a message that arrived`() =
        runTest {
            val repository = repository()
            val arrived = repository.insertIncomingMms(downloaded())

            repository.recordMmsDownloadFailure(arrived.message.id)

            // The provider reuses the ids of deleted rows, so a late result can
            // name an id that now belongs to a message that is here. Writing a
            // retrieve failure onto it would turn a message the user can read
            // into one the screen offers to download again -- and the `m_type`
            // half of the selection is the only thing standing in the way, so
            // the assertion is on the row rather than on what came back.
            assertThat(provider.mmsMessages.single().containsKey(Telephony.Mms.RETRIEVE_STATUS)).isFalse()
            repository.observeMessages(arrived.message.threadId).test {
                assertThat(awaitItem().single().waiting).isNull()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `what a second attempt needs comes off the row`() =
        runTest {
            val repository = repository()
            val stored = repository.insertWaitingMms(pushed())

            val request = repository.waitingMms(stored.message.id)

            // The url to fetch from, the SIM to fetch on and the row to write
            // the result onto -- read now rather than carried down from the
            // screen, because a tap happens after the bubble was drawn
            // (step 1.5d-ii).
            assertThat(request?.contentLocation).isEqualTo(MMSC_URL)
            assertThat(request?.subscriptionId).isEqualTo(2)
            assertThat(request?.messageId).isEqualTo(stored.message.id)
            // To the second, like every date in this table.
            assertThat(request?.expiresAt).isEqualTo(EXPIRES_AT / 1000 * 1000)
        }

    @Test
    fun `an expiry the carrier never gave is nothing to compare against`() =
        runTest {
            val repository = repository()
            val stored = repository.insertWaitingMms(pushed(expiresAt = null))

            // Null and not 0: the use case refuses a message whose expiry has
            // passed, and an expiry at the epoch has always passed.
            assertThat(repository.waitingMms(stored.message.id)?.expiresAt).isNull()
        }

    @Test
    fun `a message that arrived has nothing left to fetch`() =
        runTest {
            val repository = repository()
            val arrived = repository.insertIncomingMms(downloaded())

            // The `m_type` guard again, in the read this time: the provider
            // reuses the ids of deleted rows, so a button tapped late can name
            // an id that now belongs to a message the user is reading.
            assertThat(repository.waitingMms(arrived.message.id)).isNull()
        }

    @Test
    fun `a url left on a message that arrived is still nothing to fetch`() =
        runTest {
            val repository = repository()
            val arrived = repository.insertIncomingMms(downloaded())
            // Without this the test above passes on the *missing* url rather
            // than on the guard, and the guard could be taken out of the
            // `WHERE` with every test still green. A retrieve-conf row carrying
            // a content location is not a hypothetical: the platform's own
            // fetch writes one, and so does every other messaging app that has
            // ever held the role on this phone.
            provider.mmsMessages =
                provider.mmsMessages.map { row ->
                    row + mapOf(Telephony.Mms.CONTENT_LOCATION to MMSC_URL)
                }

            assertThat(repository.waitingMms(arrived.message.id)).isNull()
        }

    @Test
    fun `an id the provider has never heard of is nothing to fetch`() =
        runTest {
            val repository = repository()

            assertThat(repository.waitingMms(NO_SUCH_ROW)).isNull()
        }

    @Test
    fun `a row with nowhere to fetch from is not worth an attempt`() =
        runTest {
            val repository = repository()
            val stored = repository.insertWaitingMms(pushed())
            // A notification with no `ct_l` should never have been stored, and
            // the parser refuses one -- but the row is the provider's and
            // another app writes rows here too. With no url there is nothing a
            // second attempt could do.
            provider.mmsMessages =
                provider.mmsMessages.map { row -> row + mapOf(Telephony.Mms.CONTENT_LOCATION to null) }

            assertThat(repository.waitingMms(stored.message.id)).isNull()
        }

    @Test
    fun `a cleared failure leaves the row waiting again`() =
        runTest {
            val repository = repository()
            val stored = repository.insertWaitingMms(pushed())
            repository.recordMmsDownloadFailure(stored.message.id)

            repository.clearMmsDownloadFailure(stored.message.id)

            repository.observeMessages(stored.message.threadId).test {
                // Still waiting, no longer failed: the row is the only feedback
                // a tap can give, because the platform reports the outcome of a
                // fetch and never its progress (step 1.5d-ii).
                val waiting = requireNotNull(awaitItem().single().waiting)
                assertThat(waiting.failed).isFalse()
                assertThat(waiting.sizeBytes).isEqualTo(240_000)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `clearing a failure empties the column rather than claiming success`() =
        runTest {
            val repository = repository()
            val stored = repository.insertWaitingMms(pushed())
            repository.recordMmsDownloadFailure(stored.message.id)

            repository.clearMmsDownloadFailure(stored.message.id)

            // Null, and not 0x80 ("Ok"): 0x80 is the spec's value for a fetch
            // that *worked*, and the next messaging app the user installs reads
            // this column by the spec's ranges (docs/04 Section 2). Through
            // `waiting.failed` the two are indistinguishable, because 0x80 is
            // below the failure range -- the same trap the failure value set in
            // 1.5d-i, from the other side.
            assertThat(provider.mmsMessages.single()[Telephony.Mms.RETRIEVE_STATUS]).isNull()
        }

    @Test
    fun `a failure is not cleared off a message that arrived`() =
        runTest {
            val repository = repository()
            val arrived = repository.insertIncomingMms(downloaded())

            repository.clearMmsDownloadFailure(arrived.message.id)

            // Writing a null retrieve status onto a downloaded message is
            // harmless today and is the same reused-id bug as the other two
            // writes, so it carries the same guard rather than relying on the
            // column going unread.
            assertThat(provider.mmsMessages.single().containsKey(Telephony.Mms.RETRIEVE_STATUS)).isFalse()
        }

    @Test
    fun `a downloaded message replaces the row that stood for it`() =
        runTest {
            val repository = repository()
            val waiting = repository.insertWaitingMms(pushed())

            val arrived = repository.insertIncomingMms(downloaded(), replacing = waiting.message.id)

            repository.observeMessages(arrived.message.threadId).test {
                // One message in the thread, not two: the row and the message
                // are the same message, and both on screen is the bug this
                // delete prevents.
                val message = awaitItem().single()
                assertThat(message.id).isEqualTo(arrived.message.id)
                assertThat(message.waiting).isNull()
                assertThat(message.body).isEqualTo("look at this")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a provider that refuses the message keeps the row that stood for it`() =
        runTest {
            val repository = repository()
            val waiting = repository.insertWaitingMms(pushed())
            provider.refuseInserts = true

            runCatching { repository.insertIncomingMms(downloaded(), replacing = waiting.message.id) }

            // The delete comes last for exactly this case: the other order
            // leaves the user with neither the message nor anything to ask for
            // it again with.
            assertThat(provider.mmsMessages.single()[Telephony.Mms._ID]).isEqualTo(waiting.message.id)
        }

    @Test
    fun `a redelivered download still retires the row`() =
        runTest {
            val repository = repository()
            val waiting = repository.insertWaitingMms(pushed())
            repository.insertIncomingMms(downloaded(), replacing = waiting.message.id)
            val second = repository.insertWaitingMms(pushed(transactionId = "txn-2"))

            // The same message downloaded twice -- the result redelivered -- and
            // the row that stood for the second push is stale either way.
            val again = repository.insertIncomingMms(downloaded(), replacing = second.message.id)

            assertThat(again.isNew).isFalse()
            assertThat(provider.mmsMessages.map { it[Telephony.Mms.MESSAGE_TYPE] }).containsExactly(132)
        }

    @Test
    fun `retiring a row does not take a message that arrived`() =
        runTest {
            val repository = repository()
            val arrived = repository.insertIncomingMms(downloaded())

            // A second message naming the first one's id as the row it
            // replaces is what a download result that arrives late looks like:
            // the provider reuses the ids of deleted rows, so the id it still
            // carries can belong to a message that is here by now. The
            // `m_type` half of the selection is the only thing standing
            // between that id and the photo the user is looking at -- the same
            // guard the failure write has, on the write that cannot be undone.
            repository.insertIncomingMms(
                downloaded(messageId = "mid-2@mms.example"),
                replacing = arrived.message.id,
            )

            repository.observeMessages(arrived.message.threadId).test {
                assertThat(awaitItem().map { it.id }).contains(arrived.message.id)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a downloaded message with no sender is threaded on the one the push named`() =
        runTest {
            val repository = repository()
            val waiting = repository.insertWaitingMms(pushed())

            val arrived =
                repository.insertIncomingMms(downloaded(from = null), replacing = waiting.message.id)

            // `From` is optional in a retrieve-conf. Taken from the row, this is
            // a message in the right conversation; refused, it is a message the
            // user never sees (step 1.5c-iii's deferral).
            assertThat(arrived.message.address).isEqualTo("+919876500000")
            assertThat(arrived.message.threadId).isEqualTo(waiting.message.threadId)
        }

    @Test
    fun `a downloaded message with no sender and no row is refused`() =
        runTest {
            val failure =
                runCatching { repository().insertIncomingMms(downloaded(from = null)) }.exceptionOrNull()

            // Nowhere to put it: an address is what a conversation is asked for,
            // and a message in a conversation with nobody in it is one no screen
            // in this app can open.
            assertThat(failure).isInstanceOf(IllegalStateException::class.java)
            assertThat(provider.mmsMessages).isEmpty()
        }

    private fun TestScope.repository() =
        TelephonyMessageRepository(
            ApplicationProvider.getApplicationContext<Context>(),
            StandardTestDispatcher(testScheduler),
        )

    private fun pushed(
        from: String = "+919876500000",
        subject: String? = null,
        transactionId: String = "txn-1",
        expiresAt: Long? = EXPIRES_AT,
    ) = IncomingMmsNotification(
        from = from,
        subject = subject,
        contentLocation = MMSC_URL,
        transactionId = transactionId,
        sizeBytes = 240_000,
        expiresAt = expiresAt,
        receivedAt = RECEIVED_AT,
        subscriptionId = 2,
    )

    private fun downloaded(
        from: String? = "+919876500000",
        messageId: String = "mid-1@mms.example",
    ) = IncomingMms(
        from = from,
        to = listOf("+919000000000"),
        subject = null,
        parts =
            listOf(
                IncomingMmsPart(
                    contentType = "text/plain",
                    name = null,
                    contentId = "<text_0>",
                    text = "look at this",
                    data = "look at this".toByteArray(),
                ),
            ),
        sentAt = RECEIVED_AT - 60_000L,
        receivedAt = RECEIVED_AT,
        messageId = messageId,
        transactionId = "txn-1",
        bodyContentType = "application/vnd.wap.multipart.related",
        subscriptionId = 2,
    )

    private fun arrivedSms() =
        IncomingSms(
            address = "+919876500000",
            body = "sending you a photo",
            sentAt = RECEIVED_AT - 60_000L,
            receivedAt = RECEIVED_AT,
        )

    private companion object {
        const val RECEIVED_AT = 1_796_490_000_123L
        const val EXPIRES_AT = RECEIVED_AT + 86_400_000L
        const val MMSC_URL = "http://mmsc.example.in/fetch?id=5Cprdz"

        /** An id no row has, which a button tapped on a deleted thread sends. */
        const val NO_SUCH_ROW = 9_999L
    }
}
