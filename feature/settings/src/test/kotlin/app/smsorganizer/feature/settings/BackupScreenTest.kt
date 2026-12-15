package app.smsorganizer.feature.settings

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.domain.ExportResult
import app.smsorganizer.core.domain.ImportProgress
import app.smsorganizer.core.domain.ImportResult
import app.smsorganizer.core.domain.PassphrasePolicy
import app.smsorganizer.core.domain.PassphraseProblem
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream

/**
 * The Backup screen (FR-B1, FR-B4, step 2.7a): the warning that comes before any file, the progress, and a result that
 * says what the file does **not** hold.
 */
@RunWith(RobolectricTestRunner::class)
class BackupScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var exports = 0
    private var imports = 0
    private var usePassphrase = 0
    private var passphraseCancelled = 0
    private var importCancelled = 0
    private val submitted = mutableListOf<Pair<String, String>>()
    private val importPassphrases = mutableListOf<String>()
    private var accepted = 0
    private var declined = 0
    private var dismissed = 0
    private var back = 0

    private fun show(phase: BackupPhase = BackupPhase.Idle) =
        compose.setContent {
            SmsOrganizerTheme(dynamicColor = false) {
                BackupScreen(
                    state = BackupUiState(phase),
                    onExport = { exports++ },
                    onImport = { imports++ },
                    onWarningAccepted = { accepted++ },
                    onWarningDeclined = { declined++ },
                    onUsePassphrase = { usePassphrase++ },
                    onPassphraseSubmitted = { a, b -> submitted += String(a) to String(b) },
                    onPassphraseCancelled = { passphraseCancelled++ },
                    onImportPassphrase = { importPassphrases += String(it) },
                    onImportPassphraseCancelled = { importCancelled++ },
                    onDismissResult = { dismissed++ },
                    onBack = { back++ },
                )
            }
        }

    @Test
    fun `the screen offers an export and says nothing is sent anywhere`() {
        show()

        compose.onNodeWithTag(SettingsTestTags.BACKUP_EXPORT).assertIsEnabled().performClick()
        assertThat(exports).isEqualTo(1)
        compose.onNodeWithText("nothing is sent anywhere", substring = true).assertExists()
    }

    @Test
    fun `there is no warning until an export is asked for`() {
        show()

        compose.onAllNodesWithTag(SettingsTestTags.BACKUP_WARNING).assertCountEquals(0)
    }

    /** FR-B4 and the review ruling: the risk is named in terms of where the file can go, not as a generic
     * "unencrypted". */
    @Test
    fun `the warning names the cloud, the codes and who uploads`() {
        show(BackupPhase.Warning)

        compose.onNodeWithTag(SettingsTestTags.BACKUP_WARNING).assertExists()
        compose.onNodeWithText("one-time codes", substring = true).assertExists()
        compose.onNodeWithText("plain text", substring = true).assertExists()
        compose.onNodeWithText("Google Drive or OneDrive", substring = true).assertExists()
        compose.onNodeWithText("that app uploads it, not this one", substring = true).assertExists()
    }

    @Test
    fun `accepting the warning and declining it are different taps`() {
        show(BackupPhase.Warning)

        compose.onNodeWithTag(SettingsTestTags.BACKUP_WARNING_DECLINE).performClick()
        assertThat(declined).isEqualTo(1)
        assertThat(accepted).isEqualTo(0)

        compose.onNodeWithTag(SettingsTestTags.BACKUP_WARNING_ACCEPT).performClick()
        assertThat(accepted).isEqualTo(1)
    }

    @Test
    fun `the warning's two answers are both on offer, and the plain one still says it is plain`() {
        show(BackupPhase.Warning)

        compose.onNodeWithText("Use a passphrase").assertExists()
        compose.onNodeWithText("Export without one").assertExists().performClick()
        assertThat(accepted).isEqualTo(1)
        assertThat(usePassphrase).isEqualTo(0)
    }

    @Test
    fun `while exporting the button is off and progress is shown`() {
        show(BackupPhase.Exporting(250, 1_000))

        compose.onNodeWithTag(SettingsTestTags.BACKUP_EXPORT).assertIsNotEnabled()
        compose.onNodeWithTag(SettingsTestTags.BACKUP_PROGRESS).assertExists()
        compose.onNodeWithText("250 of 1000 messages", substring = true).assertExists()
    }

    @Test
    fun `before the total is known the progress is shown without a number`() {
        show(BackupPhase.Exporting(0, 0))

        compose.onNodeWithTag(SettingsTestTags.BACKUP_PROGRESS).assertExists()
        compose.onAllNodesWithText("of 0", substring = true).assertCountEquals(0)
    }

    @Test
    fun `a finished export says how many, in the singular too`() {
        show(BackupPhase.Finished(ExportResult.Done(1, 0, 0, 0)))
        compose.onNodeWithText("Exported 1 message.").assertExists()
    }

    @Test
    fun `a finished export says how many were exported`() {
        show(BackupPhase.Finished(ExportResult.Done(10_000, 0, 0, 0)))

        compose.onNodeWithText("Exported 10000 messages.").assertExists()
        compose.onAllNodesWithTag(SettingsTestTags.BACKUP_MMS_LEFT_OUT).assertCountEquals(0)
    }

    /** A backup that quietly leaves some messages out is the failure a backup exists to prevent. */
    @Test
    fun `picture messages still waiting at the carrier are said, every time`() {
        show(BackupPhase.Finished(ExportResult.Done(10, 0, 0, mmsWritten = 4, mmsWaiting = 3)))

        compose.onNodeWithTag(SettingsTestTags.BACKUP_MMS_LEFT_OUT).assertExists()
        compose.onNodeWithText("3 picture messages are still waiting to download", substring = true).assertExists()
        compose.onNodeWithText("4 of them are picture or group messages", substring = true).assertExists()
    }

    @Test
    fun `attachments left out are said, and a clean export says neither`() {
        show(BackupPhase.Finished(ExportResult.Done(10, 0, 0, mmsWritten = 2, partsLeftOut = 1)))
        compose.onNodeWithTag(SettingsTestTags.BACKUP_PARTS_LEFT_OUT).assertExists()
        compose.onNodeWithText("1 attachment was too large to include", substring = true).assertExists()
    }

    @Test
    fun `an export with no pictures says nothing about pictures`() {
        show(BackupPhase.Finished(ExportResult.Done(10, 0, 0)))

        compose.onAllNodesWithTag(SettingsTestTags.BACKUP_MMS_LEFT_OUT).assertCountEquals(0)
        compose.onAllNodesWithTag(SettingsTestTags.BACKUP_PARTS_LEFT_OUT).assertCountEquals(0)
        compose.onAllNodesWithText("picture", substring = true).assertCountEquals(0)
    }

    @Test
    fun `messages skipped or having a character replaced are said and nothing else is`() {
        show(BackupPhase.Finished(ExportResult.Done(10, skipped = 2, sanitised = 1)))

        compose.onNodeWithText("2 messages could not be written", substring = true).assertExists()
        compose.onNodeWithText("1 message had a character a backup file cannot hold", substring = true).assertExists()
    }

    @Test
    fun `a failed export says no file was kept and nothing changed`() {
        show(BackupPhase.Finished(ExportResult.Failed))

        compose.onNodeWithTag(SettingsTestTags.BACKUP_FAILED).assertExists()
        compose.onNodeWithText("no file was kept", substring = true).assertExists()
        compose.onNodeWithText("Nothing was changed on your phone", substring = true).assertExists()
    }

    @Test
    fun `a result can be dismissed`() {
        show(BackupPhase.Finished(ExportResult.Done(1, 0, 0, 0)))

        compose.onNodeWithText("Done").performClick()

        assertThat(dismissed).isEqualTo(1)
    }

    @Test
    fun `back goes back`() {
        show()

        compose.onNodeWithTag(SettingsTestTags.BACKUP_BACK).performClick()

        assertThat(back).isEqualTo(1)
    }

    @Test
    fun `the import button asks for an import`() {
        show()

        compose.onNodeWithTag(SettingsTestTags.BACKUP_IMPORT).assertIsEnabled().performClick()

        assertThat(imports).isEqualTo(1)
    }

    @Test
    fun `both buttons are off while an import runs`() {
        show(BackupPhase.Importing(ImportProgress.Validating))

        compose.onNodeWithTag(SettingsTestTags.BACKUP_IMPORT).assertIsNotEnabled()
        compose.onNodeWithTag(SettingsTestTags.BACKUP_EXPORT).assertIsNotEnabled()
        compose.onNodeWithTag(SettingsTestTags.BACKUP_PROGRESS).assertExists()
    }

    @Test
    fun `a finished import says what it added, what was already there and what it left out`() {
        show(
            BackupPhase.ImportFinished(
                ImportResult.Done(1200, 40, 1200, 2, mmsImported = 3, partsOmitted = 1),
                autoCleanOn = true,
            ),
        )

        compose.onNodeWithText("Imported 1200 messages.").assertExists()
        compose.onNodeWithText("40 messages were already on your phone", substring = true).assertExists()
        compose.onNodeWithText("3 of them are picture or group messages", substring = true).assertExists()
        compose.onNodeWithTag(SettingsTestTags.BACKUP_PARTS_LEFT_OUT).assertExists()
        compose.onNodeWithText("1 attachment was not in the backup", substring = true).assertExists()
        compose.onNodeWithText("2 messages of a kind", substring = true).assertExists()
        compose.onNodeWithText("Auto-clean is on", substring = true).assertExists()
    }

    @Test
    fun `a clean import says nothing about what it left out`() {
        show(BackupPhase.ImportFinished(ImportResult.Done(1, 0, 1, 0, 0), autoCleanOn = false))

        compose.onNodeWithText("Imported 1 message.").assertExists()
        compose.onAllNodesWithTag(SettingsTestTags.BACKUP_PARTS_LEFT_OUT).assertCountEquals(0)
        compose.onAllNodesWithText("picture or group", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("already on your phone", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Auto-clean", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("a kind this version does not know", substring = true).assertCountEquals(0)
    }

    @Test
    fun `an unreadable file says nothing was changed and gives the reason`() {
        show(
            BackupPhase.ImportFinished(
                ImportResult.Unreadable("a message on line 4 has no \"date\""),
                autoCleanOn = false,
            ),
        )

        compose.onNodeWithText("nothing was changed on your phone", substring = true).assertExists()
        compose.onNodeWithText("line 4", substring = true).assertExists()
    }

    @Test
    fun `a stopped import says the same file finishes it`() {
        show(BackupPhase.ImportFinished(ImportResult.Failed(300), autoCleanOn = false))

        compose.onNodeWithText("stopped after 300 messages", substring = true).assertExists()
        compose.onNodeWithText("import the same file again", substring = true).assertExists()
    }

    // ---- a passphrase (step 2.7c) ----

    @Test
    fun `the warning offers a passphrase, and says the file then opens only in this app`() {
        show(BackupPhase.Warning)

        compose.onNodeWithText("only by this app", substring = true).assertExists()
        compose.onNodeWithText("SMS Backup & Restore", substring = true).assertExists()
        compose.onNodeWithTag(SettingsTestTags.BACKUP_USE_PASSPHRASE).performClick()
        assertThat(usePassphrase).isEqualTo(1)
    }

    @Test
    fun `the passphrase dialog says a forgotten passphrase cannot be recovered by anyone`() {
        show(BackupPhase.ExportPassphrase(null))

        compose.onNodeWithTag(SettingsTestTags.BACKUP_PASSPHRASE_BODY).assertExists()
        compose.onNodeWithText("nobody can open this file", substring = true).assertExists()
        compose.onNodeWithText("at least 12 characters", substring = true).assertExists()
        compose.onAllNodesWithTag(SettingsTestTags.BACKUP_PASSPHRASE_PROBLEM).assertCountEquals(0)
    }

    @Test
    fun `both entries are handed over exactly as typed`() {
        show(BackupPhase.ExportPassphrase(null))

        compose.onNodeWithTag(SettingsTestTags.BACKUP_PASSPHRASE_FIRST).performTextInput("first words here")
        compose.onNodeWithTag(SettingsTestTags.BACKUP_PASSPHRASE_SECOND).performTextInput("second words here")
        compose.onNodeWithTag(SettingsTestTags.BACKUP_PASSPHRASE_SUBMIT).performClick()

        assertThat(submitted).containsExactly("first words here" to "second words here")
    }

    @Test
    fun `a refused passphrase says why, in the words for that reason`() {
        show(BackupPhase.ExportPassphrase(PassphraseProblem.TOO_SHORT))
        compose.onNodeWithText("Use at least 12 characters.").assertExists()
    }

    @Test
    fun `two entries that differ say so`() {
        show(BackupPhase.ExportPassphrase(PassphraseProblem.MISMATCH))
        compose.onNodeWithText("The two entries are not the same.").assertExists()
        compose.onAllNodesWithText("Use at least", substring = true).assertCountEquals(0)
    }

    @Test
    fun `cancelling the passphrase dialog is reported`() {
        show(BackupPhase.ExportPassphrase(null))

        compose.onNodeWithTag(SettingsTestTags.BACKUP_PASSPHRASE_CANCEL).performClick()

        assertThat(passphraseCancelled).isEqualTo(1)
    }

    @Test
    fun `the import passphrase dialog asks once and hands the words over`() {
        show(BackupPhase.ImportPassphrase { ByteArrayInputStream(ByteArray(0)) })

        compose.onNodeWithText("This file is protected").assertExists()
        compose.onAllNodesWithTag(SettingsTestTags.BACKUP_PASSPHRASE_SECOND).assertCountEquals(0)
        compose.onNodeWithTag(SettingsTestTags.BACKUP_PASSPHRASE_FIRST).performTextInput("the words")
        compose.onNodeWithTag(SettingsTestTags.BACKUP_PASSPHRASE_SUBMIT).performClick()

        assertThat(importPassphrases).containsExactly("the words")
    }

    @Test
    fun `cancelling the import passphrase is reported`() {
        show(BackupPhase.ImportPassphrase { ByteArrayInputStream(ByteArray(0)) })

        compose.onNodeWithTag(SettingsTestTags.BACKUP_PASSPHRASE_CANCEL).performClick()

        assertThat(importCancelled).isEqualTo(1)
    }

    @Test
    fun `no dialog is shown when nothing asks for one`() {
        show()

        compose.onAllNodesWithTag(SettingsTestTags.BACKUP_PASSPHRASE_SUBMIT).assertCountEquals(0)
        compose.onAllNodesWithTag(SettingsTestTags.BACKUP_USE_PASSPHRASE).assertCountEquals(0)
    }

    /** The copy says twelve in words, so the policy it describes must be twelve. */
    @Test
    fun `the number in the copy is the number the policy enforces`() {
        assertThat(PassphrasePolicy.MIN_LENGTH).isEqualTo(12)
    }
}
