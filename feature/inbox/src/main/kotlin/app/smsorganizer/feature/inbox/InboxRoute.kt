package app.smsorganizer.feature.inbox

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Wires [InboxViewModel] to [InboxScreen] (docs/03 §2).
 *
 * @param onOpenConversation navigation, which is the composition root's job.
 * @param onComposeNew the same, for a message to somebody who is not already a
 *   thread (step 1.4e).
 * @param onSearch the same again, for the search screen (step 1.6a).
 * @param onOpenBlocked the same again, for the Blocked folder (step 1.6d).
 */
@Composable
fun InboxRoute(
    viewModel: InboxViewModel,
    onOpenConversation: (Long) -> Unit,
    onComposeNew: () -> Unit,
    onSearch: () -> Unit,
    onOpenBlocked: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    InboxScreen(
        state = state,
        onEvent = { event ->
            when (event) {
                is InboxEvent.OpenConversation -> onOpenConversation(event.threadId)
                InboxEvent.ComposeNew -> onComposeNew()
                InboxEvent.Search -> onSearch()
                InboxEvent.OpenBlocked -> onOpenBlocked()
            }
        },
        modifier = modifier,
    )
}
