package app.smsorganizer.core.data

import android.content.ContentUris
import android.content.Context
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.smsorganizer.core.model.IncomingMms
import app.smsorganizer.core.model.IncomingMmsPart
import app.smsorganizer.core.model.IncomingSms
import app.smsorganizer.core.model.MessageBox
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
 * The provider *write* path for a downloaded MMS (step 1.5c-ii).
 *
 * Writing one is three inserts and a thread lookup where an SMS is one insert
 * (docs/04 §2), and every interesting thing here is a decision the provider will
 * not make for us: which conversation the message belongs to, which column a
 * part's content goes in, and whether this download is one we already have. So
 * these go through a real `ContentResolver` with [FakeTelephonyProvider] standing
 * in for the provider, exactly as the read tests do -- a fake repository would be
 * asserting on our own idea of the schema. Every address, body and photo is
 * synthetic (CLAUDE.md).
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyMessageRepositoryMmsWritesTest {
    private lateinit var provider: FakeTelephonyProvider

    @Before
    fun registerTheProvider() {
        provider = FakeTelephonyProvider()
        // The only test class that needs this, because it is the only one that
        // writes a part's bytes: see `FakeTelephonyProvider.attachTo`.
        provider.attachTo(ApplicationProvider.getApplicationContext())
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Mms.CONTENT_URI.authority, provider)
    }

    @Test
    fun `a downloaded message is written to the inbox, unread and unseen`() =
        runTest {
            repository().insertIncomingMms(downloaded())

            val values = provider.inserts.first { it.first == Telephony.Mms.CONTENT_URI }.second
            assertThat(values.getAsInteger(Telephony.Mms.MESSAGE_BOX))
                .isEqualTo(Telephony.Mms.MESSAGE_BOX_INBOX)
            // Both, never one: `read` is what the list shows in bold, `seen` is
            // what suppresses the system's own unread badge (docs/04 §2).
            assertThat(values.getAsInteger(Telephony.Mms.READ)).isEqualTo(0)
            assertThat(values.getAsInteger(Telephony.Mms.SEEN)).isEqualTo(0)
            assertThat(values.getAsInteger(Telephony.Mms.SUBSCRIPTION_ID)).isEqualTo(2)
        }

    @Test
    fun `the date of a downloaded message is written in seconds`() =
        runTest {
            repository().insertIncomingMms(downloaded())

            // The one unit conversion on this path, and the reason TC-READ-05
            // exists: `content://mms.date` is seconds where `content://sms.date`
            // is milliseconds (docs/04 §2). Written raw, every MMS we store
            // would be dated 56000 years in the future.
            val values = provider.inserts.first { it.first == Telephony.Mms.CONTENT_URI }.second
            assertThat(values.getAsLong(Telephony.Mms.DATE)).isEqualTo(RECEIVED_AT / 1000)
            assertThat(values.getAsLong(Telephony.Mms.DATE_SENT)).isEqualTo(SENT_AT / 1000)
        }

    @Test
    fun `a downloaded message keeps what identifies it to the carrier`() =
        runTest {
            repository().insertIncomingMms(downloaded())

            val values = provider.inserts.first { it.first == Telephony.Mms.CONTENT_URI }.second
            assertThat(values.getAsString(Telephony.Mms.MESSAGE_ID)).isEqualTo("mid-1@mms.example")
            assertThat(values.getAsString(Telephony.Mms.TRANSACTION_ID)).isEqualTo("txn-1")
            assertThat(values.getAsString(Telephony.Mms.CONTENT_TYPE))
                .isEqualTo("application/vnd.wap.multipart.related")
            // 132 is M-Retrieve.conf. Without it the platform and every other
            // messaging app read the row as a message of unknown type.
            assertThat(values.getAsInteger(Telephony.Mms.MESSAGE_TYPE)).isEqualTo(132)
        }

    @Test
    fun `a subject is kept with the character set it is in`() =
        runTest {
            repository().insertIncomingMms(downloaded(subject = "नमस्ते"))

            val values = provider.inserts.first { it.first == Telephony.Mms.CONTENT_URI }.second
            assertThat(values.getAsString(Telephony.Mms.SUBJECT)).isEqualTo("नमस्ते")
            // 106 is UTF-8's IANA MIBenum. A subject stored without one is read
            // back by other apps in whatever they guess.
            assertThat(values.getAsInteger(Telephony.Mms.SUBJECT_CHARSET)).isEqualTo(106)
        }

    @Test
    fun `a message with no subject does not store an empty one`() =
        runTest {
            repository().insertIncomingMms(downloaded(subject = null))

            val values = provider.inserts.first { it.first == Telephony.Mms.CONTENT_URI }.second
            assertThat(values.containsKey(Telephony.Mms.SUBJECT)).isFalse()
            assertThat(values.containsKey(Telephony.Mms.SUBJECT_CHARSET)).isFalse()
        }

    @Test
    fun `a one-to-one message is threaded on the sender alone`() =
        runTest {
            repository().insertIncomingMms(downloaded(to = listOf("+919000000000")))

            // The recipient list of a one-to-one message is this phone and
            // nobody else, and this phone's own number is never read (NFR-1).
            // Threading on the pair would put a photo from a number the user has
            // texted for years into a conversation of its own.
            assertThat(provider.threadIdRequests).containsExactly(listOf("+919876500000"))
        }

    @Test
    fun `a photo from a number the user has texted lands in that conversation`() =
        runTest {
            val repository = repository()
            val sms = repository.insertIncoming(arrivedSms())

            val stored = repository.insertIncomingMms(downloaded())

            assertThat(stored.message.threadId).isEqualTo(sms.message.threadId)
        }

    @Test
    fun `a group message is threaded on everyone it names`() =
        runTest {
            repository().insertIncomingMms(downloaded(to = listOf("+919000000000", "+919111111111")))

            // More than one recipient means the others are people, not this
            // phone, so they are part of what makes the conversation. This
            // phone's own number is in there too and cannot be told apart
            // without reading it, which is the known limit docs/06 1.5c-ii
            // records.
            assertThat(provider.threadIdRequests.single())
                .containsExactly("+919876500000", "+919000000000", "+919111111111")
        }

    @Test
    fun `the sender and every recipient are written to the address table`() =
        runTest {
            repository().insertIncomingMms(downloaded(to = listOf("+919000000000", "+919111111111")))

            val rows = provider.mmsAddresses.map { it[Telephony.Mms.Addr.ADDRESS] to it[Telephony.Mms.Addr.TYPE] }
            // 137 from, 151 to (docs/04 §2). Which one is "the other party"
            // depends on the direction, and the read path decides that from
            // these types.
            assertThat(rows).containsExactly(
                "+919876500000" to 137,
                "+919000000000" to 151,
                "+919111111111" to 151,
            )
        }

    @Test
    fun `a text part is stored as text and not as a file`() =
        runTest {
            repository().insertIncomingMms(downloaded())

            val part = provider.mmsParts.single { it[Telephony.Mms.Part.CONTENT_TYPE] == "text/plain" }
            assertThat(part[Telephony.Mms.Part.TEXT]).isEqualTo("look at this")
            assertThat(provider.partData(part[Telephony.Mms.Part._ID] as Long)).isNull()
            // 106 is UTF-8, for the reason the subject carries one.
            assertThat(part[Telephony.Mms.Part.CHARSET]).isEqualTo(106)
        }

    @Test
    fun `an image part's bytes are written through its own uri`() =
        runTest {
            repository().insertIncomingMms(downloaded())

            val part = provider.mmsParts.single { it[Telephony.Mms.Part.CONTENT_TYPE] == "image/jpeg" }
            // The bytes, not a path: `_data` is inside the provider's own
            // storage and only the provider may put anything there (docs/04 §2).
            assertThat(provider.partData(part[Telephony.Mms.Part._ID] as Long)).isEqualTo(PHOTO)
            assertThat(part[Telephony.Mms.Part.TEXT]).isNull()
        }

    @Test
    fun `a part keeps what it is called and what refers to it`() =
        runTest {
            repository().insertIncomingMms(downloaded())

            val part = provider.mmsParts.single { it[Telephony.Mms.Part.CONTENT_TYPE] == "image/jpeg" }
            // `cl` is what the read path hands back as the attachment's name,
            // and `cid` is what the SMIL layout refers to the part by.
            assertThat(part[Telephony.Mms.Part.CONTENT_LOCATION]).isEqualTo("photo.jpg")
            assertThat(part[Telephony.Mms.Part.NAME]).isEqualTo("photo.jpg")
            assertThat(part[Telephony.Mms.Part.CONTENT_ID]).isEqualTo("<photo>")
            assertThat(part[Telephony.Mms.Part.MSG_ID]).isEqualTo(provider.mmsMessages.single()["_id"])
        }

    @Test
    fun `the layout part is sequenced before the slides`() =
        runTest {
            repository().insertIncomingMms(downloaded())

            val sequences =
                provider.mmsParts.associate {
                    it[Telephony.Mms.Part.CONTENT_TYPE] to it[Telephony.Mms.Part.SEQ]
                }
            // -1 for the SMIL document and 0 upwards for the slides, which is
            // what every other messaging app writes and reads.
            assertThat(sequences["application/smil"]).isEqualTo(-1)
            assertThat(sequences["text/plain"]).isEqualTo(0)
            assertThat(sequences["image/jpeg"]).isEqualTo(1)
        }

    @Test
    fun `a redelivered download finds the message already stored`() =
        runTest {
            val repository = repository()
            val first = repository.insertIncomingMms(downloaded())

            val second = repository.insertIncomingMms(downloaded())

            // Android redelivers the download result if the receiver dies before
            // finishing, and the carrier's own Message-ID is the one field that
            // says it is the same message (docs/02 §4.1).
            assertThat(second.isNew).isFalse()
            assertThat(second.message.id).isEqualTo(first.message.id)
            assertThat(provider.mmsMessages).hasSize(1)
        }

    @Test
    fun `two downloads the carrier numbered differently are two messages`() =
        runTest {
            val repository = repository()
            repository.insertIncomingMms(downloaded(messageId = "mid-1@mms.example"))

            val second = repository.insertIncomingMms(downloaded(messageId = "mid-2@mms.example"))

            assertThat(second.isNew).isTrue()
            assertThat(provider.mmsMessages).hasSize(2)
        }

    @Test
    fun `a message the carrier did not number is stored rather than dropped`() =
        runTest {
            val repository = repository()
            repository.insertIncomingMms(downloaded(messageId = null))

            val second = repository.insertIncomingMms(downloaded(messageId = null))

            // There is nothing to match on, so both are stored. Showing a photo
            // twice is a far smaller failure than deciding two different
            // messages are the same one because neither carried an id.
            assertThat(second.isNew).isTrue()
            assertThat(provider.mmsMessages).hasSize(2)
        }

    @Test
    fun `the stored message comes back with what the provider assigned`() =
        runTest {
            val stored = repository().insertIncomingMms(downloaded())

            assertThat(stored.isNew).isTrue()
            assertThat(stored.message.id).isEqualTo(provider.mmsMessages.single()["_id"])
            assertThat(stored.message.kind).isEqualTo(MessageKind.MMS)
            assertThat(stored.message.box).isEqualTo(MessageBox.INBOX)
            assertThat(stored.message.isRead).isFalse()
            assertThat(stored.message.address).isEqualTo("+919876500000")
            assertThat(stored.message.body).isEqualTo("look at this")
            // Milliseconds again on the way back out, whatever the column holds.
            assertThat(stored.message.timestamp).isEqualTo(RECEIVED_AT / 1000 * 1000)
        }

    @Test
    fun `a photo written in is a photo read back out`() =
        runTest {
            val repository = repository()
            val stored = repository.insertIncomingMms(downloaded())

            repository.observeMessages(stored.message.threadId).test {
                val message = awaitItem().single()

                // The whole point of the step, end to end: what the parser gave
                // us is in the provider, and the conversation screen can read it.
                val attachment = message.attachments.single()
                assertThat(attachment.contentType).isEqualTo("image/jpeg")
                assertThat(attachment.isImage).isTrue()
                assertThat(message.body).isEqualTo("look at this")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `the layout part is not read back as words or as an attachment`() =
        runTest {
            val repository = repository()
            val stored = repository.insertIncomingMms(downloaded())

            repository.observeMessages(stored.message.threadId).test {
                val message = awaitItem().single()

                // Stored, because it is part of the message, and dropped on the
                // way back out, because it is markup (docs/04 §2, step 1.5a).
                assertThat(provider.mmsParts.map { it[Telephony.Mms.Part.CONTENT_TYPE] })
                    .contains("application/smil")
                assertThat(message.body).doesNotContain("smil")
                assertThat(message.attachments).hasSize(1)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a provider that refuses the message is reported, not papered over`() =
        runTest {
            provider.refuseInserts = true

            val failure = runCatching { repository().insertIncomingMms(downloaded()) }.exceptionOrNull()

            // A fabricated id would be a lie the notification then acts on. The
            // receiver logs this and finishes: the message is lost either way.
            assertThat(failure).isInstanceOf(IllegalStateException::class.java)
        }

    @Test
    fun `an attachment's uri addresses the part the provider created`() =
        runTest {
            val repository = repository()
            val stored = repository.insertIncomingMms(downloaded())

            repository.observeMessages(stored.message.threadId).test {
                val attachment = awaitItem().single().attachments.single()

                val partId = provider.mmsParts.single { it[Telephony.Mms.Part.CONTENT_TYPE] == "image/jpeg" }
                assertThat(attachment.uri)
                    .isEqualTo(
                        ContentUris
                            .withAppendedId(
                                Telephony.Mms.CONTENT_URI
                                    .buildUpon()
                                    .appendPath("part")
                                    .build(),
                                partId[Telephony.Mms.Part._ID] as Long,
                            ).toString(),
                    )
                cancelAndIgnoreRemainingEvents()
            }
        }

    private fun TestScope.repository() =
        TelephonyMessageRepository(
            ApplicationProvider.getApplicationContext<Context>(),
            StandardTestDispatcher(testScheduler),
        )

    private fun arrivedSms() =
        IncomingSms(
            address = "+919876500000",
            body = "sent you a photo",
            sentAt = SENT_AT,
            receivedAt = RECEIVED_AT,
        )

    private fun downloaded(
        from: String = "+919876500000",
        to: List<String> = listOf("+919000000000"),
        subject: String? = null,
        messageId: String? = "mid-1@mms.example",
        parts: List<IncomingMmsPart> = listOf(layoutPart(), textPart("look at this"), imagePart()),
    ) = IncomingMms(
        from = from,
        to = to,
        subject = subject,
        parts = parts,
        sentAt = SENT_AT,
        receivedAt = RECEIVED_AT,
        messageId = messageId,
        transactionId = "txn-1",
        bodyContentType = "application/vnd.wap.multipart.related",
        subscriptionId = 2,
    )

    private fun layoutPart() =
        IncomingMmsPart(
            contentType = "application/smil",
            name = "smil.xml",
            contentId = "<smil>",
            text = "<smil/>",
            data = "<smil/>".toByteArray(),
        )

    private fun textPart(text: String) =
        IncomingMmsPart(
            contentType = "text/plain",
            name = null,
            contentId = "<text_0>",
            text = text,
            data = text.toByteArray(),
        )

    private fun imagePart() =
        IncomingMmsPart(
            contentType = "image/jpeg",
            name = "photo.jpg",
            contentId = "<photo>",
            text = null,
            data = PHOTO,
        )

    private companion object {
        const val RECEIVED_AT = 1_796_490_000_123L
        const val SENT_AT = RECEIVED_AT - 60_000L

        /** Not a real JPEG, and not a real photo: three bytes with a shape. */
        val PHOTO = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x42)
    }
}
