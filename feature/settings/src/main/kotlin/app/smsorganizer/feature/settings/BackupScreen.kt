package app.smsorganizer.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.domain.ExportResult
import app.smsorganizer.core.domain.ImportProgress
import app.smsorganizer.core.domain.ImportResult

/**
 * Backup (FR-B1, FR-B4, step 2.7a): export the text messages to a file the user chooses.
 *
 * **The warning comes before the picker and cannot be skipped** (FR-B4). It names the risk in terms of where the file
 * can go, not just "this file is not encrypted": the picker offers cloud accounts, and the app cannot see where the
 * file
 * ends up. The result says what the file does **not** hold (picture and group messages, until step 2.7d), because a
 * backup
 * that quietly leaves some messages out is the failure a backup exists to prevent.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(
    state: BackupUiState,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onWarningAccepted: () -> Unit,
    onWarningDeclined: () -> Unit,
    onUsePassphrase: () -> Unit,
    onPassphraseSubmitted: (CharArray, CharArray) -> Unit,
    onPassphraseCancelled: () -> Unit,
    onImportPassphrase: (CharArray) -> Unit,
    onImportPassphraseCancelled: () -> Unit,
    onDismissResult: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.backup_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag(SettingsTestTags.BACKUP_BACK)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.settings_back))
                    }
                },
            )
        },
    ) { insets ->
        Column(
            modifier =
                Modifier
                    .padding(insets)
                    .padding(16.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.backup_explanation), style = MaterialTheme.typography.bodyMedium)
            val busy = state.phase is BackupPhase.Exporting || state.phase is BackupPhase.Importing
            Button(
                onClick = onExport,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().testTag(SettingsTestTags.BACKUP_EXPORT),
            ) { Text(stringResource(R.string.backup_export)) }
            OutlinedButton(
                onClick = onImport,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().testTag(SettingsTestTags.BACKUP_IMPORT),
            ) { Text(stringResource(R.string.backup_import)) }
            when (val phase = state.phase) {
                is BackupPhase.Exporting -> Progress(phase)
                is BackupPhase.Finished -> Result(phase.result, onDismissResult)
                is BackupPhase.Importing -> ImportProgressBar(phase.progress)
                is BackupPhase.ImportFinished -> ImportResultCard(phase, onDismissResult)
                else -> Unit
            }
        }
    }
    when (val phase = state.phase) {
        is BackupPhase.Warning -> {
            PlainExportWarning(onWarningAccepted, onUsePassphrase, onWarningDeclined)
        }

        is BackupPhase.ExportPassphrase -> {
            ExportPassphraseDialog(phase.problem, onPassphraseSubmitted, onPassphraseCancelled)
        }

        is BackupPhase.ImportPassphrase -> {
            ImportPassphraseDialog(onImportPassphrase, onImportPassphraseCancelled)
        }

        else -> {
            Unit
        }
    }
}

/** Said before any file exists, and naming the cloud: a picker destination can be an account this app cannot see. */
@Composable
private fun PlainExportWarning(
    onAccept: () -> Unit,
    onUsePassphrase: () -> Unit,
    onDecline: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDecline,
        title = { Text(stringResource(R.string.backup_warning_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(R.string.backup_warning_body),
                    modifier = Modifier.testTag(SettingsTestTags.BACKUP_WARNING),
                )
                Text(stringResource(R.string.backup_warning_encrypted_note), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onAccept, modifier = Modifier.testTag(SettingsTestTags.BACKUP_WARNING_ACCEPT)) {
                    Text(stringResource(R.string.backup_warning_accept))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onUsePassphrase, modifier = Modifier.testTag(SettingsTestTags.BACKUP_USE_PASSPHRASE)) {
                Text(stringResource(R.string.backup_warning_use_passphrase))
            }
        },
        dismissButton = {
            TextButton(onClick = onDecline, modifier = Modifier.testTag(SettingsTestTags.BACKUP_WARNING_DECLINE)) {
                Text(stringResource(R.string.backup_warning_decline))
            }
        },
    )
}

@Composable
private fun Progress(phase: BackupPhase.Exporting) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.testTag(SettingsTestTags.BACKUP_PROGRESS),
    ) {
        if (phase.total > 0) {
            LinearProgressIndicator(
                progress = { phase.done.toFloat() / phase.total },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                pluralStringResource(R.plurals.backup_progress, phase.total, phase.done, phase.total),
                style = MaterialTheme.typography.bodySmall,
            )
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Result(
    result: ExportResult,
    onDismiss: () -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.testTag(SettingsTestTags.BACKUP_RESULT),
    ) {
        when (result) {
            is ExportResult.Done -> {
                Text(
                    pluralStringResource(R.plurals.backup_done, result.written, result.written),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (result.mmsWritten > 0) {
                    Text(pluralStringResource(R.plurals.backup_mms_in_file, result.mmsWritten, result.mmsWritten))
                }
                if (result.mmsWaiting > 0) {
                    Text(
                        pluralStringResource(R.plurals.backup_mms_left_out, result.mmsWaiting, result.mmsWaiting),
                        modifier = Modifier.testTag(SettingsTestTags.BACKUP_MMS_LEFT_OUT),
                    )
                }
                if (result.partsLeftOut > 0) {
                    Text(
                        pluralStringResource(R.plurals.backup_parts_left_out, result.partsLeftOut, result.partsLeftOut),
                        modifier = Modifier.testTag(SettingsTestTags.BACKUP_PARTS_LEFT_OUT),
                    )
                }
                if (result.skipped > 0) {
                    Text(pluralStringResource(R.plurals.backup_skipped, result.skipped, result.skipped))
                }
                if (result.sanitised > 0) {
                    Text(pluralStringResource(R.plurals.backup_sanitised, result.sanitised, result.sanitised))
                }
            }

            ExportResult.Failed -> {
                Text(
                    stringResource(R.string.backup_failed),
                    modifier = Modifier.testTag(SettingsTestTags.BACKUP_FAILED),
                )
            }
        }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.backup_dismiss)) }
    }
}
