package app.smsorganizer.feature.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.smsorganizer.core.designsystem.openExactAlarmSettings

/**
 * Wires [ComposeViewModel] to [ComposeScreen] (docs/03 §2).
 *
 * @param onBack navigation, which is the composition root's job.
 * @param onSent the thread a sent message landed in, for the graph to open. The
 *   user wrote to a number, not to a thread, and only the provider can say
 *   which thread that number belongs to -- so where to go next is not known
 *   until the message has been written.
 */
@Composable
fun ComposeRoute(
    viewModel: ComposeViewModel,
    onBack: () -> Unit,
    onSent: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val sentThreadId by viewModel.sentThreadId.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(sentThreadId) {
        sentThreadId?.let { threadId ->
            // Cleared as well as acted on, because this is a one-shot event
            // held as state: left set, it would fire again on the next
            // recomposition and ask for the same thread twice. Which of the two
            // calls comes first makes no difference -- nothing between them
            // suspends -- so the clear is written first to keep the pair
            // readable as "take it, then use it".
            viewModel.onThreadOpened()
            onSent(threadId)
        }
    }

    ComposeScreen(
        state = state,
        onBack = onBack,
        onRecipientChange = viewModel::onRecipientChange,
        onDraftChange = viewModel::onDraftChange,
        onSelectSim = viewModel::onSelectSim,
        onSend = viewModel::onSend,
        onSchedule = viewModel::onSchedule,
        exactAllowed = viewModel::canScheduleExact,
        onOpenExactSettings = { openExactAlarmSettings(context) },
        onDismissScheduleNotice = viewModel::onScheduleNoticeDismissed,
        onOpenFailed = viewModel::onOpenFailed,
        modifier = modifier,
    )
}
