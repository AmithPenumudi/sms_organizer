package app.smsorganizer.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.smsorganizer.core.model.MessageChannelId

/**
 * Wires [SettingsViewModel] to [SettingsScreen] (docs/03 §2).
 *
 * @param onBack navigation, which is the composition root's job.
 * @param onOpenBackup the same, for the Backup screen (step 2.7a).
 * @param onOpenSystemNotificationSettings the same again, out to Android's own notification
 *   settings for one channel, or for the app as a whole when the channel is null (FR-S12). The
 *   `Intent` is built in `:app`: this module may not see `core:notifications`, and a feature that
 *   started activities of its own would be deciding navigation (docs/03 §2).
 */
@Composable
fun SettingsRoute(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenSystemNotificationSettings: (MessageChannelId?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    // The user may have gone to Android's settings to set a screen lock (FR-P1): ask again when the screen is back in
    // front.
    // Here and not in the screen, so the screen's own events stay exactly what the user did.
    // The same for FR-S12: the user may have gone to Android's settings to turn a channel back on,
    // and this screen is the one that would otherwise still be showing it blocked.
    LifecycleResumeEffect(viewModel) {
        viewModel.onRefreshLockCapability()
        viewModel.onRefreshNotificationCapability()
        viewModel.onRefreshContactsAccess()
        onPauseOrDispose {}
    }

    SettingsScreen(
        state = state,
        onEvent = { event ->
            when (event) {
                is SettingsEvent.ChooseTheme -> {
                    viewModel.onChooseTheme(event.theme)
                }

                is SettingsEvent.ChooseMaskOtp -> {
                    viewModel.onChooseMaskOtp(event.enabled)
                }

                is SettingsEvent.ChooseAutoClean -> {
                    viewModel.onChooseAutoClean(event.settings)
                }

                SettingsEvent.ReviewBlockedClean -> {
                    viewModel.onReviewBlockedClean()
                }

                SettingsEvent.ConfirmAutoClean -> {
                    viewModel.onConfirmAutoClean()
                }

                SettingsEvent.CancelAutoClean -> {
                    viewModel.onCancelAutoClean()
                }

                is SettingsEvent.ChooseAppLock -> {
                    viewModel.onChooseAppLock(event.settings)
                }

                is SettingsEvent.ChooseChannelEnabled -> {
                    viewModel.onChooseChannelEnabled(event.channel, event.enabled)
                }

                is SettingsEvent.OpenSystemNotificationSettings -> {
                    onOpenSystemNotificationSettings(event.channel)
                }

                SettingsEvent.OpenBackup -> {
                    onOpenBackup()
                }

                SettingsEvent.Back -> {
                    onBack()
                }
            }
        },
        modifier = modifier,
    )
}
