package app.smsorganizer.core.data

import android.content.Context
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.domain.PartRead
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
 * What a backup reads out of the MMS tables (step 2.7d, ADR-0028), through a real `ContentResolver` and real cursors:
 * the fields an SMS-shaped message does not carry, the seconds-to-milliseconds conversion, the waiting notifications
 * that are not messages, and a part's bytes read **only up to the bound**.
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyMessageRepositoryMmsExportTest {
    private lateinit var provider: FakeTelephonyProvider

    @Before
    fun seedTheProvider() {
        provider = FakeTelephonyProvider()
        provider.attachTo(ApplicationProvider.getApplicationContext())
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Mms.CONTENT_URI.authority, provider)
    }

    private fun message(
        id: Long,
        type: Int = 132,
    ) = mapOf<String, Any?>(
        Telephony.Mms._ID to id,
        Telephony.Mms.DATE to 1_764_000_000L + id,
        Telephony.Mms.DATE_SENT to 1_763_999_990L,
        Telephony.Mms.MESSAGE_BOX to 1,
        Telephony.Mms.READ to 1,
        Telephony.Mms.SEEN to 1,
        Telephony.Mms.SUBSCRIPTION_ID to 3,
        Telephony.Mms.MESSAGE_TYPE to type,
        Telephony.Mms.MESSAGE_ID to "carrier-$id",
        Telephony.Mms.CONTENT_TYPE to "application/vnd.wap.multipart.related",
        Telephony.Mms.SUBJECT to "subject $id",
    )

    private fun part(
        id: Long,
        messageId: Long,
        sequence: Int,
        type: String,
        text: String? = null,
    ) = mapOf<String, Any?>(
        Telephony.Mms.Part._ID to id,
        Telephony.Mms.Part.MSG_ID to messageId,
        Telephony.Mms.Part.SEQ to sequence,
        Telephony.Mms.Part.CONTENT_TYPE to type,
        Telephony.Mms.Part.NAME to "name$id",
        Telephony.Mms.Part.CONTENT_LOCATION to "cl$id",
        Telephony.Mms.Part.CONTENT_ID to "<cid$id>",
        Telephony.Mms.Part.CHARSET to 106,
        Telephony.Mms.Part.TEXT to text,
    )

    private fun address(
        messageId: Long,
        address: String,
        type: Int,
    ) = mapOf<String, Any?>(
        Telephony.Mms.Addr.MSG_ID to messageId,
        Telephony.Mms.Addr.ADDRESS to address,
        Telephony.Mms.Addr.TYPE to type,
        Telephony.Mms.Addr.CHARSET to 106,
    )

    private fun TestScope.repository() =
        TelephonyMessageRepository(
            ApplicationProvider.getApplicationContext<Context>(),
            StandardTestDispatcher(testScheduler),
        )

    @Test
    fun `a message comes back with the carrier's id, subject, dates in milliseconds and read state`() =
        runTest {
            provider.mmsMessages = listOf(message(1))

            val mms = repository().exportableMmsPage(0, 10).single()

            assertThat(mms.messageId).isEqualTo("carrier-1")
            assertThat(mms.subject).isEqualTo("subject 1")
            assertThat(mms.date).isEqualTo(1_764_000_001_000L)
            assertThat(mms.dateSent).isEqualTo(1_763_999_990_000L)
            assertThat(mms.box).isEqualTo(1)
            assertThat(mms.messageType).isEqualTo(132)
            assertThat(mms.isRead).isTrue()
            assertThat(mms.isSeen).isTrue()
            assertThat(mms.subscriptionId).isEqualTo(3)
            assertThat(mms.contentType).isEqualTo("application/vnd.wap.multipart.related")
        }

    @Test
    fun `a carrier id that is empty is no id at all`() =
        runTest {
            provider.mmsMessages =
                listOf(message(1) + (Telephony.Mms.MESSAGE_ID to ""), message(2) + (Telephony.Mms.MESSAGE_ID to "  "))

            val page = repository().exportableMmsPage(0, 10)

            assertThat(page.map { it.messageId }).containsExactly(null, null)
        }

    @Test
    fun `a waiting notification is not a message`() =
        runTest {
            provider.mmsMessages = listOf(message(1), message(2, type = 130), message(3))

            val page = repository().exportableMmsPage(0, 10)

            assertThat(page.map { it.id }).containsExactly(1L, 3L).inOrder()
        }

    @Test
    fun `a page starts after the id it is given and stops at its limit`() =
        runTest {
            provider.mmsMessages = (1L..5L).map { message(it) }

            val page = repository().exportableMmsPage(afterId = 1, limit = 2)

            assertThat(page.map { it.id }).containsExactly(2L, 3L).inOrder()
        }

    @Test
    fun `parts come back in sequence order with their names and text, and no bytes`() =
        runTest {
            provider.mmsMessages = listOf(message(1))
            provider.mmsParts =
                listOf(
                    part(12, 1, 1, "image/jpeg"),
                    part(11, 1, 0, "text/plain", text = "caption"),
                    part(13, 2, 0, "text/plain", text = "another message's"),
                )

            val parts = repository().exportableMmsPage(0, 10).single().parts

            assertThat(parts.map { it.id }).containsExactly(11L, 12L).inOrder()
            assertThat(parts[0].text).isEqualTo("caption")
            assertThat(parts[1].text).isNull()
            assertThat(parts[1].name).isEqualTo("name12")
            assertThat(parts[1].contentId).isEqualTo("<cid12>")
            assertThat(parts[1].contentLocation).isEqualTo("cl12")
            assertThat(parts[1].charset).isEqualTo(106)
        }

    /**
     * ADR-0031: the conversation screen no longer lists the RCS bot message part as an attachment, but a backup is
     * faithful to the
     * provider, so it still carries it. The exclusion is a screen decision and not an export one.
     */
    @Test
    fun `the RCS bot message part is still exported though a screen no longer lists it`() =
        runTest {
            provider.mmsMessages = listOf(message(1))
            provider.mmsParts =
                listOf(
                    part(11, 1, 0, "application/vnd.gsma.botmessage.v1.0+json", text = """{"card":"synthetic"}"""),
                    part(12, 1, 1, "image/jpeg"),
                )

            val parts = repository().exportableMmsPage(0, 10).single().parts

            assertThat(parts.map { it.contentType })
                .containsExactly("application/vnd.gsma.botmessage.v1.0+json", "image/jpeg")
                .inOrder()
        }

    @Test
    fun `every address comes back with its type`() =
        runTest {
            provider.mmsMessages = listOf(message(1), message(2))
            provider.mmsAddresses =
                listOf(
                    address(1, "+919876500000", 137),
                    address(1, "+919876500001", 151),
                    address(2, "+919876500009", 137),
                )

            val addresses = repository().exportableMmsPage(0, 10).first().addresses

            assertThat(addresses)
                .containsExactly(MmsAddress("+919876500000", 137, 106), MmsAddress("+919876500001", 151, 106))
                .inOrder()
        }

    @Test
    fun `downloaded and waiting messages are counted apart`() =
        runTest {
            provider.mmsMessages =
                listOf(message(1), message(2, type = 130), message(3), message(4), message(5, type = 128))

            val counts = repository().countMms()

            // Unequal on purpose: two numbers that happen to match would pass if the two were swapped.
            assertThat(counts.downloaded).isEqualTo(4)
            assertThat(counts.waiting).isEqualTo(1)
        }

    // ---- a part's bytes ----

    private fun TestScope.writePart(
        id: Long,
        bytes: ByteArray,
    ) {
        val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
        resolver
            .openOutputStream(android.net.Uri.parse("content://mms/part/$id"))!!
            .use { it.write(bytes) }
    }

    @Test
    fun `a part's bytes are read whole when they fit`() =
        runTest {
            val bytes = ByteArray(20_000) { (it % 251).toByte() }
            writePart(5, bytes)

            val read = repository().readPart(5, maxBytes = 20_000)

            assertThat((read as PartRead.Bytes).data).isEqualTo(bytes)
        }

    @Test
    fun `a part one byte over the bound is too large, and one at the bound is not`() =
        runTest {
            writePart(5, ByteArray(100))

            assertThat(repository().readPart(5, maxBytes = 99)).isEqualTo(PartRead.TooLarge)
            assertThat(repository().readPart(5, maxBytes = 100)).isInstanceOf(PartRead.Bytes::class.java)
        }
}
