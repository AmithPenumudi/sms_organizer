package app.smsorganizer.core.designsystem

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * Whether a call is in progress (FR-S10, step 2.3b), provided once above the whole
 * app and read by every screen that can show a one-time code. A `CompositionLocal`
 * rather than a parameter on five screens and their ViewModels: it is one fact
 * about the phone, not part of any screen's state, and the same reason the theme
 * reaches every screen this way (`SmsOrganizerAppTheme`). Defaults to false, so a
 * screen drawn in a test or a preview shows no warning unless it is handed a call.
 */
val LocalCallInProgress: ProvidableCompositionLocal<Boolean> = compositionLocalOf { false }

/**
 * Whether one-time codes are to be masked right now (FR-S11): a call is in progress
 * **and** the user has switched masking on (`OtpMasking`). Provided beside
 * [LocalCallInProgress] and defaulting to false for the same reason; read by every
 * place that draws a message's words.
 */
val LocalMaskOtp: ProvidableCompositionLocal<Boolean> = compositionLocalOf { false }

/** Test tag of [CallWarningBanner]. */
const val CALL_WARNING_TAG = "callWarning"

/**
 * The warning above anything that can show a one-time code while a call is in
 * progress (FR-S10): nothing at all when there is no call (TC-CALL-04).
 *
 * **Advice, never an accusation.** The app knows a call is in progress and not who
 * is on it, so the words say what is true of every genuine caller -- none of them
 * asks for a code -- and do not say the caller is a fraud (`docs/06` §2.3).
 *
 * A live region, so TalkBack says it when it appears -- the moment it matters.
 */
@Composable
fun CallWarningBanner(modifier: Modifier = Modifier) {
    if (!LocalCallInProgress.current) return

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag(CALL_WARNING_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.Warning,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(end = 12.dp),
        )
        Text(
            text = stringResource(R.string.call_warning),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
