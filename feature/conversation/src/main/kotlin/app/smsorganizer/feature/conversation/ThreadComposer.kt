package app.smsorganizer.feature.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.components.MessageComposer
import app.smsorganizer.core.designsystem.components.ScheduleNoticeBar
import app.smsorganizer.feature.conversation.components.MessageUndoBar
import java.time.ZoneId

/** The composer at the foot of a thread (kept out of `ConversationScreen` for its length). */
@Composable
internal fun ThreadComposer(
    state: ConversationUiState,
    onDraftChange: (String) -> Unit,
    onSelectSim: (Int) -> Unit,
    onSend: () -> Unit,
    onSchedule: ((Long) -> Unit)?,
    exactAllowed: () -> Boolean,
    onOpenExactSettings: () -> Unit,
    now: Long,
) {
    Column {
        // Words, held as state, where the send was asked for (ADR-0059).
        if (state.replyNotStored) {
            Text(
                text = stringResource(R.string.conversation_reply_not_stored),
                color = MaterialTheme.colorScheme.error,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        MessageComposer(
            draft = state.draft,
            canSend = state.canSend,
            sims = state.sims,
            selectedSim = state.sendingSim,
            onDraftChange = onDraftChange,
            onSelectSim = onSelectSim,
            onSend = onSend,
            onSchedule = onSchedule,
            exactAllowed = exactAllowed,
            onOpenExactSettings = onOpenExactSettings,
            now = { now },
        )
    }
}

/** What the thread says in passing: a delete that can be undone, and the result of a schedule. */
@Composable
internal fun ThreadNotices(
    state: ConversationUiState,
    now: Long,
    zone: ZoneId,
    onUndoDelete: () -> Unit,
    onDismissScheduleNotice: () -> Unit,
) {
    MessageUndoBar(count = state.pendingCount, onUndoDelete = onUndoDelete)
    ScheduleNoticeBar(state.scheduleNotice, now, onDismissScheduleNotice, zone)
}
