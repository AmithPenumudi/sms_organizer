package app.smsorganizer.feature.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.smsorganizer.core.model.MessageRef

/**
 * Wires [SearchViewModel] to [SearchScreen] (docs/03 §2).
 *
 * @param onOpenResult navigation, which is the composition root's job: the
 *   thread to open, and which message in it to open at (TC-SRCH-01).
 */
@Composable
fun SearchRoute(
    viewModel: SearchViewModel,
    onOpenResult: (threadId: Long, openAt: MessageRef) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    SearchScreen(
        state = state,
        onQueryChange = viewModel::onQueryChange,
        onOpenResult = { result -> onOpenResult(result.threadId, result.ref) },
        onBack = onBack,
        modifier = modifier,
    )
}
