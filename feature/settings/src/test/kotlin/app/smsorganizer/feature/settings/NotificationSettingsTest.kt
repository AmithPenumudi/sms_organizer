package app.smsorganizer.feature.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.cash.turbine.test
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.domain.SystemNotificationState
import app.smsorganizer.core.model.MessageChannelId
import app.smsorganizer.core.testing.FakeSettingsRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * FR-S12's Settings section (step 2.10, ADR-0041): **TC-NOTIF-12** (four switches, on until
 * chosen, stored), **TC-NOTIF-13** (a channel Android has blocked reads off and cannot be
 * touched) and **TC-NOTIF-14** (the row with no switch).
 *
 * The system state is a value the test sets, not something read from Robolectric's shadow: what is
 * being tested here is that the *screen* says the right thing about each state, and a shadow's
 * idea of a blocked channel is not Android's (docs/07 §3.9). That the real state is read correctly
 * is `PlatformNotificationCapability`'s, and ultimately a device row.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class NotificationSettingsTest {
    @get:Rule
    val compose = createComposeRule()

    private val settings = FakeSettingsRepository()
    private var system = SystemNotificationState()

    @Before
    fun setMainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetMainDispatcher() = Dispatchers.resetMain()

    private fun viewModel() = SettingsViewModel(settings, ::noPreview, ::available, { system }) { true }

    // ---- the view model ----

    @Test
    fun `every channel notifies until one is switched off -- TC-NOTIF-12`() =
        runTest {
            assertThat(viewModel().uiState.value.disabledChannels).isEmpty()
            assertThat(settings.disabledChannelsStored.value).isEmpty()
        }

    @Test
    fun `switching one off stores it and leaves the others alone -- TC-NOTIF-12`() =
        runTest {
            val model = viewModel()

            model.uiState.test {
                awaitItem()

                model.onChooseChannelEnabled(MessageChannelId.PROMOTIONAL, enabled = false)

                assertThat(awaitItem().disabledChannels).containsExactly(MessageChannelId.PROMOTIONAL)
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(settings.disabledChannelsStored.value).containsExactly(MessageChannelId.PROMOTIONAL)
        }

    @Test
    fun `switching one back on removes only it -- TC-NOTIF-12`() =
        runTest {
            val model = viewModel()
            model.onChooseChannelEnabled(MessageChannelId.PROMOTIONAL, enabled = false)
            model.onChooseChannelEnabled(MessageChannelId.OTP, enabled = false)

            model.onChooseChannelEnabled(MessageChannelId.OTP, enabled = true)

            assertThat(settings.disabledChannelsStored.value).containsExactly(MessageChannelId.PROMOTIONAL)
        }

    /**
     * The state answers the only question a user is really asking -- will this arrive -- which is
     * the app's switch **and** the system's, never one of them.
     */
    @Test
    fun `a channel the system blocks does not notify however it is stored -- TC-NOTIF-13`() =
        runTest {
            system = SystemNotificationState(blocked = setOf(MessageChannelId.PROMOTIONAL))

            viewModel().uiState.test {
                val state = awaitItem()

                assertThat(state.notifies(MessageChannelId.PROMOTIONAL)).isFalse()
                assertThat(state.notifies(MessageChannelId.PERSONAL)).isTrue()
                // The app's own preference is untouched: the user never switched it off.
                assertThat(state.disabledChannels).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `nothing notifies while the app's notifications are off -- TC-NOTIF-13`() =
        runTest {
            system = SystemNotificationState(appEnabled = false)

            viewModel().uiState.test {
                val state = awaitItem()

                for (channel in MessageChannelId.entries) {
                    assertThat(state.notifies(channel)).isFalse()
                }
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `the system state is re-read when the screen comes back -- TC-NOTIF-13`() =
        runTest {
            val model = viewModel()

            model.uiState.test {
                assertThat(awaitItem().systemNotifications.appEnabled).isTrue()

                // The user went to Android's settings and turned the app's notifications off.
                system = SystemNotificationState(appEnabled = false)
                model.onRefreshNotificationCapability()

                assertThat(awaitItem().systemNotifications.appEnabled).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    // ---- the screen ----

    @Test
    fun `the four switches are on, and tapping one stores it -- TC-NOTIF-12`() =
        runTest {
            val model = viewModel()
            show(model)

            for (channel in MessageChannelId.switchable) {
                compose.onNodeWithTag(SettingsTestTags.channel(channel)).performScrollTo().assertIsOn()
            }

            compose.onNodeWithTag(SettingsTestTags.channel(MessageChannelId.OTP)).performScrollTo().performClick()
            compose.waitForIdle()

            assertThat(settings.disabledChannelsStored.value).containsExactly(MessageChannelId.OTP)
            compose.onNodeWithTag(SettingsTestTags.channel(MessageChannelId.OTP)).assertIsOff()
        }

    /**
     * **TC-NOTIF-13**, the claim the whole shape of this screen rests on: our switch is a second
     * gate and never a louder one, so a channel Android has blocked must read **off** even though
     * the app's own preference says on -- and must not be tappable, because tapping it could not
     * change the outcome.
     */
    @Test
    fun `a channel the system blocks reads off and cannot be touched -- TC-NOTIF-13`() =
        runTest {
            system = SystemNotificationState(blocked = setOf(MessageChannelId.PROMOTIONAL))
            show(viewModel())

            compose
                .onNodeWithTag(SettingsTestTags.channel(MessageChannelId.PROMOTIONAL))
                .performScrollTo()
                .assertIsOff()
                .assertIsNotEnabled()
            compose
                .onNodeWithTag(SettingsTestTags.channelBlocked(MessageChannelId.PROMOTIONAL))
                .performScrollTo()
                .assertIsDisplayed()

            // The others are untouched.
            compose.onNodeWithTag(SettingsTestTags.channel(MessageChannelId.PERSONAL)).performScrollTo().assertIsOn()
        }

    @Test
    fun `the app's notifications being off is said once, not five times -- TC-NOTIF-13`() =
        runTest {
            system = SystemNotificationState(appEnabled = false)
            show(viewModel())

            compose.onNodeWithTag(SettingsTestTags.NOTIFICATIONS_APP_BLOCKED).performScrollTo().assertIsDisplayed()
            for (channel in MessageChannelId.switchable) {
                compose
                    .onNodeWithTag(SettingsTestTags.channel(channel))
                    .performScrollTo()
                    .assertIsOff()
                    .assertIsNotEnabled()
                // The per-channel note is not repeated under every row: the banner already said it.
                compose.onNodeWithTag(SettingsTestTags.channelBlocked(channel)).assertDoesNotExist()
            }
        }

    /**
     * **TC-NOTIF-14**: Failed to send is a row with a reason and no switch. A row rather than
     * nothing, because a user who counts four switches for five kinds of notification should find
     * out that it was a decision -- and where the control they want actually is.
     */
    @Test
    fun `failed to send is a row with a reason and no switch -- TC-NOTIF-14`() =
        runTest {
            show(viewModel())

            compose.onNodeWithTag(SettingsTestTags.NOTIFICATIONS_SEND_FAILED).performScrollTo().assertIsDisplayed()
            compose
                .onNodeWithTag(SettingsTestTags.channelBlocked(MessageChannelId.SEND_FAILED))
                .performScrollTo()
                .assertIsDisplayed()
            // No switch for it anywhere: `channel()` is the tag every switch row carries.
            compose.onNodeWithTag(SettingsTestTags.channel(MessageChannelId.SEND_FAILED)).assertDoesNotExist()
        }

    @Test
    fun `nothing can switch send_failed off -- TC-NOTIF-14`() =
        runTest {
            show(viewModel())

            compose.onNodeWithTag(SettingsTestTags.NOTIFICATIONS_SEND_FAILED).performScrollTo().performClick()
            compose.waitForIdle()

            assertThat(settings.disabledChannelsStored.value).isEmpty()
        }

    private fun show(model: SettingsViewModel) {
        compose.setContent {
            SmsOrganizerTheme(dynamicColor = false) {
                SettingsRoute(
                    viewModel = model,
                    onBack = {},
                    onOpenBackup = {},
                    onOpenSystemNotificationSettings = {},
                )
            }
        }
        compose.waitForIdle()
    }
}
