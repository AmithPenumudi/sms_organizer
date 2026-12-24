package app.smsorganizer.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.testing.captureWhenDrawn
import app.smsorganizer.core.domain.SystemNotificationState
import app.smsorganizer.core.model.MessageChannelId
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * **TC-NOTIF-15** (docs/07 §3.12): FR-S12's three distinguishable states, in light and dark.
 *
 * The three are the point of the section, and a user has to be able to tell them apart at a
 * glance:
 *
 * - **switched off here** -- the switch is off and still *tappable*, because the user can undo it;
 * - **blocked by Android** -- the switch is off and *not* tappable, with a note saying who turned
 *   it off, because this app cannot undo it (ADR-0041);
 * - **the whole app blocked** -- one banner, and every switch inert.
 *
 * A regression that drew the first two the same way would pass every assertion in
 * `NotificationSettingsTest` that is about *state* and still leave the user unable to tell "you
 * turned this off" from "Android turned this off". That is what these images are for.
 *
 * The default state -- four switches on -- is not recorded here: `settings_lock_off.png` is the
 * whole screen on the same tall phone and already carries it.
 *
 * A tall phone, as `LockScreenshotTest` uses, because this section is below the fold on a real
 * one and a root capture would otherwise show the Appearance section and nothing else.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h1500dp")
class NotificationScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun channelsTheUserSwitchedOff() =
        capture("notifications_switched_off") { Settings(switchedOff) }

    @Test
    fun channelsTheUserSwitchedOffInDarkTheme() =
        capture("notifications_switched_off_dark") { Settings(switchedOff, darkTheme = true) }

    @Test
    fun aChannelAndroidBlocks() = capture("notifications_channel_blocked") { Settings(channelBlocked) }

    @Test
    fun aChannelAndroidBlocksInDarkTheme() =
        capture("notifications_channel_blocked_dark") { Settings(channelBlocked, darkTheme = true) }

    @Test
    fun everyNotificationBlocked() = capture("notifications_app_blocked") { Settings(appBlocked) }

    @Test
    fun everyNotificationBlockedInDarkTheme() =
        capture("notifications_app_blocked_dark") { Settings(appBlocked, darkTheme = true) }

    @Composable
    private fun Settings(
        state: SettingsUiState,
        darkTheme: Boolean = false,
    ) {
        SmsOrganizerTheme(darkTheme = darkTheme, dynamicColor = false) {
            SettingsScreen(state = state, onEvent = {})
        }
    }

    private fun capture(
        name: String,
        content: @Composable () -> Unit,
    ) {
        compose.setContent(content)
        compose.captureWhenDrawn(compose.onRoot(), "src/test/screenshots/$name.png")
    }

    private companion object {
        /** The user's own choice: off, and still theirs to undo. */
        val switchedOff =
            SettingsUiState(
                disabledChannels = setOf(MessageChannelId.PROMOTIONAL, MessageChannelId.TRANSACTIONAL),
            )

        /** Android's choice, on a channel the app's own preference still says yes to. */
        val channelBlocked =
            SettingsUiState(
                systemNotifications = SystemNotificationState(blocked = setOf(MessageChannelId.PROMOTIONAL)),
            )

        /** Notifications refused for the whole app: one banner, every switch inert. */
        val appBlocked = SettingsUiState(systemNotifications = SystemNotificationState(appEnabled = false))
    }
}
