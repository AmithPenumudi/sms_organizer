package app.smsorganizer.feature.conversation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.smsorganizer.core.designsystem.openExactAlarmSettings
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.feature.conversation.components.ThreadOrganise

/**
 * Wires [ConversationViewModel] to [ConversationScreen] (docs/03 §2).
 *
 * @param onBack navigation, which is the composition root's job. Everything
 *   else the user can do here is the ViewModel's: sending, choosing a SIM,
 *   retrying a message that failed and asking again for one still at the
 *   carrier. Selecting messages, deleting them and marking them read go
 *   to [ConversationViewModel.selection], which holds that state and its
 *   undo timer (step 1.7d).
 * @param onSenderBlocked called once the block has been asked for (FR-M12,
 *   step 1.6d), so that the thread is left behind. Navigation, so the route
 *   does not decide it: a screen that looked exactly the same after a block
 *   would say nothing happened, and the thread is no longer in the inbox the
 *   user would back out to.
 * @param onForward the other navigation, and the second thing this route does
 *   not hand to the ViewModel (step 1.7b): forwarding a message opens the
 *   composer with its words in it, so there is nothing for a ViewModel to do
 *   and nothing written until the user has chosen a recipient there
 *   (TC-FWD-01).
 * @param openAt the message to open the thread at, which a search result
 *   carries and nothing else does (TC-SRCH-01).
 */
@Composable
fun ConversationRoute(
    viewModel: ConversationViewModel,
    onBack: () -> Unit,
    onSenderBlocked: () -> Unit,
    onForward: (Message) -> Unit,
    modifier: Modifier = Modifier,
    openAt: MessageRef? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val blockWarning by viewModel.blocking.warning.collectAsStateWithLifecycle()
    val context = LocalContext.current

    blockWarning?.let { asked ->
        BlockWarningDialog(
            impact = asked.impact,
            onConfirm = { viewModel.blocking.confirm(onSenderBlocked) },
            onCancel = viewModel.blocking::cancel,
        )
    }

    ConversationScreen(
        state = state,
        onBack = onBack,
        onDraftChange = viewModel::onDraftChange,
        onSelectSim = viewModel::onSelectSim,
        onSend = viewModel::onSend,
        onRetry = viewModel::onRetry,
        onDownload = viewModel::onDownload,
        onBlockSender = { viewModel.onBlockSender(onSenderBlocked) },
        onDismissBlockRefused = viewModel::onBlockRefusedDismissed,
        onForward = onForward,
        // Straight to the selection rather than through five more methods on
        // the ViewModel: `MessageSelection` is the ViewModel's own state, it is
        // `internal` to this module, and the five delegating methods would put
        // `ConversationViewModel` over detekt's eleven-function limit for no
        // gain (step 1.7d).
        onToggleSelection = viewModel.selection::toggle,
        onClearSelection = viewModel.selection::clear,
        onDeleteSelected = viewModel.selection::deleteSelected,
        onMarkSelectedRead = viewModel.selection::markSelectedRead,
        onMarkSelectedUnread = viewModel.selection::markSelectedUnread,
        onUndoDelete = viewModel.selection::undoDelete,
        onWhyThisCategory = viewModel::onWhyThisCategory,
        onDismissWhy = viewModel.why::dismiss,
        // Only a thread the user can send in can schedule in (read-only mode disables both).
        onSchedule = viewModel::onSchedule,
        exactAllowed = viewModel.scheduling::canScheduleExact,
        onOpenExactSettings = { openExactAlarmSettings(context) },
        onDismissScheduleNotice = viewModel.scheduling::dismiss,
        organise =
            ThreadOrganise(
                isPinned = state.isPinned,
                onPin = { viewModel.organise.setPinned(!state.isPinned) },
                isMuted = state.isMuted,
                onMute = { viewModel.organise.setMuted(!state.isMuted) },
                // The thread leaves the inbox, so the screen goes with it: the way back is the Archived folder.
                onArchive = {
                    viewModel.organise.archive()
                    onBack()
                },
            ),
        modifier = modifier,
        openAt = openAt,
    )
}
