package app.smsorganizer.feature.conversation

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.smsorganizer.core.domain.AutoClean

/** What blocking will also do (step 2.29, the owner's wording), before anything is blocked. */
@Composable
internal fun BlockWarningDialog(
    impact: AutoClean.BlockImpact?,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag(ConversationTestTags.BLOCK_WARNING),
        title = { Text(stringResource(R.string.conversation_block_warning_title)) },
        text = { Text(warningText(impact)) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag(ConversationTestTags.BLOCK_WARNING_YES)) {
                Text(stringResource(R.string.conversation_block_warning_yes))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag(ConversationTestTags.BLOCK_WARNING_NO)) {
                Text(stringResource(R.string.conversation_block_warning_no))
            }
        },
    )
}

@Composable
private fun warningText(impact: AutoClean.BlockImpact?): String {
    val always = stringResource(R.string.conversation_block_warning_always)
    if (impact == null) return stringResource(R.string.conversation_block_warning_uncounted) + " " + always
    val parts = mutableListOf<String>()
    if (impact.now > 0) {
        // More than one run's worth does not go within a day (ADR-0021's cap).
        val soon =
            if (impact.now > AutoClean.CAP_PER_RUN) {
                R.plurals.conversation_block_warning_over_days
            } else {
                R.plurals.conversation_block_warning_now
            }
        parts += pluralStringResource(soon, impact.now, impact.now)
    }
    if (impact.later > 0) {
        val later = R.plurals.conversation_block_warning_later
        parts += pluralStringResource(later, impact.later, impact.later, impact.days)
    }
    parts += always
    return parts.joinToString(" ")
}
