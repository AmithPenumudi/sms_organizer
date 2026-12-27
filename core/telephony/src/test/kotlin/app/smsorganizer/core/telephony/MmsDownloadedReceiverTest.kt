package app.smsorganizer.core.telephony

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.domain.ContactRepository
import app.smsorganizer.core.domain.ProcessIncomingMms
import app.smsorganizer.core.domain.RecordMmsDownloadFailure
import app.smsorganizer.core.domain.StoreMmsNotification
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowLooper

/**
 * The second half of step 1.5c-iii: the download finishes, and the message
 * reaches the pipeline.
 *
 * The whole chain is real except the bottom -- a real PDU built by `MmsPdu`,
 * written into the real [MmsPduProvider] through a real `ContentResolver`, read
 * back by the receiver, parsed by 1.5c-i's codec, mapped by `IncomingMmsFromPdu`
 * and handed to the real `ProcessIncomingMms`. Only the provider the message is
 * finally *stored* in, the contacts and the notifier are fakes, which is the
 * bargain `SmsDeliverReceiverTest` makes for the SMS path.
 *
 * Delivered as an **ordered broadcast** with an initial result code, because
 * that is how the platform sends a `PendingIntent` whose answer is a code:
 * calling `onReceive` directly would read whatever `resultCode` happened to be.
 *
 * What a JVM test cannot cover is what comes before all this -- that Android's
 * own MmsService really fetches the message and really writes it into a
 * non-exported provider of ours. That is rows 1.5c-iii-a and 1.5c-iii-b of docs/07 §7.2.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = MmsDownloadedReceiverTest.HostApplication::class)
class MmsDownloadedReceiverTest {
    class HostApplication :
        Application(),
        MmsReceiveHost {
        override lateinit var storeMmsNotification: StoreMmsNotification
        override lateinit var processIncomingMms: ProcessIncomingMms
        override lateinit var recordMmsDownloadFailure: RecordMmsDownloadFailure
        override lateinit var applicationScope: CoroutineScope
    }

    private val app = ApplicationProvider.getApplicationContext<HostApplication>()
    private val messages = FakeMessageRepository()
    private val notifier = FakeNotifier()
    private val failures = mutableListOf<Pair<String, Throwable>>()
    private val token = MmsPduProvider.newToken()

    @Before
    fun registerTheProviderAndTheReceiver() {
        val provider =
            Robolectric.setupContentProvider(MmsPduProvider::class.java, MmsPduProvider.authority(app))
        ShadowContentResolver.registerProviderInternal(MmsPduProvider.authority(app), provider)
        app.registerReceiver(
            MmsDownloadedReceiver(),
            IntentFilter(MmsDownloadedReceiver.ACTION_MMS_DOWNLOADED).apply { addDataScheme(SCHEME) },
            Context.RECEIVER_NOT_EXPORTED,
        )
    }

    /** Sends the result the way the platform sends it, and runs the work out. */
    private fun TestScope.deliver(
        code: Int,
        subscriptionId: Int = Message.UNKNOWN_SUBSCRIPTION,
        contacts: ContactRepository = FakeContactRepository(emptyMap()),
        waitingId: Long? = null,
    ) {
        installHost(contacts)
        app.sendOrderedBroadcast(resultIntent(subscriptionId, waitingId), null, null, null, code, null, null)
        ShadowLooper.idleMainLooper()
        testScheduler.advanceUntilIdle()
    }

    /**
     * The real pipeline behind the receiver, without sending it anything: what
     * a test needs when the broadcast it is about to send should never reach
     * the pipeline at all.
     */
    private fun TestScope.installHost(contacts: ContactRepository = FakeContactRepository(emptyMap())) {
        app.processIncomingMms =
            ProcessIncomingMms(
                messages = messages,
                contacts = contacts,
                classify = { PERSONAL },
                labels = FakeLabelRepository(),
                now = { 0L },
                notifier = notifier,
                blockedSenders = FakeBlockedSenderRepository(),
                reportFailure = { stage, failure -> failures += stage to failure },
                organised = FakeConversationMetaRepository(),
            )
        app.storeMmsNotification =
            StoreMmsNotification(
                messages,
                FakeBlockedSenderRepository(),
                FakeConversationMetaRepository(),
            ) { _, _ -> }
        app.recordMmsDownloadFailure = RecordMmsDownloadFailure(messages)
        app.applicationScope = this
    }

    @Test
    fun `a downloaded message is stored and notified`() =
        runTest {
            write(MmsPdu.retrieveConf(parts = listOf(MmsPdu.Part(data = "see you at 7".toByteArray()))))

            deliver(Activity.RESULT_OK)

            val stored = messages.insertedMms.single()
            assertThat(stored.from).isEqualTo("+919876500000")
            assertThat(stored.text).isEqualTo("see you at 7")
            assertThat(notifier.shown).hasSize(1)
            assertThat(failures).isEmpty()
        }

    /**
     * `onReceive` runs on the main thread, so the PDU must be read and decoded **inside the application scope**,
     * not before it (docs/10 §6 rule 6). The proof is the order: the broadcast is delivered, the scope has not run
     * yet, the file is taken away, and only then does the scope run. A receiver that had read the file in
     * `onReceive` would already hold the message and store it.
     */
    @Test
    fun `the PDU is read in the background scope, not in onReceive`() =
        runTest {
            write(MmsPdu.retrieveConf(parts = listOf(MmsPdu.Part(data = "see you at 7".toByteArray()))))
            installHost()

            app.sendOrderedBroadcast(
                resultIntent(Message.UNKNOWN_SUBSCRIPTION, null),
                null,
                null,
                null,
                Activity.RESULT_OK,
                null,
                null,
            )
            ShadowLooper.idleMainLooper()
            assertThat(messages.insertedMms).isEmpty()
            app.contentResolver.delete(pduUri(), null, null)
            testScheduler.advanceUntilIdle()

            assertThat(messages.insertedMms).isEmpty()
        }

    @Test
    fun `the carrier's own identifiers survive the hand-off`() =
        runTest {
            write(MmsPdu.retrieveConf(messageId = "<5Cprdz@mmsc.example.in>", transactionId = "NOK5CprdzLbQ"))

            deliver(Activity.RESULT_OK)

            // The `Message-ID` is what a redelivery is recognised on (1.5c-ii),
            // so losing it here turns a redelivered download into a second copy
            // in the thread.
            val stored = messages.insertedMms.single()
            assertThat(stored.messageId).isEqualTo("<5Cprdz@mmsc.example.in>")
            assertThat(stored.transactionId).isEqualTo("NOK5CprdzLbQ")
        }

    @Test
    fun `the message carries the SIM it was fetched on`() =
        runTest {
            write(MmsPdu.retrieveConf())

            deliver(Activity.RESULT_OK, subscriptionId = SECOND_SIM)

            // The PDU does not say which SIM fetched it, so the subscription
            // travels on the result intent's own uri, from the push onwards.
            assertThat(messages.insertedMms.single().subscriptionId).isEqualTo(SECOND_SIM)
        }

    @Test
    fun `the body's content type is kept rather than re-derived`() =
        runTest {
            write(MmsPdu.retrieveConf())

            deliver(Activity.RESULT_OK)

            // The provider keeps it in a column of its own (`ct_t`), and it is
            // what a reader uses to tell a multipart from a bare photo.
            assertThat(messages.insertedMms.single().bodyContentType)
                .isEqualTo("application/vnd.wap.multipart.related")
        }

    @Test
    fun `a photo arrives as a part with its bytes`() =
        runTest {
            write(
                MmsPdu.retrieveConf(
                    parts =
                        listOf(
                            MmsPdu.Part(data = "look at this".toByteArray()),
                            MmsPdu.Part(
                                contentType = null,
                                contentTypeText = "image/jpeg",
                                location = "photo.jpg",
                                data = PHOTO,
                            ),
                        ),
                ),
            )

            deliver(Activity.RESULT_OK)

            val stored = messages.insertedMms.single()
            val photo = stored.parts.single { it.contentType == "image/jpeg" }
            assertThat(photo.data).isEqualTo(PHOTO)
            assertThat(photo.name).isEqualTo("photo.jpg")
            // The caption and not the file name: what the classifier reads is
            // the text parts (1.5c-ii).
            assertThat(stored.text).isEqualTo("look at this")
        }

    @Test
    fun `a saved contact names the sender of a downloaded photo`() =
        runTest {
            write(MmsPdu.retrieveConf())

            deliver(
                Activity.RESULT_OK,
                contacts = FakeContactRepository(mapOf("+919876500000" to Contact(name = "Asha"))),
            )

            assertThat(notifier.shown.single().displayName).isEqualTo("Asha")
        }

    @Test
    fun `everyone the message named comes through`() =
        runTest {
            write(MmsPdu.retrieveConf(to = listOf("+919876511111/TYPE=PLMN", "+919876522222/TYPE=PLMN")))

            deliver(Activity.RESULT_OK)

            // The recipients are what makes a group message one conversation
            // rather than one per sender: 1.5c-ii asks for the thread with the
            // whole set (docs/04 §2). Dropped here, every group MMS is threaded
            // on its sender alone.
            assertThat(messages.insertedMms.single().to)
                .containsExactly("+919876511111", "+919876522222")
        }

    @Test
    fun `a subject the sender set comes through`() =
        runTest {
            write(MmsPdu.retrieveConf(subject = "Trip photos"))

            deliver(Activity.RESULT_OK)

            // Few phones set one, which is exactly why dropping it would go
            // unnoticed. It is stored (docs/04 §2) and not classified on
            // (1.5c-ii): what the user reads and what the rules read are not
            // the same string.
            assertThat(messages.insertedMms.single().subject).isEqualTo("Trip photos")
        }

    @Test
    fun `when the message was sent is not when it arrived`() =
        runTest {
            write(MmsPdu.retrieveConf(sentAtSeconds = 1_796_489_000))

            deliver(Activity.RESULT_OK)

            // Two different times, and the PDU carries the first in seconds.
            // Stored as one, a message that sat at the carrier overnight is
            // dated to the download and sorts above what came before it.
            val stored = messages.insertedMms.single()
            assertThat(stored.sentAt).isEqualTo(1_796_489_000_000L)
            assertThat(stored.receivedAt).isNotEqualTo(stored.sentAt)
        }

    @Test
    fun `the result intent is mutable, so the platform's own extras arrive`() {
        val result = MmsDownloadedReceiver.downloadedIntent(app, Message.UNKNOWN_SUBSCRIPTION, token)

        // `EXTRA_MMS_HTTP_STATUS` is a *fill-in* extra, and a fill-in on an
        // immutable `PendingIntent` is dropped without a word (ADR-0008). An
        // immutable one would turn every failed download into a bare code and
        // leave docs/08's "MMS never downloads" row with nothing to read.
        assertThat(shadowOf(result).isImmutable).isFalse()
    }

    @Test
    fun `two downloads are two result intents and not one`() {
        val sim = Message.UNKNOWN_SUBSCRIPTION
        val first = shadowOf(MmsDownloadedReceiver.downloadedIntent(app, sim, token)).savedIntent
        val second =
            shadowOf(MmsDownloadedReceiver.downloadedIntent(app, sim, MmsPduProvider.newToken())).savedIntent

        // `PendingIntent` identity is the request code plus `filterEquals`,
        // which **ignores extras**: two downloads told apart only by an extra
        // would be one `PendingIntent`, and the second `getBroadcast` would
        // hand back the first one's intent. Which is why the token is in the
        // data uri.
        assertThat(first.filterEquals(second)).isFalse()
    }

    @Test
    fun `a failed download that did write a whole message is still not stored`() =
        runTest {
            // A carrier can write the message and then report a failure, and
            // the bytes are perfectly readable. Storing them means overruling
            // the platform about its own transfer.
            write(MmsPdu.retrieveConf())

            deliver(FAILED)

            assertThat(messages.insertedMms).isEmpty()
            assertThat(notifier.shown).isEmpty()
        }

    @Test
    fun `a PDU of no bytes at all is not a message`() =
        runTest {
            // The file exists and holds nothing, which is what a fetch that
            // opened the destination and then failed leaves behind. Not the
            // same as no file: that one answers with an IOException.
            //
            // Refused by the codec rather than by a check here -- an emptiness
            // check in the receiver could not be told apart from it, which a
            // mutation showed.
            write(ByteArray(0))

            deliver(Activity.RESULT_OK)

            assertThat(messages.insertedMms).isEmpty()
        }

    @Test
    fun `another app's uri is not a download of ours`() =
        runTest {
            write(MmsPdu.retrieveConf())
            installHost()

            app.sendOrderedBroadcast(
                Intent(MmsDownloadedReceiver.ACTION_MMS_DOWNLOADED)
                    .setData("$SCHEME://mms-sent/-1/$token".toUri()),
                null,
                null,
                null,
                Activity.RESULT_OK,
                null,
                null,
            )
            ShadowLooper.idleMainLooper()
            testScheduler.advanceUntilIdle()

            // The scheme is this app's and the rest is not. A receiver that
            // read the path segments of whatever arrived would act on another
            // component's result.
            assertThat(messages.insertedMms).isEmpty()
        }

    @Test
    fun `a PDU the codec cannot read is not left in the cache`() =
        runTest {
            write(byteArrayOf(0x00, 0x01, 0x02))

            deliver(Activity.RESULT_OK)

            // The third path through the `finally`: the download worked, the
            // message did not, and what is left is somebody's message in the
            // clear in a cache directory (docs/04 §1).
            assertThat(pdu()).isNull()
        }

    @Test
    fun `a failed download stores nothing`() =
        runTest {
            // Nothing was written, which is what a failure looks like from here:
            // the platform reports a code and leaves no file behind.
            deliver(FAILED)

            assertThat(messages.insertedMms).isEmpty()
            assertThat(notifier.shown).isEmpty()
        }

    @Test
    fun `a download reported successful with nothing written stores nothing`() =
        runTest {
            deliver(Activity.RESULT_OK)

            assertThat(messages.insertedMms).isEmpty()
        }

    @Test
    fun `an unreadable PDU stores nothing rather than throwing`() =
        runTest {
            // A receiver that throws takes the receive path down, and a carrier
            // sending something the codec cannot read is an ordinary event.
            write(byteArrayOf(0x00, 0x01, 0x02))

            deliver(Activity.RESULT_OK)

            assertThat(messages.insertedMms).isEmpty()
        }

    @Test
    fun `a message naming no sender is refused rather than threaded on nobody`() =
        runTest {
            // `From` is optional in the spec, and a carrier leaves it out when
            // the network is to fill it in. With no address there is nothing to
            // ask for a thread with, and the message would land in a
            // conversation no screen can open.
            write(MmsPdu.retrieveConf(from = null))

            deliver(Activity.RESULT_OK)

            assertThat(messages.insertedMms).isEmpty()
        }

    @Test
    fun `the PDU is deleted once the message is stored`() =
        runTest {
            write(MmsPdu.retrieveConf())

            deliver(Activity.RESULT_OK)

            // A PDU is the whole of somebody's message -- body, photo and
            // sender -- sitting in the cache directory, and nothing reads it
            // twice.
            assertThat(pdu()).isNull()
        }

    @Test
    fun `the PDU is deleted even when the message could not be stored`() =
        runTest {
            messages.insertMmsFailure = IllegalStateException("provider refused")
            write(MmsPdu.retrieveConf())

            deliver(Activity.RESULT_OK)

            assertThat(messages.insertedMms).isEmpty()
            assertThat(pdu()).isNull()
        }

    @Test
    fun `a failed download leaves no half-written PDU behind`() =
        runTest {
            // A download can fail after writing something: a connection dropped
            // part way leaves bytes the codec will refuse, and leaving them
            // there leaves part of a message in the cache for good.
            write(byteArrayOf(0x8C.toByte(), 0x84.toByte()))

            deliver(FAILED)

            assertThat(pdu()).isNull()
        }

    @Test
    fun `a broadcast that does not name a download is ignored`() =
        runTest {
            write(MmsPdu.retrieveConf())
            installHost()

            // Nothing says which download it was, so there is no file to read
            // and no SIM to attribute it to.
            app.sendOrderedBroadcast(
                Intent(MmsDownloadedReceiver.ACTION_MMS_DOWNLOADED).setData("$SCHEME://mms-download".toUri()),
                null,
                null,
                null,
                Activity.RESULT_OK,
                null,
                null,
            )
            ShadowLooper.idleMainLooper()
            testScheduler.advanceUntilIdle()

            assertThat(messages.insertedMms).isEmpty()
        }

    @Test
    fun `a failed download is written on the row that stood for the message`() =
        runTest {
            // Nothing was written, so there is nothing to store -- and the row
            // is all the user has left. Marked, it can be offered again
            // (TC-MMS-03); unmarked, the message is gone without a word.
            deliver(FAILED, waitingId = WAITING_ROW)

            assertThat(messages.downloadFailures).containsExactly(WAITING_ROW)
            assertThat(messages.insertedMms).isEmpty()
        }

    @Test
    fun `a PDU the codec cannot read fails the row too`() =
        runTest {
            // The platform says the fetch worked and the bytes are not a
            // message. From the user's side that is the same outcome as a fetch
            // that did not work, and the row has to say so either way.
            write(byteArrayOf(0x8C.toByte(), 0x84.toByte(), 0x00))

            deliver(Activity.RESULT_OK, waitingId = WAITING_ROW)

            assertThat(messages.downloadFailures).containsExactly(WAITING_ROW)
        }

    @Test
    fun `a failed download with no row to mark changes nothing`() =
        runTest {
            // A push that named no sender is fetched without a row (1.5d-i), so
            // there is nothing to write a failure on and nothing to crash over.
            deliver(FAILED)

            assertThat(messages.downloadFailures).isEmpty()
            assertThat(messages.insertedMms).isEmpty()
        }

    @Test
    fun `a stored message retires the row that stood for it`() =
        runTest {
            write(MmsPdu.retrieveConf())

            deliver(Activity.RESULT_OK, waitingId = WAITING_ROW)

            assertThat(messages.replacedWaitingIds).containsExactly(WAITING_ROW)
            assertThat(messages.downloadFailures).isEmpty()
        }

    @Test
    fun `a message naming no sender is threaded on the one the push named`() =
        runTest {
            // The spec allows a retrieve-conf to leave `From` to the network.
            // The push that preceded it named the sender, and that row is where
            // the address comes from -- so this message is stored rather than
            // dropped, which is what 1.5c-iii could not do.
            messages.waitingSenders[WAITING_ROW] = "+919876500000"
            write(MmsPdu.retrieveConf(from = null))

            deliver(Activity.RESULT_OK, waitingId = WAITING_ROW)

            assertThat(messages.insertedMms.single().from).isNull()
            assertThat(notifier.shown).hasSize(1)
            assertThat(failures).isEmpty()
        }

    private fun write(pdu: ByteArray) {
        app.contentResolver.openOutputStream(pduUri())?.use { it.write(pdu) }
    }

    /** The bytes still in the cache, or null once they are gone. */
    private fun pdu(): ByteArray? =
        runCatching { app.contentResolver.openInputStream(pduUri())?.use { it.readBytes() } }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }

    private fun pduUri(): Uri = MmsPduProvider.uriFor(app, token)

    /**
     * The uri the platform answers on: the subscription, the token and -- since
     * step 1.5d-i -- the row that stands for the waiting message, where there is
     * one. A download asked for without a row has two segments, which is what
     * every test written before 1.5d-i sends.
     */
    private fun resultIntent(
        subscriptionId: Int,
        waitingId: Long? = null,
    ): Intent =
        Intent(MmsDownloadedReceiver.ACTION_MMS_DOWNLOADED)
            .setData(
                ("$SCHEME://mms-download/$subscriptionId/$token" + waitingId?.let { "/$it" }.orEmpty()).toUri(),
            )

    private companion object {
        const val SCHEME = "smsorganizer"
        const val SECOND_SIM = 2

        /** `SmsManager.MMS_ERROR_UNSPECIFIED`, which is what a failure usually is. */
        const val FAILED = 1

        /** The `_id` of a waiting row, as the result uri's third segment carries it. */
        const val WAITING_ROW = 42L
        val PHOTO = ByteArray(64) { index -> (index * 3).toByte() }
        val PERSONAL = Classification(Category.PERSONAL, Reason.DEFAULT, confidence = 1f)
    }
}
