package app.smsorganizer.feature.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.isDarkTheme
import app.smsorganizer.core.model.ThemePreference

/**
 * Settings (step 1.8), holding the one preference phase 1 has: light, dark or
 * follow the system (FR-U1).
 *
 * Stateless, as docs/03 §2 requires: state in, events out, no ViewModel here.
 *
 * It is a screen for one choice because of what comes next, not because one
 * choice needs a screen: auto-clean (FR-S8) and the app lock (FR-P1) each need
 * somewhere to live, and adding the second preference to a screen that exists
 * costs a row. docs/06 §1.8 is the argument in full.
 *
 * What it does **not** hold, on purpose: the Blocked folder, which is in this
 * module and reached from the inbox's own overflow (step 1.6d). A second way in
 * is not a feature while there is only one thing in this screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onEvent: (SettingsEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    state.confirming?.let { asked ->
        AutoCleanConfirmDialog(
            confirmation = asked,
            onConfirm = { onEvent(SettingsEvent.ConfirmAutoClean) },
            onCancel = { onEvent(SettingsEvent.CancelAutoClean) },
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = { SettingsTopBar(onBack = { onEvent(SettingsEvent.Back) }) },
    ) { insets ->
        Column(
            modifier =
                Modifier
                    .padding(insets)
                    .fillMaxSize()
                    // A second section means the first can push it off a short screen,
                    // and at font scale 2 (NFR-7) it does: without the scroll the
                    // Privacy switch below the theme choices is simply unreachable.
                    .verticalScroll(rememberScrollState()),
        ) {
            SectionHeader(text = stringResource(R.string.settings_appearance))
            ThemeChoices(
                selected = state.theme,
                onChoose = { theme -> onEvent(SettingsEvent.ChooseTheme(theme)) },
            )
            Text(
                text = stringResource(R.string.settings_theme_explanation),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            NotificationSection(state = state, onEvent = onEvent)
            SectionHeader(text = stringResource(R.string.settings_clean))
            AutoCleanSection(
                settings = state.autoClean,
                checkFailed = state.autoCleanCheckFailed,
                canReadContacts = state.canReadContacts,
                onChange = { onEvent(SettingsEvent.ChooseAutoClean(it)) },
                onReviewBlocked = { onEvent(SettingsEvent.ReviewBlockedClean) },
            )
            BackupEntry(onOpen = { onEvent(SettingsEvent.OpenBackup) })
            PrivacySection(maskOtp = state.maskOtpDuringCall, onEvent = onEvent)
            LockSection(state = state, onEvent = onEvent)
        }
    }
}

/** The way into the Backup screen (FR-B1, step 2.7a): a heading, one button and one plain sentence. */
@Composable
private fun ColumnScope.BackupEntry(onOpen: () -> Unit) {
    SectionHeader(text = stringResource(R.string.settings_backup))
    TextButton(onClick = onOpen, modifier = Modifier.padding(horizontal = 8.dp).testTag(SettingsTestTags.BACKUP)) {
        Text(stringResource(R.string.settings_backup_open))
    }
    Text(
        text = stringResource(R.string.settings_backup_explanation),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** The Privacy section: the mask switch and what it does, and where scheduled messages are kept. */
@Composable
private fun ColumnScope.PrivacySection(
    maskOtp: Boolean,
    onEvent: (SettingsEvent) -> Unit,
) {
    SectionHeader(text = stringResource(R.string.settings_privacy))
    MaskOtpSwitch(
        checked = maskOtp,
        onCheckedChange = { onEvent(SettingsEvent.ChooseMaskOtp(it)) },
    )
    Text(
        text = stringResource(R.string.settings_mask_otp_explanation),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
    Text(
        text = stringResource(R.string.settings_scheduled_storage),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier =
            Modifier
                .padding(
                    horizontal = 16.dp,
                    vertical = 8.dp,
                ).testTag(SettingsTestTags.SCHEDULED_STORAGE),
    )
}

/**
 * FR-S11, off by default: hide one-time codes while a call is in progress. The
 * whole row is the target, as the theme rows are, and the switch itself is not a
 * second one (`onCheckedChange = null`).
 */
@Composable
private fun MaskOtpSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .toggleable(value = checked, onValueChange = onCheckedChange, role = Role.Switch)
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag(SettingsTestTags.MASK_OTP),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.settings_mask_otp),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = null)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsTopBar(onBack: () -> Unit) {
    TopAppBar(
        title = { Text(stringResource(R.string.settings_title)) },
        navigationIcon = {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag(SettingsTestTags.BACK),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    // No words of its own, so it carries what TalkBack reads
                    // (TC-UI-03). AutoMirrored so it points the right way in a
                    // right-to-left locale.
                    contentDescription = stringResource(R.string.settings_back),
                )
            }
        },
    )
}

/**
 * The three choices of FR-U1, in the order a user reads them: the two explicit
 * ones and then the one that defers to the phone.
 *
 * A radio group and not a switch or a dropdown, because there are exactly three
 * mutually exclusive answers and all three fit on the screen -- so the user can
 * see what they did not choose, which a dropdown hides.
 *
 * `selectableGroup` and `Role.RadioButton` are what make TalkBack say "2 of 3,
 * selected" instead of reading three unrelated buttons (NFR-7). The
 * [RadioButton] itself takes `onClick = null`: the whole row is the target, so
 * the button must not be a second one inside it.
 */
@Composable
private fun ThemeChoices(
    selected: ThemePreference,
    onChoose: (ThemePreference) -> Unit,
) {
    Column(modifier = Modifier.selectableGroup().testTag(SettingsTestTags.THEME_GROUP)) {
        ThemeChoice(ThemePreference.LIGHT, R.string.settings_theme_light, selected, onChoose)
        ThemeChoice(ThemePreference.DARK, R.string.settings_theme_dark, selected, onChoose)
        ThemeChoice(ThemePreference.FOLLOW_SYSTEM, R.string.settings_theme_system, selected, onChoose)
    }
}

/** One row of [ThemeChoices]: a radio, a label, and the whole row as the target. */
@Composable
private fun ThemeChoice(
    theme: ThemePreference,
    @StringRes label: Int,
    selected: ThemePreference,
    onChoose: (ThemePreference) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .selectable(
                    selected = theme == selected,
                    onClick = { onChoose(theme) },
                    role = Role.RadioButton,
                )
                // docs/10 §5.2: 48 dp is the floor for anything tappable, and
                // heightIn rather than height because a label at a large font
                // scale needs more than that.
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag(SettingsTestTags.theme(theme)),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = theme == selected, onClick = null)
        Text(text = stringResource(label), style = MaterialTheme.typography.bodyLarge)
    }
}

/** A group's name. One for now; 2.3 and 2.8 add the others around it. */
@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 8.dp),
    )
}

@Preview(name = "Settings", showBackground = true)
@Composable
private fun SettingsScreenPreview() {
    SmsOrganizerTheme(dynamicColor = false) {
        SettingsScreen(state = SettingsUiState(theme = ThemePreference.FOLLOW_SYSTEM), onEvent = {})
    }
}

/**
 * The preview that is the point of the step: the setting, not the system, is
 * what makes this dark (**TC-THEME-04**). The IDE's preview pane runs it in
 * whatever mode the host is in, and it is dark either way.
 */
@Preview(name = "Settings, dark by setting", showBackground = true)
@Composable
private fun SettingsScreenDarkPreview() {
    SmsOrganizerTheme(darkTheme = isDarkTheme(ThemePreference.DARK), dynamicColor = false) {
        SettingsScreen(state = SettingsUiState(theme = ThemePreference.DARK), onEvent = {})
    }
}
