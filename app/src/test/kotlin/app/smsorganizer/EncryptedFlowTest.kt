package app.smsorganizer

import app.smsorganizer.core.data.SmsBackupXmlReader
import app.smsorganizer.core.data.SmsBackupXmlWriterFactory
import app.smsorganizer.core.data.TinkBackupCipher
import app.smsorganizer.core.domain.BackupDestination
import app.smsorganizer.core.domain.BackupSource
import app.smsorganizer.core.domain.DefaultSmsAppRepository
import app.smsorganizer.core.domain.ExportMessages
import app.smsorganizer.core.domain.ExportResult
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
import java.security.SecureRandom
import java.time.ZoneId
import java.util.Base64

/**
 * TC-BAK-04's second half (FR-B4, step 2.7c, ADR-0026) through the **real** export, writer, cipher, reader and
 * import: messages exported with a passphrase arrive on another phone with it, **not without it**, and a file that
 * was cut short or has the wrong passphrase adds nothing. The key derivation is run at its minimum count so the test
 * is fast; the cipher's own tests cover the construction.
 */
@RunWith(RobolectricTestRunner::class)
class EncryptedFlowTest {
    private val source = FakeMessageRepository()
    private val target = FakeMessageRepository()
    private val labels = FakeLabelRepository()
    private val cipher = TinkBackupCipher(SecureRandom(), iterations = TinkBackupCipher.MIN_ITERATIONS)

    private val defaultApp =
        object : DefaultSmsAppRepository {
            override fun isDefaultSmsApp() = true

            override fun observeIsDefaultSmsApp(): Flow<Boolean> = flowOf(true)

            override fun isSmsRoleAvailable() = true
        }

    private fun sms(id: Long) =
        Message(
            id = id,
            threadId = 1 + id % 50,
            address = "+9198765${(10_000 + id % 90_000)}",
            body = "SECRET-BODY-$id with <markup> & 🎂",
            timestamp = 1_700_000_000_000L + id * 1_000,
            box = if (id % 3 == 0L) MessageBox.SENT else MessageBox.INBOX,
            isRead = true,
        )

    private fun export(
        count: Long,
        passphrase: String?,
    ): ByteArray {
        source.pageable += (1L..count).map { sms(it) }
        val out = ByteArrayOutputStream()
        val plain =
            object : BackupDestination {
                override fun open(): OutputStream = out

                override suspend fun discard() = Unit
            }
        val destination = if (passphrase == null) plain else cipher.encrypting(plain, passphrase.toCharArray())
        val result =
            runBlocking {
                ExportMessages(
                    source,
                    SmsBackupXmlWriterFactory { ZoneId.of("UTC") },
                    { 0L },
                ) { _, f -> throw f }(destination)
            }
        assertThat(result).isInstanceOf(ExportResult.Done::class.java)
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
            reportFailure = { _, _ -> },
        )

    private fun fileOf(bytes: ByteArray) = BackupSource { ByteArrayInputStream(bytes) }

    private fun reason(result: ImportResult) = (result as ImportResult.Unreadable).reason

    @Test
    fun `an export with a passphrase holds none of the text, and imports with the passphrase`() =
        runBlocking<Unit> {
            val file = export(3_000, "a long enough passphrase")

            assertThat(String(file, Charsets.ISO_8859_1)).doesNotContain("SECRET-BODY")
            assertThat(String(file, Charsets.ISO_8859_1)).doesNotContain("<smses")
            assertThat(cipher.isEncrypted(fileOf(file))).isTrue()

            val result = importer()(cipher.decrypting(fileOf(file), "a long enough passphrase".toCharArray()))

            assertThat(result).isEqualTo(ImportResult.Done(3_000, 0, 2_000, 0, 0))
            assertThat(target.pageable.map { it.body }).containsExactlyElementsIn(source.pageable.map { it.body })
        }

    @Test
    fun `a second import of the same encrypted file adds nothing`() =
        runBlocking<Unit> {
            val file = export(500, "a long enough passphrase")

            importer()(cipher.decrypting(fileOf(file), "a long enough passphrase".toCharArray()))
            val again = importer()(cipher.decrypting(fileOf(file), "a long enough passphrase".toCharArray()))

            assertThat((again as ImportResult.Done).imported).isEqualTo(0)
            assertThat(again.duplicates).isEqualTo(500)
        }

    @Test
    fun `the wrong passphrase adds nothing and says wrong or damaged`() =
        runBlocking<Unit> {
            val file = export(500, "a long enough passphrase")

            val result = importer()(cipher.decrypting(fileOf(file), "not the passphrase".toCharArray()))

            assertThat(reason(result)).isEqualTo(TinkBackupCipher.WRONG_OR_DAMAGED)
            assertThat(target.pageable).isEmpty()
            assertThat(target.importBatches).isEmpty()
        }

    @Test
    fun `a file cut short, at a segment boundary or not, adds nothing`() =
        runBlocking<Unit> {
            val file = export(2_000, "a long enough passphrase")

            for (cut in listOf(file.size - 1, file.size - TinkBackupCipher.SEGMENT_BYTES, file.size / 2, 4_096 * 3)) {
                val result =
                    importer()(cipher.decrypting(fileOf(file.copyOf(cut)), "a long enough passphrase".toCharArray()))

                assertThat(reason(result)).isEqualTo(TinkBackupCipher.WRONG_OR_DAMAGED)
            }
            assertThat(target.pageable).isEmpty()
        }

    /** The encrypted format wraps the same XML, so a photo in a protected file is the photo, and no readable text. */
    @Test
    fun `a picture message in an encrypted export comes back byte for byte and shows nothing readable`() =
        runBlocking<Unit> {
            val photo = ByteArray(200_000) { (it % 251).toByte() }
            source.exportableMms +=
                ExportableMms(
                    id = 1,
                    date = 1_700_000_000_000L,
                    dateSent = null,
                    box = 1,
                    messageId = "m-1",
                    contentType = "application/vnd.wap.multipart.related",
                    messageType = 132,
                    isRead = true,
                    isSeen = true,
                    subscriptionId = 1,
                    subject = "SECRET-SUBJECT",
                    addresses = listOf(MmsAddress("+919876500000", 137, 106)),
                    parts =
                        listOf(
                            ExportablePart(1, 0, "text/plain", null, null, null, 106, "SECRET-CAPTION"),
                            ExportablePart(2, 1, "image/jpeg", "p.jpg", null, null, 0, null),
                        ),
                )
            source.partBytes[2] = photo
            val file = export(0, "a long enough passphrase")

            assertThat(String(file, Charsets.ISO_8859_1)).doesNotContain("SECRET")
            val plain =
                cipher
                    .decrypting(
                        fileOf(file),
                        "a long enough passphrase".toCharArray(),
                    ).open()
                    .use { it.readBytes() }
            val xml = String(plain, Charsets.UTF_8)
            assertThat(xml).contains("SECRET-CAPTION")
            val data = Regex("data=\"([^\"]+)\"").find(xml)!!.groupValues[1]
            assertThat(Base64.getDecoder().decode(data)).isEqualTo(photo)
        }

    @Test
    fun `a plain export is still plain and is not taken for an encrypted one`() =
        runBlocking<Unit> {
            val file = export(100, null)

            assertThat(cipher.isEncrypted(fileOf(file))).isFalse()
            assertThat(importer()(fileOf(file))).isInstanceOf(ImportResult.Done::class.java)
        }
}
