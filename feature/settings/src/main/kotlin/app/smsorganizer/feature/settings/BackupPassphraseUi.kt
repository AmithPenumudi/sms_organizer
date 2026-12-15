package app.smsorganizer.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.domain.PassphraseProblem

/**
 * The passphrase for an encrypted export, asked for **twice** (FR-B4, ADR-0026). It says in so many words that a
 * forgotten passphrase cannot be recovered by anyone. What is typed lives in this composition only: it is not
 * `rememberSaveable`, so it is never written to the saved instance state, and a rotation asks again.
 */
@Composable
internal fun ExportPassphraseDialog(
    problem: PassphraseProblem?,
    onSubmit: (first: CharArray, second: CharArray) -> Unit,
    onCancel: () -> Unit,
) {
    // `remember`, not `rememberTextFieldState`: that one is saveable, and a passphrase must not reach the saved state.
    val first = remember { TextFieldState() }
    val second = remember { TextFieldState() }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.backup_passphrase_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(R.string.backup_passphrase_body),
                    modifier = Modifier.testTag(SettingsTestTags.BACKUP_PASSPHRASE_BODY),
                )
                PassphraseField(
                    state = first,
                    label = stringResource(R.string.backup_passphrase_first),
                    tag = SettingsTestTags.BACKUP_PASSPHRASE_FIRST,
                )
                PassphraseField(
                    state = second,
                    label = stringResource(R.string.backup_passphrase_second),
                    tag = SettingsTestTags.BACKUP_PASSPHRASE_SECOND,
                )
                if (problem != null) {
                    Text(
                        stringResource(
                            if (problem == PassphraseProblem.TOO_SHORT) {
                                R.string.backup_passphrase_too_short
                            } else {
                                R.string.backup_passphrase_mismatch
                            },
                        ),
                        modifier = Modifier.testTag(SettingsTestTags.BACKUP_PASSPHRASE_PROBLEM),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSubmit(first.chars(), second.chars()) },
                modifier = Modifier.testTag(SettingsTestTags.BACKUP_PASSPHRASE_SUBMIT),
            ) { Text(stringResource(R.string.backup_passphrase_continue)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag(SettingsTestTags.BACKUP_PASSPHRASE_CANCEL)) {
                Text(stringResource(R.string.backup_warning_decline))
            }
        },
    )
}

/** The passphrase of the encrypted file the user chose to import. */
@Composable
internal fun ImportPassphraseDialog(
    onSubmit: (CharArray) -> Unit,
    onCancel: () -> Unit,
) {
    val entry = remember { TextFieldState() }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.backup_import_passphrase_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.backup_import_passphrase_body))
                PassphraseField(
                    state = entry,
                    label = stringResource(R.string.backup_passphrase_first),
                    tag = SettingsTestTags.BACKUP_PASSPHRASE_FIRST,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSubmit(entry.chars()) },
                modifier = Modifier.testTag(SettingsTestTags.BACKUP_PASSPHRASE_SUBMIT),
            ) { Text(stringResource(R.string.backup_import_passphrase_continue)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag(SettingsTestTags.BACKUP_PASSPHRASE_CANCEL)) {
                Text(stringResource(R.string.backup_warning_decline))
            }
        },
    )
}

/** What was typed, as an array the receiver can zero: the field's own text is not ours to clear. */
private fun TextFieldState.chars(): CharArray = CharArray(text.length) { text[it] }

/** `SecureTextField`: obfuscated, and it does not offer copy or cut of what was typed. */
@Composable
private fun PassphraseField(
    state: TextFieldState,
    label: String,
    tag: String,
) {
    OutlinedSecureTextField(
        state = state,
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}
