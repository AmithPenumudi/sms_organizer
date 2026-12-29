package app.smsorganizer.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.model.AutoCleanSettings
import java.text.NumberFormat

/**
 * FR-S8's two switches (ADR-0021): old one-time codes, and old promotions, each with
 * its own N chosen from a few presets (a free number field is a typo away from "1").
 * A change that could delete messages the user has not been shown the count of does
 * not take effect until [AutoCleanConfirmDialog] is confirmed; the view model decides
 * which, and this only reports what was asked.
 *
 * Without contacts access (step 2.16, ADR-0044) a switch cannot be turned on and there are no days to choose,
 * and a line says why. One already on can still be turned off.
 */
@Composable
internal fun AutoCleanSection(
    settings: AutoCleanSettings,
    checkFailed: Boolean,
    canReadContacts: Boolean,
    onChange: (AutoCleanSettings) -> Unit,
    onReviewBlocked: () -> Unit,
) {
    if (!canReadContacts) NeedsContacts()
    CleanSwitch(
        title = R.string.settings_clean_otp,
        explanation = R.string.settings_clean_otp_explanation,
        checked = settings.otpEnabled,
        enabled = canReadContacts || settings.otpEnabled,
        tag = SettingsTestTags.CLEAN_OTP,
        onCheckedChange = { onChange(settings.copy(otpEnabled = it)) },
    )
    if (canReadContacts && settings.otpEnabled) {
        DayChoices(
            choices = AutoCleanSettings.OTP_DAY_CHOICES,
            selected = settings.otpDays,
            tag = SettingsTestTags::cleanOtpDays,
            onChoose = { onChange(settings.copy(otpDays = it)) },
        )
    }
    CleanSwitch(
        title = R.string.settings_clean_promo,
        explanation = R.string.settings_clean_promo_explanation,
        checked = settings.promoEnabled,
        enabled = canReadContacts || settings.promoEnabled,
        tag = SettingsTestTags.CLEAN_PROMO,
        onCheckedChange = { onChange(settings.copy(promoEnabled = it)) },
    )
    if (canReadContacts && settings.promoEnabled) {
        DayChoices(
            choices = AutoCleanSettings.PROMO_DAY_CHOICES,
            selected = settings.promoDays,
            tag = SettingsTestTags::cleanPromoDays,
            onChoose = { onChange(settings.copy(promoDays = it)) },
        )
    }
    BlockedNotice(
        offerCount = canReadContacts && settings.anyEnabled && !settings.blockedCountSeen,
        onReview = onReviewBlocked,
    )
    if (checkFailed) {
        Text(
            text = stringResource(R.string.settings_clean_check_failed),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier =
                Modifier
                    .padding(
                        horizontal = 16.dp,
                        vertical = 8.dp,
                    ).testTag(SettingsTestTags.CLEAN_CHECK_FAILED),
        )
    }
}

/** Why the switches are unavailable (step 2.16). */
@Composable
private fun NeedsContacts() {
    Text(
        text = stringResource(R.string.settings_clean_needs_contacts),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        modifier =
            Modifier
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag(SettingsTestTags.CLEAN_NEEDS_CONTACTS),
    )
}

/** What the two switches do to the Blocked folder (step 2.17), and the count for one that has not shown it. */
@Composable
private fun BlockedNotice(
    offerCount: Boolean,
    onReview: () -> Unit,
) {
    Text(
        text = stringResource(R.string.settings_clean_blocked_explanation),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
    if (offerCount) {
        Text(
            text = stringResource(R.string.settings_clean_blocked_waiting),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        TextButton(
            onClick = onReview,
            modifier = Modifier.padding(horizontal = 8.dp).testTag(SettingsTestTags.CLEAN_REVIEW_BLOCKED),
        ) {
            Text(stringResource(R.string.settings_clean_blocked_review))
        }
    }
}

@Composable
private fun CleanSwitch(
    title: Int,
    explanation: Int,
    checked: Boolean,
    enabled: Boolean,
    tag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Column {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    // The row is what is pressed, so it is what has to say it is unavailable.
                    .toggleable(value = checked, enabled = enabled, onValueChange = onCheckedChange, role = Role.Switch)
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag(tag),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(title),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            Switch(checked = checked, onCheckedChange = null, enabled = enabled)
        }
        Text(
            text = stringResource(explanation),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}

/** "older than N days" as presets, in a row that **wraps** rather than squeezes or hides one off the edge (NFR-7). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DayChoices(
    choices: List<Int>,
    selected: Int,
    tag: (Int) -> String,
    onChoose: (Int) -> Unit,
) {
    FlowRow(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (days in choices) {
            FilterChip(
                selected = days == selected,
                onClick = { onChoose(days) },
                label = { Text(pluralStringResource(R.plurals.settings_clean_days, days, days)) },
                modifier = Modifier.testTag(tag(days)),
            )
        }
    }
}

/**
 * The number, before the change (ADR-0021): how many messages the cleaner would delete
 * **now**, and that it cannot be undone. The only way a change that enlarges what is
 * deleted takes effect.
 */
@Composable
internal fun AutoCleanConfirmDialog(
    confirmation: AutoCleanConfirmation,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val count = confirmation.count.total
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag(SettingsTestTags.CLEAN_CONFIRM),
        title = {
            Text(
                pluralStringResource(
                    R.plurals.settings_clean_confirm_title,
                    count,
                    NumberFormat.getIntegerInstance().format(count),
                ),
            )
        },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.settings_clean_confirm_body),
                    modifier = Modifier.testTag(SettingsTestTags.CLEAN_CONFIRM_BODY),
                )
                val blocked = confirmation.count.blocked
                Text(
                    text =
                        pluralStringResource(
                            R.plurals.settings_clean_confirm_blocked,
                            blocked,
                            NumberFormat.getIntegerInstance().format(blocked),
                        ),
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag(SettingsTestTags.CLEAN_CONFIRM_YES)) {
                Text(stringResource(R.string.settings_clean_confirm_yes))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag(SettingsTestTags.CLEAN_CONFIRM_NO)) {
                Text(stringResource(R.string.settings_clean_confirm_no))
            }
        },
    )
}
