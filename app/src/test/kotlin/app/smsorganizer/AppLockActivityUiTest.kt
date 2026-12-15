package app.smsorganizer

import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.model.AppLockSettings
import app.smsorganizer.feature.onboarding.OnboardingTestTags
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * **TC-LOCK-04c** (docs/07 §3.20) through the real activity: with the lock on, what is drawn is the lock screen and
 * **none of
 * the app** -- the screen the app would otherwise show (here the onboarding's read-only banner, because a test phone
 * does not hold the SMS role)
 * is not in the composition at all. With the lock off it is, and the lock screen is not.
 */
@RunWith(RobolectricTestRunner::class)
class AppLockActivityUiTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<SmsOrganizerApp>()

    private fun count(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().size

    @Test
    fun `with the lock off the app is shown and the lock screen is not -- TC-LOCK-01`() {
        compose.waitUntil(TIMEOUT_MS) { count(OnboardingTestTags.READ_ONLY_BANNER) > 0 }

        assertThat(count(LockGateTestTags.LOCKED)).isEqualTo(0)
    }

    @Test
    fun `with the lock on the lock screen is shown and no screen of the app is composed -- TC-LOCK-04c`() {
        // Opened with the lock off, then turned on and the app left and returned to: the sequence a user goes through.
        compose.waitUntil(TIMEOUT_MS) { count(OnboardingTestTags.READ_ONLY_BANNER) > 0 }
        runBlocking { app.container.settingsRepository.setAppLock(AppLockSettings(enabled = true, graceSeconds = 0)) }
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)

        compose.waitUntil(TIMEOUT_MS) { count(LockGateTestTags.LOCKED) > 0 }

        assertThat(count(OnboardingTestTags.READ_ONLY_BANNER)).isEqualTo(0)
    }

    private companion object {
        const val TIMEOUT_MS = 5_000L
    }
}
