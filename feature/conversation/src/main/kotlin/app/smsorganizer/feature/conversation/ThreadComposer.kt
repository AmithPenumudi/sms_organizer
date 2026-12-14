package app.smsorganizer.feature.conversation

import androidx.compose.runtime.Composable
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
