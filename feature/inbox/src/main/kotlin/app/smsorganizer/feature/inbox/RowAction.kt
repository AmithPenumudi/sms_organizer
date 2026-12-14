package app.smsorganizer.feature.inbox

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.model.ScheduledState

/**
 * What a user can do with a message that did not go, on the screen where its text is in front of them (step 2.6c).
 * **Retry** is safe because `FAILED` means it never reached the provider; **Send now** is the user vouching for a
 * message the app would not send alone, and **Send again** may duplicate, so both **ask first with the whole text
 * shown**;
 * **Discard** asks first because it deletes the text. [confirms] says which.
 */
internal enum class RowAction(
    val kind: String,
    @param:StringRes val label: Int,
    val confirms: Boolean,
) {
    RETRY("retry", R.string.scheduled_action_retry, false),
    SEND_NOW("sendNow", R.string.scheduled_action_send_now, true),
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

/**
 * The question before Send now, Send again and Discard (step 2.6c).
 *
 * **For the two that send, this is where the overdue rule is honoured**: the row truncates the text to two lines, so
 * tapping Send now on it would send words the user had only half read. The dialog shows **the whole text**, and
 * scrolls if it is long, because a cut-off message in the one dialog whose job is to show the message is the thing it
 * must not do. Do not fold it into the tap: it is the user vouching, not an extra step.
 */
@Composable
internal fun ConfirmRowActionDialog(
    action: RowAction,
    name: String,
    body: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val who = name.ifBlank { stringResource(R.string.inbox_unknown_sender) }
    val (title, lead, yes) =
        when (action) {
            RowAction.DISCARD -> {
                Triple(
                    R.string.scheduled_discard_title,
                    stringResource(R.string.scheduled_discard_body, who),
                    R.string.scheduled_discard_yes,
                )
            }

            RowAction.SEND_AGAIN -> {
                Triple(
                    R.string.scheduled_send_again_title,
                    stringResource(R.string.scheduled_send_again_body),
                    R.string.scheduled_send_again_yes,
                )
            }

            else -> {
                Triple(
                    R.string.scheduled_send_now_title,
                    stringResource(R.string.scheduled_send_now_body, who),
                    R.string.scheduled_send_now_yes,
                )
            }
        }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            Column(
                modifier =
                    Modifier
                        .testTag(
                            InboxTestTags.SCHEDULED_CONFIRM_SCROLL,
                        ).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(lead)
                // The whole text, only for the two that send; a discard deletes it and has no use for it here.
                if (action != RowAction.DISCARD) {
                    Text(body, modifier = Modifier.testTag(InboxTestTags.SCHEDULED_CONFIRM_BODY))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag(InboxTestTags.SCHEDULED_CONFIRM)) {
                Text(stringResource(yes))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.scheduled_cancel_no)) } },
    )
}
