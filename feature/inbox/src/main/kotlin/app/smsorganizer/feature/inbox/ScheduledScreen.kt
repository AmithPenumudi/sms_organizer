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

/**
 * The messages waiting to go (FR-M21, step 2.6b), in the order they will fire.
 *
 * - A **pending** message can be edited (a tap) and cancelled (the cross, after a question: there is **no undo**,
 *   because a
 *   cancelled message keeps its row and not its text, ADR-0024).
 * - A message that **failed or was missed** is listed so the user can see it did not go; what they can do about it
 *   is step
 *   2.6c's.
 * - Cancelled and sent messages are **not listed**: the only view of them is their disappearance from this list.
 * - **The empty state says "No scheduled messages" and nothing more.** The key-loss limit (docs/04 §4) is stated
 *   where it is
 *   true of something the user can see -- a quiet line under a non-empty list -- and in Settings, Privacy; a warning
 *   on an
 *   empty screen is alarm without a subject, and cannot say whether anything was lost (coordinator ruling, step 2.6b).
 * - When exact alarms are off, a notice at the top says messages may arrive a few minutes late, with the button that
 *   fixes it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduledScreen(
    state: ScheduledUiState,
    onBack: () -> Unit,
    onEdit: (id: Long, body: String, fireAt: Long, subscriptionId: Int) -> Unit,
    onCancel: (Long) -> Unit,
    onSendNow: (id: Long, from: ScheduledState) -> Unit,
    onDiscard: (id: Long, from: ScheduledState) -> Unit,
    onOpenExactSettings: () -> Unit,
    onDismissNotice: () -> Unit,
    modifier: Modifier = Modifier,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
) {
    var editing by rememberSaveable { mutableLongStateOf(NONE) }
    var cancelling by rememberSaveable { mutableLongStateOf(NONE) }
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    var askingId by rememberSaveable { mutableLongStateOf(NONE) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = { ScheduledTopBar(onBack) },
        snackbarHost = { NoticeBar(state.notice, onDismissNotice) },
    ) { insets ->
        ScheduledBody(
            state = state,
            now = now,
            zone = zone,
            onOpenExactSettings = onOpenExactSettings,
            onEdit = { editing = it },
            onCancel = { cancelling = it },
            onAction = { id, action ->
                val from =
                    state.entries
                        .firstOrNull { it.message.id == id }
                        ?.message
                        ?.state
                if (from != null && !action.confirms) {
                    onSendNow(id, from)
                } else if (from != null) {
                    asking = action.name
                    askingId = id
                }
            },
            modifier = Modifier.padding(insets),
        )
    }

    ScheduledDialogs(
        state = state,
        now = now,
        zone = zone,
        editing = editing,
        cancelling = cancelling,
        asking = RowAction.entries.firstOrNull { it.name == asking },
        askingId = askingId,
        onOpenExactSettings = onOpenExactSettings,
        onEdit = onEdit,
        onCancel = onCancel,
        onSendNow = onSendNow,
        onDiscard = onDiscard,
        onClose = {
            editing = NONE
            cancelling = NONE
            asking = null
        },
    )
}

@Composable
private fun ScheduledBody(
    state: ScheduledUiState,
    now: Long,
    zone: ZoneId,
    onOpenExactSettings: () -> Unit,
    onEdit: (Long) -> Unit,
    onCancel: (Long) -> Unit,
    onAction: (Long, RowAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
        if (!state.exactAllowed) {
            Column(modifier = Modifier.padding(horizontal = 16.dp)) { ExactNotice(onOpenExactSettings) }
            HorizontalDivider()
        }
        when {
            state.unreadable -> {
                Message(R.string.scheduled_unreadable, null, InboxTestTags.SCHEDULED_UNREADABLE)
            }

            state.isEmpty -> {
                Message(R.string.scheduled_empty, null, InboxTestTags.SCHEDULED_EMPTY)
            }

            else -> {
                ScheduledList(state.entries, now, zone, onEdit, onCancel, onAction)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScheduledTopBar(onBack: () -> Unit) {
    TopAppBar(
        title = { Text(stringResource(R.string.scheduled_title)) },
        navigationIcon = {
            IconButton(onClick = onBack, modifier = Modifier.testTag(InboxTestTags.SCHEDULED_BACK)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.archived_back))
            }
        },
    )
}

@Composable
private fun ScheduledList(
    entries: List<ScheduledEntry>,
    now: Long,
    zone: ZoneId,
    onEdit: (Long) -> Unit,
    onCancel: (Long) -> Unit,
    onAction: (Long, RowAction) -> Unit,
) {
    LazyColumn(modifier = Modifier.fillMaxSize().testTag(InboxTestTags.SCHEDULED_LIST)) {
        items(items = entries, key = { it.message.id }) { entry ->
            ScheduledRow(
                entry = entry,
                now = now,
                zone = zone,
                onEdit = { onEdit(entry.message.id) },
                onCancel = { onCancel(entry.message.id) },
                onAction = { onAction(entry.message.id, it) },
            )
            HorizontalDivider()
        }
        item {
            Text(
                text = stringResource(R.string.scheduled_footer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp).testTag(InboxTestTags.SCHEDULED_FOOTER),
            )
        }
    }
}

@Composable
private fun ScheduledRow(
    entry: ScheduledEntry,
    now: Long,
    zone: ZoneId,
    onEdit: () -> Unit,
    onCancel: () -> Unit,
    onAction: (RowAction) -> Unit,
) {
    val message = entry.message
    val pending = message.state == ScheduledState.PENDING
    val tomorrow = stringResource(R.string.scheduled_tomorrow)
    val time = formatScheduledTime(message.fireAt, now, zone, tomorrow = tomorrow)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 72.dp)
                .then(if (pending) Modifier.clickable(onClick = onEdit) else Modifier)
                .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp)
                .testTag(InboxTestTags.scheduledRow(message.id)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = entry.displayName.ifBlank { stringResource(R.string.inbox_unknown_sender) },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = message.body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = statusLine(message.state, time),
                style = MaterialTheme.typography.labelMedium,
                color = if (pending) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag(InboxTestTags.scheduledStatus(message.id)),
            )
            val actions = actionsFor(message.state)
            if (actions.isNotEmpty()) {
                Row {
                    for (action in actions) {
                        TextButton(
                            onClick = { onAction(action) },
                            modifier = Modifier.testTag(InboxTestTags.scheduledAction(message.id, action.kind)),
                        ) { Text(stringResource(action.label)) }
                    }
                }
            }
        }
        if (pending) {
            IconButton(onClick = onCancel, modifier = Modifier.testTag(InboxTestTags.scheduledCancel(message.id))) {
                Icon(Icons.Filled.Close, stringResource(R.string.scheduled_cancel_action))
            }
        }
    }
}

@Composable
private fun statusLine(
    state: ScheduledState,
    time: String,
): String =
    when (state) {
        ScheduledState.FAILED -> stringResource(R.string.scheduled_status_failed, time)
        ScheduledState.MISSED -> stringResource(R.string.scheduled_status_missed, time)
        ScheduledState.INTERRUPTED -> stringResource(R.string.scheduled_status_interrupted, time)
        else -> stringResource(R.string.scheduled_status_pending, time)
    }

@Composable
private fun Message(
    title: Int,
    explanation: Int?,
    tag: String,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (explanation != null) {
            Text(
                text = stringResource(explanation),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun NoticeBar(
    notice: ScheduledNotice?,
    onDismiss: () -> Unit,
) {
    if (notice == null) return

    LaunchedEffect(notice) {
        delay(NOTICE_MS)
        onDismiss()
    }
    Snackbar(modifier = Modifier.padding(16.dp).testTag(InboxTestTags.SCHEDULED_NOTICE)) {
        Text(
            stringResource(
                when (notice) {
                    ScheduledNotice.NO_LONGER_PENDING -> R.string.scheduled_notice_gone
                    ScheduledNotice.COULD_NOT_SAVE -> R.string.scheduled_notice_not_saved
                    ScheduledNotice.RECIPIENT_BLOCKED -> R.string.scheduled_notice_blocked
                },
            ),
        )
    }
}

internal const val NONE = -1L
private const val NOTICE_MS = 5_000L
