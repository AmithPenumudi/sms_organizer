package app.smsorganizer.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.domain.DeviceLockCapability
import app.smsorganizer.core.model.AppLockSettings

/**
 * FR-P1 (ADR-0027): the app lock. Off by default. The switch cannot be turned **on** while the
 * phone has no screen lock (and says what to do instead); the grace periods are presets, as
 * auto-clean's days are, and shown only while the lock is on.
 */
@Composable
internal fun LockSection(
    state: SettingsUiState,
    onEvent: (SettingsEvent) -> Unit,
) {
    val lock = state.appLock
    val blocked = !lock.enabled && state.lockCapability != DeviceLockCapability.AVAILABLE
    LockHeader(text = stringResource(R.string.settings_lock))
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .toggleable(
                    value = lock.enabled,
                    enabled = !blocked,
                    onValueChange = { onEvent(SettingsEvent.ChooseAppLock(lock.copy(enabled = it))) },
                    role = Role.Switch,
                ).heightIn(min = 48.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag(LockTestTags.SWITCH),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.settings_lock_title),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = lock.enabled, onCheckedChange = null, enabled = !blocked)
    }
    if (lock.enabled) {
        GraceChoices(selected = lock.graceSeconds, onChoose = {
            onEvent(SettingsEvent.ChooseAppLock(lock.copy(graceSeconds = it)))
        })
    }
    when {
        blocked && state.lockCapability == DeviceLockCapability.NEEDS_SCREEN_LOCK -> {
            Note(R.string.settings_lock_needs_screen_lock, LockTestTags.NEEDS_SCREEN_LOCK)
        }

        blocked -> {
            Note(R.string.settings_lock_unavailable, LockTestTags.UNAVAILABLE)
        }
    }
    Note(R.string.settings_lock_explanation, LockTestTags.EXPLANATION)
}

@Composable
private fun Note(
    text: Int,
    tag: String,
) {
    Text(
        text = stringResource(text),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag(tag),
    )
}

/** The grace periods as chips in a row that wraps (NFR-7), by the number of seconds stored. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GraceChoices(
    selected: Int,
    onChoose: (Int) -> Unit,
) {
    FlowRow(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (seconds in AppLockSettings.GRACE_CHOICES) {
            FilterChip(
                selected = seconds == selected,
                onClick = { onChoose(seconds) },
                label = { Text(stringResource(graceLabel(seconds))) },
                modifier = Modifier.testTag(LockTestTags.grace(seconds)),
            )
        }
    }
}

private const val THIRTY_SECONDS = 30
private const val ONE_MINUTE = 60
private const val FIVE_MINUTES = 300

private fun graceLabel(seconds: Int): Int =
    when (seconds) {
        0 -> R.string.settings_lock_grace_0
        THIRTY_SECONDS -> R.string.settings_lock_grace_30
        ONE_MINUTE -> R.string.settings_lock_grace_60
        FIVE_MINUTES -> R.string.settings_lock_grace_300
        else -> R.string.settings_lock_grace_900
    }

/**
 * The same heading as the other sections' (`SectionHeader` is private to the screen file, which this step does not
 * edit).
 */
@Composable
private fun LockHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 8.dp),
    )
}
