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
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.domain.ExportResult
import app.smsorganizer.core.domain.ImportProgress
import app.smsorganizer.core.domain.ImportResult
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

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
    fun `this version offers no encrypted export and does not pretend to`() {
        show(BackupPhase.Warning)

        compose.onAllNodesWithText("passphrase", substring = true, ignoreCase = true).assertCountEquals(1)
        compose.onAllNodesWithText("Export with a passphrase").assertCountEquals(0)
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
    fun `picture and group messages that are not in the file are said, every time`() {
        show(BackupPhase.Finished(ExportResult.Done(10, 0, 0, mmsLeftOut = 3)))

        compose.onNodeWithTag(SettingsTestTags.BACKUP_MMS_LEFT_OUT).assertExists()
        compose.onNodeWithText("3 picture or group messages were not included", substring = true).assertExists()
        compose.onNodeWithText("text messages only", substring = true).assertExists()
    }

    @Test
    fun `messages skipped or having a character replaced are said and nothing else is`() {
        show(BackupPhase.Finished(ExportResult.Done(10, skipped = 2, sanitised = 1, mmsLeftOut = 0)))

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
        show(BackupPhase.ImportFinished(ImportResult.Done(1200, 40, 1200, 3, 2), autoCleanOn = true))

        compose.onNodeWithText("Imported 1200 messages.").assertExists()
        compose.onNodeWithText("40 messages were already on your phone", substring = true).assertExists()
        compose
            .onNodeWithText(
                "3 picture or group messages in the file were not imported",
                substring = true,
            ).assertExists()
        compose.onNodeWithText("2 messages of a kind", substring = true).assertExists()
        compose.onNodeWithText("Auto-clean is on", substring = true).assertExists()
    }

    @Test
    fun `a clean import says nothing about what it left out`() {
        show(BackupPhase.ImportFinished(ImportResult.Done(1, 0, 1, 0, 0), autoCleanOn = false))

        compose.onNodeWithText("Imported 1 message.").assertExists()
        compose.onAllNodesWithTag(SettingsTestTags.BACKUP_MMS_LEFT_OUT).assertCountEquals(0)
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
}
