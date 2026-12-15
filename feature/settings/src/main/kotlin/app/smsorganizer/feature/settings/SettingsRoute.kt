package app.smsorganizer.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Wires [SettingsViewModel] to [SettingsScreen] (docs/03 §2).
 *
 * @param onBack navigation, which is the composition root's job.
 * @param onOpenBackup the same, for the Backup screen (step 2.7a).
 */
@Composable
fun SettingsRoute(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onOpenBackup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    // The user may have gone to Android's settings to set a screen lock (FR-P1): ask again when the screen is back in
    // front.
    // Here and not in the screen, so the screen's own events stay exactly what the user did.
    LifecycleResumeEffect(viewModel) {
        viewModel.onRefreshLockCapability()
        onPauseOrDispose {}
    }

    SettingsScreen(
        state = state,
        onEvent = { event ->
            when (event) {
                is SettingsEvent.ChooseTheme -> viewModel.onChooseTheme(event.theme)
                is SettingsEvent.ChooseMaskOtp -> viewModel.onChooseMaskOtp(event.enabled)
                is SettingsEvent.ChooseAutoClean -> viewModel.onChooseAutoClean(event.settings)
                SettingsEvent.ConfirmAutoClean -> viewModel.onConfirmAutoClean()
                SettingsEvent.CancelAutoClean -> viewModel.onCancelAutoClean()
                is SettingsEvent.ChooseAppLock -> viewModel.onChooseAppLock(event.settings)
                SettingsEvent.OpenBackup -> onOpenBackup()
                SettingsEvent.Back -> onBack()
            }
        },
        modifier = modifier,
    )
}
