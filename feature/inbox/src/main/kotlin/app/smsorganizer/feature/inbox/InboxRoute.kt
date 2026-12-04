package app.smsorganizer.feature.inbox

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Wires [InboxViewModel] to [InboxScreen] (docs/03 §2).
 *
 * @param onOpenConversation navigation, which is the composition root's job.
 *   The conversation screen itself arrives in step 1.2c.
 */
@Composable
fun InboxRoute(
    viewModel: InboxViewModel,
    onOpenConversation: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    InboxScreen(
        state = state,
        onEvent = { event ->
            when (event) {
                is InboxEvent.OpenConversation -> onOpenConversation(event.threadId)
            }
        },
        modifier = modifier,
    )
}
