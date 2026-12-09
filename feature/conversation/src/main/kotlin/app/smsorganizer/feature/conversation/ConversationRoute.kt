package app.smsorganizer.feature.conversation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.smsorganizer.core.model.MessageRef

/**
 * Wires [ConversationViewModel] to [ConversationScreen] (docs/03 §2).
 *
 * @param onBack navigation, which is the composition root's job. Everything
 *   else the user can do here is the ViewModel's: sending, choosing a SIM,
 *   retrying a message that failed and asking again for one still at the
 *   carrier. Deleting is step 1.6c.
 * @param onSenderBlocked called once the block has been asked for (FR-M12,
 *   step 1.6d), so that the thread is left behind. Navigation, so the route
 *   does not decide it: a screen that looked exactly the same after a block
 *   would say nothing happened, and the thread is no longer in the inbox the
 *   user would back out to.
 * @param openAt the message to open the thread at, which a search result
 *   carries and nothing else does (TC-SRCH-01).
 */
@Composable
fun ConversationRoute(
    viewModel: ConversationViewModel,
    onBack: () -> Unit,
    onSenderBlocked: () -> Unit,
    modifier: Modifier = Modifier,
    openAt: MessageRef? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    ConversationScreen(
        state = state,
        onBack = onBack,
        onDraftChange = viewModel::onDraftChange,
        onSelectSim = viewModel::onSelectSim,
        onSend = viewModel::onSend,
        onRetry = viewModel::onRetry,
        onDownload = viewModel::onDownload,
        onBlockSender = {
            viewModel.onBlockSender()
            onSenderBlocked()
        },
        modifier = modifier,
        openAt = openAt,
    )
}
