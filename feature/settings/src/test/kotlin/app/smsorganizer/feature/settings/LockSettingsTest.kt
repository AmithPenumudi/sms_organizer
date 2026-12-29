package app.smsorganizer.feature.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.domain.DeviceLockCapability
import app.smsorganizer.core.model.AppLockSettings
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
 * FR-P1's Settings section (step 2.8, ADR-0027): **TC-LOCK-01** (off, and untouched, until chosen), **TC-LOCK-03** (not
 * turned on where nothing could answer) and **TC-LOCK-02h** (the grace periods on offer, stored as seconds).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class LockSettingsTest {
    @get:Rule
    val compose = createComposeRule()

    private val settings = FakeSettingsRepository()
    private var capability = DeviceLockCapability.AVAILABLE

    @Before
    fun setMainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetMainDispatcher() = Dispatchers.resetMain()

    private fun viewModel() = SettingsViewModel(settings, ::noPreview, { capability }, ::allowAllNotifications) { true }

    // ---- the view model ----

    @Test
    fun `the lock is off until chosen -- TC-LOCK-01`() =
        runTest {
            assertThat(viewModel().uiState.value.appLock).isEqualTo(AppLockSettings())
            assertThat(settings.appLockStored.value.enabled).isFalse()
        }

    @Test
    fun `choosing it stores it, and the screen is told`() =
        runTest {
            val model = viewModel()

            model.uiState.test {
                assertThat(awaitItem().appLock.enabled).isFalse()
                model.onChooseAppLock(AppLockSettings(enabled = true))
                assertThat(awaitItem().appLock.enabled).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(settings.appLockStored.value.enabled).isTrue()
        }

    /** TC-LOCK-03: a lock nobody can answer is a lockout, so it is not turned on. */
    @Test
    fun `it is not turned on while the phone has no screen lock -- TC-LOCK-03`() =
        runTest {
            capability = DeviceLockCapability.NEEDS_SCREEN_LOCK
            val model = viewModel()

            model.onChooseAppLock(AppLockSettings(enabled = true))

            assertThat(settings.appLockStored.value.enabled).isFalse()
        }

    @Test
    fun `nor while the platform cannot say -- TC-LOCK-03`() =
        runTest {
            capability = DeviceLockCapability.UNAVAILABLE
            val model = viewModel()

            model.onChooseAppLock(AppLockSettings(enabled = true))

            assertThat(settings.appLockStored.value.enabled).isFalse()
        }

    /**
     * The check is made when the switch is flipped, not on a state read earlier: the screen lock may have been set
     * since.
     */
    @Test
    fun `a screen lock set after the screen opened is honoured when the switch is flipped`() =
        runTest {
            capability = DeviceLockCapability.NEEDS_SCREEN_LOCK
            val model = viewModel()
            capability = DeviceLockCapability.AVAILABLE

            model.onChooseAppLock(AppLockSettings(enabled = true))

            assertThat(settings.appLockStored.value.enabled).isTrue()
        }

    /** Off is always allowed: a user whose screen lock has gone must still be able to turn the app lock off. */
    @Test
    fun `turning it off is allowed without a screen lock`() =
        runTest {
            settings.appLockStored.value = AppLockSettings(enabled = true)
            capability = DeviceLockCapability.NEEDS_SCREEN_LOCK
            val model = viewModel()

            model.onChooseAppLock(AppLockSettings(enabled = false))

            assertThat(settings.appLockStored.value.enabled).isFalse()
        }

    @Test
    fun `a new grace period is stored while the lock is on, whatever the phone says`() =
        runTest {
            settings.appLockStored.value = AppLockSettings(enabled = true)
            capability = DeviceLockCapability.NEEDS_SCREEN_LOCK
            val model = viewModel()

            model.onChooseAppLock(AppLockSettings(enabled = true, graceSeconds = 300))

            assertThat(settings.appLockStored.value).isEqualTo(AppLockSettings(enabled = true, graceSeconds = 300))
        }

    @Test
    fun `refreshing re-reads whether the phone can ask`() =
        runTest {
            capability = DeviceLockCapability.NEEDS_SCREEN_LOCK
            val model = viewModel()

            model.uiState.test {
                assertThat(awaitItem().lockCapability).isEqualTo(DeviceLockCapability.NEEDS_SCREEN_LOCK)
                capability = DeviceLockCapability.AVAILABLE
                model.onRefreshLockCapability()
                assertThat(awaitItem().lockCapability).isEqualTo(DeviceLockCapability.AVAILABLE)
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * The route asks again when the screen is back in front: the user may have been to Android's settings meanwhile.
     */
    @Test
    fun `the route re-reads whether the phone can ask when the screen is shown`() {
        capability = DeviceLockCapability.NEEDS_SCREEN_LOCK
        val model = viewModel()
        capability = DeviceLockCapability.AVAILABLE

        compose.setContent {
            SmsOrganizerTheme {
                SettingsRoute(
                    viewModel = model,
                    onBack = {},
                    onOpenBackup = {},
                    onOpenSystemNotificationSettings = {},
                )
            }
        }
        compose.waitForIdle()

        assertThat(model.uiState.value.lockCapability).isEqualTo(DeviceLockCapability.AVAILABLE)
    }

    // ---- the screen ----

    private fun show(
        state: SettingsUiState,
        events: MutableList<SettingsEvent> = mutableListOf(),
    ) = compose.setContent {
        SmsOrganizerTheme { SettingsScreen(state = state, onEvent = { events += it }) }
    }

    @Test
    fun `the switch shows off and on as stored`() {
        show(SettingsUiState(appLock = AppLockSettings(enabled = false)))
        compose.onNodeWithTag(LockTestTags.SWITCH).performScrollTo().assertIsOff()
    }

    @Test
    fun `the switch shows on when it is on`() {
        show(SettingsUiState(appLock = AppLockSettings(enabled = true)))
        compose.onNodeWithTag(LockTestTags.SWITCH).performScrollTo().assertIsOn()
    }

    @Test
    fun `tapping it asks for the opposite, keeping the grace period`() {
        val events = mutableListOf<SettingsEvent>()
        show(SettingsUiState(appLock = AppLockSettings(enabled = false, graceSeconds = 300)), events)

        compose.onNodeWithTag(LockTestTags.SWITCH).performScrollTo().performClick()

        assertThat(
            events,
        ).containsExactly(SettingsEvent.ChooseAppLock(AppLockSettings(enabled = true, graceSeconds = 300)))
    }

    @Test
    fun `the grace periods are shown only while the lock is on`() {
        show(SettingsUiState(appLock = AppLockSettings(enabled = false)))
        for (seconds in AppLockSettings.GRACE_CHOICES) {
            compose
                .onNodeWithTag(
                    LockTestTags.grace(seconds),
                ).assertDoesNotExist()
        }
    }

    @Test
    fun `every grace period is offered and tapping one asks for its seconds`() {
        val events = mutableListOf<SettingsEvent>()
        show(SettingsUiState(appLock = AppLockSettings(enabled = true, graceSeconds = 60)), events)

        for (seconds in AppLockSettings.GRACE_CHOICES) {
            compose.onNodeWithTag(LockTestTags.grace(seconds)).performScrollTo().performClick()
        }

        assertThat(events)
            .containsExactlyElementsIn(
                AppLockSettings.GRACE_CHOICES.map {
                    SettingsEvent.ChooseAppLock(
                        AppLockSettings(enabled = true, graceSeconds = it),
                    )
                },
            ).inOrder()
    }

    @Test
    fun `without a screen lock the switch is disabled and says what to do`() {
        show(SettingsUiState(lockCapability = DeviceLockCapability.NEEDS_SCREEN_LOCK))

        compose.onNodeWithTag(LockTestTags.SWITCH).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag(LockTestTags.NEEDS_SCREEN_LOCK).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `with a screen lock there is no such note`() {
        show(SettingsUiState(lockCapability = DeviceLockCapability.AVAILABLE))

        compose.onNodeWithTag(LockTestTags.NEEDS_SCREEN_LOCK).assertDoesNotExist()
    }

    /** A user whose screen lock was removed after turning the lock on must still be able to turn it off. */
    @Test
    fun `an enabled lock can be turned off even where the screen lock has gone`() {
        val events = mutableListOf<SettingsEvent>()
        show(
            SettingsUiState(
                appLock = AppLockSettings(enabled = true),
                lockCapability = DeviceLockCapability.NEEDS_SCREEN_LOCK,
            ),
            events,
        )

        compose.onNodeWithTag(LockTestTags.SWITCH).performScrollTo().performClick()

        assertThat(events).containsExactly(SettingsEvent.ChooseAppLock(AppLockSettings(enabled = false)))
    }

    @Test
    fun `the explanation says what the lock costs, before the user meets it`() {
        show(SettingsUiState())

        compose.onNodeWithTag(LockTestTags.EXPLANATION).performScrollTo().assertIsDisplayed()
        val text =
            ApplicationProvider.getApplicationContext<android.app.Application>().getString(
                R.string.settings_lock_explanation,
            )
        assertThat(text).contains("Screenshots")
        assertThat(text).contains("notifications")
    }
}
