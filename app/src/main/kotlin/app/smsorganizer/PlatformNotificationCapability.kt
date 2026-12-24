package app.smsorganizer

import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import app.smsorganizer.core.domain.NotificationCapability
import app.smsorganizer.core.domain.SystemNotificationState
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.MessageChannelId
import app.smsorganizer.core.notifications.MessageChannel

/**
 * [NotificationCapability] over `NotificationManagerCompat` (FR-S12, step 2.10, ADR-0041).
 *
 * Here in `:app` and not in `core:notifications`, for the same reason the device-credential check
 * is here (ADR-0027): `feature:settings` is what asks, and it may depend on neither (docs/03 §1).
 * The port is in `core:domain`, which both can see.
 *
 * **Read fresh every time, never cached.** The user can turn a channel off in Android's settings
 * while this app is in the background, so a value kept from when the screen opened would have the
 * screen describing a world that has moved.
 *
 * A channel this app has not created yet reads as *not* blocked, which is right: `createAll` runs
 * on every process start, so a missing channel is one about to exist with the importance it starts
 * at, not one the user has silenced. Channel *groups* are not consulted, because this app puts no
 * channel in a group and a group that does not exist cannot be blocked.
 */
internal class PlatformNotificationCapability(
    private val context: Context,
) : NotificationCapability {
    override fun check(): SystemNotificationState {
        val manager = NotificationManagerCompat.from(context)
        return SystemNotificationState(
            appEnabled = manager.areNotificationsEnabled(),
            blocked =
                MessageChannelId.entries.filterTo(mutableSetOf()) { channel ->
                    manager.getNotificationChannelCompat(channel.id)?.importance ==
                        NotificationManager.IMPORTANCE_NONE
                },
        )
    }
}

/**
 * Opens Android's own notification settings -- for one channel, or for the app as a whole when
 * [channel] is null (FR-S12).
 *
 * The one thing the app can offer for a channel the *system* has blocked: nothing here can turn it
 * back on (ADR-0041), so the useful answer is the way to the screen that can. It is also the whole
 * of the control for `SEND_FAILED`, which this app deliberately offers no switch for.
 *
 * **A failure to open is logged and swallowed.** These actions are documented, but a device whose
 * settings app does not answer them is a device where the user can still reach the same screen the
 * long way round -- and not a reason for the Settings screen to crash under them.
 */
internal fun openSystemNotificationSettings(
    context: Context,
    channel: MessageChannelId?,
) {
    val intent =
        Intent(
            if (channel == null) {
                Settings.ACTION_APP_NOTIFICATION_SETTINGS
            } else {
                Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
            },
        ).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    if (channel != null) {
        intent.putExtra(Settings.EXTRA_CHANNEL_ID, channel.id)
    }
    try {
        context.startActivity(intent)
    } catch (missing: ActivityNotFoundException) {
        Log.w("SmsOrg/Ui", "no activity for ${intent.action}", missing)
    }
}

/**
 * FR-S12 (step 2.10): whether the channel [classification] would post on is one the user still
 * wants announced.
 *
 * Here in `:app` because this is the only module that may see both halves:
 * `MessageChannel.forIncoming` is `core:notifications`' mapping -- the one place a classification
 * becomes a channel -- and the switches are `SettingsRepository`'s. `core:domain` may see neither,
 * which is why `ClassifyAndNotify` takes this as a function.
 *
 * A separate function rather than a lambda inside `AppContainer`, so that it can be tested
 * without building a container: it is the join between two modules' vocabularies and a mistake in
 * it would consult the wrong channel's switch.
 */
internal fun channelAnnounces(
    classification: Classification,
    disabled: Set<MessageChannelId>,
): Boolean = MessageChannel.forIncoming(classification).key !in disabled
