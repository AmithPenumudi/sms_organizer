package app.smsorganizer.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Wires [BlockedViewModel] to [BlockedScreen] (docs/03 §2).
 *
 * @param onOpenConversation navigation, which is the composition root's job.
 * @param onBack the same, out of the folder.
 */
@Composable
fun BlockedRoute(
    viewModel: BlockedViewModel,
    onOpenConversation: (Long) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    BlockedScreen(
        state = state,
        onEvent = { event ->
            when (event) {
                is BlockedEvent.OpenConversation -> onOpenConversation(event.threadId)
                is BlockedEvent.Unblock -> viewModel.onUnblock(event.senders)
                BlockedEvent.Back -> onBack()
            }
        },
        modifier = modifier,
    )
}
