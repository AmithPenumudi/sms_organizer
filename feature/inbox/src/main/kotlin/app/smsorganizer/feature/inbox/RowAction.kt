package app.smsorganizer.feature.inbox

import androidx.annotation.StringRes
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.smsorganizer.core.model.ScheduledState

/**
 * What a user can do with a message that did not go, on the screen where its text is in front of them (step 2.6c).
 * **Retry** is safe because `FAILED` means it never reached the provider; **Send now** is the user vouching for a
 * message the app would not send alone; **Send again** and **Discard** ask first, because one may duplicate and the
 * other deletes the text. [confirms] says which.
 */
internal enum class RowAction(
    val kind: String,
    @param:StringRes val label: Int,
    val confirms: Boolean,
) {
    RETRY("retry", R.string.scheduled_action_retry, false),
    SEND_NOW("sendNow", R.string.scheduled_action_send_now, false),
    SEND_AGAIN("sendAgain", R.string.scheduled_action_send_again, true),
    DISCARD("discard", R.string.scheduled_action_discard, true),
}

internal fun actionsFor(state: ScheduledState): List<RowAction> =
    when (state) {
        ScheduledState.FAILED -> listOf(RowAction.RETRY, RowAction.DISCARD)
        ScheduledState.MISSED -> listOf(RowAction.SEND_NOW, RowAction.DISCARD)
        ScheduledState.INTERRUPTED -> listOf(RowAction.SEND_AGAIN, RowAction.DISCARD)
        else -> emptyList()
    }

@Composable
internal fun ConfirmRowActionDialog(
    action: RowAction,
    name: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val discard = action == RowAction.DISCARD
    val who = name.ifBlank { stringResource(R.string.inbox_unknown_sender) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(if (discard) R.string.scheduled_discard_title else R.string.scheduled_send_again_title))
        },
        text = {
            Text(
                if (discard) {
                    stringResource(
                        R.string.scheduled_discard_body,
                        who,
                    )
                } else {
                    stringResource(R.string.scheduled_send_again_body)
                },
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag(InboxTestTags.SCHEDULED_CONFIRM)) {
                Text(stringResource(if (discard) R.string.scheduled_discard_yes else R.string.scheduled_send_again_yes))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.scheduled_cancel_no)) } },
    )
}
