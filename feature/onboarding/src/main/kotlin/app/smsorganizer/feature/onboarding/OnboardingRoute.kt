package app.smsorganizer.feature.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Wires [OnboardingViewModel] to [OnboardingScreen] (docs/03 §2).
 *
 * @param onRequestDefaultSmsApp launches the role request. It is a parameter
 *   rather than something the ViewModel does, because asking for the role means
 *   starting an `Intent` built from `RoleManager`, and a feature module may not
 *   see `core:telephony` (docs/03 §1). The composition root supplies it.
 */
@Composable
fun OnboardingRoute(
    viewModel: OnboardingViewModel,
    onRequestDefaultSmsApp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    // docs/02 §4.5: check the role on every resume, not only on the broadcast.
    // This is also what makes the screen correct after the role dialog closes,
    // whichever way the user dismissed it.
    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose { }
    }

    OnboardingScreen(
        state = state,
        onEvent = { event ->
            when (event) {
                OnboardingEvent.RequestDefaultSmsApp -> onRequestDefaultSmsApp()
            }
        },
        modifier = modifier,
    )
}
