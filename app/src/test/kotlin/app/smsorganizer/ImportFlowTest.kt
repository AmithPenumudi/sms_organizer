package app.smsorganizer

import app.smsorganizer.core.data.SmsBackupXmlReader
import app.smsorganizer.core.data.SmsBackupXmlWriterFactory
import app.smsorganizer.core.domain.BackupDestination
import app.smsorganizer.core.domain.BackupSource
import app.smsorganizer.core.domain.DefaultSmsAppRepository
import app.smsorganizer.core.domain.ExportMessages
import app.smsorganizer.core.domain.ImportMessages
import app.smsorganizer.core.domain.ImportResult
import app.smsorganizer.core.domain.MessageLabeller
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.ExportableMms
import app.smsorganizer.core.model.ExportablePart
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MmsAddress
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.time.ZoneId

/**
 * TC-BAK-01, 02, 05 and 06 (FR-B1, FR-B2, step 2.7b) through the **real** export, the **real** XML writer and
 * reader and the **real** use case: ten thousand synthetic messages exported from one phone arrive on an empty
 * one, a second import adds nothing, and a refused role or a damaged file leaves the phone as it was.
 */
@RunWith(RobolectricTestRunner::class)
class ImportFlowTest {
    private val source = FakeMessageRepository()
    private val target = FakeMessageRepository()
    private val labels = FakeLabelRepository()
    private var isDefault = true
    private val failures = mutableListOf<String>()

    private val defaultApp =
        object : DefaultSmsAppRepository {
            override fun isDefaultSmsApp() = isDefault

            override fun observeIsDefaultSmsApp(): Flow<Boolean> = flowOf(isDefault)

            override fun isSmsRoleAvailable() = true
        }

    private fun sms(id: Long) =
        Message(
            id = id,
            threadId = 1 + id % 50,
            address = "+9198765${(10_000 + id % 90_000)}",
            body = "synthetic message number $id, with <markup> & \"quotes\"\nand a second line 🎂",
            timestamp = 1_700_000_000_000L + id * 1_000,
            box = if (id % 3 == 0L) MessageBox.SENT else MessageBox.INBOX,
            isRead = id % 7 != 0L,
        )

    private fun exported(count: Long): ByteArray {
        source.pageable += (1L..count).map { sms(it) }
        val out = ByteArrayOutputStream()
        val destination =
            object : BackupDestination {
                override fun open(): OutputStream = out

                override suspend fun discard() = Unit
            }
        runBlocking {
            ExportMessages(
                source,
                SmsBackupXmlWriterFactory { ZoneId.of("UTC") },
                { 0L },
            ) { _, f -> throw f }(destination)
        }
        return out.toByteArray()
    }

    private fun importer() =
        ImportMessages(
            defaultSmsApp = defaultApp,
            reader = SmsBackupXmlReader(),
            messages = target,
            labels = labels,
            organised = FakeConversationMetaRepository(),
            blockedSenders = FakeBlockedSenderRepository(),
            newLabeller = {
                MessageLabeller(
                    FakeContactRepository(),
                    { Classification(Category.PERSONAL, Reason.CONTACT, 1f) },
                    labels,
                    { 0L },
                ) { _, f -> throw f }
            },
            reportFailure = { stage, _ -> failures += stage },
        )

    private fun fileOf(bytes: ByteArray) = BackupSource { ByteArrayInputStream(bytes) }

    @Test
    fun `ten thousand messages exported from one phone arrive on another, and a second import adds nothing`() =
        runBlocking<Unit> {
            val file = fileOf(exported(10_000))

            val first = importer()(file)
            val second = importer()(file)

            assertThat(first).isEqualTo(ImportResult.Done(10_000, 0, RECEIVED, 0, 0))
            assertThat(target.pageable).hasSize(10_000)
            assertThat(target.pageable.map { it.body }).containsExactlyElementsIn(source.pageable.map { it.body })
            assertThat(target.pageable.map { it.box }).containsExactlyElementsIn(source.pageable.map { it.box })
            assertThat(second).isEqualTo(ImportResult.Done(0, 10_000, 0, 0, 0))
            assertThat(target.pageable).hasSize(10_000)
            // Only what the phone received is labelled: a sent message has no sender to classify.
            assertThat(labels.saved).hasSize(RECEIVED)
        }

    private fun groupPhoto(
        id: Long,
        messageId: String?,
    ) = ExportableMms(
        id = id,
        date = 1_700_000_000_000L + id * 1_000,
        dateSent = null,
        box = 1,
        messageId = messageId,
        contentType = "application/vnd.wap.multipart.related",
        messageType = 132,
        isRead = true,
        isSeen = true,
        subscriptionId = 1,
        subject = "trip",
        addresses =
            listOf(
                MmsAddress("+919876500000", 137, 106),
                MmsAddress("+919876500001", 151, 106),
                MmsAddress("+919876500002", 151, 106),
            ),
        parts =
            listOf(
                ExportablePart(id * 10, 0, "text/plain", null, null, null, 106, "caption <&> $id"),
                ExportablePart(id * 10 + 1, 1, "image/jpeg", "p$id.jpg", null, "<p$id>", 0, null),
                ExportablePart(id * 10 + 2, 2, "video/mp4", "big$id.mp4", null, null, 0, null),
            ),
    )

    /** Pictures through the real writer and reader (step 2.7d): bytes, people, words, and a part left out. */
    @Test
    fun `picture messages arrive on another phone with their bytes, and a second import adds nothing`() =
        runBlocking<Unit> {
            val photos = (1L..30L).associateWith { id -> ByteArray(50_000) { (it * id % 251).toByte() } }
            source.exportableMms += (1L..30L).map { groupPhoto(it, if (it % 2 == 0L) "m-$it" else null) }
            photos.forEach { (id, bytes) ->
                source.partBytes[id * 10 + 1] = bytes
                source.partBytes[id * 10 + 2] = ByteArray(ExportMessages.MAX_PART_BYTES + 1)
            }
            val file = fileOf(exportPictures())

            val first = importer()(file) as ImportResult.Done
            val second = importer()(file) as ImportResult.Done

            assertThat(first.mmsImported).isEqualTo(30)
            assertThat(first.partsOmitted).isEqualTo(30)
            assertThat(first.labelled).isEqualTo(30)
            assertThat(target.importedMms).hasSize(30)
            val one = target.importedMms.first { it.parts.any { part -> part.text == "caption <&> 7" } }
            assertThat(
                one.addresses.map { it.address },
            ).containsExactly("+919876500000", "+919876500001", "+919876500002")
            assertThat(one.subject).isEqualTo("trip")
            assertThat(one.parts.first { it.contentType == "image/jpeg" }.data).isEqualTo(photos.getValue(7))
            assertThat(one.parts.first { it.contentType == "video/mp4" }.omitted).isTrue()
            assertThat(second.mmsImported).isEqualTo(0)
            assertThat(second.duplicates).isEqualTo(30)
            assertThat(target.importedMms).hasSize(30)
        }

    private fun exportPictures(): ByteArray {
        val out = ByteArrayOutputStream()
        val destination =
            object : BackupDestination {
                override fun open(): OutputStream = out

                override suspend fun discard() = Unit
            }
        runBlocking {
            ExportMessages(
                source,
                SmsBackupXmlWriterFactory { ZoneId.of("UTC") },
                { 0L },
            ) { _, f -> throw f }(destination)
        }
        return out.toByteArray()
    }

    @Test
    fun `a phone that already has half of them gets the other half`() =
        runBlocking<Unit> {
            val file = fileOf(exported(1_000))
            target.pageable += (1L..500L).map { sms(it) }

            val result = importer()(file)

            assertThat(result).isInstanceOf(ImportResult.Done::class.java)
            assertThat((result as ImportResult.Done).imported).isEqualTo(500)
            assertThat(result.duplicates).isEqualTo(500)
            assertThat(target.pageable).hasSize(1_000)
        }

    @Test
    fun `without the role nothing is read and nothing is written`() =
        runBlocking<Unit> {
            val file = fileOf(exported(10))
            isDefault = false

            val result = importer()(file)

            assertThat(result).isEqualTo(ImportResult.NotDefaultApp)
            assertThat(target.pageable).isEmpty()
        }

    @Test
    fun `a file cut off in the middle writes nothing at all`() =
        runBlocking<Unit> {
            val whole = exported(2_000)

            val result = importer()(fileOf(whole.copyOf(whole.size * 3 / 4)))

            assertThat(result).isInstanceOf(ImportResult.Unreadable::class.java)
            assertThat(target.importBatches).isEmpty()
            assertThat(target.pageable).isEmpty()
        }

    @Test
    fun `a file that is not a backup writes nothing and says so without quoting it`() =
        runBlocking<Unit> {
            val result = importer()(fileOf("a diary entry, not XML at all".toByteArray()))

            assertThat(result).isInstanceOf(ImportResult.Unreadable::class.java)
            assertThat((result as ImportResult.Unreadable).reason).doesNotContain("diary")
            assertThat(target.pageable).isEmpty()
        }

    private companion object {
        /** Ids 1..10,000 less every third, which [sms] makes SENT. */
        const val RECEIVED = 6_667
    }
}
