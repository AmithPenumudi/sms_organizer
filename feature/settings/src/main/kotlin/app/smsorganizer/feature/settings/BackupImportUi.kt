package app.smsorganizer.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.domain.ImportProgress
import app.smsorganizer.core.domain.ImportResult

/** Where an import is: checking the file, looking at what is already on the phone, then writing (step 2.7b). */
@Composable
internal fun ImportProgressBar(progress: ImportProgress) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.testTag(SettingsTestTags.BACKUP_PROGRESS),
    ) {
        val (label, done, total) =
            when (progress) {
                ImportProgress.Validating -> {
                    Triple(stringResource(R.string.backup_import_checking_file), 0, 0)
                }

                is ImportProgress.Checking -> {
                    Triple(
                        stringResource(R.string.backup_import_checking_phone),
                        progress.done,
                        progress.total,
                    )
                }

                is ImportProgress.Importing -> {
                    Triple(
                        stringResource(R.string.backup_import_writing),
                        progress.done,
                        progress.total,
                    )
                }
            }
        Text(label, style = MaterialTheme.typography.bodyMedium)
        if (total > 0) {
            LinearProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}

/**
 * What an import did, in words that never quote the file. **What it left out is said every time there is any**, as the
 * export says it: a restore that quietly skips some messages is the failure a backup exists to prevent.
 */
@Composable
internal fun ImportResultCard(
    phase: BackupPhase.ImportFinished,
    onDismiss: () -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.testTag(SettingsTestTags.BACKUP_RESULT),
    ) {
        when (val result = phase.result) {
            is ImportResult.Done -> {
                ImportDone(result, phase.autoCleanOn)
            }

            ImportResult.NotDefaultApp -> {
                Text(
                    stringResource(R.string.backup_import_not_default),
                    modifier = Modifier.testTag(SettingsTestTags.BACKUP_IMPORT_NOT_DEFAULT),
                )
            }

            is ImportResult.Unreadable -> {
                Text(
                    stringResource(R.string.backup_import_unreadable),
                    modifier = Modifier.testTag(SettingsTestTags.BACKUP_FAILED),
                )
                Text(result.reason, style = MaterialTheme.typography.bodySmall)
            }

            is ImportResult.Failed -> {
                Text(
                    pluralStringResource(R.plurals.backup_import_stopped, result.imported, result.imported),
                    modifier = Modifier.testTag(SettingsTestTags.BACKUP_FAILED),
                )
            }
        }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.backup_dismiss)) }
    }
}

/** What a finished import says: how many, and every kind of thing it did not do as asked. */
@Composable
private fun ImportDone(
    result: ImportResult.Done,
    autoCleanOn: Boolean,
) {
    Text(
        pluralStringResource(R.plurals.backup_imported, result.imported, result.imported),
        style = MaterialTheme.typography.titleMedium,
    )
    if (result.duplicates > 0) {
        Text(pluralStringResource(R.plurals.backup_import_duplicates, result.duplicates, result.duplicates))
    }
    if (result.mmsImported > 0) {
        Text(pluralStringResource(R.plurals.backup_import_mms, result.mmsImported, result.mmsImported))
    }
    if (result.partsOmitted > 0) {
        Text(
            pluralStringResource(
                R.plurals.backup_import_parts_omitted,
                result.partsOmitted,
                result.partsOmitted,
            ),
            modifier = Modifier.testTag(SettingsTestTags.BACKUP_PARTS_LEFT_OUT),
        )
    }
    if (result.unsupported > 0) {
        Text(
            pluralStringResource(
                R.plurals.backup_import_unsupported,
                result.unsupported,
                result.unsupported,
            ),
        )
    }
    if (autoCleanOn) Text(stringResource(R.string.backup_import_auto_clean))
}
