package app.smsorganizer.core.data

import android.content.Context
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.model.ImportedMms
import app.smsorganizer.core.model.ImportedPart
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MmsAddress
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
 * Writing a picture or group message from a backup (step 2.7d, ADR-0028), through a real `ContentResolver` and the fake
 * provider: the row in the units the provider uses, the parts and their bytes, the addresses, the thread it is put in,
 * and **a message that fails half-way is removed, not left half there**. Everything synthetic (CLAUDE.md).
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyMessageRepositoryMmsImportTest {
    private lateinit var provider: FakeTelephonyProvider

    @Before
    fun registerTheProvider() {
        provider = FakeTelephonyProvider()
        provider.attachTo(ApplicationProvider.getApplicationContext())
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Mms.CONTENT_URI.authority, provider)
    }

    private fun TestScope.repository() =
        TelephonyMessageRepository(
            ApplicationProvider.getApplicationContext<Context>(),
            StandardTestDispatcher(testScheduler),
        )

    private val photo = ByteArray(3_000) { (it % 251).toByte() }

    private fun text(
        sequence: Int,
        words: String,
        type: String = "text/plain",
    ) = ImportedPart(sequence, type, "t.txt", null, "<t>", 0, words, null, false)

    private fun image(
        sequence: Int,
        data: ByteArray? = photo,
        omitted: Boolean = false,
        name: String = "p.jpg",
    ) = ImportedPart(sequence, "image/jpeg", name, name, "<p>", 0, null, data, omitted)

    @Suppress("LongParameterList")
    private fun picture(
        box: Int = 1,
        addresses: List<MmsAddress> =
            listOf(MmsAddress("+919876500000", 137, 106), MmsAddress("+919876500001", 151, 106)),
        parts: List<ImportedPart> = listOf(text(-1, "<smil/>", "application/smil"), text(0, "a caption"), image(1)),
        dateSent: Long? = 1_700_000_000_000L - 5_000L,
    ) = ImportedMms(
        date = 1_700_000_000_900L,
        dateSent = dateSent,
        box = box,
        messageId = "m-1",
        contentType = "application/vnd.wap.multipart.related",
        messageType = if (box == 1) 132 else 128,
        isRead = false,
        isSeen = true,
        subscriptionId = 3,
        subject = "trip",
        addresses = addresses,
        parts = parts,
    )

    private fun row() = provider.inserts.first { it.first == Telephony.Mms.CONTENT_URI }.second

    @Test
    fun `the row keeps its box, read state, ids and sim, with the dates in seconds`() =
        runTest {
            repository().importMms(picture())

            val values = row()
            assertThat(values.getAsInteger(Telephony.Mms.MESSAGE_BOX)).isEqualTo(1)
            assertThat(values.getAsInteger(Telephony.Mms.READ)).isEqualTo(0)
            assertThat(values.getAsInteger(Telephony.Mms.SEEN)).isEqualTo(1)
            assertThat(values.getAsInteger(Telephony.Mms.SUBSCRIPTION_ID)).isEqualTo(3)
            assertThat(values.getAsInteger(Telephony.Mms.MESSAGE_TYPE)).isEqualTo(132)
            assertThat(values.getAsString(Telephony.Mms.MESSAGE_ID)).isEqualTo("m-1")
            assertThat(
                values.getAsString(Telephony.Mms.CONTENT_TYPE),
            ).isEqualTo("application/vnd.wap.multipart.related")
            assertThat(values.getAsString(Telephony.Mms.SUBJECT)).isEqualTo("trip")
            assertThat(values.getAsLong(Telephony.Mms.DATE)).isEqualTo(1_700_000_000L)
            assertThat(values.getAsLong(Telephony.Mms.DATE_SENT)).isEqualTo(1_699_999_995L)
        }

    @Test
    fun `a message with no sent date writes zero, and no subject writes none`() =
        runTest {
            val noSubject =
                picture(dateSent = null).let {
                    ImportedMms(
                        it.date,
                        null,
                        it.box,
                        it.messageId,
                        it.contentType,
                        it.messageType,
                        it.isRead,
                        it.isSeen,
                        it.subscriptionId,
                        null,
                        it.addresses,
                        it.parts,
                    )
                }

            repository().importMms(noSubject)

            assertThat(row().getAsLong(Telephony.Mms.DATE_SENT)).isEqualTo(0L)
            assertThat(row().containsKey(Telephony.Mms.SUBJECT)).isFalse()
        }

    @Test
    fun `a sent message keeps its box and is a send request`() =
        runTest {
            repository().importMms(picture(box = 2))

            assertThat(row().getAsInteger(Telephony.Mms.MESSAGE_BOX)).isEqualTo(2)
            assertThat(row().getAsInteger(Telephony.Mms.MESSAGE_TYPE)).isEqualTo(128)
        }

    @Test
    fun `a received one-to-one message is threaded on its sender alone`() =
        runTest {
            repository().importMms(picture())

            assertThat(provider.threadIdRequests.single()).containsExactly("+919876500000")
        }

    @Test
    fun `a received group message is threaded on everyone it names`() =
        runTest {
            val group =
                listOf(
                    MmsAddress("+919876500000", 137, 106),
                    MmsAddress("+919876500001", 151, 106),
                    MmsAddress("+919876500002", 151, 106),
                )

            repository().importMms(picture(addresses = group))

            assertThat(provider.threadIdRequests.single())
                .containsExactly("+919876500000", "+919876500001", "+919876500002")
        }

    @Test
    fun `a sent message is threaded on its recipients`() =
        runTest {
            val sent = listOf(MmsAddress("+919876500001", 151, 106), MmsAddress("+919876500002", 151, 106))

            repository().importMms(picture(box = 2, addresses = sent))

            assertThat(provider.threadIdRequests.single()).containsExactly("+919876500001", "+919876500002")
        }

    @Test
    fun `the platform's own sender token is never a recipient`() =
        runTest {
            val odd = listOf(MmsAddress("insert-address-token", 137, 106), MmsAddress("+919876500001", 151, 106))

            repository().importMms(picture(box = 2, addresses = odd))

            assertThat(provider.threadIdRequests.single()).containsExactly("+919876500001")
        }

    @Test
    fun `every part is written with its sequence and text, and a photo's bytes through the file`() =
        runTest {
            repository().importMms(picture())

            val parts = provider.mmsParts
            assertThat(parts.map { it[Telephony.Mms.Part.SEQ] }).containsExactly(-1, 0, 1).inOrder()
            assertThat(parts[1][Telephony.Mms.Part.TEXT]).isEqualTo("a caption")
            // Words are stored as UTF-8 whatever the file said; a photo keeps the character set it came with.
            assertThat(parts[1][Telephony.Mms.Part.CHARSET]).isEqualTo(106)
            assertThat(parts[2][Telephony.Mms.Part.CHARSET]).isEqualTo(0)
            assertThat(parts[2][Telephony.Mms.Part.CONTENT_TYPE]).isEqualTo("image/jpeg")
            assertThat(parts[2][Telephony.Mms.Part.NAME]).isEqualTo("p.jpg")
            assertThat(parts[2][Telephony.Mms.Part.CONTENT_ID]).isEqualTo("<p>")
            assertThat(provider.partData(parts[2][Telephony.Mms.Part._ID] as Long)).isEqualTo(photo)
            assertThat(provider.partData(parts[1][Telephony.Mms.Part._ID] as Long)).isNull()
        }

    /** With no recipient named, the people are all there is; the platform's own stand-in for "me" is not one. */
    @Test
    fun `a message with only sender-typed addresses is threaded on the real ones, never the token`() =
        runTest {
            val odd = listOf(MmsAddress("insert-address-token", 137, 106), MmsAddress("+919876500001", 137, 106))

            repository().importMms(picture(box = 2, addresses = odd))

            assertThat(provider.threadIdRequests.single()).containsExactly("+919876500001")
        }

    @Test
    fun `every address is written with its type`() =
        runTest {
            repository().importMms(picture())

            assertThat(provider.mmsAddresses.map { it[Telephony.Mms.Addr.ADDRESS] to it[Telephony.Mms.Addr.TYPE] })
                .containsExactly("+919876500000" to 137, "+919876500001" to 151)
        }

    @Test
    fun `an attachment the backup left out is a line of text in its place, and no file`() =
        runTest {
            val left =
                picture(parts = listOf(text(0, "a caption"), image(1, data = null, omitted = true, name = "v.mp4")))

            repository().importMms(left)

            val texts = provider.mmsParts.mapNotNull { it[Telephony.Mms.Part.TEXT] as? String }
            assertThat(texts).containsExactly("a caption", "[An attachment was not included in the backup: v.mp4]")
            assertThat(provider.mmsParts.count { it[Telephony.Mms.Part.CONTENT_TYPE] == "image/jpeg" }).isEqualTo(1)
        }

    @Test
    fun `what comes back is the message, a picture message with its words and attachment`() =
        runTest {
            val stored = repository().importMms(picture())!!

            assertThat(stored.kind).isEqualTo(MessageKind.MMS)
            assertThat(stored.body).isEqualTo("a caption")
            assertThat(stored.attachments.map { it.contentType }).containsExactly("image/jpeg")
        }

    @Test
    fun `a provider that refuses the row gives null and writes nothing else`() =
        runTest {
            provider.refuseInserts = true

            val stored = repository().importMms(picture())

            assertThat(stored).isNull()
            assertThat(provider.mmsParts).isEmpty()
        }

    /** A half message would match its own carrier id on the next run and stay half for ever. */
    @Test
    fun `a message that fails part-way is removed again, and the failure is raised`() =
        runTest {
            provider.failPartInserts = true

            val failure = runCatching { repository().importMms(picture()) }.exceptionOrNull()

            assertThat(failure).isInstanceOf(IllegalStateException::class.java)

            assertThat(provider.mmsMessages).isEmpty()
            assertThat(provider.deletes.any { it.uri.authority == "mms" }).isTrue()
        }
}
