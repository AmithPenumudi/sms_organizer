package app.smsorganizer.feature.onboarding.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.smsorganizer.feature.onboarding.OnboardingTestTags
import app.smsorganizer.feature.onboarding.R

/**
 * FR-M13: shown whenever the app is not the default SMS app, to say why nothing
 * can be sent, received or deleted (docs/02 §4.5).
 *
 * No button here in phase 1.1: onboarding is the only screen there is, and the
 * "Set as default SMS app" button sits right below the banner. The inbox and
 * conversation screens in step 1.2 need the same banner *with* a "Make default"
 * action, and that is when it moves to `core:designsystem` and grows one -- with
 * a caller to justify it.
 */
@Composable
fun ReadOnlyBanner(modifier: Modifier = Modifier) {
    Card(
        modifier =
            modifier
                .fillMaxWidth()
                .testTag(OnboardingTestTags.READ_ONLY_BANNER),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.onboarding_read_only_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(R.string.onboarding_read_only_message),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
