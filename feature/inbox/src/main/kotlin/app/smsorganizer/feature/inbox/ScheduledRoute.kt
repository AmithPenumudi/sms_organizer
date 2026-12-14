package app.smsorganizer.feature.inbox

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.smsorganizer.core.designsystem.openExactAlarmSettings

/**
 * Wires [ScheduledViewModel] to [ScheduledScreen]. **Resumed means read again**: the user grants exact alarms on a
 * system
 * page and returns here, and nothing is delivered to a screen when they do.
 */
@Composable
fun ScheduledRoute(
    viewModel: ScheduledViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshExact() }

    ScheduledScreen(
        state = state,
        onBack = onBack,
        onEdit = viewModel::onEdit,
        onCancel = viewModel::onCancel,
        onSendNow = viewModel::onSendNow,
        onDiscard = viewModel::onDiscard,
        onOpenExactSettings = { openExactAlarmSettings(context) },
        onDismissNotice = viewModel::onNoticeDismissed,
        modifier = modifier,
    )
}
