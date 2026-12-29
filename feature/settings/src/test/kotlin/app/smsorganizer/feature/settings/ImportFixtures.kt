package app.smsorganizer.feature.settings

import app.smsorganizer.core.domain.BackupCipher
import app.smsorganizer.core.domain.BackupDestination
import app.smsorganizer.core.domain.BackupFormatException
import app.smsorganizer.core.domain.BackupParse
import app.smsorganizer.core.domain.BackupReader
import app.smsorganizer.core.domain.BackupSource
import app.smsorganizer.core.domain.DefaultSmsAppRepository
import app.smsorganizer.core.domain.ImportMessages
import app.smsorganizer.core.domain.MessageLabeller
import app.smsorganizer.core.domain.ReadReport
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.ImportedSms
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream

/** What the Backup screen's tests need to import without a file or a provider (step 2.7b). */
internal class ImportFixtures(
    val repo: FakeMessageRepository = FakeMessageRepository(),
    var isDefault: Boolean = true,
    var messagesInFile: List<ImportedSms> = emptyList(),
    var badFile: String? = null,
) {
    val labels = FakeLabelRepository()
    var sourcesOpened = 0

    private val defaultApp =
        object : DefaultSmsAppRepository {
            override fun isDefaultSmsApp() = isDefault

            override fun observeIsDefaultSmsApp(): Flow<Boolean> = flowOf(isDefault)

            override fun isSmsRoleAvailable() = true
        }

    private val reader =
        object : BackupReader {
            override fun read(input: InputStream): BackupParse {
                badFile?.let { throw BackupFormatException(it) }
                return object : BackupParse {
                    override val messages: Sequence<ImportedSms> = messagesInFile.asSequence()
                    override val report = ReadReport(0)
                }
            }
        }

    val source =
        BackupSource {
            sourcesOpened++
            ByteArrayInputStream(ByteArray(0))
        }

    fun importMessages() =
        ImportMessages(
            defaultSmsApp = defaultApp,
            reader = reader,
            messages = repo,
            labels = labels,
            organised = FakeConversationMetaRepository(),
            blockedSenders = FakeBlockedSenderRepository(),
            newLabeller = {
                MessageLabeller(
                    FakeContactRepository(),
                    { Classification(Category.PERSONAL, Reason.CONTACT, 1f) },
                    labels,
                    { 0L },
                ) { _, _ -> }
            },
            reportFailure = { _, _ -> },
        )

    fun sms(i: Int) = ImportedSms("+919876500000", "synthetic $i", 1_000L + i, null, MessageBox.INBOX, true)
}

/** A cipher that does nothing but remember what it was given, so a test can see who got which passphrase. */
internal class FakeBackupCipher : BackupCipher {
    val encryptedWith = mutableListOf<String>()
    val decryptedWith = mutableListOf<String>()
    var thisFileIsEncrypted = false
    var wrappedOpened = 0

    override fun encrypting(
        destination: BackupDestination,
        passphrase: CharArray,
    ): BackupDestination {
        encryptedWith += String(passphrase)
        return object : BackupDestination {
            override fun open(): OutputStream {
                wrappedOpened++
                return destination.open()
            }

            override suspend fun discard() = destination.discard()
        }
    }

    override fun decrypting(
        source: BackupSource,
        passphrase: CharArray,
    ): BackupSource {
        decryptedWith += String(passphrase)
        return source
    }

    override fun isEncrypted(source: BackupSource) = thisFileIsEncrypted
}
