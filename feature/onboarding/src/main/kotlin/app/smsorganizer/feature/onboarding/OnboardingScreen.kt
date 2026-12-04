package app.smsorganizer.feature.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.smsorganizer.feature.onboarding.components.ReadOnlyBanner

/**
 * Onboarding, which is also the read-only-mode screen: it explains why the app
 * needs the SMS role, asks for it, and says so when it does not have it
 * (FR-M1, FR-M13).
 *
 * Stateless, as docs/03 §2 requires: state in, events out, no ViewModel here.
 */
@Composable
fun OnboardingScreen(
    state: OnboardingUiState,
    onEvent: (OnboardingEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(R.string.onboarding_title),
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            text = stringResource(R.string.onboarding_explanation),
            style = MaterialTheme.typography.bodyLarge,
        )

        if (state.isReadOnly) {
            ReadOnlyBanner()
        }

        when {
            state.canRequestDefaultSmsApp -> {
                Button(
                    onClick = { onEvent(OnboardingEvent.RequestDefaultSmsApp) },
                    // docs/10 §5.2: 48 dp minimum touch target.
                    modifier =
                        Modifier
                            .heightIn(min = 48.dp)
                            .testTag(OnboardingTestTags.SET_DEFAULT_BUTTON),
                ) {
                    Text(text = stringResource(R.string.onboarding_set_default))
                }
            }

            state.isReadOnly -> {
                Text(
                    text = stringResource(R.string.onboarding_role_unavailable),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            else -> {
                Text(
                    text = stringResource(R.string.onboarding_is_default),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag(OnboardingTestTags.IS_DEFAULT_CONFIRMATION),
                )
            }
        }
    }
}
