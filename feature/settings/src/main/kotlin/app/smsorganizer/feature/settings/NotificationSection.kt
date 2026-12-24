package app.smsorganizer.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.model.MessageChannelId

/**
 * FR-S12 (step 2.10, ADR-0041): a switch for each notification channel a message can arrive on,
 * and one row for the channel that has no switch.
 *
 * **Every row reads the system's state as well as the app's**, which is the whole reason this is
 * not four plain switches. The app's preference is a second gate, never a louder one: it can
 * suppress a notification Android would have allowed, and can never restore one Android blocks. So
 * a switch drawn from our preference alone would read "on" for a channel the user had turned off
 * in Android's settings, and nothing would arrive. **What a switch shows here is what will
 * happen** -- a channel Android blocks reads off and cannot be touched, with a note saying who
 * turned it off and that only they can undo it.
 */
@Composable
internal fun NotificationSection(
    state: SettingsUiState,
    onEvent: (SettingsEvent) -> Unit,
) {
    NotificationHeader(text = stringResource(R.string.settings_notifications))
    if (!state.systemNotifications.appEnabled) {
        // One banner rather than the same note under all five rows: the cause is the same for
        // every one of them, and saying it five times would bury it.
        ChannelNote(R.string.settings_notifications_app_blocked, SettingsTestTags.NOTIFICATIONS_APP_BLOCKED)
        OpenSystemSettings(onEvent = onEvent, channel = null)
    }
    for (channel in MessageChannelId.switchable) {
        ChannelRow(channel = channel, state = state, onEvent = onEvent)
    }
    SendFailedRow(onEvent = onEvent)
    ChannelNote(R.string.settings_notifications_explanation, SettingsTestTags.NOTIFICATIONS_EXPLANATION)
}

@Composable
private fun ChannelRow(
    channel: MessageChannelId,
    state: SettingsUiState,
    onEvent: (SettingsEvent) -> Unit,
) {
    val systemAllows = state.systemNotifications.allows(channel)
    val wanted = channel !in state.disabledChannels
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .toggleable(
                    // The effective answer, not the stored preference: this is what carries the
                    // row's accessibility state, and a screen reader saying "on" over a switch
                    // drawn off would be the same lie in a worse place.
                    value = wanted && systemAllows,
                    enabled = systemAllows,
                    onValueChange = { onEvent(SettingsEvent.ChooseChannelEnabled(channel, it)) },
                    role = Role.Switch,
                ).heightIn(min = 48.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag(SettingsTestTags.channel(channel)),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(channelLabel(channel)),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        // `wanted && systemAllows`, not `wanted`: the switch answers "will this arrive", and a
        // channel Android has blocked will not, whatever is stored here. The same value is on the
        // row's `toggleable` above, so the semantics and the pixels cannot disagree.
        Switch(checked = wanted && systemAllows, onCheckedChange = null, enabled = systemAllows)
    }
    // Only when the app itself is allowed: otherwise the banner above has already said it, once.
    if (state.systemNotifications.appEnabled && channel in state.systemNotifications.blocked) {
        ChannelNote(R.string.settings_notifications_blocked, SettingsTestTags.channelBlocked(channel))
        OpenSystemSettings(onEvent = onEvent, channel = channel)
    }
}

/**
 * The fifth row: a channel with a reason and no switch (FR-S12).
 *
 * It is a row rather than nothing at all because silence reads as an oversight. A user who counts
 * four switches for five kinds of notification should find out here that it was a decision, and
 * where the control they are looking for actually is -- `MessageChannelId.switchable` holds the
 * reason it is not offered.
 */
@Composable
private fun SendFailedRow(onEvent: (SettingsEvent) -> Unit) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag(SettingsTestTags.NOTIFICATIONS_SEND_FAILED),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.settings_notifications_send_failed),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
    }
    ChannelNote(
        text = R.string.settings_notifications_send_failed_explanation,
        tag = SettingsTestTags.channelBlocked(MessageChannelId.SEND_FAILED),
    )
    OpenSystemSettings(onEvent = onEvent, channel = MessageChannelId.SEND_FAILED)
}

@Composable
private fun OpenSystemSettings(
    onEvent: (SettingsEvent) -> Unit,
    channel: MessageChannelId?,
) {
    TextButton(
        onClick = { onEvent(SettingsEvent.OpenSystemNotificationSettings(channel)) },
        modifier = Modifier.padding(horizontal = 8.dp),
    ) {
        Text(stringResource(R.string.settings_notifications_open_system))
    }
}

@Composable
private fun ChannelNote(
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

/**
 * The row's label, which is word-for-word the channel's name in `core:notifications`: the user has
 * to find the same word in Android's settings as on this screen. `:app`'s `ChannelLabelsTest`
 * fails if the two ever drift -- this module cannot see those strings to share them (docs/03 §1).
 */
private fun channelLabel(channel: MessageChannelId): Int =
    when (channel) {
        MessageChannelId.PERSONAL -> R.string.settings_notifications_personal
        MessageChannelId.OTP -> R.string.settings_notifications_otp
        MessageChannelId.TRANSACTIONAL -> R.string.settings_notifications_transactional
        MessageChannelId.PROMOTIONAL -> R.string.settings_notifications_promotional
        MessageChannelId.SEND_FAILED -> R.string.settings_notifications_send_failed
    }

/** The same heading as the other sections' (`SectionHeader` is private to the screen file). */
@Composable
private fun NotificationHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 8.dp),
    )
}
