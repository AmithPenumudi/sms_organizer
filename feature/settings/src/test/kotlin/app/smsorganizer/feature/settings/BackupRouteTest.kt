package app.smsorganizer.feature.settings

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.app.ActivityOptionsCompat
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.domain.BackupWriter
import app.smsorganizer.core.domain.BackupWriterFactory
import app.smsorganizer.core.domain.ExportMessages
import app.smsorganizer.core.model.ExportableMms
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

/**
 * The screen wired to the system file picker (FR-B1, FR-B4, step 2.7a), with a registry that records what is launched:
 * **the picker opens only after the warning is accepted**, once, with a name that says what the file is; and what comes
 * back from it is either a file to export to or nothing.
 */
@RunWith(RobolectricTestRunner::class)
class BackupRouteTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val launches = mutableListOf<Any?>()
    private var requestCode = -1
    private val repo = FakeMessageRepository()
    private val imports = ImportFixtures(repo)
    private val cipher = FakeBackupCipher()

    private val registry =
        object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                this@BackupRouteTest.requestCode = requestCode
                launches += input
            }
        }

    private class NoopWriter : BackupWriter {
        override var sanitised = 0

        override fun write(message: Message) = true

        override fun writeMms(
            mms: ExportableMms,
            data: Map<Long, ByteArray>,
        ) = true

        override fun finish() = Unit
    }

    private fun show(): BackupViewModel {
        repo.pageable += Message(1, 1, "+919876500000", "text", 1, box = MessageBox.INBOX, isRead = true)
        val viewModel =
            BackupViewModel(
                ExportMessages(
                    repo,
                    BackupWriterFactory {
                        _,
                        _,
                        _,
                        ->
                        NoopWriter()
                    },
                    { 0L },
                    Dispatchers.Unconfined,
                ) { _, _ -> },
                imports.importMessages(),
                { imports.isDefault },
                { false },
                cipher,
                Dispatchers.Unconfined,
            )
        val owner =
            object : ActivityResultRegistryOwner {
                override val activityResultRegistry = registry
            }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                SmsOrganizerTheme(dynamicColor = false) { BackupRoute(viewModel = viewModel, onBack = {}) }
            }
        }
        compose.waitForIdle()
        return viewModel
    }

    @Test
    fun `nothing is launched until an export is asked for`() {
        show()

        assertThat(launches).isEmpty()
    }

    @Test
    fun `asking for an export shows the warning and still launches nothing`() {
        show()

        compose.onNodeWithTag(SettingsTestTags.BACKUP_EXPORT).performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(SettingsTestTags.BACKUP_WARNING).assertExists()
        assertThat(launches).isEmpty()
    }

    @Test
    fun `declining the warning launches nothing`() {
        show()

        compose.onNodeWithTag(SettingsTestTags.BACKUP_EXPORT).performClick()
        compose.onNodeWithTag(SettingsTestTags.BACKUP_WARNING_DECLINE).performClick()
        compose.waitForIdle()

        assertThat(launches).isEmpty()
    }

    @Test
    fun `accepting the warning opens the picker once, suggesting a dated xml name`() {
        show()

        compose.onNodeWithTag(SettingsTestTags.BACKUP_EXPORT).performClick()
        compose.onNodeWithTag(SettingsTestTags.BACKUP_WARNING_ACCEPT).performClick()
        compose.waitForIdle()

        assertThat(launches).containsExactly("sms-${LocalDate.now()}.xml")
    }

    @Test
    fun `a picker that returns nothing leaves the screen idle and exports nothing`() {
        val viewModel = show()
        compose.onNodeWithTag(SettingsTestTags.BACKUP_EXPORT).performClick()
        compose.onNodeWithTag(SettingsTestTags.BACKUP_WARNING_ACCEPT).performClick()
        compose.waitForIdle()

        compose.runOnIdle { registry.dispatchResult(requestCode, null as Uri?) }
        compose.waitForIdle()

        assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.Idle)
    }

    @Test
    fun `a chosen file starts the export`() {
        val viewModel = show()
        compose.onNodeWithTag(SettingsTestTags.BACKUP_EXPORT).performClick()
        compose.onNodeWithTag(SettingsTestTags.BACKUP_WARNING_ACCEPT).performClick()
        compose.waitForIdle()

        compose.runOnIdle { registry.dispatchResult(requestCode, Uri.parse("content://app.smsorganizer.test/doc/1")) }
        compose.waitForIdle()

        assertThat(viewModel.uiState.value.phase).isNotEqualTo(BackupPhase.Idle)
    }

    @Test
    fun `an import without the role launches no picker`() {
        imports.isDefault = false
        show()

        compose.onNodeWithTag(SettingsTestTags.BACKUP_IMPORT).performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(SettingsTestTags.BACKUP_IMPORT_NOT_DEFAULT).assertExists()
        assertThat(launches).isEmpty()
    }

    @Test
    fun `an import with the role opens the file picker for any file type, once`() {
        show()

        compose.onNodeWithTag(SettingsTestTags.BACKUP_IMPORT).performClick()
        compose.waitForIdle()

        assertThat(launches).hasSize(1)
        assertThat(launches.single() as Array<*>).asList().containsExactly("*/*")
    }

    private fun enterPassphrases(
        first: String,
        second: String,
    ) {
        compose.onNodeWithTag(SettingsTestTags.BACKUP_EXPORT).performClick()
        compose.onNodeWithTag(SettingsTestTags.BACKUP_USE_PASSPHRASE).performClick()
        compose.onNodeWithTag(SettingsTestTags.BACKUP_PASSPHRASE_FIRST).performTextInput(first)
        compose.onNodeWithTag(SettingsTestTags.BACKUP_PASSPHRASE_SECOND).performTextInput(second)
        compose.onNodeWithTag(SettingsTestTags.BACKUP_PASSPHRASE_SUBMIT).performClick()
        compose.waitForIdle()
    }

    @Test
    fun `an accepted passphrase opens the picker once, suggesting the encrypted extension`() {
        show()

        enterPassphrases("a long enough one", "a long enough one")

        assertThat(launches).containsExactly("sms-${LocalDate.now()}.smsorg")
    }

    @Test
    fun `a refused passphrase opens no picker and keeps the dialog up`() {
        show()

        enterPassphrases("a long enough one", "a long enough two")

        assertThat(launches).isEmpty()
        compose.onNodeWithTag(SettingsTestTags.BACKUP_PASSPHRASE_PROBLEM).assertExists()
    }

    @Test
    fun `the plain export still suggests xml`() {
        show()

        compose.onNodeWithTag(SettingsTestTags.BACKUP_EXPORT).performClick()
        compose.onNodeWithTag(SettingsTestTags.BACKUP_WARNING_ACCEPT).performClick()
        compose.waitForIdle()

        assertThat(launches.single() as String).endsWith(".xml")
    }
}
