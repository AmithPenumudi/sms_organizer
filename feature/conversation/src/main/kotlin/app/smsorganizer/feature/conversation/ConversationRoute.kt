package app.smsorganizer.feature.conversation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Wires [ConversationViewModel] to [ConversationScreen] (docs/03 §2).
 *
 * @param onBack navigation, which is the composition root's job. There is
 *   nothing else to hand out yet: sending is step 1.4 and deleting is 1.6, so
 *   leaving is the only thing the user can do from here.
 */
@Composable
fun ConversationRoute(
    viewModel: ConversationViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    ConversationScreen(
        state = state,
        onBack = onBack,
        modifier = modifier,
    )
}
