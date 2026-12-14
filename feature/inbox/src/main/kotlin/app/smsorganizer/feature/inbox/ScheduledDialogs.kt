package app.smsorganizer.feature.inbox

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.components.ExactNotice
import app.smsorganizer.core.designsystem.components.SchedulePickerDialog
import app.smsorganizer.core.designsystem.components.SimChooser
import app.smsorganizer.core.designsystem.formatScheduledTime
import app.smsorganizer.core.domain.ScheduledEntry
import app.smsorganizer.core.model.ScheduledState
import app.smsorganizer.core.model.Sim
import kotlinx.coroutines.delay
import java.time.ZoneId

/** The one dialog that can be open: an edit, a cancel, or the question before Discard or Send again. */
@Composable
internal fun ScheduledDialogs(
    state: ScheduledUiState,
    now: Long,
    zone: ZoneId,
    editing: Long,
    cancelling: Long,
    asking: RowAction?,
    askingId: Long,
    onOpenExactSettings: () -> Unit,
    onEdit: (id: Long, body: String, fireAt: Long, subscriptionId: Int) -> Unit,
    onCancel: (Long) -> Unit,
    onSendNow: (id: Long, from: ScheduledState) -> Unit,
    onDiscard: (id: Long, from: ScheduledState) -> Unit,
    onClose: () -> Unit,
) {
    state.entries.firstOrNull { it.message.id == editing }?.let { entry ->
        EditScheduledDialog(
            entry = entry,
            sims = state.sims,
            exactAllowed = state.exactAllowed,
            now = now,
            zone = zone,
            onOpenExactSettings = onOpenExactSettings,
            onSave = { body, fireAt, sim ->
                onClose()
                onEdit(entry.message.id, body, fireAt, sim)
            },
            onDismiss = onClose,
        )
    }
    state.entries.firstOrNull { it.message.id == cancelling }?.let { entry ->
        CancelScheduledDialog(
            name = entry.displayName,
            onConfirm = {
                onClose()
                onCancel(entry.message.id)
            },
            onDismiss = onClose,
        )
    }
    state.entries.firstOrNull { it.message.id == askingId }?.let { entry ->
        if (asking != null) {
            ConfirmRowActionDialog(
                action = asking,
                name = entry.displayName,
                body = entry.message.body,
                onConfirm = {
                    onClose()
                    val id = entry.message.id
                    if (asking ==
                        RowAction.DISCARD
                    ) {
                        onDiscard(id, entry.message.state)
                    } else {
                        onSendNow(id, entry.message.state)
                    }
                },
                onDismiss = onClose,
            )
        }
    }
}

/** Text, time and SIM of a message that has not fired (TC-SCHED-04). Save is disabled for no text or a time that has
 * passed. */
@Composable
private fun EditScheduledDialog(
    entry: ScheduledEntry,
    sims: List<Sim>,
    exactAllowed: Boolean,
    now: Long,
    zone: ZoneId,
    onOpenExactSettings: () -> Unit,
    onSave: (body: String, fireAt: Long, subscriptionId: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val message = entry.message
    var body by rememberSaveable(message.id) { mutableStateOf(message.body) }
    var fireAt by rememberSaveable(message.id) { mutableLongStateOf(message.fireAt) }
    var sim by rememberSaveable(message.id) { mutableStateOf(message.subscriptionId) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val tomorrow = stringResource(R.string.scheduled_tomorrow)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entry.displayName.ifBlank { stringResource(R.string.inbox_unknown_sender) }) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    modifier = Modifier.fillMaxWidth().testTag(InboxTestTags.SCHEDULED_EDIT_BODY),
                    maxLines = 5,
                )
                TextButton(
                    onClick = { picking = true },
                    modifier = Modifier.testTag(InboxTestTags.SCHEDULED_EDIT_TIME),
                ) {
                    Text(formatScheduledTime(fireAt, now, zone, tomorrow = tomorrow))
                }
                if (sims.size > 1) {
                    SimChooser(sims = sims, selectedSim = sims.firstOrNull { it.subscriptionId == sim }, onSelectSim = {
                        sim =
                            it
                    })
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(body, fireAt, sim) },
                enabled = body.isNotBlank() && fireAt > now,
                modifier = Modifier.testTag(InboxTestTags.SCHEDULED_EDIT_SAVE),
            ) { Text(stringResource(R.string.scheduled_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.scheduled_dismiss)) } },
    )
    if (picking) {
        SchedulePickerDialog(
            initialAt = fireAt,
            now = now,
            exactAllowed = exactAllowed,
            onOpenExactSettings = onOpenExactSettings,
            onConfirm = {
                picking = false
                fireAt = it
            },
            onDismiss = { picking = false },
            zone = zone,
        )
    }
}

/** The question before a cancel, which cannot be undone (ADR-0024). Never shows the text or the number. */
@Composable
private fun CancelScheduledDialog(
    name: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.scheduled_cancel_title)) },
        text = {
            Text(
                stringResource(
                    R.string.scheduled_cancel_body,
                    name.ifBlank { stringResource(R.string.inbox_unknown_sender) },
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag(InboxTestTags.SCHEDULED_CANCEL_CONFIRM)) {
                Text(stringResource(R.string.scheduled_cancel_yes))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.scheduled_cancel_no)) } },
    )
}
